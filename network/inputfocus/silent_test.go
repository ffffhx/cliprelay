package inputfocus

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"testing"
	"time"
)

func buildSilentFixture(t *testing.T) string {
	t.Helper()
	executable := filepath.Join(t.TempDir(), "silent-fixture")
	if runtime.GOOS == "windows" {
		executable += ".exe"
	}
	buildCtx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	if out, err := exec.CommandContext(buildCtx, "go", "build", "-o", executable, "./testdata/silent-fixture").CombinedOutput(); err != nil {
		t.Fatalf("build silent fixture: %v\n%s", err, out)
	}
	return executable
}

func writeSilentServiceConfig(t *testing.T, path string, config map[string]any) {
	t.Helper()
	b, err := json.Marshal(config)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, b, 0600); err != nil {
		t.Fatal(err)
	}
}

func TestLoadSilentPolicyFailClosedDefaults(t *testing.T) {
	dir := t.TempDir()
	missing := filepath.Join(dir, "missing.json")
	if p := loadSilentPolicy(missing); p.Enabled || p.AllowElevatedUser || p.Mode != silentModeFull || len(p.AllowedRoots) != 0 {
		t.Fatalf("missing config must default closed: %+v", p)
	}

	cfg := filepath.Join(dir, "service.json")
	writeSilentServiceConfig(t, cfg, map[string]any{"enabled": true})
	if p := loadSilentPolicy(cfg); p.Enabled || p.AllowElevatedUser {
		t.Fatalf("omitted silentEnabled must default false: %+v", p)
	}

	writeSilentServiceConfig(t, cfg, map[string]any{"silentEnabled": true})
	if p := loadSilentPolicy(cfg); !p.Enabled || p.Mode != silentModeFull || p.AllowElevatedUser || len(p.AllowedRoots) != 0 {
		t.Fatalf("opt-in silentEnabled=true must default to full & allowElevatedUser=false: %+v", p)
	}

	writeSilentServiceConfig(t, cfg, map[string]any{
		"silentEnabled":      true,
		"silentAllowedRoots": []string{`C:\Users\dev\works`},
	})
	if p := loadSilentPolicy(cfg); !p.Enabled || p.Mode != silentModeScoped || len(p.AllowedRoots) != 1 {
		t.Fatalf("non-empty silentAllowedRoots without explicit mode must default to scoped: %+v", p)
	}

	for _, bad := range []string{
		`{"silentEnabled":"true"}`,
		`{"silentEnabled":true,"silentMode":"wildcard"}`,
		`{"silentEnabled":true,"silentAllowElevatedUser":"yes"}`,
		`{"silentEnabled":true,"silentAllowedRoots":["ok","bad\u0000root"]}`,
		`{invalid`,
	} {
		if err := os.WriteFile(cfg, []byte(bad), 0600); err != nil {
			t.Fatal(err)
		}
		if p := loadSilentPolicy(cfg); p.Enabled {
			t.Fatalf("malformed policy %s must fail closed, got %+v", bad, p)
		}
	}
}

func TestSilentDefaultDisabledAndUnpairedPrecedence(t *testing.T) {
	dir := t.TempDir()
	clients := filepath.Join(dir, "clients.json")
	policyPath := filepath.Join(dir, "service.json")
	filePairing(t, clients, []byte("alice"))
	writeSilentServiceConfig(t, policyPath, map[string]any{"enabled": true})

	control := newSilentControl(clients, policyPath, filepath.Join(dir, "must-not-run"))
	defer control.close()
	h := control.handler(http.NotFoundHandler())

	// Unpaired takes precedence over SILENT_DISABLED.
	res := fileCall(h, []byte("stranger"), "POST", "/v1/silent", `{"op":"capabilities"}`)
	if res.Code != 403 || !strings.Contains(res.Body.String(), `"SILENT_UNPAIRED"`) {
		t.Fatalf("expected 403 SILENT_UNPAIRED, got %d %s", res.Code, res.Body.String())
	}

	// Paired host with silentEnabled=false returns capabilities enabled=false without starting worker.
	res = fileCall(h, []byte("alice"), "POST", "/v1/silent", `{"op":"capabilities"}`)
	if res.Code != 200 || !strings.Contains(res.Body.String(), `"enabled":false`) || !strings.Contains(res.Body.String(), `"protocol":1`) {
		t.Fatalf("expected 200 disabled capabilities, got %d %s", res.Code, res.Body.String())
	}
	if control.worker.isRunning() {
		t.Fatal("disabled capabilities must not launch silent worker")
	}

	// Exec and file ops fail closed with 403 SILENT_DISABLED.
	reqID := strings.Repeat("a", 32)
	res = fileCall(h, []byte("alice"), "POST", "/v1/silent", fmt.Sprintf(`{"op":"exec","requestId":"%s","params":{"argv":["echo","hi"]}}`, reqID))
	if res.Code != 403 || !strings.Contains(res.Body.String(), `"SILENT_DISABLED"`) {
		t.Fatalf("expected 403 SILENT_DISABLED, got %d %s", res.Code, res.Body.String())
	}
}

