using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using ClipRelay.Remote;

public static class SilentWorkerTests {
    static readonly JavaScriptSerializer Json = new JavaScriptSerializer { MaxJsonLength = 4 * 1024 * 1024, RecursionLimit = 32 };

    static void Check(bool condition, string message) {
        if (!condition) throw new Exception("FAIL: " + message);
    }

    static void ExpectFault(Action action, string expectedCode, string message) {
        try {
            action();
        } catch (SilentFault f) {
            Check(f.Code == expectedCode, message + " (expected " + expectedCode + ", got " + f.Code + ")");
            return;
        }
        throw new Exception("FAIL: " + message + " (no SilentFault thrown)");
    }

    static string Sha256Utf8(string text) {
        using (var sha = SHA256.Create()) {
            return BitConverter.ToString(sha.ComputeHash(new UTF8Encoding(false).GetBytes(text))).Replace("-", "").ToLowerInvariant();
        }
    }

    static Dictionary<string, object> AsMap(object value) {
        return Json.Deserialize<Dictionary<string, object>>(Json.Serialize(value));
    }

    static void TestPolicyFailClosedAndPipeUpdates(string root) {
        string path = Path.Combine(root, "service.json");
        File.WriteAllText(path, "{\"enabled\":true}", new UTF8Encoding(false));
        SilentPolicy p = SilentPolicyStore.LoadFromServiceJson(path);
        Check(!p.Enabled && !p.AllowElevatedUser && p.Mode == "full" && p.AllowedRoots.Length == 0, "default service.json must disable silent");

        File.WriteAllText(path, "{\"silentEnabled\":true}", new UTF8Encoding(false));
        p = SilentPolicyStore.LoadFromServiceJson(path);
        Check(p.Enabled && !p.AllowElevatedUser && p.Mode == "full", "silentEnabled=true defaults to full and allowElevatedUser=false");

        File.WriteAllText(path, "{\"silentEnabled\":true,\"silentAllowedRoots\":[\"C:\\\\work\"]}", new UTF8Encoding(false));
        p = SilentPolicyStore.LoadFromServiceJson(path);
        Check(p.Enabled && p.Mode == "scoped" && p.AllowedRoots.Length == 1, "allowedRoots switches default mode to scoped");

        File.WriteAllText(path, "{\"silentEnabled\":\"true\"}", new UTF8Encoding(false));
        Check(!SilentPolicyStore.LoadFromServiceJson(path).Enabled, "string silentEnabled must fail closed");

        var settings = new Dictionary<string, object> { { "enabled", true }, { "silentEnabled", false } };
        int saves = 0;

        // P1 #2: Invalid policy update MUST NOT mutate in-memory settings before validation fails.
        bool invalidThrew = false;
        try {
            SilentPolicyStore.HandlePipeRequest(settings, new Dictionary<string, object> {
                { "action", "silentPolicy" },
                { "enabled", true },
                { "mode", "invalid-mode" }
            }, delegate { saves++; });
        } catch (ArgumentException) {
            invalidThrew = true;
        }
        Check(invalidThrew && saves == 0 && (bool)settings["silentEnabled"] == false && !settings.ContainsKey("silentMode"),
            "invalid policy update must not mutate live in-memory settings");

        // P1 #2: Save failure MUST roll back in-memory settings.
        bool saveFailedThrew = false;
        try {
            SilentPolicyStore.HandlePipeRequest(settings, new Dictionary<string, object> {
                { "action", "silentPolicy" },
                { "enabled", true },
                { "mode", "full" }
            }, delegate { throw new IOException("simulated disk failure"); });
        } catch (IOException) {
            saveFailedThrew = true;
        }
        Check(saveFailedThrew && (bool)settings["silentEnabled"] == false && !settings.ContainsKey("silentMode"),
            "save failure must roll back in-memory settings");

        var res = AsMap(SilentPolicyStore.HandlePipeRequest(settings, new Dictionary<string, object> {
            { "action", "silentPolicy" },
            { "enabled", true },
            { "allowElevatedUser", true },
            { "mode", "full" }
        }, delegate { saves++; }));
        Check(saves == 1 && (bool)res["enabled"] && (bool)res["allowElevatedUser"], "pipe silentPolicy update persists");

        // Regression: JavaScriptSerializer.Deserialize<Dictionary<string, object>> yields ArrayList for JSON arrays.
        var pipeScopedReq = Json.Deserialize<Dictionary<string, object>>("{\"action\":\"silentPolicy\",\"enabled\":true,\"allowedRoots\":[\"C:\\\\work\"]}");
        var pipeScopedSettings = new Dictionary<string, object> { { "enabled", true } };
        var pipeScopedRes = AsMap(SilentPolicyStore.HandlePipeRequest(pipeScopedSettings, pipeScopedReq, delegate { }));
        Check((bool)pipeScopedRes["enabled"] && (string)pipeScopedRes["mode"] == "scoped" && ((IList)pipeScopedRes["allowedRoots"]).Count == 1,
            "pipe silentPolicy ArrayList allowedRoots switches default mode to scoped");
    }

