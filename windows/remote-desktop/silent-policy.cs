using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Web.Script.Serialization;

namespace ClipRelay.Remote {
    public sealed class SilentPolicy {
        public bool Enabled;
        public string Mode = "full";
        public string[] AllowedRoots = new string[0];
        public bool AllowElevatedUser;

        public static SilentPolicy DefaultDisabled() {
            return new SilentPolicy {
                Enabled = false,
                Mode = "full",
                AllowedRoots = new string[0],
                AllowElevatedUser = false
            };
        }
    }

    public static class SilentPolicyStore {
        public const int MaxPolicyFileBytes = 64 * 1024;
        public const int MaxAllowedRoots = 64;
        public const int MaxRootLength = 1024;

        static JavaScriptSerializer Json() {
            return new JavaScriptSerializer { MaxJsonLength = MaxPolicyFileBytes, RecursionLimit = 16 };
        }

        public static string DefaultSettingsPath() {
            return Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData),
                "ClipRelay", "Remote", "service.json");
        }

        public static bool ReadAllowElevatedFromStateRoot() {
            return ReadAllowElevatedFromFile(DefaultSettingsPath());
        }

        public static bool ReadAllowElevatedFromFile(string path) {
            SilentPolicy policy = LoadFromServiceJson(path);
            return policy.Enabled && policy.AllowElevatedUser;
        }

        public static SilentPolicy LoadFromServiceJson(string path) {
            try {
                if (String.IsNullOrEmpty(path) || !File.Exists(path)) return SilentPolicy.DefaultDisabled();
                var info = new FileInfo(path);
                if (info.Length <= 0 || info.Length > MaxPolicyFileBytes) return SilentPolicy.DefaultDisabled();
                var map = Json().Deserialize<Dictionary<string, object>>(File.ReadAllText(path));
                return ParseFromSettingsMap(map);
            } catch {
                return SilentPolicy.DefaultDisabled();
            }
        }

        public static SilentPolicy ParseFromSettingsMap(Dictionary<string, object> map) {
            if (map == null) return SilentPolicy.DefaultDisabled();
            object rawEnabled;
            if (!map.TryGetValue("silentEnabled", out rawEnabled) || !(rawEnabled is bool) || !(bool)rawEnabled) {
                return SilentPolicy.DefaultDisabled();
            }

            bool allowElevated = false;
            object rawElevated;
            if (map.TryGetValue("silentAllowElevatedUser", out rawElevated) && rawElevated != null) {
                if (!(rawElevated is bool)) return SilentPolicy.DefaultDisabled();
                allowElevated = (bool)rawElevated;
            }

            string[] roots;
            object rawRoots;
            if (map.TryGetValue("silentAllowedRoots", out rawRoots) && rawRoots != null) {
                if (!TryParseRoots(rawRoots, out roots)) return SilentPolicy.DefaultDisabled();
            } else {
                roots = new string[0];
            }

            string mode = roots.Length > 0 ? "scoped" : "full";
            object rawMode;
            if (map.TryGetValue("silentMode", out rawMode) && rawMode != null) {
                string parsedMode = rawMode as string;
                if (parsedMode != "full" && parsedMode != "scoped") return SilentPolicy.DefaultDisabled();
                mode = parsedMode;
            }

            return new SilentPolicy {
                Enabled = true,
                Mode = mode,
                AllowedRoots = roots,
                AllowElevatedUser = allowElevated
            };
        }

        public static SilentPolicy ParseFromSyncMap(Dictionary<string, object> map) {
            if (map == null) return SilentPolicy.DefaultDisabled();
            object rawEnabled;
            if (!map.TryGetValue("enabled", out rawEnabled) || !(rawEnabled is bool) || !(bool)rawEnabled) {
                return SilentPolicy.DefaultDisabled();
            }

            bool allowElevated = false;
            object rawElevated;
            if (map.TryGetValue("allowElevatedUser", out rawElevated) && rawElevated != null) {
                if (!(rawElevated is bool)) return SilentPolicy.DefaultDisabled();
                allowElevated = (bool)rawElevated;
            }

            string[] roots;
            object rawRoots;
            if (map.TryGetValue("allowedRoots", out rawRoots) && rawRoots != null) {
                if (!TryParseRoots(rawRoots, out roots)) return SilentPolicy.DefaultDisabled();
            } else {
                roots = new string[0];
            }

            string mode = roots.Length > 0 ? "scoped" : "full";
            object rawMode;
            if (map.TryGetValue("mode", out rawMode) && rawMode != null) {
                string parsedMode = rawMode as string;
                if (parsedMode != "full" && parsedMode != "scoped") return SilentPolicy.DefaultDisabled();
                mode = parsedMode;
            }

            return new SilentPolicy {
                Enabled = true,
                Mode = mode,
                AllowedRoots = roots,
                AllowElevatedUser = allowElevated
            };
        }

        static bool TryParseRoots(object raw, out string[] roots) {
            roots = new string[0];
            var array = raw as IList;
            if (array == null || array.Count > MaxAllowedRoots) return false;
            var list = new List<string>(array.Count);
            for (int i = 0; i < array.Count; i++) {
                string item = array[i] as string;
                if (String.IsNullOrWhiteSpace(item)) return false;
                string trimmed = item.Trim();
                if (trimmed.Length == 0 || trimmed.Length > MaxRootLength || HasControlChar(trimmed)) return false;
                list.Add(trimmed);
            }
            roots = list.ToArray();
            return true;
        }

        static bool HasControlChar(string value) {
            for (int i = 0; i < value.Length; i++) {
                char ch = value[i];
                if (ch == '\0' || ch < 0x20) return true;
            }
            return false;
        }

        // Local-only HostService named-pipe handler for reading/updating silent
        // channel opt-in settings in ACL-protected service.json.
        public static object HandlePipeRequest(
            Dictionary<string, object> settings,
            Dictionary<string, object> request,
            Action saveSettings) {
            if (settings == null || request == null) throw new ArgumentException("Invalid silent policy request");

            // Validate every field on candidate values first before mutating live settings.
            foreach (string key in request.Keys) {
                if (key != "action" && key != "enabled" && key != "allowElevatedUser" && key != "allowedRoots" && key != "mode") {
                    throw new ArgumentException("Unknown silentPolicy field: " + key);
                }
            }

            bool hasEnabled = false, nextEnabled = false;
            object rawEnabled;
            if (request.TryGetValue("enabled", out rawEnabled)) {
                if (!(rawEnabled is bool)) throw new ArgumentException("Invalid silentEnabled value");
                hasEnabled = true;
                nextEnabled = (bool)rawEnabled;
            }

            bool hasElevated = false, nextElevated = false;
            object rawElevated;
            if (request.TryGetValue("allowElevatedUser", out rawElevated)) {
                if (!(rawElevated is bool)) throw new ArgumentException("Invalid silentAllowElevatedUser value");
                hasElevated = true;
                nextElevated = (bool)rawElevated;
            }

            bool hasRoots = false;
            string[] nextRoots = null;
            object rawRoots;
            if (request.TryGetValue("allowedRoots", out rawRoots)) {
                if (!TryParseRoots(rawRoots, out nextRoots)) throw new ArgumentException("Invalid silentAllowedRoots value");
                hasRoots = true;
            }

            bool hasMode = false;
            string nextMode = null;
            object rawMode;
            if (request.TryGetValue("mode", out rawMode)) {
                string mode = rawMode as string;
                if (mode != "full" && mode != "scoped") throw new ArgumentException("Invalid silentMode value");
                hasMode = true;
                nextMode = mode;
            }

            bool mutated = hasEnabled || hasElevated || hasRoots || hasMode;
            if (mutated) {
                // Snapshot prior values so a save failure rolls back in-memory state cleanly.
                string[] trackedKeys = new[] { "silentEnabled", "silentAllowElevatedUser", "silentAllowedRoots", "silentMode" };
                var backupExists = new Dictionary<string, bool>();
                var backupValues = new Dictionary<string, object>();
                for (int i = 0; i < trackedKeys.Length; i++) {
                    string k = trackedKeys[i];
                    object prev;
                    bool exists = settings.TryGetValue(k, out prev);
                    backupExists[k] = exists;
                    backupValues[k] = prev;
                }
                try {
                    if (hasEnabled) settings["silentEnabled"] = nextEnabled;
                    if (hasElevated) settings["silentAllowElevatedUser"] = nextElevated;
                    if (hasRoots) settings["silentAllowedRoots"] = nextRoots;
                    if (hasMode) settings["silentMode"] = nextMode;
                    if (saveSettings != null) saveSettings();
                } catch {
                    for (int i = 0; i < trackedKeys.Length; i++) {
                        string k = trackedKeys[i];
                        if (backupExists[k]) settings[k] = backupValues[k];
                        else settings.Remove(k);
                    }
                    throw;
                }
            }

            SilentPolicy current = ParseFromSettingsMap(settings);
            object persistedElevated;
            bool storedElevated = settings.TryGetValue("silentAllowElevatedUser", out persistedElevated) && persistedElevated is bool && (bool)persistedElevated;
            string[] storedRoots = current.AllowedRoots;
            object persistedRoots;
            if (!current.Enabled && settings.TryGetValue("silentAllowedRoots", out persistedRoots)) {
                string[] parsed;
                if (TryParseRoots(persistedRoots, out parsed)) storedRoots = parsed;
            }
            string storedMode = current.Enabled ? current.Mode : (storedRoots.Length > 0 ? "scoped" : "full");
            object persistedMode;
            if (!current.Enabled && settings.TryGetValue("silentMode", out persistedMode) && persistedMode is string) {
                string m = (string)persistedMode;
                if (m == "full" || m == "scoped") storedMode = m;
            }

            return new {
                enabled = current.Enabled,
                mode = storedMode,
                allowedRoots = storedRoots,
                allowElevatedUser = current.Enabled ? current.AllowElevatedUser : storedElevated
            };
        }
    }
}
