namespace OrbitVoiceTest;

internal sealed record LaunchOptions(string? PythonPath, string? Stt)
{
    public static LaunchOptions Parse(string[] args)
    {
        string? pythonPath = null;
        string? stt = null;
        for (var i = 0; i < args.Length; i++)
        {
            if (args[i] == "--python" && i + 1 < args.Length)
                pythonPath = args[++i];
            else if (args[i] == "--stt" && i + 1 < args.Length)
                stt = args[++i];
            else
                throw new ArgumentException($"Unknown or incomplete option: {args[i]}");
        }
        return new LaunchOptions(pythonPath, stt);
    }
}

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        ApplicationConfiguration.Initialize();
        try
        {
            Application.Run(new VoiceTestForm(LaunchOptions.Parse(args)));
        }
        catch (ArgumentException ex)
        {
            MessageBox.Show(ex.Message, "Orbit Voice Check", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }
}
