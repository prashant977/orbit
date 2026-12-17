using System.Collections.Concurrent;
using System.Diagnostics;
using System.Drawing;
using System.Text.Json;
using System.Windows.Forms;

namespace OrbitVoiceTest;

internal sealed class VoiceTestForm : Form
{
    private sealed record SpeechOption(string Label, string? Spec);
    private readonly LaunchOptions _options;
    private readonly Image _logoImage;
    private readonly Icon _appIcon;
    private readonly ComboBox _speech = new();
    private readonly Label _privacy = new();
    private readonly Label _status = new();
    private readonly TextBox _transcript = new();
    private readonly Button _start = new();
    private readonly Button _stop = new();
    private readonly ConcurrentQueue<(bool IsError, string Text)> _lines = new();
    private readonly System.Windows.Forms.Timer _poll = new() { Interval = 100 };
    private Process? _process;
    private bool _hasResult;
    private bool _stopping;

    public VoiceTestForm(LaunchOptions options)
    {
        _options = options;
        _logoImage = LoadLogoImage();
        _appIcon = LoadAppIcon();
        Text = "Orbit Voice Check";
        Icon = _appIcon;
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = true;
        ClientSize = new Size(620, 480);
        Font = new Font("Segoe UI", 10);
        BackColor = Color.FromArgb(248, 250, 252);

        BuildLayout();
        _poll.Tick += PollProcess;
        _poll.Start();
        FormClosing += StopOnClose;
        FormClosed += (_, _) =>
        {
            _logoImage.Dispose();
            _appIcon.Dispose();
        };
    }

    private static Image LoadLogoImage()
    {
        using var stream = typeof(VoiceTestForm).Assembly.GetManifestResourceStream("OrbitVoiceTest.orbit-logo.png")
            ?? throw new InvalidOperationException("The Orbit logo resource is missing.");
        using var source = Image.FromStream(stream);
        return new Bitmap(source);
    }

    private static Icon LoadAppIcon()
    {
        using var stream = typeof(VoiceTestForm).Assembly.GetManifestResourceStream("OrbitVoiceTest.orbit.ico")
            ?? throw new InvalidOperationException("The Orbit app icon resource is missing.");
        return new Icon(stream);
    }

