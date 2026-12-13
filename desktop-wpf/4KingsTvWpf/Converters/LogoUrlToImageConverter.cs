using System.Collections.Concurrent;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Threading;
using System.Windows.Data;
using System.Windows.Media.Imaging;

namespace FourKingsTvWpf.Converters;

public class LogoUrlToImageConverter : IValueConverter
{
    private static readonly ConcurrentDictionary<string, BitmapImage?> _cache = new(StringComparer.OrdinalIgnoreCase);
    private static readonly HttpClient _http = CreateHttp();
    // Limit concurrent logo downloads so fast scrolling doesn't starve the threadpool / hang the app.
    private static readonly SemaphoreSlim _downloadGate = new(2, 2);

    private static HttpClient CreateHttp()
    {
        var http = new HttpClient { Timeout = TimeSpan.FromSeconds(4) };
        try { http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.60"); } catch { }
        return http;
    }

    public object? Convert(object value, Type targetType, object parameter, CultureInfo culture)
    {
        var url = (value as string)?.Trim();
        if (string.IsNullOrWhiteSpace(url)) return null;
        if (_cache.TryGetValue(url, out var cached)) return cached;

        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri))
        {
            _cache[url] = null;
            return null;
        }
        if (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps)
        {
            _cache[url] = null;
            return null;
        }

        // If too many downloads are in flight (fast scroll), skip for now.
        // Do NOT cache null here so a future rebind can retry.
        if (!_downloadGate.Wait(0))
            return null;

        try
        {
            if (_cache.TryGetValue(url, out cached)) return cached;

            using var req = new HttpRequestMessage(HttpMethod.Get, uri);
            using var resp = _http.Send(req, HttpCompletionOption.ResponseContentRead);
            if (!resp.IsSuccessStatusCode)
            {
                _cache[url] = null;
                return null;
            }

            var bytes = resp.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult();
            if (bytes.Length == 0 || bytes.Length > 1024 * 1024) // skip huge/bad images
            {
                _cache[url] = null;
                return null;
            }

            using var ms = new MemoryStream(bytes);
            var bmp = new BitmapImage();
            bmp.BeginInit();
            bmp.StreamSource = ms;
            bmp.DecodePixelWidth = 64;
            bmp.CacheOption = BitmapCacheOption.OnLoad;
            bmp.CreateOptions = BitmapCreateOptions.IgnoreColorProfile;
            bmp.EndInit();
            bmp.Freeze();

            if (_cache.Count > 600)
            {
                foreach (var k in _cache.Keys.Take(100))
                    _cache.TryRemove(k, out _);
            }

            _cache[url] = bmp;
            return bmp;
        }
        catch
        {
            // Cache null for broken URLs to avoid repeated retries.
            _cache[url] = null;
            return null;
        }
        finally
        {
            try { _downloadGate.Release(); } catch { }
        }
    }

    public object ConvertBack(object value, Type targetType, object parameter, CultureInfo culture)
        => throw new NotSupportedException();
}