    static void TestFilesAtomicOptimisticLockAndSecurity(string root) {
        string blockedDir = Path.Combine(root, "BlockedClipRelay");
        string workDir = Path.Combine(root, "work");
        string outsideDir = Path.Combine(root, "outside");
        Directory.CreateDirectory(blockedDir);
        Directory.CreateDirectory(workDir);
        Directory.CreateDirectory(outsideDir);
        File.WriteAllText(Path.Combine(blockedDir, "cakey.pem"), "SECRET_KEY");
        File.WriteAllText(Path.Combine(outsideDir, "secret.txt"), "OUTSIDE");

        var files = new SilentFiles(new[] { blockedDir }, workDir);
        var fullPolicy = new SilentPolicy { Enabled = true, Mode = "full", AllowedRoots = new string[0] };
        var scopedPolicy = new SilentPolicy { Enabled = true, Mode = "scoped", AllowedRoots = new[] { workDir } };

        // Hard-blocked ClipRelay state directory rejected even in full mode.
        ExpectFault(delegate {
            files.Read(new Dictionary<string, object> { { "path", Path.Combine(blockedDir, "cakey.pem") } }, fullPolicy);
        }, "SILENT_PATH_DENIED", "blocked dir read must be denied in full mode");

        // Scoped mode rejects outside path.
        ExpectFault(delegate {
            files.Read(new Dictionary<string, object> { { "path", Path.Combine(outsideDir, "secret.txt") } }, scopedPolicy);
        }, "SILENT_PATH_DENIED", "outside path must be denied in scoped mode");

        // Reserved DOS names, ADS, and UNC paths rejected.
        ExpectFault(delegate {
            files.Read(new Dictionary<string, object> { { "path", Path.Combine(workDir, "CON.txt") } }, fullPolicy);
        }, "SILENT_BAD_PATH", "DOS device name rejected");
        ExpectFault(delegate {
            files.Read(new Dictionary<string, object> { { "path", Path.Combine(workDir, "a.txt:ads") } }, fullPolicy);
        }, "SILENT_BAD_PATH", "ADS rejected");
        ExpectFault(delegate {
            files.Read(new Dictionary<string, object> { { "path", "\\\\server\\share\\a.txt" } }, fullPolicy);
        }, "SILENT_PATH_DENIED", "UNC rejected");

        // Create-only + atomic write + optimistic lock baseSha256 + conflict.
        string target = Path.Combine(workDir, "sub", "hello.txt");
        var w1 = AsMap(files.Write(new Dictionary<string, object> {
            { "path", target },
            { "content", "v1-content" },
            { "createOnly", true },
            { "createParents", true }
        }, scopedPolicy));
        Check((bool)w1["created"] && (string)w1["sha256"] == Sha256Utf8("v1-content"), "createOnly write created file");

        ExpectFault(delegate {
            files.Write(new Dictionary<string, object> {
                { "path", target },
                { "content", "v2" },
                { "createOnly", true }
            }, scopedPolicy);
        }, "SILENT_FILE_EXISTS", "createOnly rejects existing file");

        // Stale baseSha256 returns SILENT_CONFLICT with actualSha256 and leaves file intact.
        try {
            files.Write(new Dictionary<string, object> {
                { "path", target },
                { "content", "stale" },
                { "baseSha256", new string('0', 64) }
            }, scopedPolicy);
            throw new Exception("expected conflict");
        } catch (SilentFault f) {
            Check(f.Code == "SILENT_CONFLICT" && f.ActualSha256 == Sha256Utf8("v1-content"), "conflict returns actualSha256");
        }
        Check(File.ReadAllText(target) == "v1-content", "failed conflict write left target untouched");
        Check(Directory.GetFiles(Path.GetDirectoryName(target), ".cliprelay-silent-*.tmp").Length == 0, "no temp files left behind");

        // Matching baseSha256 succeeds.
        var w2 = AsMap(files.Write(new Dictionary<string, object> {
            { "path", target },
            { "content", "v2-updated" },
            { "baseSha256", Sha256Utf8("v1-content") }
        }, scopedPolicy));
        Check(!(bool)w2["created"] && (string)w2["previousSha256"] == Sha256Utf8("v1-content"), "CAS write updated file");

        // Read, stat, hash, list round-trip.
        var r = AsMap(files.Read(new Dictionary<string, object> { { "path", target } }, scopedPolicy));
        Check((string)r["content"] == "v2-updated" && (bool)r["eof"], "file.read matches");
        var h = AsMap(files.Hash(new Dictionary<string, object> { { "path", target } }, scopedPolicy));
        Check((string)h["sha256"] == Sha256Utf8("v2-updated"), "file.hash matches");
        var st = AsMap(files.Stat(new Dictionary<string, object> { { "path", target } }, scopedPolicy));
        Check((bool)st["exists"] && (string)st["kind"] == "file", "file.stat matches");
        var ls = AsMap(files.List(new Dictionary<string, object> { { "path", Path.GetDirectoryName(target) } }, scopedPolicy));
        Check(((IList)ls["entries"]).Count == 1, "file.list matches");

        // NTFS junction escape defense (including file.stat with followSymlinks=true — Minor #7).
        string junction = Path.Combine(workDir, "escape-link");
        var mk = Process.Start(new ProcessStartInfo("cmd.exe", "/c mklink /J \"" + junction + "\" \"" + outsideDir + "\"") {
            UseShellExecute = false, CreateNoWindow = true
        });
        mk.WaitForExit(5000);
        if (mk.ExitCode == 0 && Directory.Exists(junction)) {
            ExpectFault(delegate {
                files.Read(new Dictionary<string, object> { { "path", Path.Combine(junction, "secret.txt") } }, scopedPolicy);
            }, "SILENT_LINK_NOT_ALLOWED", "junction read rejected");
            ExpectFault(delegate {
                files.Write(new Dictionary<string, object> { { "path", Path.Combine(junction, "pwn.txt") }, { "content", "x" } }, scopedPolicy);
            }, "SILENT_LINK_NOT_ALLOWED", "junction write rejected");
            ExpectFault(delegate {
                files.Stat(new Dictionary<string, object> { { "path", Path.Combine(junction, "secret.txt") }, { "followSymlinks", true } }, scopedPolicy);
            }, "SILENT_PATH_DENIED", "followSymlinks stat escaping scoped root must be denied");
            Directory.Delete(junction);
        }

        // P1 #3: Concurrent baseSha256 writes MUST serialize cleanly with 1 success and 1 SILENT_CONFLICT.
        string raceTarget = Path.Combine(workDir, "race.txt");
        File.WriteAllText(raceTarget, "initial", new UTF8Encoding(false));
        string initialSha = Sha256Utf8("initial");
        int succeeded = 0, conflicted = 0;
        string winnerSha = null, conflictActual = null;
        var barrier = new ManualResetEventSlim(false);
        var t1 = new Thread(delegate() {
            barrier.Wait();
            try {
                var r1 = AsMap(files.Write(new Dictionary<string, object> {
                    { "path", raceTarget }, { "content", "writer-A" }, { "baseSha256", initialSha }
                }, scopedPolicy));
                Interlocked.Increment(ref succeeded);
                winnerSha = (string)r1["sha256"];
            } catch (SilentFault f) {
                if (f.Code == "SILENT_CONFLICT") {
                    Interlocked.Increment(ref conflicted);
                    conflictActual = f.ActualSha256;
                }
            }
        });
        var t2 = new Thread(delegate() {
            barrier.Wait();
            try {
                var r2 = AsMap(files.Write(new Dictionary<string, object> {
                    { "path", raceTarget }, { "content", "writer-B" }, { "baseSha256", initialSha }
                }, scopedPolicy));
                Interlocked.Increment(ref succeeded);
                winnerSha = (string)r2["sha256"];
            } catch (SilentFault f) {
                if (f.Code == "SILENT_CONFLICT") {
                    Interlocked.Increment(ref conflicted);
                    conflictActual = f.ActualSha256;
                }
            }
        });
        t1.Start(); t2.Start(); barrier.Set();
        t1.Join(5000); t2.Join(5000);
        Check(succeeded == 1 && conflicted == 1, "concurrent baseSha256 writes must produce 1 winner and 1 SILENT_CONFLICT");
        Check(conflictActual == winnerSha, "conflict actualSha256 must match winning write");

        // P1 #4: Revocation/cancellation after temp file flush aborts commit and cleans up temp file.
        string cancelTarget = Path.Combine(workDir, "cancel-target.txt");
        File.WriteAllText(cancelTarget, "untouched", new UTF8Encoding(false));
        using (var cts = new CancellationTokenSource()) {
            var hookedFiles = new SilentFiles(new[] { blockedDir }, workDir);
            hookedFiles.BeforeCommitHook = delegate { cts.Cancel(); };
            ExpectFault(delegate {
                hookedFiles.Write(new Dictionary<string, object> {
                    { "path", cancelTarget }, { "content", "must-not-commit" }
                }, scopedPolicy, cts.Token);
            }, "SILENT_OUTCOME_UNKNOWN", "cancelled write after temp flush must abort before commit");
        }
        Check(File.ReadAllText(cancelTarget) == "untouched", "cancelled write must leave target file untouched");
        Check(Directory.GetFiles(workDir, ".cliprelay-silent-*.tmp").Length == 0, "cancelled write must remove temp file");
    }

