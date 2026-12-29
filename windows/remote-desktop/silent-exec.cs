using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Win32.SafeHandles;

namespace ClipRelay.Remote {
    public sealed class SilentExec {
        public const int MinTimeoutMs = 100;
        public const int DefaultTimeoutMs = 30000;
        public const int MaxTimeoutMs = 120000;
        public const int MinOutputBytes = 1024;
        public const int DefaultOutputBytes = 262144;
        public const int MaxOutputBytes = 1048576;
        public const int MaxStdinBytes = 262144;
        public const int MaxCommandBytes = 32768;
        public const int MaxArgvItems = 128;
        public const int MaxEnvKeys = 64;
        public const int MaxEnvValueBytes = 4096;
        public const int MaxEnvTotalBytes = 32768;

        static readonly Regex EnvKeyPattern = new Regex("\\A[A-Za-z_][A-Za-z0-9_]{0,127}\\z", RegexOptions.Compiled);

        static readonly HashSet<string> BlockedEnvKeys = new HashSet<string>(StringComparer.OrdinalIgnoreCase) {
            "LD_PRELOAD", "LD_LIBRARY_PATH", "LD_AUDIT",
            "DYLD_INSERT_LIBRARIES", "DYLD_LIBRARY_PATH", "DYLD_FRAMEWORK_PATH",
            "BASH_ENV", "ENV", "PROMPT_COMMAND", "IFS",
            "COMSPEC", "PATHEXT", "PSMODULEPATH"
        };

        static readonly HashSet<string> StrippedSessionEnvKeys = new HashSet<string>(StringComparer.OrdinalIgnoreCase) {
            "PROFILEPILOT_SESSION", "AGENT_BROWSER_SESSION",
            "CLAUDE_CODE_SESSION_ID", "CODEX_THREAD_ID"
        };

        static readonly object SpawnGate = new object();

        readonly SilentFiles files;

