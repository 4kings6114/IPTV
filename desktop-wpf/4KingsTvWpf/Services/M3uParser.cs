using System.Text.RegularExpressions;
using FourKingsTvWpf.Models;

namespace FourKingsTvWpf.Services;

public class M3uParseResult
{
    public List<Channel> Channels { get; set; } = new();
    public List<string> EpgUrls { get; set; } = new();
}

public static class M3uParser
{
    private static readonly Regex AttrRegex = new(@"([A-Za-z0-9\-]+)=""(.*?)""", RegexOptions.Compiled);

    public static List<Channel> Parse(string content) => ParseWithMetadata(content).Channels;

    public static M3uParseResult ParseWithMetadata(string content)
    {
        var result = new M3uParseResult();
        if (string.IsNullOrWhiteSpace(content)) return result;

        // Strip UTF-8 BOM / zero-width chars that can break first-line parsing.
        content = content.TrimStart('\uFEFF', '\u200B');

        var lines = content.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n');
        Channel? current = null;
        var byIdentity = new Dictionary<(string Name, string Group), Channel>();

        foreach (var raw in lines)
        {
            var line = raw.Trim().TrimStart('\uFEFF', '\u200B');
            if (string.IsNullOrEmpty(line)) continue;

            if (line.StartsWith("#EXTM3U", StringComparison.OrdinalIgnoreCase))
            {
                foreach (var epgUrl in ExtractEpgUrls(line))
                {
                    if (!result.EpgUrls.Contains(epgUrl, StringComparer.OrdinalIgnoreCase))
                        result.EpgUrls.Add(epgUrl);
                }
                continue;
            }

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
                // Merge duplicates by name+group identity; indexed so large playlists stay fast.
                var identity = (current.Name.ToUpperInvariant(), current.Group.ToUpperInvariant());
                if (!byIdentity.TryGetValue(identity, out var existing))
                {
                    byIdentity[identity] = current;
                    result.Channels.Add(current);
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

        return result;
    }

    private static IEnumerable<string> ExtractEpgUrls(string extm3uLine)
    {
        var attrs = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (Match m in AttrRegex.Matches(extm3uLine))
            attrs[m.Groups[1].Value] = m.Groups[2].Value;

        string? raw = null;
        if (attrs.TryGetValue("url-tvg", out var u1) && !string.IsNullOrWhiteSpace(u1)) raw = u1;
        else if (attrs.TryGetValue("x-tvg-url", out var u2) && !string.IsNullOrWhiteSpace(u2)) raw = u2;
        if (string.IsNullOrWhiteSpace(raw)) yield break;

        foreach (var part in raw.Split(new[] { ',', ';', '|' }, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            if (Uri.TryCreate(part, UriKind.Absolute, out var uri) &&
                (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps))
            {
                yield return part;
            }
        }
    }

    private static Channel ParseExtInf(string line)
    {
        var attrs = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (Match m in AttrRegex.Matches(line))
        {
            attrs[m.Groups[1].Value] = m.Groups[2].Value;
        }

        var name = line;
        var comma = FindTitleSeparator(line);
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

    // The title starts after the first comma outside quoted attributes, so it may contain commas itself.
    private static int FindTitleSeparator(string line)
    {
        var quoted = false;
        for (var i = 0; i < line.Length; i++)
        {
            if (line[i] == '"') quoted = !quoted;
            else if (line[i] == ',' && !quoted) return i;
        }
        return line.LastIndexOf(',');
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
