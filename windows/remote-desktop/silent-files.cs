using System;
using System.Collections.Generic;
using System.IO;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using Microsoft.Win32.SafeHandles;

namespace ClipRelay.Remote {
    public sealed class SilentFault : Exception {
        public readonly string Code;
        public readonly string ActualSha256;

        public SilentFault(string code, string actualSha256 = null) : base(code) {
            Code = code;
            ActualSha256 = actualSha256;
        }
    }

    public sealed class SilentFiles {
        public const int DefaultReadBytes = 262144;
        public const int MaxReadBytes = 2097152;
        public const int MaxWriteBytes = 2097152;
        public const long MaxHashBytes = 512L * 1024L * 1024L;
        public const int DefaultListLimit = 200;
        public const int MaxListLimit = 500;
        public const int MaxPathLength = 1024;
        const string TempPrefix = ".cliprelay-silent-";

        static readonly Regex Sha256Pattern = new Regex("\\A[0-9a-f]{64}\\z", RegexOptions.Compiled);
        static readonly Regex ReservedDosPattern = new Regex("\\A(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])\\z", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly DateTime UnixEpoch = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc);
        static readonly UTF8Encoding StrictUtf8 = new UTF8Encoding(false, true);

        readonly string[] blockedRoots;
        readonly string userHome;
        readonly object pathLocksGate = new object();
        readonly Dictionary<string, PathLockEntry> pathLocks = new Dictionary<string, PathLockEntry>(StringComparer.OrdinalIgnoreCase);

        // Internal test hook invoked after temp file flush and before commit lock/replace.
        internal Action BeforeCommitHook;

        sealed class PathLockEntry {
            public readonly object Gate = new object();
            public int RefCount;
        }

        const uint FILE_READ_ATTRIBUTES = 0x0080;
        const uint FILE_SHARE_ALL = 0x00000007;
        const uint OPEN_EXISTING = 3;
        const uint FILE_FLAG_BACKUP_SEMANTICS = 0x02000000;

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool MoveFileExW(string existingFileName, string newFileName, uint flags);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern uint GetFinalPathNameByHandleW(SafeFileHandle file, StringBuilder path, uint size, uint flags);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern SafeFileHandle CreateFileW(
            string fileName,
            uint desiredAccess,
            uint shareMode,
            IntPtr securityAttributes,
            uint creationDisposition,
            uint flagsAndAttributes,
            IntPtr templateFile);

        PathLockEntry AcquirePathLock(string canonicalPath) {
            lock (pathLocksGate) {
                PathLockEntry entry;
                if (!pathLocks.TryGetValue(canonicalPath, out entry)) {
                    entry = new PathLockEntry();
                    pathLocks[canonicalPath] = entry;
                }
                entry.RefCount++;
                return entry;
            }
        }

        void ReleasePathLock(string canonicalPath, PathLockEntry entry) {
            lock (pathLocksGate) {
                entry.RefCount--;
                if (entry.RefCount <= 0) {
                    pathLocks.Remove(canonicalPath);
                }
            }
        }

        static void ThrowIfCancelled(CancellationToken cancellation) {
            if (cancellation.IsCancellationRequested) {
                throw new SilentFault("SILENT_OUTCOME_UNKNOWN");
            }
        }

        public SilentFiles(string[] extraBlockedRoots = null, string homeDirectory = null) {
            userHome = !String.IsNullOrEmpty(homeDirectory)
                ? homeDirectory
                : Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);

