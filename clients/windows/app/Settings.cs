using System.Text.Json;

namespace Orbit;

/// <summary>One AI service. Plan: its name when it signs in with an account. KeyPage: where its key is made.</summary>
internal sealed record Vendor(string Id, string Label, string? KeyEnv, string[] Models, string Plan = "", string KeyPage = "");

internal sealed class Settings
{
    public static readonly Vendor[] Vendors =
    [
        new("claude-code", "Claude (sign in with my plan)", null, ["claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5"], Plan: "Claude"),
        new("chatgpt", "ChatGPT (sign in with my plan)", null, ["default"], Plan: "ChatGPT"),
        new("gemini-cli", "Gemini (sign in with Google, no API key)", null, ["auto", "pro", "flash", "flash-lite"], Plan: "Google"),
        new("gemini", "Google Gemini (key)", "GEMINI_API_KEY", ["gemini-3.1-flash-lite"], KeyPage: "https://aistudio.google.com/apikey"),
        new("deepseek", "DeepSeek (key)", "DEEPSEEK_API_KEY", ["deepseek-flash"], KeyPage: "https://platform.deepseek.com/api_keys"),
        new("openrouter", "OpenRouter (key)", "OPENROUTER_API_KEY", ["google/gemini-3.1-flash-lite", "anthropic/claude-haiku-5.5"], KeyPage: "https://openrouter.ai/settings/keys"),
        new("anthropic", "Claude API (key)", "ANTHROPIC_API_KEY", ["claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"], KeyPage: "https://platform.claude.com/settings/keys"),
        new("openai", "OpenAI API (key)", "OPENAI_API_KEY", ["gpt-6-luna"], KeyPage: "https://platform.openai.com/api-keys"),
        new("ollama", "Ollama (runs on this PC, no key)", null, []),
    ];

    public static Vendor? VendorOf(string provider) => Array.Find(Vendors, v => v.Id == provider.Split(':')[0]);

    /// <summary>Null until the first-run question is answered.</summary>
    public bool? Live { get; set; }

    /// <summary>Never ask before sending, deleting or paying.</summary>
    public bool FullAccess { get; set; }

    /// <summary>Start with administrator rights; null: as chosen in the setup.</summary>
    public bool? Admin { get; set; }

    public const string ClaudePlan = "claude-code:claude-sonnet-5-5";

    /// <summary>Look once a day for a new version; null: as chosen in the setup.</summary>
    public bool? Updates { get; set; }

    /// <summary>"vendor:model".</summary>
    public string Provider { get; set; } = ClaudePlan;

    /// <summary>Listen all the time for the wake word.</summary>
    public bool HandsFree { get; set; } = true;

    /// <summary>The user's own wake word; empty: Orbit; "*": every sentence is a request.</summary>
    public string Wake { get; set; } = "";

    /// <summary>The voice that reads replies; empty: the natural one, or Windows' own choice.</summary>
    public string VoiceName { get; set; } = "";

    /// <summary>How long Claude thinks: low is the quickest, and the lightest on the plan's limits.</summary>
    public string Effort { get; set; } = "low";

    /// <summary>The user's own rules and preferences, followed in every request.</summary>
    public string Instructions { get; set; } = "";

    /// <summary>Read replies aloud.</summary>
    public const string Needed = "needed", Always = "always", Never = "never";

    /// <summary>When replies are read aloud.</summary>
    public string Speak { get; set; } = Needed;

    /// <summary>"auto": Hindi and English, whichever is spoken; "en"; "other": any language, slower.</summary>
    public string Language { get; set; } = "auto";

    /// <summary>Answer only to the voice the user recorded (there is none until they do).</summary>
    public bool OnlyMe { get; set; } = true;

    /// <summary>The user was asked to record their voice; asking once is enough.</summary>
    public bool VoiceAsked { get; set; }

    /// <summary>A trial run changes nothing the user saved.</summary>
    internal static bool ReadOnly { get; set; }

