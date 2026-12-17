using System.Media;

namespace Orbit;

/// <summary>Two soft notes in place of words: up when Orbit is listening, down when it is done.</summary>
internal static class Chime
{
    private const int Rate = 44100;
    private static readonly SoundPlayer Up = Notes(660, 990), Down = Notes(990, 740);

    public static void Wake() => Up.Play();

    public static void Done() => Down.Play();

    private static SoundPlayer Notes(params double[] notes)
    {
        const int each = Rate / 9;
        var count = each * notes.Length + Rate / 6;
        var wav = new MemoryStream();
        var w = new BinaryWriter(wav);
        w.Write("RIFF"u8);
        w.Write(36 + count * 2);
        w.Write("WAVEfmt "u8);
        w.Write(16);
        w.Write((short)1);
        w.Write((short)1);
        w.Write(Rate);
        w.Write(Rate * 2);
        w.Write((short)2);
        w.Write((short)16);
        w.Write("data"u8);
        w.Write(count * 2);
        for (var i = 0; i < count; i++)
        {
            var sum = 0.0;
            for (var n = 0; n < notes.Length; n++)
            {
                var t = (i - n * each) / (double)Rate;
                if (t >= 0)
                    sum += Math.Sin(2 * Math.PI * notes[n] * t) * Math.Min(1, t * 200) * Math.Exp(-14 * t);
            }
            w.Write((short)(sum * 0.12 * short.MaxValue));
        }
        wav.Position = 0;
        var player = new SoundPlayer(wav);
        player.Load();
        return player;
    }
}
