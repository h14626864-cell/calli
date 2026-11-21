"""
Export the pretrained AASIST-L anti-spoofing model to ONNX.

Run this on your PC (not on the phone):

    git clone https://github.com/clovaai/aasist
    cd aasist
    pip install torch onnx onnxruntime numpy
    # copy this file into the aasist folder, then:
    python export_aasist_onnx.py

Result: antispoof.onnx  ->  put it in app/src/main/assets/models/antispoof.onnx

Model contract (for the Kotlin side):
    input  "wave"   float32 [1, 64600]   16 kHz mono, about 4.04 s, range [-1, 1], no normalization
    output "logits" float32 [1, 2]       logits[1] = bona fide (human), logits[0] = spoof
    score = logits[1] - logits[0]        higher = more likely human

Notes:
- The weights path below is where the AASIST repo keeps its pretrained files.
  If your clone has them elsewhere, change WEIGHTS.
- If torch.onnx.export fails on some op, send me the full error message.
"""
import json
from importlib import import_module

import numpy as np
import onnxruntime as ort
import torch

CONF = "config/AASIST-L.conf"
WEIGHTS = "models/weights/AASIST-L.pth"
OUT = "antispoof.onnx"
NB_SAMP = 64600


class Wrap(torch.nn.Module):
    """AASIST returns (last_hidden, logits); we only export the logits."""

    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, x):
        _, out = self.m(x)
        return out


def main():
    with open(CONF) as f:
        cfg = json.load(f)
    model_cfg = cfg["model_config"]
    module = import_module("models.{}".format(model_cfg["architecture"]))
    model = module.Model(model_cfg)
    state = torch.load(WEIGHTS, map_location="cpu")
    model.load_state_dict(state)
    model.eval()

    wrapped = Wrap(model).eval()
    dummy = torch.randn(1, NB_SAMP)

    torch.onnx.export(
        wrapped,
        dummy,
        OUT,
        input_names=["wave"],
        output_names=["logits"],
        opset_version=17,
        do_constant_folding=True,
    )
    print("Exported:", OUT)

    # Sanity check: PyTorch output vs ONNX Runtime output
    with torch.no_grad():
        ref = wrapped(dummy).numpy()
    sess = ort.InferenceSession(OUT, providers=["CPUExecutionProvider"])
    got = sess.run(None, {"wave": dummy.numpy()})[0]
    print("PyTorch :", ref)
    print("ONNX    :", got)
    print("Max abs diff:", float(np.abs(ref - got).max()))


if __name__ == "__main__":
    main()
