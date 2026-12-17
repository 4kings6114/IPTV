using System.ComponentModel;
using System.Runtime.CompilerServices;

namespace FourKingsTvWpf.Models;

public class SavedPlaylistSource : INotifyPropertyChanged
{
    private string _name = "";
    private string _source = "";

    public string Name
    {
        get => _name;
        set { _name = value; OnPropertyChanged(); }
    }

    public string Source
    {
        get => _source;
        set { _source = value; OnPropertyChanged(); }
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? name = null)
        => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}
