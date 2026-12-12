namespace FourKingsTvWpf.Models;

public class AppState
{
    public string? LastPackId { get; set; }
    public string? LastChannelKey { get; set; }
    public int Volume { get; set; } = 80;
    public bool Muted { get; set; } = false;
    public string FilterMode { get; set; } = "All"; // All | Favorites | Recent
    public List<string> FavoriteKeys { get; set; } = new();
    public List<string> RecentKeys { get; set; } = new();
}
