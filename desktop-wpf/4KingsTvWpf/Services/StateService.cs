using System.IO;
using IOPath = System.IO.Path;
using IOFile = System.IO.File;
using IODirectory = System.IO.Directory;
using System.Text.Json;
using FourKingsTvWpf.Models;

namespace FourKingsTvWpf.Services;

public class StateService
{
    private readonly string _path;
    private readonly JsonSerializerOptions _jsonOptions = new() { WriteIndented = true };

    public StateService()
    {
        var dir = IOPath.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF");
        IODirectory.CreateDirectory(dir);
        _path = IOPath.Combine(dir, "state.json");
    }

    public AppState Load()
    {
        try
        {
            if (!IOFile.Exists(_path)) return new AppState();
            var json = IOFile.ReadAllText(_path);
            return JsonSerializer.Deserialize<AppState>(json, _jsonOptions) ?? new AppState();
        }
        catch
        {
            return new AppState();
        }
    }

    public void Save(AppState state)
    {
        try
        {
            var tmp = _path + ".tmp";
            IOFile.WriteAllText(tmp, JsonSerializer.Serialize(state, _jsonOptions));
            IOFile.Move(tmp, _path, overwrite: true);
        }
        catch
        {
            // MVP: ignore persistence errors
        }
    }
}
