using System.Net.Http;
using FourKingsTvWpf.Models;

namespace FourKingsTvWpf.Services;

public class PlaylistService
{
    private readonly HttpClient _http;

    public PlaylistService(HttpClient? httpClient = null)
    {
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(25) };
        if (!_http.DefaultRequestHeaders.UserAgent.Any())
            _http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.1");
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

    public async Task<List<Channel>> LoadPackAsync(PlaylistPack pack, CancellationToken ct = default)
    {
        var text = await _http.GetStringAsync(pack.Url, ct);
        return M3uParser.Parse(text);
    }
}
