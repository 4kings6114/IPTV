using System.IO;
using System.Net.Http;
using System.Text.Json;
using FourKingsTvWpf.Models;
using IOPath = System.IO.Path;
using IOFile = System.IO.File;
using IODirectory = System.IO.Directory;

namespace FourKingsTvWpf.Services;

public class PlaylistLoadResult
{
    public List<Channel> Channels { get; set; } = new();
    public string Source { get; set; } = "";
    public string? Warning { get; set; }
    public List<string> EpgUrls { get; set; } = new();
}

public class PlaylistService
{
    private readonly HttpClient _http;
    private readonly string _cacheDir;
    private TimeSpan _requestTimeout = TimeSpan.FromSeconds(25);

    public PlaylistService(HttpClient? httpClient = null)
    {
        _http = httpClient ?? new HttpClient { Timeout = Timeout.InfiniteTimeSpan };
        Configure(25, "4KingsTV-WPF/0.61");

        _cacheDir = IOPath.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF", "cache");
        IODirectory.CreateDirectory(_cacheDir);
    }

    public void Configure(int timeoutSeconds, string? userAgent)
    {
        var sec = Math.Clamp(timeoutSeconds <= 0 ? 25 : timeoutSeconds, 5, 120);
        // HttpClient.Timeout throws once a request has been sent, which made every later
        // settings change (and the state save that follows it) fail. Apply it per request.
        _requestTimeout = TimeSpan.FromSeconds(sec);

        var ua = string.IsNullOrWhiteSpace(userAgent) ? "4KingsTV-WPF/0.61" : userAgent.Trim();
        _http.DefaultRequestHeaders.UserAgent.Clear();
        try
        {
            _http.DefaultRequestHeaders.UserAgent.ParseAdd(ua);
        }
        catch
        {
            _http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.61");
        }
    }

