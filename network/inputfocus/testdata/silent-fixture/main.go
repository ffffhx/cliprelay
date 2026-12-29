package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"os"
	"sync"
	"time"
)

const instanceID = "0123456789abcdef0123456789abcdef"

type inbound struct {
	Kind   string          `json:"kind"`
	ID     string          `json:"id"`
	Owner  string          `json:"owner"`
	Op     string          `json:"op"`
	Owners []string        `json:"owners"`
	Policy json.RawMessage `json:"policy"`
	Params map[string]any  `json:"params"`
}

func main() {
	if fail := os.Getenv("CLIPRELAY_SILENT_FIXTURE_FAIL_STDERR"); fail != "" {
		_, _ = os.Stderr.WriteString(fail)
		os.Exit(2)
	}

	var outMu sync.Mutex
	writeJSON := func(v any) {
		b, _ := json.Marshal(v)
		outMu.Lock()
		_, _ = os.Stdout.Write(append(b, '\n'))
		outMu.Unlock()
	}

	var cancelMu sync.Mutex
	cancels := map[string]chan struct{}{}

	journalPath := os.Getenv("CLIPRELAY_SILENT_FIXTURE_JOURNAL")
	recordJournal := func(line []byte) {
		if journalPath == "" {
			return
		}
		f, err := os.OpenFile(journalPath, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0600)
		if err != nil {
			return
		}
		_, _ = f.Write(append(line, '\n'))
		_ = f.Close()
	}

	scanner := bufio.NewScanner(os.Stdin)
	scanner.Buffer(make([]byte, 64*1024), 4*1024*1024)
	for scanner.Scan() {
		raw := append([]byte(nil), scanner.Bytes()...)
		recordJournal(raw)
		var msg inbound
		if json.Unmarshal(raw, &msg) != nil {
			os.Exit(2)
		}
		switch msg.Kind {
		case "sync":
			writeJSON(map[string]any{
				"kind":     "sync_ack",
				"ok":       true,
				"instance": instanceID,
			})
		case "cancel":
			cancelMu.Lock()
			if ch, ok := cancels[msg.ID]; ok {
				close(ch)
				delete(cancels, msg.ID)
			}
			cancelMu.Unlock()
		case "req":
			go func(m inbound) {
				ch := make(chan struct{})
				cancelMu.Lock()
				cancels[m.ID] = ch
				cancelMu.Unlock()
				defer func() {
					cancelMu.Lock()
					delete(cancels, m.ID)
					cancelMu.Unlock()
				}()

				if m.Op == "capabilities" {
					writeJSON(map[string]any{
						"kind":     "res",
						"id":       m.ID,
						"ok":       true,
						"instance": instanceID,
						"result": map[string]any{
							"protocol":  1,
							"enabled":   true,
							"platform":  "windows",
							"arch":      "amd64",
							"elevation": "standard-user",
							"shells":    []string{"powershell", "cmd"},
							"ops":       []string{"capabilities", "exec", "file.read", "file.write", "file.stat", "file.list", "file.hash"},
							"limits": map[string]int{
								"maxTimeoutMs":       120000,
								"defaultTimeoutMs":   30000,
								"maxOutputBytes":     1048576,
								"defaultOutputBytes": 262144,
								"maxFileReadBytes":   2097152,
								"maxFileWriteBytes":  2097152,
								"maxConcurrentExec":  4,
							},
							"policy": map[string]any{
								"mode":         "full",
								"allowedRoots": []string{},
							},
						},
					})
					return
				}

				if delayVal, ok := m.Params["delayMs"].(float64); ok && delayVal > 0 {
					if marker, ok := m.Params["readyFile"].(string); ok && marker != "" {
						_ = os.WriteFile(marker, []byte("ready"), 0600)
					}
					timer := time.NewTimer(time.Duration(delayVal) * time.Millisecond)
					defer timer.Stop()
					select {
					case <-timer.C:
					case <-ch:
						if marker, ok := m.Params["cancelFile"].(string); ok && marker != "" {
							_ = os.WriteFile(marker, []byte("cancelled"), 0600)
						}
						writeJSON(map[string]any{
							"kind":     "res",
							"id":       m.ID,
							"ok":       false,
							"code":     "SILENT_OUTCOME_UNKNOWN",
							"instance": instanceID,
						})
						return
					}
				}

				if failCode, ok := m.Params["failCode"].(string); ok && failCode != "" {
					resp := map[string]any{
						"kind":     "res",
						"id":       m.ID,
						"ok":       false,
						"code":     failCode,
						"instance": instanceID,
					}
					if failCode == "SILENT_CONFLICT" {
						resp["result"] = map[string]any{"actualSha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}
					}
					writeJSON(resp)
					return
				}

				if m.Op == "exec" {
					writeJSON(map[string]any{
						"kind":     "res",
						"id":       m.ID,
						"ok":       true,
						"instance": instanceID,
						"result": map[string]any{
							"exitCode":        0,
							"timedOut":        false,
							"durationMs":      5,
							"stdout":          fmt.Sprintf("ok:%s", m.ID),
							"stderr":          "",
							"stdoutBytes":     len(m.ID) + 3,
							"stderrBytes":     0,
							"stdoutTruncated": false,
							"stderrTruncated": false,
							"encoding":        "utf8",
							"cwd":             "C:\\Users\\test",
						},
					})
					return
				}

				writeJSON(map[string]any{
					"kind":     "res",
					"id":       m.ID,
					"ok":       true,
					"instance": instanceID,
					"result": map[string]any{
						"op":    m.Op,
						"owner": m.Owner,
						"echo":  m.Params,
					},
				})
			}(msg)
		}
	}
}
