package com.example.shizuku;

import android.os.ParcelFileDescriptor;

// Runs inside a Shizuku "user service" process (shell identity), which is allowed to
// capture the phone-call audio that Android hides from normal apps.
interface IAudioCaptureService {
    // Transaction code reserved by Shizuku for the destroy callback.
    void destroy() = 16777114;

    // Starts capturing far-end call audio. Returns the read end of a pipe that carries
    // raw PCM: signed 16-bit little-endian, 16 kHz, mono. Throws IllegalStateException on failure.
    ParcelFileDescriptor startCapture() = 1;

    void stopCapture() = 2;

    // Human readable status, e.g. "VOICE_DOWNLINK@16000" or the last error list.
    String getStatus() = 3;
}
