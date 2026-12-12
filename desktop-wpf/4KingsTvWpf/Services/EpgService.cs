using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Net.Http;
using System.Text;
using System.Text.RegularExpressions;
using System.Xml.Linq;
using FourKingsTvWpf.Models;
using IOPath = System.IO.Path;
using IOFile = System.IO.File;
using IODirectory = System.IO.Directory;

namespace FourKingsTvWpf.Services;

public class EpgNowNext
{
    public string NowTitle { get; set; } = "";
    public string NextTitle { get; set; } = "";
    public DateTimeOffset? NowStart { get; set; }
    public DateTimeOffset? NowEnd { get; set; }
    public DateTimeOffset? NextStart { get; set; }
    public DateTimeOffset? NextEnd { get; set; }
    public double? NowProgress01 { get; set; }
    public bool HasAny => !string.IsNullOrWhiteSpace(NowTitle) || !string.IsNullOrWhiteSpace(NextTitle);
}

public class EpgLoadResult
{
    public int SourcesLoaded { get; set; }
    public int SourcesFailed { get; set; }
    public int Channels { get; set; }
    public List<string> Warnings { get; set; } = new();
}

public class EpgService
{
    private readonly HttpClient _http;
    private readonly string _cacheDir;
    private readonly Dictionary<string, string> _channelIdByKey = new(StringComparer.OrdinalIgnoreCase);
    private readonly Dictionary<string, List<(DateTimeOffset Start, DateTimeOffset End, string Title)>> _programsByChannel = new(StringComparer.OrdinalIgnoreCase);
    private DateTimeOffset _loadedAt;

