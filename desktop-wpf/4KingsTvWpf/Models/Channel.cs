namespace FourKingsTvWpf.Models;

public class Channel
{
    public string Name { get; set; } = "";
    public string Group { get; set; } = "Other";
    public string LogoUrl { get; set; } = "";
    public string TvgId { get; set; } = "";
    public string Quality { get; set; } = "";
    public List<string> Urls { get; set; } = new();

    public string PrimaryUrl => Urls.FirstOrDefault() ?? "";
    public string Display => string.IsNullOrWhiteSpace(Quality) ? Name : $"{Name} ({Quality})";
}
