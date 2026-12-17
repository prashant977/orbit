namespace Orbit;

/// <summary>Learns the user's voice: they read a few sentences aloud. The engine listens and keeps only numbers that
/// describe the voice, on this PC.</summary>
internal sealed class VoiceForm : Form
{
    private static readonly string[] English =
    [
        "Hey Orbit, open my browser and find the weather for tomorrow.",
        "Please read the last message to me, and then write a short answer.",
        "Turn the volume down a little, and play some quiet music.",
        "Stop what you are doing, and wait until I call you again.",
        "I would like to see the photos from our trip last summer.",
    ];
    private static readonly string[] Both =
    [
        English[0],
        "ऑर्बिट, क्रोम खोलो और कल दिल्ली का मौसम बताओ।",
        English[1],
        "आवाज़ थोड़ी कम करो और कोई अच्छा सा गाना चलाओ।",
        English[3],
        "मुझे अपने दोस्त को एक छोटा सा मैसेज लिखना है।",
    ];

    private readonly Action<object> _send;
    private readonly string[] _sentences;
    private readonly Label _step = new() { AutoSize = true, ForeColor = SystemColors.GrayText, Margin = new Padding(0, 0, 0, 8) };
    private readonly Label _text = new() { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft, UseMnemonic = false };
    private readonly Label _say = new() { Dock = DockStyle.Fill, Height = 46, AutoSize = false };
    private readonly ProgressBar _level = new() { Dock = DockStyle.Fill, Height = 10, Style = ProgressBarStyle.Continuous, Margin = new Padding(0, 6, 0, 10) };
    private readonly Button _go = new() { Text = "Start", AutoSize = true, Enabled = true };
    private readonly Button _later = new() { Text = "Later", AutoSize = true, DialogResult = DialogResult.Cancel };
    private int _at = -1, _tries;
    private bool _busy, _done;

    /// <summary>`send`: to the engine. `hindi`: the user speaks Hindi too.</summary>
    public VoiceForm(Action<object> send, bool hindi)
    {
        _send = send;
        _sentences = hindi ? Both : English;
        SuspendLayout();
        Text = "Teach Orbit your voice";
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        Font = new Font("Segoe UI", 10);
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        TopMost = true;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(540, 330);
        _text.Font = new Font("Segoe UI Semibold", 15);

        var grid = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(22, 18, 22, 4), ColumnCount = 1 };
        grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        foreach (var row in new Control[] { _step, _text, _level, _say })
        {
            grid.RowStyles.Add(row == _text ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.AutoSize));
            grid.Controls.Add(row);
        }
        var buttons = new FlowLayoutPanel { FlowDirection = FlowDirection.RightToLeft, Dock = DockStyle.Bottom, AutoSize = true, Padding = new Padding(8) };
        buttons.Controls.AddRange([_later, _go]);
        Controls.Add(grid);
        Controls.Add(buttons);
        AcceptButton = _go;
        ActiveControl = _go;
        CancelButton = _later;
        ResumeLayout(false);
        PerformLayout();

        _step.Text = "About one minute";
        _text.Text = $"Read {_sentences.Length} short sentences aloud, so Orbit knows your voice.";
        _say.Text = "It then listens to you, and not to itself, the TV or other people. The recordings are not kept: "
            + "only numbers that describe your voice, on this PC.";
        _go.Click += (_, _) => Go();
    }

    private void Go()
    {
        if (_busy)
            return;
        if (_done)
        {
            DialogResult = DialogResult.OK;
            return;
        }
        _busy = true;
        _go.Enabled = false;
        if (_at < 0)
        {
            _say.Text = "Getting ready…";
            _send(new { cmd = "enroll", step = "begin" });
        }
        else
        {
            Record();
        }
    }

    private void Record()
    {
        _busy = true;
        _go.Enabled = false;
        _step.Text = $"Sentence {_at + 1} of {_sentences.Length}";
        _text.Text = _sentences[_at];
        if (_tries == 0)
            _say.Text = "Read it aloud now, the way you usually talk.";
        _send(new { cmd = "enroll", step = "sample", text = _sentences[_at], lenient = _tries >= 2 });
    }

    /// <summary>How loud the user is, 0 to 1.</summary>
    public void Level(double v) => _level.Value = Math.Clamp((int)(v * 100), 0, 100);

    /// <summary>The engine's answer to one step.</summary>
    public void Answer(string step, bool ok, string text)
    {
        _busy = false;
        _level.Value = 0;
        if (!ok)
        {
            _tries++;
            _say.Text = text;
            _go.Text = "Try again";
            _go.Enabled = true;
            if (step == "begin")
                _at = -1;
            else if (_tries < 3)
                Record(); // at once: they are sitting in front of it
            return;
        }
        _tries = 0;
        if (step == "finish")
        {
            _done = true;
            _step.Text = "Done";
            _text.Text = "Orbit knows your voice now.";
            _say.Text = "It answers only to you. You can change that, or record again, in Settings under Voice. Anyone can still say “stop”.";
            _go.Text = "Finish";
            _go.Enabled = true;
            _later.Visible = false;
            return;
        }
        _go.Text = "Continue";
        if (++_at < _sentences.Length)
        {
            Record();
            return;
        }
        _busy = true;
        _say.Text = "Saving…";
        _send(new { cmd = "enroll", step = "finish" });
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        if (!_done)
            _send(new { cmd = "enroll", step = "cancel" });
        base.OnFormClosed(e);
    }
}
