# AGENTS.md

Governing standards for **all agents and subagents** working in this repository. Read this file first. When a task conflicts with this document, stop and escalate rather than guessing.

## 1. Project overview

Android application that transcribes speech to text **fully on-device** using the **NVIDIA Parakeet TDT** model (0.6B v3, int8 ONNX quantization, 25 European languages), executed through the **sherpa-onnx** runtime. The app is written in **Kotlin** with a **Jetpack Compose** UI and supports two modes: file transcription (record fully, then transcribe offline in batch) and live / simulated-streaming transcription. **minSdk 26** (Android 8.0) or higher; always target the **current targetSdk**. Inference and native libraries are tuned for **ARM64** (`arm64-v8a`); other ABIs are best-effort. The model is **never bundled in the APK** — it is downloaded at runtime from Hugging Face (see [§5](#5-model-handling-rules-critical)).

## 2. Architecture: Clean Architecture

The dependency rule is mandatory: **dependencies point inward**. The `domain` layer knows nothing about Android, sherpa-onnx, Room, or the network.

| Layer | Contains | Must never |
| --- | --- | --- |
| `domain` | Pure Kotlin: entities (`Transcript`, `RecordingSession`, `ModelAsset`), use cases, repository interfaces | Import Android, sherpa-onnx, Room, kotlinx-coroutines-android specifics, or any framework |
| `data` | Repository implementations, sherpa-onnx inference engine wrapper, model download + SHA-256 verification (Hugging Face), Room persistence, DataStore for settings/state | Expose ONNX/sherpa-onnx/Room types to outer layers |
| `presentation` | Jetpack Compose UI + ViewModels, unidirectional data flow (ViewModels expose `StateFlow`, UI hoists state), navigation | Touch repositories directly — use cases only, through ViewModels |

**Module split (chosen approach):** Gradle modules `:app`, `:domain`, `:data`, `:core`. Layer rules are enforced by the **module dependency graph and visibility, not just convention** — `:domain` has no dependency on `:data` or Android; `:data` implements `:domain` interfaces; `:app` wires Hilt and hosts the Android entry points. If a single-module layout is ever used instead, package boundaries must be enforced with `internal` visibility and build-time checks, never by discipline alone.

**Where new code goes (quick reference):**

| If you are adding… | It goes in |
| --- | --- |
| A new entity, use case, or repository interface | `:domain` |
| sherpa-onnx adapter, download/verification, Room/DataStore | `:data` |
| A screen, ViewModel, or navigation | `:presentation` / `:app` |
| Cross-cutting utilities with no Android dependency | `:core` |

**Rules**

- Use cases return **domain types**; no ONNX, sherpa-onnx, Room, or Android types cross the boundary.
- No sherpa-onnx/ONNX types leak past `data`. The inference wrapper exposes a domain-level interface (e.g. `TranscriptionEngine`) whose sherpa-onnx adapter lives in `data`.
- UI never touches repositories directly; ViewModels call use cases only.
- Dependency injection: **Hilt** by default. kotlin-inject only with a written justification in the commit/PR.
- Errors and results modeled with sealed types, not nullable-only or string-sentinel APIs.
- Both transcription modes (file batch, live / simulated streaming) are modeled as domain use cases; the streaming-session type lives in `domain`, not in the engine adapter.

**Permitted data flow:** Compose UI → ViewModel (`StateFlow`) → UseCase → domain repository interface → `data` implementation (Room / DataStore / sherpa-onnx adapter). Nothing else may call across layers, and no layer may be skipped.

## 3. Kotlin & code quality standards

- **Null safety:** `!!` is banned. Use safe calls, defaults, or explicit sealed result types.
- **Immutability by default:** `val` over `var`, data classes, read-only collection exposure.
- **Sealed classes/interfaces** for all results and states (loading/success/error, download progress, transcription sessions).
- **Coroutines + Flow with structured concurrency:** no `GlobalScope`; scopes owned and cancelled by their components; `Dispatcher`s injected explicitly, never hardcoded in business logic.
- **No magic numbers:** named constants or configuration for thresholds, timeouts, buffer sizes, and sample rates.
- **KDoc on public APIs**; descriptive names; small, single-purpose functions; early returns over nested conditionals.
- **Model results as sealed types at every boundary**, e.g.:

```kotlin
sealed interface TranscriptionResult {
    data class Success(val transcript: Transcript) : TranscriptionResult
    data class Failure(val reason: TranscriptionError) : TranscriptionResult
}
```

**Do not**

- No empty `catch` blocks — handle or rethrow with context.
- No `printStackTrace()` — use the project logger.
- No `TODO` left without an issue reference (`TODO(STT-123: ...)`).
- No `runBlocking` on the main thread; no blocking I/O without an appropriate dispatcher.
- No broad `catch (e: Exception)` that swallows cancellation (`CancellationException` must propagate).

## 4. Testing

| Concern | Tooling |
| --- | --- |
| Unit tests | JUnit4 (or JUnit5) with Truth assertions |
| Mocking | MockK |
| Flows | Turbine |
| Android-dependent units | Robolectric where needed |

- The `domain` layer is **100% unit-testable with fake repositories** — no Android framework to mock.
- Test names describe behavior (e.g. `transcribeFile_returnsSegmentsInTimestampOrder`), never implementation details.
- **Every bug fix ships a regression test** that fails before the fix.
- The inference-engine wrapper is tested behind an interface; use cases and ViewModels are tested against a **fake engine**, not real native code.
- The fake engine must support: enqueuing audio, emitting partial and final transcripts (streaming), cancelling mid-stream, and failing with a typed error — so use-case and ViewModel tests cover both happy and failure paths.
- Data-layer tests use a fake source for the downloader and a temp directory for the checksum verifier — **no real network or real model files in tests**.
- sherpa-onnx native inference itself is validated **on-device** (instrumented/manual checks on real devices), not in unit tests. Unit tests must not load native libraries.

## 5. Model handling rules (critical)

> The model is downloaded **at runtime** from a public Hugging Face repository — e.g. `NoteBridge/parakeet-tdt-0.6b-v3-int8-ort` or the csukuangfj sherpa-onnx equivalent. Model files are **never bundled in the APK** and **never committed to the repository**. This is a hard product-owner requirement.

- **Single source:** the public Hugging Face repo is the single source of truth for model bytes. No vendored mirrors, no forks into this repo.
- **Digest pinning:** expected SHA-256 digests are pinned in code/config from the upstream repo's published metadata — never accepted blindly from the same download stream.
- **Expected file list:** `encoder.int8.onnx`, `decoder_joint.int8.onnx`, `tokens.txt` (plus any config the chosen repo ships with). Record the exact upstream revision/commit used for verification.
- **Storage:** the model lives only in app-private `filesDir` after download. Never copy model files into `assets/`, `res/`, or anywhere inside the repository tree.
- **Download:** managed by **WorkManager** with resume support and observable progress. Verify the **SHA-256 checksum** of every file before activation; a failed verification quarantines or deletes the partial download and retries with backoff.
- **Activation:** a model becomes active only after all checksums pass and a versioned manifest is written. Use versioned directories so an update can never corrupt an in-use model.
- **Download state machine:** `Missing → Downloading → Verifying → Active`; `Failed` is reachable from any stage (partial files deleted or quarantined, retried with exponential backoff via WorkManager). UI state must map 1:1 onto these states.
- **Startup integrity:** on launch, confirm the active model's manifest and files exist and match the recorded digests; if missing or corrupt, route the UI to the download-required state instead of crashing at inference time.
- **License:** verify the license of the Parakeet model **before any redistribution or re-hosting**; record the license decision in repository docs before shipping.
- **`.gitignore`:** must exclude accidental model artifacts — at minimum `*.onnx`, `*.ort`, model directories, and large binaries under any `models/` path. Reviews must reject any PR containing these.

## 6. Android best practices

- **Runtime permissions:** request `RECORD_AUDIO` at runtime with a clear rationale; degrade gracefully (inform, disable recording) when denied — never crash.
- **Background recording:** when implemented, use a **foreground service** with an appropriate notification and `foregroundServiceType="microphone"`.
- **Audio pipeline:** capture and convert to **16 kHz mono PCM** to match Parakeet's input contract; buffer sizes and rates are named constants.
- **Audio focus:** request audio focus while recording and release it when recording stops or the service is destroyed.
- **Threading:** no disk or inference work on the main thread; all heavy work runs on injected dispatchers.
- **Configuration changes:** ViewModels must survive rotation/configuration changes; persist UI state via `SavedStateHandle` where needed.
- **Release builds:** ProGuard/R8 rules for sherpa-onnx (keep classes reachable from native entry points); always verify a release build before shipping.

## 7. Privacy & security (hard product constraint)

- **All processing is on-device.** Transcription never sends audio or text to any server.
- The **only permitted network use is the model download** from the Hugging Face repository.
- Any change that would route user audio, transcripts, or identifying metadata off-device is a product violation and must be rejected in review.
- No analytics or crash-reporting payloads containing audio/transcript content without an explicit product-owner decision.
- Recordings and downloaded model files stay in app-private storage; do not include them in auto-backup or cloud transfer without an explicit product-owner decision.

## 8. Git & workflow conventions

- **Conventional Commits** (`feat:`, `fix:`, `refactor:`, `test:`, `docs:`, `chore:`, …).
- Commit/PR descriptions explain the **why**, not just the what.
- Small, reviewable changes; one concern per change.
- Feature branches off `main`.
- Never commit generated artifacts or model files (see §5). Keep the working tree clean; unrelated dirty files are reported, not silently included.

## 9. Agent instructions

For coding agents and subagents working in this repository:

1. **Read this file first**; it governs every change here.
2. **Respect the dependency rule** (§2) — keep changes inside the layer they belong to.
3. **Run focused unit tests** for everything you change before reporting done; report exact commands and observed results.
4. **Do not add dependencies without justification** written in the commit/PR.
5. **Never bundle, commit, or vendor model artifacts** (§5); never weaken the on-device privacy constraint (§7).
6. If a task conflicts with this document, stop and escalate rather than guessing.

**Definition of done** (verify before reporting a task complete):

- [ ] Focused unit tests pass for every changed rule; exact commands and results reported.
- [ ] No `!!`, empty `catch`, `GlobalScope`, or main-thread disk/inference work introduced.
- [ ] Layer boundaries respected — the dependency rule (§2) holds after the change.
- [ ] No model artifacts, generated files, or unrelated files staged or committed.
- [ ] KDoc updated for any changed public API; naming and size conventions followed.
- [ ] New dependencies justified in writing; none added silently.