import sys, time, json, subprocess, numpy as np
M = '/Users/yiasirahmed/Projects/manzil-recite/models/tajweed-v2'
sys.path.insert(0, M)
from inference import hear
import imam
from quran_transcript import Aya
def load(path):
    raw = subprocess.run(['/Users/yiasirahmed/Projects/manzil-recite/.venv/lib/python3.12/site-packages/imageio_ffmpeg/binaries/ffmpeg-macos-aarch64-v7.1', '-v', 'quiet', '-i', path, '-ar', '16000', '-ac', '1', '-f', 's16le', '-'], capture_output=True).stdout
    return np.frombuffer(raw, '<i2').astype(np.float32) / 32768
def check(path, s, a):
    x = load(path); t = time.time()
    heard, probs, times = hear(x)
    dt = time.time() - t
    words = Aya(s, a).get().uthmani.split(' ')
    ref = imam.recited(words, heard)
    res = imam.listen(ref, heard, heard_probs=probs, min_prob=0.3, min_prob_jali=0.7, langs=('en',), heard_times=times)
    return len(x) / 16000, dt, res
if __name__ == '__main__':
    dur, dt, res = check(sys.argv[1], int(sys.argv[2]), int(sys.argv[3]))
    print(f'audio {dur:.1f}s, model {dt:.2f}s')
    for w in res:
        print(w['word'], w['ok'], json.dumps(w['notes'], ensure_ascii=False)[:300])