    private static string FilePath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Orbit", "settings.json");

    public static Settings Load()
    {
        try
        {
            var saved = JsonSerializer.Deserialize<Settings>(File.ReadAllText(FilePath)) ?? new Settings();
            if (saved.Provider.Length == 0)
                saved.Provider = ClaudePlan;
            return saved;
        }
        catch (Exception ex) when (ex is IOException or JsonException or UnauthorizedAccessException)
        {
            return Chosen();
        }
    }

    /// <summary>Whether to look for new versions: the choice in Settings, else the one made in the setup.</summary>
    public bool WantsUpdates
    {
        get
        {
            if (Updates is { } chosen)
                return chosen;
            try
            {
                using var file = JsonDocument.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "setup.json")));
                return file.RootElement.TryGetProperty("updates", out var on) && on.ValueKind == JsonValueKind.True;
            }
            catch (Exception ex) when (ex is IOException or JsonException or UnauthorizedAccessException or InvalidOperationException)
            {
                return false;
            }
        }
    }

    /// <summary>First start: what was picked in the setup, which wrote it next to the app.</summary>
    private static Settings Chosen()
    {
        var fresh = new Settings();
        try
        {
            using var file = JsonDocument.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "setup.json")));
            if (file.RootElement.GetProperty("language").GetString() is "en" or "other")
                fresh.Language = file.RootElement.GetProperty("language").GetString()!;
            if (VendorOf(file.RootElement.GetProperty("ai").GetString() ?? "") is { Models.Length: > 0 } vendor)
                fresh.Provider = $"{vendor.Id}:{vendor.Models[0]}";
        }
        catch (Exception ex) when (ex is IOException or JsonException or UnauthorizedAccessException or KeyNotFoundException or InvalidOperationException)
        {
            // Not installed by the setup, or an unreadable file: the usual defaults.
        }
        return fresh;
    }

    public void Save()
    {
        if (ReadOnly)
            return;
        Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
        File.WriteAllText(FilePath, JsonSerializer.Serialize(this));
    }
}

internal sealed class SettingsForm : Form
{
    private sealed record Choice(string Id, string Label)
    {
        public override string ToString() => Label;
    }

    private readonly Settings _settings;
    private readonly ComboBox _vendor = new() { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Fill };
    private readonly ComboBox _model = new() { Dock = DockStyle.Fill };
    private readonly TextBox _key = new() { UseSystemPasswordChar = true, Dock = DockStyle.Fill };
    private readonly Label _plan = new() { Text = "Checking…", AutoSize = true, Margin = new Padding(3, 7, 3, 7) };
    private readonly Button _signIn = new() { Text = "Sign in with Claude", AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Enabled = false };
    private readonly Button _signOut = new() { Text = "Sign out", AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Visible = false };
    private readonly ComboBox _language = new() { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Fill };
    private const string DefaultWake = "Orbit", Anything = "Anything I say";
    private readonly ComboBox _wake = new() { Dock = DockStyle.Fill };
    private readonly CheckBox _handsFree = new() { Text = "Listen all the time for the wake word", AutoSize = true };
    private readonly ComboBox _voice = new() { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Fill };
    private static readonly string[] SpeakIds = [Settings.Needed, Settings.Always, Settings.Never];
    private readonly ComboBox _speak = new() { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Fill };
    private readonly ComboBox _effort = new() { DropDownStyle = ComboBoxStyle.DropDownList, Dock = DockStyle.Fill };
    private readonly TextBox _instructions = new() { Multiline = true, Height = 70, Dock = DockStyle.Fill, MaxLength = 2000, AcceptsReturn = true, ScrollBars = ScrollBars.Vertical };
    private readonly CheckBox _live = new() { Text = "Let Orbit click and type on this PC", AutoSize = true };

