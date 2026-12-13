using System.Collections.Concurrent;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Windows.Data;
using System.Windows.Media.Imaging;

namespace FourKingsTvWpf.Converters;

public class LogoUrlToImageConverter : IValueConverter
{
    private static readonly ConcurrentDictionary<string, BitmapImage?> _cache = new(StringComparer.OrdinalIgnoreCase);
    private static readonly HttpClient _http = CreateHttp();

    private static HttpClient CreateHttp()
    {
        var http = new HttpClient { Timeout = TimeSpan.FromSeconds(8) };
        try { http.DefaultRequestHeaders.UserAgent.ParseAdd("4KingsTV-WPF/0.59"); } catch { }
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

        try
        {
            // Download on background thread (binding uses IsAsync=True) then decode+freeze.
            using var resp = _http.GetAsync(uri).GetAwaiter().GetResult();
            if (!resp.IsSuccessStatusCode)
            {
                _cache[url] = null;
                return null;
            }
            var bytes = resp.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult();
            if (bytes.Length == 0)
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

            // Simple cap to avoid unbounded memory growth.
            if (_cache.Count > 500)
            {
                foreach (var k in _cache.Keys.Take(100))
                    _cache.TryRemove(k, out _);
            }

            _cache[url] = bmp;
            return bmp;
        }
        catch
        {
            _cache[url] = null;
            return null;
        }
    }

    public object ConvertBack(object value, Type targetType, object parameter, CultureInfo culture)
        => throw new NotSupportedException();
}
