# Voice Trainer — Project & App Context Summary

> Complete technical context for future development, onboarding, and AI coding agents.
> **Last updated:** 2026-12-31

## 1. Project Overview

- **Application Name**: Voice Trainer
- **Package ID**: `com.voicetrainer.app`
- **Version in Gradle**: `0.1.0` (`versionCode = 1`) — `v0.1.0` published as initial GitHub release; `origin/main` is at `347536c` (with local uncommitted changes adding **Auto Negative Sound Collector**, **Studio BT mic routing**, **Pocket Mode**, and **dead-code / legacy-feature cleanup**).
- **Repository**: `https://github.com/Bhuwneshwar/voice-trainer`
- **Public OAuth Broker URL** (non-secret default endpoint): `https://voice-trainer-oauth-broker.netlify.app`
- **Primary Goal**: Collect high-quality voice recordings on Android (`WAV, PCM 16-bit, mono, 16 kHz`) manually (with Bluetooth headset mic support) or continuously in the background/screen-off pocket mode via **Auto Negative Collector** (`Silero VAD V5 ONNX` + `YAMNet TFLite`), organize Positive wake-phrase and Negative speech/noise datasets, train custom wake-word (`openWakeWord` → `hello_max.onnx`) and separate personal voice-verification (`voice_verifier.onnx`) models headlessly in Google Colab (without opening the Colab website), validate/manage ONNX models on-device, and test both models live (phone or Bluetooth headset mic) or on WAV clips.

---

## 2. Build Environment & Toolchain

Designed to build both in **Android Studio** and directly on an **Android phone (Termux + Ubuntu `proot-distro`)**:

- **JDK**: OpenJDK 21 (`sourceCompatibility` / `targetCompatibility` Java 17)
- **Android SDK**: `compileSdk = 36`, `buildToolsVersion = "36.0.0"`, `minSdk = 26`, `targetSdk = 36`
- **Gradle / AGP / Kotlin**: Gradle `9.4.1`, AGP `9.2.1`, Kotlin `2.2.10` (Compose plugin `2.2.10`), KSP `2.2.10-2.0.2`
- **On-Device Termux/Proot Flags** (`gradle.properties` & `build.sh`):
  - `android.aapt2FromMavenOverride=/data/data/ai.antigem/files/usr/bin/aapt2` (native ARM64 `aapt2`; `build-tools/37.0.0/aapt2` and `zipalign` are `x86-64`)
  - `android.disallowKotlinSourceSets=false` (enables KSP generated source sets with AGP 9 built-in Kotlin)
  - `org.gradle.jvmargs=-Xmx1536m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8`, `org.gradle.workers.max=1`
- **Packaging**: `androidResources { noCompress += listOf("tflite", "onnx") }` (required for `openFd` memory-mapping of `yamnet.tflite`).
- **Core Libraries**:
  - Jetpack Compose BOM `2025.02.00` + Material 3 + Material Icons Extended + Navigation Compose `2.8.9`
  - Room `2.7.1` (`room-runtime`, `room-ktx`, `room-compiler`)
  - WorkManager `2.10.0` (`work-runtime-ktx`, used by `RemoteTrainingWorker`)
  - OkHttp `4.12.0` (used by Colab clients & OWW feature download)
  - Microsoft ONNX Runtime Android `1.24.3` (`com.microsoft.onnxruntime:onnxruntime-android`)
  - TensorFlow Lite `2.16.1` (`org.tensorflow:tensorflow-lite`, cached for offline builds)
- **Bundled Assets** (`app/src/main/assets/models/`, ~6.1 MB total):
  - `silero_vad.onnx` (`2.2M`) — Silero VAD V5 streaming speech detector
  - `yamnet.tflite` (`4.0M`) — 521-class AudioSet environmental sound classifier
  - `yamnet_label_list.txt` (`6.1K`) — YAMNet class labels
- **Backend Runtime**: Node.js ESM Netlify Functions v2 (`backend/netlify-oauth-broker/`, zero runtime dependencies, tested with `node --test`).

---

## 3. Modular Architecture