func TestSilentValidationLimitsConflictsAndSecretSafeAudit(t *testing.T) {
	executable := buildSilentFixture(t)
	dir := t.TempDir()
	clients := filepath.Join(dir, "clients.json")
	policyPath := filepath.Join(dir, "service.json")
	filePairing(t, clients, []byte("alice"))
	writeSilentServiceConfig(t, policyPath, map[string]any{"silentEnabled": true})

	var logsMu sync.Mutex
	var logs []string
	control := newSilentControl(clients, policyPath, executable)
	control.auditLog = func(line string) {
		logsMu.Lock()
		logs = append(logs, line)
		logsMu.Unlock()
	}
	defer control.close()
	h := control.handler(http.NotFoundHandler())

	// Strict JSON and validation checks.
	for _, body := range []string{
		`{"op":"unknown","requestId":"` + strings.Repeat("1", 32) + `"}`,
		`{"op":"capabilities","requestId":"` + strings.Repeat("1", 32) + `"}`,
		`{"op":"capabilities","params":{"x":1}}`,
		`{"op":"exec","requestId":"bad","params":{}}`,
		`{"op":"exec","requestId":"` + strings.Repeat("1", 32) + `","params":[]}`,
		`{"op":"exec","requestId":"` + strings.Repeat("1", 32) + `","params":{"timeoutMs":50}}`,
		`{"op":"exec","requestId":"` + strings.Repeat("1", 32) + `","params":{"timeoutMs":200000}}`,
		`{"op":"exec","requestId":"` + strings.Repeat("1", 32) + `","owner":"spoof"}`,
	} {
		if res := fileCall(h, []byte("alice"), "POST", "/v1/silent", body); res.Code != 400 {
			t.Fatalf("invalid body %s returned %d %s", body, res.Code, res.Body.String())
		}
	}

	// Unvalidated/malformed requestId must NEVER leak into audit logs (Minor #8).
	badReqIDBody := `{"op":"exec","requestId":"BAD_REQ_SECRET\ninjected=1","params":{"argv":["echo"]}}`
	if res := fileCall(h, []byte("alice"), "POST", "/v1/silent", badReqIDBody); res.Code != 400 {
		t.Fatalf("malformed requestId returned %d %s", res.Code, res.Body.String())
	}

	// Exec supports 256 KiB raw stdinBase64 (up to 512 KiB JSON envelope), while > 512 KiB is rejected (Minor #9).
	validLargeStdin := fmt.Sprintf(`{"op":"exec","requestId":"%s","params":{"argv":["echo"],"stdinBase64":"%s"}}`, strings.Repeat("6", 32), strings.Repeat("A", 90000))
	if res := fileCall(h, []byte("alice"), "POST", "/v1/silent", validLargeStdin); res.Code != 200 {
		t.Fatalf("exec with 90KB stdinBase64 should succeed within 512KiB cap, got %d %s", res.Code, res.Body.String())
	}
	tooBigExec := fmt.Sprintf(`{"op":"exec","requestId":"%s","params":{"stdinBase64":"%s"}}`, strings.Repeat("2", 32), strings.Repeat("x", 540000))
	if res := fileCall(h, []byte("alice"), "POST", "/v1/silent", tooBigExec); res.Code != 413 || !strings.Contains(res.Body.String(), "SILENT_REQUEST_TOO_LARGE") {
		t.Fatalf("expected 413 for >512KiB exec, got %d %s", res.Code, res.Body.String())
	}
	tooBigRead := fmt.Sprintf(`{"op":"file.read","requestId":"%s","params":{"path":"%s"}}`, strings.Repeat("7", 32), strings.Repeat("a", 70000))
	if res := fileCall(h, []byte("alice"), "POST", "/v1/silent", tooBigRead); res.Code != 413 || !strings.Contains(res.Body.String(), "SILENT_REQUEST_TOO_LARGE") {
		t.Fatalf("expected 413 for >64KiB file.read, got %d %s", res.Code, res.Body.String())
	}

	// SILENT_CONFLICT preserves actualSha256 in 409 response.
	conflictReq := fmt.Sprintf(`{"op":"file.write","requestId":"%s","params":{"path":"C:\\tmp\\a.txt","content":"hi","failCode":"SILENT_CONFLICT"}}`, strings.Repeat("3", 32))
	res := fileCall(h, []byte("alice"), "POST", "/v1/silent", conflictReq)
	if res.Code != 409 || !strings.Contains(res.Body.String(), "SILENT_CONFLICT") || !strings.Contains(res.Body.String(), "actualSha256") {
		t.Fatalf("expected 409 with actualSha256, got %d %s", res.Code, res.Body.String())
	}

	// Secret-safe audit log verification.
	secretToken := "TOP_SECRET_HUNTER2_TOKEN_999"
	execReq := fmt.Sprintf(`{"op":"exec","requestId":"%s","params":{"argv":["cmd","/c","echo"],"env":{"API_KEY":"%s"}}}`, strings.Repeat("4", 32), secretToken)
	res = fileCall(h, []byte("alice"), "POST", "/v1/silent", execReq)
	if res.Code != 200 {
		t.Fatalf("exec failed: %d %s", res.Code, res.Body.String())
	}
	writeReq := fmt.Sprintf(`{"op":"file.write","requestId":"%s","params":{"path":"C:\\secret\\file.txt","content":"%s"}}`, strings.Repeat("5", 32), secretToken)
	res = fileCall(h, []byte("alice"), "POST", "/v1/silent", writeReq)
	if res.Code != 200 {
		t.Fatalf("file.write failed: %d %s", res.Code, res.Body.String())
	}
	logsMu.Lock()
	joined := strings.Join(logs, "\n")
	logsMu.Unlock()
	if strings.Contains(joined, secretToken) || strings.Contains(joined, "C:\\secret") || strings.Contains(joined, "BAD_REQ_SECRET") || strings.Contains(joined, "injected=1") {
		t.Fatalf("audit logs leaked secret, raw path, or unvalidated requestId: %s", joined)
	}
	if !strings.Contains(joined, "channel=silent") || !strings.Contains(joined, "op=exec") || !strings.Contains(joined, "op=file.write") {
		t.Fatalf("audit logs missing expected allowlisted fields: %s", joined)
	}
}

