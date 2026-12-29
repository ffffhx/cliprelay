package inputfocus

import (
	"encoding/json"
	"strings"
	"unicode"
)

const (
	silentModeFull   = "full"
	silentModeScoped = "scoped"
)

// silentPolicy is read strictly from ACL-protected local host storage
// (service.json on Windows). Every malformed or missing value fails closed.
type silentPolicy struct {
	Enabled           bool     `json:"enabled"`
	Mode              string   `json:"mode"`
	AllowedRoots      []string `json:"allowedRoots"`
	AllowElevatedUser bool     `json:"allowElevatedUser"`
}

func defaultSilentPolicy() silentPolicy {
	return silentPolicy{
		Enabled:           false,
		Mode:              silentModeFull,
		AllowedRoots:      []string{},
		AllowElevatedUser: false,
	}
}

func loadSilentPolicy(path string) silentPolicy {
	policy := defaultSilentPolicy()
	if path == "" {
		return policy
	}
	raw, err := readSmallFile(path, 64*1024)
	if err != nil {
		return policy
	}
	var fields map[string]json.RawMessage
	if json.Unmarshal(raw, &fields) != nil || fields == nil {
		return policy
	}
	enabledRaw, hasEnabled := fields["silentEnabled"]
	if !hasEnabled {
		return policy
	}
	var enabled bool
	if json.Unmarshal(enabledRaw, &enabled) != nil || !enabled {
		return policy
	}

	allowElevated := false
	if rawElevated, ok := fields["silentAllowElevatedUser"]; ok && string(rawElevated) != "null" {
		if json.Unmarshal(rawElevated, &allowElevated) != nil {
			return defaultSilentPolicy()
		}
	}

	roots := []string{}
	if rawRoots, ok := fields["silentAllowedRoots"]; ok && string(rawRoots) != "null" {
		var parsed []string
		if json.Unmarshal(rawRoots, &parsed) != nil || len(parsed) > 64 {
			return defaultSilentPolicy()
		}
		for _, root := range parsed {
			trimmed := strings.TrimSpace(root)
			if trimmed == "" || len(trimmed) > 1024 || strings.IndexFunc(trimmed, func(r rune) bool {
				return r == 0 || unicode.IsControl(r)
			}) >= 0 {
				return defaultSilentPolicy()
			}
			roots = append(roots, trimmed)
		}
	}

	mode := silentModeFull
	if rawMode, ok := fields["silentMode"]; ok && string(rawMode) != "null" {
		if json.Unmarshal(rawMode, &mode) != nil || (mode != silentModeFull && mode != silentModeScoped) {
			return defaultSilentPolicy()
		}
	} else if len(roots) > 0 {
		mode = silentModeScoped
	}

	return silentPolicy{
		Enabled:           true,
		Mode:              mode,
		AllowedRoots:      roots,
		AllowElevatedUser: allowElevated,
	}
}