    private void BuildLayout()
    {
        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(20),
            ColumnCount = 1,
            RowCount = 8,
            BackColor = BackColor,
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        var heading = new FlowLayoutPanel
        {
            AutoSize = true,
            FlowDirection = FlowDirection.LeftToRight,
            WrapContents = false,
            Margin = new Padding(0, 0, 0, 8),
        };
        heading.Controls.Add(new PictureBox
        {
            Image = _logoImage,
            Size = new Size(48, 48),
            SizeMode = PictureBoxSizeMode.Zoom,
            Margin = new Padding(0, 0, 12, 0),
        });
        heading.Controls.Add(new Label
        {
            Text = "Orbit Voice Check",
            AutoSize = true,
            Font = new Font("Segoe UI Semibold", 18, FontStyle.Bold),
            ForeColor = Color.FromArgb(22, 38, 56),
            Margin = new Padding(0, 9, 0, 0),
        });
        layout.Controls.Add(heading, 0, 0);

        var instructions = new Label
        {
            Text = "Click Start listening. Wait for “Listening now,” say “Orbit, say hello,” then pause briefly. Orbit checks one utterance and stops automatically.",
            AutoSize = true,
            MaximumSize = new Size(560, 0),
            ForeColor = Color.FromArgb(49, 65, 81),
            Margin = new Padding(0, 0, 0, 14),
        };
        layout.Controls.Add(instructions, 0, 1);

        var speechRow = new FlowLayoutPanel
        {
            AutoSize = true,
            Dock = DockStyle.Top,
            FlowDirection = FlowDirection.LeftToRight,
            WrapContents = false,
            Margin = new Padding(0, 0, 0, 10),
        };
        speechRow.Controls.Add(new Label
        {
            Text = "Speech-to-text:",
            AutoSize = true,
            Margin = new Padding(0, 7, 8, 0),
        });
        _speech.DropDownStyle = ComboBoxStyle.DropDownList;
        _speech.Width = 350;
        _speech.Items.Add(new SpeechOption("Use configured provider", null));
        _speech.Items.Add(new SpeechOption("Local Whisper small (audio stays on this PC)", "whisper:small"));
        _speech.DisplayMember = nameof(SpeechOption.Label);
        _speech.SelectedIndex = _options.Stt == "whisper:small" ? 1 : 0;
        speechRow.Controls.Add(_speech);
        layout.Controls.Add(speechRow, 0, 2);

        _privacy.Text = "This test never captures your screen, runs the planner, clicks, or types. The selected speech-to-text provider receives audio only for transcription.";
        _privacy.AutoSize = true;
        _privacy.MaximumSize = new Size(560, 0);
        _privacy.ForeColor = Color.FromArgb(83, 98, 112);
        _privacy.Margin = new Padding(0, 0, 0, 12);
        layout.Controls.Add(_privacy, 0, 3);

        _status.Text = "Ready.";
        _status.AutoSize = true;
        _status.Font = new Font("Segoe UI Semibold", 10, FontStyle.Bold);
        _status.ForeColor = Color.FromArgb(43, 74, 103);
        _status.Margin = new Padding(0, 0, 0, 12);
        layout.Controls.Add(_status, 0, 4);

        var transcriptLabel = new Label
        {
            Text = "What Orbit heard",
            AutoSize = true,
            Font = new Font("Segoe UI Semibold", 10, FontStyle.Bold),
            Margin = new Padding(0, 0, 0, 6),
        };
        layout.Controls.Add(transcriptLabel, 0, 5);

        _transcript.Multiline = true;
        _transcript.ReadOnly = true;
        _transcript.ScrollBars = ScrollBars.Vertical;
        _transcript.Dock = DockStyle.Fill;
        _transcript.BackColor = Color.White;
        _transcript.Margin = new Padding(0, 0, 0, 12);
        layout.Controls.Add(_transcript, 0, 6);

        var buttons = new FlowLayoutPanel
        {
            AutoSize = true,
            Dock = DockStyle.Fill,
            FlowDirection = FlowDirection.RightToLeft,
            WrapContents = false,
        };
        _start.Text = "Start listening";
        _start.AutoSize = true;
        _start.MinimumSize = new Size(130, 36);
        _start.Click += StartTest;
        _stop.Text = "Stop";
        _stop.AutoSize = true;
        _stop.MinimumSize = new Size(90, 36);
        _stop.Enabled = false;
        _stop.Click += StopTest;
        buttons.Controls.Add(_start);
        buttons.Controls.Add(_stop);
        layout.Controls.Add(buttons, 0, 7);
        Controls.Add(layout);
    }

    private void StartTest(object? sender, EventArgs e)
    {
        _hasResult = false;
        _stopping = false;
        _transcript.Clear();
        _status.Text = "Starting the voice check…";
        _start.Enabled = false;
        _stop.Enabled = true;

        try
        {
            var python = _options.PythonPath;
            if (string.IsNullOrWhiteSpace(python))
                python = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "brain", "python", "python.exe"));
            if (!File.Exists(python))
                throw new FileNotFoundException("Orbit's Python runtime was not found. Run this check from the installed app or choose a Python runtime.", python);

            var startInfo = new ProcessStartInfo
            {
                FileName = python,
                WorkingDirectory = Environment.CurrentDirectory,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardInput = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
            };
            foreach (var arg in new[] { "-I", "-B", "-m", "orbit.cli", "voice-test", "--control-stdin" })
                startInfo.ArgumentList.Add(arg);
            if (_speech.SelectedItem is SpeechOption { Spec: { } spec })
            {
                startInfo.ArgumentList.Add("--stt");
                startInfo.ArgumentList.Add(spec);
            }