func TestSilentMultiplexingCapacityAndConcurrentFileOps(t *testing.T) {
	executable := buildSilentFixture(t)
	dir := t.TempDir()
	clients := filepath.Join(dir, "clients.json")
	policyPath := filepath.Join(dir, "service.json")
	filePairing(t, clients, []byte("alice"), []byte("bob"), []byte("carol"))
	writeSilentServiceConfig(t, policyPath, map[string]any{"silentEnabled": true})

	control := newSilentControl(clients, policyPath, executable)
	defer control.close()
	h := control.handler(http.NotFoundHandler())

	// Start 2 slow execs for alice concurrently.
	var wg sync.WaitGroup
	codes := make([]int, 2)
	markers := []string{filepath.Join(dir, "m1"), filepath.Join(dir, "m2")}
	for i := 0; i < 2; i++ {
		wg.Add(1)
		go func(idx int) {
			defer wg.Done()
			reqID := fmt.Sprintf("%032x", idx+10)
			body := fmt.Sprintf(`{"op":"exec","requestId":"%s","params":{"delayMs":400,"readyFile":%q}}`, reqID, markers[idx])
			codes[idx] = fileCall(h, []byte("alice"), "POST", "/v1/silent", body).Code
		}(i)
	}
	for _, m := range markers {
		probeOwnerReady(t, m)
	}

	// 3rd concurrent exec for alice must hit per-owner cap (2) -> 429 SILENT_CAPACITY.
	res := fileCall(h, []byte("alice"), "POST", "/v1/silent", fmt.Sprintf(`{"op":"exec","requestId":"%032x","params":{"argv":["echo"]}}`, 99))
	if res.Code != 429 || !strings.Contains(res.Body.String(), "SILENT_CAPACITY") {
		t.Fatalf("expected 429 per-owner cap, got %d %s", res.Code, res.Body.String())
	}

	// Concurrent file.read for alice must succeed while both exec slots are occupied!
	fileRes := fileCall(h, []byte("alice"), "POST", "/v1/silent", fmt.Sprintf(`{"op":"file.read","requestId":"%032x","params":{"path":"C:\\a.txt"}}`, 100))
	if fileRes.Code != 200 {
		t.Fatalf("file.read was blocked by running exec: %d %s", fileRes.Code, fileRes.Body.String())
	}

	// 2 more execs from bob fill host cap (4); carol's 5th exec hits host cap -> 429.
	bobMarkers := []string{filepath.Join(dir, "b1"), filepath.Join(dir, "b2")}
	for i := 0; i < 2; i++ {
		wg.Add(1)
		go func(idx int) {
			defer wg.Done()
			reqID := fmt.Sprintf("%032x", idx+20)
			body := fmt.Sprintf(`{"op":"exec","requestId":"%s","params":{"delayMs":400,"readyFile":%q}}`, reqID, bobMarkers[idx])
			_ = fileCall(h, []byte("bob"), "POST", "/v1/silent", body)
		}(i)
	}
	for _, m := range bobMarkers {
		probeOwnerReady(t, m)
	}
	carolRes := fileCall(h, []byte("carol"), "POST", "/v1/silent", fmt.Sprintf(`{"op":"exec","requestId":"%032x","params":{"argv":["echo"]}}`, 101))
	if carolRes.Code != 429 || !strings.Contains(carolRes.Body.String(), "SILENT_CAPACITY") {
		t.Fatalf("expected 429 host cap, got %d %s", carolRes.Code, carolRes.Body.String())
	}

	wg.Wait()
	if codes[0] != 200 || codes[1] != 200 {
		t.Fatalf("concurrent alice execs failed: %v", codes)
	}
}

