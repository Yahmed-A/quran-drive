# Small models for harakat / mistake checking (researched 19 Dec 2026)

Earlier work: ~/Projects/manzil-recite (Oct 2026), Quran Muaalem 600M, 2.3 GB, needs GPU server, 7% of correct ayat falsely flagged after tuning, never deployed.

| model | catches wrong haraka? | smallest size | live/streaming | licence | notes |
|---|---|---|---|---|---|
| **HisnLabs/tajweed-v2** | yes (phonemes incl. short vowels; "another vowel" = clear mistake) + madd, ghunnah etc. | **23 MB int8 ONNX** (20.6M params) | no: one ayah/phrase ≤30 s per call; 28 ms for 4 s audio, 74 ms for 10 s (M1 Max CPU, int8) | **Apache-2.0**, not gated | distilled from Muaalem v3.2. 7.0% PER on QDAT (159 learners, human labels); teacher 4.9%. 4–9% of correct words still get a false remark. Hafs + Warsh |
| Muno459/zipformer_p-quran | yes (consonant+haraka phonemes) | 73 MB int8 | yes, sherpa-onnx streaming | NPL-1.1: no profit, gated, share-alike | PER 11.6% (13.5% phone mic) vs gold, no learner-error eval |
| Muno459/fastconformer-quran(-streaming) | offline: full harakat text + pron. head; streaming: tokens only | 219 MB fp16 / 132 MB int8 streaming | streaming variant yes (~1 s chunks) | NPL-1.1, gated | 80% TPR / 9% FPR mispronunciation (machine labels) |
| Abdou/quran-asr-tiny | **no** (letters only) | **19 MB int8** | offline per clip; sherpa-onnx Android/iOS | **MIT** | good for word tracking without Google: 3.4% WER on unseen reciters, 18% WER on phone clips |
| adnanfet/khatma-model | no | 89 MB | browser | CC-BY-4.0 | follow-along only |
| WalawAya (arXiv 2612.29162, 17 Dec 2026) | tajweed rules (harakat not stated) | 75 MiB, 273 MB RAM | Android/Flutter, ~1 s | weights not published (abstract) | Tajweed F1 86% in 21-user study |

## Best fit for Qur'an Drive
tajweed-v2 (23 MB, Apache-2.0) as an after-each-ayah check on the phone: offline, no server, fast.
Possible full on-device stack: quran-asr-tiny (19 MB) for live word tracking + tajweed-v2 per ayah ≈ 42 MB, replacing Google's recogniser.
Risks: Android lets only one app hold the mic, so to record the audio ourselves we may have to drop Google's recogniser; 4–9% false remarks on correct words (show as "check this", never a hard beep); no streaming harakat check.
Next step (light): run tajweed-v2 on the Mac against the Manzil eval recordings (correct reciters + word-swapped controls) and some of the user's own recordings. Never TTS.

## Mac test of Tajweed v2 (19 Dec 2026)
Model + its code in ~/Projects/manzil-recite/models/tajweed-v2 (own .venv: onnxruntime, faster-whisper, quran-transcript, levenshtein). Scripts + results: tools/tajweed-eval/ (run from the model folder with its .venv; ffmpeg = imageio-ffmpeg binary from the Manzil venv).
Data: Manzil eval set, 6 reciters × 32 ayat of correct recitation + 28 word cut/swap clips.
- Speed: 0.09 s mean per ayah on the M4 CPU (int8), clips ~17 s. Max 0.2 s.
- Ayat > 30 s (27 clips, e.g. 2:255) break it (model limit) and 16 crashed in imam.py ("string index out of range"): long ayat must be split into phrases.
- Correct ayat ≤ 30 s (149 clips, 1,177 words): **20 words got a false "clear mistake" (1.7 per 100 words, 15 clips)** + 7 subtle idgham notes. Causes: a pause mid-ayah read as a mistake (ٱلشَّهَـٰدَةِ ت→ه, هُوَ at a stop in 59:22: the same waqf problem Manzil fixed), س→ش in كَسَبَ (same known confusion), a few one-offs.
- Word cut out / swapped: 25 of 28 caught.
- Not measured: real harakat mistakes (no clips with a wrong vowel; the card's learner test says 7% phoneme error). Needs the user's own recordings with deliberate slips.
