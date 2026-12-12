using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Net.Http;
using System.Text;
using System.Text.RegularExpressions;
using System.Xml.Linq;
using FourKingsTvWpf.Models;

namespace FourKingsTvWpf.Services;

public class EpgNowNext
{
    public string NowTitle { get; set; } = "";
    public string NextTitle { get; set; } = "";
    public DateTimeOffset? NowStart { get; set; }
    public DateTimeOffset? NowEnd { get; set; }
    public DateTimeOffset? NextStart { get; set; }
    public bool HasAny => !string.IsNullOrWhiteSpace(NowTitle) || !string.IsNullOrWhiteSpace(NextTitle);
}

public class EpgService
{
    private readonly HttpClient _http;
    private readonly Dictionary<string, string> _channelIdByKey = new(StringComparer.OrdinalIgnoreCase);
    private readonly Dictionary<string, List<(DateTimeOffset Start, DateTimeOffset End, string Title)>> _programsByChannel = new(StringComparer.OrdinalIgnoreCase);
    private DateTimeOffset _loadedAt;

    public EpgService(HttpClient? httpClient = null)
    {
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(45) };
        if (!_http.DefaultRequestHeaders.UserAgent.Any())
            _http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.9");
    }

    public bool IsLoaded => _programsByChannel.Count > 0;
    public DateTimeOffset LoadedAt => _loadedAt;
    public int ChannelCount => _programsByChannel.Count;

    public async Task LoadAsync(string url, CancellationToken ct = default)
    {
        if (string.IsNullOrWhiteSpace(url)) throw new ArgumentException("EPG URL is empty.", nameof(url));

        using var resp = await _http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, ct);
        resp.EnsureSuccessStatusCode();
        await using var raw = await resp.Content.ReadAsStreamAsync(ct);
        Stream readStream = raw;
        GZipStream? gz = null;
        if (url.EndsWith(".gz", StringComparison.OrdinalIgnoreCase))
        {
            gz = new GZipStream(raw, CompressionMode.Decompress);
            readStream = gz;
        }

        XDocument doc;
        try
        {
            doc = await Task.Run(() => XDocument.Load(readStream, LoadOptions.None), ct);
        }
        finally
        {
            if (gz != null) await gz.DisposeAsync();
        }

        var idByKey = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var ch in doc.Descendants("channel"))
        {
            var id = (string?)ch.Attribute("id") ?? "";
            if (string.IsNullOrWhiteSpace(id)) continue;
            idByKey[Norm(id)] = id;
            foreach (var dn in ch.Elements("display-name"))
            {
                var name = (dn.Value ?? "").Trim();
                if (!string.IsNullOrWhiteSpace(name))
                    idByKey[Norm(name)] = id;
            }
        }

        var map = new Dictionary<string, List<(DateTimeOffset Start, DateTimeOffset End, string Title)>>(StringComparer.OrdinalIgnoreCase);
        foreach (var p in doc.Descendants("programme"))
        {
            var chId = ((string?)p.Attribute("channel") ?? "").Trim();
            var title = (p.Element("title")?.Value ?? "").Trim();
            if (string.IsNullOrWhiteSpace(chId) || string.IsNullOrWhiteSpace(title)) continue;

            if (!TryParseXmltvTime((string?)p.Attribute("start"), out var start)) continue;
            if (!TryParseXmltvTime((string?)p.Attribute("stop"), out var end)) end = start.AddMinutes(30);
            if (end <= start) end = start.AddMinutes(30);

            if (!map.TryGetValue(chId, out var list))
            {
                list = new List<(DateTimeOffset, DateTimeOffset, string)>();
                map[chId] = list;
            }
            list.Add((start, end, title));
        }

        foreach (var kv in map)
            kv.Value.Sort((a, b) => a.Start.CompareTo(b.Start));

        _channelIdByKey.Clear();
        foreach (var kv in idByKey) _channelIdByKey[kv.Key] = kv.Value;

        _programsByChannel.Clear();
        foreach (var kv in map) _programsByChannel[kv.Key] = kv.Value;
        _loadedAt = DateTimeOffset.UtcNow;
    }

    public EpgNowNext? GetNowNext(Channel channel, DateTimeOffset? now = null)
    {
        if (channel == null || _programsByChannel.Count == 0) return null;
        var t = now ?? DateTimeOffset.UtcNow;
        var channelId = ResolveChannelId(channel);
        if (string.IsNullOrWhiteSpace(channelId)) return null;
        if (!_programsByChannel.TryGetValue(channelId, out var list) || list.Count == 0) return null;

        (DateTimeOffset Start, DateTimeOffset End, string Title)? nowItem = null;
        (DateTimeOffset Start, DateTimeOffset End, string Title)? nextItem = null;

        // Linear scan is fine for MVP; lists are sorted.
        for (int i = 0; i < list.Count; i++)
        {
            var p = list[i];
            if (p.Start <= t && t < p.End)
            {
                nowItem = p;
                if (i + 1 < list.Count) nextItem = list[i + 1];
                break;
            }
            if (p.Start > t)
            {
                nextItem = p;
                break;
            }
        }

        if (nowItem == null && nextItem == null) return null;
        return new EpgNowNext
        {
            NowTitle = nowItem?.Title ?? "",
            NextTitle = nextItem?.Title ?? "",
            NowStart = nowItem?.Start,
            NowEnd = nowItem?.End,
            NextStart = nextItem?.Start
        };
    }

    private string? ResolveChannelId(Channel channel)
    {
        var tvg = (channel.TvgId ?? "").Trim();
        if (!string.IsNullOrWhiteSpace(tvg) && _channelIdByKey.TryGetValue(Norm(tvg), out var id1))
            return id1;
        if (!string.IsNullOrWhiteSpace(tvg) && _programsByChannel.ContainsKey(tvg))
            return tvg;

        var name = Norm(channel.Name ?? "");
        if (!string.IsNullOrWhiteSpace(name) && _channelIdByKey.TryGetValue(name, out var id2))
            return id2;

        // loose contains match (best-effort)
        if (!string.IsNullOrWhiteSpace(name))
        {
            foreach (var kv in _channelIdByKey)
            {
                if (name == kv.Key) return kv.Value;
            }
        }
        return null;
    }

    private static string Norm(string s)
    {
        s = (s ?? "").Trim().ToLowerInvariant();
        s = Regex.Replace(s, @"\s+", " ");
        return s;
    }

    private static bool TryParseXmltvTime(string? value, out DateTimeOffset dto)
    {
        dto = default;
        if (string.IsNullOrWhiteSpace(value)) return false;
        value = value.Trim();

        // Common XMLTV: 20261212180000 +0000 (no colon in tz)
        // Normalize to +00:00 for .NET parsing.
        var m = Regex.Match(value, @"^(\d{14})\s*([+-])(\d{2})(\d{2})$");
        if (m.Success)
        {
            var dtPart = m.Groups[1].Value;
            var sign = m.Groups[2].Value;
            var hh = m.Groups[3].Value;
            var mm = m.Groups[4].Value;
            var normalized = $"{dtPart} {sign}{hh}:{mm}";
            if (DateTimeOffset.TryParseExact(normalized, "yyyyMMddHHmmss zzz", CultureInfo.InvariantCulture, DateTimeStyles.None, out dto))
                return true;
        }

        // Sometimes no timezone
        if (DateTime.TryParseExact(value, "yyyyMMddHHmmss", CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal, out var dt))
        {
            dto = new DateTimeOffset(dt, TimeSpan.Zero);
            return true;
        }
        return DateTimeOffset.TryParse(value, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out dto);
    }
}
