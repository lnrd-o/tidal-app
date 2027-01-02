"""Records what the Beat This! network answers for the synthetic songs of the D'JAI meter.

First write the spectrograms:   DJAI_MELS=<folder> gradlew :core:test --tests "*MeterSpectrograms*"
Then record the answers:        python tools/model/record_meter_logits.py <folder>

It needs onnxruntime and numpy. The songs are made by rule, so nothing here holds music by anyone.
"""
import gzip
import pathlib
import struct
import sys

import numpy as np
import onnxruntime as ort

ROOT = pathlib.Path(__file__).resolve().parents[2]
BORDER = 6


def main() -> None:
    folder = pathlib.Path(sys.argv[1])
    options = ort.SessionOptions()
    options.intra_op_num_threads = 6
    session = ort.InferenceSession(str(ROOT / "app/src/main/assets/beatthis/beat_this_small0.onnx"), options, providers=["CPUExecutionProvider"])
    window = session.get_inputs()[0].shape[1]
    mels = sorted(folder.glob("*.mel"))
    out = bytearray(struct.pack(">ii", int((folder / "version").read_text()), len(mels)))
    for path in mels:
        spect = np.frombuffer(path.read_bytes(), "<f4").reshape(-1, 128)
        frames = len(spect)
        # The same windows, in the same order, as BeatDecoder.windowStarts and aggregate.
        step = window - 2 * BORDER
        starts = list(range(-BORDER, frames - BORDER, step))
        if frames > step:
            starts[-1] = frames - (window - BORDER)
        answer = np.full((2, frames), -1000.0, np.float32)
        filled = np.zeros(frames, bool)
        for start in starts:
            block = np.zeros((window, 128), np.float32)
            a, b = max(0, start), min(frames, start + window)
            block[a - start:b - start] = spect[a:b]
            found = session.run(None, {"spect": block[None]})
            a, b = max(0, start + BORDER), min(frames, start + window - BORDER)
            keep = np.arange(a, b)[~filled[a:b]]
            for k in range(2):
                answer[k, keep] = found[k][0][keep - start]
            filled[keep] = True
        name = path.stem.encode()
        out += struct.pack(">H", len(name)) + name + struct.pack(">i", frames)
        out += np.clip(np.round(answer * 8), -128, 127).astype(np.int8).tobytes()
        print(path.stem, frames, int((answer[0] > 0).sum()), int((answer[1] > 0).sum()), flush=True)
    target = ROOT / "core/src/test/resources/djai/meter_logits.bin.gz"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(gzip.compress(bytes(out), 9, mtime=0))
    print(target, target.stat().st_size)


main()