```text
app/src/main/java/com/voicetrainer/app/
├── VoiceTrainerApp.kt                 # Lazy singleton container (prefs, Room DB, repos, autocollect, Colab clients) + crash handler
├── MainActivity.kt                    # Compose host (singleTop, voicetrainer://oauth-return, resizeableActivity, configChanges)
├── audio/
│   ├── AudioConfig.kt                 # 16 kHz / 16-bit / mono constants & SampleCategory
│   ├── WavFormat.kt                   # 44-byte RIFF/WAVE header builder, PCM->WAV writer, validator
│   ├── AudioQualityValidator.kt       # Peak, RMS dBFS, clipping, silence, min-duration (400 ms) checks
│   ├── AudioRecordEngine.kt           # AudioRecord capture, pause/resume PCM stitching, AudioFocus, BluetoothAudioRouter (default ON)
│   ├── AudioPlayer.kt                 # AudioTrack WAV playback with progress tracking
│   └── BluetoothAudioRouter.kt        # BLE Headset / SCO mic routing (API 31+ setCommunicationDevice, legacy SCO fallback, MODE_NORMAL restore)
├── autocollect/
│   ├── RawWavSplitter.kt              # Streams live PCM into immutable 10-min raw WAVs (filesDir/auto_collect/Raw/)
│   ├── WavPcmReader.kt                # Streaming random-access RIFF/WAVE reader (low RAM even on 10-min files)
│   ├── SegmentMath.kt                 # Exact sample-index ±1 s padding, clamping, overlap checks, <=10 s splitting
│   ├── SileroVad.kt                   # Silero VAD V5 ONNX streaming inference (512 frame + 64 context, awaitReady latch)
│   ├── YamnetClassifier.kt            # YAMNet TFLite 521-class classifier (15,600 window, 7,680 hop, speech-index exclusion)
│   ├── AutoClipWriter.kt              # Writes Extracted/{Speech,BackgroundNoise,Review}/*.wav + inserts AutoClipEntity
│   ├── SpeechExtractor.kt             # Pass 1 hysteresis VAD + wake-word leakage guard (>= 0.35 -> REVIEW)
│   ├── NoiseExtractor.kt              # Pass 2 YAMNet env extraction excluding Pass 1 speech ±0.5 s (overlap -> REVIEW)
│   ├── AutoCollectQueue.kt            # Persistent two-pass Room queue (Start/Pause/Retry, resetInFlight on launch)
│   ├── AutoCollectRepository.kt       # Raw/clip CRUD, confidence filtering, filtered NEGATIVE import, unimported bulk delete
│   └── AutoCollectService.kt          # Foreground microphone service (8h Partial WakeLock, BT mic, 10s silent timer notif, stopWithTask=false)
├── storage/
│   ├── LocalRecordingStore.kt         # App-private datasets/{positive,negative}/ WAV storage
│   ├── FileHashUtil.kt                # SHA-256 checksum utility
│   └── ZipDatasetExporter.kt          # ZIP dataset export with manifest.json
├── data/
│   ├── VoiceTrainerDatabase.kt        # Room DB v7 (non-destructive MIGRATION_1_2 .. MIGRATION_6_7)
│   ├── RecordingEntity.kt / Dao.kt    # Dataset recording metadata & SHA-256
│   ├── TrainingRunEntity.kt / Dao.kt  # Imported/auto-imported Colab evaluation reports
│   ├── ModelEntity.kt / Dao.kt        # ONNX model versions, tensor signatures, active flags (getActiveForPipeline)
│   ├── RemoteJobEntity.kt / Dao.kt    # Headless Colab training jobs, progress & live log tail
│   ├── AutoRawRecordingEntity.kt/Dao  # Immutable 10-min raw WAV queue rows (RECORDED, SPEECH_PROCESSING, NOISE_PROCESSING, DONE, FAILED)
│   ├── AutoClipEntity.kt / Dao.kt     # Staged clips (SPEECH, NOISE, REVIEW), confidence, wake score, YAMNet label, import link
│   ├── DatasetRepository.kt           # Disk <-> Room sync & CRUD
│   └── AppPreferences.kt              # SharedPreferences (wake phrase, default OAuth broker URL, Colab preferred spec & auto-delete)
├── colab/
│   ├── MiniJson.kt                    # Pure-Kotlin RFC 8259 JSON parser/serializer (JVM-testable)
│   ├── ColabModels.kt / JsonCodec.kt  # Typed models for colaboratory.googleapis.com v1/v1beta
│   ├── ColabTokenStore.kt             # AndroidKeyStore AES-256-GCM encrypted OAuth session + pending PKCE state
│   ├── ColabAuthManager.kt            # Server-broker OAuth 2.0 PKCE (non-blocking loopback, DNS retry, callback URL fallback)
│   ├── ColabPublicApiClient.kt        # REST client (subscription, runtimespecs, runtimes LRO, delete)
│   ├── JupyterProtocol.kt             # Jupyter Wire Protocol v5.3 framing & chunking helpers
│   ├── ColabProxyClient.kt            # Runtime proxy chunked upload, /files download, WebSocket exec (any-order idle/reply)
│   ├── TrainingScriptFactory.kt       # Fast Wake-Word, Full openWakeWord, & Voice Verification scripts
│   ├── RemoteTrainingOrchestrator.kt  # End-to-end headless Colab job runner + auto-import + runtime cleanup
│   └── RemoteTrainingWorker.kt        # WorkManager dataSync foreground worker for long training runs
├── dataset/
│   └── DatasetStatsCalculator.kt      # Positive/negative counts, durations, size, quality totals
├── training/
│   ├── TrainingReportParser.kt        # Parses training_report_*.json from Colab
│   └── TrainingRepository.kt          # Evaluation report import & run history
├── ml/
│   ├── OnnxHeaderInspector.kt         # Pure-Kotlin ONNX ModelProto pre-flight check (rejects .pkl/HTML/ZIP)
│   ├── OnnxModelValidator.kt          # OrtSession validation & tensor signature extraction
│   ├── LogMelExtractor.kt             # Pure-Kotlin torchaudio-compatible 64-bin Log-Mel + CMVN ([1, 64, 151]) & WAV reader
│   ├── OnnxLiveInferenceEngine.kt     # Real-audio ONNX inference for voice_verifier.onnx & hello_max.onnx (OWW feature chain)
│   └── ModelRepository.kt             # Local/URI import, activate, delete, and assistant export (.onnx + *_metadata.json)
├── diagnostics/
│   ├── CrashAndLogcatManager.kt       # UncaughtExceptionHandler + logcat capture + Downloads export
│   └── CrashActivity.kt               # Isolated `:crash` process non-Compose crash viewer
└── ui/
    ├── theme/                         # Dark navy (#080D1A / #0F172A) + cyan (#00E5FF) + purple (#8B5CF6)
    ├── components/                    # Reusable cards, badges, formatters, adaptive WaveformCanvas
    ├── navigation/                    # Screen routes (lazy topLevelRoutes) & adaptive split-screen VoiceTrainerNavHost
    └── screens/                       # 9 active screens (5 bottom nav tabs + 4 secondary)

backend/netlify-oauth-broker/
├── netlify.toml                       # publish = "public", functions = "netlify/functions"
├── public/index.html                  # Status landing page (zero secrets)
├── lib/oauth-shared.mjs               # Env helper (Netlify.env.get), loopback URI regex, 8 KB cap, rate limiter
├── netlify/functions/
│   ├── health.mjs                     # GET /health
│   ├── oauth-config.mjs               # GET /oauth/config -> { client_id, scopes } (never client_secret)
│   ├── oauth-exchange.mjs             # POST /oauth/exchange -> injects GOOGLE_CLIENT_SECRET server-side
│   └── oauth-refresh.mjs              # POST /oauth/refresh -> injects GOOGLE_CLIENT_SECRET server-side
└── test/broker.test.mjs               # Node unit tests (5/5 passing)
```

