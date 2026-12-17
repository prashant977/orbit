using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text;

namespace Orbit;

internal static class Native
{
    public const int WM_HOTKEY = 0x0312, WM_MOUSEACTIVATE = 0x0021, MA_NOACTIVATE = 3;
    public const int WS_EX_NOACTIVATE = 0x08000000, WS_EX_TOPMOST = 0x8, WS_EX_TOOLWINDOW = 0x80,
        WS_EX_LAYERED = 0x80000, WS_EX_TRANSPARENT = 0x20;
    public const uint MOD_ALT = 1, MOD_CONTROL = 2, MOD_SHIFT = 4, MOD_NOREPEAT = 0x4000;
    private const uint ExcludeFromCapture = 0x11;

    [DllImport("user32.dll", SetLastError = true)]
    public static extern bool RegisterHotKey(IntPtr hWnd, int id, uint modifiers, uint key);

    [DllImport("user32.dll")]
    public static extern bool UnregisterHotKey(IntPtr hWnd, int id);

    [DllImport("user32.dll")]
    private static extern short GetAsyncKeyState(int key);

    [DllImport("user32.dll")]
    public static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll")]
    public static extern bool SetForegroundWindow(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);

    [DllImport("user32.dll")]
    private static extern bool SetWindowDisplayAffinity(IntPtr hWnd, uint affinity);

    public static bool KeyDown(Keys key) => (GetAsyncKeyState((int)key) & 0x8000) != 0;

    public static bool IsOurs(IntPtr hWnd)
    {
        GetWindowThreadProcessId(hWnd, out var pid);
        return pid == Environment.ProcessId;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct BitmapInfo
    {
        public int Size, Width, Height;
        public short Planes, BitCount;
        public int Compression, SizeImage, XPels, YPels, ColorsUsed, ColorsImportant, Colors;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct Blend
    {
        public byte Op, Flags, Alpha, Format;
    }

    [DllImport("gdi32.dll")]
    public static extern IntPtr CreateCompatibleDC(IntPtr dc);

    [DllImport("gdi32.dll")]
    public static extern IntPtr CreateDIBSection(IntPtr dc, ref BitmapInfo info, uint usage, out IntPtr bits, IntPtr section, uint offset);

    [DllImport("gdi32.dll")]
    public static extern IntPtr SelectObject(IntPtr dc, IntPtr item);

    [DllImport("gdi32.dll")]
    public static extern bool DeleteObject(IntPtr item);

    [DllImport("gdi32.dll")]
    public static extern bool DeleteDC(IntPtr dc);

    [DllImport("user32.dll")]
    public static extern bool UpdateLayeredWindow(IntPtr window, IntPtr screen, ref Point at, ref Size size, IntPtr source,
        ref Point from, int key, ref Blend blend, uint flags);

    [DllImport("user32.dll", EntryPoint = "GetWindowLongPtrW")]
    private static extern IntPtr GetWindowLongPtr(IntPtr window, int index);

    [DllImport("user32.dll", EntryPoint = "SetWindowLongPtrW")]
    private static extern IntPtr SetWindowLongPtr(IntPtr window, int index, IntPtr value);

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr window, int attribute, ref int value, int size);

    public static void ClickThrough(IntPtr window, bool on)
    {
        var style = (long)GetWindowLongPtr(window, -20);
        SetWindowLongPtr(window, -20, (IntPtr)(on ? style | (long)WS_EX_TRANSPARENT : style & ~(long)WS_EX_TRANSPARENT));
    }

    /// <summary>Windows 11's rounded corners and shadow; older Windows ignores it.</summary>
    public static void RoundCorners(IntPtr window)
    {
        var round = 2;
        _ = DwmSetWindowAttribute(window, 33, ref round, sizeof(int));
    }

    /// <summary>Keeps this window out of the screenshots a model is sent.</summary>
    public static void HideFromCapture(IntPtr hWnd) => SetWindowDisplayAffinity(hWnd, ExcludeFromCapture);
}

/// <summary>Model keys in Windows Credential Manager: encrypted for this user, never in a file of ours.</summary>
internal static class KeyStore
{
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct Credential
    {
        public uint Flags, Type;
        public string TargetName;
        public string? Comment;
        public System.Runtime.InteropServices.ComTypes.FILETIME LastWritten;
        public uint BlobSize;
        public IntPtr Blob;
        public uint Persist, AttributeCount;
        public IntPtr Attributes;
        public string? TargetAlias, UserName;
    }

    [DllImport("advapi32.dll", EntryPoint = "CredWriteW", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CredWrite(ref Credential credential, uint flags);

    [DllImport("advapi32.dll", EntryPoint = "CredReadW", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CredRead(string target, uint type, uint flags, out IntPtr credential);

    [DllImport("advapi32.dll", EntryPoint = "CredDeleteW", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CredDelete(string target, uint type, uint flags);

    [DllImport("advapi32.dll")]
    private static extern void CredFree(IntPtr credential);

    private static string Target(string vendor) => $"Orbit/{vendor}";

    public static string? Read(string vendor)
    {
        if (!CredRead(Target(vendor), 1, 0, out var p))
            return null;
        try
        {
            var c = Marshal.PtrToStructure<Credential>(p);
            return c.BlobSize == 0 ? null : Marshal.PtrToStringUni(c.Blob, (int)c.BlobSize / 2);
        }
        finally
        {
            CredFree(p);
        }
    }

    public static void Write(string vendor, string key)
    {
        var bytes = Encoding.Unicode.GetBytes(key);
        var blob = Marshal.AllocHGlobal(bytes.Length);
        try
        {
            Marshal.Copy(bytes, 0, blob, bytes.Length);
            var c = new Credential
            {
                Type = 1, // generic
                TargetName = Target(vendor),
                BlobSize = (uint)bytes.Length,
                Blob = blob,
                Persist = 2, // this PC only: never roams
                UserName = vendor,
            };
            if (!CredWrite(ref c, 0))
                throw new Win32Exception();
        }
        finally
        {
            Marshal.FreeHGlobal(blob);
        }
    }

    public static void Delete(string vendor) => CredDelete(Target(vendor), 1, 0);
}
