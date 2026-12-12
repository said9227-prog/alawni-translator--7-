# ALAWNI TRANSLATOR — العوني للترجمة

Professional Android Translation Application for **Arabic (`ar`)**, **English (`en`)**, and **Indonesian (`id`)**, inspired by [`DavidVentura/offline-translator`](https://github.com/DavidVentura/offline-translator) and powered exclusively by **LibreTranslate** and **Argos Translate**.

## Key Features

1. **Six Translation Directions**:
   - Arabic ↔ English (`ar` ↔ `en`)
   - English ↔ Indonesian (`en` ↔ `id`)
   - Arabic ↔ Indonesian (`ar` ↔ `id`) — via transparent two-step English pivot (`ar → en → id` and `id → en → ar`) whenever direct `ar↔id` weights are absent, showing the intermediate English text clearly without claiming direct translation.
2. **Automatic Language Detection**:
   - Pure-Kotlin Unicode Arabic script (`0x0600–0x06FF`) and Indonesian/English lexical detector (`HybridLanguageDetector`).
3. **LibreTranslate + Argos Translate Engine Architecture**:
   - **ONLINE**: Connects exclusively to LibreTranslate (`/translate`, `/languages` connection test), supporting public HTTPS endpoints or self-hosted/private servers running Argos Translate.
   - **OFFLINE**: Uses installed `.argosmodel` packages (`ar_en`, `en_ar`, `id_en`, `en_id`) and connects to a local loopback LibreTranslate/Argos runtime (`127.0.0.1:5000`) when running offline, or surfaces a clear diagnostic if local CTranslate2 runtime/models are missing (never simulates or fakes offline translations).
   - **AUTO**: Translates via LibreTranslate when connected and configured, with automatic fallback to the local offline engine.
4. **Argos Package Manager & Live Download Telemetry**:
   - Syncs `argosopentech/argospm-index/main/index.json` for Arabic (`ar`), English (`en`), and Indonesian (`id`).
   - Displays **download speed** (`KB/s` / `MB/s`), **percentage (`%`)**, **estimated remaining time (`ETA`)**, and explicit **Working / Failed** health indicators per package and in the global download monitor.
   - Supports HTTP `Range` pause/resume, `.argosmodel` ZIP archive verification, SHA-256 verification, and 1-tap deletion.
5. **WhatsApp & Messaging Integration (Privacy-Safe)**:
   - Zero Accessibility Service surveillance.
   - `ACTION_SEND` intake from WhatsApp / messaging apps.
   - `ACTION_PROCESS_TEXT` translucent Quick Translate overlay when selecting text inside WhatsApp.
   - Direct "Share to WhatsApp" and one-tap Clipboard Copy.
   - Optional user-permitted floating translation bubble (`SYSTEM_ALERT_WINDOW`).
6. **SQLite History, Favorites & Cache**:
   - Local Room SQLite database with live search, favorite toggling, individual/bulk deletion, and SHA-256-keyed translation cache.
7. **Arabic RTL & Emerald Material 3 UI**:
   - Emerald Green, crisp White, and Obsidian Dark themes with bundled `Cairo` (Arabic + Latin), `Plus Jakarta Sans`, and `JetBrains Mono` fonts.
8. **Android Text-to-Speech (TTS)**:
   - Supports Arabic, English, and Indonesian with offline voice preference and adjustable speech speed (`0.5x – 1.75x`).

## Build via GitHub Actions

Push to `main`/`master` or trigger **Actions → Alawni Translator Android APK** (`workflow_dispatch`).
The workflow runs:
- JDK 21 (Temurin) + Android SDK setup + Gradle cache
- Automatic debug keystore generation (`debug.keystore`)
- `./gradlew --no-daemon --stacktrace --warning-mode all :app:testDebugUnitTest`
- `./gradlew --no-daemon --stacktrace --warning-mode all :app:assembleDebug` (and signed Release APK if signing secrets are configured)
- APK verification + `sha256sum` + 14-day artifact retention

## License

Licensed under **GPL-3.0-or-later**. See `LICENSE` and `THIRD_PARTY_LICENSES.md`.