---

## 4. App Screens & Key Flows (9 Active Screens)

1. **Dashboard (`DashboardScreen`)**: Live total recordings, positive/negative counts, dataset size, training status (including active headless job %), active/installed ONNX models count, Quick Record CTA, and module links (Dataset Manager, Auto Negative Collector, Training Center, Model Manager, Settings).
2. **Recording Studio (`RecordingStudioScreen`)**: Runtime `RECORD_AUDIO` + `BLUETOOTH_CONNECT` permissions, **Use Bluetooth mic when connected** toggle (default `true`, `BT Active` / `BT Ready` / `Phone Mic` badge; releases `MODE_IN_COMMUNICATION` on pause/stop/discard/error so playback uses A2DP), Start / Pause / Resume / Stop / Discard, live waveform canvas, duration timer, lifecycle background auto-pause, `AudioTrack` playback, quality validation, mandatory manual Positive/Negative labeling, rename, re-record, and delete.
3. **Auto Collector (`AutoCollectorScreen`, route title `"Auto Collector"`)**:
   - **Ambient Recorder**: Single foreground microphone service (`AutoCollectService`, BT/Phone mic toggle), elapsed timer, mic level bar, raw count, `RECORD_AUDIO` / `BLUETOOTH_CONNECT` / `POST_NOTIFICATIONS` prompts, **Pocket Mode Ready (Unrestricted Battery)** badge + 1-tap **`Allow Screen-Off / Pocket Mode`** button (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), High VAD sensitivity toggle (`0.25/0.10` vs `0.35/0.15`), and Wake-Word Leakage Guard toggle (`ON` by default; `>= 0.35` → `Review` when active wake-word model + OWW features exist).
   - **Offline Extraction Queue**: Start / Pause / Retry, Pass 1 (Silero VAD) + Pass 2 (YAMNet) progress, raw WAV list with storage total and manual confirmed delete only (never auto-deleted).
   - **Staged Clips Review**: Equal-width `Speech` / `Noise` / `Review` tabs, shared **`ClipConfidenceFilter`** (`All`, `≥50%`, `≥70%`, `≥75%`, `>90%` strictly `> 0.90f`) on **both `Speech` and `Noise` tabs**, **`Import <filter> to Negative (N)`** (imports unimported `Speech + Noise` matching filter; never `Review`, never `POSITIVE`), **`Delete Remaining Clean (M)`** (unimported `Speech + Noise`, protects `Review`), and per-tab **`Delete All Speech / Noise / Review (K)`** buttons with confirmation dialogs (disk + DB cleanup, active playback stop guard, never touches imported clips in `Dataset > Negative`).