func TestSilentSanitizedDesktopUserWorkerDiagnostics(t *testing.T) {
	executable := buildSilentFixture(t)
	dir := t.TempDir()
	clients := filepath.Join(dir, "clients.json")
	policyPath := filepath.Join(dir, "service.json")
	filePairing(t, clients, []byte("alice"))
	writeSilentServiceConfig(t, policyPath, map[string]any{"silentEnabled": true})

	cases := []struct {
		name     string
		stderr   string
		wantCode string
	}{
		{"elevated-shell", "DESKTOP_USER_WORKER elevated-shell 0\r\n", "SILENT_ELEVATED_USER_BLOCKED"},
		{"system-shell", "DESKTOP_USER_WORKER system-shell 0\n", "SILENT_SYSTEM_FORBIDDEN"},
		{"secret-stderr", "secret=hunter2\n", "SILENT_UNAVAILABLE"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			t.Setenv("CLIPRELAY_SILENT_FIXTURE_FAIL_STDERR", tc.stderr)
			control := newSilentControl(clients, policyPath, executable)
			defer control.close()
			res := fileCall(control.handler(http.NotFoundHandler()), []byte("alice"), "POST", "/v1/silent", `{"op":"capabilities"}`)
			if res.Code != 503 || !strings.Contains(res.Body.String(), tc.wantCode) || strings.Contains(res.Body.String(), "hunter2") || strings.Contains(res.Body.String(), "DESKTOP_USER_WORKER") {
				t.Fatalf("unexpected response for %s: %d %s", tc.name, res.Code, res.Body.String())
			}
		})
	}
}

