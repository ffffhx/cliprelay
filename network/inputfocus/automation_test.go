package inputfocus

import (
	"bufio"
	"context"
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestAutomationIdentityRevocationAndStrictBoundary(t *testing.T) {
	path := filepath.Join(t.TempDir(), "clients.json")
	filePairing(t, path, []byte("first"), []byte("second"))
	calls := []map[string]any{}
	revoke := false
	control := &automationControl{clients: path, read: func(body string) (json.RawMessage, error) {
		var request map[string]any
		if err := json.Unmarshal([]byte(body), &request); err != nil {
			t.Fatal(err)
		}
		calls = append(calls, request)
		if revoke && request["op"] != "sync" {
			filePairing(t, path, []byte("second"))
		}
		return json.Marshal(automationReply{OK: true, Instance: terminalTestInstance, Result: json.RawMessage(`{"windows":true}`)})
	}}
	handler := control.handler(http.NotFoundHandler())
	call := func(peer []byte, body string) int {
		return fileCall(handler, peer, "POST", "/v1/automation", body).Code
	}
	for _, peer := range [][]byte{nil, []byte("unknown")} {
		if call(peer, `{"op":"capabilities"}`) != 403 {
			t.Fatal("unpaired admitted")
		}
	}
	for _, body := range []string{`{"op":"sync","owners":[]}`, `{"op":"capabilities","owner":"first"}`, `{"op":"capabilities","params":{"command":"cmd"}}`, `{"op":"windows"}`, `{"op":"capabilities"}{}`, `{"op":"shell"}`} {
		if call([]byte("first"), body) != 400 {
			t.Fatal("invalid request admitted", body)
		}
	}
	if len(calls) != 0 {
		t.Fatal("invalid request reached worker")
	}
	if call([]byte("first"), `{"op":"capabilities"}`) != 200 {
		t.Fatal("valid capabilities failed")
	}
	if calls[1]["owner"] != displayOwner([]byte("first")) {
		t.Fatal("owner was not bound to TLS certificate")
	}
	request := `{"op":"window.action","instance":"` + terminalTestInstance + `","requestId":"` + strings.Repeat("a", 32) + `","session":"` + strings.Repeat("b", 32) + `","params":{"kind":"invoke","version":"v","ref":"e1"}}`
	if call([]byte("first"), request) != 200 {
		t.Fatal("valid typed action failed")
	}
	revoke = true
	if call([]byte("first"), request) != 403 {
		t.Fatal("revocation during operation released result")
	}
	if call([]byte("first"), `{"op":"capabilities"}`) != 403 {
		t.Fatal("revoked identity reused connection")
	}
}

func TestAutomationUnknownResultIsNotRetried(t *testing.T) {
	path := filepath.Join(t.TempDir(), "clients.json")
	filePairing(t, path, []byte("first"))
	actions := 0
	control := &automationControl{clients: path, read: func(body string) (json.RawMessage, error) {
		if strings.Contains(body, `"op":"sync"`) {
			return json.Marshal(automationReply{OK: true, Instance: terminalTestInstance})
		}
		actions++
		return json.RawMessage(`{`), nil
	}}
	response := fileCall(control.handler(http.NotFoundHandler()), []byte("first"), "POST", "/v1/automation", `{"op":"capabilities"}`)
	if response.Code != 503 || actions != 1 || !strings.Contains(response.Body.String(), "AUTOMATION_OUTCOME_UNKNOWN") {
		t.Fatal(response.Code, actions, response.Body.String())
	}
}

func TestAutomationThroughWindowsLocalPairingTLSService(t *testing.T) {
	executable := buildProbeOwnerFixture(t)
	directory, cert, access := hostServerFixture(t)
	journal := filepath.Join(directory, "automation-worker.jsonl")
	t.Setenv("CLIPRELAY_AUTOMATION_FIXTURE_JOURNAL", journal)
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
	t.Cleanup(func() { cancel(); waitHostSignal(t, finished, "Automation service teardown") })
	waitHostSignal(t, ready, "Automation service readiness")
	client := hostFixtureClient(t, cert)
	url := "https://" + listeners.control.Addr().String() + "/v1/automation"
	response, err := client.Post(url, "application/json", strings.NewReader(`{"op":"capabilities"}`))
	if err != nil {
		t.Fatal(err)
	}
	var reply automationReply
	err = json.NewDecoder(response.Body).Decode(&reply)
	response.Body.Close()
	if err != nil || response.StatusCode != 200 || !reply.OK {
		t.Fatalf("Windows local-pairing service did not reach automation worker: HTTP %d, %+v, %v", response.StatusCode, reply, err)
	}
	var result struct {
		Protocol int    `json:"protocol"`
		Windows  bool   `json:"windows"`
		Owner    string `json:"owner"`
	}
	if json.Unmarshal(reply.Result, &result) != nil || result.Protocol != 1 || !result.Windows || result.Owner != displayOwner(cert.Certificate[0]) {
		t.Fatal("actual TLS certificate identity or automation reply lost", string(reply.Result))
	}
	// Keep the TLS connection open while revoking its certificate: each request
	// still has to check the current registry rather than trust the handshake.
	filePairing(t, filepath.Join(directory, "clients.json"))
	response, err = client.Post(url, "application/json", strings.NewReader(`{"op":"capabilities"}`))
	if err != nil {
		t.Fatal(err)
	}
	response.Body.Close()
	if response.StatusCode != 403 {
		t.Fatal("revoked TLS client retained automation access", response.StatusCode)
	}
	cancel()
	waitHostSignal(t, finished, "Automation service cancellation")
	file, err := os.Open(journal)
	if err != nil {
		t.Fatal(err)
	}
	defer file.Close()
	scanner := bufio.NewScanner(file)
	capabilities := 0
	var last map[string]any
	for scanner.Scan() {
		if json.Unmarshal(scanner.Bytes(), &last) != nil {
			t.Fatal("invalid worker journal")
		}
		if last["op"] == "capabilities" {
			capabilities++
		}
	}
	if scanner.Err() != nil {
		t.Fatal(scanner.Err())
	}
	owners, ok := last["owners"].([]any)
	if capabilities != 1 || last["op"] != "sync" || !ok || len(owners) != 0 {
		t.Fatal("revocation reached worker or teardown did not withdraw authorization", capabilities, last)
	}
	assertHostPortsFree(t, listeners)
}

func TestAutomationUnavailableWithoutNativeWorkerInManagedHost(t *testing.T) {
	directory, cert, access := hostServerFixture(t)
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
		_ = serveHostWithEngineAccess(ctx, directory, "", access, true,
			func(context.Context, string) (*hostListeners, error) { return listeners, nil },
			func() error { close(ready); return nil })
	}()
	t.Cleanup(func() { cancel(); waitHostSignal(t, finished, "Managed host automation teardown") })
	waitHostSignal(t, ready, "Managed host readiness")
	client := hostFixtureClient(t, cert)
	url := "https://" + listeners.control.Addr().String() + "/v1/automation"
	response, err := client.Post(url, "application/json", strings.NewReader(`{"op":"capabilities"}`))
	if err != nil {
		t.Fatal(err)
	}
	var reply automationReply
	err = json.NewDecoder(response.Body).Decode(&reply)
	response.Body.Close()
	if err != nil || response.StatusCode != 503 || reply.OK || reply.Code != "AUTOMATION_UNAVAILABLE" {
		t.Fatalf("managed host without native worker did not return AUTOMATION_UNAVAILABLE: HTTP %d, %+v, %v", response.StatusCode, reply, err)
	}
	cancel()
	waitHostSignal(t, finished, "Managed host cancellation")
	assertHostPortsFree(t, listeners)
}

