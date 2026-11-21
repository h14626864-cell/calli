"""
Test the anti-spoofing ONNX model on YOUR clips (recorded through the phone speaker).

Folder layout:
    clips/
      real/   *.wav  (real human voices, played from a phone speaker and recorded by the Aman app/mic)
      fake/   *.wav  (AI voices, same playback + recording path)

Run:
    pip install onnxruntime numpy scipy soundfile
    python eval_detector.py antispoof.onnx clips

What you get:
    - EER (lower is better; 50% = coin flip)
    - A threshold that flags at most ~2% of real clips as fake, and the share of fake clips caught at it
Use at least 30 clips per class, from 2-3 AI voice tools and 2-3 phones.
"""
import glob
import math
import os
import sys

import numpy as np
import onnxruntime as ort
import soundfile as sf
from scipy.signal import resample_poly

SR = 16000
NB_SAMP = 64600
MAX_REAL_FALSE_ALARM = 0.02


def load_wave(path):
    wav, sr = sf.read(path, dtype="float32")
    if wav.ndim > 1:
        wav = wav.mean(axis=1)
    if sr != SR:
        g = math.gcd(sr, SR)
        wav = resample_poly(wav, SR // g, sr // g).astype(np.float32)
    return wav


def windows(wav):
    """Split into non-overlapping 64600-sample windows; pad short clips by repeating."""
    if len(wav) < NB_SAMP:
        reps = int(np.ceil(NB_SAMP / max(len(wav), 1)))
        wav = np.tile(wav, reps)[:NB_SAMP]
        return [wav]
    out = []
    for i in range(0, len(wav) - NB_SAMP + 1, NB_SAMP):
        out.append(wav[i:i + NB_SAMP])
    return out or [wav[:NB_SAMP]]


def score_file(sess, path):
    scores = []
    for w in windows(load_wave(path)):
        logits = sess.run(None, {"wave": w[None, :].astype(np.float32)})[0][0]
        scores.append(float(logits[1] - logits[0]))  # higher = more human
    return float(np.mean(scores))


def eer_and_threshold(real, fake):
    cands = np.sort(np.concatenate([real, fake]))
    best = (1.0, 0.0, None)
    for t in cands:
        far = np.mean(real < t)   # real flagged as fake
        frr = np.mean(fake >= t)  # fake accepted as human
        gap = abs(far - frr)
        if gap < best[0]:
            best = (gap, (far + frr) / 2, t)
    return best[1], best[2]


def safe_threshold(real, fake):
    """Lowest threshold t such that at most MAX_REAL_FALSE_ALARM of real clips score below t."""
    t = np.quantile(real, MAX_REAL_FALSE_ALARM)
    caught = float(np.mean(fake < t))
    return float(t), caught


def main():
    if len(sys.argv) != 3:
        print(__doc__)
        sys.exit(1)
    model_path, root = sys.argv[1], sys.argv[2]
    sess = ort.InferenceSession(model_path, providers=["CPUExecutionProvider"])

    real_files = sorted(glob.glob(os.path.join(root, "real", "*.wav")))
    fake_files = sorted(glob.glob(os.path.join(root, "fake", "*.wav")))
    if len(real_files) < 5 or len(fake_files) < 5:
        print("Need more clips (at least 5 per class to run, 30+ to trust the result).")
        sys.exit(1)

    real = np.array([score_file(sess, p) for p in real_files])
    fake = np.array([score_file(sess, p) for p in fake_files])

    eer, thr_eer = eer_and_threshold(real, fake)
    thr_safe, caught = safe_threshold(real, fake)

    print(f"real clips: {len(real)}  mean score {real.mean():.2f}")
    print(f"fake clips: {len(fake)}  mean score {fake.mean():.2f}")
    print(f"EER: {eer * 100:.1f}%  (threshold {thr_eer:.2f})")
    print(f"Threshold for <= {MAX_REAL_FALSE_ALARM * 100:.0f}% false alarms on real: {thr_safe:.2f}")
    print(f"Fake clips caught at that threshold: {caught * 100:.1f}%")
    print("Score below threshold => flag as possibly AI.")


if __name__ == "__main__":
    main()
