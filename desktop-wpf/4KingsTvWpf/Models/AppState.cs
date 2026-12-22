namespace FourKingsTvWpf.Models;

public class AppState
{
    public string? LastPackId { get; set; }
    public string? LastChannelKey { get; set; }
    public int Volume { get; set; } = 80;
    public bool Muted { get; set; } = false;
    public string FilterMode { get; set; } = "All"; // All | Favorites | Recent
    public string? LastGroupFilter { get; set; } = "All groups";
    public string SortMode { get; set; } = "Default"; // Default | Name | GroupName | HealthyFirst
    public bool HideFailedChannels { get; set; } = false;
    public bool RadioMode { get; set; } = false;
    public string AppLanguage { get; set; } = "en";
    public string VideoAspectRatio { get; set; } = "Default";
    public string PlaybackSpeed { get; set; } = "1x";
    public int AudioDelayMs { get; set; } = 0;
    public int SubtitleDelayMs { get; set; } = 0;
    public string? LastCustomPlaylistSource { get; set; } = "";
    public string EpgUrl { get; set; } = "https://4kings6114.github.io/IPTV/epg/guide.xml.gz";
    public List<string> EpgUrls { get; set; } = new()
    {
        "https://4kings6114.github.io/IPTV/epg/guide.xml.gz"
    };
    public List<SavedPlaylistSource> CustomPlaylists { get; set; } = new();
    public List<string> FavoriteKeys { get; set; } = new();
    public List<string> RecentKeys { get; set; } = new();

    // Settings
    public bool AutoPlayLastChannelOnStartup { get; set; } = false;
    public bool AutoFailoverEnabled { get; set; } = true;
    public bool AutoSkipFailedChannel { get; set; } = false;
    public bool AlwaysOnTop { get; set; } = false;
    public bool CompactMode { get; set; } = false;
    public int NetworkCachingMs { get; set; } = 3000;
    public int LoadTimeoutSeconds { get; set; } = 25;
    public int FailoverDelayMs { get; set; } = 350;
    public int MaxReconnectAttempts { get; set; } = 3;
    public string UserAgent { get; set; } = "4KingsTV-WPF/0.58";
}
