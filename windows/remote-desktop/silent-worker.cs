using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Principal;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Web.Script.Serialization;

namespace ClipRelay.Remote {
    // Headless background silent worker (--silent-probe).
    // Zero WinForms, zero STA message loop, zero tray icon, zero IsInteractiveDesktop(),
    // zero SetForegroundWindow/SendInput calls.
    public sealed class SilentDispatcher : IDisposable {
        public const int MaxConcurrentExec = 4;
        public const int MaxOwnerExec = 2;
        public const int MaxFrameLength = 4 * 1024 * 1024;

        static readonly Regex Hex32 = new Regex("\\A[0-9a-f]{32}\\z", RegexOptions.Compiled);
        static readonly Regex Hex64 = new Regex("\\A[0-9a-f]{64}\\z", RegexOptions.Compiled);

        readonly string instance = Guid.NewGuid().ToString("N");
        readonly string elevation;
        readonly bool isElevated;
        readonly SilentFiles files;
        readonly SilentExec exec;
        readonly Action<string> writeLine;
        readonly object writeGate = new object();
        readonly object stateGate = new object();

        HashSet<string> owners = new HashSet<string>();
        SilentPolicy policy = SilentPolicy.DefaultDisabled();
        int activeExec;
        readonly Dictionary<string, int> ownerExec = new Dictionary<string, int>();
        readonly Dictionary<string, ActiveCall> activeCalls = new Dictionary<string, ActiveCall>();
        bool disposed;

        sealed class ActiveCall {
            public string Owner;
            public string Op;
            public CancellationTokenSource Cts;
        }

        public SilentDispatcher(string elevationLevel, Action<string> outputLine, SilentFiles fileOps = null) {
            isElevated = elevationLevel == "elevated-user";
            elevation = isElevated ? "elevated-user" : "standard-user";
            writeLine = outputLine;
            files = fileOps ?? new SilentFiles();
            exec = new SilentExec(files);
        }

        bool IsElevationBlocked(SilentPolicy p) {
            return isElevated && (p == null || !p.AllowElevatedUser);
        }

        static JavaScriptSerializer Json() {
            return new JavaScriptSerializer { MaxJsonLength = MaxFrameLength, RecursionLimit = 32 };
        }

        void Emit(object frame) {
            string line = Json().Serialize(frame);
            lock (writeGate) {
                writeLine(line);
            }
        }

        public void HandleLine(string line) {
            if (String.IsNullOrEmpty(line) || line.Length > MaxFrameLength) return;
            Dictionary<string, object> msg;
            try {
                msg = Json().DeserializeObject(line) as Dictionary<string, object>;
            } catch {
                return;
            }
            if (msg == null) return;
            object rawKind;
            string kind = msg.TryGetValue("kind", out rawKind) ? rawKind as string : null;
            if (kind == "sync") {
                HandleSync(msg);
                return;
            }
            if (kind == "cancel") {
                object rawId;
                string cancelId = msg.TryGetValue("id", out rawId) ? rawId as string : null;
                if (!String.IsNullOrEmpty(cancelId)) CancelCall(cancelId);
                return;
            }
            if (kind == "req") {
                HandleRequestFrame(msg);
            }
        }

        void HandleSync(Dictionary<string, object> msg) {
            var nextOwners = new HashSet<string>();
            object rawOwners;
            if (msg.TryGetValue("owners", out rawOwners) && rawOwners is object[]) {
                var arr = (object[])rawOwners;
                if (arr.Length <= 256) {
                    for (int i = 0; i < arr.Length; i++) {
                        string o = arr[i] as string;
                        if (o != null && Hex64.IsMatch(o)) nextOwners.Add(o);
                    }
                }
            }
            object rawPolicy;
            SilentPolicy nextPolicy = msg.TryGetValue("policy", out rawPolicy)
                ? SilentPolicyStore.ParseFromSyncMap(rawPolicy as Dictionary<string, object>)
                : SilentPolicy.DefaultDisabled();

            var toCancel = new List<CancellationTokenSource>();
            lock (stateGate) {
                owners = nextOwners;
                policy = nextPolicy;
                bool elevationBlocked = IsElevationBlocked(nextPolicy);
                foreach (var pair in activeCalls) {
                    bool ownerAllowed = nextOwners.Contains(pair.Value.Owner);
                    bool opAllowed = nextPolicy.Enabled || pair.Value.Op == "capabilities";
                    if (!ownerAllowed || !opAllowed || elevationBlocked) {
                        toCancel.Add(pair.Value.Cts);
                    }
                }
            }
            for (int i = 0; i < toCancel.Count; i++) {
                try { toCancel[i].Cancel(); } catch { }
            }
            Emit(new { kind = "sync_ack", ok = true, instance = instance });
        }

