using System.Diagnostics;
using System.IO;
using System.Text.Json;
using System.Windows;
using FourKingsTvWpf.Models;
using FourKingsTvWpf.Services;
using FourKingsTvWpf.ViewModels;
using LibVLCSharp.Shared;
using MediaPlayer = LibVLCSharp.Shared.MediaPlayer;
using IOPath = System.IO.Path;

namespace FourKingsTvWpf;

public partial class MainWindow : Window
{
    private readonly MainViewModel _vm = new();
    private readonly PlaylistService _playlistService = new();
    private readonly StateService _stateService = new();
    private readonly EpgService _epgService = new();
    private readonly System.Windows.Threading.DispatcherTimer _uiTimer = new();
    private readonly System.Windows.Threading.DispatcherTimer _playDebounceTimer = new();
    private Channel? _pendingPlayChannel;
    private bool _pendingPlayUserInitiated;
    private string _lastLogoUrl = "";
    private bool _radioMode;
    private AppState _state = new();

    private LibVLC? _libVlc;
    private MediaPlayer? _mediaPlayer;
    private Media? _currentMedia;
    private int _currentMirrorIndex;
    private int _failoverAttemptsForCurrentPlay;
    private int _reconnectAttempts;
    private int _autoSkipChannelCount;
    private bool _isAutoSkippingChannel;
    private string _lastFailoverAction = "";
    private bool _isInitializing;
    private bool _userInitiatedStop;
    private bool _isSwitchingMirror;
    private long _playSequence;
    private string? _pendingSelectChannelKey;
    private bool _pendingAutoPlayOnStartup;
    private string _currentSourceMode = "pack"; // pack | custom
    private string _currentCustomSource = "";
    private bool _isFullscreen;
    private bool _isCompact;
    private string _lastError = "";
    private string _lastPlaybackFailureDetail = "";
    private string _currentPlaybackState = "STOPPED";
    private DateTimeOffset _playAttemptStartedUtc = DateTimeOffset.MinValue;
    private bool _epgRefreshInFlight;
    private DateTimeOffset _lastEpgAutoRefreshAttemptUtc = DateTimeOffset.MinValue;
    private DateTimeOffset _epgNextAutoRefreshUtc = DateTimeOffset.MinValue;
    private TimeSpan _epgAutoRefreshBackoff = TimeSpan.FromMinutes(2);
    private CancellationTokenSource? _playlistLoadCts;
    private bool _isPlaylistLoading;
    private readonly object _uiLogLock = new();
    private readonly List<string> _uiLog = new();
    private readonly List<EpgProgramItem> _allEpgGuideItems = new();
    private bool _isRefreshingTracks;
    private int _audioDelayMs;
    private int _subtitleDelayMs;
    private DateTimeOffset? _lastPlaylistLoadedAt;
    private string _lastPlaylistSourceLabel = "";
    private WindowState _restoreWindowState = WindowState.Normal;
    private WindowStyle _restoreWindowStyle = WindowStyle.SingleBorderWindow;
    private ResizeMode _restoreResizeMode = ResizeMode.CanResize;
    private GridLength _restoreSidebarWidth;
    private GridLength _restoreChannelsWidth;
    private Thickness _restoreMainMargin;

    public MainWindow()
    {
        InitializeComponent();
        DataContext = _vm;
        _vm.PropertyChanged += (_, args) =>
        {
            if (args.PropertyName == nameof(MainViewModel.FilterMode))
                UpdateFilterButtonsUi();
            if (args.PropertyName == nameof(MainViewModel.HideFailedChannels) && !_isInitializing)
                PersistState();
            if (args.PropertyName == nameof(MainViewModel.FavoritesCount) ||
                args.PropertyName == nameof(MainViewModel.RecentCount) ||
                args.PropertyName == nameof(MainViewModel.ErrorsCount))
                UpdateFilterButtonsUi();
        };

        Loaded += MainWindow_Loaded;
        Closed += MainWindow_Closed;
    }

    private async void MainWindow_Loaded(object sender, RoutedEventArgs e)
    {
        try
        {
            _isInitializing = true;

            _state = _stateService.Load();
            _vm.Ui.SetLanguage(_state.AppLanguage);
            _vm.StatusText = _vm.Ui.Get("Ready");
            _vm.PlayerStatusText = _vm.Ui.Get("PlayerIdle");
            _vm.NowPlayingText = _vm.Ui.Get("NowPlayingNone");
            _vm.FavoriteKeys.UnionWith(_state.FavoriteKeys ?? new List<string>());
            _vm.RecentKeys.Clear();
            _vm.RecentKeys.AddRange((_state.RecentKeys ?? new List<string>()).Where(k => !string.IsNullOrWhiteSpace(k)).Distinct(StringComparer.OrdinalIgnoreCase).Take(40));
            _vm.FilterMode = _state.FilterMode is "Favorites" or "Recent" ? _state.FilterMode : "All";
            _vm.SortMode = _state.SortMode is "Name" or "GroupName" or "HealthyFirst" ? _state.SortMode : "Default";
            _vm.HideFailedChannels = _state.HideFailedChannels;
            _radioMode = _state.RadioMode;
            _vm.CustomPlaylists.Clear();
            foreach (var item in _state.CustomPlaylists ?? new List<SavedPlaylistSource>())
            {
                if (!string.IsNullOrWhiteSpace(item.Source))
                    _vm.CustomPlaylists.Add(new SavedPlaylistSource { Name = item.Name?.Trim() ?? "", Source = item.Source.Trim() });
            }

            AutoPlayLastCheck.IsChecked = _state.AutoPlayLastChannelOnStartup;
            AutoFailoverCheck.IsChecked = _state.AutoFailoverEnabled;
            AutoSkipFailedChannelCheck.IsChecked = _state.AutoSkipFailedChannel;
            AlwaysOnTopCheck.IsChecked = _state.AlwaysOnTop;
            NetworkCachingBox.Text = Math.Clamp(_state.NetworkCachingMs <= 0 ? 3000 : _state.NetworkCachingMs, 250, 10000).ToString();
            FailoverDelayBox.Text = Math.Clamp(_state.FailoverDelayMs <= 0 ? 350 : _state.FailoverDelayMs, 100, 10000).ToString();
            LoadTimeoutBox.Text = Math.Clamp(_state.LoadTimeoutSeconds <= 0 ? 25 : _state.LoadTimeoutSeconds, 5, 120).ToString();
            MaxReconnectAttemptsBox.Text = Math.Clamp(_state.MaxReconnectAttempts < 0 ? 3 : _state.MaxReconnectAttempts, 0, 10).ToString();
            UserAgentBox.Text = string.IsNullOrWhiteSpace(_state.UserAgent) ? "4KingsTV-WPF/0.61" : _state.UserAgent;
            EpgUrlsBox.Text = string.Join(Environment.NewLine, GetEffectiveEpgUrls(_state));
            _pendingAutoPlayOnStartup = _state.AutoPlayLastChannelOnStartup;
            Topmost = _state.AlwaysOnTop;
            _isCompact = _state.CompactMode;

            _playlistService.Configure(_state.LoadTimeoutSeconds, _state.UserAgent);

            _uiTimer.Interval = TimeSpan.FromSeconds(15);
            _uiTimer.Tick += (_, _) => RefreshLiveUi();
            _uiTimer.Start();

            _playDebounceTimer.Interval = TimeSpan.FromMilliseconds(350);
            _playDebounceTimer.Tick += PlayDebounceTimer_Tick;

            var playerReady = EnsurePlayerInitialized();

            VolumeSlider.Value = Math.Clamp(_state.Volume <= 0 ? 80 : _state.Volume, 0, 100);
            if (_mediaPlayer != null)
            {
                _mediaPlayer.Volume = (int)VolumeSlider.Value;
                _mediaPlayer.Mute = _state.Muted;
            }
            UpdateVolumeUi();
            UpdateRadioModeUi();
            RestoreLanguageSelection(_state.AppLanguage);
            RestoreAspectRatioSelection(_state.VideoAspectRatio);
            ApplyAspectRatioSelection();
            RestorePlaybackSpeedSelection(_state.PlaybackSpeed);
            ApplyPlaybackSpeedSelection();
            _audioDelayMs = Math.Clamp(_state.AudioDelayMs, -30000, 30000);
            _subtitleDelayMs = Math.Clamp(_state.SubtitleDelayMs, -30000, 30000);
            UpdateDelayUi();
            ApplyCurrentDelays();

            foreach (var p in PlaylistService.DefaultPacks)
            {
                var pack = new PlaylistPack
                {
                    Id = p.Id,
                    Title = p.Title,
                    TitleEn = p.TitleEn,
                    TitleFa = p.TitleFa,
                    RelativePath = p.RelativePath,
                    Url = p.Url
                };
                pack.ApplyLanguage(_state.AppLanguage);
                _vm.Packs.Add(pack);
            }
            _ = RefreshRepoCategoriesAsync();

            _vm.CustomSourceInput = string.IsNullOrWhiteSpace(_state.LastCustomPlaylistSource)
                ? "https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u"
                : _state.LastCustomPlaylistSource;
            _currentCustomSource = _state.LastCustomPlaylistSource ?? "";
            _pendingSelectChannelKey = _state.LastChannelKey;

            if (string.Equals(_state.LastPackId, "custom", StringComparison.OrdinalIgnoreCase)
                && !string.IsNullOrWhiteSpace(_state.LastCustomPlaylistSource))
            {
                _currentSourceMode = "custom";
                await LoadCustomSourceAsync(_state.LastCustomPlaylistSource!, selectLastChannel: true);
            }
            else
            {
                _vm.SelectedPack = _vm.Packs.FirstOrDefault(p => p.Id == _state.LastPackId) ?? _vm.Packs.FirstOrDefault();
                if (_vm.SelectedPack != null)
                    await LoadSelectedPackAsync(restoreState: true);
            }

            ApplyLayoutMode();
            UpdatePlaybackSummary();
            UpdateFilterButtonsUi();
            _ = RefreshEpgAsync(silent: true);
            if (!playerReady && _libVlc == null)
            {
                var reason = string.IsNullOrWhiteSpace(_playerInitError) ? "unknown init error" : _playerInitError;
                _vm.StatusText = (_vm.StatusText ?? "") + $"  [Video engine unavailable: {reason}. Check app.log / diagnostics.]";
            }
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Init error: " + ex.Message;
        }
        finally
        {
            _isInitializing = false;
        }

        _ = RefreshDataVersionAsync();
    }

    private async Task RefreshDataVersionAsync()
    {
        try
        {
            var info = await _playlistService.FetchDataVersionAsync();
            if (info == null) return;
            var label = (info.Archive ?? "").Trim();
            if (!string.IsNullOrWhiteSpace(info.Commit))
                label += (label.Length == 0 ? "" : " · ") + "rev " + (info.Commit.Length > 7 ? info.Commit[..7] : info.Commit);
            if (label.Length > 0)
                _vm.SetDataVersion(label);
        }
        catch
        {
            // best-effort; ignore
        }
    }

    private string _playerInitError = "";

    private bool EnsurePlayerInitialized()
    {
        if (_libVlc != null && _mediaPlayer != null) return true;
        try
        {
            var libvlcDir = ResolveLibVlcDirectory();
            if (!string.IsNullOrWhiteSpace(libvlcDir))
            {
                LogUi($"VLC init: using libvlc directory: {libvlcDir}");
                Core.Initialize(libvlcDir);
            }
            else
            {
                LogUi("VLC init: no explicit libvlc directory found, using default probe.");
                Core.Initialize();
            }

            if (_libVlc == null)
            {
                _libVlc = new LibVLC();
                _libVlc.Log += (_, e) =>
                {
                    try
                    {
                        if (e.Level != LogLevel.Error && e.Level != LogLevel.Warning) return;
                        var msg = (e.Message ?? "").Trim();
                        if (string.IsNullOrWhiteSpace(msg)) return;
                        if (msg.Length > 400) msg = msg.Substring(0, 397) + "...";
                        LogUi($"VLC[{e.Level}][{e.Module}] {msg}");
                    }
                    catch { }
                };
            }
            if (_mediaPlayer == null)
            {
                _mediaPlayer = new MediaPlayer(_libVlc);
                VideoView.MediaPlayer = _mediaPlayer;
                HookPlayerEvents(_mediaPlayer);
                try
                {
                    _mediaPlayer.Volume = (int)Math.Clamp(VolumeSlider.Value, 0, 100);
                    _mediaPlayer.Mute = _state?.Muted ?? false;
                    ApplyPlaybackSpeedSelection();
                    ApplyCurrentDelays();
                }
                catch { }
            }
            _playerInitError = "";
            LogUi($"VLC init: libVlc={(_libVlc != null)}, mediaPlayer={(_mediaPlayer != null)}, videoView={VideoView != null}");
            return _libVlc != null && _mediaPlayer != null;
        }
        catch (Exception ex)
        {
            _playerInitError = ex.Message;
            var detail = "VLC init failed: " + ex;
            LogUi(detail);
            try { LogUi("VLC init probe paths: " + DescribeLibVlcProbePaths()); } catch { }
            _vm.StatusText = "Video player init failed: " + ex.Message;
            return false;
        }
    }

    private static string DescribeLibVlcProbePaths()
    {
        var lines = new List<string>();
        void Add(string label, string? path)
        {
            if (string.IsNullOrWhiteSpace(path)) return;
            try
            {
                var exists = Directory.Exists(path);
                var lib = IOPath.Combine(path, "libvlc.dll");
                var core = IOPath.Combine(path, "libvlccore.dll");
                lines.Add($"{label}={path} exists={exists} libvlc.dll={File.Exists(lib)} libvlccore.dll={File.Exists(core)}");
            }
            catch (Exception ex)
            {
                lines.Add($"{label}={path} error={ex.Message}");
            }
        }

        var baseDir = AppContext.BaseDirectory;
        Add("BaseDirectory", baseDir);
        Add("BaseDirectory/libvlc/win-x64", IOPath.Combine(baseDir, "libvlc", "win-x64"));
        var proc = Environment.ProcessPath;
        if (!string.IsNullOrWhiteSpace(proc))
        {
            var exeDir = IOPath.GetDirectoryName(proc);
            Add("ExeDir", exeDir);
            if (!string.IsNullOrWhiteSpace(exeDir))
                Add("ExeDir/libvlc/win-x64", IOPath.Combine(exeDir, "libvlc", "win-x64"));
        }
        var cur = Environment.CurrentDirectory;
        Add("CurrentDirectory", cur);
        Add("CurrentDirectory/libvlc/win-x64", IOPath.Combine(cur, "libvlc", "win-x64"));
        return string.Join(" | ", lines);
    }

    private static string? ResolveLibVlcDirectory()
    {
        // Prefer explicit libvlc directory so startup works in both folder-publish and
        // extracted single-file scenarios.
        var candidates = new List<string>();
        void Add(string? path)
        {
            if (string.IsNullOrWhiteSpace(path)) return;
            var full = IOPath.GetFullPath(path);
            if (!candidates.Contains(full, StringComparer.OrdinalIgnoreCase))
                candidates.Add(full);
        }

        var baseDir = AppContext.BaseDirectory;
        Add(IOPath.Combine(baseDir, "libvlc", "win-x64"));
        Add(IOPath.Combine(baseDir, "libvlc"));

        var exePath = Environment.ProcessPath;
        if (!string.IsNullOrWhiteSpace(exePath))
        {
            var exeDir = IOPath.GetDirectoryName(exePath);
            if (!string.IsNullOrWhiteSpace(exeDir))
            {
                Add(IOPath.Combine(exeDir, "libvlc", "win-x64"));
                Add(IOPath.Combine(exeDir, "libvlc"));
            }
        }

        Add(IOPath.Combine(Environment.CurrentDirectory, "libvlc", "win-x64"));
        Add(IOPath.Combine(Environment.CurrentDirectory, "libvlc"));

        foreach (var c in candidates)
        {
            try
            {
                var lib = IOPath.Combine(c, "libvlc.dll");
                var core = IOPath.Combine(c, "libvlccore.dll");
                if (File.Exists(lib) && File.Exists(core))
                    return c;
            }
            catch { }
        }

        return null;
    }

    private void HookPlayerEvents(MediaPlayer player)
    {
        player.Opening += (_, _) =>
        {
            var seq = _playSequence;
            Dispatcher.InvokeAsync(() =>
            {
                if (_userInitiatedStop || seq != _playSequence) return;
                SetPlaybackState("CONNECTING", $"mirror {_currentMirrorIndex + 1}/{Math.Max(1, _vm.SelectedChannel?.Urls.Count ?? 0)}");
                _vm.PlayerStatusText = "Opening stream...";
                UpdatePlaybackSummary("State: Opening");
            });
        };

        player.Playing += (_, _) =>
        {
            var seq = _playSequence;
            Dispatcher.InvokeAsync(() =>
            {
                if (_userInitiatedStop || seq != _playSequence) return;
                _failoverAttemptsForCurrentPlay = 0;
                _reconnectAttempts = 0;
                _lastPlaybackFailureDetail = "";
                _playAttemptStartedUtc = DateTimeOffset.MinValue;
                SetLastError(null);
                _vm.PlayerStatusText = "Playing.";
                SetPlaybackState("PLAYING");
                if (_vm.SelectedChannel != null)
                {
                    _vm.ClearChannelError(_vm.SelectedChannel.Key);
                    _vm.NowPlayingText = $"Playing: {_vm.SelectedChannel.Name} (mirror {_currentMirrorIndex + 1}/{Math.Max(1, _vm.SelectedChannel.Urls.Count)})";
                    _vm.MarkRecent(_vm.SelectedChannel);
                    UpdatePlaybackSummary("State: Playing");
                    UpdateStreamInfo();
                    RefreshTrackCombos();
                    ApplyCurrentDelays();
                    ApplyCurrentPlaybackRate();
                    ApplyRadioModeToPlayer();
                    PersistState();
                    LogUi($"Playback playing: {_vm.SelectedChannel.Name} (mirror {_currentMirrorIndex + 1}/{Math.Max(1, _vm.SelectedChannel.Urls.Count)})");
                    _ = Task.Run(async () =>
                    {
                        await Task.Delay(1500);
                        try
                        {
                            await Dispatcher.InvokeAsync(() =>
                            {
                                if (seq != _playSequence) return;
                                RefreshTrackCombos();
                                ApplyRadioModeToPlayer();
                            });
                        }
                        catch { }
                    });
                }
            });
        };

        player.Buffering += (_, args) =>
        {
            var seq = _playSequence;
            var cache = args.Cache;
            Dispatcher.InvokeAsync(() =>
            {
                if (_userInitiatedStop || seq != _playSequence) return;
                if (cache < 100)
                {
                    _vm.PlayerStatusText = $"Buffering... {cache:0}%";
                    SetPlaybackState("BUFFERING", $"{cache:0}%");
                    UpdatePlaybackSummary($"State: Buffering {cache:0}%");
                }
                else
                {
                    _vm.PlayerStatusText = "Buffering complete.";
                    SetPlaybackState("PLAYING");
                    UpdatePlaybackSummary("State: Playing");
                }
            });
        };

        player.EncounteredError += (_, _) =>
        {
            var seq = _playSequence;
            Dispatcher.InvokeAsync(() =>
            {
                if (_userInitiatedStop || seq != _playSequence) return;
                var host = TryGetHost(_vm.CurrentUrl);
                var detail = string.IsNullOrWhiteSpace(host)
                    ? "Playback error reported by VLC."
                    : $"Playback error reported by VLC (host: {host}).";
                _lastPlaybackFailureDetail = detail;
                _vm.PlayerStatusText = "Playback error. Trying next mirror...";
                SetLastError(detail);
                SetPlaybackState("ERROR");
                UpdatePlaybackSummary("State: Error");
                LogUi($"Playback error: {_vm.SelectedChannel?.Name ?? "(unknown)"} | {detail}");
                TryAutoFailover("error");
            });
        };

        player.EndReached += (_, _) =>
        {
            var seq = _playSequence;
            Dispatcher.InvokeAsync(() =>
            {
                if (_userInitiatedStop || seq != _playSequence) return;
                var host = TryGetHost(_vm.CurrentUrl);
                var detail = string.IsNullOrWhiteSpace(host)
                    ? "Stream ended unexpectedly."
                    : $"Stream ended unexpectedly (host: {host}).";
                _lastPlaybackFailureDetail = detail;
                _vm.PlayerStatusText = "Stream ended. Trying next mirror...";
                SetLastError(detail);
                SetPlaybackState("ERROR");
                UpdatePlaybackSummary("State: Ended");
                LogUi($"Playback ended unexpectedly: {_vm.SelectedChannel?.Name ?? "(unknown)"} | {detail}");
                TryAutoFailover("ended");
            });
        };
    }

