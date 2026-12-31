// ClipRelay remote desktop service. Windows API session launching follows the
// approach used by Sunshine's tools/sunshinesvc.cpp. SPDX-License-Identifier: GPL-3.0-only
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Pipes;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.AccessControl;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.Principal;
using System.ServiceProcess;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;

namespace ClipRelay.Remote {
    public sealed class HostService : ServiceBase {
        public const string Name = "ClipRelayRemote";
        public const string PipeName = "ClipRelay.Remote.Control.v1";
        static readonly string Root = Path.GetDirectoryName(typeof(HostService).Assembly.Location);
        static readonly string StateRoot = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "ClipRelay", "Remote");
        static readonly string SettingsPath = Path.Combine(StateRoot, "service.json");
        readonly object gate = new object();
        string clientViewId = Guid.NewGuid().ToString("N");
        readonly ManualResetEvent stopped = new ManualResetEvent(false);
        Dictionary<string, object> settings;
        Process child;
        Process networkChild;
        Process focusChild;
        IntPtr focusJob;
        readonly object networkGate = new object();
        IntPtr job;
        uint childSession;
        readonly Stopwatch audioRecoveryClock = Stopwatch.StartNew();
        readonly AudioMuteRecoverySchedule audioRecovery;
        Thread monitor;
        NamedPipeServerStream listeningPipe;