        void CancelCall(string id) {
            CancellationTokenSource cts = null;
            lock (stateGate) {
                ActiveCall call;
                if (activeCalls.TryGetValue(id, out call)) cts = call.Cts;
            }
            if (cts != null) {
                try { cts.Cancel(); } catch { }
            }
        }

        void HandleRequestFrame(Dictionary<string, object> msg) {
            object rawId, rawOwner, rawOp, rawParams;
            string id = msg.TryGetValue("id", out rawId) ? rawId as string : null;
            string owner = msg.TryGetValue("owner", out rawOwner) ? rawOwner as string : null;
            string op = msg.TryGetValue("op", out rawOp) ? rawOp as string : null;
            if (id == null || !Hex32.IsMatch(id)) return;
            if (owner == null || !Hex64.IsMatch(owner) || String.IsNullOrEmpty(op)) {
                EmitError(id, "SILENT_BAD_REQUEST");
                return;
            }
            Dictionary<string, object> p = null;
            if (msg.TryGetValue("params", out rawParams) && rawParams != null) {
                p = rawParams as Dictionary<string, object>;
                if (p == null) {
                    EmitError(id, "SILENT_BAD_REQUEST");
                    return;
                }
            } else {
                p = new Dictionary<string, object>();
            }

            SilentPolicy currentPolicy;
            var cts = new CancellationTokenSource();
            bool reservedExec = false;
            lock (stateGate) {
                if (disposed) {
                    EmitError(id, "SILENT_UNAVAILABLE");
                    return;
                }
                if (!owners.Contains(owner)) {
                    EmitError(id, "SILENT_UNPAIRED");
                    return;
                }
                currentPolicy = policy;
                if (op != "capabilities" && !currentPolicy.Enabled) {
                    EmitError(id, "SILENT_DISABLED");
                    return;
                }
                if (IsElevationBlocked(currentPolicy)) {
                    EmitError(id, "SILENT_ELEVATED_USER_BLOCKED");
                    return;
                }
                if (activeCalls.ContainsKey(id)) {
                    EmitError(id, "SILENT_BAD_REQUEST");
                    return;
                }
                if (op == "exec") {
                    int count;
                    ownerExec.TryGetValue(owner, out count);
                    if (activeExec >= MaxConcurrentExec || count >= MaxOwnerExec) {
                        EmitError(id, "SILENT_CAPACITY");
                        return;
                    }
                    activeExec++;
                    ownerExec[owner] = count + 1;
                    reservedExec = true;
                }
                activeCalls[id] = new ActiveCall { Owner = owner, Op = op, Cts = cts };
            }

            ThreadPool.QueueUserWorkItem(delegate {
                ExecuteRequest(id, owner, op, p, currentPolicy, cts, reservedExec);
            });
        }

        void ExecuteRequest(
            string id,
            string owner,
            string op,
            Dictionary<string, object> p,
            SilentPolicy currentPolicy,
            CancellationTokenSource cts,
            bool reservedExec) {
            try {
                // Re-check authorization & elevation after thread-pool scheduling and before any side effect.
                string preBlocked = null;
                lock (stateGate) {
                    if (!owners.Contains(owner)) preBlocked = "SILENT_UNPAIRED";
                    else if (op != "capabilities" && !policy.Enabled) preBlocked = "SILENT_DISABLED";
                    else if (IsElevationBlocked(policy)) preBlocked = "SILENT_ELEVATED_USER_BLOCKED";
                    else currentPolicy = policy;
                }
                if (preBlocked != null) {
                    EmitError(id, preBlocked);
                    return;
                }
                if (cts.IsCancellationRequested) {
                    EmitError(id, "SILENT_OUTCOME_UNKNOWN");
                    return;
                }

                object result;
                if (op == "capabilities") {
                    result = BuildCapabilities(currentPolicy);
                } else if (op == "exec") {
                    result = exec.Run(p, currentPolicy, cts.Token);
                } else if (op == "file.read") {
                    result = files.Read(p, currentPolicy, cts.Token);
                } else if (op == "file.write") {
                    result = files.Write(p, currentPolicy, cts.Token);
                } else if (op == "file.stat") {
                    result = files.Stat(p, currentPolicy, cts.Token);
                } else if (op == "file.list") {
                    result = files.List(p, currentPolicy, cts.Token);
                } else if (op == "file.hash") {
                    result = files.Hash(p, currentPolicy, cts.Token);
                } else {
                    throw new SilentFault("SILENT_BAD_REQUEST");
                }
                string blockedCode = null;
                lock (stateGate) {
                    if (!owners.Contains(owner)) blockedCode = "SILENT_UNPAIRED";
                    else if (op != "capabilities" && !policy.Enabled) blockedCode = "SILENT_DISABLED";
                    else if (IsElevationBlocked(policy)) blockedCode = "SILENT_ELEVATED_USER_BLOCKED";
                }
                if (blockedCode != null) {
                    EmitError(id, blockedCode);
                    return;
                }
                if (cts.IsCancellationRequested) {
                    EmitError(id, "SILENT_OUTCOME_UNKNOWN");
                    return;
                }
                Emit(new { kind = "res", id = id, ok = true, code = "", instance = instance, result = result });
            } catch (SilentFault f) {
                if (f.Code == "SILENT_CONFLICT" && f.ActualSha256 != null) {
                    Emit(new {
                        kind = "res",
                        id = id,
                        ok = false,
                        code = f.Code,
                        instance = instance,
                        result = new { actualSha256 = f.ActualSha256 }
                    });
                } else {
                    EmitError(id, f.Code);
                }
            } catch (UnauthorizedAccessException) {
                EmitError(id, "SILENT_ACCESS_DENIED");
            } catch (DirectoryNotFoundException) {
                EmitError(id, "SILENT_NOT_FOUND");
            } catch (FileNotFoundException) {
                EmitError(id, "SILENT_NOT_FOUND");
            } catch (PathTooLongException) {
                EmitError(id, "SILENT_BAD_PATH");
            } catch (Exception) {
                EmitError(id, "SILENT_OUTCOME_UNKNOWN");
            } finally {
                lock (stateGate) {
                    activeCalls.Remove(id);
                    if (reservedExec) {
                        if (activeExec > 0) activeExec--;
                        int count;
                        if (ownerExec.TryGetValue(owner, out count)) {
                            if (count <= 1) ownerExec.Remove(owner);
                            else ownerExec[owner] = count - 1;
                        }
                    }
                }
                cts.Dispose();
            }
        }