4. **Dataset Manager (`DatasetManagerScreen`)**: Positive/Negative/All tabs, search & quality filters, dataset stats, diversity tips, **Auto Negative Collector** CTA, audio preview, delete confirmation, and ZIP export (`manifest.json` + `positive/` + `negative/`) to Downloads or SAF.
5. **Recording Details (`RecordingDetailsScreen`)**: Playback progress bar, WAV & SHA-256 inspection, category switcher (`Positive` ↔ `Negative`), editable wake phrase / environment tag / notes, rename, and delete.
6. **Training Center (`TrainingCenterScreen`)**:
   - **Colab API Connection (Netlify OAuth Broker only)**: Pre-filled default URL (`https://voice-trainer-oauth-broker.netlify.app`) — 1-tap **Sign in with Google**, `Cancel`, and manual redirect-URL paste fallback (no GCP client setup needed on device).
   - **Headless Training Runner**: `Wake-Word (Fast)`, `Wake-Word (Full openWakeWord)`, and `Personal Voice Verification` presets, eligible hardware selector (`CPU`, `T4`, etc.), live `[VT_PROGRESS]` console, auto-import of ONNX + evaluation report, and optional auto-delete of temporary Colab VM.
   - **Evaluation Reports**: Auto-imported or manually imported `training_report_*.json` (`FAR`, `FRR`, `Precision`, `Recall`, `Accuracy`).
