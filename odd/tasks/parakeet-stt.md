# Feature: parakeet-stt — Android on-device speech-to-text with Parakeet TDT

Transcribe audio to text fully on-device with NVIDIA Parakeet TDT 0.6B v3 (int8 ONNX) via sherpa-onnx.
Model is downloaded at runtime from a public Hugging Face repo; never bundled in the APK or committed.
Governing standards: `AGENTS.md` (read first by every agent).

## Specs

- **S1**: "Nuestro objetivo es construir una aplicación para Android. que utilice un modelo local para transcribir audio Texto. utilizaremos el modelo parkeet, que la aplicación debe descargar durante su runtime, no en el apk ni en el código."
- **S2**: "1 ambos, 2 los 25 idiomas soportados, 3 usaremos el modelo de huggingface público." — both transcription modes (file batch + live/simulated streaming), all 25 supported languages, model downloaded at runtime from the public Hugging Face repository.
- **S3**: "Antes de empezar crea un AGENTS.md para que todos los agentes y subagentes cumplan con los máximos standares de calidad de código y buenas prácticas, usando arquitectura clean."

## Tasks

- **T0** (S3): Create AGENTS.md with Clean Architecture and quality standards — route: gentle-ai-worker — DONE (uncommitted; include in first feature commit).
- **T1** (S1): Scaffold multi-module Gradle project (`:app`, `:domain`, `:data`, `:core`), Kotlin + Compose + Hilt, sherpa-onnx dependency, `.gitignore` excluding model artifacts; `assembleDebug` passes — route: gentle-ai-worker — commit: `7a98640` (docs base `29fd5da`); native review `review-192a50bebeb3714c` approved + acknowledged; 7 non-blocking advisory findings → follow-up F1.
- **T2** (S1, S2): Domain layer: entities (Transcript, RecordingSession, ModelAsset), use cases, repository and TranscriptionEngine interfaces; unit tests with fake engine — route: gentle-ai-worker — commit: pending.
- **T3** (S1, S2): Data layer: Hugging Face model downloader via WorkManager with resume, SHA-256 verification, versioned activation manifest, state machine Missing→Downloading→Verifying→Active — route: gentle-ai-worker — commit: pending.
- **T4** (S1, S2): Data layer: sherpa-onnx TranscriptionEngine adapter (offline decode + simulated streaming), 16 kHz mono PCM contract — route: gentle-ai-worker — commit: pending.
- **T5** (S1): Minimal spike UI: record → download model if needed → transcribe → show text, with timing/RAM instrumentation — route: gentle-ai-worker — commit: pending.
- **T6** (S1, S2): On-device validation on a real ARM64 device: RTF, memory, both modes, no-network inference — route: parent + user device — commit: n/a.

## Log

- **L1** (user, original request, verbatim): "Nuestro objetivo es construir una aplicación para Android. que utilice un modelo local para transcribir audio Texto. utilizaremos el modelo parkeet, que la aplicación debe descargar durante su runtime, no en el apk ni en el código. dame un plan."
- **L2** (user, decisions, verbatim): "1 ambos, 2 los 25 idiomas soportados, 3 usaremos el modelo de huggingface público. Antes de empezar crea un AGENTS.md para que todos los agentes y subagentes cumplan con los máximos standares de calidad de código y buenas prácticas, usando arquitectura clean."
- **L3** (parent, 2026-06): Plan approved implicitly by L2; model confirmed as NVIDIA Parakeet TDT 0.6B v3 int8 via sherpa-onnx; HF source candidates: `NoteBridge/parakeet-tdt-0.6b-v3-int8-ort` (25 European languages) or csukuangfj sherpa-onnx export. License verification required before redistribution (AGENTS.md §5). Git repo initialized on `main`; AGENTS.md created (T0 done, uncommitted).
- **L4** (parent, evidence): HF repo `NoteBridge/parakeet-tdt-0.6b-v3-int8-ort` verified via API: license **CC-BY-4.0**, 25 language tags (bg, hr, cs, da, nl, en, et, fi, fr, de, el, hu, it, lv, lt, mt, pl, pt, ro, sk, sl, es, sv, ru, uk), revision sha `b8f49bcce13ad74007ce089d9a67086f097aa7bd`, total storage ~672 MB. Actual file list: `encoder.int8.ort`, `decoder.int8.onnx`, `joiner.int8.onnx`, `tokens.txt` (differs from AGENTS.md §5 placeholder list — T3 must use the real names and pin digests per file). App only downloads (no redistribution); CC-BY-4.0 attribution requirement noted for docs before shipping. No device connected via adb yet — T6 needs one.
- **L5** (parent, decision): T1 scaffold delivered (Gradle 9.9.4, AGP 9.5.3, Kotlin 2.4.21 pinned by Hilt 2.61 metadata limit, Compose BOM 2026.06.01, minSdk 26/targetSdk 36, arm64-only; assembleDebug OK, 11.1 MB APK, no model artifacts; :domain/:core tests pass). sherpa-onnx is NOT on Maven Central; decision: **option (a)** — official GitHub release AAR `sherpa-onnx-2.0.4.aar` (sha256 `1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`, verified via GitHub API; static-link variant `0a8a733a…` as fallback), fetched build-time into a gitignored local repo with checksum verification. Kotlin pinned 2.4.21 (not 2.5.0) until Hilt supports 2.5 metadata.
- **L6** (parent, evidence): Test device connected and verified for T6: 25053PC47G (`onyx`), arm64-v8a, Android 17 (SDK 37), Snapdragon platform `sun`, ~11.5 GB RAM, 302 GB free, battery 100% charging. adb serial 2933c55b.
- **L7** (parent, evidence): T1 committed (`7a98640`); native review lineage `review-192a50bebeb3714c` (lenses risk+resilience, tier high) closed **approved**, acknowledged, authority burned. Advisory follow-up **F1** (non-blocking, from reviewers' own claims): local Maven repo ordering vs public remotes (settings.gradle.kts:19-27); cache-validity guard trusts unverified POM (data/build.gradle.kts:100-103); Gradle wrapper distribution checksum not pinned (gradle-wrapper.properties:3-5); self-heal misses truncated/empty POM + move-before-POM-write window (data/build.gradle.kts:111-123,134); fetch task declares outputs but no inputs → stale UP-TO-DATE can skip digest verification when only the pin changes (data/build.gradle.kts:95-96,147-152); no retry/backoff or HTTP status check on fetch, no progress logging (data/build.gradle.kts:100-103 region); redundant double hashing on cached path (data/build.gradle.kts:148). Schedule F1 as a hardening unit before T6 or fold into T3's data/build.gradle.kts edit window.
