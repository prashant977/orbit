using System.Text.Json;

namespace Orbit;

/// <summary>A button that never takes keyboard focus from the app you are working in.</summary>
internal sealed class QuietButton : Button
{
    public QuietButton()
    {
        SetStyle(ControlStyles.Selectable, false);
        FlatStyle = FlatStyle.Flat;
        FlatAppearance.BorderSize = 0;
        Cursor = Cursors.Hand;
        ForeColor = Color.White;
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.Clear(Parent?.BackColor ?? BackColor);
        g.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
        var hot = Enabled && ClientRectangle.Contains(PointToClient(MousePosition));
        using (var path = Shapes.Round(new RectangleF(0.5f, 0.5f, Width - 1.5f, Height - 1.5f), Height / 2f))
        using (var fill = new SolidBrush(!Enabled ? Color.FromArgb(48, 52, 64) : hot ? ControlPaint.Light(BackColor, 0.15f) : BackColor))
        using (var line = new Pen(FlatAppearance.BorderSize > 0 ? Color.FromArgb(110, 118, 140) : fill.Color))
        {
            g.FillPath(fill, path);
            g.DrawPath(line, path);
        }
        TextRenderer.DrawText(g, Text, Font, ClientRectangle, Enabled ? ForeColor : Color.Gray,
            TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.NoPrefix);
    }
}

/// <summary>The small always-on-top panel: talk, see what was heard, allow or deny.</summary>
internal sealed class PanelForm : Form
{
    private static readonly Color Back = Color.FromArgb(24, 27, 34), Raised = Color.FromArgb(40, 45, 56),
        Dim = Color.FromArgb(160, 168, 182), Accent = Color.FromArgb(79, 110, 247), Red = Color.FromArgb(214, 69, 65),
        Green = Color.FromArgb(38, 150, 94);

    private const int HotkeyId = 1;
    private static readonly TimeSpan Tap = TimeSpan.FromMilliseconds(350);

