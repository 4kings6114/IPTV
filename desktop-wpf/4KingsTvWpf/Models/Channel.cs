using System.ComponentModel;
using System.Runtime.CompilerServices;

namespace FourKingsTvWpf.Models;

public class Channel : INotifyPropertyChanged
{
    private bool _isFavorite;
    private bool _isPlaying;
    private string _epgNow = "";
    private string _epgNext = "";
    private string _lastError = "";

    public string Name { get; set; } = "";
    public string Group { get; set; } = "Other";
    public string LogoUrl { get; set; } = "";
    public string TvgId { get; set; } = "";
    public string Quality { get; set; } = "";
    public List<string> Urls { get; set; } = new();

    public string PrimaryUrl => Urls.FirstOrDefault() ?? "";
    public string Display => string.IsNullOrWhiteSpace(Quality) ? Name : $"{Name} ({Quality})";

    public bool IsFavorite
    {
        get => _isFavorite;
        set { _isFavorite = value; OnPropertyChanged(); OnPropertyChanged(nameof(FavoriteGlyph)); }
    }

    public bool IsPlaying
    {
        get => _isPlaying;
        set { _isPlaying = value; OnPropertyChanged(); OnPropertyChanged(nameof(PlayingGlyph)); }
    }

    public string EpgNow
    {
        get => _epgNow;
        set { _epgNow = value ?? ""; OnPropertyChanged(); OnPropertyChanged(nameof(HasEpgNow)); OnPropertyChanged(nameof(EpgNowDisplay)); }
    }

    public string EpgNext
    {
        get => _epgNext;
        set { _epgNext = value ?? ""; OnPropertyChanged(); OnPropertyChanged(nameof(HasEpgNext)); }
    }

    public bool HasEpgNow => !string.IsNullOrWhiteSpace(_epgNow);
    public bool HasEpgNext => !string.IsNullOrWhiteSpace(_epgNext);
    public string EpgNowDisplay => string.IsNullOrWhiteSpace(_epgNow) ? "" : $"Now: {_epgNow}";

    public string LastError
    {
        get => _lastError;
        set
        {
            _lastError = value ?? "";
            OnPropertyChanged();
            OnPropertyChanged(nameof(HasLastError));
            OnPropertyChanged(nameof(LastErrorShort));
        }
    }

    public bool HasLastError => !string.IsNullOrWhiteSpace(_lastError);
    public string LastErrorShort
    {
        get
        {
            var s = (_lastError ?? "").Trim();
            if (string.IsNullOrWhiteSpace(s)) return "";
            return s.Length <= 70 ? s : s.Substring(0, 67) + "...";
        }
    }

    public string FavoriteGlyph => IsFavorite ? "★" : "";
    public string PlayingGlyph => IsPlaying ? "▶" : "";

    public string Key
    {
        get
        {
            var id = (TvgId ?? "").Trim();
            if (!string.IsNullOrWhiteSpace(id))
                return "tvg:" + id.ToLowerInvariant();
            return $"name:{(Name ?? "").Trim().ToLowerInvariant()}|group:{(Group ?? "").Trim().ToLowerInvariant()}";
        }
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? name = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}
