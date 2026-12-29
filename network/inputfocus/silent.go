package inputfocus

import (
	"bufio"
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"os/exec"
	"regexp"
	"runtime"
	"strings"
	"sync"
	"time"
)

const (
	silentProtocolVersion     = 1
	silentMaxBodyBytes        = 3 * 1024 * 1024
	silentExecBodyBytes       = 512 * 1024
	silentDefaultBodyBytes    = 65536
	silentMaxWorkerReplyBytes = 4 * 1024 * 1024
	silentMaxConcurrentExec   = 4
	silentMaxOwnerExec        = 2
	silentMinTimeoutMs        = 100
	silentDefaultTimeoutMs    = 30000
	silentMaxTimeoutMs        = 120000
	silentDefaultOutputBytes  = 262144
	silentMaxOutputBytes      = 1048576
	silentMaxFileReadBytes    = 2097152
	silentMaxFileWriteBytes   = 2097152
)

var silentErrorCodePattern = regexp.MustCompile(`^SILENT_[A-Z0-9_]+$`)

var errSilentWorkerClosed = errors.New("silent worker closed")
var errSilentWorkerUnsupported = errors.New("silent worker unsupported")

type silentRequest struct {
	Op        string          `json:"op"`
	RequestID string          `json:"requestId,omitempty"`
	Params    json.RawMessage `json:"params,omitempty"`
}

type silentReply struct {
	OK       bool            `json:"ok"`
	Code     string          `json:"code,omitempty"`
	Protocol int             `json:"protocol"`
	Instance string          `json:"instance,omitempty"`
	Result   json.RawMessage `json:"result,omitempty"`
}

type silentWorkerFrame struct {
	Kind     string          `json:"kind"`
	ID       string          `json:"id,omitempty"`
	OK       bool            `json:"ok"`
	Code     string          `json:"code,omitempty"`
	Instance string          `json:"instance,omitempty"`
	Result   json.RawMessage `json:"result,omitempty"`
}

type silentWorkerDiagnosticError struct {
	diag string
	err  error
}

func (e *silentWorkerDiagnosticError) Error() string {
	if e.diag != "" {
		return "silent worker failed: " + e.diag
	}
	if e.err != nil {
		return e.err.Error()
	}
	return "silent worker unavailable"
}

// silentWorker runs a single long-lived multiplexed NDJSON worker process
// (--silent-probe on Windows) with requestId correlation and explicit cancel
// frames. It never shares probe.mu with /v1/automation.
type silentWorker struct {
	executable string
	arguments  []string
	stderr     io.Writer

	syncMu sync.Mutex

	mu            sync.Mutex
	closed        bool
	started       bool
	cmd           *exec.Cmd
	in            io.WriteCloser
	stdoutPipe    io.ReadCloser
	stderrCapture *boundedStderr
	exitDone      chan struct{}
	reaping       chan struct{}
	lastDiag      string
	pending       map[string]chan silentWorkerFrame
	syncWaiter    chan silentWorkerFrame
}

func newSilentWorker(executable string, arguments ...string) *silentWorker {
	if len(arguments) == 0 {
		arguments = []string{"--silent-probe"}
	}
	return &silentWorker{
		executable: executable,
		arguments:  arguments,
		pending:    map[string]chan silentWorkerFrame{},
	}
}

func (w *silentWorker) isRunning() bool {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.cmd != nil
}

func (w *silentWorker) close() {
	w.mu.Lock()
	w.closed = true
	w.stopLocked()
	reaping := w.reaping
	w.mu.Unlock()
	if reaping != nil {
		<-reaping
	}
}

func (w *silentWorker) stopLocked() {
	cmd := w.cmd
	in := w.in
	out := w.stdoutPipe
	done := w.exitDone
	capture := w.stderrCapture

	w.cmd = nil
	w.in = nil
	w.stdoutPipe = nil
	w.exitDone = nil
	w.stderrCapture = nil

	for id, ch := range w.pending {
		close(ch)
		delete(w.pending, id)
	}
	if w.syncWaiter != nil {
		close(w.syncWaiter)
		w.syncWaiter = nil
	}

	if cmd == nil {
		return
	}
	reaping := make(chan struct{})
	w.reaping = reaping
	w.mu.Unlock()
	defer close(reaping)
	if in != nil {
		_ = in.Close()
	}
	if done != nil {
		select {
		case <-done:
		case <-time.After(3500 * time.Millisecond):
			if cmd.Process != nil {
				_ = cmd.Process.Kill()
			}
			<-done
		}
	}
	if out != nil {
		_ = out.Close()
	}
	diag := desktopUserWorkerDiagnostic(capture.bytes())
	w.mu.Lock()
	if diag != "" {
		w.lastDiag = diag
	}
	if w.reaping == reaping {
		w.reaping = nil
	}
}

