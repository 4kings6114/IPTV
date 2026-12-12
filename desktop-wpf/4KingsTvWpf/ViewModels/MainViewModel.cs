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

    public ObservableCollection<PlaylistPack> Packs { get; } = new();
    public ObservableCollection<Channel> AllChannels { get; } = new();
    public ObservableCollection<Channel> FilteredChannels { get; } = new();

    public PlaylistPack? SelectedPack
    {
        get => _selectedPack;
        set { _selectedPack = value; OnPropertyChanged(); }
    }

    public Channel? SelectedChannel
    {
        get => _selectedChannel;
        set { _selectedChannel = value; OnPropertyChanged(); OnPropertyChanged(nameof(SelectedChannelName)); }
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

    public string SelectedChannelName => SelectedChannel?.Name ?? "No channel selected";

    public void LoadChannels(IEnumerable<Channel> channels)
    {
        AllChannels.Clear();
        foreach (var c in channels) AllChannels.Add(c);
        ApplyFilter();
    }

    public void ApplyFilter()
    {
        var q = (SearchText ?? "").Trim();
        FilteredChannels.Clear();
        IEnumerable<Channel> src = AllChannels;
        if (!string.IsNullOrWhiteSpace(q))
        {
            src = src.Where(c =>
                (c.Name?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false) ||
                (c.Group?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false) ||
                (c.TvgId?.Contains(q, StringComparison.OrdinalIgnoreCase) ?? false));
        }

        foreach (var c in src.Take(5000)) // MVP safety cap for UI responsiveness
            FilteredChannels.Add(c);

        ChannelsCountText = $"{FilteredChannels.Count} / {AllChannels.Count} channels";
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? name = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}
