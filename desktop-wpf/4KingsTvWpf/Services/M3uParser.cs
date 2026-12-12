using System.Text.RegularExpressions;
using FourKingsTvWpf.Models;

namespace FourKingsTvWpf.Services;

public static class M3uParser
{
    private static readonly Regex AttrRegex = new(@"([A-Za-z0-9\-]+)=""(.*?)""", RegexOptions.Compiled);

    public static List<Channel> Parse(string content)
    {
        var channels = new List<Channel>();
        if (string.IsNullOrWhiteSpace(content)) return channels;

        // Strip UTF-8 BOM / zero-width chars that can break first-line parsing.
        content = content.TrimStart('\uFEFF', '\u200B');

        var lines = content.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n');
        Channel? current = null;

        foreach (var raw in lines)
        {
            var line = raw.Trim().TrimStart('\uFEFF', '\u200B');
            if (string.IsNullOrEmpty(line)) continue;

            if (line.StartsWith("#EXTINF", StringComparison.OrdinalIgnoreCase))
            {
                current = ParseExtInf(line);
                continue;
            }

            if (line.StartsWith("#")) continue;

            if (current == null)
            {
                // URL line without EXTINF; create minimal channel.
                current = new Channel { Name = line, Group = "Other" };
            }

            if (Uri.TryCreate(line, UriKind.Absolute, out var uri) &&
                (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps || uri.Scheme == "rtsp" || uri.Scheme == "rtmp"))
            {
                current.Urls.Add(line);
                // Merge duplicates by name+group+first URL identity.
                var existing = channels.FirstOrDefault(c =>
                    string.Equals(c.Name, current.Name, StringComparison.OrdinalIgnoreCase) &&
                    string.Equals(c.Group, current.Group, StringComparison.OrdinalIgnoreCase));
                if (existing == null)
                {
                    channels.Add(current);
                }
                else
                {
                    foreach (var u in current.Urls)
                    {
                        if (!existing.Urls.Contains(u)) existing.Urls.Add(u);
                    }
                    if (string.IsNullOrWhiteSpace(existing.LogoUrl)) existing.LogoUrl = current.LogoUrl;
                    if (string.IsNullOrWhiteSpace(existing.TvgId)) existing.TvgId = current.TvgId;
                    if (string.IsNullOrWhiteSpace(existing.Quality)) existing.Quality = current.Quality;
                }

                current = null;
            }
        }

        return channels;
    }

    private static Channel ParseExtInf(string line)
    {
        var attrs = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (Match m in AttrRegex.Matches(line))
        {
            attrs[m.Groups[1].Value] = m.Groups[2].Value;
        }

        var name = line;
        var comma = line.LastIndexOf(',');
        if (comma >= 0 && comma + 1 < line.Length)
            name = line[(comma + 1)..].Trim();
        if (string.IsNullOrWhiteSpace(name))
            name = attrs.TryGetValue("tvg-name", out var tvgName) ? tvgName : "Unknown";

        attrs.TryGetValue("group-title", out var group);
        attrs.TryGetValue("tvg-logo", out var logo);
        attrs.TryGetValue("tvg-id", out var tvgId);

        var quality = InferQuality(name);
        return new Channel
        {
            Name = name,
            Group = string.IsNullOrWhiteSpace(group) ? "Other" : group!,
            LogoUrl = logo ?? "",
            TvgId = tvgId ?? "",
            Quality = quality
        };
    }

    private static string InferQuality(string name)
    {
        var n = name.ToUpperInvariant();
        if (n.Contains("4K") || n.Contains("2160")) return "4K";
        if (n.Contains("1080") || n.Contains("FHD")) return "FHD";
        if (n.Contains("720") || n.Contains("HD")) return "HD";
        if (n.Contains("480") || n.Contains("SD")) return "SD";
        return "";
    }
}
