using System.IO;
using System.Net.Http;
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

    public PlaylistService(HttpClient? httpClient = null)
    {
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(25) };
        Configure(25, "4KingsTV-WPF/0.55");

        _cacheDir = IOPath.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF", "cache");
        IODirectory.CreateDirectory(_cacheDir);
    }

    public void Configure(int timeoutSeconds, string? userAgent)
    {
        var sec = Math.Clamp(timeoutSeconds <= 0 ? 25 : timeoutSeconds, 5, 120);
        _http.Timeout = TimeSpan.FromSeconds(sec);

        var ua = string.IsNullOrWhiteSpace(userAgent) ? "4KingsTV-WPF/0.55" : userAgent.Trim();
        _http.DefaultRequestHeaders.UserAgent.Clear();
        try
        {
            _http.DefaultRequestHeaders.UserAgent.ParseAdd(ua);
        }
        catch
        {
            _http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.55");
        }
    }

    public static IReadOnlyList<PlaylistPack> DefaultPacks { get; } = new List<PlaylistPack>
    {
        new() { Id = "main", Title = "Main Playlist", RelativePath = "playlist.m3u", Url = "https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u" },
        new() { Id = "persian", Title = "Persian", RelativePath = "persian.m3u", Url = "https://raw.githubusercontent.com/4kings6114/IPTV/main/persian.m3u" },
        new() { Id = "movies", Title = "Movies", RelativePath = "movies.m3u", Url = "https://raw.githubusercontent.com/4kings6114/IPTV/main/movies.m3u" },
        new() { Id = "sports", Title = "Sports", RelativePath = "sports.m3u", Url = "https://raw.githubusercontent.com/4kings6114/IPTV/main/sports.m3u" },
        new() { Id = "news", Title = "News", RelativePath = "news.m3u", Url = "https://raw.githubusercontent.com/4kings6114/IPTV/main/news.m3u" },
        new() { Id = "music", Title = "Music", RelativePath = "music.m3u", Url = "https://raw.githubusercontent.com/4kings6114/IPTV/main/music.m3u" },
    };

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
        var cachePath = IOPath.Combine(_cacheDir, SanitizeFileName(cacheKey) + ".m3u");
        try
        {
            var text = await _http.GetStringAsync(url, ct);
            if (!string.IsNullOrWhiteSpace(text))
            {
                TryWriteCache(cachePath, text);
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
            var cached = TryReadCache(cachePath);
            if (!string.IsNullOrWhiteSpace(cached))
            {
                TryWriteLastSuccessfulBackup(cached);
                var parsed = M3uParser.ParseWithMetadata(cached);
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

        var cachedEmpty = TryReadCache(cachePath);
        if (!string.IsNullOrWhiteSpace(cachedEmpty))
        {
            TryWriteLastSuccessfulBackup(cachedEmpty);
            var parsed = M3uParser.ParseWithMetadata(cachedEmpty);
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
}