    private async Task LoadSelectedPackAsync(bool restoreState = false)
    {
        if (_vm.SelectedPack == null) return;
        _currentSourceMode = "pack";
        var cts = BeginPlaylistLoadCts();
        var token = cts.Token;
        SetPlaylistLoadingUi(true);
        try
        {
            _vm.StatusText = $"Loading {_vm.SelectedPack.Title}...";
            LogUi($"Playlist load started (pack): {_vm.SelectedPack.Title}");
            var result = await _playlistService.LoadPackAsync(_vm.SelectedPack, token);
            if (token.IsCancellationRequested) throw new OperationCanceledException(token);
            if (!ReferenceEquals(_playlistLoadCts, cts)) return;
            var channels = result.Channels;
            var pack = _vm.SelectedPack;
            if (pack != null && (!string.IsNullOrWhiteSpace(pack.IncludeGroupKeyword) || !string.IsNullOrWhiteSpace(pack.ExcludeGroupKeyword)))
            {
                channels = result.Channels.Where(c =>
                {
                    var hay = (c.Group ?? "") + " " + (c.Name ?? "");
                    if (!string.IsNullOrWhiteSpace(pack.IncludeGroupKeyword) &&
                        hay.IndexOf(pack.IncludeGroupKeyword, StringComparison.OrdinalIgnoreCase) < 0)
                        return false;
                    if (!string.IsNullOrWhiteSpace(pack.ExcludeGroupKeyword) &&
                        hay.IndexOf(pack.ExcludeGroupKeyword, StringComparison.OrdinalIgnoreCase) >= 0)
                        return false;
                    return true;
                }).ToList();
            }
            _vm.LoadChannels(channels);

            if (restoreState)
            {
                // Restore group filter only if it exists in this playlist.
                if (!string.IsNullOrWhiteSpace(_state.LastGroupFilter) &&
                    _vm.Groups.Any(g => string.Equals(g, _state.LastGroupFilter, StringComparison.OrdinalIgnoreCase)))
                {
                    _vm.SelectedGroup = _state.LastGroupFilter!;
                }
                else
                {
                    _vm.SelectedGroup = "All groups";
                }
            }
            else
            {
                // Manual pack switch/reload: reset filters to avoid stale/empty results.
                _vm.ResetFiltersToAll();
            }

            var sourceLabel = result.Source == "cache" ? "cache" : "online";
            if (channels.Count == 0)
                _vm.StatusText = $"Loaded {_vm.SelectedPack.Title} but no channels were found. The playlist source may be invalid or empty.";
            else
                _vm.StatusText = $"Loaded {_vm.SelectedPack.Title} ({channels.Count} channels, {sourceLabel}).";
            if (!string.IsNullOrWhiteSpace(result.Warning))
                _vm.StatusText += $" Warning: {result.Warning}";

            Channel? toSelect = null;
            if (!string.IsNullOrWhiteSpace(_pendingSelectChannelKey))
            {
                toSelect = _vm.AllChannels.FirstOrDefault(c => string.Equals(c.Key, _pendingSelectChannelKey, StringComparison.OrdinalIgnoreCase));
            }

            // Keep current playing channel selected when browsing categories (don't interrupt playback).
            var manualCategoryBrowse = !restoreState && string.IsNullOrWhiteSpace(_pendingSelectChannelKey) && !_pendingAutoPlayOnStartup;
            if (toSelect == null && !string.IsNullOrWhiteSpace(_vm.CurrentPlayingKey))
            {
                toSelect = _vm.AllChannels.FirstOrDefault(c => string.Equals(c.Key, _vm.CurrentPlayingKey, StringComparison.OrdinalIgnoreCase))
                          ?? _vm.FilteredChannels.FirstOrDefault(c => string.Equals(c.Key, _vm.CurrentPlayingKey, StringComparison.OrdinalIgnoreCase));
            }

            // Fallback to first channel only for restore/startup flows (not manual category browsing).
            if (toSelect == null && !manualCategoryBrowse)
                toSelect = _vm.FilteredChannels.FirstOrDefault() ?? _vm.AllChannels.FirstOrDefault();

            _suppressNextSelectionPlay = true;
            _vm.SelectedChannel = toSelect;

            // Startup auto-play (only once, when restoring last channel).
            if (_pendingAutoPlayOnStartup && toSelect != null && !string.IsNullOrWhiteSpace(_pendingSelectChannelKey)
                && string.Equals(toSelect.Key, _pendingSelectChannelKey, StringComparison.OrdinalIgnoreCase))
            {
                _pendingAutoPlayOnStartup = false;
                _pendingSelectChannelKey = null;
                _currentMirrorIndex = 0;
                _failoverAttemptsForCurrentPlay = 0;
                PlayCurrentMirror(userInitiated: false);
            }
            else
            {
                _pendingSelectChannelKey = null;
                _pendingAutoPlayOnStartup = false;
                if (toSelect != null && result.Channels.Count > 0)
                    _vm.StatusText += "  Double-click a channel or press Play to start.";
            }

            ScrollSelectedChannelIntoView();
            RefreshEpgForVisibleChannels();
            _lastPlaylistLoadedAt = DateTimeOffset.Now;
            _lastPlaylistSourceLabel = $"{_vm.SelectedPack?.Title} ({result.Source})";
            _vm.PlaylistStatusText = $"Playlist: {_lastPlaylistSourceLabel} • loaded {_lastPlaylistLoadedAt.Value:HH:mm:ss} • {channels.Count} channels";
            PersistState();
            LogUi($"Playlist load completed (pack): {_vm.SelectedPack?.Title}, {channels.Count} channels, source={result.Source}");
            ApplyPlaylistEpgHint(result);
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested)
        {
            if (ReferenceEquals(_playlistLoadCts, cts))
            {
                _vm.StatusText = $"Playlist load canceled ({_vm.SelectedPack?.Title ?? "playlist"}).";
                _vm.PlaylistStatusText = $"Playlist: canceled ({_vm.SelectedPack?.Title ?? "playlist"}).";
                LogUi($"Playlist load canceled (pack): {_vm.SelectedPack?.Title ?? "playlist"}");
            }
        }
        catch (Exception ex)
        {
            if (ReferenceEquals(_playlistLoadCts, cts))
            {
                if (await TryLoadLastBackupAfterFailureAsync("pack", ex))
                    return;
                _vm.StatusText = FormatError("Failed to load playlist", ex);
                _vm.PlaylistStatusText = $"Playlist: load failed ({ClassifyError(ex.Message, ex)}).";
                LogUi($"Playlist load failed (pack): [{ClassifyError(ex.Message, ex)}] {ex.Message}");
            }
            else
            {
                LogUi($"Playlist load failed/stale (pack): [{ClassifyError(ex.Message, ex)}] {ex.Message}");
            }
        }
        finally
        {
            if (ReferenceEquals(_playlistLoadCts, cts))
                SetPlaylistLoadingUi(false);
        }
    }

    private static string NormalizePlaylistSourceInput(string? source)
    {
        var s = (source ?? "").Trim();
        if (s.Length >= 2)
        {
            if ((s.StartsWith("\"") && s.EndsWith("\"")) || (s.StartsWith("'") && s.EndsWith("'")))
                s = s.Substring(1, s.Length - 2).Trim();
        }

        if (s.StartsWith("www.", StringComparison.OrdinalIgnoreCase))
            s = "https://" + s;

        return s;
    }

    private async Task LoadCustomSourceAsync(string source, bool selectLastChannel)
    {
        source = NormalizePlaylistSourceInput(source);
        if (string.IsNullOrWhiteSpace(source))
        {
            _vm.StatusText = "Custom source is empty.";
            return;
        }

        // Keep normalized source visible in the UI.
        CustomSourceBox.Text = source;
        _vm.CustomSourceInput = source;

        if (Uri.TryCreate(source, UriKind.Absolute, out var maybeFileUri) && maybeFileUri.IsFile)
        {
            try
            {
                var localPath = maybeFileUri.LocalPath;
                if (!string.IsNullOrWhiteSpace(localPath))
                    source = localPath;
            }
            catch { }
        }

        bool looksLikeUrl = Uri.TryCreate(source, UriKind.Absolute, out var sourceUri) &&
                            (sourceUri.Scheme == Uri.UriSchemeHttp || sourceUri.Scheme == Uri.UriSchemeHttps);
        bool looksLikeLocalPath = IOPath.IsPathRooted(source) || source.StartsWith(".\\") || source.StartsWith("./") || source.StartsWith("\\\\");

        if (!File.Exists(source) && looksLikeLocalPath && !looksLikeUrl)
        {
            _vm.StatusText = "Playlist file not found: " + source;
            return;
        }
        if (!File.Exists(source) && !looksLikeUrl)
        {
            _vm.StatusText = "Invalid playlist source. Enter a valid http/https URL or an existing .m3u/.m3u8 file path.";
            return;
        }

        var cts = BeginPlaylistLoadCts();
        var token = cts.Token;
        SetPlaylistLoadingUi(true);
        try
        {
            _vm.StatusText = "Loading custom playlist...";
            LogUi($"Playlist load started (custom): {source}");

            PlaylistLoadResult result;
            if (File.Exists(source))
                result = await _playlistService.LoadFromFileAsync(source);
            else
                result = await _playlistService.LoadFromUrlAsync(source, token);
            if (token.IsCancellationRequested) throw new OperationCanceledException(token);
            if (!ReferenceEquals(_playlistLoadCts, cts)) return;

            _currentSourceMode = "custom";
            _currentCustomSource = source;
            _vm.CustomSourceInput = source;

            _vm.LoadChannels(result.Channels);
            if (selectLastChannel)
            {
                // Restore group filter only if it exists in this playlist.
                if (!string.IsNullOrWhiteSpace(_state.LastGroupFilter) &&
                    _vm.Groups.Any(g => string.Equals(g, _state.LastGroupFilter, StringComparison.OrdinalIgnoreCase)))
                {
                    _vm.SelectedGroup = _state.LastGroupFilter!;
                }
                else
                {
                    _vm.SelectedGroup = "All groups";
                }
            }
            else
            {
                // Manual load: reset filters to avoid stale/empty results from previous playlist.
                _vm.ResetFiltersToAll();
            }

            var sourceLabel = result.Source;
            if (result.Channels.Count == 0)
                _vm.StatusText = "Playlist loaded but no channels were found. Check that the source is a valid M3U/M3U8 playlist (http/https/rtsp/rtmp stream URLs).";
            else
                _vm.StatusText = $"Loaded custom playlist ({result.Channels.Count} channels, {sourceLabel}).";
            if (!string.IsNullOrWhiteSpace(result.Warning))
                _vm.StatusText += $" Warning: {result.Warning}";

            Channel? toSelect = null;
            if (selectLastChannel && !string.IsNullOrWhiteSpace(_pendingSelectChannelKey))
            {
                toSelect = _vm.AllChannels.FirstOrDefault(c => string.Equals(c.Key, _pendingSelectChannelKey, StringComparison.OrdinalIgnoreCase));
            }

            // Keep current playing channel selected when browsing/loading (don't interrupt playback).
            var manualBrowse = !selectLastChannel && string.IsNullOrWhiteSpace(_pendingSelectChannelKey) && !_pendingAutoPlayOnStartup;
            if (toSelect == null && !string.IsNullOrWhiteSpace(_vm.CurrentPlayingKey))
            {
                toSelect = _vm.AllChannels.FirstOrDefault(c => string.Equals(c.Key, _vm.CurrentPlayingKey, StringComparison.OrdinalIgnoreCase))
                          ?? _vm.FilteredChannels.FirstOrDefault(c => string.Equals(c.Key, _vm.CurrentPlayingKey, StringComparison.OrdinalIgnoreCase));
            }

            // Fallback to first channel only for restore/startup flows (not manual browsing).
            if (toSelect == null && !manualBrowse)
                toSelect = _vm.FilteredChannels.FirstOrDefault() ?? _vm.AllChannels.FirstOrDefault();

            _suppressNextSelectionPlay = true;
            _vm.SelectedChannel = toSelect;

            if (selectLastChannel && _pendingAutoPlayOnStartup && toSelect != null && !string.IsNullOrWhiteSpace(_pendingSelectChannelKey)
                && string.Equals(toSelect.Key, _pendingSelectChannelKey, StringComparison.OrdinalIgnoreCase))
            {
                _pendingAutoPlayOnStartup = false;
                _pendingSelectChannelKey = null;
                _currentMirrorIndex = 0;
                _failoverAttemptsForCurrentPlay = 0;
                PlayCurrentMirror(userInitiated: false);
            }
            else
            {
                _pendingSelectChannelKey = null;
                _pendingAutoPlayOnStartup = false;
                if (toSelect != null && result.Channels.Count > 0)
                    _vm.StatusText += "  Double-click a channel or press Play to start.";
            }

            ScrollSelectedChannelIntoView();
            RefreshEpgForVisibleChannels();
            _lastPlaylistLoadedAt = DateTimeOffset.Now;
            _lastPlaylistSourceLabel = $"Custom ({result.Source})";
            _vm.PlaylistStatusText = $"Playlist: {_lastPlaylistSourceLabel} • loaded {_lastPlaylistLoadedAt.Value:HH:mm:ss} • {result.Channels.Count} channels";
            PersistState();
            LogUi($"Playlist load completed (custom): {source}, {result.Channels.Count} channels, source={result.Source}");
            ApplyPlaylistEpgHint(result);
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested)
        {
            if (ReferenceEquals(_playlistLoadCts, cts))
            {
                _vm.StatusText = "Playlist load canceled.";
                _vm.PlaylistStatusText = "Playlist: canceled.";
                LogUi($"Playlist load canceled (custom): {source}");
            }
        }
        catch (Exception ex)
        {
            if (ReferenceEquals(_playlistLoadCts, cts))
            {
                if (await TryLoadLastBackupAfterFailureAsync("custom", ex))
                    return;
                _vm.StatusText = FormatError("Failed to load custom playlist", ex);
                _vm.PlaylistStatusText = $"Playlist: load failed ({ClassifyError(ex.Message, ex)}).";
                LogUi($"Playlist load failed (custom): [{ClassifyError(ex.Message, ex)}] {ex.Message}");
            }
            else
            {
                LogUi($"Playlist load failed/stale (custom): [{ClassifyError(ex.Message, ex)}] {ex.Message}");
            }
        }
        finally
        {
            if (ReferenceEquals(_playlistLoadCts, cts))
                SetPlaylistLoadingUi(false);
        }
    }

