"""
Live check of your Modulate key + the exact protocol the Android app uses.

    pip install websockets soundfile numpy scipy
    export MODULATE_API_KEY=...        # do not paste the key into code
    python scripts/test_modulate.py clip.wav

Prints every frame the server returns. Expected: type=frame messages with verdict
synthetic / non-synthetic / no-content, then type=done. Close code 4001 = bad key,
4029 = no credits.
"""
import asyncio, json, math, os, sys
import numpy as np, soundfile as sf, websockets
from scipy.signal import resample_poly

URL = ("wss://platform.modulate.ai/api/velma-2-synthetic-voice-detection-streaming"
       "?api_key={k}&audio_format=s16le&sample_rate=16000&num_channels=1")

def load(path):
    w, sr = sf.read(path, dtype="float32")
    if w.ndim > 1: w = w.mean(axis=1)
    if sr != 16000:
        g = math.gcd(sr, 16000); w = resample_poly(w, 16000 // g, sr // g)
    return (np.clip(w, -1, 1) * 32767).astype("<i2").tobytes()

async def main(path):
    key = os.environ.get("MODULATE_API_KEY")
    if not key: sys.exit("Set MODULATE_API_KEY")
    pcm = load(path)
    async with websockets.connect(URL.format(k=key), max_size=None) as ws:
        async def reader():
            try:
                async for m in ws: print(m)
            except websockets.ConnectionClosed as e:
                print("closed", e.code, e.reason)
        r = asyncio.create_task(reader())
        step = 16000 * 2 // 5            # 200 ms chunks, like the app
        for i in range(0, len(pcm), step):
            await ws.send(pcm[i:i + step]); await asyncio.sleep(0.2)
        await ws.send("")                # empty text frame = end of audio
        await asyncio.wait_for(r, 60)

asyncio.run(main(sys.argv[1]))