7. **Model Manager (`ModelManagerScreen`)**: Single-line scrollable pipeline filters (`All` / `Wake-Word` / `Voice Verification`), full-width **`Import .onnx Model`** button (SAF), **Open Live / WAV Tester** launcher, `OrtSession` tensor signature display, full-width per-pipeline **Activate/Deactivate**, assistant-app export (`.onnx` + `*_metadata.json`), and delete.
8. **Live & WAV Tester (`ModelTesterScreen`)**:
   - Live mic input badge + **Use Bluetooth mic when connected** toggle (`BLE Headset` / `SCO`, restores `MODE_NORMAL` on stop/background).
   - Evaluates **both** `hello_max.onnx` (via 1-tap cached `melspectrogram.onnx` + `embedding_model.onnx`, ~2.4 MB) and `voice_verifier.onnx` (pure-Kotlin 64-bin Log-Mel + CMVN) simultaneously on a rolling `2.0 s` ring buffer or any saved/external `.wav` clip.
   - Threshold sliders, latency ms, peak score, wake-word hit counter, and live mic level bar.
9. **Settings (`SettingsScreen`)**: Editable wake phrase (default `"Hello Max"`), audio spec summary, Diagnostics & Logcat viewer/exporter, and ML security limitations.

### Split-Screen & Multi-Window Support
- `android:resizeableActivity="true"` on `<application>` and `MainActivity`, `<layout android:minWidth="260dp" android:minHeight="240dp" />`, and `android:configChanges="orientation|screenSize|smallestScreenSize|screenLayout|keyboardHidden"`.
- Adaptive chrome in `VoiceTrainerNavHost.kt`: `NavigationRail` on wide windows (`>= 600dp`), compact `48dp` top bar + `56dp` (`44dp` icon-only `< 380dp`) bottom bar on short split panes (`< 520dp`), auto-hide bottom bar when IME is visible, and compact `84dp` waveform height.

---

## 5. Removed Legacy Features & Dead Code (2026-12-31)

Removed to keep the codebase minimal and focused on headless Colab training + local collection:
- **Google Drive Sync**: Deleted `drive/`, `ui/screens/drive/`, `UploadRecordEntity`/`Dao`, `DriveManifestTest`, `AppPreferencesExtractTest`, TopAppBar cloud icon, Dashboard row, and Drive fields in `AppPreferences` / `DatasetRepository`. Added safe non-destructive Room **`MIGRATION_6_7`** (`DROP TABLE IF EXISTS upload_records`). *Note: `FOREGROUND_SERVICE_DATA_SYNC` / `SystemForegroundService` remain in `AndroidManifest.xml` because `RemoteTrainingWorker` requires them.*
- **Manual Colab Notebooks Fallback**: Deleted `colab/` and `app/src/main/assets/colab/`, `NotebookCard`, `exportNotebookTo*()`, `NOTEBOOK_*`, and notebook URL preferences (`TrainingReportParser` retained).
- **Extra Colab Auth Tabs (`Own OAuth` / `client_secret.json` + `Paste Token`)**: Simplified `ColabAuthManager`, `ColabTokenStore`, `TrainingCenterViewModel`, and `TrainingCenterScreen` to **Netlify OAuth Broker (`Server`) only** + redirect-URL paste fallback.
- **Redundant Model Manager Actions**: Removed HTTPS `URL` download, zero-tensor `Sanity Test`, and `Pull Models from SAF Folder` (`OnnxModelValidator.validate` retained).
- **Dead Code**: Removed `AutoClipDao.observeByBucket()`, `AutoClipDao.getUnimportedByBucket()`, `ModelDao.findByHashAndPipeline()`, `RawWavSplitter.currentSampleCount()`, and `AutoRawRecordingEntity.STATUS_SPEECH_DONE`.

---

## 6. Key Fixes & Real-Device Learnings