    public EpgService(HttpClient? httpClient = null)
    {
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(45) };
        if (!_http.DefaultRequestHeaders.UserAgent.Any())
            _http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.10");
        _cacheDir = IOPath.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF", "cache", "epg");
        try { IODirectory.CreateDirectory(_cacheDir); } catch { }
    }

    public bool IsLoaded => _programsByChannel.Count > 0;
    public DateTimeOffset LoadedAt => _loadedAt;
    public int ChannelCount => _programsByChannel.Count;

    public async Task<EpgLoadResult> LoadAsync(IEnumerable<string> urls, bool forceRefresh = false, CancellationToken ct = default)
    {
        var list = (urls ?? Array.Empty<string>())
            .Where(u => !string.IsNullOrWhiteSpace(u))
            .Select(u => u.Trim())
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();
        if (list.Count == 0) throw new ArgumentException("No EPG URLs configured.", nameof(urls));

        var mergedIds = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var mergedPrograms = new Dictionary<string, List<(DateTimeOffset Start, DateTimeOffset End, string Title)>>(StringComparer.OrdinalIgnoreCase);
        var result = new EpgLoadResult();

        foreach (var url in list)
        {
            try
            {
                var doc = await LoadXmltvDocAsync(url, forceRefresh, ct);
                MergeDoc(doc, mergedIds, mergedPrograms);
                result.SourcesLoaded++;
            }
            catch (Exception ex)
            {
                result.SourcesFailed++;
                result.Warnings.Add($"{ShortUrl(url)}: {ex.Message}");
            }
        }

        if (mergedPrograms.Count == 0)
            throw new InvalidOperationException("No EPG data could be loaded from the configured sources.");

        foreach (var kv in mergedPrograms)
            kv.Value.Sort((a, b) => a.Start.CompareTo(b.Start));

        _channelIdByKey.Clear();
        foreach (var kv in mergedIds) _channelIdByKey[kv.Key] = kv.Value;
        _programsByChannel.Clear();
        foreach (var kv in mergedPrograms) _programsByChannel[kv.Key] = kv.Value;
        _loadedAt = DateTimeOffset.UtcNow;
        result.Channels = _programsByChannel.Count;
        return result;
    }

    public async Task<EpgLoadResult> LoadAsync(string url, CancellationToken ct = default)
        => await LoadAsync(new[] { url }, forceRefresh: false, ct);

    public EpgNowNext? GetNowNext(Channel channel, DateTimeOffset? now = null)
    {
        if (channel == null || _programsByChannel.Count == 0) return null;
        var t = now ?? DateTimeOffset.UtcNow;
        var channelId = ResolveChannelId(channel);
        if (string.IsNullOrWhiteSpace(channelId)) return null;
        if (!_programsByChannel.TryGetValue(channelId, out var list) || list.Count == 0) return null;

        (DateTimeOffset Start, DateTimeOffset End, string Title)? nowItem = null;
        (DateTimeOffset Start, DateTimeOffset End, string Title)? nextItem = null;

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

        double? progress = null;
        if (nowItem.HasValue)
        {
            var total = (nowItem.Value.End - nowItem.Value.Start).TotalSeconds;
            if (total > 0)
            {
                var elapsed = (t - nowItem.Value.Start).TotalSeconds;
                progress = Math.Clamp(elapsed / total, 0, 1);
            }
        }

        return new EpgNowNext
        {
            NowTitle = nowItem?.Title ?? "",
            NextTitle = nextItem?.Title ?? "",
            NowStart = nowItem?.Start,
            NowEnd = nowItem?.End,
            NextStart = nextItem?.Start,
            NextEnd = nextItem?.End,
            NowProgress01 = progress
        };
    }

    private async Task<XDocument> LoadXmltvDocAsync(string url, bool forceRefresh, CancellationToken ct)
    {
        var cachePath = GetCachePath(url);
        if (!forceRefresh && IOFile.Exists(cachePath))
        {
            var age = DateTime.UtcNow - IOFile.GetLastWriteTimeUtc(cachePath);
            if (age <= TimeSpan.FromHours(6))
            {
                await using var fs = IOFile.OpenRead(cachePath);
                return await ParseXmltvStreamAsync(fs, cachePath.EndsWith(".gz", StringComparison.OrdinalIgnoreCase), ct);
            }
        }

        // Download to cache (or memory if cache write fails)
        try
        {
            using var resp = await _http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, ct);
            resp.EnsureSuccessStatusCode();
            await using var src = await resp.Content.ReadAsStreamAsync(ct);
            var tmp = cachePath + ".tmp";
            await using (var dst = IOFile.Create(tmp))
            {
                await src.CopyToAsync(dst, ct);
            }
            IOFile.Move(tmp, cachePath, overwrite: true);

            await using var fs = IOFile.OpenRead(cachePath);
            return await ParseXmltvStreamAsync(fs, cachePath.EndsWith(".gz", StringComparison.OrdinalIgnoreCase), ct);
        }
        catch
        {
            // fallback to stale cache if available
            if (IOFile.Exists(cachePath))
            {
                await using var fs = IOFile.OpenRead(cachePath);
                return await ParseXmltvStreamAsync(fs, cachePath.EndsWith(".gz", StringComparison.OrdinalIgnoreCase), ct);
            }
            throw;
        }
    }

    private static async Task<XDocument> ParseXmltvStreamAsync(Stream raw, bool isGzip, CancellationToken ct)
    {
        Stream readStream = raw;
        GZipStream? gz = null;
        if (isGzip)
        {
            gz = new GZipStream(raw, CompressionMode.Decompress);
            readStream = gz;
        }
        try
        {
            return await Task.Run(() => XDocument.Load(readStream, LoadOptions.None), ct);
        }
        finally
        {
            if (gz != null) await gz.DisposeAsync();
        }
    }

    private void MergeDoc(
        XDocument doc,
        Dictionary<string, string> mergedIds,
        Dictionary<string, List<(DateTimeOffset Start, DateTimeOffset End, string Title)>> mergedPrograms)
    {
        foreach (var ch in doc.Descendants("channel"))
        {
            var id = (string?)ch.Attribute("id") ?? "";
            if (string.IsNullOrWhiteSpace(id)) continue;
            mergedIds.TryAdd(Norm(id), id);
            foreach (var dn in ch.Elements("display-name"))
            {
                var name = (dn.Value ?? "").Trim();
                if (!string.IsNullOrWhiteSpace(name))
                    mergedIds.TryAdd(Norm(name), id);
            }
        }

        foreach (var p in doc.Descendants("programme"))
        {
            var chId = ((string?)p.Attribute("channel") ?? "").Trim();
            var title = (p.Element("title")?.Value ?? "").Trim();
            if (string.IsNullOrWhiteSpace(chId) || string.IsNullOrWhiteSpace(title)) continue;

            if (!TryParseXmltvTime((string?)p.Attribute("start"), out var start)) continue;
            if (!TryParseXmltvTime((string?)p.Attribute("stop"), out var end)) end = start.AddMinutes(30);
            if (end <= start) end = start.AddMinutes(30);

            if (!mergedPrograms.TryGetValue(chId, out var list))
            {
                list = new List<(DateTimeOffset, DateTimeOffset, string)>();
                mergedPrograms[chId] = list;
            }
            list.Add((start, end, title));
        }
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
        return null;
    }

    private string GetCachePath(string url)
    {
        var ext = url.EndsWith(".gz", StringComparison.OrdinalIgnoreCase) ? ".xml.gz" : ".xml";
        return IOPath.Combine(_cacheDir, "epg_" + StableHash(url) + ext);
    }

    private static string StableHash(string input)
    {
        unchecked
        {
            uint hash = 2166136261;
            foreach (var ch in input)
            {
                hash ^= ch;
                hash *= 16777619;
            }
            return hash.ToString("x8");
        }
    }

    private static string ShortUrl(string url)
    {
        try
        {
            var u = new Uri(url);
            return u.Host + u.AbsolutePath;
        }
        catch { return url; }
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

        if (DateTime.TryParseExact(value, "yyyyMMddHHmmss", CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal, out var dt))
        {
            dto = new DateTimeOffset(dt, TimeSpan.Zero);
            return true;
        }
        return DateTimeOffset.TryParse(value, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out dto);
    }
}
