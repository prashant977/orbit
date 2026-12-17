using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;

namespace Orbit;

internal enum OrbState { Off, Idle, Listening, Thinking, Acting, Asking, Speaking }

/// <summary>
/// The floating glass ball: a lit 3D sphere with colored light flowing inside,
/// drawn per pixel into a window with per-pixel transparency. One tap talks, a
/// double tap opens the panel, dragging moves it.
/// </summary>
internal sealed class OrbForm : Form
{
    private const int LogicalWidth = 380, LogicalHeight = 250, Margins = 78;
    private const float Radius = 44;

    private readonly System.Windows.Forms.Timer _frames = new() { Interval = 33 };
    private readonly System.Windows.Forms.Timer _singleTap = new() { Interval = SystemInformation.DoubleClickTime };
    private readonly System.Windows.Forms.Timer _captionOff = new();
    private readonly System.Diagnostics.Stopwatch _clock = System.Diagnostics.Stopwatch.StartNew();
    private Surface? _surface;
    private OrbState _state = OrbState.Off;
    private string _caption = "";
    private float _time, _level, _targetLevel, _speed = 0.3f, _energy = 0.2f, _warm, _gray = 1;
    private double _last;
    private int _skip;
    private Point _down;
    private bool _dragging, _pressed;

    public event Action? Tapped;
    public event Action? Opened;

    public OrbForm()
    {
        Text = "Orbit orb";
        FormBorderStyle = FormBorderStyle.None;
        ShowInTaskbar = false;
        StartPosition = FormStartPosition.Manual;
        Cursor = Cursors.Hand;
        _frames.Tick += (_, _) => Frame();
        _singleTap.Tick += (_, _) =>
        {
            _singleTap.Stop();
            Tapped?.Invoke();
        };
        _captionOff.Tick += (_, _) =>
        {
            _captionOff.Stop();
            _caption = "";
        };
    }

    /// <summary>Where the ball is on the screen.</summary>
    public Rectangle Ball
    {
        get
        {
            int r = (int)(Radius * Scaling), m = (int)(Margins * Scaling);
            return new Rectangle(Right - m - r, Bottom - m - r, 2 * r, 2 * r);
        }
    }

    private float Scaling => DeviceDpi / 96f;

    public void Set(OrbState state)
    {
        _state = state;
        if (state != OrbState.Listening)
            _targetLevel = 0;
        // While Orbit works, its own clicks must pass through to what is underneath.
        if (IsHandleCreated)
            Native.ClickThrough(Handle, state == OrbState.Acting);
    }

    public void Level(float v) => _targetLevel = v;

    public void Say(string text, int seconds = 8)
    {
        _caption = text;
        _captionOff.Stop();
        if (text.Length > 0 && seconds > 0)
        {
            _captionOff.Interval = seconds * 1000;
            _captionOff.Start();
        }
    }

    /// <summary>Back at rest: a caption that was there to stay goes soon.</summary>
    public void CaptionDone()
    {
        if (!_captionOff.Enabled && _caption.Length > 0)
            Say(_caption, 4);
    }

    protected override bool ShowWithoutActivation => true;

    protected override CreateParams CreateParams
    {
        get
        {
            var p = base.CreateParams;
            p.ExStyle |= Native.WS_EX_LAYERED | Native.WS_EX_NOACTIVATE | Native.WS_EX_TOPMOST | Native.WS_EX_TOOLWINDOW;
            return p;
        }
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        Native.HideFromCapture(Handle);
        Fit();
        var area = Screen.PrimaryScreen!.WorkingArea;
        Location = new Point(area.Right - Width, area.Bottom - Height);
        _frames.Start();
    }

    protected override void OnDpiChanged(DpiChangedEventArgs e)
    {
        base.OnDpiChanged(e);
        Fit();
    }