- **OAuth PKCE loopback (`ColabAuthManager.kt`)**: Identity-scoped flow tracking, dedicated accept + per-connection worker threads, `CompletableDeferred`, encrypted pending-PKCE state (`AndroidKeyStore`), `bringAppToForeground()` + `800ms` delay + 3 retries for `UnknownHostException`/`ConnectException`, and **Paste Redirect Callback URL** fallback.
- **Netlify OAuth Broker (`backend/netlify-oauth-broker/`)**: Live at `https://voice-trainer-oauth-broker.netlify.app` (`GOOGLE_CLIENT_ID` & `GOOGLE_CLIENT_SECRET` stored on Netlify; never in APK or Git). Free plan (`nf_team_dev`) rejects `is_secret: true` (`403`), so standard env vars are used. Google Consent Screen Testing mode allows max 100 test users / 7-day refresh expiry until verified.
- **Headless Colab script fixes (`TrainingScriptFactory.kt`)**: Installs `openwakeword>=0.6.0 --no-deps`, downloads `v0.5.1` ONNX feature models directly (`inference_framework="onnx"`), and passes `dynamo=False` to `torch.onnx.export` when supported (PyTorch 2.8/2.9).
- **Jupyter WebSocket hang at `88%` (`ColabProxyClient.kt`)**: Accepts `iopub` `status: idle` and `shell` `execute_reply` in either arrival order (+ `5s` safety timeout).
- **Auto Negative Collector hardening (`AutoCollectService.kt` & `AutoCollectRepository.kt`)**:
  - `AtomicInteger` + `insertJobs.forEach { it.join() }` before `stopSelf()` prevents losing the final partial raw WAV insert on stop.
  - Temp `import_*.wav` cleanup wrapped in `try/finally`.
  - Pocket Mode / screen-off reliability via `PARTIAL_WAKE_LOCK` (`8h` cap), `android:stopWithTask="false"`, `FOREGROUND_SERVICE_IMMEDIATE`, `setOnlyAlertOnce(true)` silent 10s updates, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, and 3-retry transient `AudioRecord.read` error handling (no self-join deadlock).
- **UI polish caught on Xiaomi `2311DRN14I` (`gale`, Android 15 HyperOS)**:
  - Replaced missing `→` glyph in HyperOS font with `"to"` / `"To Negative"`.
  - Equal-width tab chips (`Speech`, `Noise`, `Review`) prevent right-edge clipping.
  - Shortened TopAppBar title to `"Auto Collector"`.
  - Note: YAMNet 521-class environmental scores often peak around `0.15–0.70`, so `≥70%` filter is included alongside `>90%`.
- **Verified real-device runs**:
  - `hello_max.onnx` (Fast `cuda`: `823 KB` & Full OWW `cuda` `RIR=80`: `1.2 MB`), `voice_verifier.onnx` (`331.4 KB`, `31 ms`).
  - Live Mic / WAV + Bluetooth Tester and Auto Collector extraction/import verified on-device (`2026-12-31`).

---

## 7. ML & Security Principles

- Wake-word detection (`hello_max.onnx`) and speaker verification (`voice_verifier.onnx`) are two separate systems; wake-word detection alone does not authenticate speaker identity.
- Auto Negative Collector clips are staged for review first, checked with the optional wake-word leakage guard (`>= 0.35` → `Review`), and **never** auto-labeled `POSITIVE`.
- Passive acoustic speaker verification remains vulnerable to replayed-voice attacks.
- Evaluation metrics (`FAR`, `FRR`, `precision`, `recall`, `accuracy`) are computed on an unseen held-out split separate from training/augmentation.
- Python `.pkl` files are rejected on Android.
- Zero OAuth secrets, client secrets, API keys, or tokens are hardcoded in the repo or APK.

---

## 8. Verification Status (2026-12-31)

- **Android Debug Build + Unit Tests (`assembleDebug testDebugUnitTest --offline`)**: `BUILD SUCCESSFUL in 15m 3s` (`46 actionable tasks: 14 executed, 32 up-to-date`).
- **APK Verification**: `apksigner verify --verbose` passed (`v2: true`, 1 signer), `VoiceTrainer-debug.apk` (`53M`).
- **Android JVM Unit Tests**: `21` test suites, `44` tests passed (`0` failures, `0` errors, `0` skipped) — includes `autocollect/` suites (`AutoCollectFilterTest`, `RawWavSplitterTest`, `SegmentMathTest`, `SpeechDetectorTest`, `WavPcmReaderTest`).
- **Netlify Broker Unit Tests (`node --test test/broker.test.mjs`)**: `5/5` passed (unchanged).
- **GitHub `main`**: Pushed through commit `347536c`; latest Auto Collector + BT Studio + Pocket Mode + cleanup changes are local and uncommitted pending user verification/push request.
