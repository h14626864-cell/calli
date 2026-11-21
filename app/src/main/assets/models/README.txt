Aman On-Device ONNX Models Directory
====================================

Place optional pretrained ONNX models here to automatically upgrade from the
built-in Kotlin DSP fallbacks (NoiseSuppressor + Spectral Gating + MFCC/F0 Voiceprint)
to neural on-device inference via ONNX Runtime Android.

1. Speech Denoiser (RNNoise / GTCRN / DeepFilterNet ONNX):
   Target path: app/src/main/assets/models/denoiser_rnnoise.onnx
   Recommended source:
   - Sherpa-ONNX GTCRN speech enhancement model (lightweight, 16kHz):
     https://github.com/k2-fsa/sherpa-onnx/releases/tag/speech-enhancement-models
     (e.g., gtcrn_simple.onnx renamed to denoiser_rnnoise.onnx)
   - Or DeepFilterNet / RNNoise ONNX export accepting float32 [1, N] waveform at 16kHz.

2. Speaker Verification (ECAPA-TDNN / 3D-Speaker ONNX):
   Target path: app/src/main/assets/models/speaker_ecapa_tdnn.onnx
   Recommended source:
   - Sherpa-ONNX speaker identification ONNX models (16kHz, 80-dim log-mel FBank input):
     https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models
     (e.g., wespeaker_en_voxceleb_resnet34.onnx or 3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx
      or SpeechBrain ECAPA-TDNN ONNX export, renamed to speaker_ecapa_tdnn.onnx)
   - Expected input tensor: float32 [1, T, 80] log-mel filterbanks (or [1, N] waveform);
     output: float32 [1, D] speaker embedding vector.

When these files are absent, Aman automatically uses its pure-Kotlin Spectral Gating
Denoiser + Android NoiseSuppressor/AcousticEchoCanceler + 13-MFCC / F0 / Spectral /
Prosody Voiceprint Verifier without errors.
