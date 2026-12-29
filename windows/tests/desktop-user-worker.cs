using System;
using System.Linq;
using ClipRelay.Remote;

public static class DesktopUserWorkerTests {
    static void Check(bool condition, string message) {
        if (!condition) throw new Exception("FAIL: " + message);
    }

    static DesktopUserProcess.WtsSessionInfo Session(uint id, int state) {
        return new DesktopUserProcess.WtsSessionInfo { SessionId = id, WinStationName = IntPtr.Zero, State = state };
    }

    static void CheckSequence(uint[] actual, uint[] expected, string message) {
        Check(actual.SequenceEqual(expected), message + " (got [" + String.Join(",", actual) + "], expected [" + String.Join(",", expected) + "])");
    }

    static void TestAutomationRelaunchPolicy() {
        // SYSTEM must always drop to the desktop user (or fail closed if no shell/session).
        Check(DesktopUserProcess.ShouldRelaunchAutomation(true, true, false), "SYSTEM + unelevated shell must relaunch");
        Check(DesktopUserProcess.ShouldRelaunchAutomation(true, true, true), "SYSTEM + elevated shell must relaunch");
        Check(DesktopUserProcess.ShouldRelaunchAutomation(true, true, null), "SYSTEM + missing shell must relaunch and fail closed");

        // Built-in Administrator / UAC-disabled: spawned worker inherits elevated Explorer token
        // and must NOT re-enter RunWorker (which previously failed with Win32 error 1314 / exit 2).
        Check(!DesktopUserProcess.ShouldRelaunchAutomation(false, true, true), "elevated worker under elevated Explorer must not re-enter RunWorker");
        Check(!DesktopUserProcess.ShouldRelaunchAutomation(false, true, null), "elevated non-SYSTEM worker without shell window must not re-enter RunWorker");

        // Elevated dev/test caller under UAC (Explorer is unelevated) still drops to Explorer's token.
        Check(DesktopUserProcess.ShouldRelaunchAutomation(false, true, false), "elevated non-SYSTEM caller under unelevated Explorer must de-elevate");

        // Ordinary non-admin desktop worker never relaunches.
        Check(!DesktopUserProcess.ShouldRelaunchAutomation(false, false, false), "standard user must not relaunch");
        Check(!DesktopUserProcess.ShouldRelaunchAutomation(false, false, true), "standard user with elevated shell must not relaunch");
        Check(!DesktopUserProcess.ShouldRelaunchAutomation(false, false, null), "standard user without shell must not relaunch");

        // Silent worker mirrors the exact anti-1314 relaunch rules (SYSTEM always drops).
        Check(DesktopUserProcess.ShouldRelaunchSilent(true, true, false), "silent SYSTEM + unelevated shell must relaunch");
        Check(DesktopUserProcess.ShouldRelaunchSilent(true, true, true), "silent SYSTEM + elevated shell must relaunch");
        Check(DesktopUserProcess.ShouldRelaunchSilent(false, true, false), "silent elevated dev caller under unelevated Explorer must de-elevate");
        Check(!DesktopUserProcess.ShouldRelaunchSilent(false, true, true), "silent elevated worker under elevated Explorer must not re-enter RunWorker");
        Check(!DesktopUserProcess.ShouldRelaunchSilent(false, false, false), "silent standard user must not relaunch");
    }

    static void TestFallbackSessionSelection() {
        // Console priority preserved; ambiguous multi-active sessions are not added.
        CheckSequence(
            DesktopUserProcess.SelectFallbackSessions(1, 1, new[] { Session(0, 4), Session(1, 0), Session(2, 0) }),
            new uint[] { 1 },
            "console session retains priority and ambiguous multi-active sessions are skipped");

        // Session 0 caller tries console first, then unique active RDP session.
        CheckSequence(
            DesktopUserProcess.SelectFallbackSessions(0, 1, new[] { Session(0, 4), Session(1, 1), Session(2, 0) }),
            new uint[] { 1, 2 },
            "session 0 falls back to console then unique active RDP session");

        // Disconnected console falls back to unique active RDP session.
        CheckSequence(
            DesktopUserProcess.SelectFallbackSessions(1, 1, new[] { Session(0, 4), Session(1, 4), Session(2, 0) }),
            new uint[] { 1, 2 },
            "disconnected console falls back to unique active RDP session");

        // Multiple active non-console sessions fail closed (no arbitrary user selected).
        CheckSequence(
            DesktopUserProcess.SelectFallbackSessions(1, 1, new[] { Session(0, 4), Session(1, 4), Session(2, 0), Session(3, 0) }),
            new uint[] { 1 },
            "multiple active RDP sessions must fail closed");

        // No active console (0xFFFFFFFF) + single active RDP session selects that RDP session.
        CheckSequence(
            DesktopUserProcess.SelectFallbackSessions(0, uint.MaxValue, new[] { Session(0, 4), Session(2, 0) }),
            new uint[] { 2 },
            "headless host with single active RDP session selects it");

        // No active console + only disconnected/idle sessions or session 0 active selects nothing.
        CheckSequence(
            DesktopUserProcess.SelectFallbackSessions(0, uint.MaxValue, new[] { Session(0, 0), Session(2, 4), Session(3, 5) }),
            new uint[0],
            "disconnected, idle, or session-0 entries must not be selected");
    }

    public static int Main() {
        try {
            TestAutomationRelaunchPolicy();
            TestFallbackSessionSelection();
            Console.WriteLine("PASS: desktop-user worker relaunch and fallback session selection");
            return 0;
        } catch (Exception error) {
            Console.Error.WriteLine(error);
            return 1;
        }
    }
}