    private readonly Engine _engine;
    private readonly Settings _settings = Settings.Load();
    private readonly Label _title = new(), _text = new(), _hint = new(), _confirmText = new();
    private readonly QuietButton _talk = new(), _allow = new(), _deny = new(), _gear = new(), _hide = new(), _signIn = new();
    private readonly TextBox _ask = new();
    private readonly CheckBox _hands = new();
    private readonly TableLayoutPanel _confirm = new();
    private readonly NotifyIcon _tray = new();
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 40 };
    private readonly Icon _icon;
    private readonly OrbForm _orb = new();
    private readonly Voice _speech = new();
    private readonly GuideForm _guide = new();

    private IntPtr _lastApp;
    private bool _speaking, _ready, _voice, _busy, _held, _quitting, _settingsOpen, _started, _reopen, _restart;
    private DateTime _pressed;
    private Keys _hotkey = Keys.None;
    private int _confirmId;
    private string _provider = "";
    private string[] _natural = []; // the engine's voices; empty when they are not installed
    private bool _resting; // "wait" or "rest": until the wake word
    private string _saying = "", _setup = ""; // _setup: what the chosen AI still needs
    private SettingsForm? _form; // while Settings is open
    private VoiceForm? _teach; // while the user records their voice
    private bool _knowsYou, _canKnowYou;
    private readonly System.Windows.Forms.Timer _daily = new() { Interval = 60 * 1000 }; // the first look for a new version
    private bool _updating;
    private int _sayingId;
    private bool _sapi; // Windows' voice is the one talking

    public PanelForm(string python)
    {
        _engine = new Engine(this, python);
        _engine.Event += OnEvent;
        _engine.Died += OnDied;
        using (var stream = typeof(PanelForm).Assembly.GetManifestResourceStream("orbit.ico")!)
            _icon = new Icon(stream);

        Text = "Orbit";
        Icon = _icon;
        SuspendLayout();
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        Font = new Font("Segoe UI", 10);
        FormBorderStyle = FormBorderStyle.None;
        ShowInTaskbar = false;
        StartPosition = FormStartPosition.Manual;
        BackColor = Back;
        ForeColor = Color.White;
        ClientSize = new Size(380, 330);
        Build();
        ResumeLayout(false);
        PerformLayout();

        _tray.Icon = _icon;
        _tray.Text = "Orbit";
        _tray.Visible = true;
        _tray.ContextMenuStrip = new ContextMenuStrip();
        _tray.ContextMenuStrip.Items.Add("Open or close the panel", null, (_, _) => Toggle());
        _tray.ContextMenuStrip.Items.Add("Stop what Orbit is doing", null, (_, _) => _engine.Send(new { cmd = "stop" }));
        _tray.ContextMenuStrip.Items.Add("Teach Orbit my voice", null, (_, _) => Teach());
        _tray.ContextMenuStrip.Items.Add("Settings", null, (_, _) => OpenSettings());
        _tray.ContextMenuStrip.Items.Add("Check for updates", null, (_, _) => Update(asked: true));
        _tray.ContextMenuStrip.Items.Add("Quit Orbit", null, (_, _) => Quit());
        _tray.MouseClick += (_, e) =>
        {
            if (e.Button == MouseButtons.Left)
                Toggle();
        };
        _timer.Tick += (_, _) => Tick();
        _daily.Tick += (_, _) =>
        {
            _daily.Interval = 24 * 3600 * 1000;
            if (_settings.WantsUpdates && Updater.Possible)
                Update(asked: false);
        };
        _daily.Start();
        _orb.Tapped += TalkClicked;
        _orb.Opened += Toggle;
        _orb.ContextMenuStrip = _tray.ContextMenuStrip;
    }

    // ------------------------------------------------------------- window
    protected override bool ShowWithoutActivation => true;

    protected override CreateParams CreateParams
    {
        get
        {
            var p = base.CreateParams;
            p.ExStyle |= Native.WS_EX_NOACTIVATE | Native.WS_EX_TOPMOST | Native.WS_EX_TOOLWINDOW;
            return p;
        }
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == Native.WM_HOTKEY && m.WParam == HotkeyId)
            HotkeyDown();
        if (m.Msg == Native.WM_MOUSEACTIVATE)
        {
            // Clicks act without taking focus, except in the text box.
            m.Result = Native.MA_NOACTIVATE;
            return;
        }
        base.WndProc(ref m);
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        Native.HideFromCapture(Handle);
        Native.RoundCorners(Handle);
        const uint shift = Native.MOD_CONTROL | Native.MOD_SHIFT | Native.MOD_NOREPEAT;
        const uint alt = Native.MOD_CONTROL | Native.MOD_ALT | Native.MOD_NOREPEAT;
        if (Native.RegisterHotKey(Handle, HotkeyId, shift, (uint)Keys.Space))
            (_hotkey, _hint.Text) = (Keys.Space, "Hold Ctrl+Shift+Space and talk. Esc twice stops.");
        else if (Native.RegisterHotKey(Handle, HotkeyId, alt, (uint)Keys.O))
            (_hotkey, _hint.Text) = (Keys.O, "Hold Ctrl+Alt+O and talk. Esc twice stops.");
        else
            _hint.Text = "Click Talk and speak. Esc twice stops.";
    }

    protected override void OnHandleDestroyed(EventArgs e)
    {
        Native.UnregisterHotKey(Handle, HotkeyId);
        base.OnHandleDestroyed(e);
    }

    /// <summary>The app starts as the orb alone; the panel opens on a double tap.</summary>
    protected override void SetVisibleCore(bool value)
    {
        if (!_started)
        {
            _started = true;
            CreateHandle();
            base.SetVisibleCore(false);
            BeginInvoke(Startup);
            return;
        }
        if (value && !Visible)
            PlaceByOrb();
        base.SetVisibleCore(value);
    }

    private void PlaceByOrb()
    {
        var ball = _orb.Ball;
        var area = Screen.FromRectangle(ball).WorkingArea;
        var gap = 16 * DeviceDpi / 96;
        var y = ball.Top - gap - Height >= area.Top ? ball.Top - gap - Height : ball.Bottom + gap;
        Location = new Point(Math.Clamp(ball.Right - Width, area.Left, Math.Max(area.Left, area.Right - Width - gap)),
            Math.Clamp(y, area.Top, Math.Max(area.Top, area.Bottom - Height)));
    }

    private void Startup()
    {
        _orb.Show();
        _timer.Start();
        var fresh = _settings.Live is null;
        StartEngine(); // in practice mode until the setup is finished
        if (fresh)
            BeginInvoke(() => OpenSettings(setup: true));
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!_quitting && e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true; // Alt+F4 on the panel hides it
            Hide();
        }
        base.OnFormClosing(e);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _timer.Dispose();
            _daily.Dispose();
            _speech.Stop();
            _orb.Dispose();
            _guide.Dispose();
            _engine.Dispose();
            _tray.Dispose();
            _icon.Dispose();
        }
        base.Dispose(disposing);
    }

    private void Build()
    {
        var grid = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(14, 10, 14, 10), ColumnCount = 1 };
        grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        var header = Row(3);
        header.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        header.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        header.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        _title.Text = "Starting…";
        _title.Font = new Font("Segoe UI Semibold", 12);
        _title.AutoSize = true;
        _title.Margin = new Padding(0, 4, 0, 0);
        Small(_gear, "Settings", OpenSettings);
        Small(_hide, "Close", Hide);
        header.Controls.Add(_title, 0, 0);
        header.Controls.Add(_gear, 1, 0);
        header.Controls.Add(_hide, 2, 0);

        _text.Dock = DockStyle.Fill;
        _text.AutoEllipsis = true;
        _text.UseMnemonic = false;
        _text.ForeColor = Dim;
        _text.Margin = new Padding(0, 6, 0, 6);
        _text.Text = "Try “open Notepad”, “scroll down”, “volume up” or “google weather in Delhi”.";

        _confirm.Dock = DockStyle.Top; // Fill would stretch its buttons over the hidden rows' space
        _confirm.AutoSize = true;
        _confirm.BackColor = Raised;
        _confirm.Padding = new Padding(8);
        _confirm.ColumnCount = 2;
        _confirm.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
        _confirm.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50));
        _confirm.Visible = false;
        _confirmText.AutoSize = true;
        _confirmText.UseMnemonic = false;
        _confirmText.MaximumSize = new Size(330, 0);
        _confirm.Controls.Add(_confirmText, 0, 0);
        _confirm.SetColumnSpan(_confirmText, 2);
        Big(_deny, "Don't", Raised, () => Answer(false));
        _deny.FlatAppearance.BorderSize = 1;
        Big(_allow, "Allow", Green, () => Answer(true));
        _confirm.Controls.Add(_deny, 0, 1);
        _confirm.Controls.Add(_allow, 1, 1);

        Big(_signIn, "Sign in with Claude", Color.FromArgb(217, 119, 87), SignIn);
        _signIn.Visible = false;
        Big(_talk, "Talk", Accent, TalkClicked);
        _talk.Enabled = false;

        _ask.Dock = DockStyle.Fill;
        _ask.BackColor = Raised;
        _ask.ForeColor = Color.White;
        _ask.BorderStyle = BorderStyle.FixedSingle;
        _ask.PlaceholderText = "or type a request and press Enter";
        _ask.Margin = new Padding(0, 8, 0, 4);
        _ask.MouseDown += (_, _) =>
        {
            Native.SetForegroundWindow(Handle);
            _ask.Focus();
        };
        _ask.KeyDown += (_, e) =>
        {
            if (e.KeyCode != Keys.Enter)
                return;
            e.SuppressKeyPress = true;
            SendTyped();
        };

        _hands.Text = "Listen for the wake word";
        _hands.AutoSize = true;
        _hands.AutoCheck = false;
        _hands.Enabled = false;
        _hands.TabStop = false;
        _hands.Click += (_, _) =>
        {
            _settings.HandsFree = !_hands.Checked;
            TrySave();
            _engine.Send(new { cmd = "handsfree", on = _settings.HandsFree });
        };
        _hint.AutoSize = true;
        _hint.ForeColor = Dim;
        _hint.Font = new Font("Segoe UI", 9);

        Control[] rows = [header, _text, _confirm, _signIn, _talk, _ask, _hands, _hint];
        foreach (var row in rows)
        {
            grid.RowStyles.Add(row == _text ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.AutoSize));
            grid.Controls.Add(row);
        }
        Controls.Add(grid);
        foreach (var handle in new Control[] { _title, _text, _hint, grid })
            MakeDraggable(handle);
    }

    private static TableLayoutPanel Row(int columns) =>
        new() { Dock = DockStyle.Fill, AutoSize = true, ColumnCount = columns, RowCount = 1, Margin = Padding.Empty };

    private static void Small(QuietButton b, string text, Action click)
    {
        b.Text = text;
        b.AutoSize = true;
        b.BackColor = Back;
        b.ForeColor = Dim;
        b.Font = new Font("Segoe UI", 9);
        b.Margin = Padding.Empty;
        b.Click += (_, _) => click();
    }

    private static void Big(QuietButton b, string text, Color color, Action click)
    {
        b.Text = text;
        b.BackColor = color;
        b.Dock = DockStyle.Fill;
        b.Height = 38;
        b.Font = new Font("Segoe UI Semibold", 10);
        b.Click += (_, _) => click();
    }

    private void MakeDraggable(Control c)
    {
        var from = Point.Empty;
        c.MouseDown += (_, e) => from = e.Location;
        c.MouseMove += (_, e) =>
        {
            if (e.Button == MouseButtons.Left)
                Location = new Point(Location.X + e.X - from.X, Location.Y + e.Y - from.Y);
        };
    }

    /// <summary>Claude Code's own sign-in: it opens the browser, and Orbit never sees the password.</summary>
    private void SignIn()
    {
        if (_setup == "key" || VendorOf is not { Plan.Length: > 0 } vendor)
            OpenSettings();
        else
            SignIn(vendor.Id);
    }

    private Vendor? VendorOf => Settings.VendorOf(_provider);

    /// <summary>A sentence in the voice being considered.</summary>
    private void Preview(string name)
    {
        var was = _settings.VoiceName;
        _settings.VoiceName = name;
        _speech.Use(name);
        TalkBack("Hi, I'm Orbit. This is how I sound.");
        _settings.VoiceName = was;
        _speech.Use(was);
    }

    private void SignIn(string vendor)
    {
        _signIn.Enabled = false;
        _form?.Signing(null);
        _text.Text = vendor == "gemini-cli"
            ? "Finish signing in in Gemini CLI. Orbit carries on by itself."
            : "Finish signing in in your browser. Orbit carries on by itself.";
        _engine.Send(new { cmd = "sign_in", vendor });
    }

    private void SignedIn(string vendor, bool ok, string message)
    {
        _signIn.Enabled = true;
        if (!ok)
        {
            _form?.Signing(message);
            _text.Text = message;
            _orb.Say(message, 8);
            return;
        }
        if (_form is null)
            StartEngine(); // Claude joins in
        else
        {
            _restart = true; // when Settings closes
            _engine.Send(new { cmd = "account", vendor });
        }
    }

    /// <summary>A plan: its own program signs out. A key is gone already, but the engine still holds it.</summary>
    private void SignOut(string vendor)
    {
        if (Settings.VendorOf(vendor) is { Plan.Length: > 0 })
            _engine.Send(new { cmd = "sign_out", vendor });
        else
            StartEngine();
    }

    private void SignedOut(string vendor, bool ok, string message)
    {
        if (_provider.Split(':')[0] == vendor || Settings.VendorOf(_settings.Provider)?.Id == vendor)
            StartEngine(); // it ended the AI that ran on this plan
        if (ok)
            _engine.Send(new { cmd = "account", vendor });
        else
            _form?.Signing(message);
    }

    // ------------------------------------------------------------- talking
    private void HotkeyDown()
    {
        if (!_voice || _busy)
            return;
        StopTalking();
        _held = true;
        _pressed = DateTime.UtcNow;
        _busy = true;
        _engine.Send(new { cmd = "listen", hold = true });
    }

    private void Tick()
    {
        var front = Native.GetForegroundWindow();
        if (front != IntPtr.Zero && !Native.IsOurs(front))
            _lastApp = front;
        if (_speaking)
        {
            if (Native.KeyDown(Keys.Escape) || (_sapi && !_speech.Speaking))
                StopTalking();
            else
                _orb.Level(0.2f + 0.2f * MathF.Abs(MathF.Sin(Environment.TickCount64 * 0.009f)));
        }
        if (!_held || Native.KeyDown(_hotkey))
            return;
        _held = false;
        if (DateTime.UtcNow - _pressed < Tap)
            _engine.Send(new { cmd = "tap" }); // a tap: listen until a pause instead
        else
            _engine.Send(new { cmd = "finish" });
    }

    /// <summary>Reads a reply aloud. The engine removes speaker echo so speech can interrupt either voice.</summary>
    private void TalkBack(string text)
    {
        if (_settings.Speak == Settings.Never)
            return;
        var natural = _natural.Length > 0 && !_speech.Names.Contains(_settings.VoiceName);
        if (!natural && !_speech.CanSpeak(text))
            return;
        _sapi = !natural;
        _speaking = true;
        _saying = text;
        _engine.Send(new { cmd = "speaking", on = true, source = _sapi ? "sapi" : "natural", text });
        if (natural)
            _engine.Send(new { cmd = "speak", id = ++_sayingId, text, voice = _settings.VoiceName });
        else if (!_speech.Speak(text))
            StopTalking();
    }

    /// <summary>The natural voice finished, or could not talk: then Windows' voice does.</summary>
    private void Spoken(int id, bool ok)
    {
        if (!_speaking || _sapi || id != _sayingId)
            return;
        if (!ok && _speech.CanSpeak(_saying))
        {
            _sapi = true;
            _engine.Send(new { cmd = "speaking", on = true, source = "sapi", text = _saying });
            if (!_speech.Speak(_saying))
                StopTalking();
        }
        else
            StopTalking();
    }

    /// <summary>How the orb looks with nothing to do.</summary>
    private OrbState Resting => _resting ? OrbState.Off : OrbState.Idle;

    private string[] Voices => [.. _natural, .. _speech.Names];

    private void NextVoice()
    {
        var names = _natural.Length > 0 ? _natural : _speech.Names;
        var say = "This is the only voice installed. You can add more in Windows settings, under Time and language, Speech.";
        if (names.Length > 1)
        {
            _settings.VoiceName = names[(Math.Max(0, Array.IndexOf(names, _settings.VoiceName)) + 1) % names.Length];
            _speech.Use(_settings.VoiceName);
            TrySave();
            say = "How is this voice? Say “change your voice” for the next one.";
        }
        _text.Text = say;
        _orb.Say(say);
        TalkBack(say);
    }

    private void StopTalking()
    {
        if (!_speaking)
            return;
        _speaking = false;
        _speech.Stop();
        _engine.Send(new { cmd = "hush" });
        if (!_busy)
            _orb.Set(Resting);
        _engine.Send(new { cmd = "speaking", on = false });
    }

    private void TalkClicked()
    {
        if (_busy)
        {
            _engine.Send(new { cmd = "stop" });
            return;
        }
        StopTalking();
        if (!_voice)
            return;
        BackToApp();
        _busy = true;
        _engine.Send(new { cmd = "listen", hold = false });
    }

    private void SendTyped()
    {
        var text = _ask.Text.Trim();
        if (text.Length == 0 || !_ready)
            return;
        if (_busy)
        {
            // Changes the running request.
            _ask.Clear();
            BackToApp();
            _engine.Send(new { cmd = "text", text });
            return;
        }
        StopTalking();
        _ask.Clear();
        BackToApp();
        _busy = true;
        // Give Windows a moment to hand focus back before anything is typed there.
        var wait = new System.Windows.Forms.Timer { Interval = 200 };
        wait.Tick += (_, _) =>
        {
            wait.Dispose();
            _engine.Send(new { cmd = "text", text });
        };
        wait.Start();
    }

    /// <summary>Requests act on the app you were in, never on this panel.</summary>
    private void BackToApp()
    {
        if (Native.IsOurs(Native.GetForegroundWindow()) && _lastApp != IntPtr.Zero)
            Native.SetForegroundWindow(_lastApp);
    }

    private void Answer(bool yes)
    {
        ShowConfirm(false);
        StopTalking();
        _engine.Send(new { cmd = "confirm", id = _confirmId, yes });
    }

    // -------------------------------------------------------------- engine
    private void StartEngine()
    {
        StopTalking();
        _restart = false;
        _signIn.Visible = false;
        _signIn.Enabled = true;
        _speech.Use(_settings.VoiceName);
        _ready = _voice = _busy = _held = _resting = false;
        _talk.Enabled = _hands.Enabled = _hands.Checked = false;
        ShowConfirm(false);
        Say("Starting…", null);
        _orb.Set(OrbState.Off);
        _orb.Say("Waking up…", 0);
        try
        {
            _engine.Start(_settings);
            _engine.Send(new { cmd = "prefs", effort = _settings.Effort, instructions = _settings.Instructions, full = _settings.FullAccess, only_me = _settings.OnlyMe });
        }
        catch (Exception ex)
        {
            OnDied(ex.Message);
        }
    }

    private void OnDied(string error)
    {
        _ready = _voice = _busy = _held = _resting = false;
        _talk.Enabled = _hands.Enabled = false;
        ShowConfirm(false);
        Say("Orbit's engine stopped", error.Length > 0 ? error : "Open Settings and press Save to start it again.");
        _orb.Set(OrbState.Off);
        _orb.Say("Orbit stopped. Double tap for details.", 0);
    }

    private void Say(string title, string? text)
    {
        _title.Text = title;
        if (text is not null)
            _text.Text = text;
    }

    private static string Str(JsonElement e, string name) =>
        e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString()! : "";

    private static Point At(JsonElement e, string x, string y) => new(e.GetProperty(x).GetInt32(), e.GetProperty(y).GetInt32());

    private static bool Bool(JsonElement e, string name) => e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.True;

    /// <summary>Keeps Allow and Don't on the panel whatever the length, and shows that something was cut.</summary>
    private static string Cut(string s, int max) => s.Length <= max ? s : s[..max] + "… (cut)";

    private string Idle => _settings.Live == true ? "Ready" : "Practice mode";

    private void ShowConfirm(bool on)
    {
        _text.Visible = _ask.Visible = _hands.Visible = _hint.Visible = !on;
        _confirm.Visible = on;
    }

    private string Hint() =>
        !_voice ? "Voice is off. Double tap to type."
        : !_settings.HandsFree ? "Tap me once, then just talk."
        : _settings.Wake switch
        {
            "" => "Say “Hey Orbit…”",
            "*" => "I'm listening. Just speak.",
            var own => $"Say “{own}…”",
        };

    private void OnEvent(JsonElement e)
    {
        switch (Str(e, "event"))
        {
            case "loading":
                if (Str(e, "text") is { Length: > 0 } step)
                {
                    // A download after "ready": typed requests work meanwhile.
                    if (!_busy)
                        _title.Text = step;
                    _orb.Say(step + " You can type meanwhile.", 0);
                    break;
                }
                Say("Loading speech…", null);
                break;
            case "ready":
                _ready = true;
                _voice = Bool(e, "voice");
                _setup = Str(e, "setup");
                _provider = Str(e, "provider");
                _knowsYou = Bool(e, "knows_you");
                _canKnowYou = Bool(e, "can_know_you") && _voice;
                _form?.KnowsYou(_knowsYou, _canKnowYou);
                _natural = [.. e.GetProperty("voices").EnumerateArray().Select(v => v.GetString()!)];
                _form?.Voices(Voices);
                _signIn.Visible = _setup.Length > 0;
                _signIn.Text = _setup == "key" ? "Add your key" : $"Sign in with {VendorOf?.Plan}";
                _talk.Enabled = _voice;
                _hands.Enabled = _voice && Bool(e, "local");
                if (_settings.Live is not null)
                    _settings.Live = Bool(e, "live");
                Say(Idle, null);
                _orb.Set(OrbState.Idle);
                // Say so when Claude could not start: the panel has the reason.
                _orb.Say(_setup.Length > 0 ? $"Double tap to set up {(VendorOf?.Plan is { Length: > 0 } plan ? plan : "your AI")}." : Str(e, "model").Length == 0 ? "Simple commands only. Double tap to see why." : Hint(), 10);
                if (_hands.Enabled && _settings.HandsFree)
                    _engine.Send(new { cmd = "handsfree", on = true });
                if (_canKnowYou && !_knowsYou && !_settings.VoiceAsked && _settings.Live is not null && !_settingsOpen)
                    BeginInvoke(Teach); // once, right after the setup
                _tray.Text = Str(e, "model").Length == 0 ? "Orbit (built-in commands only)" : "Orbit";
                break;
            case "listening":
                Busy("Listening…", "Stop");
                _text.Text = "Speak now.";
                _orb.Set(OrbState.Listening);
                _orb.Say("Listening…", 0);
                break;
            case "wake":
                var follow = Bool(e, "follow"); // the conversation goes on: leave the last answer up
                StopTalking(); // the user cut in
                _title.Text = follow ? "Go on, I'm listening" : "Yes?";
                _resting = false;
                _orb.Set(OrbState.Listening);
                if (!follow)
                {
                    _orb.Say("Yes?", 0);
                    Chime.Wake();
                }
                break;
            case "rest":
                _resting = true;
                _title.Text = Bool(e, "paused") ? "Paused" : "Resting";
                var name = _settings.Wake is "" or "*" ? "Orbit" : _settings.Wake;
                _text.Text = Bool(e, "paused") ? $"Say “{name}, continue” to go on." : $"Say “{name}” when you need me.";
                _orb.Say(_text.Text, 5);
                if (!_busy)
                    _orb.Set(Resting);
                break;
            case "level":
                _orb.Level((float)e.GetProperty("v").GetDouble());
                _teach?.Level(e.GetProperty("v").GetDouble());
                break;
            case "enroll":
                if (e.TryGetProperty("knows_you", out _))
                    _knowsYou = Bool(e, "knows_you");
                _form?.KnowsYou(_knowsYou, _canKnowYou);
                _teach?.Answer(Str(e, "step"), Bool(e, "ok"), Str(e, "text"));
                break;
            case "not_you":
                _orb.Say("That did not sound like you. I answer only to your voice; Settings, Voice changes that.", 6);
                break;
            case "processing":
                Busy("Understanding…", "Stop");
                _orb.Set(OrbState.Thinking);
                _orb.Say("", 0);
                break;
            case "heard":
                Busy("Heard", "Stop");
                _text.Text = "“" + Str(e, "text") + "”";
                _orb.Set(OrbState.Thinking);
                _orb.Say(_text.Text, 0);
                break;
            case "show":
                if (Str(e, "shape") == "clear")
                    _guide.Wipe();
                else
                    _guide.Mark(Str(e, "shape"), At(e, "x", "y"), At(e, "x2", "y2"), Str(e, "label"));
                break;
            case "working":
                _guide.Wipe();
                Busy(Bool(e, "planned") ? "Working…" : "Doing it…", "Stop");
                // Out of the way: a click Orbit makes must not land on Orbit.
                _reopen |= Visible;
                Hide();
                _orb.Set(OrbState.Acting);
                break;
            case "say":
                _text.Text = Str(e, "text");
                _orb.Say(_text.Text, 0);
                break;
            case "confirm":
                _confirmId = e.GetProperty("id").GetInt32();
                _confirmText.Text = $"{Cut(Str(e, "action"), 160)}\nWhy it asks: {Cut(Str(e, "reason"), 60)}\nIn: {Cut(Str(e, "window"), 60)}";
                ShowConfirm(true);
                _orb.Set(OrbState.Asking);
                _orb.Say("", 0);
                Say("Allow this?", null);
                TalkBack("I need your permission. Please check the panel.");
                if (!Visible)
                    Show();
                break;
            case "confirm_closed":
                ShowConfirm(false);
                if (_busy)
                {
                    Say("Working…", null);
                    Hide();
                    _orb.Set(OrbState.Acting);
                }
                break;
            case "handsfree":
                _hands.Checked = Bool(e, "on");
                break;
            case "account":
                _form?.Account(Str(e, "vendor"), Bool(e, "installed"), Str(e, "plan"));
                break;
            case "signed_in":
                SignedIn(Str(e, "vendor"), Bool(e, "ok"), Str(e, "message"));
                break;
            case "signed_out":
                SignedOut(Str(e, "vendor"), Bool(e, "ok"), Str(e, "message"));
                break;
            case "spoken":
                Spoken(e.GetProperty("id").GetInt32(), Bool(e, "ok"));
                break;
            case "quit_app":
                BeginInvoke(Quit);
                break;
            case "change_voice":
                NextVoice();
                break;
            case "result":
                if (Str(e, "text") is { Length: > 0 } result)
                {
                    _text.Text = result;
                    _orb.Say(result, Math.Clamp(result.Length / 12, 4, 15));
                    if (Str(e, "status") is "silence" or "stopped")
                        break;
                    if (_settings.Speak != Settings.Always && Bool(e, "quiet"))
                        Chime.Done();
                    else
                        TalkBack(result);
                }
                break;
            case "error":
                _text.Text = Str(e, "message");
                _orb.Say(_text.Text, 12);
                break;
            case "idle":
                _busy = false;
                _talk.Text = "Talk";
                _talk.BackColor = Accent;
                ShowConfirm(false);
                Say(Idle, null);
                _orb.Set(_speaking ? OrbState.Speaking : Resting);
                _orb.CaptionDone();
                if (_reopen)
                    Show();
                _reopen = false;
                break;
        }
    }

    private void Busy(string title, string button)
    {
        _busy = true;
        _resting = false;
        _title.Text = title;
        _talk.Text = button;
        _talk.BackColor = Red;
    }

    // ---------------------------------------------------------------- tray
    private void Toggle()
    {
        if (Visible)
            Hide();
        else
            Show();
    }

    private void OpenSettings() => OpenSettings(setup: _settings.Live is null);

    private void OpenSettings(bool setup)
    {
        if (_settingsOpen)
            return;
        _settingsOpen = true;
        using var form = new SettingsForm(_settings, _provider, Voices, setup) { Icon = _icon };
        _form = form;
        form.SignIn += SignIn;
        form.SignOut += SignOut;
        form.AskAccount += vendor => _engine.Send(new { cmd = "account", vendor });
        form.Hear += Preview;
        form.KnowsYou(_knowsYou, _canKnowYou);
        form.Teach += learn =>
        {
            if (learn)
                Teach();
            else
                _engine.Send(new { cmd = "enroll", step = "forget" });
        };
        form.CheckUpdates += () => Update(asked: true);
        var saved = form.ShowDialog() == DialogResult.OK;
        _form = null;
        _settingsOpen = false;
        if (saved || _restart)
            StartEngine();
    }

    /// <summary>The user reads a few sentences, so Orbit knows their voice.</summary>
    private void Teach()
    {
        if (_teach is not null || !_canKnowYou)
            return;
        StopTalking();
        _settings.VoiceAsked = true;
        TrySave();
        using var form = new VoiceForm(_engine.Send, _settings.Language == "auto") { Icon = _icon };
        _teach = form;
        form.ShowDialog(_form);
        _teach = null;
    }

    /// <summary>Looks for a new version and, if the user wants it, installs it. `asked`: they pressed the button.</summary>
    private async void Update(bool asked)
    {
        if (_updating)
            return;
        _updating = true;
        try
        {
            IWin32Window? owner = _form;
            void Show(string text) => MessageBox.Show(owner, text, "Orbit", MessageBoxButtons.OK, MessageBoxIcon.Information);
            if (await Updater.Check() is not { } release)
            {
                if (asked)
                    Show($"You have the newest Orbit ({Updater.Current}).");
                return;
            }
            if (!asked)
            {
                _orb.Say($"Orbit {release.Version} is out. Right-click me, then “Check for updates”.", 12);
                return;
            }
            if (!Updater.Possible)
            {
                Program.Browse(Updater.Page);
                return;
            }
            if (MessageBox.Show(owner, $"Orbit {release.Version} is out. You have {Updater.Current}.\n\nUpdate now? It downloads "
                    + $"{release.Size / 1_000_000} MB, closes Orbit, and opens it again when it is done. Your settings stay.",
                    "Update Orbit", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes)
                return;
            await Updater.Download(release, percent => _orb.Say($"Downloading Orbit {release.Version}: {percent}%", 0));
            _form?.Close();
            Quit(); // Main starts the setup
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or JsonException or KeyNotFoundException
            or InvalidOperationException or IOException or UnauthorizedAccessException)
        {
            if (asked)
                MessageBox.Show(_form, "The update did not work: " + ex.Message, "Orbit", MessageBoxButtons.OK, MessageBoxIcon.Warning);
        }
        finally
        {
            _updating = false;
        }
    }

    private void TrySave()
    {
        if (_settings.Live is null)
            return; // the setup is not finished: it comes back the next time
        try
        {
            _settings.Save();
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            _text.Text = "Settings were not saved: " + ex.Message;
        }
    }

    private void Quit()
    {
        _quitting = true;
        Close();
        Application.Exit();
    }
}