    static void TestExecHeadlessEnvBlocklistAndJobTreeKill(string root) {
        var files = new SilentFiles(null, root);
        var exec = new SilentExec(files);
        var policy = new SilentPolicy { Enabled = true, Mode = "full", AllowedRoots = new string[0] };

        // Regression: BuildCommandLine accepts ArrayList argv from JavaScriptSerializer.Deserialize<Dictionary<string, object>>.
        string parsedApp, parsedCmd;
        SilentExec.BuildCommandLine(
            Json.Deserialize<Dictionary<string, object>>("{\"argv\":[\"cmd.exe\",\"/c\",\"echo\",\"ok\"]}"),
            out parsedApp, out parsedCmd);
        Check(parsedApp == null && parsedCmd == "cmd.exe /c echo ok", "ArrayList argv accepted by BuildCommandLine");

        // Blocked env vars rejected.
        ExpectFault(delegate {
            exec.Run(new Dictionary<string, object> {
                { "argv", new object[] { "cmd.exe", "/c", "echo hi" } },
                { "env", new Dictionary<string, object> { { "COMSPEC", "C:\\evil.exe" } } }
            }, policy, CancellationToken.None);
        }, "SILENT_ENV_BLOCKED", "COMSPEC override rejected");

        // Basic argv execution + stdout + exitCode 0.
        var ok = AsMap(exec.Run(new Dictionary<string, object> {
            { "shell", "cmd" },
            { "command", "echo silent-ok" },
            { "cwd", root }
        }, policy, CancellationToken.None));
        Check((int)ok["exitCode"] == 0 && !(bool)ok["timedOut"] && ((string)ok["stdout"]).Contains("silent-ok"), "cmd shell exec succeeded");

        // Output truncation drains child without deadlock.
        var trunc = AsMap(exec.Run(new Dictionary<string, object> {
            { "shell", "powershell" },
            { "command", "[Console]::Write('A' * 5000)" },
            { "cwd", root },
            { "maxOutputBytes", 1024 }
        }, policy, CancellationToken.None));
        Check((int)trunc["exitCode"] == 0 && (bool)trunc["stdoutTruncated"] && ((string)trunc["stdout"]).Length == 1024, "bounded output truncated cleanly");

        // Timeout terminates entire process tree via Job Object (grandchild ping dies).
        string pidFile = Path.Combine(root, "grandchild.pid");
        var timed = AsMap(exec.Run(new Dictionary<string, object> {
            { "shell", "powershell" },
            { "command", "$p = Start-Process -FilePath ping.exe -ArgumentList '-t','127.0.0.1' -WindowStyle Hidden -PassThru; Set-Content -Path '" + pidFile.Replace("'", "''") + "' -Value $p.Id; Start-Sleep -Seconds 30" },
            { "cwd", root },
            { "timeoutMs", 2500 }
        }, policy, CancellationToken.None));
        Check((bool)timed["timedOut"] && timed["exitCode"] == null, "timeout returned timedOut=true and null exitCode");
        if (File.Exists(pidFile)) {
            int gpid;
            if (Int32.TryParse(File.ReadAllText(pidFile).Trim(), out gpid)) {
                Thread.Sleep(300);
                bool alive = true;
                try { Process.GetProcessById(gpid); } catch { alive = false; }
                Check(!alive, "grandchild PID " + gpid + " must be terminated by Job Object");
            }
        }

        // P1-B: Pre-cancelled token must abort BEFORE spawning/resuming child (zero side effects).
        string neverCreated = Path.Combine(root, "must-not-exist.txt");
        using (var preCancelled = new CancellationTokenSource()) {
            preCancelled.Cancel();
            ExpectFault(delegate {
                exec.Run(new Dictionary<string, object> {
                    { "shell", "cmd" },
                    { "command", "echo pwn > \"" + neverCreated + "\"" },
                    { "cwd", root }
                }, policy, preCancelled.Token);
            }, "SILENT_OUTCOME_UNKNOWN", "pre-cancelled exec must abort before spawn/resume");
        }
        Check(!File.Exists(neverCreated), "pre-cancelled exec must not produce side effects");

        // P1 #6: Concurrent long command + short commands must never cross-inherit pipes or lose stdout.
        var longDone = new ManualResetEventSlim(false);
        var longThread = new Thread(delegate() {
            try {
                exec.Run(new Dictionary<string, object> {
                    { "shell", "powershell" },
                    { "command", "Start-Sleep -Milliseconds 3500; Write-Output long-done" },
                    { "cwd", root },
                    { "timeoutMs", 10000 }
                }, policy, CancellationToken.None);
            } finally { longDone.Set(); }
        });
        longThread.Start();
        var shortErrors = new List<string>();
        var shortThreads = new Thread[6];
        for (int i = 0; i < shortThreads.Length; i++) {
            int idx = i;
            shortThreads[i] = new Thread(delegate() {
                string marker = "CONCURRENT_OK_" + idx;
                var res = AsMap(exec.Run(new Dictionary<string, object> {
                    { "shell", "cmd" },
                    { "command", "echo " + marker },
                    { "cwd", root },
                    { "timeoutMs", 10000 }
                }, policy, CancellationToken.None));
                if ((int)res["exitCode"] != 0 || !((string)res["stdout"]).Contains(marker)) {
                    lock (shortErrors) shortErrors.Add("short " + idx + " lost stdout: " + res["stdout"]);
                }
            });
            shortThreads[i].Start();
        }
        for (int i = 0; i < shortThreads.Length; i++) shortThreads[i].Join(12000);
        Check(shortErrors.Count == 0, "concurrent exec lost output: " + String.Join("; ", shortErrors));
        Check(longDone.Wait(12000), "long concurrent exec finished");
    }