    private readonly CheckBox _full = new() { Text = "Full access: never ask for permission", AutoSize = true };
    private readonly CheckBox _admin = new() { Text = "Run as administrator", AutoSize = true };
    private readonly CheckBox _updates = new() { Text = "Tell me when a new version is out", AutoSize = true };
    private readonly CheckBox _onlyMe = new() { Text = "Answer only to my voice", AutoSize = true, Margin = new Padding(3, 6, 3, 3) };
    private readonly Button _teach = new() { Text = "Record my voice", AutoSize = true };
    private readonly Button _forget = new() { Text = "Delete", AutoSize = true, Visible = false };
    private readonly Button _hear = new() { Text = "Listen", AutoSize = true };
    private readonly Control _first;
    private bool _adminWas, _updatesWere;

    /// <summary>The Sign in button was pressed, for this service.</summary>
    public event Action<string>? SignIn;

    /// <summary>The user wants to sign out of this service; for one with a key, its key is deleted already.</summary>
    public event Action<string>? SignOut;

    /// <summary>Another service was chosen: ask how its sign-in stands.</summary>
    public event Action<string>? AskAccount;

    /// <summary>The user wants to record their voice, or (false) have the recording forgotten.</summary>
    public event Action<bool>? Teach;

    /// <summary>Whether Orbit knows the user's voice, and whether it can learn it here.</summary>
    public void KnowsYou(bool knows, bool can)
    {
        _teach.Text = knows ? "Record again" : "Record my voice";
        _teach.Enabled = can;
        _forget.Visible = _onlyMe.Enabled = knows;
    }

    /// <summary>The user asks for a new version.</summary>
    public event Action? CheckUpdates;

    /// <summary>Let the user hear this voice.</summary>
    public event Action<string>? Hear;

    /// <summary>How a plan's sign-in stands; `plan` is empty when there is none.</summary>
    public void Account(string vendor, bool installed, string plan)
    {
        if (vendor != Selected.Id)
            return;
        if (vendor == "gemini-cli")
        {
            _plan.Text = installed
                ? "Gemini CLI installed; sign-in is checked when you make a request."
                : "Gemini CLI is not installed. Node.js 20 or later is required.";
            _signIn.Text = installed ? "Sign in with Google" : "Install Gemini CLI";
            _signIn.Enabled = true;
            _signOut.Enabled = false;
            _signIn.Tag = null;
            _signOut.Visible = false;
            return;
        }
        _plan.Text = !installed || plan.Length == 0 ? "Not signed in"
            : plan == Selected.Plan ? "Signed in" : $"Signed in ({char.ToUpperInvariant(plan[0])}{plan[1..]})";
        _signIn.Text = plan.Length == 0 ? $"Sign in with {Selected.Plan}" : "Switch account";
        _signIn.Enabled = _signOut.Enabled = true;
        _signIn.Tag = plan;
        _signOut.Visible = plan.Length > 0;
    }

    /// <summary>The sign-in is under way in the browser, or ended with `problem`.</summary>
    public void Signing(string? problem)
    {
        _plan.Text = problem ?? (Selected.Id == "gemini-cli" ? "Finish in Gemini CLI…" : "Finish in your browser…");
        _signIn.Enabled = _signOut.Enabled = problem is not null;
    }

    private string SignsInWith => Selected.Id switch
    {
        "chatgpt" => "Codex",
        "gemini-cli" => "Gemini CLI",
        _ => "Claude Code",
    };

