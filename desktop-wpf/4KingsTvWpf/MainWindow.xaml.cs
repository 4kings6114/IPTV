using System.Windows;
using FourKingsTvWpf.Models;
using FourKingsTvWpf.Services;
using FourKingsTvWpf.ViewModels;
using LibVLCSharp.Shared;

namespace FourKingsTvWpf;

public partial class MainWindow : Window
{
    private readonly MainViewModel _vm = new();
    private readonly PlaylistService _playlistService = new();
    private LibVLC? _libVlc;
    private MediaPlayer? _mediaPlayer;
    private int _currentMirrorIndex = 0;
    private bool _isInitializing;

    public MainWindow()
    {
        InitializeComponent();
        DataContext = _vm;

        Loaded += MainWindow_Loaded;
        Closed += MainWindow_Closed;
    }

    private async void MainWindow_Loaded(object sender, RoutedEventArgs e)
    {
        try
        {
            _isInitializing = true;
            Core.Initialize();
            _libVlc = new LibVLC();
            _mediaPlayer = new MediaPlayer(_libVlc);
            VideoView.MediaPlayer = _mediaPlayer;

            _mediaPlayer.Playing += (_, _) => Dispatcher.Invoke(() => _vm.PlayerStatusText = "Playing.");
            _mediaPlayer.Buffering += (_, args) => Dispatcher.Invoke(() => _vm.PlayerStatusText = $"Buffering... {args.Cache:0}%");
            _mediaPlayer.EncounteredError += (_, _) => Dispatcher.Invoke(() => _vm.PlayerStatusText = "Playback error. Try next mirror.");
            _mediaPlayer.EndReached += (_, _) => Dispatcher.Invoke(() => _vm.PlayerStatusText = "Stream ended.");

            foreach (var p in PlaylistService.DefaultPacks)
                _vm.Packs.Add(p);

            _vm.SelectedPack = _vm.Packs.FirstOrDefault();
            if (_vm.SelectedPack != null)
                await LoadSelectedPackAsync();
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Init error: " + ex.Message;
        }
        finally
        {
            _isInitializing = false;
        }
    }

    private async Task LoadSelectedPackAsync()
    {
        if (_vm.SelectedPack == null) return;
        try
        {
            _vm.StatusText = $"Loading {_vm.SelectedPack.Title}...";
            var channels = await _playlistService.LoadPackAsync(_vm.SelectedPack);
            _vm.LoadChannels(channels);
            _vm.StatusText = $"Loaded {_vm.SelectedPack.Title} ({channels.Count} channels).";
            _vm.SelectedChannel = _vm.FilteredChannels.FirstOrDefault();
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Failed to load playlist: " + ex.Message;
        }
    }

    private async void PacksList_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing) return;
        await LoadSelectedPackAsync();
    }

    private void ChannelsList_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        // Auto-play on selection (MVP behavior)
        if (_vm.SelectedChannel != null)
        {
            _currentMirrorIndex = 0;
            PlayCurrentMirror();
        }
    }

    private void Play_Click(object sender, RoutedEventArgs e) => PlayCurrentMirror();
    private void Pause_Click(object sender, RoutedEventArgs e) => _mediaPlayer?.Pause();
    private void Stop_Click(object sender, RoutedEventArgs e)
    {
        _mediaPlayer?.Stop();
        _vm.PlayerStatusText = "Stopped.";
        _vm.NowPlayingText = "No channel playing.";
    }

    private void NextMirror_Click(object sender, RoutedEventArgs e)
    {
        if (_vm.SelectedChannel == null || _vm.SelectedChannel.Urls.Count == 0) return;
        _currentMirrorIndex = (_currentMirrorIndex + 1) % _vm.SelectedChannel.Urls.Count;
        PlayCurrentMirror();
    }

    private void Mute_Click(object sender, RoutedEventArgs e)
    {
        if (_mediaPlayer == null) return;
        _mediaPlayer.Mute = !_mediaPlayer.Mute;
        _vm.PlayerStatusText = _mediaPlayer.Mute ? "Muted." : "Unmuted.";
    }

    private void VolumeSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_mediaPlayer == null) return;
        _mediaPlayer.Volume = (int)e.NewValue;
    }

    private async void Reload_Click(object sender, RoutedEventArgs e)
    {
        await LoadSelectedPackAsync();
    }

    private void PlayCurrentMirror()
    {
        if (_libVlc == null || _mediaPlayer == null || _vm.SelectedChannel == null) return;
        var urls = _vm.SelectedChannel.Urls;
        if (urls.Count == 0)
        {
            _vm.PlayerStatusText = "No stream URL for this channel.";
            return;
        }

        if (_currentMirrorIndex < 0 || _currentMirrorIndex >= urls.Count) _currentMirrorIndex = 0;
        var url = urls[_currentMirrorIndex];
        _vm.CurrentUrl = url;
        _vm.NowPlayingText = $"Playing: {_vm.SelectedChannel.Name} (mirror {_currentMirrorIndex + 1}/{urls.Count})";
        _vm.PlayerStatusText = "Starting...";

        try
        {
            var media = new Media(_libVlc, url, FromType.FromLocation);
            _mediaPlayer.Play(media);
        }
        catch (Exception ex)
        {
            _vm.PlayerStatusText = "Play failed: " + ex.Message;
        }
    }

    private void MainWindow_Closed(object? sender, EventArgs e)
    {
        try
        {
            _mediaPlayer?.Stop();
            _mediaPlayer?.Dispose();
            _libVlc?.Dispose();
        }
        catch { }
    }
}
