using System.IO;
using System.Windows;
using System.Windows.Threading;

namespace FourKingsTvWpf;

public partial class App : Application
{
    private DateTime _lastCrashDialogUtc = DateTime.MinValue;

    protected override void OnStartup(StartupEventArgs e)
    {
        DispatcherUnhandledException += App_DispatcherUnhandledException;
        AppDomain.CurrentDomain.UnhandledException += CurrentDomain_UnhandledException;
        TaskScheduler.UnobservedTaskException += TaskScheduler_UnobservedTaskException;
        base.OnStartup(e);
    }

    private void App_DispatcherUnhandledException(object sender, DispatcherUnhandledExceptionEventArgs e)
    {
        try { LogCrash("DispatcherUnhandledException", e.Exception); } catch { }
        e.Handled = true;

        // Avoid dialog spam when the same issue repeats (e.g. clicking a broken control).
        var now = DateTime.UtcNow;
        if ((now - _lastCrashDialogUtc).TotalSeconds < 30) return;
        _lastCrashDialogUtc = now;
        try
        {
            MessageBox.Show(
                "Something went wrong, but the app will try to keep running.\n\n" +
                e.Exception.Message +
                "\n\nDetails were saved to app.log in the settings folder.",
                "4Kings TV - Error",
                MessageBoxButton.OK,
                MessageBoxImage.Warning);
        }
        catch { }
    }

    private void CurrentDomain_UnhandledException(object sender, UnhandledExceptionEventArgs e)
    {
        try { LogCrash("UnhandledException", e.ExceptionObject as Exception); } catch { }
    }

    private void TaskScheduler_UnobservedTaskException(object? sender, UnobservedTaskExceptionEventArgs e)
    {
        try { LogCrash("UnobservedTaskException", e.Exception); } catch { }
        try { e.SetObserved(); } catch { }
    }

    private static void LogCrash(string kind, Exception? ex)
    {
        try
        {
            var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "4KingsTV-WPF");
            Directory.CreateDirectory(dir);
            var path = Path.Combine(dir, "app.log");
            var line = $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] {kind}: {ex}\n";
            File.AppendAllText(path, line);
        }
        catch { }
    }
}
