using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Runtime.CompilerServices;
using FourKingsTvWpf.Models;
using FourKingsTvWpf.Services;

namespace FourKingsTvWpf.ViewModels;

public class MainViewModel : INotifyPropertyChanged
{
    public UiStrings Ui { get; } = new();

    private PlaylistPack? _selectedPack;
    private Channel? _selectedChannel;
    private string _searchText = "";
    private string _statusText = "Ready.";
    private string _playerStatusText = "Player idle.";
    private string _nowPlayingText = "No channel playing.";
    private string _currentUrl = "";
    private string _channelsCountText = "0 channels";
    private string _filterMode = "All"; // All | Favorites | Recent
    private string _selectedGroup = "All groups";
    private string _customSourceInput = "";
    private string _sortMode = "Default"; // Default | Name | GroupName
    private string _epgNowText = "Now: —";
    private string _epgNextText = "Next: —";
    private string _epgStatusText = "EPG: not loaded";
    private string _epgGuideDetailText = "Select a program to see details.";
    private string _playlistStatusText = "Playlist: not loaded yet";
    private bool _hideFailedChannels;

    public ObservableCollection<PlaylistPack> Packs { get; } = new();
    public ObservableCollection<Channel> AllChannels { get; } = new();
    public ObservableCollection<Channel> FilteredChannels { get; } = new();
    public ObservableCollection<string> Groups { get; } = new();
    public ObservableCollection<SavedPlaylistSource> CustomPlaylists { get; } = new();
    public ObservableCollection<EpgProgramItem> EpgGuideItems { get; } = new();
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
            OnPropertyChanged(nameof(IsErrorsMode));
            ApplyFilter();
        }
    }

    public string SelectedGroup
    {
        get => _selectedGroup;
        set
        {
            _selectedGroup = string.IsNullOrWhiteSpace(value) ? "All groups" : value;
            OnPropertyChanged();
            ApplyFilter();
        }
    }

    public string CustomSourceInput
    {
        get => _customSourceInput;
        set { _customSourceInput = value; OnPropertyChanged(); }
    }

    public string SortMode
    {
        get => _sortMode;
        set
        {
            _sortMode = string.IsNullOrWhiteSpace(value) ? "Default" : value;
            OnPropertyChanged();
            ApplyFilter();
        }
    }

    public IReadOnlyList<string> SortModes { get; } = new[] { "Default", "Name", "GroupName", "HealthyFirst" };

    public string EpgNowText
    {
        get => _epgNowText;
        set { _epgNowText = value; OnPropertyChanged(); }
    }

    public string EpgNextText
    {
        get => _epgNextText;
        set { _epgNextText = value; OnPropertyChanged(); }
    }

    public string EpgStatusText
    {
        get => _epgStatusText;
        set { _epgStatusText = value; OnPropertyChanged(); }
    }

    public string EpgGuideDetailText
    {
        get => _epgGuideDetailText;
        set { _epgGuideDetailText = value; OnPropertyChanged(); }
    }

    public string PlaylistStatusText
    {
        get => _playlistStatusText;
        set { _playlistStatusText = value; OnPropertyChanged(); }
    }

    private string? _dataVersionText;
    public string? DataVersionText
    {
        get => _dataVersionText;
        private set { _dataVersionText = value; OnPropertyChanged(); }
    }

    public void SetDataVersion(string? value) => DataVersionText = value;

    public bool HideFailedChannels
    {
        get => _hideFailedChannels;
        set { _hideFailedChannels = value; OnPropertyChanged(); ApplyFilter(); OnPropertyChanged(nameof(ActiveFilterSummaryText)); }
    }

    public bool IsAllMode => FilterMode == "All";
    public bool IsFavoritesMode => FilterMode == "Favorites";
    public bool IsRecentMode => FilterMode == "Recent";
    public bool IsErrorsMode => FilterMode == "Errors";

    public int FavoritesCount => FavoriteKeys.Count;
    public int RecentCount => RecentKeys.Count;
    public int ErrorsCount => AllChannels.Count(c => c.HasLastError);

    public string SelectedChannelName => SelectedChannel?.Name ?? "No channel selected";
    public bool IsFavoriteSelected => SelectedChannel != null && FavoriteKeys.Contains(SelectedChannel.Key);
    public string FavoriteButtonText => IsFavoriteSelected ? "★ Unfavorite" : "☆ Favorite";

    public string? CurrentPlayingKey { get; private set; }

    public void LoadChannels(IEnumerable<Channel> channels)
    {
        var previousErrors = AllChannels
            .Where(c => c.HasLastError)
            .GroupBy(c => c.Key, StringComparer.OrdinalIgnoreCase)
            .ToDictionary(g => g.Key, g => g.First().LastError, StringComparer.OrdinalIgnoreCase);

        AllChannels.Clear();
        foreach (var c in channels)
        {
            c.IsFavorite = FavoriteKeys.Contains(c.Key);
            c.IsPlaying = !string.IsNullOrWhiteSpace(CurrentPlayingKey) &&
                          string.Equals(c.Key, CurrentPlayingKey, StringComparison.OrdinalIgnoreCase);
            if (previousErrors.TryGetValue(c.Key, out var prevErr))
                c.LastError = prevErr;
            AllChannels.Add(c);
        }
        RebuildGroups();
        ApplyFilter();
    }

    public void RebuildGroups()
    {
        var selected = SelectedGroup;
        var groups = AllChannels
            .Select(c => (c.Group ?? "").Trim())
            .Where(g => !string.IsNullOrWhiteSpace(g))
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .OrderBy(g => g, StringComparer.OrdinalIgnoreCase)
            .ToList();

        Groups.Clear();
        Groups.Add("All groups");
        foreach (var g in groups) Groups.Add(g);

        if (!Groups.Any(g => string.Equals(g, selected, StringComparison.OrdinalIgnoreCase)))
            selected = "All groups";
        _selectedGroup = selected;
        OnPropertyChanged(nameof(SelectedGroup));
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
        else if (FilterMode == "Errors")
        {
            src = src.Where(c => c.HasLastError);
        }

        if (!string.IsNullOrWhiteSpace(SelectedGroup) && !string.Equals(SelectedGroup, "All groups", StringComparison.OrdinalIgnoreCase))
        {
            src = src.Where(c => string.Equals(c.Group, SelectedGroup, StringComparison.OrdinalIgnoreCase));
        }

        if (_hideFailedChannels && FilterMode != "Errors")
        {
            src = src.Where(c => !c.HasLastError);
        }

        if (!string.IsNullOrWhiteSpace(q))
        {
            src = src.Where(c =>
                (c.Name?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false) ||
                (c.Group?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false) ||
                (c.TvgId?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false));
        }

        if (FilterMode != "Recent") // recent keeps recency order
        {
            src = SortMode switch
            {
                "Name" => src.OrderBy(c => c.Name, StringComparer.OrdinalIgnoreCase).ThenBy(c => c.Group, StringComparer.OrdinalIgnoreCase),
                "GroupName" => src.OrderBy(c => c.Group, StringComparer.OrdinalIgnoreCase).ThenBy(c => c.Name, StringComparer.OrdinalIgnoreCase),
                "HealthyFirst" => src.OrderBy(c => c.HasLastError),
                _ => src
            };
        }

        var newList = src.Take(5000).ToList();

        // Incremental update to preserve ListBox selection/scroll position.
        var targetSet = new HashSet<Channel>(newList);
        for (int i = FilteredChannels.Count - 1; i >= 0; i--)
        {
            if (!targetSet.Contains(FilteredChannels[i]))
                FilteredChannels.RemoveAt(i);
        }
        for (int i = 0; i < newList.Count; i++)
        {
            if (i >= FilteredChannels.Count)
            {
                FilteredChannels.Add(newList[i]);
            }
            else if (!ReferenceEquals(FilteredChannels[i], newList[i]))
            {
                int existing = -1;
                for (int j = i + 1; j < FilteredChannels.Count; j++)
                {
                    if (ReferenceEquals(FilteredChannels[j], newList[i])) { existing = j; break; }
                }
                if (existing >= 0)
                    FilteredChannels.Move(existing, i);
                else
                    FilteredChannels.Insert(i, newList[i]);
            }
        }

        var groupCount = Math.Max(0, Groups.Count - 1);
        var errCount = AllChannels.Count(c => c.HasLastError);
        var errSuffix = errCount > 0 ? $"  •  {errCount} failed" : "";
        ChannelsCountText = $"{FilteredChannels.Count} / {AllChannels.Count} channels  •  {groupCount} groups{errSuffix}";
        OnPropertyChanged(nameof(ShowEmptyChannelState));
        OnPropertyChanged(nameof(EmptyChannelStateText));
        OnPropertyChanged(nameof(ActiveFilterSummaryText));
        NotifyCountsChanged();
    }

    public bool ShowEmptyChannelState => AllChannels.Count > 0 && FilteredChannels.Count == 0;
    public string EmptyChannelStateText
    {
        get
        {
            if (!string.IsNullOrWhiteSpace(SearchText)) return $"No channels match \"{SearchText.Trim()}\".";
            if (FilterMode == "Favorites") return "No favorite channels yet.";
            if (FilterMode == "Recent") return "No recently played channels yet.";
            if (FilterMode == "Errors") return "No failed channels. Playback errors will appear here.";
            if (_hideFailedChannels)
                return "No visible channels (failed channels are hidden).";
            if (!string.IsNullOrWhiteSpace(SelectedGroup) && !string.Equals(SelectedGroup, "All groups", StringComparison.OrdinalIgnoreCase))
                return $"No channels in \"{SelectedGroup}\".";
            return "No channels found.";
        }
    }

    public string ActiveFilterSummaryText
    {
        get
        {
            var parts = new List<string>();
            parts.Add(FilterMode switch
            {
                "Favorites" => "Favorites",
                "Recent" => "Recent",
                "Errors" => "Failed channels",
                _ => "All channels"
            });

            if (!string.IsNullOrWhiteSpace(SelectedGroup) && !string.Equals(SelectedGroup, "All groups", StringComparison.OrdinalIgnoreCase))
                parts.Add($"Group: {SelectedGroup}");

            var q = (SearchText ?? "").Trim();
            if (!string.IsNullOrWhiteSpace(q))
                parts.Add($"Search: \"{q}\"");

            if (_hideFailedChannels && FilterMode != "Errors")
                parts.Add("Hiding failed");

            if (string.Equals(SortMode, "HealthyFirst", StringComparison.OrdinalIgnoreCase))
                parts.Add("Sort: Healthy first");

            return "Showing: " + string.Join(" • ", parts);
        }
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
        NotifyCountsChanged();
        if (FilterMode == "Favorites") ApplyFilter();
        return fav;
    }

    public void MarkRecent(Channel channel, int max = 40)
    {
        RecentKeys.RemoveAll(k => string.Equals(k, channel.Key, StringComparison.OrdinalIgnoreCase));
        RecentKeys.Insert(0, channel.Key);
        if (RecentKeys.Count > max) RecentKeys.RemoveRange(max, RecentKeys.Count - max);
        NotifyCountsChanged();
        if (FilterMode == "Recent") ApplyFilter();
    }

    public void ClearRecent()
    {
        RecentKeys.Clear();
        NotifyCountsChanged();
        if (FilterMode == "Recent") ApplyFilter();
        OnPropertyChanged(nameof(EmptyChannelStateText));
        OnPropertyChanged(nameof(ShowEmptyChannelState));
        OnPropertyChanged(nameof(ActiveFilterSummaryText));
    }

    public void SetPlayingChannel(string? channelKey)
    {
        CurrentPlayingKey = channelKey;
        foreach (var ch in AllChannels)
        {
            var shouldPlay = !string.IsNullOrWhiteSpace(channelKey) &&
                             string.Equals(ch.Key, channelKey, StringComparison.OrdinalIgnoreCase);
            if (ch.IsPlaying != shouldPlay) ch.IsPlaying = shouldPlay;
        }
    }

    public void ClearPlayingChannel() => SetPlayingChannel(null);

    public void MarkChannelError(string channelKey, string message)
    {
        if (string.IsNullOrWhiteSpace(channelKey)) return;
        foreach (var ch in AllChannels.Where(x => string.Equals(x.Key, channelKey, StringComparison.OrdinalIgnoreCase)))
            ch.LastError = message ?? "";
        if (FilterMode == "Errors" || HideFailedChannels) ApplyFilter();
        OnPropertyChanged(nameof(ShowEmptyChannelState));
        OnPropertyChanged(nameof(EmptyChannelStateText));
        // update count suffix
        var groupCount = Math.Max(0, Groups.Count - 1);
        var errCount = AllChannels.Count(c => c.HasLastError);
        var errSuffix = errCount > 0 ? $"  •  {errCount} failed" : "";
        ChannelsCountText = $"{FilteredChannels.Count} / {AllChannels.Count} channels  •  {groupCount} groups{errSuffix}";
    }

    public void ClearChannelError(string channelKey)
    {
        if (string.IsNullOrWhiteSpace(channelKey)) return;
        foreach (var ch in AllChannels.Where(x => string.Equals(x.Key, channelKey, StringComparison.OrdinalIgnoreCase)))
            ch.LastError = "";
        if (FilterMode == "Errors" || HideFailedChannels) ApplyFilter();
        var groupCount = Math.Max(0, Groups.Count - 1);
        var errCount = AllChannels.Count(c => c.HasLastError);
        var errSuffix = errCount > 0 ? $"  •  {errCount} failed" : "";
        ChannelsCountText = $"{FilteredChannels.Count} / {AllChannels.Count} channels  •  {groupCount} groups{errSuffix}";
    }

    public void ClearAllChannelErrors()
    {
        foreach (var ch in AllChannels)
            ch.LastError = "";
        NotifyCountsChanged();
        if (FilterMode == "Errors" || HideFailedChannels) ApplyFilter();
        else
        {
            var groupCount = Math.Max(0, Groups.Count - 1);
            ChannelsCountText = $"{FilteredChannels.Count} / {AllChannels.Count} channels  •  {groupCount} groups";
            OnPropertyChanged(nameof(ShowEmptyChannelState));
            OnPropertyChanged(nameof(EmptyChannelStateText));
            OnPropertyChanged(nameof(ActiveFilterSummaryText));
        }
    }

    public void ClearFavorites()
    {
        FavoriteKeys.Clear();
        foreach (var ch in AllChannels) ch.IsFavorite = false;
        OnPropertyChanged(nameof(IsFavoriteSelected));
        OnPropertyChanged(nameof(FavoriteButtonText));
        NotifyCountsChanged();
        if (FilterMode == "Favorites") ApplyFilter();
    }

    public void ClearErrorsForFilteredChannels()
    {
        foreach (var ch in FilteredChannels.ToList())
            ch.LastError = "";
        if (FilterMode == "Errors" || HideFailedChannels) ApplyFilter();
        var groupCount = Math.Max(0, Groups.Count - 1);
        var errCount = AllChannels.Count(c => c.HasLastError);
        var errSuffix = errCount > 0 ? $"  •  {errCount} failed" : "";
        ChannelsCountText = $"{FilteredChannels.Count} / {AllChannels.Count} channels  •  {groupCount} groups{errSuffix}";
        OnPropertyChanged(nameof(ShowEmptyChannelState));
        OnPropertyChanged(nameof(EmptyChannelStateText));
        OnPropertyChanged(nameof(ActiveFilterSummaryText));
    }

    public void ResetFiltersToAll()
    {
        _filterMode = "All";
        _selectedGroup = "All groups";
        OnPropertyChanged(nameof(FilterMode));
        OnPropertyChanged(nameof(IsAllMode));
        OnPropertyChanged(nameof(IsFavoritesMode));
        OnPropertyChanged(nameof(IsRecentMode));
        OnPropertyChanged(nameof(IsErrorsMode));
        OnPropertyChanged(nameof(SelectedGroup));
        ApplyFilter();
    }

    public void NotifyFavoriteStateChanged()
    {
        OnPropertyChanged(nameof(IsFavoriteSelected));
        OnPropertyChanged(nameof(FavoriteButtonText));
    }

    public void NotifyCountsChanged()
    {
        OnPropertyChanged(nameof(FavoritesCount));
        OnPropertyChanged(nameof(RecentCount));
        OnPropertyChanged(nameof(ErrorsCount));
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? name = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}
