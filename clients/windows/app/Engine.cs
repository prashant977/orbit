using System.Diagnostics;
using System.Text;
using System.Text.Json;

namespace Orbit;

/// <summary>The Python engine (`orbit desktop`): JSON lines in and out. Events arrive on the UI thread.</summary>
internal sealed class Engine(Control ui, string python) : IDisposable
{
    private Process? _process;
    private string _lastError = "";

    public event Action<JsonElement>? Event;
    public event Action<string>? Died;

    /// <summary>The Python to run: --python, the installed brain, or the checkout's .venv.</summary>
    public static string? FindPython(string[] args)
    {
        var i = Array.IndexOf(args, "--python");
        if (i >= 0 && i + 1 < args.Length)
            return File.Exists(args[i + 1]) ? Path.GetFullPath(args[i + 1]) : null;
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir is not null; dir = dir.Parent)
        {
            foreach (var relative in new[] { @"brain\python\python.exe", @".venv\Scripts\python.exe" })
            {
                // Only next to Orbit's own files, not any folder above that has a .venv.
                var path = Path.Combine(dir.FullName, relative);
                if (File.Exists(path) && (relative[0] == 'b' || File.Exists(Path.Combine(dir.FullName, @"src\orbit\desktop.py"))))
                    return path;
            }
        }
        return null;
    }

    public void Start(Settings settings)
    {
        Stop();
        var info = new ProcessStartInfo
        {
            FileName = python,
            WorkingDirectory = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            StandardInputEncoding = new UTF8Encoding(false),
        };
        var other = settings.Language == "other";
        string[] args = ["-I", "-B", "-X", "utf8", "-m", "orbit.cli", "desktop", "--stt", other ? "whisper:small" : "auto",
            "--stt-language", settings.Language == "en" ? "en" : "auto"];
        foreach (var arg in args)
            info.ArgumentList.Add(arg);
        if (settings.Provider.Length > 0)
        {
            info.ArgumentList.Add("--provider");
            info.ArgumentList.Add(settings.Provider);
        }
        if (settings.Wake.Length > 0)
            info.ArgumentList.Add("--wake=" + settings.Wake);
        if (settings.Live == true)
            info.ArgumentList.Add("--live");
        // What the setup put next to the app: the speech model, the voice, and the sign-in programs.
        // A speech model that is missing there is downloaded to the user's own folder.
        foreach (var (name, folder) in new[] { ("ORBIT_SHIPPED_MODELS", "models"), ("ORBIT_TOOLS_DIR", "tools") })
            if (Path.Combine(AppContext.BaseDirectory, folder) is var path && Directory.Exists(path))
                info.Environment[name] = path;
        // Keys go to this one process, as its environment.
        foreach (var vendor in Settings.Vendors)
            if (vendor.KeyEnv is not null && KeyStore.Read(vendor.Id) is { } key)
                info.Environment[vendor.KeyEnv] = key;

        _lastError = "";
        var process = new Process { StartInfo = info, EnableRaisingEvents = true };
        process.OutputDataReceived += (_, e) => Post(process, () => Line(e.Data));
        process.ErrorDataReceived += (_, e) => Post(process, () =>
        {
            if (!string.IsNullOrWhiteSpace(e.Data))
                _lastError = e.Data;
        });
        process.Exited += (_, _) => Post(process, () =>
        {
            _process = null;
            Died?.Invoke(_lastError);
        });
        process.Start();
        _process = process;
        process.BeginOutputReadLine();
        process.BeginErrorReadLine();
    }

    /// <summary>Run on the UI thread, unless another engine has replaced this one.</summary>
    private void Post(Process from, Action action)
    {
        try
        {
            ui.BeginInvoke(() =>
            {
                if (ReferenceEquals(from, _process))
                    action();
            });
        }
        catch (InvalidOperationException)
        {
            // The window is closing.
        }
    }

    private void Line(string? line)
    {
        if (string.IsNullOrEmpty(line) || line[0] != '{')
            return;
        try
        {
            using var json = JsonDocument.Parse(line);
            Event?.Invoke(json.RootElement.Clone());
        }
        catch (JsonException)
        {
        }
    }

    public void Send(object command)
    {
        try
        {
            _process?.StandardInput.WriteLine(JsonSerializer.Serialize(command));
            _process?.StandardInput.Flush();
        }
        catch (Exception ex) when (ex is IOException or InvalidOperationException)
        {
            // It died: Exited reports it.
        }
    }

    public void Stop()
    {
        if (_process is not { } process)
            return;
        _process = null;
        try
        {
            process.StandardInput.Close(); // it lets go of held keys and exits
            if (!process.WaitForExit(3000))
                process.Kill(entireProcessTree: true);
        }
        catch (Exception ex) when (ex is IOException or InvalidOperationException)
        {
        }
        process.Dispose();
    }

    public void Dispose() => Stop();
}