        object BuildCapabilities(SilentPolicy currentPolicy) {
            return new {
                protocol = 1,
                enabled = currentPolicy.Enabled,
                platform = "windows",
                arch = Environment.Is64BitOperatingSystem ? "amd64" : "386",
                elevation = elevation,
                shells = new[] { "powershell", "cmd" },
                ops = new[] { "capabilities", "exec", "file.read", "file.write", "file.stat", "file.list", "file.hash" },
                limits = new {
                    maxTimeoutMs = SilentExec.MaxTimeoutMs,
                    defaultTimeoutMs = SilentExec.DefaultTimeoutMs,
                    maxOutputBytes = SilentExec.MaxOutputBytes,
                    defaultOutputBytes = SilentExec.DefaultOutputBytes,
                    maxFileReadBytes = SilentFiles.MaxReadBytes,
                    maxFileWriteBytes = SilentFiles.MaxWriteBytes,
                    maxConcurrentExec = MaxConcurrentExec
                },
                policy = new {
                    mode = currentPolicy.Mode,
                    allowedRoots = currentPolicy.AllowedRoots ?? new string[0]
                }
            };
        }

        void EmitError(string id, string code) {
            Emit(new { kind = "res", id = id, ok = false, code = code, instance = instance });
        }

        public void Dispose() {
            var toCancel = new List<CancellationTokenSource>();
            lock (stateGate) {
                disposed = true;
                foreach (var call in activeCalls.Values) toCancel.Add(call.Cts);
            }
            for (int i = 0; i < toCancel.Count; i++) {
                try { toCancel[i].Cancel(); } catch { }
            }
            // Wait briefly for in-flight exec jobs to terminate cleanly.
            for (int i = 0; i < 40; i++) {
                lock (stateGate) {
                    if (activeCalls.Count == 0) break;
                }
                Thread.Sleep(50);
            }
        }
    }

    public static class SilentWorker {
        public static int Run() {
            bool isAdmin;
            using (var identity = WindowsIdentity.GetCurrent()) {
                if (identity.IsSystem) {
                    return DesktopUserProcess.RunWorker("--silent-probe", SilentPolicyStore.ReadAllowElevatedFromStateRoot());
                }
                isAdmin = new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator);
            }
            if (isAdmin) {
                bool? shellAdmin = DesktopUserProcess.TryGetShellAdministrator();
                if (DesktopUserProcess.ShouldRelaunchSilent(false, true, shellAdmin)) {
                    return DesktopUserProcess.RunWorker("--silent-probe", false);
                }
                if (!SilentPolicyStore.ReadAllowElevatedFromStateRoot()) {
                    Console.Error.WriteLine("DESKTOP_USER_WORKER elevated-shell 0");
                    return 2;
                }
            }

            Console.InputEncoding = new UTF8Encoding(false);
            Console.OutputEncoding = new UTF8Encoding(false);
            string elevation = isAdmin ? "elevated-user" : "standard-user";
            using (var dispatcher = new SilentDispatcher(elevation, delegate(string line) {
                Console.WriteLine(line);
                Console.Out.Flush();
            })) {
                string line;
                while ((line = Console.ReadLine()) != null) {
                    dispatcher.HandleLine(line);
                }
            }
            return 0;
        }
    }
}