            var process = new Process { StartInfo = startInfo, EnableRaisingEvents = true };
            process.OutputDataReceived += (_, args) =>
            {
                if (!string.IsNullOrEmpty(args.Data))
                    _lines.Enqueue((false, args.Data));
            };
            process.ErrorDataReceived += (_, args) =>
            {
                if (!string.IsNullOrEmpty(args.Data))
                    _lines.Enqueue((true, args.Data));
            };
            if (!process.Start())
                throw new InvalidOperationException("The voice test process did not start.");
            _process = process;
            process.BeginOutputReadLine();
            process.BeginErrorReadLine();
        }
        catch (Exception ex)
        {
            _status.Text = "Could not start the voice check.";
            _transcript.Text = ex.Message;
            _start.Enabled = true;
            _stop.Enabled = false;
        }
    }

    private void StopTest(object? sender, EventArgs e)
    {
        if (_process is null || _process.HasExited)
            return;
        try
        {
            _process.StandardInput.WriteLine("stop");
            _process.StandardInput.Flush();
            _stopping = true;
            _stop.Enabled = false;
            _status.Text = "Stopping and checking any speech captured…";
        }
        catch (IOException ex)
        {
            _status.Text = "Could not stop the voice check.";
            _transcript.Text = ex.Message;
        }
    }

    private void PollProcess(object? sender, EventArgs e)
    {
        while (_lines.TryDequeue(out var line))
        {
            if (line.IsError)
            {
                _transcript.AppendText(line.Text + Environment.NewLine);
                continue;
            }
            HandleEvent(line.Text);
        }

        if (_process is not { HasExited: true } process)
            return;
        var exitCode = process.ExitCode;
        process.Dispose();
        _process = null;
        _start.Enabled = true;
        _stop.Enabled = false;
        if (!_hasResult && exitCode != 0)
            _status.Text = _stopping ? "Voice check stopped." : "Voice check failed; see the details above.";
        _stopping = false;
    }

    private void HandleEvent(string line)
    {
        try
        {
            using var json = JsonDocument.Parse(line);
            var root = json.RootElement;
            if (!root.TryGetProperty("event", out var eventValue))
                return;
            switch (eventValue.GetString())
            {
                case "loading":
                    _status.Text = "Loading speech recognition… this can take a moment.";
                    break;
                case "ready":
                    if (root.TryGetProperty("local", out var local) && local.GetBoolean())
                    {
                        var stt = root.GetProperty("stt").GetString();
                        _privacy.Text = $"Using {stt}. Audio stays on this PC. This test never captures your screen or calls a planner.";
                    }
                    else if (root.TryGetProperty("stt", out var stt))
                    {
                        _privacy.Text = $"Using {stt}; audio is sent to that provider for transcription. No screen or planner is used.";
                    }
                    _status.Text = "Opening the microphone…";
                    break;
                case "listening":
                    _status.Text = "Listening now. Say “Orbit, say hello,” then pause.";
                    break;
                case "processing":
                    _status.Text = "Processing one utterance…";
                    break;
                case "result":
                    _hasResult = true;
                    _transcript.Text = root.GetProperty("text").GetString() ?? "";
                    var addressed = root.GetProperty("addressed").GetBoolean();
                    _status.Text = addressed
                        ? "Orbit recognized that as a request."
                        : "Speech heard, but no request for Orbit was detected. Try “Orbit, say hello.”";
                    break;
                case "no_speech":
                    _hasResult = true;
                    _status.Text = "No speech detected. Start again and speak after “Listening now.”";
                    break;
                case "error":
                    _hasResult = true;
                    _status.Text = "Voice check error.";
                    _transcript.Text = root.GetProperty("message").GetString() ?? "Unknown voice check error.";
                    break;
            }
        }
        catch (JsonException)
        {
            _transcript.AppendText(line + Environment.NewLine);
        }
    }

    private void StopOnClose(object? sender, FormClosingEventArgs e)
    {
        _poll.Stop();
        if (_process is not { HasExited: false } process)
            return;
        try
        {
            process.Kill(entireProcessTree: true);
        }
        catch (InvalidOperationException)
        {
        }
        catch (System.ComponentModel.Win32Exception)
        {
        }
    }
}
