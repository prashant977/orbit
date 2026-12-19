namespace Orbit;

/// <summary>Reads replies aloud with the voices built into Windows. Nothing leaves this PC.</summary>
internal sealed class Voice
{
    private const int Async = 1, Purge = 2, PlainText = 16;

    private readonly dynamic? _sapi;
    private readonly dynamic? _hindi;
    private readonly List<(string Name, dynamic Token)> _voices = [];
    private dynamic? _usual;

    public Voice()
    {
        try
        {
            if (Type.GetTypeFromProgID("SAPI.SpVoice") is not { } type)
                return;
            dynamic sapi = Activator.CreateInstance(type)!;
            _usual = sapi.Voice;
            dynamic all = sapi.GetVoices("", "");
            for (var i = 0; i < (int)all.Count; i++)
                _voices.Add(((string)all.Item(i).GetDescription(0), all.Item(i)));
            dynamic hindi = sapi.GetVoices("Language=439", "");
            if ((int)hindi.Count > 0)
                _hindi = hindi.Item(0);
            _sapi = sapi;
        }
        catch (Exception)
        {
            // No Windows voice: replies stay on the screen.
        }
    }

    public string[] Names => [.. _voices.Select(v => v.Name)];

    public bool CanSpeak(string text)
    {
        var devanagari = text.Any(c => c is >= 'ऀ' and <= 'ॿ');
        return _sapi is not null && (!devanagari || _hindi is not null);
    }

    /// <summary>The voice for replies; an unknown or empty name keeps the current one.</summary>
    public void Use(string name)
    {
        foreach (var (known, token) in _voices)
            if (known == name)
                _usual = token;
    }

    public bool Speaking
    {
        get
        {
            try
            {
                return _sapi is not null && !(bool)_sapi.WaitUntilDone(0);
            }
            catch (Exception)
            {
                return false;
            }
        }
    }

    /// <summary>Starts reading `text`. False when no voice here can say it.</summary>
    public bool Speak(string text)
    {
        var sapi = _sapi;
        var hindi = _hindi;
        var devanagari = text.Any(c => c is >= 'ऀ' and <= 'ॿ');
        if (sapi is null || (devanagari && hindi is null))
            return false;
        try
        {
            if (_usual is not null)
                sapi.Voice = devanagari ? hindi : _usual;
            sapi.Rate = -1;
            sapi.Speak(text, Async | Purge | PlainText);
            return true;
        }
        catch (Exception)
        {
            return false;
        }
    }

    public void Stop()
    {
        try
        {
            _sapi?.Speak("", Async | Purge);
        }
        catch (Exception)
        {
            // Nothing was being said.
        }
    }
}