func TestSilentOverRealMTLSServiceExceedsThreeSecondTimeoutAndRevokesMidFlight(t *testing.T) {
	executable := buildSilentFixture(t)
	directory, cert, access := hostServerFixture(t)
	writeSilentServiceConfig(t, filepath.Join(directory, "service.json"), map[string]any{
		"silentEnabled": true,
		"silentMode":    "full",
	})
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	listeners, err := listenHost(ctx, hostLoopbackConfig())
	if err != nil {
		t.Fatal(err)
	}
	defer listeners.close()
	ready, finished := make(chan struct{}), make(chan struct{})
	go func() {
		defer close(finished)
		_ = serveWithLocalPairing(ctx, directory, executable, access,
			func(context.Context, string) (*hostListeners, error) { return listeners, nil },
			func() error { close(ready); return nil })
	}()
	t.Cleanup(func() { cancel(); waitHostSignal(t, finished, "Silent service teardown") })
	waitHostSignal(t, ready, "Silent service readiness")

	client := hostFixtureClient(t, cert)
	url := "https://" + listeners.control.Addr().String() + "/v1/silent"

	// 1. Capabilities succeeds over mTLS.
	resp, err := client.Post(url, "application/json", strings.NewReader(`{"op":"capabilities"}`))
	if err != nil {
		t.Fatal(err)
	}
	var capReply silentReply
	if err := json.NewDecoder(resp.Body).Decode(&capReply); err != nil {
		resp.Body.Close()
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 200 || !capReply.OK || capReply.Protocol != 1 {
		t.Fatalf("unexpected capabilities over mTLS: %d %+v", resp.StatusCode, capReply)
	}

	// 2. Request lasting > 3.2s succeeds (proving SetWriteDeadline overrides http.Server's 3s WriteTimeout!).
	longReq := fmt.Sprintf(`{"op":"exec","requestId":"%032x","params":{"delayMs":3300,"timeoutMs":10000}}`, 501)
	resp, err = client.Post(url, "application/json", strings.NewReader(longReq))
	if err != nil {
		t.Fatalf("3.3s silent exec over mTLS failed (likely 3s server timeout!): %v", err)
	}
	var longReply silentReply
	_ = json.NewDecoder(resp.Body).Decode(&longReply)
	resp.Body.Close()
	if resp.StatusCode != 200 || !longReply.OK {
		t.Fatalf("3.3s silent exec did not succeed: %d %+v", resp.StatusCode, longReply)
	}

	// 3. Live revocation mid-flight cancels in-flight exec and returns 403 SILENT_UNPAIRED.
	readyFile := filepath.Join(directory, "midflight-ready")
	cancelFile := filepath.Join(directory, "midflight-cancel")
	revokedReq := fmt.Sprintf(`{"op":"exec","requestId":"%032x","params":{"delayMs":15000,"readyFile":%q,"cancelFile":%q}}`, 502, readyFile, cancelFile)
	statusCh := make(chan int, 1)
	go func() {
		r, err := client.Post(url, "application/json", strings.NewReader(revokedReq))
		if err != nil {
			statusCh <- 0
			return
		}
		defer r.Body.Close()
		statusCh <- r.StatusCode
	}()
	probeOwnerReady(t, readyFile)
	filePairing(t, filepath.Join(directory, "clients.json"))
	select {
	case status := <-statusCh:
		if status != 403 {
			t.Fatalf("expected 403 after mid-flight revocation, got %d", status)
		}
	case <-time.After(8 * time.Second):
		t.Fatal("mid-flight revocation did not cancel in-flight exec within 8s")
	}
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		if b, err := os.ReadFile(cancelFile); err == nil && string(b) == "cancelled" {
			break
		}
		time.Sleep(20 * time.Millisecond)
	}
	if b, err := os.ReadFile(cancelFile); err != nil || string(b) != "cancelled" {
		t.Fatal("worker did not receive cancel frame on mid-flight revocation")
	}

	// 4. Re-pair and verify HTTP client disconnect mid-flight propagates cancel frame to worker (P1 #5 end-to-end).
	filePairing(t, filepath.Join(directory, "clients.json"), cert.Certificate[0])
	readyFile2 := filepath.Join(directory, "disconnect-ready")
	cancelFile2 := filepath.Join(directory, "disconnect-cancel")
	discReqCtx, discCancel := context.WithCancel(context.Background())
	reqBody := fmt.Sprintf(`{"op":"exec","requestId":"%032x","params":{"delayMs":15000,"readyFile":%q,"cancelFile":%q}}`, 503, readyFile2, cancelFile2)
	httpReq, err := http.NewRequestWithContext(discReqCtx, http.MethodPost, url, strings.NewReader(reqBody))
	if err != nil {
		t.Fatal(err)
	}
	httpReq.Header.Set("Content-Type", "application/json")
	doneReq := make(chan struct{})
	go func() {
		defer close(doneReq)
		r, err := client.Do(httpReq)
		if err == nil {
			r.Body.Close()
		}
	}()
	probeOwnerReady(t, readyFile2)
	discCancel()
	<-doneReq
	deadline2 := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline2) {
		if b, err := os.ReadFile(cancelFile2); err == nil && string(b) == "cancelled" {
			break
		}
		time.Sleep(20 * time.Millisecond)
	}
	if b, err := os.ReadFile(cancelFile2); err != nil || string(b) != "cancelled" {
		t.Fatal("worker did not receive cancel frame after HTTP client disconnect")
	}

	cancel()
	waitHostSignal(t, finished, "Silent service cancellation")
	assertHostPortsFree(t, listeners)
}