    private void Fit()
    {
        Size = new Size((int)(LogicalWidth * Scaling), (int)(LogicalHeight * Scaling));
        _surface?.Dispose();
        _surface = new Surface(Width, Height);
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == Native.WM_MOUSEACTIVATE)
        {
            m.Result = Native.MA_NOACTIVATE;
            return;
        }
        base.WndProc(ref m);
    }

    protected override void OnMouseDown(MouseEventArgs e)
    {
        base.OnMouseDown(e);
        if (e.Button != MouseButtons.Left)
            return;
        _down = e.Location;
        _pressed = true;
        _dragging = false;
        if (e.Clicks == 2)
        {
            _singleTap.Stop();
            _pressed = false;
            Opened?.Invoke();
        }
    }

    protected override void OnMouseMove(MouseEventArgs e)
    {
        base.OnMouseMove(e);
        if (!_pressed)
            return;
        var slack = SystemInformation.DragSize;
        _dragging |= Math.Abs(e.X - _down.X) > slack.Width || Math.Abs(e.Y - _down.Y) > slack.Height;
        if (_dragging)
            Location = new Point(Left + e.X - _down.X, Top + e.Y - _down.Y);
    }

    protected override void OnMouseUp(MouseEventArgs e)
    {
        base.OnMouseUp(e);
        if (_pressed && !_dragging && e.Button == MouseButtons.Left)
            _singleTap.Start(); // unless a second tap follows
        _pressed = false;
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _frames.Dispose();
            _singleTap.Dispose();
            _captionOff.Dispose();
            _surface?.Dispose();
        }
        base.Dispose(disposing);
    }

    // ------------------------------------------------------------- drawing
    private void Frame()
    {
        // A resting ball moves slowly, and a talking one shares the processor with the voice: half the frames do.
        if ((_state == OrbState.Speaking || (_state is OrbState.Idle or OrbState.Off && _targetLevel < 0.05f)) && (_skip ^= 1) == 1)
            return;
        var now = _clock.Elapsed.TotalSeconds;
        var dt = (float)Math.Min(0.1, now - _last);
        _last = now;
        Step(dt);
        Render();
        if (Visible)
            _surface!.Show(Handle, Location);
    }

    private void Step(float dt)
    {
        var (speed, energy) = _state switch
        {
            OrbState.Listening => (0.9f, 0.55f),
            OrbState.Thinking => (2.4f, 0.75f),
            OrbState.Acting => (1.7f, 0.65f),
            OrbState.Asking => (0.8f, 0.6f),
            OrbState.Speaking => (1.1f, 0.6f),
            OrbState.Idle => (0.35f, 0.25f),
            _ => (0.12f, 0.05f),
        };
        var ease = 1 - MathF.Exp(-dt * 5);
        _speed += (speed - _speed) * ease;
        _energy += (energy - _energy) * ease;
        _warm += ((_state == OrbState.Asking ? 1 : 0) - _warm) * ease;
        _gray += ((_state == OrbState.Off ? 1 : 0) - _gray) * ease;
        _level += (_targetLevel - _level) * (1 - MathF.Exp(-dt * (_targetLevel > _level ? 9 : 3.5f))); // up with the voice, down softly
        _time += dt * _speed * (1 + _level);
    }

    private unsafe void Render()
    {
        var s = _surface!;
        s.Clear();
        if (_caption.Length > 0)
            Caption(s);
        s.Graphics.Flush(FlushIntention.Sync);

        float scale = Scaling, r = Radius * scale * (1 + 0.16f * _level + 0.02f * MathF.Sin(_time * 1.7f));
        float cx = s.Width - Margins * scale, cy = s.Height - Margins * scale;
        float t = _time, energy = _energy + _level * 0.6f, warm = _warm, gray = _gray, level = _level;
        int reach = (int)((Margins - 1) * scale), x0 = (int)cx - reach, y0 = (int)cy - reach, size = 2 * reach;
        var bits = (uint*)s.Bits;
        int width = s.Width;
        float sinT = MathF.Sin(t * 0.6f), cosT = MathF.Cos(t * 0.6f);
        float maxD = reach / r;

        Parallel.For(0, size, row =>
        {
            int y = y0 + row;
            for (int x = x0; x < x0 + size; x++)
            {
                float u = (x + 0.5f - cx) / r, v = (y + 0.5f - cy) / r, d2 = u * u + v * v;
                if (d2 > maxD * maxD)
                    continue;
                // The rim breathes with the voice.
                float d = MathF.Sqrt(d2), angle = MathF.Atan2(v, u);
                float edge = 1 + (0.012f + 0.07f * level) * (MathF.Sin(angle * 3 + t * 2.1f) + MathF.Sin(angle * 5 - t * 2.9f) * 0.6f);
                float q = d / edge, aa = 1.4f / r;
                float cover = Math.Clamp((1 - q) / aa + 0.5f, 0, 1);

                // The halo of light around the ball.
                float far = Math.Max(0, q - 1), fade = Math.Clamp((maxD - d) / (maxD - 1), 0, 1);
                float halo = MathF.Exp(-far * 5.5f) * fade * fade * (0.10f + 0.55f * energy);
                float hx = 0.5f + 0.5f * MathF.Sin(angle + t * 1.3f), hy = 0.5f + 0.5f * MathF.Sin(angle * 2 - t);
                float R = halo * (0.35f + 0.65f * hx), G = halo * (0.35f + 0.30f * hy), B = halo, A = halo;

                if (cover > 0)
                {
                    float k = Math.Min(q, 0.9999f) / Math.Max(d, 1e-4f), nx = u * k, ny = v * k;
                    float nz = MathF.Sqrt(Math.Max(0, 1 - nx * nx - ny * ny));
                    float r1 = 0.02f, g1 = 0.02f, b1 = 0.07f;
                    // Three shells of light inside the glass, each turning on its own: depth.
                    for (int layer = 0; layer < 3; layer++)
                    {
                        float depth = 1 - 0.27f * layer, px = nx * depth, py = ny * depth, pz = nz * depth;
                        float ca = layer == 1 ? cosT : sinT, sa = layer == 1 ? -sinT : cosT;
                        float ax = px * ca + pz * sa, az = -px * sa + pz * ca, ay = py;
                        for (int i = 0; i < 2; i++)
                        {
                            ax += 0.55f * MathF.Sin(ay * 2.3f + t * 1.1f + layer * 2.1f);
                            ay += 0.55f * MathF.Sin(az * 2.1f - t * 0.9f + i);
                            az += 0.45f * MathF.Sin(ax * 2.0f + t * 0.7f);
                        }
                        float band = MathF.Exp(-MathF.Abs(MathF.Sin(ax * 1.5f + ay * 1.2f + layer)) * (4.2f - 2.0f * energy));
                        float hue = 0.5f + 0.5f * MathF.Sin(az * 1.4f + layer * 1.7f + t * 0.5f);
                        float hue2 = 0.5f + 0.5f * MathF.Sin(ay * 1.8f - t * 0.4f);
                        float gain = band * (0.45f + 0.9f * energy) * (layer == 0 ? 0.95f : 0.8f);
                        // cyan, blue, violet, pink, a little orange
                        r1 += gain * (0.10f + 1.05f * hue * hue + 0.25f * hue2);
                        g1 += gain * (0.75f * (1 - hue) + 0.30f * hue * hue2 + 0.08f);
                        b1 += gain * (1.10f - 0.45f * hue * hue2);
                    }
                    // Glass: shade away from the light, a bright rim, and two reflections.
                    float light = Math.Max(0, -0.45f * nx - 0.65f * ny + 0.61f * nz);
                    float shade = 0.55f + 0.6f * light, rim = MathF.Pow(1 - nz, 2.6f);
                    float spec = MathF.Pow(Math.Max(0, -0.40f * nx - 0.62f * ny + 0.675f * nz), 60) * 0.95f;
                    float low = MathF.Pow(Math.Max(0, 0.50f * nx + 0.70f * ny + 0.51f * nz), 22) * 0.22f;
                    r1 = r1 * shade + rim * (0.35f + 0.5f * hx) + spec + low * 0.8f;
                    g1 = g1 * shade + rim * (0.50f + 0.2f * hy) + spec + low * 0.9f;
                    b1 = b1 * shade + rim + spec + low;
                    // Roll off the highlights instead of clipping them to white.
                    r1 = 1 - MathF.Exp(-1.45f * r1);
                    g1 = 1 - MathF.Exp(-1.45f * g1);
                    b1 = 1 - MathF.Exp(-1.45f * b1);
                    R += (r1 - R) * cover;
                    G += (g1 - G) * cover;
                    B += (b1 - B) * cover;
                    A += (1 - A) * cover;
                }
                if (warm > 0.01f)
                {
                    float l = 0.3f * R + 0.5f * G + 0.4f * B;
                    R += (l * 1.45f - R) * warm;
                    G += (l * 0.85f - G) * warm;
                    B += (l * 0.25f - B) * warm;
                }
                if (gray > 0.01f)
                {
                    float l = 0.3f * R + 0.5f * G + 0.2f * B;
                    R += (l - R) * gray * 0.85f;
                    G += (l - G) * gray * 0.85f;
                    B += (l - B) * gray * 0.85f;
                }
                A = Math.Clamp(A, 0, 1);
                uint a = (uint)(A * 255);
                if (a != 0)
                    bits[y * width + x] = a << 24 | Byte(R, A) << 16 | Byte(G, A) << 8 | Byte(B, A);
            }
        });
    }

    private static uint Byte(float v, float alpha) => (uint)(Math.Clamp(v, 0, alpha) * 255);

    private void Caption(Surface s)
    {
        var g = s.Graphics;
        float scale = Scaling;
        using var font = new Font("Segoe UI", 14 * scale, GraphicsUnit.Pixel);
        using var format = new StringFormat { Trimming = StringTrimming.EllipsisWord };
        float bottom = s.Height - (Margins + Radius + 36) * scale, right = s.Width - 12 * scale, pad = 12 * scale;
        var room = new SizeF(s.Width - 24 * scale - 2 * pad, bottom - 4 * scale - 1.4f * pad);
        var text = g.MeasureString(_caption, font, room, format);
        var box = new RectangleF(right - text.Width - 2 * pad, bottom - text.Height - 1.4f * pad, text.Width + 2 * pad, text.Height + 1.4f * pad);
        using var path = Shapes.Round(box, 13 * scale);
        using var back = new SolidBrush(Color.FromArgb(232, 20, 22, 32));
        using var line = new Pen(Color.FromArgb(70, 150, 160, 255), scale);
        g.FillPath(back, path);
        g.DrawPath(line, path);
        g.DrawString(_caption, font, Brushes.White, new RectangleF(box.X + pad, box.Y + 0.7f * pad, text.Width + 1, text.Height + 1), format);
    }

    /// <summary>A picture of the ball in one state, for checking how it looks.</summary>
    internal Bitmap Picture(OrbState state, float level, string caption, float seconds)
    {
        Set(state);
        Say(caption, 0);
        _targetLevel = level;
        for (float t = 0; t < seconds; t += 0.033f)
            Step(0.033f);
        Render();
        return _surface!.Copy();
    }

    /// <summary>A 32-bit premultiplied bitmap the window is drawn from.</summary>
    private sealed class Surface : IDisposable
    {
        public readonly int Width, Height;
        public readonly IntPtr Bits;
        public readonly Graphics Graphics;
        private readonly IntPtr _dc, _dib, _old;
        private readonly Bitmap _bitmap;

        public Surface(int width, int height)
        {
            (Width, Height) = (width, height);
            var info = new Native.BitmapInfo { Size = 40, Width = width, Height = -height, Planes = 1, BitCount = 32 };
            _dc = Native.CreateCompatibleDC(IntPtr.Zero);
            _dib = Native.CreateDIBSection(_dc, ref info, 0, out Bits, IntPtr.Zero, 0);
            if (_dib == IntPtr.Zero)
                throw new InvalidOperationException("Windows could not make the orb's picture.");
            _old = Native.SelectObject(_dc, _dib);
            _bitmap = new Bitmap(width, height, width * 4, System.Drawing.Imaging.PixelFormat.Format32bppPArgb, Bits);
            Graphics = Graphics.FromImage(_bitmap);
            Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            Graphics.TextRenderingHint = System.Drawing.Text.TextRenderingHint.AntiAliasGridFit;
        }

        public unsafe void Clear() => new Span<byte>((void*)Bits, Width * Height * 4).Clear();

        public Bitmap Copy() => new(_bitmap);

        public void Show(IntPtr window, Point at)
        {
            var size = new Size(Width, Height);
            var from = Point.Empty;
            var blend = new Native.Blend { Alpha = 255, Format = 1 };
            Native.UpdateLayeredWindow(window, IntPtr.Zero, ref at, ref size, _dc, ref from, 0, ref blend, 2);
        }

        public void Dispose()
        {
            Graphics.Dispose();
            _bitmap.Dispose();
            Native.SelectObject(_dc, _old);
            Native.DeleteObject(_dib);
            Native.DeleteDC(_dc);
        }
    }
}

internal static class Shapes
{
    public static GraphicsPath Round(RectangleF r, float radius)
    {
        float d = Math.Min(2 * radius, Math.Min(r.Width, r.Height));
        var p = new GraphicsPath();
        p.AddArc(r.X, r.Y, d, d, 180, 90);
        p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
        p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
        p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
        p.CloseFigure();
        return p;
    }
}