        [StructLayout(LayoutKind.Sequential)]
        struct SecurityAttributes {
            public int length;
            public IntPtr securityDescriptor;
            public bool inheritHandle;
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct StartupInfo {
            public int cb;
            public string reserved, desktop, title;
            public int x, y, xs, ys, xc, yc, fill, flags;
            public short show, reserved2;
            public IntPtr reservedPtr, stdin, stdout, stderr;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct ProcessInfo {
            public IntPtr process, thread;
            public uint pid, tid;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct BasicLimit {
            public long processTime, jobTime;
            public uint flags;
            public UIntPtr minWs, maxWs;
            public uint active;
            public UIntPtr affinity;
            public uint priority, scheduling;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct IoCounters {
            public ulong readOps, writeOps, otherOps, readBytes, writeBytes, otherBytes;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct ExtendedLimit {
            public BasicLimit basic;
            public IoCounters io;
            public UIntPtr processMemory, jobMemory, peakProcess, peakJob;
        }

        const uint CREATE_NO_WINDOW = 0x08000000;
        const uint CREATE_UNICODE_ENVIRONMENT = 0x00000400;
        const uint CREATE_SUSPENDED = 0x00000004;
        const uint STARTF_USESTDHANDLES = 0x00000100;
        const uint HANDLE_FLAG_INHERIT = 0x00000001;
        const uint JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE = 0x00002000;

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool CreatePipe(out IntPtr readPipe, out IntPtr writePipe, ref SecurityAttributes attrs, uint size);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool SetHandleInformation(IntPtr handle, uint mask, uint flags);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool CreateProcessW(
            string applicationName,
            StringBuilder commandLine,
            IntPtr processAttributes,
            IntPtr threadAttributes,
            bool inheritHandles,
            uint creationFlags,
            IntPtr environment,
            string currentDirectory,
            ref StartupInfo startupInfo,
            out ProcessInfo processInfo);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern IntPtr CreateJobObjectW(IntPtr attrs, string name);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool SetInformationJobObject(IntPtr job, int infoClass, ref ExtendedLimit info, uint length);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool TerminateJobObject(IntPtr job, uint exitCode);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern uint ResumeThread(IntPtr thread);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool TerminateProcess(IntPtr process, uint exitCode);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern uint WaitForSingleObject(IntPtr handle, uint milliseconds);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool GetExitCodeProcess(IntPtr handle, out uint code);

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool CloseHandle(IntPtr handle);

        public SilentExec(SilentFiles fileOps) {
            files = fileOps;
        }

        public static bool IsBlockedEnvKey(string key) {
            return key != null && BlockedEnvKeys.Contains(key);
        }

        public static string QuoteWindowsArg(string arg) {
            if (arg == null) return "\"\"";
            if (arg.Length == 0) return "\"\"";
            bool needsQuotes = false;
            for (int i = 0; i < arg.Length; i++) {
                char c = arg[i];
                if (c == ' ' || c == '\t' || c == '"') {
                    needsQuotes = true;
                    break;
                }
            }
            if (!needsQuotes) return arg;

            var sb = new StringBuilder();
            sb.Append('"');
            int backslashes = 0;
            for (int i = 0; i < arg.Length; i++) {
                char c = arg[i];
                if (c == '\\') {
                    backslashes++;
                } else if (c == '"') {
                    sb.Append('\\', backslashes * 2 + 1);
                    sb.Append('"');
                    backslashes = 0;
                } else {
                    if (backslashes > 0) {
                        sb.Append('\\', backslashes);
                        backslashes = 0;
                    }
                    sb.Append(c);
                }
            }
            if (backslashes > 0) sb.Append('\\', backslashes * 2);
            sb.Append('"');
            return sb.ToString();
        }

        public static void BuildCommandLine(Dictionary<string, object> p, out string applicationName, out string commandLine) {
            object rawArgv, rawShell, rawCommand;
            bool hasArgv = p.TryGetValue("argv", out rawArgv) && rawArgv != null;
            bool hasShell = p.TryGetValue("shell", out rawShell) && rawShell != null;
            bool hasCommand = p.TryGetValue("command", out rawCommand) && rawCommand != null;

            if (hasArgv == hasCommand) throw new SilentFault("SILENT_BAD_REQUEST");
            if (hasArgv && hasShell) throw new SilentFault("SILENT_BAD_REQUEST");
            if (hasCommand && !hasShell) throw new SilentFault("SILENT_BAD_REQUEST");

            if (hasArgv) {
                var arr = rawArgv as object[];
                if (arr == null || arr.Length < 1 || arr.Length > MaxArgvItems) throw new SilentFault("SILENT_BAD_REQUEST");
                int totalBytes = 0;
                var parts = new string[arr.Length];
                for (int i = 0; i < arr.Length; i++) {
                    string s = arr[i] as string;
                    if (s == null || s.IndexOf('\0') >= 0) throw new SilentFault("SILENT_BAD_REQUEST");
                    if (i == 0 && String.IsNullOrWhiteSpace(s)) throw new SilentFault("SILENT_BAD_REQUEST");
                    totalBytes += Encoding.UTF8.GetByteCount(s);
                    if (totalBytes > MaxCommandBytes) throw new SilentFault("SILENT_BAD_REQUEST");
                    parts[i] = QuoteWindowsArg(s);
                }
                applicationName = null;
                commandLine = String.Join(" ", parts);
                return;
            }

            string shell = rawShell as string;
            string command = rawCommand as string;
            if (String.IsNullOrEmpty(shell) || String.IsNullOrEmpty(command) || command.IndexOf('\0') >= 0 || Encoding.UTF8.GetByteCount(command) > MaxCommandBytes) {
                throw new SilentFault("SILENT_BAD_REQUEST");
            }
            string systemRoot = Environment.GetEnvironmentVariable("SystemRoot");
            if (String.IsNullOrEmpty(systemRoot)) systemRoot = "C:\\Windows";
            if (shell == "powershell") {
                applicationName = Path.Combine(systemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
                string encoded = Convert.ToBase64String(Encoding.Unicode.GetBytes(command));
                commandLine = QuoteWindowsArg(applicationName) + " -NoProfile -NonInteractive -WindowStyle Hidden -EncodedCommand " + encoded;
                return;
            }
            if (shell == "cmd") {
                applicationName = Path.Combine(systemRoot, "System32", "cmd.exe");
                commandLine = QuoteWindowsArg(applicationName) + " /d /s /c \"" + command + "\"";
                return;
            }
            throw new SilentFault("SILENT_BAD_REQUEST");
        }

        static Dictionary<string, string> BuildEnvironment(Dictionary<string, object> p) {
            var env = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (DictionaryEntry entry in Environment.GetEnvironmentVariables()) {
                string k = entry.Key as string;
                string v = entry.Value as string;
                if (String.IsNullOrEmpty(k) || v == null) continue;
                if (StrippedSessionEnvKeys.Contains(k)) continue;
                env[k] = v;
            }

            object rawEnv;
            if (p.TryGetValue("env", out rawEnv) && rawEnv != null) {
                var overrides = rawEnv as Dictionary<string, object>;
                if (overrides == null || overrides.Count > MaxEnvKeys) throw new SilentFault("SILENT_BAD_REQUEST");
                int totalBytes = 0;
                foreach (var pair in overrides) {
                    string key = pair.Key;
                    string val = pair.Value as string;
                    if (String.IsNullOrEmpty(key) || val == null || !EnvKeyPattern.IsMatch(key) || val.IndexOf('\0') >= 0) {
                        throw new SilentFault("SILENT_BAD_REQUEST");
                    }
                    if (BlockedEnvKeys.Contains(key)) {
                        throw new SilentFault("SILENT_ENV_BLOCKED");
                    }
                    int valBytes = Encoding.UTF8.GetByteCount(val);
                    if (valBytes > MaxEnvValueBytes) throw new SilentFault("SILENT_BAD_REQUEST");
                    totalBytes += Encoding.UTF8.GetByteCount(key) + valBytes;
                    if (totalBytes > MaxEnvTotalBytes) throw new SilentFault("SILENT_BAD_REQUEST");
                    env[key] = val;
                }
            }
            return env;
        }

        static IntPtr AllocUnicodeEnvBlock(Dictionary<string, string> env) {
            var keys = new List<string>(env.Keys);
            keys.Sort(StringComparer.OrdinalIgnoreCase);
            var sb = new StringBuilder();
            for (int i = 0; i < keys.Count; i++) {
                sb.Append(keys[i]).Append('=').Append(env[keys[i]]).Append('\0');
            }
            sb.Append('\0');
            byte[] bytes = Encoding.Unicode.GetBytes(sb.ToString());
            IntPtr ptr = Marshal.AllocHGlobal(bytes.Length);
            Marshal.Copy(bytes, 0, ptr, bytes.Length);
            return ptr;
        }

        static byte[] ParseStdin(Dictionary<string, object> p) {
            object rawText, rawBase64;
            bool hasText = p.TryGetValue("stdin", out rawText) && rawText != null;
            bool hasBase64 = p.TryGetValue("stdinBase64", out rawBase64) && rawBase64 != null;
            if (hasText && hasBase64) throw new SilentFault("SILENT_BAD_REQUEST");
            if (!hasText && !hasBase64) return null;
            byte[] data;
            if (hasText) {
                string s = rawText as string;
                if (s == null) throw new SilentFault("SILENT_BAD_REQUEST");
                data = new UTF8Encoding(false).GetBytes(s);
            } else {
                string b64 = rawBase64 as string;
                if (b64 == null) throw new SilentFault("SILENT_BAD_REQUEST");
                try { data = Convert.FromBase64String(b64); }
                catch (FormatException) { throw new SilentFault("SILENT_BAD_REQUEST"); }
            }
            if (data.Length > MaxStdinBytes) throw new SilentFault("SILENT_BAD_REQUEST");
            return data;
        }

        static int ParseBoundedInt(Dictionary<string, object> p, string key, int fallback, int min, int max) {
            object raw;
            if (!p.TryGetValue(key, out raw) || raw == null) return fallback;
            if (!(raw is int)) throw new SilentFault("SILENT_BAD_REQUEST");
            int val = (int)raw;
            if (val < min || val > max) throw new SilentFault("SILENT_BAD_REQUEST");
            return val;
        }

        sealed class BoundedDrainResult {
            public byte[] Data;
            public long TotalBytes;
            public bool Truncated;
        }

        static BoundedDrainResult DrainPipe(IntPtr handle, int limit) {
            var ms = new MemoryStream();
            long total = 0;
            bool truncated = false;
            using (var safe = new SafeFileHandle(handle, true))
            using (var stream = new FileStream(safe, FileAccess.Read, 4096, false)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = stream.Read(buf, 0, buf.Length)) > 0) {
                    total += n;
                    int remain = limit - (int)ms.Length;
                    if (remain > 0) {
                        int take = Math.Min(remain, n);
                        ms.Write(buf, 0, take);
                        if (take < n) truncated = true;
                    } else {
                        truncated = true;
                    }
                }
            }
            return new BoundedDrainResult { Data = ms.ToArray(), TotalBytes = total, Truncated = truncated };
        }

        public object Run(Dictionary<string, object> p, SilentPolicy policy, CancellationToken cancellation) {
            if (cancellation.IsCancellationRequested) throw new SilentFault("SILENT_OUTCOME_UNKNOWN");
            string appName, cmdLine;
            BuildCommandLine(p, out appName, out cmdLine);

            object rawCwd;
            string cwdInput = null;
            if (p.TryGetValue("cwd", out rawCwd) && rawCwd != null) {
                if (!(rawCwd is string)) throw new SilentFault("SILENT_BAD_REQUEST");
                cwdInput = (string)rawCwd;
            }
            string cwd = files.ValidateDirectoryForExec(cwdInput, policy);

            var env = BuildEnvironment(p);
            byte[] stdinBytes = ParseStdin(p);
            int timeoutMs = ParseBoundedInt(p, "timeoutMs", DefaultTimeoutMs, MinTimeoutMs, MaxTimeoutMs);
            int maxOutputBytes = ParseBoundedInt(p, "maxOutputBytes", DefaultOutputBytes, MinOutputBytes, MaxOutputBytes);

            string encoding = "utf8";
            object rawEnc;
            if (p.TryGetValue("encoding", out rawEnc) && rawEnc != null) {
                encoding = rawEnc as string;
                if (encoding != "utf8" && encoding != "base64") throw new SilentFault("SILENT_BAD_REQUEST");
            }

            IntPtr stdinRead = IntPtr.Zero, stdinWrite = IntPtr.Zero;
            IntPtr stdoutRead = IntPtr.Zero, stdoutWrite = IntPtr.Zero;
            IntPtr stderrRead = IntPtr.Zero, stderrWrite = IntPtr.Zero;
            IntPtr job = IntPtr.Zero, envPtr = IntPtr.Zero;
            ProcessInfo pi = new ProcessInfo();
            bool stdoutOwnedByDrain = false, stderrOwnedByDrain = false;

            var sw = Stopwatch.StartNew();
            try {
                job = CreateJobObjectW(IntPtr.Zero, null);
                if (job == IntPtr.Zero) throw new SilentFault("SILENT_UNAVAILABLE");
                var limits = new ExtendedLimit();
                limits.basic.flags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
                if (!SetInformationJobObject(job, 9, ref limits, (uint)Marshal.SizeOf(limits))) {
                    throw new SilentFault("SILENT_UNAVAILABLE");
                }

                envPtr = AllocUnicodeEnvBlock(env);

                // Serialize only inheritable-pipe creation + CreateProcessW + closing child ends
                // so concurrent commands can NEVER cross-inherit each other's pipe write handles.
                lock (SpawnGate) {
                    if (cancellation.IsCancellationRequested) throw new SilentFault("SILENT_OUTCOME_UNKNOWN");
                    try {
                        var sa = new SecurityAttributes {
                            length = Marshal.SizeOf(typeof(SecurityAttributes)),
                            securityDescriptor = IntPtr.Zero,
                            inheritHandle = true
                        };
                        if (!CreatePipe(out stdinRead, out stdinWrite, ref sa, 0) ||
                            !CreatePipe(out stdoutRead, out stdoutWrite, ref sa, 0) ||
                            !CreatePipe(out stderrRead, out stderrWrite, ref sa, 0)) {
                            throw new SilentFault("SILENT_UNAVAILABLE");
                        }
                        // Parent ends must NOT be inherited by child.
                        SetHandleInformation(stdinWrite, HANDLE_FLAG_INHERIT, 0);
                        SetHandleInformation(stdoutRead, HANDLE_FLAG_INHERIT, 0);
                        SetHandleInformation(stderrRead, HANDLE_FLAG_INHERIT, 0);

                        var si = new StartupInfo {
                            cb = Marshal.SizeOf(typeof(StartupInfo)),
                            flags = (int)STARTF_USESTDHANDLES,
                            stdin = stdinRead,
                            stdout = stdoutWrite,
                            stderr = stderrWrite
                        };

                        bool created = CreateProcessW(
                            appName,
                            new StringBuilder(cmdLine),
                            IntPtr.Zero,
                            IntPtr.Zero,
                            true,
                            CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT | CREATE_SUSPENDED,
                            envPtr,
                            cwd,
                            ref si,
                            out pi);
                        if (!created) {
                            int winErr = Marshal.GetLastWin32Error();
                            if (winErr == 2 || winErr == 3) throw new SilentFault("SILENT_NOT_FOUND");
                            if (winErr == 5) throw new SilentFault("SILENT_ACCESS_DENIED");
                            throw new SilentFault("SILENT_BAD_REQUEST");
                        }
                    } finally {
                        // Always close child-side inheritable ends BEFORE releasing SpawnGate.
                        if (stdinRead != IntPtr.Zero) { CloseHandle(stdinRead); stdinRead = IntPtr.Zero; }
                        if (stdoutWrite != IntPtr.Zero) { CloseHandle(stdoutWrite); stdoutWrite = IntPtr.Zero; }
                        if (stderrWrite != IntPtr.Zero) { CloseHandle(stderrWrite); stderrWrite = IntPtr.Zero; }
                    }
                }

                if (!AssignProcessToJobObject(job, pi.process)) {
                    TerminateProcess(pi.process, 1);
                    throw new SilentFault("SILENT_UNAVAILABLE");
                }

                bool timedOut = false;
                bool cancelled = false;
                Task stdinTask;
                Task<BoundedDrainResult> outTask;
                Task<BoundedDrainResult> errTask;

                // Register cancellation BEFORE resuming the suspended process so revocation
                // occurring before or concurrently with ResumeThread cannot execute user code.
                using (var cancelReg = cancellation.Register(delegate() {
                    IntPtr activeJob = job;
                    if (activeJob != IntPtr.Zero) {
                        try { TerminateJobObject(activeJob, 1); } catch { }
                    }
                })) {
                    if (cancellation.IsCancellationRequested) {
                        TerminateProcess(pi.process, 1);
                        throw new SilentFault("SILENT_OUTCOME_UNKNOWN");
                    }
                    if (ResumeThread(pi.thread) == UInt32.MaxValue) {
                        TerminateProcess(pi.process, 1);
                        throw new SilentFault("SILENT_UNAVAILABLE");
                    }
                    CloseHandle(pi.thread); pi.thread = IntPtr.Zero;

                    // Feed stdin asynchronously and close pipe immediately.
                    IntPtr localStdinWrite = stdinWrite;
                    stdinWrite = IntPtr.Zero;
                    stdinTask = Task.Run(delegate() {
                        using (var safe = new SafeFileHandle(localStdinWrite, true))
                        using (var s = new FileStream(safe, FileAccess.Write, 4096, false)) {
                            try {
                                if (stdinBytes != null && stdinBytes.Length > 0) {
                                    s.Write(stdinBytes, 0, stdinBytes.Length);
                                    s.Flush();
                                }
                            } catch { }
                        }
                    });

                    stdoutOwnedByDrain = true;
                    stderrOwnedByDrain = true;
                    IntPtr localStdout = stdoutRead; stdoutRead = IntPtr.Zero;
                    IntPtr localStderr = stderrRead; stderrRead = IntPtr.Zero;

                    outTask = Task.Run(delegate() { return DrainPipe(localStdout, maxOutputBytes); });
                    errTask = Task.Run(delegate() { return DrainPipe(localStderr, maxOutputBytes); });

                    int remaining = timeoutMs;
                    while (true) {
                        if (cancellation.IsCancellationRequested) {
                            cancelled = true;
                            TerminateJobObject(job, 1);
                            break;
                        }
                        uint slice = (uint)Math.Min(remaining, 100);
                        uint wait = WaitForSingleObject(pi.process, slice);
                        if (wait == 0) break;
                        remaining = timeoutMs - (int)sw.ElapsedMilliseconds;
                        if (remaining <= 0) {
                            timedOut = true;
                            TerminateJobObject(job, 1);
                            WaitForSingleObject(pi.process, 2000);
                            break;
                        }
                    }
                }

                // Close job handle to ensure every child/grandchild in the job is gone.
                CloseHandle(job); job = IntPtr.Zero;

                bool pipesDrained = Task.WaitAll(new Task[] { outTask, errTask }, 5000);
                Task.WaitAll(new Task[] { stdinTask }, 1000);
                sw.Stop();

                if (cancelled) throw new SilentFault("SILENT_OUTCOME_UNKNOWN");
                // Never silently return exitCode=0 with fabricated empty output if pipe EOF was lost.
                if (!timedOut && (!pipesDrained || !outTask.IsCompleted || !errTask.IsCompleted)) {
                    throw new SilentFault("SILENT_OUTCOME_UNKNOWN");
                }

                BoundedDrainResult outRes = outTask.IsCompleted ? outTask.Result : new BoundedDrainResult { Data = new byte[0] };
                BoundedDrainResult errRes = errTask.IsCompleted ? errTask.Result : new BoundedDrainResult { Data = new byte[0] };

                object exitCodeObj = null;
                if (!timedOut) {
                    uint code;
                    if (GetExitCodeProcess(pi.process, out code)) {
                        exitCodeObj = unchecked((int)code);
                    }
                }

                string stdoutStr = encoding == "base64"
                    ? Convert.ToBase64String(outRes.Data)
                    : Encoding.UTF8.GetString(outRes.Data);
                string stderrStr = encoding == "base64"
                    ? Convert.ToBase64String(errRes.Data)
                    : Encoding.UTF8.GetString(errRes.Data);

                return new {
                    exitCode = exitCodeObj,
                    timedOut = timedOut,
                    durationMs = sw.ElapsedMilliseconds,
                    stdout = stdoutStr,
                    stderr = stderrStr,
                    stdoutBytes = outRes.TotalBytes,
                    stderrBytes = errRes.TotalBytes,
                    stdoutTruncated = outRes.Truncated,
                    stderrTruncated = errRes.Truncated,
                    encoding = encoding,
                    cwd = cwd
                };
            } finally {
                if (job != IntPtr.Zero) {
                    try { TerminateJobObject(job, 1); } catch { }
                    CloseHandle(job);
                }
                if (pi.thread != IntPtr.Zero) CloseHandle(pi.thread);
                if (pi.process != IntPtr.Zero) CloseHandle(pi.process);
                if (envPtr != IntPtr.Zero) Marshal.FreeHGlobal(envPtr);
                if (stdinRead != IntPtr.Zero) CloseHandle(stdinRead);
                if (stdinWrite != IntPtr.Zero) CloseHandle(stdinWrite);
                if (!stdoutOwnedByDrain && stdoutRead != IntPtr.Zero) CloseHandle(stdoutRead);
                if (stdoutWrite != IntPtr.Zero) CloseHandle(stdoutWrite);
                if (!stderrOwnedByDrain && stderrRead != IntPtr.Zero) CloseHandle(stderrRead);
                if (stderrWrite != IntPtr.Zero) CloseHandle(stderrWrite);
            }
        }
    }
}