    static void TestDispatcherMultiplexAndRevocation(string root) {
        var outputs = new List<Dictionary<string, object>>();
        var sync = new ManualResetEventSlim(false);
        var resEvent = new ManualResetEventSlim(false);
        string owner = new string('a', 64);

        using (var dispatcher = new SilentDispatcher("standard-user", delegate(string line) {
            var map = Json.Deserialize<Dictionary<string, object>>(line);
            lock (outputs) outputs.Add(map);
            if ((string)map["kind"] == "sync_ack") sync.Set();
            if ((string)map["kind"] == "res") resEvent.Set();
        }, new SilentFiles(null, root))) {
            dispatcher.HandleLine(Json.Serialize(new {
                kind = "sync",
                owners = new[] { owner },
                policy = new { enabled = true, mode = "full", allowedRoots = new string[0], allowElevatedUser = false }
            }));
            Check(sync.Wait(3000), "sync_ack received");

            string reqId = new string('b', 32);
            dispatcher.HandleLine(Json.Serialize(new {
                kind = "req",
                id = reqId,
                owner = owner,
                op = "capabilities",
                @params = new Dictionary<string, object>()
            }));
            Check(resEvent.Wait(3000), "capabilities response received");
        }

        // P1 #1: Revoking silentAllowElevatedUser on a running elevated worker must immediately block requests.
        var elevOutputs = new List<Dictionary<string, object>>();
        var elevSync = new ManualResetEventSlim(false);
        var elevRes = new ManualResetEventSlim(false);
        using (var elev = new SilentDispatcher("elevated-user", delegate(string line) {
            var map = Json.Deserialize<Dictionary<string, object>>(line);
            lock (elevOutputs) elevOutputs.Add(map);
            if ((string)map["kind"] == "sync_ack") elevSync.Set();
            if ((string)map["kind"] == "res") elevRes.Set();
        }, new SilentFiles(null, root))) {
            elev.HandleLine(Json.Serialize(new {
                kind = "sync",
                owners = new[] { owner },
                policy = new { enabled = true, mode = "full", allowedRoots = new string[0], allowElevatedUser = true }
            }));
            Check(elevSync.Wait(3000), "elevated initial sync_ack");

            elev.HandleLine(Json.Serialize(new {
                kind = "req",
                id = new string('c', 32),
                owner = owner,
                op = "capabilities",
                @params = new Dictionary<string, object>()
            }));
            Check(elevRes.Wait(3000), "elevated capabilities allowed while opted in");
            lock (elevOutputs) Check((bool)elevOutputs[elevOutputs.Count - 1]["ok"], "elevated capabilities ok=true");

            // Flip allowElevatedUser -> false without restarting worker.
            elevSync.Reset();
            elevRes.Reset();
            elev.HandleLine(Json.Serialize(new {
                kind = "sync",
                owners = new[] { owner },
                policy = new { enabled = true, mode = "full", allowedRoots = new string[0], allowElevatedUser = false }
            }));
            Check(elevSync.Wait(3000), "elevated revoke sync_ack");

            elev.HandleLine(Json.Serialize(new {
                kind = "req",
                id = new string('d', 32),
                owner = owner,
                op = "file.stat",
                @params = new Dictionary<string, object> { { "path", root } }
            }));
            Check(elevRes.Wait(3000), "elevated revoked response received");
            lock (elevOutputs) {
                var last = elevOutputs[elevOutputs.Count - 1];
                Check(!(bool)last["ok"] && (string)last["code"] == "SILENT_ELEVATED_USER_BLOCKED",
                    "running elevated worker must fail closed with SILENT_ELEVATED_USER_BLOCKED after revocation");
            }
        }
    }

    public static int Main() {
        string root = Path.Combine(Path.GetTempPath(), "cliprelay-silent-test-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(root);
        try {
            TestPolicyFailClosedAndPipeUpdates(root);
            TestFilesAtomicOptimisticLockAndSecurity(root);
            TestExecHeadlessEnvBlocklistAndJobTreeKill(root);
            TestDispatcherMultiplexAndRevocation(root);
            Console.WriteLine("PASS: silent worker policy, files, exec, Job Object cleanup, and multiplexer");
            return 0;
        } catch (Exception e) {
            Console.Error.WriteLine(e);
            return 1;
        } finally {
            try { if (Directory.Exists(root)) Directory.Delete(root, true); } catch { }
        }
    }
}
