using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Security.Principal;
using System.Text;

namespace ClipRelay.Remote {
    // Called by a SYSTEM helper already running in the interactive session.
    // Interactive probes inherit anonymous standard-I/O handles; standalone
    // audio recovery inherits none. No filesystem work occurs before the child
    // has inherited the desktop user's restricted token.
    internal static class DesktopUserProcess {
        [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)] struct Startup {
            public int cb; public string reserved, desktop, title;
            public int x, y, width, height, xc, yc, fill, flags;
            public short show, reserved2; public IntPtr reservedPtr, stdin, stdout, stderr;
        }
        [StructLayout(LayoutKind.Sequential)] struct ProcessInfo { public IntPtr process, thread; public uint pid, tid; }
        [StructLayout(LayoutKind.Sequential)] struct BasicLimit { public long processTime, jobTime; public uint flags; public UIntPtr minWs, maxWs; public uint active; public UIntPtr affinity; public uint priority, scheduling; }
        [StructLayout(LayoutKind.Sequential)] struct IoCounters { public ulong readOps, writeOps, otherOps, readBytes, writeBytes, otherBytes; }
        [StructLayout(LayoutKind.Sequential)] struct ExtendedLimit { public BasicLimit basic; public IoCounters io; public UIntPtr processMemory, jobMemory, peakProcess, peakJob; }
        [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)] internal struct WtsSessionInfo {
            public uint SessionId;
            public IntPtr WinStationName;
            public int State;
        }
        [DllImport("user32.dll")] static extern IntPtr GetShellWindow();
        [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr window, out uint pid);
        [DllImport("advapi32.dll", SetLastError=true)] static extern bool OpenProcessToken(IntPtr process, uint access, out IntPtr token);
        [DllImport("advapi32.dll", SetLastError=true)] static extern bool GetTokenInformation(IntPtr token, int infoClass, IntPtr info, int length, out int returnLength);
        [DllImport("advapi32.dll", SetLastError=true)] static extern bool DuplicateTokenEx(IntPtr token, uint access, IntPtr attributes, int level, int type, out IntPtr duplicate);
        [DllImport("advapi32.dll", CharSet=CharSet.Unicode, SetLastError=true)] static extern bool CreateProcessAsUser(IntPtr token, string app, StringBuilder command, IntPtr processAttributes, IntPtr threadAttributes, bool inherit, uint flags, IntPtr env, string cwd, ref Startup startup, out ProcessInfo info);
        [DllImport("advapi32.dll", CharSet=CharSet.Unicode, SetLastError=true)] static extern bool CreateProcessWithTokenW(IntPtr token,uint logonFlags,string app,StringBuilder command,uint flags,IntPtr env,string cwd,ref Startup startup,out ProcessInfo info);
        [DllImport("wtsapi32.dll", SetLastError=true)] static extern bool WTSQueryUserToken(uint sessionId, out IntPtr token);
        [DllImport("wtsapi32.dll", CharSet=CharSet.Unicode, SetLastError=true)] static extern bool WTSEnumerateSessions(IntPtr server, int reserved, int version, out IntPtr sessions, out int count);
        [DllImport("wtsapi32.dll")] static extern void WTSFreeMemory(IntPtr memory);
        [DllImport("userenv.dll", SetLastError=true)] static extern bool CreateEnvironmentBlock(out IntPtr env, IntPtr token, bool inherit);
        [DllImport("userenv.dll")] static extern bool DestroyEnvironmentBlock(IntPtr env);
        [DllImport("kernel32.dll")] static extern uint WTSGetActiveConsoleSessionId();
        [DllImport("kernel32.dll")] static extern IntPtr GetStdHandle(int kind);
        [DllImport("kernel32.dll")] static extern bool SetHandleInformation(IntPtr handle, uint mask, uint flags);
        [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr handle);
        [DllImport("kernel32.dll")] static extern uint WaitForSingleObject(IntPtr handle, uint milliseconds);
        [DllImport("kernel32.dll")] static extern bool GetExitCodeProcess(IntPtr handle, out uint code);
        [DllImport("kernel32.dll", CharSet=CharSet.Unicode)] static extern IntPtr CreateJobObject(IntPtr attrs, string name);
        [DllImport("kernel32.dll")] static extern bool SetInformationJobObject(IntPtr job, int kind, ref ExtendedLimit limits, uint size);
        [DllImport("kernel32.dll")] static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);
        [DllImport("kernel32.dll")] static extern uint ResumeThread(IntPtr thread);
        [DllImport("kernel32.dll")] static extern bool TerminateProcess(IntPtr process, uint code);

        public static int RunFileWorker() {
            return RunWorker("--file-probe");
        }

        // SYSTEM must always drop to the interactive desktop user. A non-SYSTEM
        // elevated caller (e.g. a dev/test shell under UAC) drops only when the
        // desktop shell itself is unelevated; when Explorer runs elevated (built-in
        // Administrator or UAC disabled), re-entering RunWorker would fail with 1314.
        internal static bool ShouldRelaunchAutomation(bool isSystem, bool isAdministrator, bool? shellIsAdministrator) {
            if (isSystem) return true;
            return isAdministrator && shellIsAdministrator == false;
        }

        internal static bool ShouldRelaunchSilent(bool isSystem, bool isAdministrator, bool? shellIsAdministrator) {
            if (isSystem) return true;
            return isAdministrator && shellIsAdministrator == false;
        }

        internal static bool ShouldRelaunchAutomation() {
            using (var identity = WindowsIdentity.GetCurrent()) {
                if (identity.IsSystem) return true;
                if (!new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator)) return false;
                return ShouldRelaunchAutomation(false, true, TryGetShellAdministrator());
            }
        }

        internal static bool? TryGetShellAdministrator() {
            IntPtr token = IntPtr.Zero;
            try {
                uint pid; GetWindowThreadProcessId(GetShellWindow(), out pid);
                if (pid == 0) return null;
                using (var shell = Process.GetProcessById((int)pid)) {
                    if (shell.SessionId != Process.GetCurrentProcess().SessionId) return null;
                    if (!OpenProcessToken(shell.Handle, 0x0008, out token)) return null;
                }
                using (var identity = new WindowsIdentity(token)) {
                    if (identity.IsSystem) return null;
                    return new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator);
                }
            } catch {
                return null;
            } finally {
                if (token != IntPtr.Zero) CloseHandle(token);
            }
        }

        // Preserve current/console session priority; fall back to a non-console
        // active interactive session (e.g. RDP) only when uniquely identifiable.
        internal static uint[] SelectFallbackSessions(uint currentSessionId, uint consoleSessionId, IEnumerable<WtsSessionInfo> sessions) {
            var candidates = new List<uint>();
            if (currentSessionId != 0 && currentSessionId != uint.MaxValue) candidates.Add(currentSessionId);
            if (consoleSessionId != 0 && consoleSessionId != uint.MaxValue && !candidates.Contains(consoleSessionId))
                candidates.Add(consoleSessionId);
            if (sessions != null) {
                uint uniqueActive = uint.MaxValue;
                int activeCount = 0;
                foreach (var session in sessions) {
                    if (session.SessionId == 0 || session.SessionId == uint.MaxValue || session.State != 0) continue;
                    if (activeCount == 0 || uniqueActive != session.SessionId) {
                        uniqueActive = session.SessionId;
                        activeCount++;
                    }
                }
                if (activeCount == 1 && !candidates.Contains(uniqueActive)) candidates.Add(uniqueActive);
            }
            return candidates.ToArray();
        }

        static IntPtr PreferLinkedLimitedToken(IntPtr token) {
            IntPtr buffer = IntPtr.Zero;
            try {
                int size;
                buffer = Marshal.AllocHGlobal(4);
                // TokenElevationType (18) == TokenElevationTypeFull (2): prefer its linked unelevated token.
                if (!GetTokenInformation(token, 18, buffer, 4, out size) || Marshal.ReadInt32(buffer) != 2) return token;
                Marshal.FreeHGlobal(buffer); buffer = IntPtr.Zero;
                int linkedSize = IntPtr.Size;
                buffer = Marshal.AllocHGlobal(linkedSize);
                if (!GetTokenInformation(token, 19, buffer, linkedSize, out size)) return token;
                IntPtr linked = Marshal.ReadIntPtr(buffer);
                if (linked == IntPtr.Zero) return token;
                using (var identity = new WindowsIdentity(linked)) {
                    if (!identity.IsSystem && !new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator)) {
                        CloseHandle(token);
                        return linked;
                    }
                }
                CloseHandle(linked);
                return token;
            } catch {
                return token;
            } finally {
                if (buffer != IntPtr.Zero) Marshal.FreeHGlobal(buffer);
            }
        }

        static bool TryOpenSessionUserToken(out IntPtr token) {
            token = IntPtr.Zero;
            WtsSessionInfo[] sessions = new WtsSessionInfo[0];
            IntPtr buffer; int count;
            if (WTSEnumerateSessions(IntPtr.Zero, 0, 1, out buffer, out count)) {
                try {
                    int stride = Marshal.SizeOf(typeof(WtsSessionInfo));
                    sessions = new WtsSessionInfo[count];
                    for (int i = 0; i < count; i++)
                        sessions[i] = (WtsSessionInfo)Marshal.PtrToStructure(new IntPtr(buffer.ToInt64() + (long)i * stride), typeof(WtsSessionInfo));
                } finally {
                    WTSFreeMemory(buffer);
                }
            }
            uint currentSession = (uint)Process.GetCurrentProcess().SessionId;
            uint consoleSession = WTSGetActiveConsoleSessionId();
            foreach (uint sessionId in SelectFallbackSessions(currentSession, consoleSession, sessions)) {
                if (WTSQueryUserToken(sessionId, out token) && token != IntPtr.Zero) {
                    token = PreferLinkedLimitedToken(token);
                    return true;
                }
            }
            return false;
        }

        static int WorkerFailure(string argument,string stage) {
            if(argument=="--terminal-probe" || argument=="--automation-probe" || argument=="--herdr-probe" || argument=="--silent-probe")Console.Error.WriteLine("DESKTOP_USER_WORKER "+stage+" "+Marshal.GetLastWin32Error());
            return 2;
        }

        public static int RunWorker(string argument, bool allowElevatedUser = false) {
            if (argument != "--file-probe" && argument != "--clipboard-probe" && argument != "--privacy-probe" && argument != "--audio-mute-probe" && argument != "--audio-mute-recover" && argument != "--terminal-probe" && argument != "--automation-probe" && argument != "--herdr-probe" && argument != "--silent-probe") throw new ArgumentException("Unknown desktop worker");
            IntPtr original = IntPtr.Zero, token = IntPtr.Zero, environment = IntPtr.Zero, job = IntPtr.Zero;
            var info = new ProcessInfo();
            try {
                uint pid; GetWindowThreadProcessId(GetShellWindow(), out pid);
                if (pid != 0) {
                    using (var shell = Process.GetProcessById((int)pid))
                        if (!OpenProcessToken(shell.Handle, 0x000A, out original)) return WorkerFailure(argument,"token");
                } else {
                    bool isSystem;
                    using (var current = WindowsIdentity.GetCurrent()) isSystem = current.IsSystem;
                    if (!isSystem || !TryOpenSessionUserToken(out original)) return WorkerFailure(argument,"shell");
                }
                using (var shellIdentity = new WindowsIdentity(original)) {
                    if (shellIdentity.IsSystem) return WorkerFailure(argument,"system-shell");
                    // Terminal shells must not inherit an elevated Explorer token,
                    // even on installations with UAC disabled.
                    if ((argument == "--terminal-probe" || argument == "--herdr-probe") &&
                        new WindowsPrincipal(shellIdentity).IsInRole(WindowsBuiltInRole.Administrator))
                        return WorkerFailure(argument,"elevated-shell");
                    if (argument == "--silent-probe" &&
                        new WindowsPrincipal(shellIdentity).IsInRole(WindowsBuiltInRole.Administrator) &&
                        !allowElevatedUser)
                        return WorkerFailure(argument,"elevated-shell");
                }
                if (!DuplicateTokenEx(original, 0xF01FF, IntPtr.Zero, 2, 1, out token) ||
                    !CreateEnvironmentBlock(out environment, token, false)) return WorkerFailure(argument,"environment");
                bool stdio = argument != "--audio-mute-recover";
                var startup = new Startup { cb = Marshal.SizeOf(typeof(Startup)), desktop = @"winsta0\default",
                    flags = stdio ? 0x100 : 0, stdin = stdio ? GetStdHandle(-10) : IntPtr.Zero,
                    stdout = stdio ? GetStdHandle(-11) : IntPtr.Zero, stderr = stdio ? GetStdHandle(-12) : IntPtr.Zero };
                if (stdio) {
                    if (!SetHandleInformation(startup.stdin, 1, 1) || !SetHandleInformation(startup.stdout, 1, 1)) return WorkerFailure(argument,"stdio");
                    if (!SetHandleInformation(startup.stderr, 1, 1)) startup.stderr = startup.stdout;
                }
                // A timed-out probe must not leave an orphan holding stdout open.
                // The non-inherited job handle also kills the child if this wrapper dies.
                job = CreateJobObject(IntPtr.Zero, null);
                var limits = new ExtendedLimit(); limits.basic.flags = 0x2000;
                if (job == IntPtr.Zero || !SetInformationJobObject(job, 9, ref limits, (uint)Marshal.SizeOf(limits))) return WorkerFailure(argument,"job");
                string executable = typeof(DesktopUserProcess).Assembly.Location;
                bool created=CreateProcessAsUser(token, executable, new StringBuilder("\"" + executable + "\" " + argument),
                    IntPtr.Zero, IntPtr.Zero, stdio, 0x08000404, environment, Path.GetDirectoryName(executable), ref startup, out info);
                if(!created && pid!=0 && (argument=="--terminal-probe" || argument=="--automation-probe" || argument=="--herdr-probe" || argument=="--silent-probe") && Marshal.GetLastWin32Error()==1314) {
                    // An elevated user test/development host lacks the SYSTEM
                    // primary-token assignment privilege. Use the same limited
                    // shell token, still suspended and in a kill-on-close job.
                    using(var identity=WindowsIdentity.GetCurrent())
                    using(var shell=Process.GetProcessById((int)pid))
                        if(!identity.IsSystem && shell.SessionId==Process.GetCurrentProcess().SessionId)
                            created=CreateProcessWithTokenW(token,0,executable,new StringBuilder("\""+executable+"\" "+argument),
                                0x08000404,environment,Path.GetDirectoryName(executable),ref startup,out info);
                }
                if(!created)return WorkerFailure(argument,"create");
                if (!AssignProcessToJobObject(job, info.process) || ResumeThread(info.thread) == UInt32.MaxValue) {
                    int result=WorkerFailure(argument,"assign-resume");TerminateProcess(info.process,2);return result;
                }
                WaitForSingleObject(info.process, UInt32.MaxValue);
                uint code; return GetExitCodeProcess(info.process, out code) ? (int)code : 2;
            } finally {
                if (job != IntPtr.Zero) CloseHandle(job);
                if (info.thread != IntPtr.Zero) CloseHandle(info.thread);
                if (info.process != IntPtr.Zero) CloseHandle(info.process);
                if (environment != IntPtr.Zero) DestroyEnvironmentBlock(environment);
                if (token != IntPtr.Zero) CloseHandle(token);
                if (original != IntPtr.Zero) CloseHandle(original);
            }
        }
    }
}
