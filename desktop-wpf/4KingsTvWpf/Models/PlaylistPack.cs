namespace FourKingsTvWpf.Models;

public class PlaylistPack
{
    public string Id { get; set; } = "";
    public string Title { get; set; } = "";
    public string TitleEn { get; set; } = "";
    public string TitleFa { get; set; } = "";
    public string RelativePath { get; set; } = "";
    public string Url { get; set; } = "";
    public string IncludeGroupKeyword { get; set; } = "";
    public string ExcludeGroupKeyword { get; set; } = "";

    public void ApplyLanguage(string? lang)
    {
        var fa = string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase);
        if (fa && !string.IsNullOrWhiteSpace(TitleFa))
            Title = TitleFa;
        else if (!string.IsNullOrWhiteSpace(TitleEn))
            Title = TitleEn;
    }
}