func (w *silentWorker) ensureStartedLocked() error {
	if w.closed {
		return errSilentWorkerClosed
	}
	if w.executable == "" {
		return errSilentWorkerUnsupported
	}
	if w.cmd != nil && w.exitDone != nil {
		select {
		case <-w.exitDone:
			w.stopLocked()
		default:
			return nil
		}
	}
	if w.cmd != nil {
		return nil
	}
	w.lastDiag = ""
	cmd := exec.Command(w.executable, w.arguments...)
	var capture *boundedStderr
	if w.stderr != nil {
		cmd.Stderr = w.stderr
	} else {
		capture = &boundedStderr{limit: 512}
		cmd.Stderr = capture
	}
	quietProcess(cmd)
	in, err := cmd.StdinPipe()
	if err != nil {
		return err
	}
	out, writer, err := os.Pipe()
	if err != nil {
		_ = in.Close()
		return err
	}
	cmd.Stdout = writer
	if err := cmd.Start(); err != nil {
		_ = in.Close()
		_ = out.Close()
		_ = writer.Close()
		return err
	}
	_ = writer.Close()
	done := make(chan struct{})
	w.started = true
	w.cmd = cmd
	w.in = in
	w.stdoutPipe = out
	w.stderrCapture = capture
	w.exitDone = done
	go func() {
		_ = cmd.Wait()
		close(done)
	}()
	go w.readLoop(cmd, out, capture, done)
	return nil
}

func readBoundedLine(r *bufio.Reader, limit int) ([]byte, error) {
	var buf []byte
	for {
		frag, err := r.ReadSlice('\n')
		if len(buf)+len(frag) > limit {
			return nil, errors.New("worker reply exceeded limit")
		}
		buf = append(buf, frag...)
		if err == bufio.ErrBufferFull {
			continue
		}
		if err != nil {
			return nil, err
		}
		return bytes.TrimRight(buf, "\r\n"), nil
	}
}

func (w *silentWorker) readLoop(cmd *exec.Cmd, out io.ReadCloser, capture *boundedStderr, done <-chan struct{}) {
	reader := bufio.NewReaderSize(out, 64*1024)
	for {
		line, err := readBoundedLine(reader, silentMaxWorkerReplyBytes)
		if err != nil {
			break
		}
		if len(line) == 0 {
			continue
		}
		var frame silentWorkerFrame
		if json.Unmarshal(line, &frame) != nil {
			break
		}
		w.mu.Lock()
		if w.cmd != cmd {
			w.mu.Unlock()
			return
		}
		if frame.Kind == "sync_ack" {
			if waiter := w.syncWaiter; waiter != nil {
				w.syncWaiter = nil
				waiter <- frame
				close(waiter)
			}
		} else if frame.Kind == "res" && frame.ID != "" {
			if ch, ok := w.pending[frame.ID]; ok {
				delete(w.pending, frame.ID)
				ch <- frame
				close(ch)
			}
		}
		w.mu.Unlock()
	}

	// Wait briefly for process exit so stderr diagnostic is flushed before waking waiters.
	select {
	case <-done:
	case <-time.After(250 * time.Millisecond):
	}
	diag := desktopUserWorkerDiagnostic(capture.bytes())
	if diag != "" {
		log.Printf("worker --silent-probe failed: %s", diag)
	}
	w.mu.Lock()
	if w.cmd == cmd {
		if diag != "" {
			w.lastDiag = diag
		}
		w.stopLocked()
	}
	w.mu.Unlock()
}

func (w *silentWorker) writeFrameLocked(frame any) error {
	if w.in == nil {
		return errors.New("worker stdin closed")
	}
	data, err := json.Marshal(frame)
	if err != nil {
		return err
	}
	data = append(data, '\n')
	_, err = w.in.Write(data)
	return err
}