    private async void PacksList_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing) return;
        try
        {
            _pendingSelectChannelKey = null;
            _pendingAutoPlayOnStartup = false;
            await LoadSelectedPackAsync();
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not load category: " + ex.Message;
            LogUi($"PacksList_SelectionChanged error: {ex}");
        }
    }

    private bool _suppressNextSelectionPlay;

    private void ChannelsList_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        UpdateChannelLogo();
        UpdatePlaybackSummary();
        UpdateEpgForSelectedChannel();
        ScrollSelectedChannelIntoView();
        if (_vm.SelectedChannel == null) return;

        if (_suppressNextSelectionPlay)
        {
            _suppressNextSelectionPlay = false;
            // Programmatic selection (category switch/restore): update UI only, don't restart playback.
            return;
        }

        if (_isInitializing)
        {
            // During startup load, don't auto-play or overwrite the load status.
            // The load method will add a play hint if needed.
            return;
        }

        // If this is the currently playing channel, don't restart the stream.
        if (!string.IsNullOrWhiteSpace(_vm.CurrentPlayingKey) &&
            string.Equals(_vm.SelectedChannel.Key, _vm.CurrentPlayingKey, StringComparison.OrdinalIgnoreCase) &&
            _mediaPlayer != null && _currentMedia != null)
        {
            _pendingSelectChannelKey = null;
            _vm.StatusText = $"Selected: {_vm.SelectedChannel.Name}";
            UpdatePlaybackSummary();
            return;
        }

        if (!_isAutoSkippingChannel)
            _autoSkipChannelCount = 0;

        // Debounce rapid selection changes (arrow keys / fast clicks) to avoid UI hangs.
        QueuePlayForSelectedChannel(userInitiated: true, debounce: true);
    }

    private void QueuePlayForSelectedChannel(bool userInitiated, bool debounce)
    {
        var ch = _vm.SelectedChannel;
        if (ch == null) return;

        _pendingPlayChannel = ch;
        _pendingPlayUserInitiated = userInitiated;
        _playDebounceTimer.Stop();

        if (!debounce)
        {
            PlayDebounceTimer_Tick(null, EventArgs.Empty);
            return;
        }

        _playDebounceTimer.Start();
    }

    private void PlayDebounceTimer_Tick(object? sender, EventArgs e)
    {
        _playDebounceTimer.Stop();
        var ch = _pendingPlayChannel;
        _pendingPlayChannel = null;
        if (ch == null) return;
        if (!ReferenceEquals(_vm.SelectedChannel, ch)) return; // stale

        _currentMirrorIndex = 0;
        _failoverAttemptsForCurrentPlay = 0;
        _reconnectAttempts = 0;
        PlayCurrentMirror(userInitiated: _pendingPlayUserInitiated);
    }

    private void UpdateChannelLogo()
    {
        System.Windows.Media.Imaging.BitmapImage? bmp = null;
        try
        {
            var url = _vm.SelectedChannel?.LogoUrl?.Trim() ?? "";
            if (string.Equals(url, _lastLogoUrl, StringComparison.Ordinal) && ChannelLogoImage.Source != null)
                return;

            _lastLogoUrl = url;

            if (!string.IsNullOrWhiteSpace(url) && Uri.TryCreate(url, UriKind.Absolute, out var uri) &&
                (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps))
            {
                bmp = new System.Windows.Media.Imaging.BitmapImage();
                bmp.BeginInit();
                bmp.UriSource = uri;
                bmp.DecodePixelWidth = 160;
                bmp.CreateOptions = System.Windows.Media.Imaging.BitmapCreateOptions.IgnoreColorProfile;
                bmp.EndInit();
                // Async download by default (no OnLoad) to keep UI responsive.
            }
        }
        catch
        {
            bmp = null;
        }

        ChannelLogoImage.Source = bmp;
        HeroLogoImage.Source = bmp;
        PlayerLogoImage.Source = bmp;
    }

    private void SetLastError(string? message)
    {
        _lastError = message?.Trim() ?? "";
        if (string.IsNullOrWhiteSpace(_lastError))
        {
            LastErrorText.Text = "";
            LastErrorText.Visibility = Visibility.Collapsed;
        }
        else
        {
            LastErrorText.Text = "Last error: " + _lastError;
            LastErrorText.Visibility = Visibility.Visible;
        }
    }

    private void SetPlaybackState(string state, string? detail = null)
    {
        var s = (state ?? "").Trim().ToUpperInvariant();
        string text;
        string colorHex;
        switch (s)
        {
            case "PLAYING":
                text = "PLAYING"; colorHex = "#86EFAC"; break;
            case "CONNECTING":
            case "STARTING":
            case "OPENING":
                text = "CONNECTING"; colorHex = "#93C5FD"; break;
            case "BUFFERING":
                text = "BUFFERING"; colorHex = "#FCD34D"; break;
            case "RECONNECTING":
                text = "RECONNECTING"; colorHex = "#FBBF24"; break;
            case "ERROR":
            case "FAILED":
            case "ENDED":
                text = "ERROR"; colorHex = "#FCA5A5"; break;
            case "STOPPED":
                text = "STOPPED"; colorHex = "#94A3B8"; break;
            case "PAUSED":
                text = "PAUSED"; colorHex = "#FDE68A"; break;
            default:
                text = "IDLE"; colorHex = "#93C5FD"; break;
        }

        _currentPlaybackState = text;

        try
        {
            var brush = (System.Windows.Media.SolidColorBrush)new System.Windows.Media.BrushConverter().ConvertFromString(colorHex)!;
            PlaybackStateBadgeText.Text = string.IsNullOrWhiteSpace(detail) ? text : $"{text} {detail}";
            PlaybackStateBadgeText.Foreground = brush;
            OverlayStateText.Text = string.IsNullOrWhiteSpace(detail) ? text : $"{text} {detail}";
            OverlayStateDot.Fill = brush;
        }
        catch { }
    }

    private void UpdateVolumeUi()
    {
        if (VolumeValueText != null)
            VolumeValueText.Text = $"{(int)VolumeSlider.Value}%";

        var muted = _mediaPlayer?.Mute == true;
        if (MuteButton != null)
            MuteButton.Content = muted ? _vm.Ui.Get("Unmute") : _vm.Ui.Get("Mute");
        if (MuteStateText != null)
            MuteStateText.Text = muted ? "MUTED" : "";
    }

    private void LanguageCombo_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing) return;
        try
        {
            if (LanguageCombo?.SelectedItem is System.Windows.Controls.ComboBoxItem item)
            {
                var lang = item.Tag?.ToString() ?? "en";
                _vm.Ui.SetLanguage(lang);
                _state.AppLanguage = _vm.Ui.Lang;
                RefreshCategoryTitles();
                PersistState();
                ApplyLocalizedRuntimeTexts();
            }
        }
        catch (Exception ex)
        {
            LogUi($"Language change error: {ex.Message}");
        }
    }

    private void RestoreLanguageSelection(string? lang)
    {
        if (LanguageCombo == null) return;
        var wanted = string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase) ? "fa" : "en";
        foreach (var obj in LanguageCombo.Items)
        {
            if (obj is System.Windows.Controls.ComboBoxItem item &&
                string.Equals(item.Tag?.ToString(), wanted, StringComparison.OrdinalIgnoreCase))
            {
                item.IsSelected = true;
                return;
            }
        }
        LanguageCombo.SelectedIndex = 0;
    }

    private void ApplyLocalizedRuntimeTexts()
    {
        // Refresh dynamic status texts that are not pure bindings.
        if (_vm.SelectedChannel == null)
        {
            _vm.NowPlayingText = _vm.Ui.Get("NowPlayingNone");
            if (string.IsNullOrWhiteSpace(_vm.StatusText) || _vm.StatusText == "Ready." || _vm.StatusText == "آماده.")
                _vm.StatusText = _vm.Ui.Get("Ready");
        }
        UpdateRadioModeUi();
        UpdateFilterButtonsUi();
    }

    private void RefreshCategoryTitles()
    {
        var selectedId = _vm.SelectedPack?.Id;
        for (int i = 0; i < _vm.Packs.Count; i++)
        {
            var p = _vm.Packs[i];
            if (p == null) continue;
            p.ApplyLanguage(_vm.Ui.Lang);
            _vm.Packs[i] = p; // trigger ObservableCollection replace -> UI refresh
        }
        if (selectedId != null)
            _vm.SelectedPack = _vm.Packs.FirstOrDefault(x => string.Equals(x.Id, selectedId, StringComparison.OrdinalIgnoreCase)) ?? _vm.SelectedPack;
    }

    private DateTime _lastRadioToggleUtc = DateTime.MinValue;

    private void RadioMode_Click(object sender, RoutedEventArgs e)
    {
        // Prevent rapid toggle spam causing repeated restarts/hangs.
        if ((DateTime.UtcNow - _lastRadioToggleUtc).TotalMilliseconds < 500) return;
        _lastRadioToggleUtc = DateTime.UtcNow;

        _radioMode = !_radioMode;
        UpdateRadioModeUi();
        PersistState();

        if (_mediaPlayer != null && _mediaPlayer.Media != null && _vm.SelectedChannel != null)
        {
            // Restart current channel so :no-video option is applied/removed cleanly.
            _vm.StatusText = _radioMode ? "Radio mode ON (audio only). Restarting stream..." : "Radio mode OFF (video enabled). Restarting stream...";
            _currentMirrorIndex = Math.Max(0, _currentMirrorIndex);
            _failoverAttemptsForCurrentPlay = 0;
            _reconnectAttempts = 0;
            PlayCurrentMirror(userInitiated: true);
            return;
        }

        _vm.StatusText = _radioMode ? "Radio mode ON (audio only, saves bandwidth)." : "Radio mode OFF (video enabled).";
    }

    private void UpdateRadioModeUi()
    {
        if (RadioModeButton != null)
            RadioModeButton.Content = _radioMode ? _vm.Ui.Get("RadioOn") : _vm.Ui.Get("RadioOff");
    }

    private void ApplyRadioModeToPlayer()
    {
        try
        {
            if (_mediaPlayer == null) return;
            if (_radioMode)
            {
                _mediaPlayer.SetVideoTrack(-1);
            }
            else
            {
                // Re-enable video: pick the first real video track.
                try
                {
                    var tracks = _mediaPlayer.VideoTrackDescription;
                    if (tracks != null)
                    {
                        foreach (var t in tracks)
                        {
                            if (t.Id != -1)
                            {
                                _mediaPlayer.SetVideoTrack(t.Id);
                                return;
                            }
                        }
                    }
                }
                catch { }
                // Fallback: let VLC choose default video track.
                try { _mediaPlayer.SetVideoTrack(0); } catch { }
            }
        }
        catch { }
    }

    private void UpdateFilterButtonsUi()
    {
        static void SetState(System.Windows.Controls.Button? btn, bool active)
        {
            if (btn == null) return;
            var bg = (System.Windows.Media.Brush)new System.Windows.Media.BrushConverter().ConvertFromString(active ? "#2B6CB0" : "#1D2632")!;
            var border = (System.Windows.Media.Brush)new System.Windows.Media.BrushConverter().ConvertFromString(active ? "#60A5FA" : "#2A3444")!;
            var fg = (System.Windows.Media.Brush)new System.Windows.Media.BrushConverter().ConvertFromString(active ? "#FFFFFF" : "#D1D5DB")!;
            btn.SetCurrentValue(System.Windows.Controls.Control.BackgroundProperty, bg);
            btn.SetCurrentValue(System.Windows.Controls.Control.BorderBrushProperty, border);
            btn.SetCurrentValue(System.Windows.Controls.Control.ForegroundProperty, fg);
            btn.SetCurrentValue(System.Windows.Controls.Control.FontWeightProperty, active ? FontWeights.SemiBold : FontWeights.Normal);
        }

        var mode = _vm.FilterMode ?? "All";
        if (FilterAllButton != null) FilterAllButton.Content = "All";
        if (FilterFavoritesButton != null) FilterFavoritesButton.Content = _vm.FavoritesCount > 0 ? $"Favorites ({_vm.FavoritesCount})" : "Favorites";
        if (FilterRecentButton != null) FilterRecentButton.Content = _vm.RecentCount > 0 ? $"Recent ({_vm.RecentCount})" : "Recent";
        if (FilterErrorsButton != null) FilterErrorsButton.Content = _vm.ErrorsCount > 0 ? $"Errors ({_vm.ErrorsCount})" : "Errors";

        SetState(FilterAllButton, string.Equals(mode, "All", StringComparison.OrdinalIgnoreCase));
        SetState(FilterFavoritesButton, string.Equals(mode, "Favorites", StringComparison.OrdinalIgnoreCase));
        SetState(FilterRecentButton, string.Equals(mode, "Recent", StringComparison.OrdinalIgnoreCase));
        SetState(FilterErrorsButton, string.Equals(mode, "Errors", StringComparison.OrdinalIgnoreCase));
    }

    private void ScrollSelectedChannelIntoView()
    {
        var ch = _vm.SelectedChannel;
        if (ch == null) return;
        Dispatcher.BeginInvoke(new Action(() =>
        {
            try
            {
                if (_vm.SelectedChannel != null)
                    ChannelsList.ScrollIntoView(_vm.SelectedChannel);
            }
            catch { }
        }), System.Windows.Threading.DispatcherPriority.Background);
    }

    private void UpdatePlaybackSummary(string? extra = null)
    {
        var ch = _vm.SelectedChannel;
        var total = ch?.Urls.Count ?? 0;
        var idx = total > 0 ? Math.Clamp(_currentMirrorIndex + 1, 1, total) : 0;
        var mode = _isFullscreen ? "Fullscreen" : (_isCompact ? "Compact" : "Normal");
        var mute = _mediaPlayer?.Mute == true ? "Muted" : "Sound on";
        var vol = _mediaPlayer?.Volume ?? (int)VolumeSlider.Value;
        var state = _mediaPlayer?.State.ToString() ?? "Idle";
        var parts = new List<string>
        {
            $"Mode: {mode}",
            $"Mirror: {(total == 0 ? "- / -" : $"{idx} / {total}")}",
            $"Volume: {vol}% ({mute})",
            $"State: {state}",
            $"Source: {_currentSourceMode}"
        };
        if (!string.IsNullOrWhiteSpace(extra)) parts.Add(extra);
        PlaybackSummaryText.Text = string.Join("  |  ", parts);
        UpdateVolumeUi();
    }

    private void RefreshLiveUi()
    {
        try
        {
            UpdatePlaybackSummary();
            UpdateStreamInfo();
            // Refresh EPG now/next progress for current channel.
            if (_epgService.IsLoaded && _vm.SelectedChannel != null)
                UpdateEpgForSelectedChannel(refreshGuide: true);

            // Refresh visible channel EPG labels periodically (lightweight).
            if (_epgService.IsLoaded)
                RefreshEpgForVisibleChannels();

            // Auto-refresh EPG periodically when stale, and auto-retry when configured but unavailable.
            var now = DateTimeOffset.UtcNow;
            var epgUrls = GetEffectiveEpgUrls(_state);
            if (!_epgRefreshInFlight && epgUrls.Count > 0)
            {
                var needsInitialLoad = !_epgService.IsLoaded;
                var isStale = _epgService.IsLoaded && (now - _epgService.LoadedAt) > TimeSpan.FromHours(6);
                var due = _epgNextAutoRefreshUtc != DateTimeOffset.MinValue
                    ? now >= _epgNextAutoRefreshUtc
                    : (needsInitialLoad
                        ? (now - _lastEpgAutoRefreshAttemptUtc) > TimeSpan.FromMinutes(2)
                        : isStale && (now - _lastEpgAutoRefreshAttemptUtc) > TimeSpan.FromMinutes(15));

                if ((needsInitialLoad || isStale) && due)
                {
                    _lastEpgAutoRefreshAttemptUtc = now;
                    _epgNextAutoRefreshUtc = now + _epgAutoRefreshBackoff; // tentative until refresh result
                    _ = RefreshEpgAsync(silent: true, forceRefresh: _epgService.IsLoaded);
                }
            }

            // Watchdog: recover from stuck connecting/buffering attempts.
            if (!_userInitiatedStop &&
                _vm.SelectedChannel != null &&
                _playAttemptStartedUtc != DateTimeOffset.MinValue &&
                (_currentPlaybackState == "CONNECTING" || _currentPlaybackState == "BUFFERING"))
            {
                var configuredTimeout = Math.Clamp(_state.LoadTimeoutSeconds <= 0 ? 25 : _state.LoadTimeoutSeconds, 5, 120);
                // Fail faster when there are more mirrors to try.
                var urlCount = _vm.SelectedChannel?.Urls.Count ?? 1;
                var hasMoreMirrors = urlCount > 1 && _failoverAttemptsForCurrentPlay < (urlCount - 1);
                var timeoutSec = hasMoreMirrors ? Math.Min(configuredTimeout, 8) : configuredTimeout;
                if ((now - _playAttemptStartedUtc) > TimeSpan.FromSeconds(timeoutSec))
                {
                    _playAttemptStartedUtc = DateTimeOffset.MinValue;
                    var host = TryGetHost(_vm.CurrentUrl);
                    var detail = string.IsNullOrWhiteSpace(host)
                        ? $"Connection timed out after {timeoutSec}s."
                        : $"Connection timed out after {timeoutSec}s (host: {host}).";
                    _lastPlaybackFailureDetail = detail;
                    SetLastError(detail);
                    _vm.PlayerStatusText = $"{detail} Retrying...";
                    LogUi($"Playback watchdog timeout: {_vm.SelectedChannel.Name} | {detail}");
                    try { _mediaPlayer?.Stop(); } catch { }
                    TryAutoFailover("timeout");
                }
            }
        }
        catch { }
    }

    private void UpdateStreamInfo()
    {
        if (_mediaPlayer == null)
        {
            StreamInfoText.Text = "Stream: —";
            return;
        }

        try
        {
            uint w = 0, h = 0;
            try { _mediaPlayer.Size(0, ref w, ref h); } catch { }
            var fps = 0f;
            try { fps = _mediaPlayer.Fps; } catch { }
            var hasVideo = w > 0 && h > 0;

            string size = hasVideo ? $"{w}x{h}" : "—";
            string fpsText = fps > 0 ? $"{fps:0.#} fps" : "";
            var parts = new List<string> { $"Video: {size}" };
            if (!string.IsNullOrWhiteSpace(fpsText)) parts.Add(fpsText);
            parts.Add($"Player: {_mediaPlayer.State}");
            StreamInfoText.Text = "Stream: " + string.Join("  |  ", parts);
        }
        catch
        {
            StreamInfoText.Text = "Stream: —";
        }
    }

    private void Play_Click(object sender, RoutedEventArgs e)
    {
        // Resume quickly if paused (don't reopen stream).
        if (_mediaPlayer != null && _mediaPlayer.Media != null &&
            string.Equals(_currentPlaybackState, "PAUSED", StringComparison.OrdinalIgnoreCase))
        {
            try
            {
                _mediaPlayer.SetPause(false);
                _userInitiatedStop = false;
                SetPlaybackState("PLAYING");
                _vm.PlayerStatusText = "Playing.";
                UpdatePlaybackSummary("State: Playing");
                return;
            }
            catch { /* fall back to full restart */ }
        }

        _autoSkipChannelCount = 0;
        _failoverAttemptsForCurrentPlay = 0;
        _reconnectAttempts = 0;
        PlayCurrentMirror(userInitiated: true);
    }
    private void Pause_Click(object sender, RoutedEventArgs e)
    {
        if (_mediaPlayer == null) return;
        var wasPlaying = _mediaPlayer.IsPlaying;
        _mediaPlayer.Pause();
        if (wasPlaying)
        {
            SetPlaybackState("PAUSED");
            _vm.PlayerStatusText = "Paused.";
            UpdatePlaybackSummary("State: Paused");
        }
        else
        {
            SetPlaybackState("PLAYING");
            _vm.PlayerStatusText = "Playing.";
            UpdatePlaybackSummary("State: Playing");
        }
    }
    private void Stop_Click(object sender, RoutedEventArgs e)
    {
        _userInitiatedStop = true;
        _playAttemptStartedUtc = DateTimeOffset.MinValue;
        _mediaPlayer?.Stop();
        _vm.ClearPlayingChannel();
        _vm.PlayerStatusText = "Stopped.";
        _vm.NowPlayingText = "No channel playing.";
        SetPlaybackState("STOPPED");
        UpdatePlaybackSummary("State: Stopped");
        ClearTrackCombos();
    }

    private void ClearTrackCombos()
    {
        _isRefreshingTracks = true;
        try
        {
            if (AudioTrackCombo != null) { AudioTrackCombo.Items.Clear(); }
            if (SubtitleTrackCombo != null) { SubtitleTrackCombo.Items.Clear(); }
        }
        finally { _isRefreshingTracks = false; }
    }

    private void NextMirror_Click(object sender, RoutedEventArgs e)
    {
        if (_vm.SelectedChannel == null || _vm.SelectedChannel.Urls.Count == 0) return;
        var now = DateTime.UtcNow;
        if ((now - _lastChannelNavUtc).TotalMilliseconds < 250) return;
        _lastChannelNavUtc = now;
        _currentMirrorIndex = (_currentMirrorIndex + 1) % _vm.SelectedChannel.Urls.Count;
        _failoverAttemptsForCurrentPlay = 0;
        _reconnectAttempts = 0;
        PlayCurrentMirror(userInitiated: true);
    }

    private void PrevChannel_Click(object sender, RoutedEventArgs e) => SelectRelativeChannel(-1);
    private void NextChannel_Click(object sender, RoutedEventArgs e) => SelectRelativeChannel(1);

    private DateTime _lastChannelNavUtc = DateTime.MinValue;

    private void SelectRelativeChannel(int delta)
    {
        // Throttle rapid navigation to prevent UI hang when spamming Prev/Next.
        var now = DateTime.UtcNow;
        if ((now - _lastChannelNavUtc).TotalMilliseconds < 120) return;
        _lastChannelNavUtc = now;

        _autoSkipChannelCount = 0;
        if (_vm.FilteredChannels.Count == 0)
        {
            _vm.StatusText = "No channels in the current list.";
            return;
        }

        var idx = _vm.SelectedChannel == null ? -1 : _vm.FilteredChannels.IndexOf(_vm.SelectedChannel);
        if (idx < 0)
        {
            idx = delta > 0 ? 0 : _vm.FilteredChannels.Count - 1;
        }
        else
        {
            idx += delta;
            if (idx < 0) idx = _vm.FilteredChannels.Count - 1;
            if (idx >= _vm.FilteredChannels.Count) idx = 0;
        }

        _vm.SelectedChannel = _vm.FilteredChannels[idx];
        ScrollSelectedChannelIntoView();
        LogUi($"Channel navigation: {(_vm.SelectedChannel?.Name ?? "(none)")} ({idx + 1}/{_vm.FilteredChannels.Count})");
    }

    private void NextHealthyChannel_Click(object sender, RoutedEventArgs e) => SelectNextHealthyChannel(manual: true);

    private void SelectNextHealthyChannel(bool manual)
    {
        if (_vm.FilteredChannels.Count == 0)
        {
            _vm.StatusText = "No channels in the current list.";
            return;
        }
        if (manual) _autoSkipChannelCount = 0;

        var currentIdx = _vm.SelectedChannel == null ? -1 : _vm.FilteredChannels.IndexOf(_vm.SelectedChannel);
        var start = currentIdx >= 0 ? currentIdx : -1;
        for (int step = 1; step <= _vm.FilteredChannels.Count; step++)
        {
            var idx = ((start + step) % _vm.FilteredChannels.Count + _vm.FilteredChannels.Count) % _vm.FilteredChannels.Count;
            var candidate = _vm.FilteredChannels[idx];
            if (candidate == _vm.SelectedChannel) continue;
            if (candidate.HasLastError) continue;

            _vm.SelectedChannel = candidate;
            ScrollSelectedChannelIntoView();
            _vm.StatusText = $"Switched to healthy channel: {candidate.Name}";
            LogUi($"Next healthy channel: {candidate.Name} ({idx + 1}/{_vm.FilteredChannels.Count})");
            return;
        }

        _vm.StatusText = "No healthy channel found in the current list.";
    }

    private void Favorite_Click(object sender, RoutedEventArgs e)
    {
        if (_vm.SelectedChannel == null) return;
        var fav = _vm.ToggleFavorite(_vm.SelectedChannel);
        _vm.StatusText = fav ? "Added to favorites." : "Removed from favorites.";
        PersistState();
    }

    private void FilterAll_Click(object sender, RoutedEventArgs e) { _vm.FilterMode = "All"; PersistState(); }
    private void FilterFavorites_Click(object sender, RoutedEventArgs e) { _vm.FilterMode = "Favorites"; PersistState(); }
    private void FilterRecent_Click(object sender, RoutedEventArgs e) { _vm.FilterMode = "Recent"; PersistState(); }
    private void FilterErrors_Click(object sender, RoutedEventArgs e) { _vm.FilterMode = "Errors"; PersistState(); }

    private void ClearChannelErrors_Click(object sender, RoutedEventArgs e)
    {
        _vm.ClearAllChannelErrors();
        _vm.StatusText = "Channel error markers cleared.";
        LogUi("Channel error markers cleared by user.");
    }

    private void ClearFilteredErrors_Click(object sender, RoutedEventArgs e)
    {
        _vm.ClearErrorsForFilteredChannels();
        _vm.StatusText = "Cleared errors for currently filtered channels.";
        LogUi("Filtered channel error markers cleared by user.");
    }

    private void ClearRecent_Click(object sender, RoutedEventArgs e)
    {
        _vm.ClearRecent();
        PersistState();
        _vm.StatusText = "Recent history cleared.";
        LogUi("Recent history cleared by user.");
    }

    private void ClearFavorites_Click(object sender, RoutedEventArgs e)
    {
        _vm.ClearFavorites();
        PersistState();
        _vm.StatusText = "Favorites cleared.";
        LogUi("Favorites cleared by user.");
    }

    private async void LoadLastBackup_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            CancelPlaylistLoad();
            _vm.StatusText = "Loading last playlist backup...";
            var result = await _playlistService.LoadLastBackupAsync();
            _currentSourceMode = "backup";
            _currentCustomSource = _playlistService.LastSuccessfulBackupPath;
            _vm.LoadChannels(result.Channels);
            _vm.ResetFiltersToAll();
            _lastPlaylistLoadedAt = DateTimeOffset.Now;
            _lastPlaylistSourceLabel = "Last backup";
            _vm.PlaylistStatusText = $"Playlist: Last backup • loaded {_lastPlaylistLoadedAt.Value:HH:mm:ss} • {result.Channels.Count} channels";
            _vm.StatusText = result.Channels.Count == 0
                ? "Backup loaded but no channels were found."
                : $"Loaded last backup ({result.Channels.Count} channels).";
            LogUi($"Loaded last backup: {result.Channels.Count} channels");
            PersistState();
            ApplyPlaylistEpgHint(result);
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not load last backup: " + ex.Message;
            _vm.PlaylistStatusText = "Playlist: backup load failed.";
            LogUi("Last backup load failed: " + ex.Message);
        }
    }

    private async Task<bool> TryLoadLastBackupAfterFailureAsync(string context, Exception originalEx)
    {
        try
        {
            var result = await _playlistService.LoadLastBackupAsync();
            if (result.Channels.Count == 0) return false;

            _currentSourceMode = "backup";
            _currentCustomSource = _playlistService.LastSuccessfulBackupPath;
            _vm.LoadChannels(result.Channels);
            _vm.ResetFiltersToAll();
            _lastPlaylistLoadedAt = DateTimeOffset.Now;
            _lastPlaylistSourceLabel = "Last backup (auto-fallback)";
            _vm.PlaylistStatusText = $"Playlist: Last backup (auto-fallback) • loaded {_lastPlaylistLoadedAt.Value:HH:mm:ss} • {result.Channels.Count} channels";
            _vm.StatusText = $"Load failed ({ClassifyError(originalEx.Message, originalEx)}). Loaded last backup instead ({result.Channels.Count} channels).";
            LogUi($"Auto-fallback to last backup after {context} load failure: [{ClassifyError(originalEx.Message, originalEx)}] {originalEx.Message}");
            PersistState();
            ApplyPlaylistEpgHint(result);
            return true;
        }
        catch (Exception backupEx)
        {
            LogUi($"Last backup auto-fallback unavailable after {context} failure: {backupEx.Message}");
            return false;
        }
    }

    private void CopyFailedChannels_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var failed = _vm.AllChannels.Where(c => c.HasLastError).ToList();
            if (failed.Count == 0)
            {
                _vm.StatusText = "No failed channels to copy.";
                return;
            }

            var lines = new List<string>
            {
                $"# 4KingsTV failed channels ({failed.Count})",
                ""
            };
            foreach (var ch in failed.Take(2000))
            {
                lines.Add($"{ch.Name} | {ch.Group} | {ch.PrimaryUrl} | ERROR: {ch.LastError}");
            }
            Clipboard.SetText(string.Join(Environment.NewLine, lines));
            _vm.StatusText = $"Copied {failed.Count} failed channel(s) to clipboard.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not copy failed channels: " + ex.Message;
        }
    }

    private void CopyFilteredChannels_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            if (_vm.FilteredChannels.Count == 0)
            {
                _vm.StatusText = "No filtered channels to copy.";
                return;
            }

            var lines = new List<string>
            {
                $"# 4KingsTV filtered channels ({_vm.FilteredChannels.Count})",
                $"# Filter: {_vm.ActiveFilterSummaryText}",
                ""
            };
            foreach (var ch in _vm.FilteredChannels.Take(2000))
            {
                var err = ch.HasLastError ? $" | ERROR: {ch.LastErrorShort}" : "";
                lines.Add($"{ch.Name} | {ch.Group} | {ch.PrimaryUrl}{err}");
            }
            Clipboard.SetText(string.Join(Environment.NewLine, lines));
            _vm.StatusText = $"Copied {_vm.FilteredChannels.Count} filtered channel(s) to clipboard.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not copy filtered channels: " + ex.Message;
        }
    }

    private void CopyEpgDebug_Click(object sender, RoutedEventArgs e)
    {
        if (_vm.SelectedChannel == null)
        {
            _vm.StatusText = "No channel selected.";
            return;
        }
        try
        {
            var ch = _vm.SelectedChannel;
            var dbg = _epgService.GetMatchDebug(ch);
            var lines = new List<string>
            {
                $"Channel: {ch.Name}",
                $"TvgId: {ch.TvgId}",
                $"EPG match: {dbg}",
                $"EPG loaded: {_epgService.IsLoaded}",
                $"EPG channels: {_epgService.ChannelCount}",
                $"EPG loaded at (UTC): {(_epgService.LoadedAt == default ? "never" : _epgService.LoadedAt.ToString("O"))}",
                $"EPG next auto-refresh (UTC): {(_epgNextAutoRefreshUtc == DateTimeOffset.MinValue ? "—" : _epgNextAutoRefreshUtc.ToString("O"))}",
                $"EPG auto-refresh backoff (min): {_epgAutoRefreshBackoff.TotalMinutes:0}",
                $"Now: {_vm.EpgNowText}",
                $"Next: {_vm.EpgNextText}"
            };
            Clipboard.SetText(string.Join(Environment.NewLine, lines));
            _vm.StatusText = "EPG debug copied to clipboard.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not copy EPG debug: " + ex.Message;
        }
    }

    private void ExportFilteredM3u_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            if (_vm.FilteredChannels.Count == 0)
            {
                _vm.StatusText = "No filtered channels to export.";
                return;
            }

            var dlg = new Microsoft.Win32.SaveFileDialog
            {
                Title = "Export filtered channels as M3U",
                Filter = "M3U Playlist (*.m3u)|*.m3u|All files (*.*)|*.*",
                FileName = "4kings-filtered.m3u"
            };
            if (dlg.ShowDialog(this) != true) return;

            var sb = new System.Text.StringBuilder();
            sb.AppendLine("#EXTM3U");
            foreach (var ch in _vm.FilteredChannels)
            {
                var logo = string.IsNullOrWhiteSpace(ch.LogoUrl) ? "" : $" tvg-logo=\"{EscapeM3uAttr(ch.LogoUrl)}\"";
                var group = string.IsNullOrWhiteSpace(ch.Group) ? "" : $" group-title=\"{EscapeM3uAttr(ch.Group)}\"";
                var tvgId = string.IsNullOrWhiteSpace(ch.TvgId) ? "" : $" tvg-id=\"{EscapeM3uAttr(ch.TvgId)}\"";
                sb.AppendLine($"#EXTINF:-1{tvgId}{logo}{group},{ch.Name}");
                sb.AppendLine(ch.PrimaryUrl ?? "");
            }

            File.WriteAllText(dlg.FileName, sb.ToString(), new System.Text.UTF8Encoding(encoderShouldEmitUTF8Identifier: false));
            _vm.StatusText = $"Exported {_vm.FilteredChannels.Count} channel(s) to M3U.";
            LogUi($"Exported filtered channels M3U: {dlg.FileName} ({_vm.FilteredChannels.Count})");
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not export M3U: " + ex.Message;
        }
    }

    private static string EscapeM3uAttr(string value)
    {
        return (value ?? "").Replace("\"", "'");
    }

    private void GroupCombo_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing) return;
        PersistState();
    }

    private void Mute_Click(object sender, RoutedEventArgs e)
    {
        if (_mediaPlayer == null) return;
        _mediaPlayer.Mute = !_mediaPlayer.Mute;
        _vm.PlayerStatusText = _mediaPlayer.Mute ? "Muted." : "Unmuted.";
        UpdatePlaybackSummary();
        PersistState();
    }

    private void VolumeSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (VolumeValueText != null)
            VolumeValueText.Text = $"{(int)e.NewValue}%";

        if (_mediaPlayer == null) return;
        _mediaPlayer.Volume = (int)e.NewValue;
        if (!_isInitializing)
        {
            UpdatePlaybackSummary();
            PersistState();
        }
    }

    private void AdjustVolume(int delta)
    {
        var next = Math.Clamp((int)VolumeSlider.Value + delta, 0, 100);
        VolumeSlider.Value = next;
        _vm.PlayerStatusText = _mediaPlayer?.Mute == true ? $"Volume: {next}% (muted)" : $"Volume: {next}%";
    }

    private CancellationTokenSource BeginPlaylistLoadCts()
    {
        var previous = _playlistLoadCts;
        _playlistLoadCts = new CancellationTokenSource();
        try { previous?.Cancel(); } catch { }
        // Don't dispose previous CTS here: in-flight async operations may still observe its token.
        return _playlistLoadCts;
    }

    private void CancelPlaylistLoad()
    {
        try { _playlistLoadCts?.Cancel(); } catch { }
    }

    private void SetPlaylistLoadingUi(bool loading)
    {
        _isPlaylistLoading = loading;
        if (ReloadButton != null)
            ReloadButton.Content = loading ? "Cancel load" : "Reload";
    }

    private async void Reload_Click(object sender, RoutedEventArgs e)
    {
        if (_isPlaylistLoading)
        {
            CancelPlaylistLoad();
            _vm.StatusText = "Canceling playlist load...";
            return;
        }

        try
        {
            if (_currentSourceMode == "custom" && !string.IsNullOrWhiteSpace(_currentCustomSource))
                await LoadCustomSourceAsync(_currentCustomSource, selectLastChannel: false);
            else
                await LoadSelectedPackAsync();
        }
        catch (OperationCanceledException)
        {
            _vm.StatusText = "Playlist load canceled.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Reload failed: " + ex.Message;
        }
    }

    private void SettingChanged(object sender, RoutedEventArgs e)
    {
        if (_isInitializing) return;
        try
        {
            ApplySettingsFromUi();
            PersistState();
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Settings error: " + ex.Message;
            LogUi($"SettingChanged error: {ex}");
        }
    }

    private void SettingBox_LostFocus(object sender, RoutedEventArgs e)
    {
        if (_isInitializing) return;
        try
        {
            ApplySettingsFromUi();
            NormalizeSettingsUi();
            PersistState();
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Settings error: " + ex.Message;
            LogUi($"SettingBox_LostFocus error: {ex}");
        }
    }

    private void ApplyStateToUi()
    {
        var prevInit = _isInitializing;
        _isInitializing = true;
        try
        {
            _vm.FavoriteKeys.Clear();
            _vm.FavoriteKeys.UnionWith(_state.FavoriteKeys ?? new List<string>());
            _vm.RecentKeys.Clear();
            _vm.RecentKeys.AddRange((_state.RecentKeys ?? new List<string>()).Where(k => !string.IsNullOrWhiteSpace(k)).Distinct(StringComparer.OrdinalIgnoreCase).Take(40));
            _vm.FilterMode = _state.FilterMode is "Favorites" or "Recent" ? _state.FilterMode : "All";
            _vm.SortMode = _state.SortMode is "Name" or "GroupName" or "HealthyFirst" ? _state.SortMode : "Default";
            _vm.HideFailedChannels = _state.HideFailedChannels;
            _radioMode = _state.RadioMode;
            _vm.CustomPlaylists.Clear();
            foreach (var item in _state.CustomPlaylists ?? new List<SavedPlaylistSource>())
            {
                if (!string.IsNullOrWhiteSpace(item.Source))
                    _vm.CustomPlaylists.Add(new SavedPlaylistSource { Name = item.Name?.Trim() ?? "", Source = item.Source.Trim() });
            }

            AutoPlayLastCheck.IsChecked = _state.AutoPlayLastChannelOnStartup;
            AutoFailoverCheck.IsChecked = _state.AutoFailoverEnabled;
            AutoSkipFailedChannelCheck.IsChecked = _state.AutoSkipFailedChannel;
            AlwaysOnTopCheck.IsChecked = _state.AlwaysOnTop;
            NetworkCachingBox.Text = Math.Clamp(_state.NetworkCachingMs <= 0 ? 3000 : _state.NetworkCachingMs, 250, 10000).ToString();
            FailoverDelayBox.Text = Math.Clamp(_state.FailoverDelayMs <= 0 ? 350 : _state.FailoverDelayMs, 100, 10000).ToString();
            LoadTimeoutBox.Text = Math.Clamp(_state.LoadTimeoutSeconds <= 0 ? 25 : _state.LoadTimeoutSeconds, 5, 120).ToString();
            MaxReconnectAttemptsBox.Text = Math.Clamp(_state.MaxReconnectAttempts < 0 ? 3 : _state.MaxReconnectAttempts, 0, 10).ToString();
            UserAgentBox.Text = string.IsNullOrWhiteSpace(_state.UserAgent) ? "4KingsTV-WPF/0.61" : _state.UserAgent;
            EpgUrlsBox.Text = string.Join(Environment.NewLine, GetEffectiveEpgUrls(_state));

            Topmost = _state.AlwaysOnTop;
            _isCompact = _state.CompactMode;
            ApplyLayoutMode();
            _playlistService.Configure(_state.LoadTimeoutSeconds, _state.UserAgent);

            _vm.CustomSourceInput = string.IsNullOrWhiteSpace(_state.LastCustomPlaylistSource)
                ? "https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u"
                : _state.LastCustomPlaylistSource;
            _currentCustomSource = _state.LastCustomPlaylistSource ?? "";
            CustomSourceBox.Text = _vm.CustomSourceInput;
            CustomNameBox.Text = "";
        }
        finally
        {
            _isInitializing = prevInit;
        }
    }

    private void ApplySettingsFromUi()
    {
        _state.AutoPlayLastChannelOnStartup = AutoPlayLastCheck.IsChecked == true;
        _state.AutoFailoverEnabled = AutoFailoverCheck.IsChecked == true;
        _state.AutoSkipFailedChannel = AutoSkipFailedChannelCheck.IsChecked == true;
        _state.AlwaysOnTop = AlwaysOnTopCheck.IsChecked == true;
        _state.CompactMode = _isCompact;

        if (int.TryParse((NetworkCachingBox.Text ?? "").Trim(), out var ms))
            _state.NetworkCachingMs = Math.Clamp(ms, 250, 10000);
        else
            _state.NetworkCachingMs = 3000;

        if (int.TryParse((FailoverDelayBox.Text ?? "").Trim(), out var fd))
            _state.FailoverDelayMs = Math.Clamp(fd, 100, 10000);
        else
            _state.FailoverDelayMs = 350;

        if (int.TryParse((LoadTimeoutBox.Text ?? "").Trim(), out var lt))
            _state.LoadTimeoutSeconds = Math.Clamp(lt, 5, 120);
        else
            _state.LoadTimeoutSeconds = 25;

        if (int.TryParse((MaxReconnectAttemptsBox.Text ?? "").Trim(), out var mr))
            _state.MaxReconnectAttempts = Math.Clamp(mr, 0, 10);
        else
            _state.MaxReconnectAttempts = 3;

        var ua = (UserAgentBox.Text ?? "").Trim();
        _state.UserAgent = string.IsNullOrWhiteSpace(ua) ? "4KingsTV-WPF/0.61" : ua;

        var epgUrls = ParseEpgUrls(EpgUrlsBox.Text);
        if (epgUrls.Count == 0)
            epgUrls = GetDefaultEpgUrls();
        _state.EpgUrls = epgUrls;
        _state.EpgUrl = epgUrls.FirstOrDefault() ?? "https://4kings6114.github.io/IPTV/epg/guide.xml.gz";

        _playlistService.Configure(_state.LoadTimeoutSeconds, _state.UserAgent);
    }

    private void NormalizeSettingsUi()
    {
        NetworkCachingBox.Text = Math.Clamp(_state.NetworkCachingMs, 250, 10000).ToString();
        FailoverDelayBox.Text = Math.Clamp(_state.FailoverDelayMs, 100, 10000).ToString();
        LoadTimeoutBox.Text = Math.Clamp(_state.LoadTimeoutSeconds, 5, 120).ToString();
        MaxReconnectAttemptsBox.Text = Math.Clamp(_state.MaxReconnectAttempts < 0 ? 3 : _state.MaxReconnectAttempts, 0, 10).ToString();
        UserAgentBox.Text = string.IsNullOrWhiteSpace(_state.UserAgent) ? "4KingsTV-WPF/0.61" : _state.UserAgent;
        EpgUrlsBox.Text = string.Join(Environment.NewLine, GetEffectiveEpgUrls(_state));
    }

    private void OpenSettingsFolder_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var dir = IOPath.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF");
            Directory.CreateDirectory(dir);
            Process.Start(new ProcessStartInfo { FileName = dir, UseShellExecute = true });
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not open settings folder: " + ex.Message;
        }
    }

    private void ClearCache_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var dir = _playlistService.GetCacheDirectory();
            if (Directory.Exists(dir))
            {
                foreach (var f in Directory.GetFiles(dir, "*.m3u"))
                    File.Delete(f);
            }
            _vm.StatusText = "Playlist cache cleared.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not clear cache: " + ex.Message;
        }
    }

    private void ExportSettings_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            ApplySettingsFromUi();
            PersistState();

            var dlg = new Microsoft.Win32.SaveFileDialog
            {
                Title = "Export 4Kings TV settings",
                Filter = "JSON files (*.json)|*.json|All files (*.*)|*.*",
                FileName = "4kings-tv-wpf-settings.json",
                OverwritePrompt = true
            };
            if (dlg.ShowDialog(this) != true) return;

            var json = JsonSerializer.Serialize(_state, new JsonSerializerOptions { WriteIndented = true });
            File.WriteAllText(dlg.FileName, json);
            _vm.StatusText = "Settings exported.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not export settings: " + ex.Message;
        }
    }

    private async void ImportSettings_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var dlg = new Microsoft.Win32.OpenFileDialog
            {
                Title = "Import 4Kings TV settings",
                Filter = "JSON files (*.json)|*.json|All files (*.*)|*.*",
                CheckFileExists = true
            };
            if (dlg.ShowDialog(this) != true) return;

            var json = File.ReadAllText(dlg.FileName);
            var imported = JsonSerializer.Deserialize<AppState>(json);
            if (imported == null)
            {
                _vm.StatusText = "Import failed: invalid settings file.";
                return;
            }

            _state = imported;
            ApplyStateToUi();
            PersistState();
            _vm.StatusText = "Settings imported. Reloading playlist...";

            // Reload source according to imported state.
            if (string.Equals(_state.LastPackId, "custom", StringComparison.OrdinalIgnoreCase)
                && !string.IsNullOrWhiteSpace(_state.LastCustomPlaylistSource))
            {
                _currentSourceMode = "custom";
                _currentCustomSource = _state.LastCustomPlaylistSource!;
                _pendingSelectChannelKey = _state.LastChannelKey;
                _pendingAutoPlayOnStartup = false;
                await LoadCustomSourceAsync(_currentCustomSource, selectLastChannel: true);
            }
            else
            {
                _currentSourceMode = "pack";
                _vm.SelectedPack = _vm.Packs.FirstOrDefault(p => p.Id == _state.LastPackId) ?? _vm.Packs.FirstOrDefault();
                _pendingSelectChannelKey = _state.LastChannelKey;
                _pendingAutoPlayOnStartup = false;
                if (_vm.SelectedPack != null)
                    await LoadSelectedPackAsync(restoreState: true);
            }

            _ = RefreshEpgAsync(silent: true);
            _vm.StatusText = "Settings imported.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not import settings: " + ex.Message;
        }
    }

    private async void LoadCustomSource_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var source = (CustomSourceBox.Text ?? "").Trim();
            if (string.IsNullOrWhiteSpace(source))
            {
                _vm.StatusText = "Enter a playlist URL or local file path first.";
                return;
            }
            _pendingSelectChannelKey = null;
            _pendingAutoPlayOnStartup = false;
            await LoadCustomSourceAsync(source, selectLastChannel: false);
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not load source: " + ex.Message;
            LogUi($"LoadCustomSource_Click error: {ex}");
        }
    }

    private async void TestSource_Click(object sender, RoutedEventArgs e)
    {
        var source = NormalizePlaylistSourceInput(CustomSourceBox.Text);
        if (string.IsNullOrWhiteSpace(source))
        {
            _vm.StatusText = "Enter a playlist URL or local file path first.";
            return;
        }

        CustomSourceBox.Text = source;
        _vm.CustomSourceInput = source;

        try
        {
            _vm.StatusText = "Testing playlist source...";
            LogUi($"Playlist source test started: {source}");

            M3uParseResult parsed;
            string details;

            if (Uri.TryCreate(source, UriKind.Absolute, out var maybeFileUri) && maybeFileUri.IsFile)
            {
                var localPath = maybeFileUri.LocalPath;
                if (!File.Exists(localPath))
                {
                    _vm.StatusText = "Playlist file not found: " + localPath;
                    return;
                }
                var text = await File.ReadAllTextAsync(localPath);
                parsed = M3uParser.ParseWithMetadata(text);
                details = $"local file ({new FileInfo(localPath).Length / 1024.0:0.#} KB)";
            }
            else if (File.Exists(source))
            {
                var text = await File.ReadAllTextAsync(source);
                parsed = M3uParser.ParseWithMetadata(text);
                details = $"local file ({new FileInfo(source).Length / 1024.0:0.#} KB)";
            }
            else
            {
                bool looksLikeUrl = Uri.TryCreate(source, UriKind.Absolute, out var uri) &&
                                    (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps);
                if (!looksLikeUrl)
                {
                    _vm.StatusText = "Invalid playlist source. Enter a valid http/https URL or an existing .m3u/.m3u8 file path.";
                    return;
                }

                using var http = new System.Net.Http.HttpClient
                {
                    Timeout = TimeSpan.FromSeconds(Math.Clamp(_state.LoadTimeoutSeconds <= 0 ? 25 : _state.LoadTimeoutSeconds, 5, 120))
                };
                var ua = string.IsNullOrWhiteSpace(_state.UserAgent) ? "4KingsTV-WPF/0.61" : _state.UserAgent;
                http.DefaultRequestHeaders.UserAgent.ParseAdd(ua);
                using var resp = await http.GetAsync(source);
                var status = (int)resp.StatusCode;
                var contentType = resp.Content.Headers.ContentType?.ToString() ?? "";
                var body = await resp.Content.ReadAsStringAsync();
                parsed = M3uParser.ParseWithMetadata(body);
                var statusNote = resp.IsSuccessStatusCode ? $"HTTP {status}" : $"HTTP {status} ({resp.ReasonPhrase})";
                details = $"{statusNote}{(string.IsNullOrWhiteSpace(contentType) ? "" : ", " + contentType)}, {body.Length / 1024.0:0.#} KB";
            }

            var channels = parsed.Channels;
            var groupCount = channels.Select(c => c.Group).Where(g => !string.IsNullOrWhiteSpace(g)).Distinct(StringComparer.OrdinalIgnoreCase).Count();
            var epgHint = (parsed.EpgUrls != null && parsed.EpgUrls.Count > 0) ? $" EPG hint: {string.Join(", ", parsed.EpgUrls.Take(2))}" : "";
            var preview = string.Join(" | ", channels.Take(3).Select(c => c.Name).Where(n => !string.IsNullOrWhiteSpace(n)));
            if (channels.Count > 0)
            {
                _vm.StatusText = $"Source OK: {channels.Count} channels detected ({groupCount} groups, {details})." +
                                 (string.IsNullOrWhiteSpace(preview) ? "" : $" Preview: {preview}") +
                                 epgHint +
                                 "  — use Load URL/path to apply.";
            }
            else
            {
                _vm.StatusText = $"Source reachable/readable but no M3U channels were detected ({details}). Check the URL/content.";
            }
            LogUi($"Playlist source test result: {channels.Count} channels, {groupCount} groups, {details}" +
                  (string.IsNullOrWhiteSpace(preview) ? "" : $" | preview: {preview}") +
                  (string.IsNullOrWhiteSpace(epgHint) ? "" : $" |{epgHint}"));
        }
        catch (TaskCanceledException)
        {
            _vm.StatusText = "Source test timed out. Check the URL/network and try again.";
            LogUi("Playlist source test timed out.");
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Source test failed: " + ex.Message;
            LogUi("Playlist source test failed: " + ex.Message);
        }
    }

    private async void OpenM3uFile_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var dlg = new Microsoft.Win32.OpenFileDialog
            {
                Title = "Open M3U playlist",
                Filter = "M3U playlists (*.m3u;*.m3u8)|*.m3u;*.m3u8|All files (*.*)|*.*",
                CheckFileExists = true
            };
            if (dlg.ShowDialog(this) != true) return;

            CustomSourceBox.Text = dlg.FileName;
            _vm.CustomSourceInput = dlg.FileName;
            _pendingSelectChannelKey = null;
            _pendingAutoPlayOnStartup = false;
            await LoadCustomSourceAsync(dlg.FileName, selectLastChannel: false);
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not open file: " + ex.Message;
        }
    }

    private void Retry_Click(object sender, RoutedEventArgs e)
    {
        if (_vm.SelectedChannel == null) return;
        _autoSkipChannelCount = 0;
        _failoverAttemptsForCurrentPlay = 0;
        _reconnectAttempts = 0;
        PlayCurrentMirror(userInitiated: true);
    }

    private void Reconnect_Click(object sender, RoutedEventArgs e)
    {
        if (_vm.SelectedChannel == null) return;
        _autoSkipChannelCount = 0;
        _failoverAttemptsForCurrentPlay = 0;
        _reconnectAttempts = 0;
        _vm.PlayerStatusText = "Reconnecting...";
        PlayCurrentMirror(userInitiated: true);
    }

    private void ChannelsList_MouseDoubleClick(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        var channel = GetChannelFromEventSource(e.OriginalSource) ?? _vm.SelectedChannel;
        if (channel == null) return;
        PlayChannelFromUi(channel);
    }

    private void ChannelsList_KeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == System.Windows.Input.Key.Enter)
        {
            PlayChannelFromUi(_vm.SelectedChannel);
            e.Handled = true;
        }
    }

    private static Channel? GetChannelFromEventSource(object? source)
    {
        var dep = source as DependencyObject;
        while (dep != null)
        {
            if (dep is FrameworkElement fe && fe.DataContext is Channel ch)
                return ch;
            dep = System.Windows.Media.VisualTreeHelper.GetParent(dep);
        }
        return null;
    }

    private void PlayChannelFromUi(Channel? channel)
    {
        if (channel == null) return;
        CancelPendingPlayDebounce();
        if (!ReferenceEquals(_vm.SelectedChannel, channel))
            _vm.SelectedChannel = channel; // triggers SelectionChanged which may queue debounce; we cancel below.

        CancelPendingPlayDebounce();
        _autoSkipChannelCount = 0;
        _currentMirrorIndex = 0;
        _failoverAttemptsForCurrentPlay = 0;
        _reconnectAttempts = 0;
        PlayCurrentMirror(userInitiated: true);
    }

    private static Channel? ChannelFromMenuSender(object sender)
    {
        if (sender is System.Windows.Controls.MenuItem mi)
        {
            if (mi.DataContext is Channel ch) return ch;
            if (mi.Parent is System.Windows.Controls.ContextMenu cm && cm.PlacementTarget is FrameworkElement fe && fe.DataContext is Channel ch2) return ch2;
        }
        if (sender is FrameworkElement fe2 && fe2.DataContext is Channel ch3) return ch3;
        return null;
    }

    private void ChannelMenu_Play_Click(object sender, RoutedEventArgs e)
    {
        var ch = ChannelFromMenuSender(sender);
        if (ch == null) return;
        _autoSkipChannelCount = 0;
        _vm.SelectedChannel = ch;
        _currentMirrorIndex = 0;
        _failoverAttemptsForCurrentPlay = 0;
        _reconnectAttempts = 0;
        PlayCurrentMirror(userInitiated: true);
    }

    private void ChannelMenu_ToggleFavorite_Click(object sender, RoutedEventArgs e)
    {
        var ch = ChannelFromMenuSender(sender);
        if (ch == null) return;
        _vm.ToggleFavorite(ch);
        PersistState();
        _vm.StatusText = ch.IsFavorite ? $"Added favorite: {ch.Name}" : $"Removed favorite: {ch.Name}";
    }

    private void ChannelMenu_CopyUrl_Click(object sender, RoutedEventArgs e)
    {
        var ch = ChannelFromMenuSender(sender);
        if (ch == null) return;
        var url = ch.PrimaryUrl ?? "";
        if (string.IsNullOrWhiteSpace(url))
        {
            _vm.StatusText = "No stream URL to copy for this channel.";
            return;
        }
        try
        {
            Clipboard.SetText(url);
            _vm.StatusText = "Channel URL copied to clipboard.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not copy URL: " + ex.Message;
        }
    }

    private void ChannelMenu_CopyDetails_Click(object sender, RoutedEventArgs e)
    {
        var ch = ChannelFromMenuSender(sender);
        if (ch == null) return;
        try
        {
            Clipboard.SetText(BuildChannelDetails(ch, ch.PrimaryUrl));
            _vm.StatusText = "Channel details copied to clipboard.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not copy details: " + ex.Message;
        }
    }

    private void ChannelMenu_OpenInVlc_Click(object sender, RoutedEventArgs e)
    {
        var ch = ChannelFromMenuSender(sender);
        if (ch == null) return;
        OpenInVlc(ch.PrimaryUrl);
    }

    private void ChannelMenu_ClearError_Click(object sender, RoutedEventArgs e)
    {
        var ch = ChannelFromMenuSender(sender);
        if (ch == null) return;
        _vm.ClearChannelError(ch.Key);
        _vm.StatusText = $"Cleared error for: {ch.Name}";
        LogUi($"Channel error cleared by user: {ch.Name}");
    }

    private void SaveCustomPlaylist_Click(object sender, RoutedEventArgs e)
    {
        var source = (CustomSourceBox.Text ?? "").Trim();
        var name = (CustomNameBox.Text ?? "").Trim();
        if (string.IsNullOrWhiteSpace(source))
        {
            _vm.StatusText = "Enter a custom playlist source first.";
            return;
        }
        if (string.IsNullOrWhiteSpace(name))
        {
            // Default name from URL/file
            try
            {
                if (Uri.TryCreate(source, UriKind.Absolute, out var uri) && !string.IsNullOrWhiteSpace(uri.Host))
                    name = uri.Host;
                else
                    name = System.IO.Path.GetFileNameWithoutExtension(source);
            }
            catch { }
            if (string.IsNullOrWhiteSpace(name)) name = "Custom playlist";
            CustomNameBox.Text = name;
        }

        var selected = CustomPlaylistsList.SelectedItem as SavedPlaylistSource;
        if (selected != null)
        {
            var conflict = _vm.CustomPlaylists.FirstOrDefault(x =>
                !ReferenceEquals(x, selected) && string.Equals(x.Name, name, StringComparison.OrdinalIgnoreCase));
            if (conflict != null)
            {
                _vm.StatusText = "Another saved playlist already uses this name.";
                return;
            }

            selected.Name = name;
            selected.Source = source;
            _vm.StatusText = $"Updated saved playlist: {name}";
        }
        else
        {
            var existing = _vm.CustomPlaylists.FirstOrDefault(x =>
                string.Equals(x.Name, name, StringComparison.OrdinalIgnoreCase) ||
                string.Equals(x.Source, source, StringComparison.OrdinalIgnoreCase));

            if (existing != null)
            {
                existing.Name = name;
                existing.Source = source;
                _vm.StatusText = $"Updated saved playlist: {name}";
            }
            else
            {
                _vm.CustomPlaylists.Add(new SavedPlaylistSource { Name = name, Source = source });
                _vm.StatusText = $"Saved playlist: {name}";
            }
        }

        _currentCustomSource = source;
        PersistState();
    }

    private void DeleteCustomPlaylist_Click(object sender, RoutedEventArgs e)
    {
        var selected = CustomPlaylistsList.SelectedItem as SavedPlaylistSource;
        if (selected == null)
        {
            // try by name box
            var name = (CustomNameBox.Text ?? "").Trim();
            if (!string.IsNullOrWhiteSpace(name))
                selected = _vm.CustomPlaylists.FirstOrDefault(x => string.Equals(x.Name, name, StringComparison.OrdinalIgnoreCase));
        }
        if (selected == null)
        {
            _vm.StatusText = "Select a saved custom playlist to delete.";
            return;
        }

        _vm.CustomPlaylists.Remove(selected);
        _vm.StatusText = $"Deleted saved playlist: {selected.Name}";
        PersistState();
    }

    private async void PasteSource_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var text = Clipboard.GetText()?.Trim() ?? "";
            if (string.IsNullOrWhiteSpace(text))
            {
                _vm.StatusText = "Clipboard is empty.";
                return;
            }

            CustomSourceBox.Text = text;
            _vm.CustomSourceInput = text;
            _vm.StatusText = "Playlist source pasted from clipboard. Loading...";
            _pendingSelectChannelKey = null;
            _pendingAutoPlayOnStartup = false;
            await LoadCustomSourceAsync(text, selectLastChannel: false);
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not read clipboard: " + ex.Message;
        }
    }

    private void NewCustomPlaylist_Click(object sender, RoutedEventArgs e)
    {
        CustomPlaylistsList.SelectedItem = null;
        CustomSourceBox.Text = "";
        CustomNameBox.Text = "";
        _vm.CustomSourceInput = "";
        _vm.StatusText = "Custom playlist form cleared. You can save a new playlist.";
    }

    private async void CustomPlaylistsList_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing) return;
        try
        {
            if (CustomPlaylistsList.SelectedItem is not SavedPlaylistSource item) return;
            if (string.IsNullOrWhiteSpace(item.Source)) return;

            CustomSourceBox.Text = item.Source;
            CustomNameBox.Text = item.Name ?? "";
            _vm.CustomSourceInput = item.Source;

            _pendingSelectChannelKey = null;
            _pendingAutoPlayOnStartup = false;
            await LoadCustomSourceAsync(item.Source, selectLastChannel: false);
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not load custom playlist: " + ex.Message;
            LogUi($"CustomPlaylistsList_SelectionChanged error: {ex}");
        }
    }

    private void Window_DragOver(object sender, System.Windows.DragEventArgs e)
    {
        if (TryGetDroppedPlaylistPath(e, out _))
        {
            e.Effects = System.Windows.DragDropEffects.Copy;
            e.Handled = true;
        }
        else
        {
            e.Effects = System.Windows.DragDropEffects.None;
            e.Handled = true;
        }
    }

    private async void Window_Drop(object sender, System.Windows.DragEventArgs e)
    {
        try
        {
            if (!TryGetDroppedPlaylistPath(e, out var path))
                return;

            CustomSourceBox.Text = path;
            _vm.CustomSourceInput = path;
            _pendingSelectChannelKey = null;
            _pendingAutoPlayOnStartup = false;
            await LoadCustomSourceAsync(path, selectLastChannel: false);
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not load dropped playlist: " + ex.Message;
        }
    }

    private static bool TryGetDroppedPlaylistPath(System.Windows.DragEventArgs e, out string path)
    {
        path = "";
        if (e.Data == null) return false;

        if (e.Data.GetDataPresent(System.Windows.DataFormats.FileDrop))
        {
            if (e.Data.GetData(System.Windows.DataFormats.FileDrop) is string[] files && files.Length > 0)
            {
                var candidate = files.FirstOrDefault(f =>
                    !string.IsNullOrWhiteSpace(f) &&
                    (f.EndsWith(".m3u", StringComparison.OrdinalIgnoreCase) ||
                     f.EndsWith(".m3u8", StringComparison.OrdinalIgnoreCase)));

                candidate ??= files.FirstOrDefault(f => !string.IsNullOrWhiteSpace(f));
                if (!string.IsNullOrWhiteSpace(candidate) && System.IO.File.Exists(candidate))
                {
                    path = candidate;
                    return true;
                }
            }
        }

        // Also accept dropped URL/text.
        var text = (e.Data.GetData(System.Windows.DataFormats.UnicodeText)
                    ?? e.Data.GetData(System.Windows.DataFormats.Text)) as string;
        text = (text ?? "").Trim();
        if (Uri.TryCreate(text, UriKind.Absolute, out var uri) &&
            (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps))
        {
            path = text;
            return true;
        }

        return false;
    }

    private void CopyUrl_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var url = _vm.CurrentUrl;
            if (string.IsNullOrWhiteSpace(url)) url = _vm.SelectedChannel?.PrimaryUrl ?? "";
            if (string.IsNullOrWhiteSpace(url))
            {
                _vm.StatusText = "No stream URL to copy.";
                return;
            }
            Clipboard.SetText(url);
            _vm.StatusText = "Stream URL copied to clipboard.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not copy URL: " + ex.Message;
        }
    }

    private void CopyDetails_Click(object sender, RoutedEventArgs e)
    {
        if (_vm.SelectedChannel == null)
        {
            _vm.StatusText = "No channel selected.";
            return;
        }
        try
        {
            Clipboard.SetText(BuildChannelDetails(_vm.SelectedChannel, _vm.CurrentUrl));
            _vm.StatusText = "Channel details copied to clipboard.";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not copy details: " + ex.Message;
        }
    }

    private void OpenInVlc_Click(object sender, RoutedEventArgs e)
    {
        var url = _vm.CurrentUrl;
        if (string.IsNullOrWhiteSpace(url)) url = _vm.SelectedChannel?.PrimaryUrl ?? "";
        OpenInVlc(url);
    }

    private string BuildChannelDetails(Channel ch, string? currentUrl = null)
    {
        var lines = new List<string>
        {
            $"Name: {ch.Name}",
            $"Group: {ch.Group}",
            $"TvgId: {ch.TvgId}",
            $"Quality: {ch.Quality}",
            $"Logo: {ch.LogoUrl}",
            $"Primary URL: {ch.PrimaryUrl}",
        };
        if (!string.IsNullOrWhiteSpace(currentUrl)) lines.Add($"Current URL: {currentUrl}");
        if (ch.Urls.Count > 1)
        {
            lines.Add("Mirror URLs:");
            for (int i = 0; i < ch.Urls.Count; i++) lines.Add($"  [{i + 1}] {ch.Urls[i]}");
        }
        if (ch.HasLastError) lines.Add($"Last error: {ch.LastError}");
        try
        {
            var epgDbg = _epgService.GetMatchDebug(ch);
            lines.Add($"EPG match: {epgDbg}");
        }
        catch { }
        if (!string.IsNullOrWhiteSpace(ch.EpgNow)) lines.Add($"EPG now: {ch.EpgNow}");
        if (!string.IsNullOrWhiteSpace(ch.EpgNext)) lines.Add($"EPG next: {ch.EpgNext}");
        return string.Join(Environment.NewLine, lines);
    }

    private void OpenInVlc(string? url)
    {
        if (string.IsNullOrWhiteSpace(url))
        {
            _vm.StatusText = "No stream URL to open.";
            return;
        }

        try
        {
            try
            {
                Process.Start(new ProcessStartInfo { FileName = "vlc", Arguments = "\"" + url + "\"", UseShellExecute = true });
                _vm.StatusText = "Opened stream in VLC.";
                LogUi($"Opened in VLC: {url}");
                return;
            }
            catch { }

            var candidates = new[]
            {
                @"C:\Program Files\VideoLAN\VLC\vlc.exe",
                @"C:\Program Files (x86)\VideoLAN\VLC\vlc.exe"
            };
            foreach (var c in candidates)
            {
                if (File.Exists(c))
                {
                    Process.Start(new ProcessStartInfo { FileName = c, Arguments = "\"" + url + "\"", UseShellExecute = false });
                    _vm.StatusText = "Opened stream in VLC.";
                    LogUi($"Opened in VLC ({c}): {url}");
                    return;
                }
            }

            Process.Start(new ProcessStartInfo { FileName = url, UseShellExecute = true });
            _vm.StatusText = "Opened stream URL with default app (VLC not found in common locations).";
            LogUi($"Opened URL with default app (VLC not found): {url}");
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not open in VLC: " + ex.Message;
            LogUi($"Open in VLC failed: {ex.Message}");
        }
    }

    private void AspectRatioCombo_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing || _mediaPlayer == null) return;
        ApplyAspectRatioSelection();
    }

    private void RestoreAspectRatioSelection(string? mode)
    {
        if (AspectRatioCombo == null) return;
        var wanted = string.IsNullOrWhiteSpace(mode) ? "Default" : mode.Trim();
        foreach (var obj in AspectRatioCombo.Items)
        {
            if (obj is System.Windows.Controls.ComboBoxItem item &&
                string.Equals(item.Content?.ToString(), wanted, StringComparison.OrdinalIgnoreCase))
            {
                item.IsSelected = true;
                return;
            }
        }
        AspectRatioCombo.SelectedIndex = 0;
    }

    private void ApplyAspectRatioSelection()
    {
        if (_mediaPlayer == null) return;
        var mode = (AspectRatioCombo?.SelectedItem as System.Windows.Controls.ComboBoxItem)?.Content?.ToString() ?? "Default";
        try
        {
            if (string.Equals(mode, "Default", StringComparison.OrdinalIgnoreCase))
            {
                _mediaPlayer.AspectRatio = null;
                _mediaPlayer.Scale = 0;
            }
            else if (string.Equals(mode, "Fill", StringComparison.OrdinalIgnoreCase))
            {
                var w = Math.Max(1, (int)VideoView.ActualWidth);
                var h = Math.Max(1, (int)VideoView.ActualHeight);
                _mediaPlayer.AspectRatio = $"{w}:{h}";
                _mediaPlayer.Scale = 0;
            }
            else
            {
                _mediaPlayer.AspectRatio = mode;
                _mediaPlayer.Scale = 0;
            }
            if (!_isInitializing)
            {
                _vm.StatusText = $"Aspect ratio: {mode}";
                PersistState();
            }
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not set aspect ratio: " + ex.Message;
        }
    }

    private void PlaybackSpeedCombo_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing || _mediaPlayer == null) return;
        ApplyPlaybackSpeedSelection();
    }

    private void RestorePlaybackSpeedSelection(string? mode)
    {
        if (PlaybackSpeedCombo == null) return;
        var wanted = string.IsNullOrWhiteSpace(mode) ? "1x" : mode.Trim();
        foreach (var obj in PlaybackSpeedCombo.Items)
        {
            if (obj is System.Windows.Controls.ComboBoxItem item &&
                string.Equals(item.Content?.ToString(), wanted, StringComparison.OrdinalIgnoreCase))
            {
                item.IsSelected = true;
                return;
            }
        }
        // default 1x
        foreach (var obj in PlaybackSpeedCombo.Items)
        {
            if (obj is System.Windows.Controls.ComboBoxItem item && string.Equals(item.Content?.ToString(), "1x", StringComparison.OrdinalIgnoreCase))
            {
                item.IsSelected = true;
                return;
            }
        }
        PlaybackSpeedCombo.SelectedIndex = 0;
    }

    private void ApplyPlaybackSpeedSelection()
    {
        if (_mediaPlayer == null) return;
        var text = (PlaybackSpeedCombo?.SelectedItem as System.Windows.Controls.ComboBoxItem)?.Content?.ToString() ?? "1x";
        if (!TryParsePlaybackSpeed(text, out var rate)) rate = 1f;
        try
        {
            _mediaPlayer.SetRate(rate);
            if (!_isInitializing)
            {
                _vm.StatusText = $"Playback speed: {text}";
                PersistState();
            }
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not set playback speed: " + ex.Message;
        }
    }

    private static bool TryParsePlaybackSpeed(string text, out float rate)
    {
        rate = 1f;
        text = (text ?? "").Trim().ToLowerInvariant().Replace("x", "");
        return float.TryParse(text, System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out rate) && rate > 0;
    }

    private void ApplyCurrentPlaybackRate()
    {
        try
        {
            if (_mediaPlayer == null) return;
            var text = (PlaybackSpeedCombo?.SelectedItem as System.Windows.Controls.ComboBoxItem)?.Content?.ToString() ?? "1x";
            if (!TryParsePlaybackSpeed(text, out var rate)) rate = 1f;
            _mediaPlayer.SetRate(rate);
        }
        catch { }
    }

    private void Snapshot_Click(object sender, RoutedEventArgs e)
    {
        if (_mediaPlayer == null || _vm.SelectedChannel == null)
        {
            _vm.StatusText = "No playing channel to snapshot.";
            return;
        }

        try
        {
            var pictures = Environment.GetFolderPath(Environment.SpecialFolder.MyPictures);
            if (string.IsNullOrWhiteSpace(pictures)) pictures = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
            var dir = IOPath.Combine(pictures, "4KingsTV-WPF");
            Directory.CreateDirectory(dir);

            var safeName = SanitizeFileNamePart(_vm.SelectedChannel.Name);
            var file = IOPath.Combine(dir, $"{safeName}_{DateTime.Now:yyyyMMdd_HHmmss}.png");
            var ok = _mediaPlayer.TakeSnapshot(0, file, 0, 0);
            if (ok)
            {
                _vm.StatusText = $"Snapshot saved: {file}";
                LogUi($"Snapshot saved: {file}");
            }
            else
            {
                _vm.StatusText = "Snapshot failed (player not ready or no video).";
                LogUi("Snapshot failed.");
            }
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Snapshot failed: " + ex.Message;
            LogUi($"Snapshot failed: {ex.Message}");
        }
    }

    private static string SanitizeFileNamePart(string? name)
    {
        var s = string.IsNullOrWhiteSpace(name) ? "channel" : name.Trim();
        foreach (var c in IOPath.GetInvalidFileNameChars())
            s = s.Replace(c, '_');
        if (s.Length > 60) s = s.Substring(0, 60);
        return string.IsNullOrWhiteSpace(s) ? "channel" : s;
    }

    private void RefreshTracks_Click(object sender, RoutedEventArgs e)
    {
        RefreshTrackCombos();
        _vm.StatusText = "Tracks refreshed.";
    }

    private void RefreshTrackCombos()
    {
        if (_mediaPlayer == null) return;
        _isRefreshingTracks = true;
        try
        {
            RefreshAudioTracks();
            RefreshSubtitleTracks();
        }
        finally
        {
            _isRefreshingTracks = false;
        }
    }

    private void RefreshAudioTracks()
    {
        if (AudioTrackCombo == null || _mediaPlayer == null) return;
        AudioTrackCombo.Items.Clear();

        try
        {
            var tracks = _mediaPlayer.AudioTrackDescription;
            var current = _mediaPlayer.AudioTrack;
            if (tracks == null || tracks.Length == 0)
            {
                var item = new System.Windows.Controls.ComboBoxItem { Content = "Default", Tag = -1 };
                AudioTrackCombo.Items.Add(item);
                AudioTrackCombo.SelectedIndex = 0;
                return;
            }

            int selectedIndex = -1;
            for (int i = 0; i < tracks.Length; i++)
            {
                var t = tracks[i];
                var name = string.IsNullOrWhiteSpace(t.Name) ? $"Track {t.Id}" : t.Name;
                var item = new System.Windows.Controls.ComboBoxItem { Content = name, Tag = t.Id };
                AudioTrackCombo.Items.Add(item);
                if (t.Id == current) selectedIndex = i;
            }
            AudioTrackCombo.SelectedIndex = selectedIndex >= 0 ? selectedIndex : 0;
        }
        catch
        {
            AudioTrackCombo.Items.Clear();
            AudioTrackCombo.Items.Add(new System.Windows.Controls.ComboBoxItem { Content = "Default", Tag = -1 });
            AudioTrackCombo.SelectedIndex = 0;
        }
    }

    private void RefreshSubtitleTracks()
    {
        if (SubtitleTrackCombo == null || _mediaPlayer == null) return;
        SubtitleTrackCombo.Items.Clear();

        try
        {
            var tracks = _mediaPlayer.SpuDescription;
            var current = _mediaPlayer.Spu;
            bool hasOff = false;
            int selectedIndex = -1;

            if (tracks != null)
            {
                for (int i = 0; i < tracks.Length; i++)
                {
                    var t = tracks[i];
                    var name = string.IsNullOrWhiteSpace(t.Name) ? $"Track {t.Id}" : t.Name;
                    if (t.Id == -1 || name.Equals("Disable", StringComparison.OrdinalIgnoreCase)) hasOff = true;
                    var item = new System.Windows.Controls.ComboBoxItem { Content = name, Tag = t.Id };
                    SubtitleTrackCombo.Items.Add(item);
                    if (t.Id == current) selectedIndex = i;
                }
            }

            if (!hasOff)
            {
                var off = new System.Windows.Controls.ComboBoxItem { Content = "Off", Tag = -1 };
                SubtitleTrackCombo.Items.Insert(0, off);
                if (current == -1) selectedIndex = 0;
                else if (selectedIndex >= 0) selectedIndex += 1;
            }

            if (SubtitleTrackCombo.Items.Count == 0)
            {
                SubtitleTrackCombo.Items.Add(new System.Windows.Controls.ComboBoxItem { Content = "Off", Tag = -1 });
                selectedIndex = 0;
            }

            SubtitleTrackCombo.SelectedIndex = selectedIndex >= 0 ? selectedIndex : 0;
        }
        catch
        {
            SubtitleTrackCombo.Items.Clear();
            SubtitleTrackCombo.Items.Add(new System.Windows.Controls.ComboBoxItem { Content = "Off", Tag = -1 });
            SubtitleTrackCombo.SelectedIndex = 0;
        }
    }

    private void AudioTrackCombo_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing || _isRefreshingTracks || _mediaPlayer == null) return;
        if (AudioTrackCombo.SelectedItem is not System.Windows.Controls.ComboBoxItem item) return;
        if (item.Tag is not int id) return;
        try
        {
            _mediaPlayer.SetAudioTrack(id);
            _vm.StatusText = $"Audio track: {item.Content}";
            LogUi($"Audio track set: {item.Content} (id={id})");
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not set audio track: " + ex.Message;
        }
    }

    private void SubtitleTrackCombo_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing || _isRefreshingTracks || _mediaPlayer == null) return;
        if (SubtitleTrackCombo.SelectedItem is not System.Windows.Controls.ComboBoxItem item) return;
        if (item.Tag is not int id) return;
        try
        {
            _mediaPlayer.SetSpu(id);
            _vm.StatusText = $"Subtitle track: {item.Content}";
            LogUi($"Subtitle track set: {item.Content} (id={id})");
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not set subtitle track: " + ex.Message;
        }
    }

    private void AudioDelayMinus_Click(object sender, RoutedEventArgs e) => AdjustAudioDelay(-100);
    private void AudioDelayPlus_Click(object sender, RoutedEventArgs e) => AdjustAudioDelay(100);
    private void AudioDelayReset_Click(object sender, RoutedEventArgs e) => SetAudioDelayMs(0);
    private void SubtitleDelayMinus_Click(object sender, RoutedEventArgs e) => AdjustSubtitleDelay(-100);
    private void SubtitleDelayPlus_Click(object sender, RoutedEventArgs e) => AdjustSubtitleDelay(100);
    private void SubtitleDelayReset_Click(object sender, RoutedEventArgs e) => SetSubtitleDelayMs(0);

    private void AdjustAudioDelay(int deltaMs)
    {
        SetAudioDelayMs(_audioDelayMs + deltaMs);
    }

    private void AdjustSubtitleDelay(int deltaMs)
    {
        SetSubtitleDelayMs(_subtitleDelayMs + deltaMs);
    }

    private void SetAudioDelayMs(int delayMs)
    {
        _audioDelayMs = Math.Clamp(delayMs, -30000, 30000);
        try
        {
            if (_mediaPlayer != null)
                _mediaPlayer.SetAudioDelay((long)_audioDelayMs * 1000L);
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not set audio delay: " + ex.Message;
        }
        UpdateDelayUi();
        if (!_isInitializing) PersistState();
    }

    private void SetSubtitleDelayMs(int delayMs)
    {
        _subtitleDelayMs = Math.Clamp(delayMs, -30000, 30000);
        try
        {
            if (_mediaPlayer != null)
                _mediaPlayer.SetSpuDelay((long)_subtitleDelayMs * 1000L);
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not set subtitle delay: " + ex.Message;
        }
        UpdateDelayUi();
        if (!_isInitializing) PersistState();
    }

    private void UpdateDelayUi()
    {
        if (AudioDelayText != null)
            AudioDelayText.Text = $"{_audioDelayMs:+#;-#;0} ms";
        if (SubtitleDelayText != null)
            SubtitleDelayText.Text = $"{_subtitleDelayMs:+#;-#;0} ms";
    }

    private void ApplyCurrentDelays()
    {
        try
        {
            if (_mediaPlayer == null) return;
            _mediaPlayer.SetAudioDelay((long)_audioDelayMs * 1000L);
            _mediaPlayer.SetSpuDelay((long)_subtitleDelayMs * 1000L);
        }
        catch { }
    }

    private void ResetPlaybackDelays()
    {
        _audioDelayMs = 0;
        _subtitleDelayMs = 0;
        try
        {
            if (_mediaPlayer != null)
            {
                _mediaPlayer.SetAudioDelay(0);
                _mediaPlayer.SetSpuDelay(0);
            }
        }
        catch { }
        UpdateDelayUi();
    }

    private void SortCombo_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing) return;
        PersistState();
    }

    private void Fullscreen_Click(object sender, RoutedEventArgs e) => ToggleFullscreen();
    private void Compact_Click(object sender, RoutedEventArgs e) => ToggleCompactMode();
    private void ExitViewMode_Click(object sender, RoutedEventArgs e)
    {
        if (_isFullscreen) { ToggleFullscreen(); return; }
        if (_isCompact) { ToggleCompactMode(); return; }
    }

    private void AlwaysOnTopChanged(object sender, RoutedEventArgs e)
    {
        if (_isInitializing) return;
        try
        {
            Topmost = AlwaysOnTopCheck.IsChecked == true;
            PersistState();
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Settings error: " + ex.Message;
            LogUi($"AlwaysOnTopChanged error: {ex}");
        }
    }

    private void VideoArea_MouseLeftButtonDown(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        if (e.ClickCount >= 2)
        {
            ToggleFullscreen();
            e.Handled = true;
        }
    }

    private void VideoArea_MouseWheel(object sender, System.Windows.Input.MouseWheelEventArgs e)
    {
        var delta = e.Delta > 0 ? 5 : -5;
        AdjustVolume(delta);
        e.Handled = true;
    }

    private void Window_KeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        // Ctrl+F focuses search (works even when a text input is focused).
        if (e.Key == System.Windows.Input.Key.F &&
            (System.Windows.Input.Keyboard.Modifiers & System.Windows.Input.ModifierKeys.Control) == System.Windows.Input.ModifierKeys.Control)
        {
            SearchBox.Focus();
            SearchBox.SelectAll();
            e.Handled = true;
            return;
        }

        // Ctrl+Up/Down adjusts volume. Ctrl+Left/Right switches channel.
        if ((System.Windows.Input.Keyboard.Modifiers & System.Windows.Input.ModifierKeys.Control) == System.Windows.Input.ModifierKeys.Control)
        {
            if (e.Key == System.Windows.Input.Key.Up)
            {
                AdjustVolume(5);
                e.Handled = true;
                return;
            }
            if (e.Key == System.Windows.Input.Key.Down)
            {
                AdjustVolume(-5);
                e.Handled = true;
                return;
            }
            if (!IsTextInputFocused())
            {
                if (e.Key == System.Windows.Input.Key.Left)
                {
                    SelectRelativeChannel(-1);
                    e.Handled = true;
                    return;
                }
                if (e.Key == System.Windows.Input.Key.Right)
                {
                    SelectRelativeChannel(1);
                    e.Handled = true;
                    return;
                }
            }
        }

        if (e.Key == System.Windows.Input.Key.Escape)
        {
            if (_isFullscreen)
            {
                ToggleFullscreen();
                e.Handled = true;
                return;
            }
            if (_isCompact)
            {
                ToggleCompactMode();
                e.Handled = true;
                return;
            }

            // If search is focused, return focus to channel list for quick navigation.
            if (SearchBox.IsKeyboardFocusWithin)
            {
                ChannelsList.Focus();
                e.Handled = true;
                return;
            }
        }

        if (IsTextInputFocused()) return;
        var buttonFocused = IsButtonFocused();

        switch (e.Key)
        {
            case System.Windows.Input.Key.Enter:
                if (buttonFocused) return; // let button activate
                if (ChannelsList.IsKeyboardFocusWithin && _vm.SelectedChannel != null)
                {
                    _currentMirrorIndex = 0;
                    _failoverAttemptsForCurrentPlay = 0;
                    _reconnectAttempts = 0;
                    PlayCurrentMirror(userInitiated: true);
                    e.Handled = true;
                }
                break;
            case System.Windows.Input.Key.Space:
                if (buttonFocused) return; // let button activate
                if (_mediaPlayer != null)
                {
                    if (_mediaPlayer.IsPlaying)
                    {
                        _mediaPlayer.Pause();
                        SetPlaybackState("PAUSED");
                        _vm.PlayerStatusText = "Paused.";
                        UpdatePlaybackSummary("State: Paused");
                    }
                    else
                    {
                        PlayCurrentMirror(userInitiated: true);
                    }
                    e.Handled = true;
                }
                break;
            case System.Windows.Input.Key.F:
                if (buttonFocused) return;
                ToggleFullscreen();
                e.Handled = true;
                break;
            case System.Windows.Input.Key.M:
                if (buttonFocused) return;
                if (_mediaPlayer != null)
                {
                    _mediaPlayer.Mute = !_mediaPlayer.Mute;
                    _vm.PlayerStatusText = _mediaPlayer.Mute ? "Muted." : "Unmuted.";
                    UpdatePlaybackSummary();
                    PersistState();
                }
                e.Handled = true;
                break;
            case System.Windows.Input.Key.N:
                if (buttonFocused) return;
                NextMirror_Click(this, new RoutedEventArgs());
                e.Handled = true;
                break;
            case System.Windows.Input.Key.R:
                if (buttonFocused) return;
                Reconnect_Click(this, new RoutedEventArgs());
                e.Handled = true;
                break;
        }
    }

    private static bool IsTextInputFocused()
    {
        var focused = System.Windows.Input.Keyboard.FocusedElement;
        return focused is System.Windows.Controls.TextBox
            || focused is System.Windows.Controls.PasswordBox
            || focused is System.Windows.Controls.ComboBox
            || focused is System.Windows.Controls.ComboBoxItem;
    }

    private static bool IsButtonFocused()
    {
        return System.Windows.Input.Keyboard.FocusedElement is System.Windows.Controls.Primitives.ButtonBase;
    }

    private void ToggleFullscreen()
    {
        if (!_isFullscreen)
        {
            // Capture restore state only when entering fullscreen from normal/compact.
            _restoreWindowState = WindowState;
            _restoreWindowStyle = WindowStyle;
            _restoreResizeMode = ResizeMode;
            _restoreSidebarWidth = SidebarColumn.Width;
            _restoreChannelsWidth = ChannelsColumn.Width;
            _restoreMainMargin = MainGrid.Margin;

            _isFullscreen = true;
            WindowStyle = WindowStyle.None;
            ResizeMode = ResizeMode.NoResize;
            WindowState = WindowState.Maximized;
            ApplyLayoutMode();
            _vm.StatusText = "Fullscreen mode (ESC to exit).";
        }
        else
        {
            _isFullscreen = false;
            WindowStyle = _restoreWindowStyle;
            ResizeMode = _restoreResizeMode;
            WindowState = _restoreWindowState == WindowState.Minimized ? WindowState.Normal : _restoreWindowState;
            ApplyLayoutMode();
            UpdatePlaybackSummary();
            _vm.StatusText = "Exited fullscreen.";
        }
    }

    private void ToggleCompactMode()
    {
        if (_isFullscreen)
        {
            // Leave fullscreen first, then stay in compact.
            _isFullscreen = false;
            WindowStyle = _restoreWindowStyle;
            ResizeMode = _restoreResizeMode;
            WindowState = _restoreWindowState == WindowState.Minimized ? WindowState.Normal : _restoreWindowState;
        }
        _isCompact = !_isCompact;
        ApplyLayoutMode();
        PersistState();
        UpdatePlaybackSummary();
        _vm.StatusText = _isCompact ? "Compact mode enabled (ESC to exit)." : "Compact mode disabled.";
    }

    private void ApplyLayoutMode()
    {
        var hideSidePanels = _isFullscreen || _isCompact;
        SidebarBorder.Visibility = hideSidePanels ? Visibility.Collapsed : Visibility.Visible;
        ChannelsBorder.Visibility = hideSidePanels ? Visibility.Collapsed : Visibility.Visible;
        SidebarColumn.Width = hideSidePanels ? new GridLength(0) : new GridLength(340);
        ChannelsColumn.Width = hideSidePanels ? new GridLength(0) : new GridLength(460);
        MainGrid.Margin = _isFullscreen ? new Thickness(0) : new Thickness(16);

        // True fullscreen: show only video.
        if (PlayerHeaderPanel != null)
            PlayerHeaderPanel.Visibility = _isFullscreen ? Visibility.Collapsed : Visibility.Visible;
        if (PlayerControlsPanel != null)
            PlayerControlsPanel.Visibility = _isFullscreen ? Visibility.Collapsed : Visibility.Visible;
        if (PlayerInfoPanel != null)
            PlayerInfoPanel.Visibility = _isFullscreen ? Visibility.Collapsed : Visibility.Visible;
        if (PlayerOuterBorder != null)
        {
            PlayerOuterBorder.Padding = _isFullscreen ? new Thickness(0) : new Thickness(18);
            PlayerOuterBorder.CornerRadius = _isFullscreen ? new CornerRadius(0) : new CornerRadius(24);
            PlayerOuterBorder.BorderThickness = _isFullscreen ? new Thickness(0) : new Thickness(1);
            PlayerOuterBorder.Background = _isFullscreen ? System.Windows.Media.Brushes.Black : (System.Windows.Media.Brush)FindResource("PanelBrush");
        }
        if (VideoHostBorder != null)
        {
            VideoHostBorder.CornerRadius = _isFullscreen ? new CornerRadius(0) : new CornerRadius(20);
            VideoHostBorder.BorderThickness = _isFullscreen ? new Thickness(0) : new Thickness(1);
        }

        if (ModeHintOverlay != null)
        {
            if (_isFullscreen)
            {
                ModeHintOverlay.Visibility = Visibility.Visible;
                ModeHintText.Text = _vm.Ui.IsFa ? "تمام‌صفحه • Esc یا دابل‌کلیک برای خروج" : "Fullscreen • Esc or double-click to exit";
                if (ExitModeOverlayButton != null) ExitModeOverlayButton.Content = _vm.Ui.Get("ExitFullscreen");
            }
            else if (_isCompact)
            {
                ModeHintOverlay.Visibility = Visibility.Visible;
                ModeHintText.Text = _vm.Ui.IsFa ? "حالت فشرده" : "Compact mode";
                if (ExitModeOverlayButton != null) ExitModeOverlayButton.Content = _vm.Ui.Get("BackToChannels");
            }
            else
            {
                ModeHintOverlay.Visibility = Visibility.Collapsed;
            }
        }

        if (ExitCompactButton != null)
            ExitCompactButton.Visibility = _isCompact && !_isFullscreen ? Visibility.Visible : Visibility.Collapsed;
        if (CompactToggleButton != null)
            CompactToggleButton.Content = _isCompact ? _vm.Ui.Get("ExitCompact") : _vm.Ui.Get("Compact");
    }

    private static string TryGetHost(string? url)
    {
        try
        {
            if (Uri.TryCreate(url, UriKind.Absolute, out var uri)) return uri.Host;
        }
        catch { }
        return "";
    }

    private static string ClassifyError(string? message, Exception? ex = null)
    {
        var msg = (message ?? ex?.Message ?? "").Trim();
        var lower = msg.ToLowerInvariant();
        var exText = (ex?.ToString() ?? "").ToLowerInvariant();

        if (ex is OperationCanceledException || lower.Contains("canceled") || lower.Contains("cancelled") || lower.Contains("timed out") && lower.Contains("cancel"))
            return "Canceled";
        if (lower.Contains("timed out") || lower.Contains("timeout") || exText.Contains("taskcanceledexception"))
            return "Timeout";
        if (lower.Contains("name or service not known") || lower.Contains("no such host") || lower.Contains("nodename nor servname") || lower.Contains("dns"))
            return "DNS/Host not found";
        if (lower.Contains("connection refused"))
            return "Connection refused";
        if (lower.Contains("connection reset") || lower.Contains("forcibly closed") || lower.Contains("broken pipe") || lower.Contains("network is unreachable") || lower.Contains("connection attempt failed"))
            return "Network connection failed";
        if (lower.Contains("401") || lower.Contains("unauthorized"))
            return "Unauthorized (401)";
        if (lower.Contains("403") || lower.Contains("forbidden"))
            return "Forbidden (403)";
        if (lower.Contains("404") || lower.Contains("not found"))
            return "Not found (404)";
        if (lower.Contains("5") && (lower.Contains("bad gateway") || lower.Contains("service unavailable") || lower.Contains("internal server error")))
            return "Server error (5xx)";
        if (lower.Contains("ssl") || lower.Contains("tls") || lower.Contains("certificate"))
            return "TLS/SSL error";
        if (lower.Contains("unsupported") || lower.Contains("codec") || lower.Contains("decode"))
            return "Format/codec error";
        return string.IsNullOrWhiteSpace(msg) ? "Unknown error" : "Error";
    }

    private static string FormatError(string prefix, Exception ex)
    {
        var kind = ClassifyError(ex.Message, ex);
        return $"{prefix}: [{kind}] {ex.Message}";
    }

    private static string FormatError(string prefix, string message)
    {
        var kind = ClassifyError(message, null);
        return $"{prefix}: [{kind}] {message}";
    }

    private void LogUi(string message)
    {
        var line = $"[{DateTime.Now:HH:mm:ss}] {message}";
        try
        {
            lock (_uiLogLock)
            {
                _uiLog.Add(line);
                if (_uiLog.Count > 250)
                    _uiLog.RemoveRange(0, _uiLog.Count - 250);
            }

            var dir = IOPath.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF");
            Directory.CreateDirectory(dir);
            var path = IOPath.Combine(dir, "app.log");
            var fi = new FileInfo(path);
            if (fi.Exists && fi.Length > 512 * 1024)
            {
                try
                {
                    var old = File.ReadAllLines(path);
                    var tail = old.Length > 300 ? old.Skip(old.Length - 300).ToArray() : old;
                    File.WriteAllLines(path, tail);
                }
                catch { }
            }
            File.AppendAllText(path, line + Environment.NewLine);
        }
        catch { }
    }

    private IReadOnlyList<string> GetUiLogTail(int count = 40)
    {
        lock (_uiLogLock)
        {
            if (_uiLog.Count <= count) return _uiLog.ToList();
            return _uiLog.Skip(_uiLog.Count - count).ToList();
        }
    }

    private void CopyDiagnostics_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            var ch = _vm.SelectedChannel;
            var lines = new List<string>
            {
                "4Kings TV WPF Diagnostics",
                $"Time (UTC): {DateTime.UtcNow:yyyy-MM-dd HH:mm:ss}",
                $"Version: 0.58.0",
                $"Source mode: {_currentSourceMode}",
                $"Selected pack: {_vm.SelectedPack?.Title ?? "(none)"}",
                $"Custom source: {_currentCustomSource}",
                $"Last playlist load: {(_lastPlaylistLoadedAt.HasValue ? _lastPlaylistLoadedAt.Value.ToString("yyyy-MM-dd HH:mm:ss zzz") : "—")}",
                $"Last playlist source: {(string.IsNullOrWhiteSpace(_lastPlaylistSourceLabel) ? "—" : _lastPlaylistSourceLabel)}",
                $"Last backup path: {_playlistService.LastSuccessfulBackupPath}",
                $"Last backup exists: {File.Exists(_playlistService.LastSuccessfulBackupPath)}",
                $"Selected channel: {ch?.Name ?? "(none)"}",
                $"Channel group: {ch?.Group ?? ""}",
                $"Channel key: {ch?.Key ?? ""}",
                $"Current URL: {_vm.CurrentUrl}",
                $"Mirror: {(_vm.SelectedChannel == null ? 0 : _currentMirrorIndex + 1)}/{_vm.SelectedChannel?.Urls.Count ?? 0}",
                $"Player status: {_vm.PlayerStatusText}",
                $"App status: {_vm.StatusText}",
                $"Last failover action: {(string.IsNullOrWhiteSpace(_lastFailoverAction) ? "—" : _lastFailoverAction)}",
                $"Auto-skip failed channels: {_state.AutoSkipFailedChannel}",
                $"Auto-skip count (session): {_autoSkipChannelCount}",
                $"Filter: {_vm.FilterMode} / Group: {_vm.SelectedGroup} / Sort: {_vm.SortMode}",
                $"Layout: {(_isFullscreen ? "Fullscreen" : (_isCompact ? "Compact" : "Normal"))} / AlwaysOnTop: {_state.AlwaysOnTop}",
                $"Auto-failover: {_state.AutoFailoverEnabled}",
                $"Failover delay ms: {_state.FailoverDelayMs}",
                $"Network caching ms: {_state.NetworkCachingMs}",
                $"Load timeout sec: {_state.LoadTimeoutSeconds}",
                $"User-Agent: {_state.UserAgent}",
                $"EPG URL: {_state.EpgUrl}",
                $"EPG status: {_vm.EpgStatusText}",
                $"EPG now: {_vm.EpgNowText}",
                $"EPG next: {_vm.EpgNextText}",
                $"EPG loaded (UTC): {(_epgService.IsLoaded ? _epgService.LoadedAt.ToString("yyyy-MM-dd HH:mm:ss") : "—")}",
                $"EPG channels: {_epgService.ChannelCount}",
                $"EPG next auto-refresh (UTC): {(_epgNextAutoRefreshUtc == DateTimeOffset.MinValue ? "—" : _epgNextAutoRefreshUtc.ToString("yyyy-MM-dd HH:mm:ss"))}",
                $"EPG auto-refresh backoff (min): {_epgAutoRefreshBackoff.TotalMinutes:0}",
                $"EPG match: {(ch != null ? _epgService.GetMatchDebug(ch) : "no-channel")}",
                $"Log file: {IOPath.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF", "app.log")}",
                "",
                "--- Recent log ---"
            };
            lines.AddRange(GetUiLogTail(60));
            Clipboard.SetText(string.Join(Environment.NewLine, lines));
            _vm.StatusText = "Diagnostics copied to clipboard (includes recent log).";
        }
        catch (Exception ex)
        {
            _vm.StatusText = "Could not copy diagnostics: " + ex.Message;
        }
    }

    private async void RefreshEpg_Click(object sender, RoutedEventArgs e)
    {
        await RefreshEpgAsync(silent: false, forceRefresh: true);
    }

    private async Task RefreshEpgAsync(bool silent, bool forceRefresh = false)
    {
        if (_epgRefreshInFlight) return;

        var urls = ParseEpgUrls(EpgUrlsBox?.Text);
        if (urls.Count == 0) urls = GetEffectiveEpgUrls(_state);
        if (urls.Count == 0)
        {
            _vm.EpgStatusText = "EPG: no URL configured";
            return;
        }

        _epgRefreshInFlight = true;
        try
        {
            _vm.EpgStatusText = forceRefresh ? "EPG: refreshing..." : "EPG: loading...";
            var result = await _epgService.LoadAsync(urls, forceRefresh: forceRefresh);
            var warn = result.SourcesFailed > 0 ? $", {result.SourcesFailed} failed" : "";
            _vm.EpgStatusText = $"EPG: loaded {result.SourcesLoaded}/{urls.Count} source(s), {result.Channels} channels{warn} ({DateTime.Now:HH:mm})";
            _epgAutoRefreshBackoff = TimeSpan.FromMinutes(2);
            _epgNextAutoRefreshUtc = DateTimeOffset.UtcNow + TimeSpan.FromHours(6);
            UpdateEpgForSelectedChannel();
            RefreshEpgForVisibleChannels();
            LogUi($"EPG refreshed: {result.SourcesLoaded}/{urls.Count} sources, {result.Channels} channels{warn}");
            if (!silent)
            {
                _vm.StatusText = result.SourcesFailed > 0
                    ? $"EPG refreshed with warnings ({result.SourcesFailed} source(s) failed)."
                    : "EPG refreshed.";
            }
            PersistState();
        }
        catch (Exception ex)
        {
            var reason = ClassifyError(ex.Message, ex);
            _epgAutoRefreshBackoff = TimeSpan.FromMinutes(Math.Min(_epgAutoRefreshBackoff.TotalMinutes * 2, 60));
            _epgNextAutoRefreshUtc = DateTimeOffset.UtcNow + _epgAutoRefreshBackoff;
            var next = _epgNextAutoRefreshUtc.ToLocalTime().ToString("HH:mm");
            _vm.EpgStatusText = $"EPG: load failed ({reason}) — auto-retry {next}";
            LogUi($"EPG refresh failed: [{reason}] {ex.Message} (next auto-retry {next})");
            if (!silent) _vm.StatusText = FormatError("EPG refresh failed", ex);
            UpdateEpgForSelectedChannel();
        }
        finally
        {
            _epgRefreshInFlight = false;
        }
    }

    private void RefreshEpgForVisibleChannels()
    {
        if (_vm.FilteredChannels.Count == 0) return;

        if (!_epgService.IsLoaded)
        {
            foreach (var ch in _vm.FilteredChannels)
            {
                if (!string.IsNullOrEmpty(ch.EpgNow)) ch.EpgNow = "";
                if (!string.IsNullOrEmpty(ch.EpgNext)) ch.EpgNext = "";
            }
            return;
        }

        foreach (var ch in _vm.FilteredChannels)
        {
            var nn = _epgService.GetNowNext(ch);
            var now = (nn != null && !string.IsNullOrWhiteSpace(nn.NowTitle)) ? nn.NowTitle.Trim() : "";
            var next = (nn != null && !string.IsNullOrWhiteSpace(nn.NextTitle)) ? nn.NextTitle.Trim() : "";
            if (!string.Equals(ch.EpgNow, now, StringComparison.Ordinal)) ch.EpgNow = now;
            if (!string.Equals(ch.EpgNext, next, StringComparison.Ordinal)) ch.EpgNext = next;
        }
    }

    private void UpdateEpgForSelectedChannel(bool refreshGuide = true)
    {
        if (_vm.SelectedChannel == null)
        {
            _vm.EpgNowText = "Now: —";
            _vm.EpgNextText = "Next: —";
            if (refreshGuide)
            {
                _allEpgGuideItems.Clear();
                ApplyEpgGuideFilter();
                _vm.EpgGuideDetailText = "Select a channel to see EPG guide.";
            }
            return;
        }

        if (!_epgService.IsLoaded)
        {
            _vm.EpgNowText = "Now: —";
            _vm.EpgNextText = "Next: —";
            if (refreshGuide)
            {
                _allEpgGuideItems.Clear();
                ApplyEpgGuideFilter();
                _vm.EpgGuideDetailText = "EPG not loaded. Configure EPG URLs and refresh.";
            }
            return;
        }

        var nn = _epgService.GetNowNext(_vm.SelectedChannel);
        var dbg = _epgService.GetMatchDebug(_vm.SelectedChannel);
        var hasMatch = dbg.StartsWith("matched:", StringComparison.OrdinalIgnoreCase);
        if (nn == null || !nn.HasAny)
        {
            _vm.EpgNowText = hasMatch ? "Now: no current EPG data" : "Now: no EPG match";
            _vm.EpgNextText = "Next: —";
        }
        else
        {
            _vm.EpgNowText = FormatEpgLine("Now", nn.NowTitle, nn.NowStart, nn.NowEnd, nn.NowProgress01);
            _vm.EpgNextText = FormatEpgLine("Next", nn.NextTitle, nn.NextStart, nn.NextEnd, null);
        }

        if (refreshGuide)
        {
            _allEpgGuideItems.Clear();
            _allEpgGuideItems.AddRange(_epgService.GetSchedule(_vm.SelectedChannel, maxItems: 18));
            ApplyEpgGuideFilter();
            if (!hasMatch && _allEpgGuideItems.Count == 0)
            {
                _vm.EpgGuideDetailText = $"No EPG match for this channel ({dbg}).";
            }
            else if (hasMatch && _allEpgGuideItems.Count == 0)
            {
                _vm.EpgGuideDetailText = $"EPG matched ({dbg}) but no schedule items are available.";
            }
        }
    }

    private void ApplyEpgGuideFilter()
    {
        var prev = EpgGuideListBox?.SelectedItem as EpgProgramItem;
        var prevKey = prev == null ? null : $"{prev.Start.UtcTicks}|{prev.Title}";

        var q = (EpgGuideFilterBox?.Text ?? "").Trim();
        _vm.EpgGuideItems.Clear();
        IEnumerable<EpgProgramItem> src = _allEpgGuideItems;
        if (!string.IsNullOrWhiteSpace(q))
            src = src.Where(x => (x.Title ?? "").Contains(q, StringComparison.OrdinalIgnoreCase) ||
                                  (x.Display ?? "").Contains(q, StringComparison.OrdinalIgnoreCase) ||
                                  (x.Description ?? "").Contains(q, StringComparison.OrdinalIgnoreCase));
        foreach (var item in src)
            _vm.EpgGuideItems.Add(item);

        if (_vm.EpgGuideItems.Count == 0)
        {
            _vm.EpgGuideDetailText = _allEpgGuideItems.Count == 0
                ? "No EPG guide items for this channel."
                : "No guide items match the current filter.";
            return;
        }

        EpgProgramItem? preferred = null;
        if (prevKey != null)
            preferred = _vm.EpgGuideItems.FirstOrDefault(x => $"{x.Start.UtcTicks}|{x.Title}" == prevKey);
        preferred ??= _vm.EpgGuideItems.FirstOrDefault(x => x.IsNow) ?? _vm.EpgGuideItems.FirstOrDefault();

        if (EpgGuideListBox != null && preferred != null)
        {
            EpgGuideListBox.SelectedItem = preferred;
            EpgGuideListBox.ScrollIntoView(preferred);
        }
        UpdateEpgGuideDetailFromSelection();
    }

    private void EpgGuideFilterBox_TextChanged(object sender, System.Windows.Controls.TextChangedEventArgs e)
    {
        if (_isInitializing) return;
        ApplyEpgGuideFilter();
    }

    private void EpgGuideJumpNow_Click(object sender, RoutedEventArgs e)
    {
        var nowItem = _vm.EpgGuideItems.FirstOrDefault(x => x.IsNow);
        if (nowItem == null) nowItem = _vm.EpgGuideItems.FirstOrDefault();
        if (nowItem == null || EpgGuideListBox == null) return;
        EpgGuideListBox.ScrollIntoView(nowItem);
        EpgGuideListBox.SelectedItem = nowItem;
        UpdateEpgGuideDetailFromSelection();
    }

    private void EpgGuideListBox_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_isInitializing) return;
        UpdateEpgGuideDetailFromSelection();
    }

    private void UpdateEpgGuideDetailFromSelection()
    {
        var item = EpgGuideListBox?.SelectedItem as EpgProgramItem;
        if (item == null)
        {
            _vm.EpgGuideDetailText = _vm.EpgGuideItems.Count == 0
                ? "No EPG guide items for this channel."
                : "Select a program to see details.";
            return;
        }

        var desc = string.IsNullOrWhiteSpace(item.Description) ? "No description available." : item.Description.Trim();
        var now = item.IsNow ? " (now)" : "";
        _vm.EpgGuideDetailText = $"{item.TimeRange}{now} — {item.Title}\n{desc}";
    }

    private static string FormatEpgLine(string label, string? title, DateTimeOffset? start, DateTimeOffset? end, double? progress01)
    {
        if (string.IsNullOrWhiteSpace(title)) return $"{label}: —";

        var localStart = start?.ToLocalTime();
        var localEnd = end?.ToLocalTime();
        var time = (localStart.HasValue && localEnd.HasValue)
            ? $"{localStart:HH:mm}-{localEnd:HH:mm} "
            : (localStart.HasValue ? $"{localStart:HH:mm} " : "");

        var pct = "";
        if (progress01.HasValue)
        {
            var p = (int)Math.Round(Math.Clamp(progress01.Value, 0, 1) * 100);
            pct = $" ({p}%)";
        }

        return $"{label}: {time}{title}{pct}";
    }

    private static List<string> ParseEpgUrls(string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) return new List<string>();
        return text
            .Split(new[] { '\r', '\n', ',', ';' }, StringSplitOptions.RemoveEmptyEntries)
            .Select(x => (x ?? "").Trim())
            .Where(x => !string.IsNullOrWhiteSpace(x))
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();
    }

    private static List<string> GetDefaultEpgUrls()
    {
        return new List<string>
        {
            "https://4kings6114.github.io/IPTV/epg/guide.xml.gz",
            "https://epg.pw/xmltv/epg_US.xml",
            "https://epg.pw/xmltv/epg_GB.xml"
        };
    }

    private void ApplyPlaylistEpgHint(PlaylistLoadResult result)
    {
        if (result?.EpgUrls == null || result.EpgUrls.Count == 0) return;

        var current = ParseEpgUrls(EpgUrlsBox?.Text);
        var defaults = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "https://4kings6114.github.io/IPTV/epg/guide.xml.gz"
        };
        bool isEmpty = current.Count == 0;
        bool isDefaultOnly = current.Count > 0 && current.All(u => defaults.Contains(u));

        if (isEmpty || isDefaultOnly)
        {
            EpgUrlsBox.Text = string.Join(Environment.NewLine, result.EpgUrls);
            PersistState();
            LogUi($"Applied EPG URL hint from playlist: {string.Join(", ", result.EpgUrls)}");
            _vm.StatusText = _vm.StatusText + "  EPG hint applied from playlist.";
            _ = RefreshEpgAsync(silent: true, forceRefresh: false);
        }
        else
        {
            LogUi($"Playlist EPG URL hint detected (not applied, EPG already configured): {string.Join(", ", result.EpgUrls)}");
        }
    }

    private static List<string> GetEffectiveEpgUrls(AppState state)
    {
        var urls = (state.EpgUrls ?? new List<string>())
            .Where(u => !string.IsNullOrWhiteSpace(u))
            .Select(u => u.Trim())
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();

        if (urls.Count == 0 && !string.IsNullOrWhiteSpace(state.EpgUrl))
            urls.Add(state.EpgUrl.Trim());

        if (urls.Count == 0)
            urls = GetDefaultEpgUrls();

        return urls;
    }

    private void CancelPendingPlayDebounce()
    {
        _playDebounceTimer.Stop();
        _pendingPlayChannel = null;
    }

    private void PlayCurrentMirror(bool userInitiated)
    {
        CancelPendingPlayDebounce();
        if (_vm.SelectedChannel == null) return;
        if (_libVlc == null || _mediaPlayer == null)
        {
            EnsurePlayerInitialized();
        }
        if (_libVlc == null || _mediaPlayer == null)
        {
            var reason = string.IsNullOrWhiteSpace(_playerInitError) ? "LibVLC/native runtime files may be missing." : _playerInitError;
            _vm.PlayerStatusText = "Player engine is not ready.";
            _vm.StatusText = "Video player is not initialized: " + reason;
            LogUi("Play requested but LibVLC/media player is null. " + reason);
            return;
        }
        var urls = _vm.SelectedChannel.Urls;
        if (urls.Count == 0)
        {
            _vm.PlayerStatusText = "No stream URL for this channel.";
            SetLastError("Selected channel has no stream URL.");
            SetPlaybackState("ERROR");
            UpdatePlaybackSummary("State: No URL");
            return;
        }

        if (_currentMirrorIndex < 0 || _currentMirrorIndex >= urls.Count) _currentMirrorIndex = 0;
        var url = urls[_currentMirrorIndex];
        _vm.CurrentUrl = url;
        _vm.SetPlayingChannel(_vm.SelectedChannel.Key);
        _vm.ClearChannelError(_vm.SelectedChannel.Key);
        _vm.NowPlayingText = $"Starting: {_vm.SelectedChannel.Name} (mirror {_currentMirrorIndex + 1}/{urls.Count})";
        _vm.PlayerStatusText = "Starting...";
        SetLastError(null);
        _playAttemptStartedUtc = DateTimeOffset.UtcNow;
        SetPlaybackState("CONNECTING", $"mirror {_currentMirrorIndex + 1}/{urls.Count}");
        UpdatePlaybackSummary("State: Starting");
        LogUi($"Playback start: {_vm.SelectedChannel.Name} (mirror {_currentMirrorIndex + 1}/{urls.Count}) url={url}");

        try
        {
            _userInitiatedStop = false;
            _isSwitchingMirror = true;
            _playSequence++;
            var seq = _playSequence;

            var old = _currentMedia;
            _currentMedia = null;
            if (old != null)
            {
                _ = Task.Run(() =>
                {
                    try { old.Dispose(); } catch { }
                });
            }

            var media = new Media(_libVlc, url, FromType.FromLocation);
            var caching = Math.Clamp(_state.NetworkCachingMs <= 0 ? 3000 : _state.NetworkCachingMs, 250, 15000);
            media.AddOption($":network-caching={caching}");
            media.AddOption($":live-caching={caching}");
            media.AddOption($":file-caching={caching}");
            media.AddOption(":http-reconnect=true");
            media.AddOption(":clock-jitter=0");
            media.AddOption(":clock-synchro=0");
            var ua = string.IsNullOrWhiteSpace(_state.UserAgent) ? "4KingsTV-WPF/0.61" : _state.UserAgent.Trim();
            media.AddOption($":http-user-agent={ua}");
            if (_radioMode)
                media.AddOption(":no-video");
            _currentMedia = media;
            _mediaPlayer.Play(media);
            _ = seq;
        }
        catch (Exception ex)
        {
            var detail = FormatError("Play failed", ex);
            _lastPlaybackFailureDetail = detail;
            _vm.PlayerStatusText = detail;
            SetLastError(detail);
            SetPlaybackState("ERROR");
            UpdatePlaybackSummary("State: Play failed");
            LogUi($"Playback exception: {_vm.SelectedChannel?.Name ?? "unknown"} | [{ClassifyError(ex.Message, ex)}] {ex.Message}");
            TryAutoFailover("exception");
        }
        finally
        {
            _isSwitchingMirror = false;
        }

        if (userInitiated)
        {
            _vm.MarkRecent(_vm.SelectedChannel);
            PersistState();
        }
    }

    private void TryAutoFailover(string reason)
    {
        if (!_state.AutoFailoverEnabled)
        {
            var detail = !string.IsNullOrWhiteSpace(_lastPlaybackFailureDetail) ? _lastPlaybackFailureDetail : $"Playback failed ({reason}).";
            var msg = $"{detail} Auto-failover is disabled.";
            _playAttemptStartedUtc = DateTimeOffset.MinValue;
            _lastFailoverAction = $"failed ({reason}), auto-failover disabled";
            _vm.PlayerStatusText = msg;
            SetLastError(msg);
            SetPlaybackState("ERROR");
            UpdatePlaybackSummary("State: Failed");
            if (_vm.SelectedChannel != null)
                _vm.MarkChannelError(_vm.SelectedChannel.Key, msg);
            _vm.ClearPlayingChannel();
            ClearTrackCombos();
            LogUi($"Playback failed ({reason}). Auto-failover disabled. | {msg}");
            if (TryAutoSkipToNextHealthyChannel(reason)) return;
            return;
        }
        if (_userInitiatedStop || _isSwitchingMirror) return;
        if (_vm.SelectedChannel == null) return;
        var urls = _vm.SelectedChannel.Urls;
        if (urls.Count == 0) return;

        // 1) Try next mirror first (if available).
        if (urls.Count > 1 && _failoverAttemptsForCurrentPlay < urls.Count - 1)
        {
            _failoverAttemptsForCurrentPlay++;
            _currentMirrorIndex = (_currentMirrorIndex + 1) % urls.Count;
            _vm.PlayerStatusText = $"Playback {reason}. Switching to mirror {_currentMirrorIndex + 1}/{urls.Count}...";
            _playAttemptStartedUtc = DateTimeOffset.MinValue;
            _lastFailoverAction = $"mirror switch ({reason}) -> {_currentMirrorIndex + 1}/{urls.Count}";
            SetPlaybackState("RECONNECTING", $"mirror {_currentMirrorIndex + 1}/{urls.Count}");
            UpdatePlaybackSummary("State: Failover");
            LogUi($"Failover: switching to mirror {_currentMirrorIndex + 1}/{urls.Count} (reason={reason})");
            SchedulePlayCurrentMirror(_vm.SelectedChannel.Key, Math.Clamp(_state.FailoverDelayMs <= 0 ? 350 : _state.FailoverDelayMs, 100, 10000));
            return;
        }

        // 2) No more mirrors (or single mirror): reconnect same mirror with backoff.
        var maxReconnect = Math.Clamp(_state.MaxReconnectAttempts < 0 ? 3 : _state.MaxReconnectAttempts, 0, 10);
        if (_reconnectAttempts >= maxReconnect)
        {
            var baseMsg = urls.Count > 1
                ? $"Playback failed ({reason}). All mirrors tried and reconnect attempts exhausted ({maxReconnect})."
                : $"Playback failed ({reason}). Reconnect attempts exhausted ({maxReconnect}).";
            var msg = string.IsNullOrWhiteSpace(_lastPlaybackFailureDetail) ? baseMsg : $"{baseMsg} Last: {_lastPlaybackFailureDetail}";
            _playAttemptStartedUtc = DateTimeOffset.MinValue;
            _lastFailoverAction = $"exhausted ({reason}), mirrors/reconnects done";
            _vm.PlayerStatusText = msg;
            SetLastError(msg);
            SetPlaybackState("ERROR");
            UpdatePlaybackSummary("State: Failed");
            if (_vm.SelectedChannel != null)
                _vm.MarkChannelError(_vm.SelectedChannel.Key, msg);
            _vm.ClearPlayingChannel();
            ClearTrackCombos();
            LogUi(msg);
            if (TryAutoSkipToNextHealthyChannel(reason)) return;
            return;
        }

        _reconnectAttempts++;
        var delayMs = Math.Clamp(1500 * _reconnectAttempts, 1000, 10000);
        _vm.PlayerStatusText = urls.Count > 1
            ? $"Playback {reason}. Reconnecting (attempt {_reconnectAttempts}/{maxReconnect})..."
            : $"Playback {reason}. Reconnecting (attempt {_reconnectAttempts}/{maxReconnect})...";
        _playAttemptStartedUtc = DateTimeOffset.MinValue;
        _lastFailoverAction = $"reconnect ({reason}) {_reconnectAttempts}/{maxReconnect} in {delayMs}ms";
        SetPlaybackState("RECONNECTING", $"{_reconnectAttempts}/{maxReconnect}");
        UpdatePlaybackSummary($"State: Reconnecting {_reconnectAttempts}/{maxReconnect}");
        LogUi($"Reconnect scheduled: attempt {_reconnectAttempts}/{maxReconnect} in {delayMs}ms (reason={reason})");
        SchedulePlayCurrentMirror(_vm.SelectedChannel.Key, delayMs);
    }

    private bool TryAutoSkipToNextHealthyChannel(string reason)
    {
        if (!_state.AutoSkipFailedChannel) return false;
        if (_vm.FilteredChannels.Count == 0) return false;
        if (_autoSkipChannelCount >= 20)
        {
            LogUi("Auto-skip stopped: skip limit reached (20).");
            _vm.StatusText = "Auto-skip stopped (limit reached).";
            return false;
        }

        var currentIdx = _vm.SelectedChannel == null ? -1 : _vm.FilteredChannels.IndexOf(_vm.SelectedChannel);
        var start = currentIdx >= 0 ? currentIdx : 0;
        for (int step = 1; step <= _vm.FilteredChannels.Count; step++)
        {
            var idx = (start + step) % _vm.FilteredChannels.Count;
            var candidate = _vm.FilteredChannels[idx];
            if (candidate == _vm.SelectedChannel) continue;
            if (candidate.HasLastError) continue;

            _autoSkipChannelCount++;
            _vm.StatusText = $"Auto-skipping to next healthy channel: {candidate.Name}";
            _vm.PlayerStatusText = $"Skipped failed channel. Trying next: {candidate.Name}...";
            LogUi($"Auto-skip ({_autoSkipChannelCount}): {reason} -> {candidate.Name}");
            _lastFailoverAction = $"auto-skip ({reason}) -> {candidate.Name}";

            _isAutoSkippingChannel = true;
            try
            {
                _vm.SelectedChannel = candidate;
                ScrollSelectedChannelIntoView();
            }
            finally
            {
                _isAutoSkippingChannel = false;
            }
            return true;
        }

        LogUi("Auto-skip: no healthy channel found in current list.");
        _vm.StatusText = "Auto-skip: no healthy channel found.";
        return false;
    }

    private void SchedulePlayCurrentMirror(string channelKey, int delayMs)
    {
        var seq = _playSequence;
        _ = Task.Run(async () =>
        {
            await Task.Delay(delayMs);
            await Dispatcher.InvokeAsync(() =>
            {
                if (_userInitiatedStop) return;
                if (_vm.SelectedChannel == null || !string.Equals(_vm.SelectedChannel.Key, channelKey, StringComparison.OrdinalIgnoreCase)) return;
                if (_playSequence != seq) return;
                PlayCurrentMirror(userInitiated: false);
            });
        });
    }

    private async Task RefreshRepoCategoriesAsync()
    {
        try
        {
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(12));
            var packs = await _playlistService.DiscoverRepoPacksAsync(cts.Token);
            if (packs == null || packs.Count == 0) return;

            await Dispatcher.InvokeAsync(() =>
            {
                var selectedId = _vm.SelectedPack?.Id;
                var selectedRel = _vm.SelectedPack?.RelativePath;
                var selectedUrl = _vm.SelectedPack?.Url;

                var existingKeys = new HashSet<string>(
                    _vm.Packs.Select(x => (x.RelativePath ?? x.Url ?? x.Id ?? "").Trim()).Where(x => x.Length > 0),
                    StringComparer.OrdinalIgnoreCase);

                // Curated category UI: keep the fixed category set (do not auto-add random repo packs).
                // Only update URLs for known categories if repo paths changed.
                foreach (var pack in packs)
                {
                    var match = _vm.Packs.FirstOrDefault(x =>
                        !string.IsNullOrWhiteSpace(pack.RelativePath) &&
                        string.Equals(x.RelativePath, pack.RelativePath, StringComparison.OrdinalIgnoreCase));
                    if (match == null) continue;
                    if (!string.IsNullOrWhiteSpace(pack.Url) && !string.Equals(match.Url, pack.Url, StringComparison.OrdinalIgnoreCase))
                        match.Url = pack.Url;
                }

                if (_vm.SelectedPack == null)
                {
                    _vm.SelectedPack = _vm.Packs.FirstOrDefault(x => string.Equals(x.Id, selectedId, StringComparison.OrdinalIgnoreCase))
                        ?? _vm.Packs.FirstOrDefault(x => string.Equals(x.RelativePath, selectedRel, StringComparison.OrdinalIgnoreCase))
                        ?? _vm.Packs.FirstOrDefault(x => string.Equals(x.Url, selectedUrl, StringComparison.OrdinalIgnoreCase))
                        ?? _vm.Packs.FirstOrDefault();
                }
            });
        }
        catch (Exception ex)
        {
            LogUi($"Repo category discovery failed: {ex.Message}");
        }
    }

    private void PersistState()
    {
        try
        {
            ApplySettingsFromUi();
            _state.LastPackId = _currentSourceMode == "custom" ? "custom" : _vm.SelectedPack?.Id;
            _state.LastChannelKey = _vm.SelectedChannel?.Key;
            _state.LastCustomPlaylistSource = !string.IsNullOrWhiteSpace(_currentCustomSource)
                ? _currentCustomSource
                : (CustomSourceBox.Text ?? "").Trim();
            _state.Volume = _mediaPlayer != null ? _mediaPlayer.Volume : (int)VolumeSlider.Value;
            _state.Muted = _mediaPlayer?.Mute ?? false;
            _state.FilterMode = _vm.FilterMode;
            _state.LastGroupFilter = _vm.SelectedGroup;
            _state.SortMode = _vm.SortMode;
            _state.HideFailedChannels = _vm.HideFailedChannels;
            _state.RadioMode = _radioMode;
            _state.VideoAspectRatio = (AspectRatioCombo?.SelectedItem as System.Windows.Controls.ComboBoxItem)?.Content?.ToString() ?? "Default";
            _state.PlaybackSpeed = (PlaybackSpeedCombo?.SelectedItem as System.Windows.Controls.ComboBoxItem)?.Content?.ToString() ?? "1x";
            _state.AudioDelayMs = _audioDelayMs;
            _state.SubtitleDelayMs = _subtitleDelayMs;
            _state.FavoriteKeys = _vm.FavoriteKeys.ToList();
            _state.RecentKeys = _vm.RecentKeys.Take(40).ToList();
            _state.CustomPlaylists = _vm.CustomPlaylists
                .Where(x => !string.IsNullOrWhiteSpace(x.Source))
                .Select(x => new SavedPlaylistSource { Name = (x.Name ?? "").Trim(), Source = x.Source.Trim() })
                .ToList();
            _state.AppLanguage = _vm.Ui.Lang;
            _stateService.Save(_state);
        }
        catch
        {
            // ignore
        }
    }

    private void MainWindow_Closed(object? sender, EventArgs e)
    {
        try
        {
            _uiTimer.Stop();
            PersistState();
            _mediaPlayer?.Stop();
            _currentMedia?.Dispose();
            _currentMedia = null;
            _mediaPlayer?.Dispose();
            _libVlc?.Dispose();
        }
        catch { }
    }
}
