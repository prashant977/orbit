using System.ComponentModel;
using System.Diagnostics;
using System.Security.Principal;

namespace Orbit;

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        ApplicationConfiguration.Initialize();
        if (!args.Contains(Admin.Flag) && Admin.Wanted(Settings.Load()) && !Admin.IsElevated && Admin.Relaunch())
            return;
        Mutex? one = null;
        var first = false;
        try
        {
            one = new Mutex(true, @"Local\OrbitDesktopApp", out first);
        }
        catch (UnauthorizedAccessException)
        {
            // The one that is running has administrator rights and this one has not.
        }
        using (one)
        {
            if (!first)
            {
                MessageBox.Show("Orbit is already running. Look for its icon near the clock.", "Orbit");
                return;
            }
            if (Engine.FindPython(args) is not { } python)
            {
                MessageBox.Show("Orbit's engine was not found next to the app. Install Orbit again. In a source checkout, create "
                    + ".venv first (see clients\\windows\\README.md).", "Orbit", MessageBoxButtons.OK, MessageBoxIcon.Error);
                return;
            }
            Application.Run(new PanelForm(python));
        }
        Updater.Install(); // after the mutex: the setup waits for Orbit to be closed
    }

    /// <summary>Opens a web page in the user's browser, without passing on administrator rights.</summary>
    public static void Browse(string url)
    {
        var explorer = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), "explorer.exe");
        try
        {
            Process.Start(new ProcessStartInfo(explorer, $"\"{url}\"") { UseShellExecute = false })?.Dispose();
        }
        catch (Win32Exception)
        {
            MessageBox.Show("Open this page in your browser:\n" + url, "Orbit");
        }
    }
}

/// <summary>
/// Running with administrator rights, so Orbit can also work in windows that have them. Windows asked for this once,
/// when Orbit was installed: the setup made a task that starts this program with them. Only from Program Files, where
/// nobody without those rights can swap the program for another.
/// </summary>
internal static class Admin
{
    public const string Flag = "--admin", Task = "Orbit (administrator)";

    public static bool IsElevated
    {
        get
        {
            using var me = WindowsIdentity.GetCurrent();
            return new WindowsPrincipal(me).IsInRole(WindowsBuiltInRole.Administrator);
        }
    }

    public static bool Installed
    {
        get
        {
            var programs = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
            return programs.Length > 0 && AppContext.BaseDirectory.StartsWith(programs + @"\", StringComparison.OrdinalIgnoreCase);
        }
    }

    /// <summary>The user's choice in Settings, else the one made in the setup.</summary>
    public static bool Wanted(Settings settings) => Installed && (settings.Admin ?? TaskExists);

    private static bool TaskExists => Schtasks("/query", "/tn", Task) == 0;

    /// <summary>Starts Orbit again with administrator rights. False: go on without them.</summary>
    public static bool Relaunch()
    {
        if (Schtasks("/run", "/tn", Task) == 0)
            return true;
        try
        {
            Process.Start(new ProcessStartInfo(Environment.ProcessPath!, Flag) { UseShellExecute = true, Verb = "runas" })?.Dispose();
            return true;
        }
        catch (Win32Exception)
        {
            return false; // the user said no
        }
    }

    private static int Schtasks(params string[] args)
    {
        var info = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "schtasks.exe"))
        {
            UseShellExecute = false,
            CreateNoWindow = true,
        };
        foreach (var arg in args)
            info.ArgumentList.Add(arg);
        try
        {
            using var p = Process.Start(info)!;
            return p.WaitForExit(10000) ? p.ExitCode : -1;
        }
        catch (Win32Exception)
        {
            return -1;
        }
    }
}