func (w *silentWorker) sync(ctx context.Context, owners []string, policy silentPolicy) (string, error) {
	w.syncMu.Lock()
	defer w.syncMu.Unlock()

	if owners == nil {
		owners = []string{}
	}
	if policy.AllowedRoots == nil {
		policy.AllowedRoots = []string{}
	}

	w.mu.Lock()
	if err := w.ensureStartedLocked(); err != nil {
		diag := w.lastDiag
		w.mu.Unlock()
		return "", &silentWorkerDiagnosticError{diag: diag, err: err}
	}
	ch := make(chan silentWorkerFrame, 1)
	w.syncWaiter = ch
	err := w.writeFrameLocked(struct {
		Kind   string       `json:"kind"`
		Owners []string     `json:"owners"`
		Policy silentPolicy `json:"policy"`
	}{
		Kind:   "sync",
		Owners: owners,
		Policy: policy,
	})
	if err != nil {
		w.syncWaiter = nil
		w.stopLocked()
		diag := w.lastDiag
		w.mu.Unlock()
		return "", &silentWorkerDiagnosticError{diag: diag, err: err}
	}
	w.mu.Unlock()

	timer := time.NewTimer(5 * time.Second)
	defer timer.Stop()
	select {
	case frame, ok := <-ch:
		if !ok || !frame.OK || !fileID.MatchString(frame.Instance) {
			w.mu.Lock()
			diag := w.lastDiag
			w.mu.Unlock()
			return "", &silentWorkerDiagnosticError{diag: diag, err: errors.New("silent sync failed")}
		}
		return frame.Instance, nil
	case <-ctx.Done():
		w.mu.Lock()
		if w.syncWaiter == ch {
			w.syncWaiter = nil
		}
		w.mu.Unlock()
		return "", ctx.Err()
	case <-timer.C:
		w.mu.Lock()
		w.stopLocked()
		diag := w.lastDiag
		w.mu.Unlock()
		return "", &silentWorkerDiagnosticError{diag: diag, err: errors.New("silent sync timeout")}
	}
}

