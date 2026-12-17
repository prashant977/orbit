using System.Drawing.Drawing2D;

namespace Orbit;

/// <summary>Ink over the screen that shows where something is. Clicks pass through it, and Orbit's own screenshots leave it out.</summary>
internal sealed class GuideForm : Form
{
    private static readonly Color Clear = Color.FromArgb(1, 2, 3), Ink = Color.FromArgb(255, 122, 72);
    private readonly System.Windows.Forms.Timer _off = new() { Interval = 15000 };
    private readonly List<(string Shape, Point From, Point To, string Label)> _marks = [];

    public GuideForm()
    {
        Text = "Orbit orb";
        FormBorderStyle = FormBorderStyle.None;
        ShowInTaskbar = false;
        StartPosition = FormStartPosition.Manual;
        BackColor = TransparencyKey = Clear;
        DoubleBuffered = true;
        _off.Tick += (_, _) => Wipe();
    }

    protected override bool ShowWithoutActivation => true;

    protected override CreateParams CreateParams
    {
        get
        {
            var p = base.CreateParams;
            p.ExStyle |= Native.WS_EX_LAYERED | Native.WS_EX_TRANSPARENT | Native.WS_EX_NOACTIVATE | Native.WS_EX_TOPMOST | Native.WS_EX_TOOLWINDOW;
            return p;
        }
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        Native.HideFromCapture(Handle);
    }

    /// <summary>Adds a mark, in screen pixels. It goes by itself after a while.</summary>
    public void Mark(string shape, Point from, Point to, string label)
    {
        Bounds = SystemInformation.VirtualScreen;
        _marks.Add((shape, from, to, label));
        _off.Stop();
        _off.Start();
        if (!Visible)
            Show();
        Invalidate();
    }

    public void Wipe()
    {
        _off.Stop();
        _marks.Clear();
        Hide();
    }

    protected override void OnPaint(PaintEventArgs e) => Draw(e.Graphics, DeviceDpi / 96f);

    internal void Draw(Graphics g, float scale)
    {
        g.SmoothingMode = SmoothingMode.AntiAlias;
        g.TranslateTransform(-Left, -Top);
        using var under = new Pen(Color.FromArgb(20, 22, 32), 9 * scale) { LineJoin = LineJoin.Round, StartCap = LineCap.Round, EndCap = LineCap.Round };
        using var ink = new Pen(Ink, 5 * scale) { LineJoin = LineJoin.Round, StartCap = LineCap.Round, EndCap = LineCap.Round };
        using var font = new Font("Segoe UI Semibold", 15 * scale, GraphicsUnit.Pixel);
        foreach (var (shape, from, to, label) in _marks)
        {
            using var path = new GraphicsPath();
            var box = Rectangle.FromLTRB(Math.Min(from.X, to.X), Math.Min(from.Y, to.Y), Math.Max(from.X, to.X), Math.Max(from.Y, to.Y));
            var at = new PointF(box.Left, box.Bottom + 10 * scale);
            switch (shape)
            {
                case "circle":
                    path.AddEllipse(box);
                    break;
                case "highlight":
                    path.AddRectangle(box);
                    break;
                default: // an arrow that ends at the spot; "point" comes in from the lower right
                    var tip = shape == "arrow" ? to : from;
                    var tail = shape == "arrow" ? from : new Point((int)(from.X + 70 * scale), (int)(from.Y + 70 * scale));
                    var angle = MathF.Atan2(tail.Y - tip.Y, tail.X - tip.X);
                    path.AddLine(tail, tip);
                    path.StartFigure();
                    PointF Wing(float turn) => new(tip.X + 24 * scale * MathF.Cos(angle + turn), tip.Y + 24 * scale * MathF.Sin(angle + turn));
                    path.AddLines([Wing(0.5f), tip, Wing(-0.5f)]);
                    at = new PointF(tail.X, tail.Y + 8 * scale);
                    break;
            }
            g.DrawPath(under, path);
            g.DrawPath(ink, path);
            if (label.Length == 0)
                continue;
            var size = g.MeasureString(label, font, (int)(320 * scale));
            at = new PointF(Math.Clamp(at.X, Left, Math.Max(Left, Right - size.Width - 24 * scale)),
                Math.Clamp(at.Y, Top, Math.Max(Top, Bottom - size.Height - 16 * scale)));
            var plate = new RectangleF(at.X, at.Y, size.Width + 20 * scale, size.Height + 12 * scale);
            using var round = Shapes.Round(plate, 10 * scale);
            using var back = new SolidBrush(Color.FromArgb(20, 22, 32));
            g.FillPath(back, round);
            g.DrawString(label, font, Brushes.White, new RectangleF(plate.X + 10 * scale, plate.Y + 6 * scale, size.Width + 1, size.Height + 1));
        }
        g.ResetTransform();
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
            _off.Dispose();
        base.Dispose(disposing);
    }
}
