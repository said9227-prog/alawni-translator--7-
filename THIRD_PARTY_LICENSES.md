# Third-Party Licenses & Notices

## 1. Upstream Inspiration & Architecture Attribution
- **offline-translator** (`https://github.com/DavidVentura/offline-translator`)
  - License: GNU General Public License v3.0 or later (GPL-3.0-or-later)
  - Role: Architectural foundation for privacy-first translation, local SQLite storage, automatic language detection, TTS, and downloadable language pack management.

## 2. Translation Engines (Exclusive Open-Source Stack)
- **Argos Translate & argospm-index** (`https://github.com/argosopentech/argos-translate`, `argosopentech/argospm-index`)
  - License: MIT / CC0-1.0 (varies per `.argosmodel` dataset)
  - Role: Open-source OpenNMT/CTranslate2 `.argosmodel` language packs for Arabic (`ar`), English (`en`), and Indonesian (`id`).
- **LibreTranslate** (`https://github.com/LibreTranslate/LibreTranslate`)
  - License: GNU Affero General Public License v3.0 (AGPL-3.0) for server; accessed cleanly over HTTP(S) REST API (`/translate`, `/languages`).
  - Role: Open-source translation API built on Argos Translate.

## 3. AndroidX, Kotlin, Networking & Persistence
- **AndroidX Compose, Lifecycle, Navigation, Room, DataStore**: Apache License 2.0
- **Kotlin Coroutines & Kotlinx Serialization**: Apache License 2.0
- **OkHttp**: Apache License 2.0
- **Robolectric & JUnit**: MIT / Eclipse Public License 1.0

## 4. Bundled Typography
- **Plus Jakarta Sans, Cairo, JetBrains Mono**: SIL Open Font License 1.1 (OFL-1.1)
