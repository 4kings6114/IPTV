using System.IO;
using IOPath = System.IO.Path;
using IOFile = System.IO.File;
using IODirectory = System.IO.Directory;
using System.Net.Http;
using FourKingsTvWpf.Models;

namespace FourKingsTvWpf.Services;

public class PlaylistLoadResult
{
    public List<Channel> Channels { get; set; } = new();
    public string Source { get; set; } = "";
    public string? Warning { get; set; }
}

public class PlaylistService
{
    private readonly HttpClient _http;
    private readonly string _cacheDir;

    public PlaylistService(HttpClient? httpClient = null)
    {
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(25) };
        if (!_http.DefaultRequestHeaders.UserAgent.Any())
            _http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.2");

        _cacheDir = IOPath.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF", "cache");
        IODirectory.CreateDirectory(_cacheDir);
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
        var cachePath = IOPath.Combine(_cacheDir, SanitizeFileName(pack.Id) + ".m3u");
        try
        {
            var text = await _http.GetStringAsync(pack.Url, ct);
            if (!string.IsNullOrWhiteSpace(text))
            {
                TryWriteCache(cachePath, text);
                return new PlaylistLoadResult
                {
                    Channels = M3uParser.Parse(text),
                    Source = "online"
                };
            }
        }
        catch (Exception ex)
        {
            // Fall back to cache.
            var cached = TryReadCache(cachePath);
            if (!string.IsNullOrWhiteSpace(cached))
            {
                return new PlaylistLoadResult
                {
                    Channels = M3uParser.Parse(cached),
                    Source = "cache",
                    Warning = ex.Message
                };
            }
            throw;
        }

        // Empty response - try cache.
        var cachedEmpty = TryReadCache(cachePath);
        if (!string.IsNullOrWhiteSpace(cachedEmpty))
        {
            return new PlaylistLoadResult
            {
                Channels = M3uParser.Parse(cachedEmpty),
                Source = "cache",
                Warning = "Empty online response."
            };
        }

        return new PlaylistLoadResult { Channels = new List<Channel>(), Source = "online", Warning = "Empty playlist response." };
    }

    public string GetCacheDirectory() => _cacheDir;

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