func (w *silentWorker) cancel(id string) {
	if id == "" {
		return
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.cmd != nil && w.in != nil {
		_ = w.writeFrameLocked(struct {
			Kind string `json:"kind"`
			ID   string `json:"id"`
		}{Kind: "cancel", ID: id})
	}
}

func (w *silentWorker) request(ctx context.Context, id, owner, op string, params json.RawMessage) (silentWorkerFrame, error) {
	if len(params) == 0 {
		params = json.RawMessage(`{}`)
	}
	w.mu.Lock()
	if err := w.ensureStartedLocked(); err != nil {
		diag := w.lastDiag
		w.mu.Unlock()
		return silentWorkerFrame{}, &silentWorkerDiagnosticError{diag: diag, err: err}
	}
	if _, exists := w.pending[id]; exists {
		w.mu.Unlock()
		return silentWorkerFrame{}, errors.New("duplicate silent request id")
	}
	ch := make(chan silentWorkerFrame, 1)
	w.pending[id] = ch
	err := w.writeFrameLocked(struct {
		Kind   string          `json:"kind"`
		ID     string          `json:"id"`
		Owner  string          `json:"owner"`
		Op     string          `json:"op"`
		Params json.RawMessage `json:"params"`
	}{
		Kind:   "req",
		ID:     id,
		Owner:  owner,
		Op:     op,
		Params: params,
	})
	if err != nil {
		delete(w.pending, id)
		w.stopLocked()
		diag := w.lastDiag
		w.mu.Unlock()
		return silentWorkerFrame{}, &silentWorkerDiagnosticError{diag: diag, err: err}
	}
	w.mu.Unlock()

	select {
	case frame, ok := <-ch:
		if !ok {
			w.mu.Lock()
			diag := w.lastDiag
			w.mu.Unlock()
			return silentWorkerFrame{}, &silentWorkerDiagnosticError{diag: diag, err: errors.New("silent worker exited")}
		}
		return frame, nil
	case <-ctx.Done():
		w.cancel(id)
		w.mu.Lock()
		delete(w.pending, id)
		w.mu.Unlock()
		return silentWorkerFrame{}, ctx.Err()
	}
}

type silentActiveCall struct {
	owner     string
	op        string
	cancelReq context.CancelFunc
	reason    *string
	mu        sync.Mutex
}

func (c *silentActiveCall) abortWith(code string) {
	c.mu.Lock()
	if *c.reason == "" {
		*c.reason = code
	}
	c.mu.Unlock()
	c.cancelReq()
}

type silentControl struct {
	clients    string
	policyPath string
	worker     *silentWorker
	auditLog   func(string)

	execMu     sync.Mutex
	activeExec int
	ownerExec  map[string]int

	activeMu sync.Mutex
	active   map[string]*silentActiveCall
}

func newSilentControl(clients, policyPath, executable string) *silentControl {
	return &silentControl{
		clients:    clients,
		policyPath: policyPath,
		worker:     newSilentWorker(executable, "--silent-probe"),
		ownerExec:  map[string]int{},
		active:     map[string]*silentActiveCall{},
	}
}

func (s *silentControl) close() {
	s.abortAll("SILENT_UNAVAILABLE")
	if s.worker != nil {
		s.worker.close()
	}
}

func (s *silentControl) abortAll(code string) {
	s.activeMu.Lock()
	calls := make([]*silentActiveCall, 0, len(s.active))
	for _, c := range s.active {
		calls = append(calls, c)
	}
	s.activeMu.Unlock()
	for _, c := range calls {
		c.abortWith(code)
	}
}

func (s *silentControl) abortDisallowed(allowedOwners map[string]struct{}, policy silentPolicy) {
	s.activeMu.Lock()
	var toAbort []*silentActiveCall
	var codes []string
	for _, c := range s.active {
		if _, ok := allowedOwners[c.owner]; !ok {
			toAbort = append(toAbort, c)
			codes = append(codes, "SILENT_UNPAIRED")
		} else if !policy.Enabled && c.op != "capabilities" {
			toAbort = append(toAbort, c)
			codes = append(codes, "SILENT_DISABLED")
		}
	}
	s.activeMu.Unlock()
	for i, c := range toAbort {
		c.abortWith(codes[i])
	}
}

func (s *silentControl) maintain(ctx context.Context) {
	tick := time.NewTicker(3 * time.Second)
	defer tick.Stop()
	for {
		select {
		case <-ctx.Done():
			s.abortAll("SILENT_UNAVAILABLE")
			if s.worker != nil && s.worker.isRunning() {
				stopCtx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
				_, _ = s.worker.sync(stopCtx, []string{}, defaultSilentPolicy())
				cancel()
			}
			return
		case <-tick.C:
			owners, err := terminalOwners(s.clients)
			if err != nil {
				owners = []string{}
			}
			ownerSet := make(map[string]struct{}, len(owners))
			for _, o := range owners {
				ownerSet[o] = struct{}{}
			}
			policy := loadSilentPolicy(s.policyPath)
			s.abortDisallowed(ownerSet, policy)
			if s.worker != nil && s.worker.isRunning() {
				syncCtx, cancel := context.WithTimeout(ctx, 4*time.Second)
				_, _ = s.worker.sync(syncCtx, owners, policy)
				cancel()
			}
		}
	}
}

func (s *silentControl) acquireExecSlot(owner string) bool {
	s.execMu.Lock()
	defer s.execMu.Unlock()
	if s.ownerExec == nil {
		s.ownerExec = map[string]int{}
	}
	if s.activeExec >= silentMaxConcurrentExec || s.ownerExec[owner] >= silentMaxOwnerExec {
		return false
	}
	s.activeExec++
	s.ownerExec[owner]++
	return true
}

func (s *silentControl) releaseExecSlot(owner string) {
	s.execMu.Lock()
	defer s.execMu.Unlock()
	if s.activeExec > 0 {
		s.activeExec--
	}
	if n := s.ownerExec[owner]; n <= 1 {
		delete(s.ownerExec, owner)
	} else {
		s.ownerExec[owner] = n - 1
	}
}

func (s *silentControl) audit(op, owner, requestID string, status int, code string, started time.Time) {
	ownerPrefix := owner
	if len(ownerPrefix) > 8 {
		ownerPrefix = ownerPrefix[:8]
	}
	if code == "" {
		code = "OK"
	}
	line := fmt.Sprintf("channel=silent op=%s owner=%s requestId=%s status=%d code=%s durationMs=%d",
		op, ownerPrefix, requestID, status, code, time.Since(started).Milliseconds())
	if s.auditLog != nil {
		s.auditLog(line)
	} else {
		log.Print(line)
	}
}

func validSilentOp(op string) bool {
	switch op {
	case "capabilities", "exec", "file.read", "file.write", "file.stat", "file.list", "file.hash":
		return true
	}
	return false
}

func parseExecTimeoutMs(params json.RawMessage) (int, bool) {
	if len(params) == 0 {
		return silentDefaultTimeoutMs, true
	}
	var fields map[string]json.RawMessage
	if json.Unmarshal(params, &fields) != nil || fields == nil {
		return 0, false
	}
	raw, ok := fields["timeoutMs"]
	if !ok {
		return silentDefaultTimeoutMs, true
	}
	var v float64
	if json.Unmarshal(raw, &v) != nil || v != float64(int(v)) {
		return 0, false
	}
	ms := int(v)
	if ms < silentMinTimeoutMs || ms > silentMaxTimeoutMs {
		return 0, false
	}
	return ms, true
}

func silentDisabledCapabilities(policy silentPolicy) json.RawMessage {
	shells := []string{"sh"}
	if runtime.GOOS == "windows" {
		shells = []string{"powershell", "cmd"}
	} else if runtime.GOOS == "darwin" {
		shells = []string{"zsh", "bash", "sh"}
	} else if runtime.GOOS == "linux" {
		shells = []string{"bash", "sh"}
	}
	roots := policy.AllowedRoots
	if roots == nil {
		roots = []string{}
	}
	payload, _ := json.Marshal(map[string]any{
		"protocol":  silentProtocolVersion,
		"enabled":   false,
		"platform":  runtime.GOOS,
		"arch":      runtime.GOARCH,
		"elevation": "standard-user",
		"shells":    shells,
		"ops":       []string{"capabilities", "exec", "file.read", "file.write", "file.stat", "file.list", "file.hash"},
		"limits": map[string]int{
			"maxTimeoutMs":      silentMaxTimeoutMs,
			"defaultTimeoutMs":  silentDefaultTimeoutMs,
			"maxOutputBytes":    silentMaxOutputBytes,
			"defaultOutputBytes": silentDefaultOutputBytes,
			"maxFileReadBytes":  silentMaxFileReadBytes,
			"maxFileWriteBytes": silentMaxFileWriteBytes,
			"maxConcurrentExec": silentMaxConcurrentExec,
		},
		"policy": map[string]any{
			"mode":         policy.Mode,
			"allowedRoots": roots,
		},
	})
	return payload
}

func silentStatusForCode(code string) int {
	switch code {
	case "SILENT_BAD_REQUEST", "SILENT_BAD_PATH", "SILENT_ENV_BLOCKED":
		return http.StatusBadRequest
	case "SILENT_UNPAIRED", "SILENT_DISABLED", "SILENT_PATH_DENIED", "SILENT_ACCESS_DENIED", "SILENT_LINK_NOT_ALLOWED":
		return http.StatusForbidden
	case "SILENT_NOT_FOUND", "SILENT_FILE_EXISTS", "SILENT_CONFLICT", "SILENT_IS_DIRECTORY", "SILENT_NOT_DIRECTORY", "SILENT_BINARY_CONTENT":
		return http.StatusConflict
	case "SILENT_FILE_TOO_LARGE", "SILENT_REQUEST_TOO_LARGE":
		return http.StatusRequestEntityTooLarge
	case "SILENT_BUSY", "SILENT_CAPACITY":
		return http.StatusTooManyRequests
	case "SILENT_UNAVAILABLE", "SILENT_ELEVATED_USER_BLOCKED", "SILENT_SYSTEM_FORBIDDEN", "SILENT_OUTCOME_UNKNOWN":
		return http.StatusServiceUnavailable
	default:
		return http.StatusServiceUnavailable
	}
}

func silentStartupErrorCode(err error) string {
	var diagErr *silentWorkerDiagnosticError
	if errors.As(err, &diagErr) && diagErr.diag != "" {
		if strings.HasPrefix(diagErr.diag, "DESKTOP_USER_WORKER system-shell ") {
			return "SILENT_SYSTEM_FORBIDDEN"
		}
		if strings.HasPrefix(diagErr.diag, "DESKTOP_USER_WORKER elevated-shell ") {
			return "SILENT_ELEVATED_USER_BLOCKED"
		}
	}
	return "SILENT_UNAVAILABLE"
}

func (s *silentControl) handler(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/v1/silent" {
			next.ServeHTTP(w, r)
			return
		}
		started := time.Now()
		opForLog := "unknown"
		ownerForLog := ""
		reqIDForLog := ""

		reply := func(status int, value silentReply) {
			value.Protocol = silentProtocolVersion
			s.audit(opForLog, ownerForLog, reqIDForLog, status, value.Code, started)
			w.Header().Set("Content-Type", "application/json")
			w.Header().Set("Cache-Control", "no-store")
			w.WriteHeader(status)
			_ = json.NewEncoder(w).Encode(value)
		}
		fail := func(status int, code string) {
			reply(status, silentReply{OK: false, Code: code})
		}
		allowed := func() bool {
			return r.TLS != nil && len(r.TLS.PeerCertificates) == 1 && paired(s.clients, r.TLS.PeerCertificates[0].Raw)
		}
		if !allowed() {
			fail(http.StatusForbidden, "SILENT_UNPAIRED")
			return
		}
		digest := sha256.Sum256(r.TLS.PeerCertificates[0].Raw)
		owner := hex.EncodeToString(digest[:])
		ownerForLog = owner

		if r.Method != http.MethodPost || r.URL.RawQuery != "" {
			http.NotFound(w, r)
			return
		}
		if r.Header.Get("Content-Type") != "application/json" {
			fail(http.StatusUnsupportedMediaType, "SILENT_BAD_REQUEST")
			return
		}

		// Raise per-request deadlines cleanly above http.Server's 3s default.
		controller := http.NewResponseController(w)
		_ = controller.SetReadDeadline(time.Now().Add(30 * time.Second))
		_ = controller.SetWriteDeadline(time.Now().Add(145 * time.Second))

		bodyBytes, readErr := io.ReadAll(http.MaxBytesReader(w, r.Body, silentMaxBodyBytes))
		if readErr != nil {
			var maxErr *http.MaxBytesError
			if errors.As(readErr, &maxErr) {
				fail(http.StatusRequestEntityTooLarge, "SILENT_REQUEST_TOO_LARGE")
				return
			}
			fail(http.StatusBadRequest, "SILENT_BAD_REQUEST")
			return
		}

		var request silentRequest
		decoder := json.NewDecoder(bytes.NewReader(bodyBytes))
		decoder.DisallowUnknownFields()
		if decoder.Decode(&request) != nil || decoder.Decode(new(any)) != io.EOF || !validSilentOp(request.Op) {
			fail(http.StatusBadRequest, "SILENT_BAD_REQUEST")
			return
		}
		opForLog = request.Op

		maxForOp := silentDefaultBodyBytes
		if request.Op == "file.write" {
			maxForOp = silentMaxBodyBytes
		} else if request.Op == "exec" {
			maxForOp = silentExecBodyBytes
		}
		if len(bodyBytes) > maxForOp {
			fail(http.StatusRequestEntityTooLarge, "SILENT_REQUEST_TOO_LARGE")
			return
		}

		trimmedParams := bytes.TrimSpace(request.Params)
		if request.Op == "capabilities" {
			if request.RequestID != "" || len(trimmedParams) != 0 {
				fail(http.StatusBadRequest, "SILENT_BAD_REQUEST")
				return
			}
		} else {
			if !fileID.MatchString(request.RequestID) {
				fail(http.StatusBadRequest, "SILENT_BAD_REQUEST")
				return
			}
			// Only record requestId in audit logs AFTER strict 32-hex validation.
			reqIDForLog = request.RequestID
			if len(trimmedParams) > 0 && trimmedParams[0] != '{' {
				fail(http.StatusBadRequest, "SILENT_BAD_REQUEST")
				return
			}
		}

		reqDeadline := 30 * time.Second
		if request.Op == "exec" {
			timeoutMs, ok := parseExecTimeoutMs(trimmedParams)
			if !ok {
				fail(http.StatusBadRequest, "SILENT_BAD_REQUEST")
				return
			}
			reqDeadline = time.Duration(timeoutMs)*time.Millisecond + 15*time.Second
		}

		// Re-check revocation after body read.
		if !allowed() {
			fail(http.StatusForbidden, "SILENT_UNPAIRED")
			return
		}

		policy := loadSilentPolicy(s.policyPath)
		if request.Op == "capabilities" && !policy.Enabled {
			reply(http.StatusOK, silentReply{OK: true, Result: silentDisabledCapabilities(policy)})
			return
		}
		if !policy.Enabled {
			fail(http.StatusForbidden, "SILENT_DISABLED")
			return
		}
		if s.worker == nil || s.worker.executable == "" {
			fail(http.StatusServiceUnavailable, "SILENT_UNAVAILABLE")
			return
		}

		if request.Op == "exec" {
			if !s.acquireExecSlot(owner) {
				fail(http.StatusTooManyRequests, "SILENT_CAPACITY")
				return
			}
			defer s.releaseExecSlot(owner)
		}

		owners, err := terminalOwners(s.clients)
		if err != nil {
			fail(http.StatusForbidden, "SILENT_UNPAIRED")
			return
		}

		reqCtx, cancelReq := context.WithTimeout(r.Context(), reqDeadline)
		defer cancelReq()

		if _, err := s.worker.sync(reqCtx, owners, policy); err != nil {
			fail(http.StatusServiceUnavailable, silentStartupErrorCode(err))
			return
		}
		if !allowed() {
			fail(http.StatusForbidden, "SILENT_UNPAIRED")
			return
		}

		callID := request.RequestID
		if callID == "" {
			// Synthesize a local 32-hex correlation ID for capabilities.
			sum := sha256.Sum256([]byte(fmt.Sprintf("cap:%s:%d", owner, started.UnixNano())))
			callID = hex.EncodeToString(sum[:16])
		}

		abortReason := ""
		activeCall := &silentActiveCall{
			owner:     owner,
			op:        request.Op,
			cancelReq: cancelReq,
			reason:    &abortReason,
		}
		s.activeMu.Lock()
		if s.active == nil {
			s.active = map[string]*silentActiveCall{}
		}
		if _, dup := s.active[callID]; dup {
			s.activeMu.Unlock()
			fail(http.StatusBadRequest, "SILENT_BAD_REQUEST")
			return
		}
		s.active[callID] = activeCall
		s.activeMu.Unlock()
		defer func() {
			s.activeMu.Lock()
			delete(s.active, callID)
			s.activeMu.Unlock()
		}()

		frame, reqErr := s.worker.request(reqCtx, callID, owner, request.Op, trimmedParams)

		// Re-check revocation & policy after worker returns so a revoked peer
		// or freshly disabled host never receives results.
		if !allowed() {
			if freshOwners, err := terminalOwners(s.clients); err == nil {
				syncCtx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
				_, _ = s.worker.sync(syncCtx, freshOwners, loadSilentPolicy(s.policyPath))
				cancel()
			}
			fail(http.StatusForbidden, "SILENT_UNPAIRED")
			return
		}
		if request.Op != "capabilities" && !loadSilentPolicy(s.policyPath).Enabled {
			fail(http.StatusForbidden, "SILENT_DISABLED")
			return
		}

		if reqErr != nil {
			activeCall.mu.Lock()
			reason := abortReason
			activeCall.mu.Unlock()
			if reason != "" {
				fail(silentStatusForCode(reason), reason)
				return
			}
			fail(http.StatusServiceUnavailable, "SILENT_OUTCOME_UNKNOWN")
			return
		}

		if !fileID.MatchString(frame.Instance) {
			fail(http.StatusServiceUnavailable, "SILENT_OUTCOME_UNKNOWN")
			return
		}
		if !frame.OK {
			code := frame.Code
			if !silentErrorCodePattern.MatchString(code) {
				code = "SILENT_OUTCOME_UNKNOWN"
			}
			status := silentStatusForCode(code)
			out := silentReply{OK: false, Code: code, Instance: frame.Instance}
			// Preserve actualSha256 conflict payload on SILENT_CONFLICT only.
			if code == "SILENT_CONFLICT" && len(frame.Result) > 0 && json.Valid(frame.Result) {
				out.Result = frame.Result
			}
			reply(status, out)
			return
		}

		reply(http.StatusOK, silentReply{
			OK:       true,
			Instance: frame.Instance,
			Result:   frame.Result,
		})
	})
}
