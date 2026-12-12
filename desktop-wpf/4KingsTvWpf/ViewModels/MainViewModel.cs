using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Runtime.CompilerServices;
using FourKingsTvWpf.Models;

namespace FourKingsTvWpf.ViewModels;

public class MainViewModel : INotifyPropertyChanged
{
    private PlaylistPack? _selectedPack;
    private Channel? _selectedChannel;
    private string _searchText = "";
    private string _statusText = "Ready.";
    private string _playerStatusText = "Player idle.";
    private string _nowPlayingText = "No channel playing.";
    private string _currentUrl = "";
    private string _channelsCountText = "0 channels";
    private string _filterMode = "All"; // All | Favorites | Recent

    public ObservableCollection<PlaylistPack> Packs { get; } = new();
    public ObservableCollection<Channel> AllChannels { get; } = new();
    public ObservableCollection<Channel> FilteredChannels { get; } = new();
    public HashSet<string> FavoriteKeys { get; } = new(StringComparer.OrdinalIgnoreCase);
    public List<string> RecentKeys { get; } = new(); // newest first

    public PlaylistPack? SelectedPack
    {
        get => _selectedPack;
        set { _selectedPack = value; OnPropertyChanged(); }
    }

    public Channel? SelectedChannel
    {
        get => _selectedChannel;
        set
        {
            _selectedChannel = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(SelectedChannelName));
            OnPropertyChanged(nameof(IsFavoriteSelected));
            OnPropertyChanged(nameof(FavoriteButtonText));
        }
    }

    public string SearchText
    {
        get => _searchText;
        set { _searchText = value; OnPropertyChanged(); ApplyFilter(); }
    }

    public string StatusText
    {
        get => _statusText;
        set { _statusText = value; OnPropertyChanged(); }
    }

    public string PlayerStatusText
    {
        get => _playerStatusText;
        set { _playerStatusText = value; OnPropertyChanged(); }
    }

    public string NowPlayingText
    {
        get => _nowPlayingText;
        set { _nowPlayingText = value; OnPropertyChanged(); }
    }

    public string CurrentUrl
    {
        get => _currentUrl;
        set { _currentUrl = value; OnPropertyChanged(); }
    }

    public string ChannelsCountText
    {
        get => _channelsCountText;
        set { _channelsCountText = value; OnPropertyChanged(); }
    }

    public string FilterMode
    {
        get => _filterMode;
        set
        {
            _filterMode = value;
            OnPropertyChanged();
            OnPropertyChanged(nameof(IsAllMode));
            OnPropertyChanged(nameof(IsFavoritesMode));
            OnPropertyChanged(nameof(IsRecentMode));
            ApplyFilter();
        }
    }

    public bool IsAllMode => FilterMode == "All";
    public bool IsFavoritesMode => FilterMode == "Favorites";
    public bool IsRecentMode => FilterMode == "Recent";

    public string SelectedChannelName => SelectedChannel?.Name ?? "No channel selected";
    public bool IsFavoriteSelected => SelectedChannel != null && FavoriteKeys.Contains(SelectedChannel.Key);
    public string FavoriteButtonText => IsFavoriteSelected ? "★ Unfavorite" : "☆ Favorite";

    public void LoadChannels(IEnumerable<Channel> channels)
    {
        AllChannels.Clear();
        foreach (var c in channels)
        {
            c.IsFavorite = FavoriteKeys.Contains(c.Key);
            AllChannels.Add(c);
        }
        ApplyFilter();
    }

    public void ApplyFilter()
    {
        var q = (SearchText ?? "").Trim();
        IEnumerable<Channel> src = AllChannels;

        if (FilterMode == "Favorites")
        {
            src = src.Where(c => FavoriteKeys.Contains(c.Key));
        }
        else if (FilterMode == "Recent")
        {
            var order = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
            for (int i = 0; i < RecentKeys.Count; i++) order[RecentKeys[i]] = i;
            src = src.Where(c => order.ContainsKey(c.Key))
                     .OrderBy(c => order[c.Key]);
        }

        if (!string.IsNullOrWhiteSpace(q))
        {
            src = src.Where(c =>
                (c.Name?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false) ||
                (c.Group?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false) ||
                (c.TvgId?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false));
        }

        FilteredChannels.Clear();
        foreach (var c in src.Take(5000)) // MVP safety cap for UI responsiveness
            FilteredChannels.Add(c);

        ChannelsCountText = $"{FilteredChannels.Count} / {AllChannels.Count} channels";
    }

    public bool ToggleFavorite(Channel channel)
    {
        if (FavoriteKeys.Contains(channel.Key)) FavoriteKeys.Remove(channel.Key);
        else FavoriteKeys.Add(channel.Key);

        var fav = FavoriteKeys.Contains(channel.Key);
        channel.IsFavorite = fav;
        // keep other instances in sync (same key can appear in filtered list)
        foreach (var c in AllChannels.Where(x => string.Equals(x.Key, channel.Key, StringComparison.OrdinalIgnoreCase)))
            c.IsFavorite = fav;

        OnPropertyChanged(nameof(IsFavoriteSelected));
        OnPropertyChanged(nameof(FavoriteButtonText));
        if (FilterMode == "Favorites") ApplyFilter();
        return fav;
    }

    public void MarkRecent(Channel channel, int max = 40)
    {
        RecentKeys.RemoveAll(k => string.Equals(k, channel.Key, StringComparison.OrdinalIgnoreCase));
        RecentKeys.Insert(0, channel.Key);
        if (RecentKeys.Count > max) RecentKeys.RemoveRange(max, RecentKeys.Count - max);
        if (FilterMode == "Recent") ApplyFilter();
    }

    public void NotifyFavoriteStateChanged()
    {
        OnPropertyChanged(nameof(IsFavoriteSelected));
        OnPropertyChanged(nameof(FavoriteButtonText));
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? name = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}
