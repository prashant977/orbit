"""Audio: sources (WAV, mic), energy VAD, pluggable STT, voice pipeline."""

from .sources import mic_chunks, read_wav, wav_chunks, write_wav
from .speech_vad import SpeechVAD
from .stt import FakeSTT, make_stt
from .vad import EnergyVAD, rms_dbfs
from .voice import VoiceEvent, VoicePipeline

__all__ = [
    "EnergyVAD",
    "FakeSTT",
    "SpeechVAD",
    "VoiceEvent",
    "VoicePipeline",
    "make_stt",
    "mic_chunks",
    "read_wav",
    "rms_dbfs",
    "wav_chunks",
    "write_wav",
]