    private void SignOutClicked()
    {
        var plan = Selected.Plan.Length > 0;
        if (MessageBox.Show(this, plan
                ? $"This signs {SignsInWith} out everywhere on this PC, not only in Orbit.\n\nSign out of {Selected.Plan}?"
                : $"Orbit forgets this key. The key itself stays valid until you delete it on the service's own page.\n\nRemove the key for {Selected.Label.Replace(" (key)", "")}?",
                _signOut.Text, MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) != DialogResult.Yes)
            return;
        if (plan)
        {
            _plan.Text = "Signing out…";
            _signIn.Enabled = _signOut.Enabled = false;
        }
        else
        {
            KeyStore.Delete(Selected.Id);
            _key.Clear();
            ShowKey();
            if (KeyStore.Read(Selected.Id) is not null)
            {
                MessageBox.Show(this, "Windows did not remove the key. Try again.", _signOut.Text, MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }
        }
        SignOut?.Invoke(Selected.Id);
    }

    /// <summary>Whether a key is saved for the chosen service.</summary>
    private void ShowKey()
    {
        var saved = Selected.KeyEnv is not null && KeyStore.Read(Selected.Id) is not null;
        _key.PlaceholderText = Selected.KeyEnv is null ? "not needed" : saved ? "saved (paste a new one to replace it)" : "paste your key";
        _plan.Text = Selected.Plan.Length > 0 ? "Checking…" : Selected.KeyEnv is null ? "None needed" : saved ? "Key saved" : "No key yet";
        _signOut.Text = Selected.Plan.Length > 0 ? "Sign out" : "Remove key";
        _signOut.Enabled = true;
        _signOut.Visible = saved; // for a plan: once it is known to be signed in
    }

    /// <summary>The voices, once the engine has loaded them.</summary>
    public void Voices(string[] voices)
    {
        var chosen = _voice.SelectedIndex > 0 ? (string)_voice.SelectedItem! : _settings.VoiceName;
        _voice.Items.Clear();
        _voice.Items.Add(voices.Length > 0 ? "Default" : "The voices are loading…");
        _voice.Items.AddRange(voices);
        _voice.SelectedIndex = Array.IndexOf(voices, chosen) + 1;
        _hear.Enabled = voices.Length > 0;
    }

    private void SignInClicked()
    {
        if (Selected.KeyPage.Length > 0)
        {
            Program.Browse(Selected.KeyPage);
            return;
        }
        if (_signIn.Tag is string { Length: > 0 } && MessageBox.Show(this,
                $"This also changes the account that {SignsInWith} uses everywhere else on this PC.\n\nSign in with another account?",
                "Switch account", MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) != DialogResult.Yes)
            return;
        SignIn?.Invoke(Selected.Id);
    }

    public SettingsForm(Settings settings, string currentProvider, string[] voices, bool setup = false)
    {
        _settings = settings;
        Text = setup ? "Set up Orbit" : "Orbit settings";
        SuspendLayout();
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        Font = new Font("Segoe UI", 10);
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        TopMost = true;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(540, 500);

        var tabs = new TabControl { Dock = DockStyle.Fill };
        TableLayoutPanel Tab(string name)
        {
            var g = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(14), ColumnCount = 2 };
            g.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 120));
            g.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            var page = new TabPage(name) { UseVisualStyleBackColor = true };
            page.Controls.Add(g);
            tabs.TabPages.Add(page);
            return g;
        }
        TableLayoutPanel grid;
        if (setup)
        {
            grid = Tab("Welcome");
            Wide(grid, new Label { Text = "Welcome to Orbit", AutoSize = true, Font = new Font("Segoe UI Semibold", 18), Margin = new Padding(0, 4, 0, 10) });
            Wide(grid, new Label
            {
                AutoSize = true,
                MaximumSize = new Size(480, 0),
                Text = "Say what you want, and Orbit does it on this PC with the mouse and keyboard.\n\n"
                    + "•  It listens for “Hey Orbit”. Your speech is turned into text on this PC.\n"
                    + "•  Your request and pictures of your screen go to the AI service you choose next.\n"
                    + "•  It asks before it sends, deletes or pays for anything.\n"
                    + "•  Press Esc twice, or say “stop”, to stop it at once.\n\n"
                    + "Setting up takes three short steps: your AI, its voice, and what it may do. "
                    + "You can change all of it later in Settings.",
            });
        }
        grid = Tab("AI");
        var account = new TableLayoutPanel { Dock = DockStyle.Fill, AutoSize = true, ColumnCount = 1, Margin = Padding.Empty };
        account.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        var accountButtons = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = Padding.Empty };
        accountButtons.Controls.AddRange([_signIn, _signOut]);
        account.Controls.Add(_plan);
        account.Controls.Add(accountButtons);
        _signIn.Click += (_, _) => SignInClicked();
        _signOut.Click += (_, _) => SignOutClicked();
        Row(grid, "AI service", _vendor);
        Row(grid, "Account", account);
        Row(grid, "Model", _model);
        Row(grid, "Thinking", _effort);
        Row(grid, "API key", _key);
        Wide(grid, Note("Claude and ChatGPT sign in with your own account. Gemini can sign in through the official Gemini CLI; "
            + "select “Gemini (sign in with Google, no API key)” and press its button. Gemini API, DeepSeek and OpenRouter use API keys: "
            + "get one from that service, paste it above, and Orbit keeps it in Windows Credential Manager."));
        Wide(grid, Note("Each request sends your words and screenshots of your screen to this service."));
        grid = Tab("Voice");
        Row(grid, "I speak", _language);
        Row(grid, "Wake word", _wake);
        Wide(grid, _handsFree);
        var me = new FlowLayoutPanel { Dock = DockStyle.Fill, AutoSize = true, Margin = Padding.Empty };
        me.Controls.AddRange([_teach, _forget, _onlyMe]);
        _teach.Click += (_, _) => Teach?.Invoke(true);
        _forget.Click += (_, _) => Teach?.Invoke(false);
        if (!setup)
            Row(grid, "My voice", me);
        Row(grid, "Talk back", _speak);
        var voice = new TableLayoutPanel { Dock = DockStyle.Fill, AutoSize = true, ColumnCount = 2, Margin = Padding.Empty };
        voice.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        voice.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        voice.Controls.Add(_voice, 0, 0);
        voice.Controls.Add(_hear, 1, 0);
        _hear.Click += (_, _) => Hear?.Invoke(_voice.SelectedIndex > 0 ? (string)_voice.SelectedItem! : "");
        Row(grid, "Its voice", voice);
        Wide(grid, Note("Say “Hey Orbit, open Notepad”, or type your own word above. After each request Orbit keeps "
            + "listening for 90 seconds without the word. Say “wait” or “rest” and it is quiet until you say “Orbit” "
            + "again. You can talk over it, or say “stop”. “Anything I say” needs no "
            + "wake word at all; record your voice first, or it also acts on the TV. Speech is turned into text on this PC."));
        grid = Tab("Control");
        Wide(grid, _live);
        Wide(grid, Note("Off: practice mode. Orbit shows what it would do and touches nothing."));
        Wide(grid, _full);
        Wide(grid, Note("On: Orbit sends, deletes, buys, closes and shuts down without asking first, even if it misheard you. "
            + "Esc twice or “stop” still stops it, and commands that wipe a disk stay blocked."));
        _live.CheckedChanged += (_, _) => _full.Enabled = _live.Checked;
        Wide(grid, _admin);
        Wide(grid, Note(global::Orbit.Admin.Installed
            ? "Lets Orbit work in windows that have administrator rights too, such as Task Manager. Windows' own “Do you want "
                + "to allow” questions stay yours to answer. Applies the next time Orbit starts."
            : "Only for the installed Orbit, not when it runs from its source folder."));
        Wide(grid, new Label { Text = "Your instructions", AutoSize = true, Margin = new Padding(3, 7, 3, 4) });
        Wide(grid, _instructions);
        Wide(grid, Note("Rules and preferences Orbit always follows, such as “call me Sam”, “use Chrome, not Edge” or "
            + "“keep answers very short”. It also remembers what you tell it: “remember that…”, “when I say X I mean Y”, “say X like Y”, “forget that…”."));
        if (!setup)
        {
            grid = Tab("Updates");
            Wide(grid, new Label { Text = $"Orbit {Updater.Current}", AutoSize = true, Font = new Font("Segoe UI Semibold", 14), Margin = new Padding(3, 4, 0, 10) });
            var check = new Button { Text = "Check for updates", AutoSize = true, Margin = new Padding(3, 3, 3, 10) };
            check.Click += (_, _) => CheckUpdates?.Invoke();
            Wide(grid, check);
            Wide(grid, _updates);
            Wide(grid, Note("Orbit then looks on its GitHub page once a day. It sends nothing about you, and asks before it installs anything. "
                + "An update keeps your settings, sign-in, memory and voice."));
        }

        var save = new Button { Text = setup ? "Next" : "Save", AutoSize = true };
        var cancel = new Button { Text = setup ? "Later" : "Cancel", DialogResult = DialogResult.Cancel, AutoSize = true };
        var buttons = new FlowLayoutPanel { FlowDirection = FlowDirection.RightToLeft, Dock = DockStyle.Bottom, AutoSize = true, Padding = new Padding(8) };
        buttons.Controls.AddRange([cancel, save]);
        _first = setup ? save : _vendor;
        if (setup)
        {
            // The same pages, one after the other.
            tabs.Appearance = TabAppearance.FlatButtons;
            tabs.SizeMode = TabSizeMode.Fixed;
            tabs.ItemSize = new Size(0, 1);
            tabs.TabStop = false;
            var back = new Button { Text = "Back", AutoSize = true, Enabled = false };
            back.Click += (_, _) => tabs.SelectedIndex--;
            tabs.SelectedIndexChanged += (_, _) =>
            {
                back.Enabled = tabs.SelectedIndex > 0;
                save.Text = tabs.SelectedIndex == tabs.TabCount - 1 ? "Finish" : "Next";
                Text = tabs.SelectedIndex == 0 ? "Set up Orbit" : $"Set up Orbit: step {tabs.SelectedIndex} of {tabs.TabCount - 1}";
            };
            buttons.Controls.Add(back);
        }
        save.Click += (_, _) =>
        {
            if (setup && tabs.SelectedIndex < tabs.TabCount - 1)
                tabs.SelectedIndex++;
            else
                DialogResult = DialogResult.OK;
        };
        Controls.Add(tabs);
        Controls.Add(buttons);
        AcceptButton = save;
        CancelButton = cancel;
        ResumeLayout(false);
        PerformLayout();

        foreach (var v in Settings.Vendors)
            _vendor.Items.Add(new Choice(v.Id, v.Label));
        _vendor.SelectedIndexChanged += (_, _) => VendorChanged();
        var parts = (settings.Provider.Length > 0 ? settings.Provider : currentProvider).Split(':', 2);
        var index = Array.FindIndex(Settings.Vendors, v => v.Id == parts[0]);
        _vendor.SelectedIndex = Math.Max(0, index);
        if (index >= 0 && parts.Length == 2)
        {
            if (!_model.Items.Contains(parts[1]))
                _model.Items.Insert(0, parts[1]);
            _model.SelectedItem = parts[1];
        }

        Choice[] languages = [new("auto", "Hindi and English"), new("en", "English"), new("other", "Another language (slower)")];
        _language.Items.AddRange(languages);
        _language.SelectedIndex = Math.Max(0, Array.FindIndex(languages, l => l.Id == settings.Language));
        _wake.Items.AddRange([DefaultWake, Anything]);
        _wake.Text = settings.Wake switch { "" => DefaultWake, "*" => Anything, var own => own };
        _handsFree.Checked = settings.HandsFree;
        _onlyMe.Checked = settings.OnlyMe;
        KnowsYou(false, false);
        _speak.Items.AddRange(["Only when needed (else a soft chime)", "Every reply", "Never"]);
        _speak.SelectedIndex = Math.Max(0, Array.IndexOf(SpeakIds, settings.Speak));
        Voices(voices);
        _live.Checked = setup || settings.Live == true;
        _full.Checked = settings.FullAccess;
        _full.Enabled = _live.Checked;
        _admin.Enabled = global::Orbit.Admin.Installed;
        _admin.Checked = global::Orbit.Admin.Wanted(settings);
        _adminWas = _admin.Checked;
        _effort.Items.AddRange([new Choice("low", "Quick (uses the least of your plan)"), new Choice("medium", "Balanced"), new Choice("high", "Thorough (slower)")]);
        _effort.SelectedIndex = settings.Effort switch { "low" => 0, "high" => 2, _ => 1 };
        _instructions.Text = settings.Instructions;
        _updates.Checked = _updatesWere = settings.WantsUpdates;
    }

    private Vendor Selected => Settings.Vendors[_vendor.SelectedIndex];

    private void VendorChanged()
    {
        _model.Items.Clear();
        _model.Items.AddRange(Selected.Models);
        _model.Text = Selected.Models.FirstOrDefault() ?? "";
        _key.Clear();
        _key.Enabled = Selected.KeyEnv is not null;
        _signIn.Tag = null;
        _signIn.Visible = Selected.Plan.Length > 0 || Selected.KeyPage.Length > 0;
        _signIn.Enabled = Selected.KeyPage.Length > 0;
        _signIn.Text = Selected.KeyPage.Length > 0 ? "Get a key" : $"Sign in with {Selected.Plan}";
        ShowKey();
        AskAccount?.Invoke(Selected.Id);
    }

    protected override void OnShown(EventArgs e)
    {
        base.OnShown(e);
        AskAccount?.Invoke(Selected.Id);
        _first.Focus(); // Enter goes on
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        base.OnFormClosing(e);
        if (DialogResult != DialogResult.OK)
            return;
        try
        {
            if (_key.Text.Trim() is { Length: > 0 } key)
                KeyStore.Write(Selected.Id, key);
            _settings.Provider = _model.Text.Trim() is { Length: > 0 } model ? $"{Selected.Id}:{model}" : "";
            _settings.Language = ((Choice)_language.SelectedItem!).Id;
            _settings.Wake = _wake.Text.Trim() switch { DefaultWake => "", Anything => "*", var own => own };
            _settings.HandsFree = _handsFree.Checked;
            _settings.OnlyMe = _onlyMe.Checked;
            _settings.Speak = SpeakIds[_speak.SelectedIndex];
            _settings.VoiceName = _voice.SelectedIndex > 0 ? (string)_voice.SelectedItem! : "";
            _settings.Live = _live.Checked;
            _settings.FullAccess = _live.Checked && _full.Checked;
            if (_admin.Checked != _adminWas)
                _settings.Admin = _admin.Checked;
            if (_updates.Checked != _updatesWere)
                _settings.Updates = _updates.Checked;
            _settings.Effort = ((Choice)_effort.SelectedItem!).Id;
            _settings.Instructions = _instructions.Text.Trim();
            _settings.Save();
        }
        catch (Exception ex)
        {
            e.Cancel = true;
            MessageBox.Show(this, ex.Message, "Orbit could not save", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    private static Label Note(string text) =>
        new() { Text = text, AutoSize = true, MaximumSize = new Size(455, 0), ForeColor = SystemColors.GrayText, Margin = new Padding(3, 2, 3, 12) };

    private static void Row(TableLayoutPanel grid, string label, Control control)
    {
        grid.Controls.Add(new Label { Text = label, AutoSize = true, Margin = new Padding(3, 7, 3, 7) }, 0, grid.RowCount);
        grid.Controls.Add(control, 1, grid.RowCount++);
    }

    private static void Wide(TableLayoutPanel grid, Control control)
    {
        grid.Controls.Add(control, 0, grid.RowCount);
        grid.SetColumnSpan(control, 2);
        grid.RowCount++;
    }
}
