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

public class EpgProgramItem
{
    public DateTimeOffset Start { get; set; }
    public DateTimeOffset End { get; set; }
    public string Title { get; set; } = "";
    public string Description { get; set; } = "";
    public bool IsNow { get; set; }
    public string TimeRange => $"{Start.ToLocalTime():HH:mm}-{End.ToLocalTime():HH:mm}";
    public string Display => IsNow ? $"▶ {TimeRange}  {Title}" : $"{TimeRange}  {Title}";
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
    private sealed record EpgProgramEntry(DateTimeOffset Start, DateTimeOffset End, string Title, string Description);

    private readonly HttpClient _http;
    private readonly string _cacheDir;
    private readonly Dictionary<string, string> _channelIdByKey = new(StringComparer.OrdinalIgnoreCase);
    private readonly Dictionary<string, List<EpgProgramEntry>> _programsByChannel = new(StringComparer.OrdinalIgnoreCase);
    private DateTimeOffset _loadedAt;

    public EpgService(HttpClient? httpClient = null)
    {
        _http = httpClient ?? new HttpClient { Timeout = TimeSpan.FromSeconds(45) };
        if (!_http.DefaultRequestHeaders.UserAgent.Any())
            _http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.61");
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
        var mergedPrograms = new Dictionary<string, List<EpgProgramEntry>>(StringComparer.OrdinalIgnoreCase);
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

        EpgProgramEntry? nowItem = null;
        EpgProgramEntry? nextItem = null;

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
        if (nowItem != null)
        {
            var total = (nowItem.End - nowItem.Start).TotalSeconds;
            if (total > 0)
            {
                var elapsed = (t - nowItem.Start).TotalSeconds;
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

    public IReadOnlyList<EpgProgramItem> GetSchedule(Channel channel, DateTimeOffset? now = null, int maxItems = 20)
    {
        if (channel == null || _programsByChannel.Count == 0) return Array.Empty<EpgProgramItem>();
        var t = now ?? DateTimeOffset.UtcNow;
        var channelId = ResolveChannelId(channel);
        if (string.IsNullOrWhiteSpace(channelId)) return Array.Empty<EpgProgramItem>();
        if (!_programsByChannel.TryGetValue(channelId, out var list) || list.Count == 0) return Array.Empty<EpgProgramItem>();

        var result = new List<EpgProgramItem>(maxItems);
        // Include currently airing (if any) and then upcoming programs.
        for (int i = 0; i < list.Count && result.Count < maxItems; i++)
        {
            var p = list[i];
            var isNow = p.Start <= t && t < p.End;
            var isUpcoming = p.Start >= t;
            if (!isNow && !isUpcoming) continue;
            result.Add(new EpgProgramItem
            {
                Start = p.Start,
                End = p.End,
                Title = p.Title,
                Description = p.Description,
                IsNow = isNow
            });
        }

        // If nothing upcoming, show last few recent programs (helpful for stale/offset EPG).
        if (result.Count == 0)
        {
            for (int i = Math.Max(0, list.Count - Math.Min(maxItems, 10)); i < list.Count; i++)
            {
                var p = list[i];
                result.Add(new EpgProgramItem { Start = p.Start, End = p.End, Title = p.Title, Description = p.Description, IsNow = false });
            }
        }

        return result;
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

            // Parse before replacing the cache so a broken download cannot overwrite a good guide.
            XDocument doc;
            await using (var fs = IOFile.OpenRead(tmp))
            {
                doc = await ParseXmltvStreamAsync(fs, cachePath.EndsWith(".gz", StringComparison.OrdinalIgnoreCase), ct);
            }
            IOFile.Move(tmp, cachePath, overwrite: true);
            return doc;
        }
        catch
        {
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
        Dictionary<string, List<EpgProgramEntry>> mergedPrograms)
    {
        foreach (var ch in doc.Descendants("channel"))
        {
            var id = (string?)ch.Attribute("id") ?? "";
            if (string.IsNullOrWhiteSpace(id)) continue;

            foreach (var key in IdKeys(id))
                mergedIds.TryAdd(key, id);

            foreach (var dn in ch.Elements("display-name"))
            {
                var name = (dn.Value ?? "").Trim();
                if (string.IsNullOrWhiteSpace(name)) continue;
                foreach (var key in NameKeys(name))
                    mergedIds.TryAdd(key, id);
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

            var desc = (p.Element("desc")?.Value ?? "").Trim();
            var subTitle = (p.Element("sub-title")?.Value ?? "").Trim();
            if (string.IsNullOrWhiteSpace(desc)) desc = subTitle;
            else if (!string.IsNullOrWhiteSpace(subTitle) && !desc.Contains(subTitle, StringComparison.OrdinalIgnoreCase))
                desc = subTitle + " — " + desc;
            if (desc.Length > 800) desc = desc.Substring(0, 800).TrimEnd() + "…";

            if (!mergedPrograms.TryGetValue(chId, out var list))
            {
                list = new List<EpgProgramEntry>();
                mergedPrograms[chId] = list;
            }
            list.Add(new EpgProgramEntry(start, end, title, desc));
        }
    }

    public string GetMatchDebug(Channel channel)
    {
        if (channel == null) return "channel=null";
        if (_programsByChannel.Count == 0) return "epg-not-loaded";
        var id = ResolveChannelId(channel);
        if (string.IsNullOrWhiteSpace(id)) return "no-match";
        var count = _programsByChannel.TryGetValue(id, out var list) ? list.Count : 0;
        return $"matched:{id} ({count} programs)";
    }

    private string? ResolveChannelId(Channel channel)
    {
        var tvg = (channel.TvgId ?? "").Trim();
        if (!string.IsNullOrWhiteSpace(tvg))
        {
            foreach (var key in IdKeys(tvg))
            {
                if (_channelIdByKey.TryGetValue(key, out var id1)) return id1;
            }
            if (_programsByChannel.ContainsKey(tvg)) return tvg;
        }

        var name = (channel.Name ?? "").Trim();
        foreach (var key in NameKeys(name))
        {
            if (_channelIdByKey.TryGetValue(key, out var id2)) return id2;
        }

        return null;
    }

    private string GetCachePath(string url)
    {
        var ext = url.EndsWith(".gz", StringComparison.OrdinalIgnoreCase) ? ".xml.gz" : ".xml";
        return IOPath.Combine(_cacheDir, "epg_" + StableHash(url) + ext);
    }

    private static IEnumerable<string> IdKeys(string id)
    {
        var raw = (id ?? "").Trim().ToLowerInvariant();
        if (!string.IsNullOrWhiteSpace(raw)) yield return "id:" + raw;
        var norm = Norm(id);
        if (!string.IsNullOrWhiteSpace(norm)) yield return "idn:" + norm;
    }

    private static IEnumerable<string> NameKeys(string name)
    {
        var n = Norm(name);
        if (!string.IsNullOrWhiteSpace(n)) yield return "name:" + n;

        var c = CleanName(name);
        if (!string.IsNullOrWhiteSpace(c)) yield return "namec:" + c;

        // also a loose variant without spaces
        if (!string.IsNullOrWhiteSpace(c))
        {
            var compact = c.Replace(" ", "");
            if (compact.Length >= 3) yield return "namex:" + compact;
        }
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

    private static string CleanName(string s)
    {
        s = (s ?? "").Trim().ToLowerInvariant();
        s = Regex.Replace(s, @"\[[^\]]*\]|\([^\)]*\)", " "); // remove bracket tags
        s = Regex.Replace(s, @"^[a-z]{2,3}\s*[:\|]\s*", " "); // drop common prefixes like "us:" / "uk|"
        s = Regex.Replace(s, @"\b(uhd|fhd|hd|sd|4k|8k|hevc|h264|h265|hq|lq)\b", " ");
        s = Regex.Replace(s, @"[^a-z0-9\u0600-\u06FF]+", " "); // keep latin/digits/persian letters
        s = Regex.Replace(s, @"\s+", " ").Trim();
        return s;
    }

    private static bool TryParseXmltvTime(string? value, out DateTimeOffset dto)
    {
        dto = default;
        if (string.IsNullOrWhiteSpace(value)) return false;
        value = value.Trim();

        var m = Regex.Match(value, @"^(\d{12})(\d{2})?\s*([+-])(\d{2})(\d{2})$");
        if (m.Success)
        {
            // Seconds are optional in XMLTV.
            var dtPart = m.Groups[1].Value + (m.Groups[2].Success ? m.Groups[2].Value : "00");
            var sign = m.Groups[3].Value;
            var hh = m.Groups[4].Value;
            var mm = m.Groups[5].Value;
            var normalized = $"{dtPart} {sign}{hh}:{mm}";
            if (DateTimeOffset.TryParseExact(normalized, "yyyyMMddHHmmss zzz", CultureInfo.InvariantCulture, DateTimeStyles.None, out dto))
                return true;
        }

        if (DateTime.TryParseExact(value, new[] { "yyyyMMddHHmmss", "yyyyMMddHHmm" }, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal, out var dt))
        {
            dto = new DateTimeOffset(dt, TimeSpan.Zero);
            return true;
        }
        return DateTimeOffset.TryParse(value, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out dto);
    }
}