func TestProbeCapturesSanitizedDesktopUserWorkerDiagnostic(t *testing.T) {
	executable := buildProbeOwnerFixture(t)

	t.Run("retains allowlisted DESKTOP_USER_WORKER diagnostic", func(t *testing.T) {
		t.Setenv("CLIPRELAY_AUTOMATION_FIXTURE_FAIL_STDERR", "DESKTOP_USER_WORKER create 1314\r\n")
		p := &probe{executable: executable, argument: "--automation-probe"}
		defer p.close()
		_, err := p.read(`{"op":"sync","owners":[]}`)
		if err == nil || !strings.Contains(err.Error(), "DESKTOP_USER_WORKER create 1314") {
			t.Fatalf("expected sanitized DESKTOP_USER_WORKER diagnostic, got: %v", err)
		}
	})

	t.Run("drops non-allowlisted stderr so secrets never leak", func(t *testing.T) {
		t.Setenv("CLIPRELAY_AUTOMATION_FIXTURE_FAIL_STDERR", "secret-token=hunter2\n"+strings.Repeat("x", 1024)+"\n")
		p := &probe{executable: executable, argument: "--automation-probe"}
		defer p.close()
		_, err := p.read(`{"op":"sync","owners":[]}`)
		if err == nil || err.Error() != "focus unavailable" {
			t.Fatalf("expected plain focus unavailable without raw stderr, got: %v", err)
		}
	})

	t.Run("HTTP response stays fixed AUTOMATION_UNAVAILABLE code", func(t *testing.T) {
		t.Setenv("CLIPRELAY_AUTOMATION_FIXTURE_FAIL_STDERR", "DESKTOP_USER_WORKER create 1314\n")
		path := filepath.Join(t.TempDir(), "clients.json")
		filePairing(t, path, []byte("first"))
		p := &probe{executable: executable, argument: "--automation-probe"}
		defer p.close()
		control := &automationControl{clients: path, read: p.read, cleanupRead: p.readCleanup}
		response := fileCall(control.handler(http.NotFoundHandler()), []byte("first"), "POST", "/v1/automation", `{"op":"capabilities"}`)
		if response.Code != 503 || !strings.Contains(response.Body.String(), "AUTOMATION_UNAVAILABLE") || strings.Contains(response.Body.String(), "1314") {
			t.Fatalf("HTTP response leaked diagnostic or changed status: HTTP %d %s", response.Code, response.Body.String())
		}
	})
}