    private async Task<HttpResponseMessage> SendWithTimeoutAsync(HttpRequestMessage request, HttpCompletionOption completion, CancellationToken ct)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(_requestTimeout);
        try
        {
            return await _http.SendAsync(request, completion, timeout.Token).ConfigureAwait(false);
        }
        catch (OperationCanceledException ex) when (!ct.IsCancellationRequested)
        {
            throw new TaskCanceledException($"The request timed out after {_requestTimeout.TotalSeconds:0} seconds.", new TimeoutException(ex.Message, ex));
        }
    }

    private static string RawRepo(string repoPath) =>
        $"https://raw.githubusercontent.com/4kings6114/IPTV/main/{repoPath.TrimStart('/')}";

    private static PlaylistPack P(string id, string titleEn, string titleFa, string relativePath, string includeGroupKeyword = "", string excludeGroupKeyword = "")
    {
        return new PlaylistPack
        {
            Id = id,
            Title = titleEn,
            TitleEn = titleEn,
            TitleFa = titleFa,
            RelativePath = relativePath,
            Url = RawRepo(relativePath),
            IncludeGroupKeyword = includeGroupKeyword,
            ExcludeGroupKeyword = excludeGroupKeyword
        };
    }

    public static IReadOnlyList<PlaylistPack> DefaultPacks { get; } = new List<PlaylistPack>
    {
        P("all", "All Channels", "همه شبکه‌ها", "playlist.m3u"),
        P("persian_tv", "Persian - TV", "فارسی - تلویزیون", "persian.m3u"),
        P("persian_music", "Persian - Music", "فارسی - موسیقی", "music.m3u"),
        P("persian_movies", "Persian - Movies & Series", "فارسی - فیلم و سریال", "movies.m3u"),
        P("news_persian", "News - Persian", "اخبار - فارسی", "news.m3u", includeGroupKeyword: "فارسی"),
        P("news_english", "News - English & Others", "اخبار انگلیسی و سایر", "news.m3u", excludeGroupKeyword: "فارسی"),
    };

    public async Task<List<PlaylistPack>> DiscoverRepoPacksAsync(CancellationToken ct = default)
    {
        // Discover .m3u playlists from the public GitHub repo so new categories
        // (e.g. Persian news / English news) appear automatically.
        var discovered = new List<PlaylistPack>();
        try
        {
            await DiscoverM3uInRepoPathAsync("", discovered, ct).ConfigureAwait(false);
            await DiscoverM3uInRepoPathAsync("indian", discovered, ct).ConfigureAwait(false);
        }
        catch
        {
            // best-effort; fallback to defaults
        }

        // De-dupe by relative path
        var byPath = new Dictionary<string, PlaylistPack>(StringComparer.OrdinalIgnoreCase);
        foreach (var pack in discovered)
        {
            var key = (pack.RelativePath ?? "").Trim();
            if (string.IsNullOrWhiteSpace(key)) continue;
            if (!byPath.ContainsKey(key)) byPath[key] = pack;
        }

        // Merge: keep preferred ordering for known packs, then append newly discovered ones.
        var merged = new List<PlaylistPack>();
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        void AddPack(PlaylistPack? p)
        {
            if (p == null) return;
            var key = (p.RelativePath ?? p.Url ?? p.Id ?? "").Trim();
            if (string.IsNullOrWhiteSpace(key) || !seen.Add(key)) return;
            merged.Add(p);
        }

        foreach (var p in DefaultPacks) AddPack(p);
        foreach (var p in byPath.Values.OrderBy(p => RankDiscoveredPack(p.RelativePath)).ThenBy(p => p.Title, StringComparer.OrdinalIgnoreCase))
            AddPack(p);

        return merged;
    }

    private async Task DiscoverM3uInRepoPathAsync(string repoPath, List<PlaylistPack> output, CancellationToken ct)
    {
        var api = string.IsNullOrWhiteSpace(repoPath)
            ? "https://api.github.com/repos/4kings6114/IPTV/contents"
            : $"https://api.github.com/repos/4kings6114/IPTV/contents/{repoPath.Trim('/')}";
        using var req = new HttpRequestMessage(HttpMethod.Get, api);
        req.Headers.UserAgent.ParseAdd("4KingsTV-WPF/0.61");
        req.Headers.Accept.ParseAdd("application/vnd.github+json");
        using var resp = await SendWithTimeoutAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode) return;

        await using var stream = await resp.Content.ReadAsStreamAsync(ct).ConfigureAwait(false);
        using var doc = await JsonDocument.ParseAsync(stream, cancellationToken: ct).ConfigureAwait(false);
        if (doc.RootElement.ValueKind != JsonValueKind.Array) return;

        foreach (var el in doc.RootElement.EnumerateArray())
        {
            var type = el.TryGetProperty("type", out var t) ? t.GetString() : null;
            var name = el.TryGetProperty("name", out var n) ? n.GetString() : null;
            var path = el.TryGetProperty("path", out var p) ? p.GetString() : null;
            if (!string.Equals(type, "file", StringComparison.OrdinalIgnoreCase)) continue;
            if (string.IsNullOrWhiteSpace(name) || string.IsNullOrWhiteSpace(path)) continue;
            if (!name.EndsWith(".m3u", StringComparison.OrdinalIgnoreCase)) continue;
            if (ShouldSkipDiscoveredM3u(path)) continue;

            output.Add(new PlaylistPack
            {
                Id = "repo_" + path.Replace('/', '_').Replace('\\', '_').Replace('.', '_').ToLowerInvariant(),
                Title = MakePackTitle(name, path),
                RelativePath = path,
                Url = RawRepo(path)
            });
        }
    }

    private static bool ShouldSkipDiscoveredM3u(string path)
    {
        var name = IOPath.GetFileName(path) ?? path;
        // Skip noisy/internal playlists; keep real category/profile playlists.
        if (name.Equals("playlist-backup.m3u", StringComparison.OrdinalIgnoreCase)) return true;
        if (name.Equals("playlist-alternatives.m3u", StringComparison.OrdinalIgnoreCase)) return true;
        if (name.Equals("manual.m3u", StringComparison.OrdinalIgnoreCase)) return true;
        return false;
    }

    private static int RankDiscoveredPack(string? relativePath)
    {
        var name = (IOPath.GetFileName(relativePath ?? "") ?? "").ToLowerInvariant();
        if (name == "playlist.m3u") return 0;
        if (!name.StartsWith("profile-", StringComparison.OrdinalIgnoreCase) && !name.Contains("backup") && !name.Contains("alternative"))
            return 1; // categories first
        if (name.StartsWith("profile-", StringComparison.OrdinalIgnoreCase)) return 2;
        return 3;
    }

    private static string MakePackTitle(string fileName, string path)
    {
        var name = IOPath.GetFileNameWithoutExtension(fileName) ?? fileName;
        name = name.Replace('_', ' ').Replace('-', ' ').Trim();
        if (string.IsNullOrWhiteSpace(name)) name = fileName;

        // Friendly names for known files
        var lower = (IOPath.GetFileName(fileName) ?? "").ToLowerInvariant();
        var friendly = lower switch
        {
            "playlist.m3u" => "All Channels (Main)",
            "persian.m3u" => "Persian / Iranian",
            "movies.m3u" => "Movies / Series",
            "sports.m3u" => "Sports",
            "news.m3u" => "News",
            "music.m3u" => "Music",
            "kids.m3u" => "Kids",
            "gaming.m3u" => "Gaming",
            "favorites.m3u" => "Favorites (repo)",
            _ => null
        };
        if (friendly != null) return friendly;

        // Title-case-ish simple formatting
        var parts = name.Split(' ', StringSplitOptions.RemoveEmptyEntries)
            .Select(w => w.Length <= 3 ? w.ToUpperInvariant() : char.ToUpperInvariant(w[0]) + w.Substring(1));
        var title = string.Join(" ", parts);

        // If it's inside a subfolder (e.g. indian/playlist.m3u), prefix folder name.
        var dir = IOPath.GetDirectoryName(path)?.Replace('\\', '/').Trim('/');
        if (!string.IsNullOrWhiteSpace(dir))
        {
            var dirName = dir.Split('/').Last();
            dirName = string.Join(" ", dirName.Replace('_', ' ').Replace('-', ' ').Split(' ', StringSplitOptions.RemoveEmptyEntries)
                .Select(w => w.Length <= 3 ? w.ToUpperInvariant() : char.ToUpperInvariant(w[0]) + w.Substring(1)));
            if (lower == "playlist.m3u") return $"{dirName} (Main)";
            if (!title.StartsWith(dirName, StringComparison.OrdinalIgnoreCase))
                title = $"{dirName}: {title}";
        }

        return title;
    }

    public async Task<PlaylistLoadResult> LoadPackAsync(PlaylistPack pack, CancellationToken ct = default)
    {
        return await LoadFromUrlInternalAsync(pack.Url, cacheKey: "pack_" + pack.Id, ct);
    }

    public async Task<PlaylistLoadResult> LoadFromUrlAsync(string url, CancellationToken ct = default)
    {
        if (string.IsNullOrWhiteSpace(url)) throw new ArgumentException("URL is empty.");
        url = url.Trim();
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) ||
            (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps))
            throw new ArgumentException("Only http/https URLs are supported.");

        return await LoadFromUrlInternalAsync(url, cacheKey: "url_" + StableHash(url), ct);
    }

    public Task<PlaylistLoadResult> LoadFromFileAsync(string path)
    {
        if (string.IsNullOrWhiteSpace(path)) throw new ArgumentException("File path is empty.");
        path = path.Trim();
        if (!IOFile.Exists(path)) throw new FileNotFoundException("Playlist file not found.", path);

        var text = IOFile.ReadAllText(path);
        TryWriteLastSuccessfulBackup(text);
        var parsed = M3uParser.ParseWithMetadata(text);
        return Task.FromResult(new PlaylistLoadResult
        {
            Channels = parsed.Channels,
            EpgUrls = parsed.EpgUrls,
            Source = "file"
        });
    }

        public string GetCacheDirectory() => _cacheDir;
    public string LastSuccessfulBackupPath => IOPath.Combine(_cacheDir, "last_successful.m3u");

    /// <summary>Published data-version marker (playlist-version.json) or null when unavailable.</summary>
    public class DataVersionInfo
    {
        public string? Archive { get; set; }
        public string? Commit { get; set; }
        public string? GeneratedAt { get; set; }
    }

    public async Task<DataVersionInfo?> FetchDataVersionAsync(CancellationToken ct = default)
    {
        try
        {
            var url = RawRepo("playlist-version.json");
            using var req = new HttpRequestMessage(HttpMethod.Get, url);
            using var resp = await SendWithTimeoutAsync(req, HttpCompletionOption.ResponseContentRead, ct).ConfigureAwait(false);
            if (!resp.IsSuccessStatusCode) return null;
            await using var stream = await resp.Content.ReadAsStreamAsync(ct).ConfigureAwait(false);
            using var doc = await JsonDocument.ParseAsync(stream, cancellationToken: ct).ConfigureAwait(false);
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object) return null;
            return new DataVersionInfo
            {
                Archive = root.TryGetProperty("archive", out var a) ? a.GetString() : null,
                Commit = root.TryGetProperty("commit", out var c) ? c.GetString() : null,
                GeneratedAt = root.TryGetProperty("generated_at", out var g) ? g.GetString() : null,
            };
        }
        catch
        {
            return null;
        }
    }

    public Task<PlaylistLoadResult> LoadLastBackupAsync()
    {
        var path = LastSuccessfulBackupPath;
        if (!IOFile.Exists(path)) throw new FileNotFoundException("No last successful playlist backup found.", path);
        var text = IOFile.ReadAllText(path);
        var parsed = M3uParser.ParseWithMetadata(text);
        return Task.FromResult(new PlaylistLoadResult
        {
            Channels = parsed.Channels,
            EpgUrls = parsed.EpgUrls,
            Source = "backup"
        });
    }

    private void TryWriteLastSuccessfulBackup(string text)
    {
        try
        {
            if (!string.IsNullOrWhiteSpace(text))
                IOFile.WriteAllText(LastSuccessfulBackupPath, text);
        }
        catch { }
    }

    private async Task<PlaylistLoadResult> LoadFromUrlInternalAsync(string url, string cacheKey, CancellationToken ct)
    {
        var safeKey = SanitizeFileName(cacheKey);
        var cachePath = IOPath.Combine(_cacheDir, safeKey + ".m3u");
        var metaPath = IOPath.Combine(_cacheDir, safeKey + ".meta.json");
        var cachedText = TryReadCache(cachePath);
        var meta = TryReadCacheMeta(metaPath);

        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, url);
            if (!string.IsNullOrWhiteSpace(cachedText))
            {
                if (!string.IsNullOrWhiteSpace(meta.ETag))
                    req.Headers.TryAddWithoutValidation("If-None-Match", meta.ETag);
                if (!string.IsNullOrWhiteSpace(meta.LastModified))
                    req.Headers.TryAddWithoutValidation("If-Modified-Since", meta.LastModified);
            }

            using var resp = await SendWithTimeoutAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);

            if ((int)resp.StatusCode == 304 && !string.IsNullOrWhiteSpace(cachedText))
            {
                TryWriteLastSuccessfulBackup(cachedText);
                var parsed = M3uParser.ParseWithMetadata(cachedText);
                return new PlaylistLoadResult
                {
                    Channels = parsed.Channels,
                    EpgUrls = parsed.EpgUrls,
                    Source = "cache (not modified)"
                };
            }

            resp.EnsureSuccessStatusCode();
            var text = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
            if (!string.IsNullOrWhiteSpace(text))
            {
                TryWriteCache(cachePath, text);
                var etag = resp.Headers.ETag?.Tag;
                string? lastMod = null;
                if (resp.Content.Headers.LastModified.HasValue)
                    lastMod = resp.Content.Headers.LastModified.Value.ToString("R");
                else if (resp.Headers.TryGetValues("Last-Modified", out var lmVals))
                    lastMod = lmVals.FirstOrDefault();
                TryWriteCacheMeta(metaPath, etag, lastMod);
                TryWriteLastSuccessfulBackup(text);
                var parsed = M3uParser.ParseWithMetadata(text);
                return new PlaylistLoadResult
                {
                    Channels = parsed.Channels,
                    EpgUrls = parsed.EpgUrls,
                    Source = "online"
                };
            }
        }
        catch (Exception ex)
        {
            if (!string.IsNullOrWhiteSpace(cachedText))
            {
                TryWriteLastSuccessfulBackup(cachedText);
                var parsed = M3uParser.ParseWithMetadata(cachedText);
                return new PlaylistLoadResult
                {
                    Channels = parsed.Channels,
                    EpgUrls = parsed.EpgUrls,
                    Source = "cache",
                    Warning = ex.Message
                };
            }
            throw;
        }

        if (!string.IsNullOrWhiteSpace(cachedText))
        {
            TryWriteLastSuccessfulBackup(cachedText);
            var parsed = M3uParser.ParseWithMetadata(cachedText);
            return new PlaylistLoadResult
            {
                Channels = parsed.Channels,
                EpgUrls = parsed.EpgUrls,
                Source = "cache",
                Warning = "Empty online response."
            };
        }

        return new PlaylistLoadResult { Channels = new List<Channel>(), Source = "online", Warning = "Empty playlist response." };
    }

    private static string StableHash(string input)
    {
        unchecked
        {
            uint hash = 2166136261;
            foreach (var ch in input)
            {
                hash ^= ch;
                hash *= 16777619;
            }
            return hash.ToString("x8");
        }
    }

    private static string SanitizeFileName(string name)
    {
        foreach (var c in IOPath.GetInvalidFileNameChars())
            name = name.Replace(c, '_');
        return string.IsNullOrWhiteSpace(name) ? "playlist" : name;
    }

    private static void TryWriteCache(string path, string content)
    {
        try
        {
            var tmp = path + ".tmp";
            IOFile.WriteAllText(tmp, content);
            IOFile.Move(tmp, path, overwrite: true);
        }
        catch { }
    }

    private static string? TryReadCache(string path)
    {
        try { return IOFile.Exists(path) ? IOFile.ReadAllText(path) : null; }
        catch { return null; }
    }

    private static void TryWriteCacheMeta(string path, string? etag, string? lastModified)
    {
        try
        {
            var json = JsonSerializer.Serialize(new Dictionary<string, string?>
            {
                ["etag"] = etag,
                ["lastModified"] = lastModified
            });
            var tmp = path + ".tmp";
            IOFile.WriteAllText(tmp, json);
            IOFile.Move(tmp, path, overwrite: true);
        }
        catch { }
    }

    private static (string? ETag, string? LastModified) TryReadCacheMeta(string path)
    {
        try
        {
            if (!IOFile.Exists(path)) return (null, null);
            var json = IOFile.ReadAllText(path);
            using var doc = JsonDocument.Parse(json);
            string? etag = doc.RootElement.TryGetProperty("etag", out var e) ? e.GetString() : null;
            string? lm = doc.RootElement.TryGetProperty("lastModified", out var l) ? l.GetString() : null;
            return (etag, lm);
        }
        catch { return (null, null); }
    }
}
