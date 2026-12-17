using System.ComponentModel;
using System.Diagnostics;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text.Json;

namespace Orbit;

/// <summary>
/// New versions come from this project's releases on GitHub: OrbitSetup-x.y.z.exe, in a release tagged windows-x.y.z.
/// GitHub is asked only when the user presses the button, or once a day when they chose to be told. Nothing about the
/// user or this PC is sent. The file is checked against the SHA-256 that GitHub lists for it before it is started.
/// </summary>
internal static class Updater
{
    internal sealed record Release(Version Version, string Url, string Sha256, long Size);

    private const string Repo = "prashant977/orbit", Tag = "windows-";
    private const long Largest = 1L << 30;

    /// <summary>The releases page, for a copy that was not installed by the setup.</summary>
    public const string Page = $"https://github.com/{Repo}/releases";

    public static Version Current
    {
        get
        {
            var v = typeof(Updater).Assembly.GetName().Version ?? new Version(0, 0, 0);
            return new Version(v.Major, v.Minor, Math.Max(0, v.Build));
        }
    }

    /// <summary>Only a copy from OrbitSetup can be replaced by it.</summary>
    public static bool Possible => File.Exists(Path.Combine(AppContext.BaseDirectory, "setup.json"));

    /// <summary>Started by Main once this app has let go of everything.</summary>
    public static string? Ready { get; private set; }

    private static FileStream? _held; // nobody can swap the file between the check and the start

    private static HttpClient Client()
    {
        var http = new HttpClient { Timeout = TimeSpan.FromMinutes(30) };
        http.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("Orbit", null));
        return http;
    }

    /// <summary>The newest release, or null when this is it.</summary>
    public static async Task<Release?> Check()
    {
        using var http = Client();
        http.Timeout = TimeSpan.FromSeconds(20);
        return Newest(await http.GetStringAsync($"https://api.github.com/repos/{Repo}/releases?per_page=30"), Current);
    }

    internal static Release? Newest(string json, Version current)
    {
        Release? best = null;
        using var all = JsonDocument.Parse(json);
        foreach (var r in all.RootElement.EnumerateArray())
        {
            var tag = r.GetProperty("tag_name").GetString() ?? "";
            if (r.GetProperty("draft").GetBoolean() || r.GetProperty("prerelease").GetBoolean()
                || !tag.StartsWith(Tag, StringComparison.Ordinal) || !Version.TryParse(tag[Tag.Length..], out var version)
                || version.Build < 0 || version <= (best?.Version ?? current))
                continue;
            foreach (var a in r.GetProperty("assets").EnumerateArray())
            {
                var url = a.GetProperty("browser_download_url").GetString() ?? "";
                var digest = a.TryGetProperty("digest", out var d) ? d.GetString() ?? "" : "";
                if (a.GetProperty("name").GetString() == $"OrbitSetup-{version}.exe" && digest.StartsWith("sha256:", StringComparison.Ordinal)
                    && url.StartsWith($"https://github.com/{Repo}/releases/download/", StringComparison.Ordinal)
                    && a.GetProperty("size").GetInt64() is > 0 and < Largest and var size)
                    best = new Release(version, url, digest["sha256:".Length..], size);
            }
        }
        return best;
    }

    /// <summary>Downloads and checks it. `progress`: 0 to 100.</summary>
    public static async Task Download(Release release, Action<int> progress)
    {
        var folder = Directory.CreateTempSubdirectory("OrbitUpdate").FullName;
        var path = Path.Combine(folder, $"OrbitSetup-{release.Version}.exe");
        using (var http = Client())
        using (var answer = await http.GetAsync(release.Url, HttpCompletionOption.ResponseHeadersRead))
        {
            answer.EnsureSuccessStatusCode();
            await using var from = await answer.Content.ReadAsStreamAsync();
            await using var to = File.Create(path);
            var buffer = new byte[1 << 17];
            long done = 0;
            for (int n, shown = -1; (n = await from.ReadAsync(buffer)) > 0;)
            {
                if ((done += n) > release.Size)
                    throw new InvalidDataException("The download is larger than it should be.");
                await to.WriteAsync(buffer.AsMemory(0, n));
                if ((int)(done * 100 / release.Size) is var now && now != shown)
                    progress(shown = now);
            }
        }
        var held = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
        if (!Convert.ToHexString(await SHA256.HashDataAsync(held)).Equals(release.Sha256, StringComparison.OrdinalIgnoreCase))
        {
            held.Dispose();
            File.Delete(path);
            throw new InvalidDataException("The download is damaged. Try again.");
        }
        _held = held;
        Ready = path;
    }

    /// <summary>Runs the setup that was downloaded: it keeps every choice, shows its progress and opens Orbit again.</summary>
    public static void Install()
    {
        if (Ready is null)
            return;
        try
        {
            Process.Start(new ProcessStartInfo(Ready, "/SILENT /NORESTART /update=1") { UseShellExecute = true })?.Dispose();
        }
        catch (Win32Exception)
        {
            // Windows asked, and the user said no: go on with this version.
            Process.Start(new ProcessStartInfo(Environment.ProcessPath!) { UseShellExecute = true })?.Dispose();
        }
        _held?.Dispose();
    }
}