            var blocked = new List<string>();
            AddBlocked(blocked, Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "ClipRelay"));
            AddBlocked(blocked, Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "ClipRelay"));
            if (extraBlockedRoots != null) {
                for (int i = 0; i < extraBlockedRoots.Length; i++) AddBlocked(blocked, extraBlockedRoots[i]);
            }
            blockedRoots = blocked.ToArray();
        }

        static void AddBlocked(List<string> list, string dir) {
            if (String.IsNullOrWhiteSpace(dir)) return;
            try {
                list.Add(NormalizeDir(Path.GetFullPath(dir)));
            } catch { }
        }

        static string NormalizeDir(string path) {
            string trimmed = path.TrimEnd('\\', '/');
            if (trimmed.Length == 2 && trimmed[1] == ':') return trimmed + "\\";
            return trimmed;
        }

        static bool IsUnderOrEqual(string candidate, string root) {
            string normCand = NormalizeDir(candidate);
            string normRoot = NormalizeDir(root);
            if (String.Equals(normCand, normRoot, StringComparison.OrdinalIgnoreCase)) return true;
            string prefix = normRoot.EndsWith("\\", StringComparison.Ordinal) ? normRoot : normRoot + "\\";
            return normCand.StartsWith(prefix, StringComparison.OrdinalIgnoreCase);
        }

        static long ToUnixMs(DateTime utc) {
            return (long)(utc.ToUniversalTime() - UnixEpoch).TotalMilliseconds;
        }

        static string HexLower(byte[] bytes) {
            return BitConverter.ToString(bytes).Replace("-", "").ToLowerInvariant();
        }

        static string HashBytes(byte[] bytes) {
            using (var sha = SHA256.Create()) return HexLower(sha.ComputeHash(bytes));
        }

        static string HashStream(Stream stream, CancellationToken cancellation) {
            using (var sha = SHA256.Create()) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = stream.Read(buffer, 0, buffer.Length)) > 0) {
                    ThrowIfCancelled(cancellation);
                    sha.TransformBlock(buffer, 0, read, null, 0);
                }
                sha.TransformFinalBlock(new byte[0], 0, 0);
                return HexLower(sha.Hash);
            }
        }

        static string HashFilePath(string fullPath, CancellationToken cancellation) {
            using (var stream = new FileStream(fullPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete)) {
                return HashStream(stream, cancellation);
            }
        }

        static bool HasControlChar(string value) {
            for (int i = 0; i < value.Length; i++) {
                char ch = value[i];
                if (ch == '\0' || ch < 0x20) return true;
            }
            return false;
        }

        static string GetFinalPath(SafeFileHandle handle) {
            var sb = new StringBuilder(1024);
            uint len = GetFinalPathNameByHandleW(handle, sb, (uint)sb.Capacity, 0);
            if (len == 0) return null;
            if (len >= sb.Capacity) {
                sb = new StringBuilder((int)len + 2);
                len = GetFinalPathNameByHandleW(handle, sb, (uint)sb.Capacity, 0);
                if (len == 0) return null;
            }
            string result = sb.ToString();
            if (result.StartsWith("\\\\?\\UNC\\", StringComparison.OrdinalIgnoreCase)) return "\\\\" + result.Substring(8);
            if (result.StartsWith("\\\\?\\", StringComparison.Ordinal)) return result.Substring(4);
            return result;
        }

        public string ValidateAndResolvePath(string rawPath, SilentPolicy policy, bool allowReparseTarget, bool checkExistingReparse) {
            if (String.IsNullOrWhiteSpace(rawPath) || rawPath.Length > MaxPathLength || HasControlChar(rawPath)) {
                throw new SilentFault("SILENT_BAD_PATH");
            }
            string expanded = rawPath;
            if (expanded == "~" || expanded.StartsWith("~\\", StringComparison.Ordinal) || expanded.StartsWith("~/", StringComparison.Ordinal)) {
                if (String.IsNullOrEmpty(userHome)) throw new SilentFault("SILENT_BAD_PATH");
                expanded = expanded.Length == 1
                    ? userHome
                    : Path.Combine(userHome, expanded.Substring(2));
            }
            // Reject UNC, device namespaces, and bare relative paths.
            if (expanded.StartsWith("\\\\", StringComparison.Ordinal) ||
                expanded.StartsWith("//", StringComparison.Ordinal) ||
                expanded.StartsWith("\\??\\", StringComparison.Ordinal)) {
                throw new SilentFault("SILENT_PATH_DENIED");
            }
            if (expanded.Length < 3 || !Char.IsLetter(expanded[0]) || expanded[1] != ':' || (expanded[2] != '\\' && expanded[2] != '/')) {
                throw new SilentFault("SILENT_BAD_PATH");
            }
            // Reject Windows Alternate Data Streams (: outside drive prefix).
            if (expanded.IndexOf(':', 2) >= 0) {
                throw new SilentFault("SILENT_BAD_PATH");
            }

            string normalized;
            try {
                normalized = Path.GetFullPath(expanded);
            } catch {
                throw new SilentFault("SILENT_BAD_PATH");
            }

            // Validate every path component against reserved DOS names, trailing dots/spaces, and temp files.
            string root = Path.GetPathRoot(normalized);
            string rest = normalized.Substring(root.Length);
            if (rest.Length > 0) {
                string[] parts = rest.Split(new[] { '\\', '/' }, StringSplitOptions.RemoveEmptyEntries);
                for (int i = 0; i < parts.Length; i++) {
                    string part = parts[i];
                    if (part.Length == 0 || part != part.TrimEnd(' ', '.') || part == "." || part == "..") {
                        throw new SilentFault("SILENT_BAD_PATH");
                    }
                    if (part.StartsWith(TempPrefix, StringComparison.OrdinalIgnoreCase)) {
                        throw new SilentFault("SILENT_PATH_DENIED");
                    }
                    string stem = part.Split('.')[0];
                    if (ReservedDosPattern.IsMatch(stem)) {
                        throw new SilentFault("SILENT_BAD_PATH");
                    }
                }
            }

            CheckPolicyBounds(normalized, policy);

            if (checkExistingReparse) {
                RejectReparsePoints(normalized, !allowReparseTarget);
            }
            return normalized;
        }

        void CheckPolicyBounds(string fullPath, SilentPolicy policy) {
            if (fullPath.StartsWith("\\\\", StringComparison.Ordinal)) {
                throw new SilentFault("SILENT_PATH_DENIED");
            }
            for (int i = 0; i < blockedRoots.Length; i++) {
                if (IsUnderOrEqual(fullPath, blockedRoots[i])) {
                    throw new SilentFault("SILENT_PATH_DENIED");
                }
            }
            if (policy != null && policy.Mode == "scoped") {
                bool matched = false;
                if (policy.AllowedRoots != null) {
                    for (int i = 0; i < policy.AllowedRoots.Length; i++) {
                        string root = ResolveScopeRoot(policy.AllowedRoots[i]);
                        if (root != null && IsUnderOrEqual(fullPath, root)) {
                            matched = true;
                            break;
                        }
                    }
                }
                if (!matched) throw new SilentFault("SILENT_PATH_DENIED");
            }
        }

        string ResolveScopeRoot(string rawRoot) {
            if (String.IsNullOrWhiteSpace(rawRoot)) return null;
            string expanded = rawRoot;
            if (expanded == "~" || expanded.StartsWith("~\\", StringComparison.Ordinal) || expanded.StartsWith("~/", StringComparison.Ordinal)) {
                if (String.IsNullOrEmpty(userHome)) return null;
                expanded = expanded.Length == 1 ? userHome : Path.Combine(userHome, expanded.Substring(2));
            }
            if (expanded.StartsWith("\\\\", StringComparison.Ordinal) || expanded.StartsWith("//", StringComparison.Ordinal)) return null;
            try {
                string full = Path.GetFullPath(expanded);
                for (int i = 0; i < blockedRoots.Length; i++) {
                    if (IsUnderOrEqual(full, blockedRoots[i])) return null;
                }
                return full;
            } catch {
                return null;
            }
        }

        static bool ExistsEntry(string path) {
            return File.Exists(path) || Directory.Exists(path);
        }

        static bool IsReparse(string path) {
            if (!ExistsEntry(path)) return false;
            return (File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0;
        }

        static void RejectReparsePoints(string fullPath, bool includeTarget) {
            string root = Path.GetPathRoot(fullPath);
            string current = includeTarget ? fullPath : Path.GetDirectoryName(fullPath);
            while (!String.IsNullOrEmpty(current)) {
                if (ExistsEntry(current) && IsReparse(current)) {
                    throw new SilentFault("SILENT_LINK_NOT_ALLOWED");
                }
                if (String.Equals(current, root, StringComparison.OrdinalIgnoreCase)) break;
                current = Path.GetDirectoryName(current);
            }
        }

        public string ValidateDirectoryForExec(string rawPath, SilentPolicy policy) {
            string target = String.IsNullOrWhiteSpace(rawPath) ? userHome : rawPath;
            string full = ValidateAndResolvePath(target, policy, false, true);
            if (!Directory.Exists(full)) {
                if (File.Exists(full)) throw new SilentFault("SILENT_NOT_DIRECTORY");
                throw new SilentFault("SILENT_NOT_FOUND");
            }
            return full;
        }

        static string RequireString(Dictionary<string, object> p, string key) {
            object v;
            if (!p.TryGetValue(key, out v) || !(v is string)) throw new SilentFault("SILENT_BAD_REQUEST");
            return (string)v;
        }

        static string OptionalString(Dictionary<string, object> p, string key, string fallback) {
            object v;
            if (!p.TryGetValue(key, out v) || v == null) return fallback;
            if (!(v is string)) throw new SilentFault("SILENT_BAD_REQUEST");
            return (string)v;
        }

        static bool OptionalBool(Dictionary<string, object> p, string key, bool fallback) {
            object v;
            if (!p.TryGetValue(key, out v) || v == null) return fallback;
            if (!(v is bool)) throw new SilentFault("SILENT_BAD_REQUEST");
            return (bool)v;
        }

        static long OptionalLong(Dictionary<string, object> p, string key, long fallback) {
            object v;
            if (!p.TryGetValue(key, out v) || v == null) return fallback;
            if (v is int) return (int)v;
            if (v is long) return (long)v;
            throw new SilentFault("SILENT_BAD_REQUEST");
        }

        public object Read(Dictionary<string, object> p, SilentPolicy policy, CancellationToken cancellation = default(CancellationToken)) {
            ThrowIfCancelled(cancellation);
            string rawPath = RequireString(p, "path");
            long offset = OptionalLong(p, "offset", 0);
            long maxBytesLong = OptionalLong(p, "maxBytes", DefaultReadBytes);
            string encoding = OptionalString(p, "encoding", "utf8");
            bool followSymlinks = OptionalBool(p, "followSymlinks", false);

            if (offset < 0 || maxBytesLong < 1 || maxBytesLong > MaxReadBytes || (encoding != "utf8" && encoding != "base64")) {
                throw new SilentFault("SILENT_BAD_REQUEST");
            }
            int maxBytes = (int)maxBytesLong;
            string full = ValidateAndResolvePath(rawPath, policy, followSymlinks, !followSymlinks);
            if (Directory.Exists(full)) throw new SilentFault("SILENT_IS_DIRECTORY");
            if (!File.Exists(full)) throw new SilentFault("SILENT_NOT_FOUND");

            using (var stream = new FileStream(full, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete)) {
                string finalPath = GetFinalPath(stream.SafeFileHandle);
                if (!String.IsNullOrEmpty(finalPath)) {
                    CheckPolicyBounds(finalPath, policy);
                }
                long size = stream.Length;
                long mtimeMs = ToUnixMs(File.GetLastWriteTimeUtc(full));
                int toRead = 0;
                if (offset < size) {
                    toRead = (int)Math.Min((long)maxBytes, size - offset);
                }
                byte[] buffer = new byte[toRead];
                if (toRead > 0) {
                    stream.Seek(offset, SeekOrigin.Begin);
                    int total = 0;
                    while (total < toRead) {
                        int n = stream.Read(buffer, total, toRead - total);
                        if (n <= 0) break;
                        total += n;
                    }
                    if (total != toRead) Array.Resize(ref buffer, total);
                }
                bool eof = offset + buffer.Length >= size;

                string content;
                if (encoding == "base64") {
                    content = Convert.ToBase64String(buffer);
                } else {
                    for (int i = 0; i < buffer.Length; i++) {
                        if (buffer[i] == 0) throw new SilentFault("SILENT_BINARY_CONTENT");
                    }
                    try {
                        content = StrictUtf8.GetString(buffer);
                    } catch (DecoderFallbackException) {
                        throw new SilentFault("SILENT_BINARY_CONTENT");
                    }
                }

                string sha256;
                string sha256Scope;
                if (offset == 0 && eof) {
                    sha256 = HashBytes(buffer);
                    sha256Scope = "file";
                } else if (size <= MaxReadBytes) {
                    stream.Seek(0, SeekOrigin.Begin);
                    sha256 = HashStream(stream, cancellation);
                    sha256Scope = "file";
                } else {
                    sha256 = HashBytes(buffer);
                    sha256Scope = "chunk";
                }

                return new {
                    path = full,
                    size = size,
                    offset = offset,
                    bytesRead = buffer.Length,
                    eof = eof,
                    sha256 = sha256,
                    sha256Scope = sha256Scope,
                    mtimeMs = mtimeMs,
                    encoding = encoding,
                    content = content
                };
            }
        }

        public object Write(Dictionary<string, object> p, SilentPolicy policy, CancellationToken cancellation = default(CancellationToken)) {
            ThrowIfCancelled(cancellation);
            string rawPath = RequireString(p, "path");
            string content = RequireString(p, "content");
            string encoding = OptionalString(p, "encoding", "utf8");
            string baseSha256 = OptionalString(p, "baseSha256", null);
            bool createOnly = OptionalBool(p, "createOnly", false);
            bool createParents = OptionalBool(p, "createParents", false);
            bool followSymlinks = OptionalBool(p, "followSymlinks", false);

            // Optional Unix mode accepted and validated for cross-platform parity, ignored on Windows.
            object rawMode;
            if (p.TryGetValue("mode", out rawMode) && rawMode != null) {
                if (!(rawMode is int) || (int)rawMode < 0 || (int)rawMode > 511) throw new SilentFault("SILENT_BAD_REQUEST");
            }

            if (followSymlinks || (encoding != "utf8" && encoding != "base64")) {
                throw new SilentFault("SILENT_BAD_REQUEST");
            }
            if (baseSha256 != null && createOnly) {
                throw new SilentFault("SILENT_BAD_REQUEST");
            }
            if (baseSha256 != null && !Sha256Pattern.IsMatch(baseSha256)) {
                throw new SilentFault("SILENT_BAD_REQUEST");
            }

            byte[] data;
            if (encoding == "base64") {
                try {
                    data = Convert.FromBase64String(content);
                } catch (FormatException) {
                    throw new SilentFault("SILENT_BAD_REQUEST");
                }
            } else {
                data = new UTF8Encoding(false).GetBytes(content);
            }
            if (data.Length > MaxWriteBytes) {
                throw new SilentFault("SILENT_FILE_TOO_LARGE");
            }

            string full = ValidateAndResolvePath(rawPath, policy, false, true);
            if (Directory.Exists(full)) throw new SilentFault("SILENT_IS_DIRECTORY");

            string parent = Path.GetDirectoryName(full);
            if (String.IsNullOrEmpty(parent)) throw new SilentFault("SILENT_BAD_PATH");
            if (!Directory.Exists(parent)) {
                if (!createParents) throw new SilentFault("SILENT_NOT_FOUND");
                CreateParentsSafely(parent, policy);
            }
            RejectReparsePoints(parent, true);

            string newSha256 = HashBytes(data);
            string tempPath = Path.Combine(parent, TempPrefix + Guid.NewGuid().ToString("N") + ".tmp");
            PathLockEntry pathLock = AcquirePathLock(full);
            try {
                ThrowIfCancelled(cancellation);
                using (var stream = new FileStream(tempPath, FileMode.CreateNew, FileAccess.Write, FileShare.None)) {
                    if (data.Length > 0) stream.Write(data, 0, data.Length);
                    stream.Flush(true);
                }

                if (BeforeCommitHook != null) BeforeCommitHook();
                ThrowIfCancelled(cancellation);

                // Serialize check-and-commit per canonical path so concurrent baseSha256
                // writes cannot silently clobber each other, and cancellation aborts cleanly.
                lock (pathLock.Gate) {
                    ThrowIfCancelled(cancellation);
                    if (Directory.Exists(full)) throw new SilentFault("SILENT_IS_DIRECTORY");
                    RejectReparsePoints(parent, true);
                    bool existed = File.Exists(full);
                    if (existed && IsReparse(full)) throw new SilentFault("SILENT_LINK_NOT_ALLOWED");
                    if (createOnly && existed) throw new SilentFault("SILENT_FILE_EXISTS");

                    string previousSha256 = null;
                    if (existed) {
                        previousSha256 = HashFilePath(full, cancellation);
                    }
                    if (baseSha256 != null) {
                        if (!existed || !String.Equals(previousSha256, baseSha256, StringComparison.Ordinal)) {
                            throw new SilentFault("SILENT_CONFLICT", previousSha256 ?? "");
                        }
                    }

                    ThrowIfCancelled(cancellation);

                    if (createOnly) {
                        if (!MoveFileExW(tempPath, full, 0)) {
                            int err = Marshal.GetLastWin32Error();
                            if (err == 80 || err == 183) throw new SilentFault("SILENT_FILE_EXISTS");
                            if (err == 5) throw new SilentFault("SILENT_ACCESS_DENIED");
                            throw new IOException("MoveFileExW failed: " + err);
                        }
                    } else if (existed) {
                        File.Replace(tempPath, full, null);
                    } else {
                        if (!MoveFileExW(tempPath, full, 0)) {
                            int err = Marshal.GetLastWin32Error();
                            if (err == 80 || err == 183) {
                                if (baseSha256 != null) {
                                    string actual = File.Exists(full) ? HashFilePath(full, cancellation) : "";
                                    throw new SilentFault("SILENT_CONFLICT", actual);
                                }
                                File.Replace(tempPath, full, null);
                            } else if (err == 5) {
                                throw new SilentFault("SILENT_ACCESS_DENIED");
                            } else {
                                throw new IOException("MoveFileExW failed: " + err);
                            }
                        }
                    }

                    long mtimeMs = ToUnixMs(File.GetLastWriteTimeUtc(full));
                    return new {
                        path = full,
                        bytesWritten = data.Length,
                        sha256 = newSha256,
                        previousSha256 = previousSha256,
                        created = !existed,
                        mtimeMs = mtimeMs
                    };
                }
            } finally {
                ReleasePathLock(full, pathLock);
                try { if (File.Exists(tempPath)) File.Delete(tempPath); } catch { }
            }
        }

        void CreateParentsSafely(string directory, SilentPolicy policy) {
            var missing = new Stack<string>();
            string current = directory;
            string root = Path.GetPathRoot(directory);
            while (!String.IsNullOrEmpty(current) && !Directory.Exists(current)) {
                if (File.Exists(current)) throw new SilentFault("SILENT_NOT_DIRECTORY");
                CheckPolicyBounds(current, policy);
                missing.Push(current);
                if (String.Equals(current, root, StringComparison.OrdinalIgnoreCase)) break;
                current = Path.GetDirectoryName(current);
            }
            if (!String.IsNullOrEmpty(current)) {
                RejectReparsePoints(current, true);
            }
            while (missing.Count > 0) {
                string next = missing.Pop();
                Directory.CreateDirectory(next);
            }
        }

        public object Stat(Dictionary<string, object> p, SilentPolicy policy, CancellationToken cancellation = default(CancellationToken)) {
            ThrowIfCancelled(cancellation);
            string rawPath = RequireString(p, "path");
            bool followSymlinks = OptionalBool(p, "followSymlinks", false);
            string full = ValidateAndResolvePath(rawPath, policy, true, !followSymlinks);

            if (!ExistsEntry(full)) {
                return new {
                    exists = false,
                    path = full,
                    kind = "missing",
                    size = 0L,
                    mtimeMs = 0L,
                    @readonly = false,
                    isReparsePoint = false
                };
            }

            if (followSymlinks) {
                using (SafeFileHandle handle = CreateFileW(full, FILE_READ_ATTRIBUTES, FILE_SHARE_ALL, IntPtr.Zero, OPEN_EXISTING, FILE_FLAG_BACKUP_SEMANTICS, IntPtr.Zero)) {
                    if (handle == null || handle.IsInvalid) {
                        int err = Marshal.GetLastWin32Error();
                        if (err == 2 || err == 3) throw new SilentFault("SILENT_NOT_FOUND");
                        throw new SilentFault("SILENT_ACCESS_DENIED");
                    }
                    string finalPath = GetFinalPath(handle);
                    if (String.IsNullOrEmpty(finalPath)) throw new SilentFault("SILENT_PATH_DENIED");
                    CheckPolicyBounds(finalPath, policy);
                }
            }

            FileAttributes attrs = File.GetAttributes(full);
            bool isReparse = (attrs & FileAttributes.ReparsePoint) != 0;
            bool isDir = (attrs & FileAttributes.Directory) != 0;
            bool isReadOnly = (attrs & FileAttributes.ReadOnly) != 0;

            string kind;
            long size = 0;
            long mtimeMs;
            if (isReparse && !followSymlinks) {
                kind = "symlink";
                mtimeMs = ToUnixMs(isDir ? Directory.GetLastWriteTimeUtc(full) : File.GetLastWriteTimeUtc(full));
            } else if (isDir) {
                kind = "dir";
                mtimeMs = ToUnixMs(Directory.GetLastWriteTimeUtc(full));
            } else {
                kind = "file";
                var fi = new FileInfo(full);
                size = fi.Length;
                mtimeMs = ToUnixMs(fi.LastWriteTimeUtc);
            }

            return new {
                exists = true,
                path = full,
                kind = kind,
                size = size,
                mtimeMs = mtimeMs,
                @readonly = isReadOnly,
                isReparsePoint = isReparse
            };
        }

        public object List(Dictionary<string, object> p, SilentPolicy policy, CancellationToken cancellation = default(CancellationToken)) {
            ThrowIfCancelled(cancellation);
            string rawPath = RequireString(p, "path");
            string cursor = OptionalString(p, "cursor", "");
            long limitLong = OptionalLong(p, "limit", DefaultListLimit);
            bool includeHidden = OptionalBool(p, "includeHidden", false);

            if (cursor.Length > MaxPathLength || limitLong < 1 || limitLong > MaxListLimit) {
                throw new SilentFault("SILENT_BAD_REQUEST");
            }
            int limit = (int)limitLong;

            string full = ValidateAndResolvePath(rawPath, policy, false, true);
            if (!Directory.Exists(full)) {
                if (File.Exists(full)) throw new SilentFault("SILENT_NOT_DIRECTORY");
                throw new SilentFault("SILENT_NOT_FOUND");
            }

            var items = new List<FileSystemInfo>();
            foreach (var info in new DirectoryInfo(full).EnumerateFileSystemInfos()) {
                if (info.Name.StartsWith(TempPrefix, StringComparison.OrdinalIgnoreCase)) continue;
                bool blocked = false;
                for (int i = 0; i < blockedRoots.Length; i++) {
                    if (IsUnderOrEqual(info.FullName, blockedRoots[i])) {
                        blocked = true;
                        break;
                    }
                }
                if (blocked) continue;
                bool hidden = (info.Attributes & FileAttributes.Hidden) != 0 || info.Name.StartsWith(".", StringComparison.Ordinal);
                if (!includeHidden && hidden) continue;
                items.Add(info);
            }

            items.Sort(delegate(FileSystemInfo a, FileSystemInfo b) {
                int c = StringComparer.OrdinalIgnoreCase.Compare(a.Name, b.Name);
                return c != 0 ? c : StringComparer.Ordinal.Compare(a.Name, b.Name);
            });

            var resultEntries = new List<object>();
            string nextCursor = "";
            bool truncated = false;
            for (int i = 0; i < items.Count; i++) {
                var info = items[i];
                if (cursor.Length > 0) {
                    int cmp = StringComparer.OrdinalIgnoreCase.Compare(info.Name, cursor);
                    if (cmp == 0) cmp = StringComparer.Ordinal.Compare(info.Name, cursor);
                    if (cmp <= 0) continue;
                }
                if (resultEntries.Count >= limit) {
                    truncated = true;
                    break;
                }
                bool isReparse = (info.Attributes & FileAttributes.ReparsePoint) != 0;
                bool isDir = (info.Attributes & FileAttributes.Directory) != 0;
                bool hidden = (info.Attributes & FileAttributes.Hidden) != 0 || info.Name.StartsWith(".", StringComparison.Ordinal);
                string kind = isReparse ? "symlink" : (isDir ? "dir" : "file");
                long size = 0;
                if (!isDir && !isReparse) {
                    try { size = ((FileInfo)info).Length; } catch { size = 0; }
                }
                resultEntries.Add(new {
                    name = info.Name,
                    kind = kind,
                    size = size,
                    mtimeMs = ToUnixMs(info.LastWriteTimeUtc),
                    hidden = hidden,
                    isReparsePoint = isReparse
                });
                nextCursor = info.Name;
            }
            if (!truncated) nextCursor = "";

            return new {
                path = full,
                entries = resultEntries.ToArray(),
                nextCursor = nextCursor,
                truncated = truncated
            };
        }

        public object Hash(Dictionary<string, object> p, SilentPolicy policy, CancellationToken cancellation = default(CancellationToken)) {
            ThrowIfCancelled(cancellation);
            string rawPath = RequireString(p, "path");
            string algorithm = OptionalString(p, "algorithm", "sha256");
            bool followSymlinks = OptionalBool(p, "followSymlinks", false);

            if (algorithm != "sha256") throw new SilentFault("SILENT_BAD_REQUEST");

            string full = ValidateAndResolvePath(rawPath, policy, followSymlinks, !followSymlinks);
            if (Directory.Exists(full)) throw new SilentFault("SILENT_IS_DIRECTORY");
            if (!File.Exists(full)) throw new SilentFault("SILENT_NOT_FOUND");

            using (var stream = new FileStream(full, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete)) {
                string finalPath = GetFinalPath(stream.SafeFileHandle);
                if (!String.IsNullOrEmpty(finalPath)) {
                    CheckPolicyBounds(finalPath, policy);
                }
                long size = stream.Length;
                if (size > MaxHashBytes) throw new SilentFault("SILENT_FILE_TOO_LARGE");
                string sha = HashStream(stream, cancellation);
                long mtimeMs = ToUnixMs(File.GetLastWriteTimeUtc(full));
                return new {
                    path = full,
                    algorithm = "sha256",
                    sha256 = sha,
                    size = size,
                    mtimeMs = mtimeMs
                };
            }
        }
    }
}