        static JavaScriptSerializer Json() { return new JavaScriptSerializer { MaxJsonLength = 1024 * 1024 }; }
        static string Text(Dictionary<string, object> value, string key) { object v; return value.TryGetValue(key, out v) ? Convert.ToString(v) : ""; }
        static string Quote(string s) { return "\"" + s.Replace("\"", "") + "\""; }
        static void Log(string message) {
            try { File.AppendAllText(Path.Combine(StateRoot, "service.log"), DateTime.UtcNow.ToString("o") + " " + message + Environment.NewLine); } catch { }
        }
        public HostService() {
            ServiceName = Name; CanHandleSessionChangeEvent = true; CanShutdown = true;
            audioRecovery = new AudioMuteRecoverySchedule(() => audioRecoveryClock.ElapsedMilliseconds);
        }
        protected override void OnStart(string[] args) {
            settings = Json().Deserialize<Dictionary<string, object>>(File.ReadAllText(SettingsPath));
            ServiceProcessAccess.AllowOperatorReadHandle(Text(settings, "operatorSid"));
            ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
            EnsureEngineConfiguration();
            new Thread(Serve) { IsBackground = true, Name = "ClipRelay remote control" }.Start();
            monitor = new Thread(MonitorEngine) { IsBackground = true, Name = "ClipRelay remote session" };
            monitor.Start();
            Log("Service started");
        }
        protected override void OnStop() {
            stopped.Set();
            try { if (listeningPipe != null) listeningPipe.Dispose(); } catch { }
            if (monitor != null) monitor.Join(12000);
            lock (gate) { StopNetwork(); StopEngine(); }
            Log("Service stopped");
        }
        protected override void OnShutdown() { OnStop(); }
        protected override void OnSessionChange(SessionChangeDescription change) {
            if (change.Reason == SessionChangeReason.SessionLogon || change.Reason == SessionChangeReason.ConsoleConnect)
                lock (gate) audioRecovery.Request((uint)change.SessionId);
        }
        void SaveSettings() {
            var temp = SettingsPath + ".new";
            File.WriteAllText(temp, Json().Serialize(settings), new UTF8Encoding(false));
            File.Replace(temp, SettingsPath, null);
        }
        object DeviceCode(bool rotate) {
            string existing = Text(settings, "deviceCode");
            bool valid = System.Text.RegularExpressions.Regex.IsMatch(existing, "\\A[0-9]{8}\\z");
            bool updating = Text(settings, "deviceCodeUpdating") == "True";
            if (valid && !rotate && !updating) return new { value = existing };
            if (rotate && !valid) throw new InvalidOperationException("请先获取本机设备码，再更新。");
            if (!NetworkEnabled) { settings["networkEnabled"] = true; SaveSettings(); }
            EnsureNetwork();
            if (rotate && !updating) {
                // Keep unknown clients out while the server/local commit is in
                // flight. Persist the old value so crash/retry is idempotent.
                settings["deviceCodeUpdating"] = true;
                try { SaveSettings(); } catch { settings.Remove("deviceCodeUpdating"); throw; }
                updating = true;
            }
            string action = updating ? "device-code-rotate" : "device-code";
            var result = NetworkRequest(action, new { action = action, previous = existing }) as Dictionary<string, object>;
            string value = result == null ? "" : Text(result, "value");
            if (!System.Text.RegularExpressions.Regex.IsMatch(value, "\\A[0-9]{8}\\z")) throw new InvalidOperationException("暂时无法获取设备码，请稍后重试。");
            settings["deviceCode"] = value;
            settings["deviceCodeUpdating"] = false;
            try { SaveSettings(); }
            catch { settings["deviceCode"] = existing; settings["deviceCodeUpdating"] = updating; throw; }
            return new { value = value };
        }
        static readonly string[][] DesktopEncoderDefaults = new[] {
            new[] { "nvenc_preset", "4" },
            new[] { "nvenc_twopass", "quarter_res" },
            new[] { "nvenc_spatial_aq", "enabled" },
            new[] { "qsv_preset", "medium" },
            new[] { "qp", "20" },
            new[] { "hevc_mode", "0" },
            new[] { "av1_mode", "0" },
            new[] { "fec_percentage", "10" }
        };
        static bool ValidEncoderOption(string key, string value) {
            if (string.IsNullOrEmpty(value)) return false;
            int num;
            switch (key) {
                case "nvenc_preset": return int.TryParse(value, out num) && num >= 1 && num <= 7;
                case "nvenc_twopass": return value == "disabled" || value == "quarter_res" || value == "full_res";
                case "nvenc_spatial_aq": return value == "enabled" || value == "disabled";
                case "qsv_preset": return value == "veryfast" || value == "faster" || value == "fast" || value == "medium" || value == "slow" || value == "slower" || value == "veryslow";
                case "qp": return int.TryParse(value, out num) && num >= 0 && num <= 51;
                case "hevc_mode":
                case "av1_mode": return int.TryParse(value, out num) && num >= 0 && num <= 3;
                case "fec_percentage": return int.TryParse(value, out num) && num >= 0 && num <= 255;
                default: return false;
            }
        }
        public static string BuildEngineConfiguration(string machineName, int processId, string slashState, string existingConfig = "") {
            var overrides = new Dictionary<string, string>(StringComparer.Ordinal);
            if (!string.IsNullOrEmpty(existingConfig)) {
                foreach (string rawLine in existingConfig.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries)) {
                    int hash = rawLine.IndexOf('#');
                    string line = (hash >= 0 ? rawLine.Substring(0, hash) : rawLine).Trim();
                    int eq = line.IndexOf('=');
                    if (eq <= 0) continue;
                    string key = line.Substring(0, eq).Trim();
                    string val = line.Substring(eq + 1).Trim();
                    if (ValidEncoderOption(key, val)) overrides[key] = val;
                }
            }
            var sb = new StringBuilder();
            sb.Append("sunshine_name = ClipRelay - ").Append(machineName).Append('\n')
              .Append("port = 48789\norigin_web_ui_allowed = pc\nsystem_tray = disabled\n")
              .Append("upnp = disabled\ncontroller = disabled\ngamepad_driver = vigembus\n")
              .Append("min_log_level = 2\nlan_encryption_mode = 0\nwan_encryption_mode = 0\n");
            foreach (var entry in DesktopEncoderDefaults) {
                string val;
                if (!overrides.TryGetValue(entry[0], out val)) val = entry[1];
                sb.Append(entry[0]).Append(" = ").Append(val).Append('\n');
            }
            // Trusted service PID covers both the engine and voice workers.
            // The engine verifies ancestry and liveness before accepting it.
            sb.Append("cliprelay_audio_exclude_pid = ").Append(processId).Append('\n')
              .Append("file_apps = ").Append(slashState).Append("/apps.json\n")
              .Append("file_state = ").Append(slashState).Append("/clients.json\n")
              .Append("credentials_file = ").Append(slashState).Append("/credentials.json\n")
              .Append("pkey = ").Append(slashState).Append("/cakey.pem\ncert = ").Append(slashState).Append("/cacert.pem\n")
              .Append("log_path = ").Append(slashState).Append("/engine.log\n");
            return sb.ToString();
        }
        void EnsureEngineConfiguration() {
            if (Text(settings, "connectionDefaultsVersion") != "1") {
                settings["enabled"] = true;
                settings["connectionDefaultsVersion"] = 1;
                SaveSettings();
            }
            string password = Text(settings, "adminPassword");
            if (password.Length == 0) {
                byte[] bytes = new byte[32];
                using (var rng = RandomNumberGenerator.Create()) rng.GetBytes(bytes);
                password = Convert.ToBase64String(bytes);
                settings["adminPassword"] = password;
                SaveSettings();
            }
            string engineRoot = Path.Combine(Root, "engine");
            string slashState = StateRoot.Replace('\\', '/');
            string confPath = Path.Combine(StateRoot, "sunshine.conf");
            string existingConfig = "";
            try { if (File.Exists(confPath)) existingConfig = File.ReadAllText(confPath, Encoding.UTF8); } catch { }
            string cfg = BuildEngineConfiguration(Environment.MachineName, Process.GetCurrentProcess().Id, slashState, existingConfig);
            File.WriteAllText(confPath, cfg, new UTF8Encoding(false));
            File.WriteAllText(Path.Combine(StateRoot, "apps.json"), Json().Serialize(new {
                env = new Dictionary<string, string>(),
                apps = new[] { new Dictionary<string, object> { { "name", "Desktop" }, { "image-path", Path.Combine(engineRoot, "assets", "desktop.png").Replace('\\', '/') } } }
            }), new UTF8Encoding(false));
            // Same SHA-256(password + salt) credentials format as Sunshine httpcommon.cpp.
            string salt = Guid.NewGuid().ToString("N").Substring(0, 16);
            string hash;
            using (var sha = SHA256.Create()) {
                byte[] digest = sha.ComputeHash(Encoding.UTF8.GetBytes(password + salt));
                // Sunshine util::hex() emits the fixed-size hash in reverse byte order, uppercase.
                Array.Reverse(digest);
                hash = BitConverter.ToString(digest).Replace("-", "");
            }
            File.WriteAllText(Path.Combine(StateRoot, "credentials.json"), Json().Serialize(new { username = "cliprelay", salt = salt, password = hash }), new UTF8Encoding(false));
        }
        bool IsRunning { get { try { return child != null && !child.HasExited; } catch { return false; } } }
        bool IsReady {
            get {
                if (!IsRunning) return false;
                // Encoder probing can take several seconds after the process starts.
                using (var probe = new TcpClient()) {
                    try { return probe.ConnectAsync(IPAddress.Loopback, 48790).Wait(100) && probe.Connected; }
                    catch { return false; }
                }
            }
        }
        bool Enabled { get { object value; return settings.TryGetValue("enabled", out value) && Convert.ToBoolean(value); } }
        bool NetworkEnabled { get { object value; return settings.TryGetValue("networkEnabled", out value) && Convert.ToBoolean(value); } }
        void MonitorEngine() {
            while (!stopped.WaitOne(1000)) {
                lock (gate) {
                    try {
                        uint session = Native.WTSGetActiveConsoleSessionId();
                        audioRecovery.Observe(session);
                        if (!Enabled || (IsRunning && session != childSession)) StopEngine();
                        // Also recover when remote access is disabled. A missing
                        // audio device must not require starting another stream.
                        audioRecovery.Tick(session, RecoverAudioMute);
                        if (Enabled && !IsRunning && session != uint.MaxValue) {
                            StopEngine();
                            string executable = Path.Combine(Root, "engine", "sunshine.exe");
                            Native.StartInSession(executable, Quote(executable) + " " + Quote(Path.Combine(StateRoot, "sunshine.conf")), Path.GetDirectoryName(executable), session, out child, out job);
                            childSession = session;
                            Log("Remote engine started in session " + session + ", PID " + child.Id);
                        }
                        if (NetworkEnabled) EnsureNetwork(); else StopNetwork();
                        if (Enabled && IsRunning) EnsureFocus(); else StopFocus();
                    } catch (Exception e) { Log("Engine: " + e.Message); }
                }
            }
        }
        void EnsureNetwork() {
            lock (networkGate) {
                if (networkChild != null && !networkChild.HasExited) return;
                if (networkChild != null) { networkChild.Dispose(); networkChild = null; }
                string executable = Path.Combine(Root, "cliprelay-network.exe");
                if (!File.Exists(executable)) throw new InvalidOperationException("外网组件尚未安装，请更新 ClipRelay。");
                var psi = new ProcessStartInfo(executable, "--state-dir " + Quote(Path.Combine(StateRoot, "network")));
                psi.WorkingDirectory = Root; psi.UseShellExecute = false; psi.CreateNoWindow = true;
                psi.RedirectStandardInput = true; psi.RedirectStandardOutput = true; psi.RedirectStandardError = true;
                psi.StandardOutputEncoding = Encoding.UTF8; psi.StandardErrorEncoding = Encoding.UTF8;
                networkChild = new Process { StartInfo = psi };
                // stdout is the private service/helper IPC. Never forward runtime
                // diagnostics or enrollment credentials into tray logs.
                networkChild.ErrorDataReceived += delegate { };
                networkChild.Start(); networkChild.BeginErrorReadLine();
                Log("Embedded network helper started");
            }
        }
        void StopNetwork() {
            lock (networkGate) {
                if (networkChild == null) return;
                try {
                    if (!networkChild.HasExited) {
                        networkChild.StandardInput.WriteLine("{\"action\":\"shutdown\"}");
                        networkChild.StandardInput.Flush();
                        if (!networkChild.WaitForExit(2000)) networkChild.Kill();
                    }
                } catch { try { if (!networkChild.HasExited) networkChild.Kill(); } catch { } }
                networkChild.Dispose(); networkChild = null;
            }
        }
        object NetworkRequest(string action, string id) {
            return NetworkRequest(action, new { action = action, id = id });
        }
        object NetworkRequest(string action, object payload) {
            lock (networkGate) {
                if (networkChild == null || networkChild.HasExited) {
                    if (action != "status") throw new InvalidOperationException("外网连接尚未就绪，请稍后重试。");
                    return new { ready = false, state = "disabled", error = "外网连接未开启", peers = new object[0], pending = new object[0] };
                }
                networkChild.StandardInput.WriteLine(Json().Serialize(payload));
                networkChild.StandardInput.Flush();
                var read = networkChild.StandardOutput.ReadLineAsync();
                if (!read.Wait(15000) || read.Result == null) {
                    // Kill an out-of-sync helper so a late reply cannot be
                    // mistaken for the response to a later control request.
                    try { networkChild.Kill(); } catch { }
                    throw new System.TimeoutException("外网服务响应超时，正在恢复连接。");
                }
                var response = Json().Deserialize<Dictionary<string, object>>(read.Result);
                if (!Convert.ToBoolean(response["ok"])) throw new InvalidOperationException(Text(response, "error"));
                return response["data"];
            }
        }
        void StopEngine() {
            clientViewId = Guid.NewGuid().ToString("N");
            StopFocus();
            if (IsRunning) {
                try {
                    Process helper; IntPtr helperJob;
                    string self = typeof(HostService).Assembly.Location;
                    Native.StartInSession(self, Quote(self) + " --terminate " + child.Id, Root, childSession, out helper, out helperJob);
                    helper.WaitForExit(2000);
                    Native.CloseHandle(helperJob); helper.Dispose();
                    if (!child.WaitForExit(5000)) child.Kill();
                } catch { try { if (IsRunning) child.Kill(); } catch { } }
            }
            if (child != null) { child.Dispose(); child = null; }
            if (job != IntPtr.Zero) { Native.CloseHandle(job); job = IntPtr.Zero; }
        }
        void EnsureFocus() {
            if (focusChild != null && !focusChild.HasExited) return;
            StopFocus();
            string executable = Path.Combine(Root, "cliprelay-network.exe");
            Native.StartInSession(executable, Quote(executable) + " --state-dir " + Quote(StateRoot) +
                " --local-pairing --input-focus-probe " + Quote(typeof(HostService).Assembly.Location), Root, childSession, out focusChild, out focusJob);
        }
        bool RecoverAudioMute(uint session) {
            Process recovery = null; IntPtr recoveryJob = IntPtr.Zero;
            try {
                string self = typeof(HostService).Assembly.Location;
                Native.StartInSession(self, Quote(self) + " --audio-mute-recover", Root, session, out recovery, out recoveryJob);
                return recovery.WaitForExit(5000) && recovery.ExitCode == 0;
            } catch { return false; }
            finally {
                if (recoveryJob != IntPtr.Zero) Native.CloseHandle(recoveryJob);
                if (recovery != null) recovery.Dispose();
            }
        }
        void StopFocus() {
            bool hadFocus = focusJob != IntPtr.Zero || focusChild != null;
            // Drain pairing while the native engine is still alive. Authenticate
            // the actual helper process; one bounded request, never a replay.
            try {
                if (focusChild != null && !focusChild.HasExited)
                    RelayIpc.RequestPairing(new Dictionary<string, object> {{ "op", "host-pair-stop" }}, focusChild);
            } catch { /* Job teardown remains the bounded fallback for a failed helper. */ }
            if (focusJob != IntPtr.Zero) { Native.CloseHandle(focusJob); focusJob = IntPtr.Zero; }
            if (focusChild != null) {
                try { if (!focusChild.HasExited) focusChild.Kill(); } catch { }
                focusChild.Dispose(); focusChild = null;
            }
            if (hadFocus) {
                // The job teardown can interrupt Dispose in an active voice worker.
                // Recover in a fresh user worker after the old job releases its lease.
                Process recovery = null; IntPtr recoveryJob = IntPtr.Zero;
                try {
                    string self = typeof(HostService).Assembly.Location;
                    Native.StartInSession(self, Quote(self) + " --voice-recover", Root, childSession, out recovery, out recoveryJob);
                    recovery.WaitForExit(5000);
                } catch { /* Persistent journal will also be retried on the next startup. */ }
                finally {
                    if (recoveryJob != IntPtr.Zero) Native.CloseHandle(recoveryJob);
                    if (recovery != null) recovery.Dispose();
                }
                audioRecovery.Request(childSession);
                audioRecovery.Tick(childSession, RecoverAudioMute);
            }
        }
        PipeSecurity PipeAcl() {
            var acl = new PipeSecurity();
            acl.SetAccessRuleProtection(true, false);
            acl.AddAccessRule(new PipeAccessRule(new SecurityIdentifier(WellKnownSidType.NetworkSid, null), PipeAccessRights.FullControl, AccessControlType.Deny));
            foreach (string sid in new[] { "S-1-5-18", "S-1-5-32-544", Text(settings, "operatorSid") })
                acl.AddAccessRule(new PipeAccessRule(new SecurityIdentifier(sid), sid == Text(settings, "operatorSid") ? PipeAccessRights.ReadWrite : PipeAccessRights.FullControl, AccessControlType.Allow));
            return acl;
        }
        void Serve() {
            while (!stopped.WaitOne(0)) {
                NamedPipeServerStream pipe = null;
                try {
                    pipe = new NamedPipeServerStream(PipeName, PipeDirection.InOut, 8, PipeTransmissionMode.Byte, PipeOptions.Asynchronous, 16384, 16384, PipeAcl());
                    listeningPipe = pipe;
                    pipe.WaitForConnection();
                    var connected = pipe; pipe = null;
                    ThreadPool.QueueUserWorkItem(delegate { HandleClient(connected); });
                } catch (Exception e) { if (!stopped.WaitOne(0)) { Log("Control pipe: " + e.Message); stopped.WaitOne(1000); } }
                finally { if (pipe != null) pipe.Dispose(); }
            }
        }
        void HandleClient(NamedPipeServerStream pipe) {
            using (pipe) {
                // A connected client cannot hold a service worker indefinitely.
                using (var timeout = new Timer(delegate { try { pipe.Dispose(); } catch { } }, null, 30000, Timeout.Infinite)) {
                    try {
                        var input = new MemoryStream();
                        int ch;
                        while ((ch = pipe.ReadByte()) != -1 && ch != 10) {
                            if (input.Length >= 16384) throw new InvalidDataException("Request too large");
                            input.WriteByte((byte)ch);
                        }
                        var request = Json().Deserialize<Dictionary<string, object>>(Encoding.UTF8.GetString(input.ToArray()));
                        object response;
                        try { response = new { ok = true, data = Dispatch(request) }; }
                        catch (Exception e) { response = new { ok = false, error = e.Message }; }
                        byte[] output = Encoding.UTF8.GetBytes(Json().Serialize(response) + "\n");
                        pipe.Write(output, 0, output.Length); pipe.Flush();
                    } catch (Exception e) { Log("Control request: " + e.Message); }
                }
            }
        }
        object Dispatch(Dictionary<string, object> request) {
            string action = Text(request, "action");
            if (action == "relay") {
                object value;
                if (!request.TryGetValue("command", out value) || !(value is Dictionary<string, object>))
                    throw new ArgumentException("RELAY_BAD_REQUEST");
                Process expected;
                lock (gate) {
                    if (!Enabled || focusChild == null || focusChild.HasExited)
                        throw new InvalidOperationException("RELAY_UNAVAILABLE");
                    expected = Process.GetProcessById(focusChild.Id);
                    try { IntPtr handle = expected.Handle; }
                    catch { expected.Dispose(); throw; }
                }
                using (expected) return RelayIpc.Request((Dictionary<string, object>)value, expected);
            }
            if (action == "networkPresence") {
                object rawPresence;
                if (!request.TryGetValue("presence", out rawPresence) || !(rawPresence is Dictionary<string, object>)) throw new ArgumentException("Invalid presence");
                var presence = (Dictionary<string, object>)rawPresence;
                object discoverable;
                string deviceId = Text(presence, "deviceId"), name = Text(presence, "name");
                if (deviceId.Length < 1 || deviceId.Length > 64 || name.Length < 1 || Encoding.UTF8.GetByteCount(name) > 128 ||
                    !presence.TryGetValue("discoverable", out discoverable) || !(discoverable is bool)) throw new ArgumentException("Invalid presence");
                lock (gate) {
                    if (!NetworkEnabled) { settings["networkEnabled"] = true; SaveSettings(); }
                    EnsureNetwork();
                    return NetworkRequest("presence", new { action = "presence", presence = new { deviceId = deviceId, name = name, platform = "windows", discoverable = (bool)discoverable, connectable = Enabled && IsReady } });
                }
            }
            if (action == "networkEnable" || action == "networkDisable") {
                lock (gate) {
                    settings["networkEnabled"] = action == "networkEnable";
                    if (NetworkEnabled) settings["enabled"] = true;
                    SaveSettings();
                    if (NetworkEnabled) EnsureNetwork(); else StopNetwork();
                }
                return new { enabled = action == "networkEnable" };
            }
            if (action == "networkStatus") return NetworkRequest("status", "");
            if (action == "networkCode") return NetworkRequest("code", "");
            if (action == "deviceAccess") {
                lock (gate) {
                    object required;
                    if (request.TryGetValue("required", out required)) {
                        if (!(required is bool)) throw new ArgumentException("Invalid device-code policy");
                        if ((bool)required && !System.Text.RegularExpressions.Regex.IsMatch(Text(settings, "deviceCode"), "\\A[0-9]{8}\\z"))
                            throw new InvalidOperationException("请先联网获取本机设备码，再开启此选项。");
                        settings["requireDeviceCode"] = required; SaveSettings();
                    }
                    bool updating = Text(settings, "deviceCodeUpdating") == "True";
                    return new { required = Text(settings, "requireDeviceCode") == "True", code = updating ? "" : Text(settings, "deviceCode"), updating = updating };
                }
            }
            if (action == "deviceCode" || action == "deviceCodeRotate") {
                lock (gate) return DeviceCode(action == "deviceCodeRotate");
            }
            if (action == "networkApprove" || action == "networkRevoke") {
                string id = Text(request, "id");
                if (!System.Text.RegularExpressions.Regex.IsMatch(id, "\\A[0-9a-f]{24}\\z")) throw new ArgumentException("Invalid device ID");
                return NetworkRequest(action == "networkApprove" ? "approve" : "revoke", id);
            }
            if (action == "status") {
                lock (gate) return new { enabled = Enabled, running = IsRunning, ready = IsReady, port = 48789, name = Environment.MachineName, pid = IsRunning ? child.Id : 0, version = "2026.914.233613" };
            }
            if (action == "silentPolicy") {
                lock (gate) return SilentPolicyStore.HandlePipeRequest(settings, request, SaveSettings);
            }
            if (action == "enable" || action == "disable") {
                lock (gate) { settings["enabled"] = action == "enable"; SaveSettings(); if (!Enabled) { StopNetwork(); StopEngine(); } }
                return new { enabled = action == "enable" };
            }
            if (action == "lanPairings") return new { pairings = LanPairings() };
            if (action == "lanPairApprove" || action == "lanPairReject")
                return LanPairingControl.Decide(request, action == "lanPairApprove", PairingRequest);
            if (action == "pairings") {
                var result = (Dictionary<string, object>)EngineRequest("GET", "/api/pin", null);
                var entries = new List<object>();
                foreach (var pending in LanPairings()) entries.Add(pending);
                object legacy;
                if (result.TryGetValue("pairings", out legacy) && legacy is object[]) {
                    foreach (var item in (object[])legacy) {
                        var entry = item as Dictionary<string, object>;
                        if (entry != null && !System.Text.RegularExpressions.Regex.IsMatch(Text(entry, "name"), "\\AClipRelay-[0-9a-f]{32}\\z")) entries.Add(entry);
                    }
                }
                return new { pairings = entries.ToArray() };
            }
            if (action == "clients") {
                lock (gate) {
                    if (!Enabled || !IsReady) throw new InvalidOperationException("远控服务尚未就绪，请稍后重试。");
                    return HostClientsControl.Snapshot(clientViewId, ClientRequests());
                }
            }
            if (action == "pairReject") {
                string id = Text(request, "id");
                if (request.Count != 2 || !System.Text.RegularExpressions.Regex.IsMatch(id, "\\A[0-9a-fA-F]{32}\\z"))
                    throw new ArgumentException("Invalid pairing request");
                var result = EngineRequest("DELETE", "/api/pin", new { pairing_id = id }) as Dictionary<string, object>;
                object status;
                if (result == null || !result.TryGetValue("status", out status) || !(status is bool) || !(bool)status)
                    throw new InvalidOperationException("配对请求已改变或结束，请刷新后重试。");
                return new { status = true };
            }
            if (action == "pair") {
                string id = Text(request, "id"), pin = Text(request, "pin"), name = Text(request, "name");
                if (!System.Text.RegularExpressions.Regex.IsMatch(id, "\\A[0-9a-fA-F]{32}\\z") ||
                    !System.Text.RegularExpressions.Regex.IsMatch(pin, "\\A[0-9]{4}\\z") || name.Length < 1 || Encoding.UTF8.GetByteCount(name) > 128)
                    throw new ArgumentException("Invalid pairing request");
                return EngineRequest("POST", "/api/pin", new { pairing_id = id, pin = pin, name = name });
            }
            if (action == "unpair") {
                // Do not queue mutations behind a long stop or another revoke.
                // The bounded policy holds the lifecycle gate so its requests
                // cannot reach a replacement engine with the same stored cert.
                if (!Monitor.TryEnter(gate, 100)) throw new InvalidOperationException("远控服务正在处理其他操作，请稍后重试。");
                try {
                    if (!Enabled || !IsReady) throw new InvalidOperationException("远控服务尚未就绪，请稍后重试。");
                    return HostClientsControl.Revoke(request, clientViewId, ClientRequests());
                } finally { Monitor.Exit(gate); }
            }
            if (action == "disconnect") return EngineRequest("POST", "/api/apps/close", new { });
            throw new ArgumentException("Unknown action");
        }
        List<Dictionary<string, object>> LanPairings() {
            lock (gate) { if (!Enabled || !IsRunning) return new List<Dictionary<string, object>>(); }
            long now = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1)).TotalSeconds;
            return LanPairingControl.List(PairingRequest, now);
        }
        object PairingRequest(Dictionary<string, object> command) {
            Process expected;
            lock (gate) {
                if (!Enabled || !IsReady || focusChild == null || focusChild.HasExited)
                    throw new InvalidOperationException("远控服务尚未就绪，请稍后重试。");
                expected = Process.GetProcessById(focusChild.Id);
                try { IntPtr handle = expected.Handle; }
                catch { expected.Dispose(); throw; }
            }
            using (expected) return RelayIpc.RequestPairing(command, expected);
        }

        Func<string, string, object, object> ClientRequests() {
            return HostClientsControl.BoundedRequests(delegate(string method, string path, object body, int timeoutMs) {
                return EngineRequest(method, path, body, timeoutMs, 65536);
            });
        }
        object EngineRequest(string method, string path, object body, int timeoutMs = 20000, int replyLimit = 1024 * 1024) {
            string password;
            lock (gate) { if (!Enabled || !IsRunning) throw new InvalidOperationException("Remote desktop is not running"); password = Text(settings, "adminPassword"); }
            string certificatePath = Path.Combine(StateRoot, "cacert.pem");
            if (new FileInfo(certificatePath).Length > 16384) throw new InvalidDataException("Invalid local engine certificate");
            string pem = File.ReadAllText(certificatePath);
            string base64 = pem.Replace("-----BEGIN CERTIFICATE-----", "").Replace("-----END CERTIFICATE-----", "").Trim();
            return EngineAdmin.Request(password, Convert.FromBase64String(base64), method, path, body, timeoutMs, replyLimit);
        }
        public static int Main(string[] args) {
            if (args.Length == 1 && args[0] == "--clipboard-probe") return ClipboardExchange.Run();
            if (args.Length == 1 && args[0] == "--privacy-probe") return PrivacyScreenWorker.Run();
            if (args.Length == 1 && args[0] == "--audio-mute-recover") return AudioMuteRecovery.Run();
            if (args.Length == 1 && args[0] == "--audio-mute-probe") return AudioMuteProbe.Run(InputFocus.IsInteractiveDesktop);
            if (args.Length == 1 && args[0] == "--file-probe") return FileTransfer.Run();
            if (args.Length == 1 && args[0] == "--voice-probe") return VoiceInput.Run();
            if (args.Length == 1 && args[0] == "--wake-probe") return WakeProbe.Run();
            if (args.Length == 1 && args[0] == "--terminal-probe") return TerminalWorker.Run();
            if (args.Length == 1 && args[0] == "--herdr-probe") return HerdrWorker.Run();
            if (args.Length == 1 && args[0] == "--automation-probe") return AutomationWorker.Run();
            if (args.Length == 1 && args[0] == "--silent-probe") return SilentWorker.Run();
            if (args.Length == 1 && args[0] == "--voice-recover") return VoiceInput.Run(true);
            if (args.Length == 1 && args[0] == "--focus-probe") return InputFocus.Run();
            if (args.Length == 2 && args[0] == "--terminate") {
                uint pid;
                if (!UInt32.TryParse(args[1], out pid) || !Native.AttachConsole(pid)) return 1;
                Native.SetConsoleCtrlHandler(IntPtr.Zero, true);
                return Native.GenerateConsoleCtrlEvent(0, 0) ? 0 : 1;
            }
            ServiceBase.Run(new HostService()); return 0;
        }
    }

    internal static class Native {
        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)] struct StartupInfo {
            public int cb; public string reserved, desktop, title; public int x, y, xs, ys, xc, yc, fill, flags;
            public short show, reserved2; public IntPtr reservedPtr, stdin, stdout, stderr;
        }
        [StructLayout(LayoutKind.Sequential)] struct ProcessInfo { public IntPtr process, thread; public int pid, tid; }
        [StructLayout(LayoutKind.Sequential)] struct BasicLimit { public long processTime, jobTime; public uint flags; public UIntPtr minWs, maxWs; public uint active; public UIntPtr affinity; public uint priority, scheduling; }
        [StructLayout(LayoutKind.Sequential)] struct IoCounters { public ulong readOps, writeOps, otherOps, readBytes, writeBytes, otherBytes; }
        [StructLayout(LayoutKind.Sequential)] struct ExtendedLimit { public BasicLimit basic; public IoCounters io; public UIntPtr processMemory, jobMemory, peakProcess, peakJob; }
        [DllImport("kernel32.dll")] public static extern uint WTSGetActiveConsoleSessionId();
        [DllImport("kernel32.dll")] static extern IntPtr GetCurrentProcess();
        [DllImport("kernel32.dll", SetLastError = true)] public static extern bool CloseHandle(IntPtr handle);
        [DllImport("advapi32.dll", SetLastError = true)] static extern bool OpenProcessToken(IntPtr process, uint access, out IntPtr token);
        [DllImport("advapi32.dll", SetLastError = true)] static extern bool DuplicateTokenEx(IntPtr token, uint access, IntPtr attributes, int level, int type, out IntPtr duplicate);
        [DllImport("advapi32.dll", SetLastError = true)] static extern bool SetTokenInformation(IntPtr token, int cls, ref uint info, int length);
        [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern bool CreateProcessAsUser(IntPtr token, string app, StringBuilder command, IntPtr pa, IntPtr ta, bool inherit, uint flags, IntPtr env, string cwd, ref StartupInfo startup, out ProcessInfo info);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern IntPtr CreateJobObject(IntPtr attrs, string name);
        [DllImport("kernel32.dll", SetLastError = true)] static extern bool SetInformationJobObject(IntPtr job, int cls, ref ExtendedLimit info, uint length);
        [DllImport("kernel32.dll", SetLastError = true)] static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);
        [DllImport("kernel32.dll")] static extern uint ResumeThread(IntPtr thread);
        [DllImport("kernel32.dll")] static extern bool TerminateProcess(IntPtr process, uint code);
        [DllImport("kernel32.dll", SetLastError = true)] public static extern bool AttachConsole(uint pid);
        [DllImport("kernel32.dll")] public static extern bool SetConsoleCtrlHandler(IntPtr handler, bool add);
        [DllImport("kernel32.dll")] public static extern bool GenerateConsoleCtrlEvent(uint ctrl, uint group);
        static void Check(bool ok) { if (!ok) throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error()); }
        public static void StartInSession(string app, string command, string cwd, uint session, out Process process, out IntPtr job) {
            IntPtr original = IntPtr.Zero, token = IntPtr.Zero; ProcessInfo pi = new ProcessInfo();
            process = null; job = IntPtr.Zero;
            try {
                Check(OpenProcessToken(GetCurrentProcess(), 2, out original));
                Check(DuplicateTokenEx(original, 0xF01FF, IntPtr.Zero, 2, 1, out token));
                Check(SetTokenInformation(token, 12, ref session, 4));
                job = CreateJobObject(IntPtr.Zero, null); Check(job != IntPtr.Zero);
                var limits = new ExtendedLimit(); limits.basic.flags = 0x2000 | 0x800;
                Check(SetInformationJobObject(job, 9, ref limits, (uint)Marshal.SizeOf(limits)));
                var si = new StartupInfo(); si.cb = Marshal.SizeOf(si); si.desktop = "winsta0\\default";
                Check(CreateProcessAsUser(token, app, new StringBuilder(command), IntPtr.Zero, IntPtr.Zero, false, 0x08000000 | 0x400 | 4, IntPtr.Zero, cwd, ref si, out pi));
                Check(AssignProcessToJobObject(job, pi.process));
                process = Process.GetProcessById(pi.pid);
                if (ResumeThread(pi.thread) == UInt32.MaxValue) throw new System.ComponentModel.Win32Exception();
            } catch {
                if (pi.process != IntPtr.Zero) TerminateProcess(pi.process, 1);
                if (job != IntPtr.Zero) { CloseHandle(job); job = IntPtr.Zero; }
                throw;
            } finally {
                if (pi.thread != IntPtr.Zero) CloseHandle(pi.thread);
                if (pi.process != IntPtr.Zero) CloseHandle(pi.process);
                if (token != IntPtr.Zero) CloseHandle(token);
                if (original != IntPtr.Zero) CloseHandle(original);
            }
        }
    }
}
