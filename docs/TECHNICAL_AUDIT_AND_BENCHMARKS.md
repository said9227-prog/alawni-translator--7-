# Technical Audit, Engine Evaluation & Benchmark Dataset

## Phase 1–2: Audit of `DavidVentura/offline-translator`
- **Original Repository**: `https://github.com/DavidVentura/offline-translator` (GPL-3.0-or-later)
- **Original Core Engine**: C++ NMT runtime compiled via CMake + Android NDK (`arm64-v8a`, `armeabi-v7a`, `x86_64`), paired with downloadable language packs, local SQLite storage, language detection, and TTS.

## Phase 3–4: Argos Translate & LibreTranslate Evaluation

| Component | `ar ↔ en` | `id ↔ en` | `ar ↔ id` | Package Footprint (`ar`, `en`, `id`) | Integration Notes |
|---|---|---|---|---|---|
| **Argos Translate (`.argosmodel`)** | Direct (`ar_en`, `en_ar`) | Direct (`id_en`, `en_id`) | 2-Step Pivot via `en` | ~349 MB total (`argospm-index`) | Pure CTranslate2 + SentencePiece models (`metadata.json` + `model/model.bin`) |
| **LibreTranslate REST API** | Direct (`ar↔en`) | Direct (`id↔en`) | Direct or 2-Step Pivot (`ar→en→id`) | Server-side (0 MB on APK) | Built on Argos Translate; supports public HTTPS & private self-hosted servers |

### Selected Architecture for Alawni Translator
- **Exclusive Translation Stack**: Proprietary translation engines (ML Kit, Google Cloud, DeepL, OpenAI) are completely excluded.
- **Argos Package Manager (`ArgosModelRepository`)**:
  - Fetches package index from `https://raw.githubusercontent.com/argosopentech/argospm-index/main/index.json` for `ar_en`, `en_ar`, `id_en`, and `en_id`.
  - Streams `.argosmodel` files with HTTP `Range` pause/resume, smoothed download rate (`KB/s` / `MB/s`), percentage (`%`), ETA remaining, ZIP entry validation, and SHA-256 verification.
- **Argos Runtime Execution Constraint (Important Truthful Disclosure)**:
  - Argos Translate's inference runtime relies on Python + C++ `libctranslate2.so` + `libsentencepiece.so`. Without a pre-compiled `libargos_ctranslate2_jni.so` native library bundled in `jniLibs`, the Android app validates and stores `.argosmodel` files locally and executes translation via a local/private LibreTranslate server (`127.0.0.1:5000` or user-configured HTTPS/LAN LibreTranslate endpoint). If neither a local daemon nor `libargos_ctranslate2_jni.so` is present, offline mode reports the exact missing runtime state rather than faking results.

## Phase 5: Reference Evaluation Corpus

| # | Direction | Category | Source Text | Reference Expected Meaning |
|---|---|---|---|---|
| 1 | `ar → en` | Conversational / Greeting | السلام عليكم، كيف حالك اليوم؟ اشتقت إليك كثيراً. | Peace be upon you, how are you today? I missed you a lot. |
| 2 | `en → ar` | Romantic / Emotional | Even when we are miles apart, my heart stays close to yours. | حتى عندما تفصلنا الأميال، يظل قلبي قريباً من قلبك. |
| 3 | `ar → id` (Pivot) | Informal / WhatsApp | طمني عليك أول ما توصل البيت، ولا تنسى تشرب ماء. | Beri tahu aku begitu kamu sampai rumah, dan jangan lupa minum air. |
| 4 | `id → ar` (Pivot) | Formal / Respectful | Terima kasih banyak atas kerja sama dan kesabaran Anda selama ini. | شكراً جزيلاً على تعاونكم وصبركم طوال هذه الفترة. |
| 5 | `en → id` | Idiom | Let's not jump to conclusions before hearing the whole story. | Jangan terburu-buru mengambil kesimpulan sebelum mendengar keseluruhan ceritanya. |
| 6 | `id → en` | Abbreviation / Chat | Maaf baru balas, tadi lagi di jalan. Nanti malam aku kabari ya! | Sorry for the late reply, I was on the road earlier. I'll update you tonight! |
