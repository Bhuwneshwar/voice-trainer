# Voice Trainer — Project & App Context Summary

> Complete technical context for future development, onboarding, and AI coding agents.
> **Last updated:** 2026-12-31

## 1. Project Overview

- **Application Name**: Voice Trainer
- **Package ID**: `com.voicetrainer.app`
- **Version in Gradle**: `0.1.0` (`versionCode = 1`) — `v0.1.0` published as initial GitHub release; `main` now includes full headless Colab training, Netlify OAuth broker, adaptive split-screen UI, and Live Mic/WAV + Bluetooth Tester.
- **Repository**: `https://github.com/Bhuwneshwar/voice-trainer`
- **Public OAuth Broker URL** (non-secret default endpoint): `https://voice-trainer-oauth-broker.netlify.app`
- **Primary Goal**: Collect high-quality voice recordings on Android (`WAV, PCM 16-bit, mono, 16 kHz`), organize Positive wake-phrase and Negative speech/noise datasets, sync datasets to Google Drive, train custom wake-word (`openWakeWord` → `hello_max.onnx`) and separate personal voice-verification (`voice_verifier.onnx`) models headlessly in Google Colab (without opening the Colab website), validate/manage ONNX models on-device, and test both models live (phone or Bluetooth headset mic) or on WAV clips.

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
- **Core Libraries**:
  - Jetpack Compose BOM `2025.02.00` + Material 3 + Material Icons Extended + Navigation Compose `2.8.9`
  - Room `2.7.1` (`room-runtime`, `room-ktx`, `room-compiler`)
  - WorkManager `2.10.0` (`work-runtime-ktx`)
  - OkHttp `4.12.0`
  - Microsoft ONNX Runtime Android `1.24.3` (`com.microsoft.onnxruntime:onnxruntime-android`)
- **Backend Runtime**: Node.js ESM Netlify Functions v2 (`backend/netlify-oauth-broker/`, zero runtime dependencies, tested with `node --test`).

---

## 3. Modular Architecture

```text
app/src/main/java/com/voicetrainer/app/
├── VoiceTrainerApp.kt                 # Lazy singleton container (prefs, Room DB, repos, Colab clients) + crash handler
├── MainActivity.kt                    # Compose host (singleTop, voicetrainer://oauth-return, resizeableActivity, configChanges)
├── audio/
│   ├── AudioConfig.kt                 # 16 kHz / 16-bit / mono constants & SampleCategory
│   ├── WavFormat.kt                   # 44-byte RIFF/WAVE header builder, PCM->WAV writer, validator
│   ├── AudioQualityValidator.kt       # Peak, RMS dBFS, clipping, silence, min-duration (400 ms) checks
│   ├── AudioRecordEngine.kt           # AudioRecord capture, pause/resume PCM stitching, AudioFocus handling
│   ├── AudioPlayer.kt                 # AudioTrack WAV playback with progress tracking
│   └── BluetoothAudioRouter.kt        # BLE Headset / SCO mic routing (API 31+ setCommunicationDevice, legacy SCO fallback)
├── storage/
│   ├── LocalRecordingStore.kt         # App-private datasets/{positive,negative}/ WAV storage
│   ├── FileHashUtil.kt                # SHA-256 checksum utility
│   └── ZipDatasetExporter.kt          # ZIP dataset export with manifest.json
├── data/
│   ├── VoiceTrainerDatabase.kt        # Room DB v5 (non-destructive MIGRATION_1_2, 2_3, 3_4, 4_5)
│   ├── RecordingEntity.kt / Dao.kt    # Dataset recording metadata & SHA-256
│   ├── UploadRecordEntity.kt / Dao.kt # Per-target Drive sync status & retry tracking
│   ├── TrainingRunEntity.kt / Dao.kt  # Imported/auto-imported Colab evaluation reports
│   ├── ModelEntity.kt / Dao.kt        # ONNX model versions, tensor signatures, active flags
│   ├── RemoteJobEntity.kt / Dao.kt    # Headless Colab training jobs, progress & live log tail
│   ├── DatasetRepository.kt           # Disk <-> Room sync & CRUD
│   └── AppPreferences.kt              # SharedPreferences (wake phrase, SAF/REST, default OAuth broker URL, Colab prefs)
├── colab/
│   ├── MiniJson.kt                    # Pure-Kotlin RFC 8259 JSON parser/serializer (JVM-testable)
│   ├── ColabModels.kt / JsonCodec.kt  # Typed models for colaboratory.googleapis.com v1/v1beta
│   ├── ColabTokenStore.kt             # AndroidKeyStore AES-256-GCM encrypted OAuth session + pending PKCE state
│   ├── ColabAuthManager.kt            # Server broker OAuth, BYO PKCE + client_secret.json parser, non-blocking loopback, DNS retry
│   ├── ColabPublicApiClient.kt        # REST client (subscription, runtimespecs, runtimes LRO, delete)
│   ├── JupyterProtocol.kt             # Jupyter Wire Protocol v5.3 framing & chunking helpers
│   ├── ColabProxyClient.kt            # Runtime proxy chunked upload, /files download, WebSocket exec (any-order idle/reply)
│   ├── TrainingScriptFactory.kt       # Fast Wake-Word, Full openWakeWord, & Voice Verification scripts
│   ├── RemoteTrainingOrchestrator.kt  # End-to-end headless Colab job runner + auto-import + runtime cleanup
│   └── RemoteTrainingWorker.kt        # WorkManager dataSync foreground worker for long training runs
├── dataset/
│   └── DatasetStatsCalculator.kt      # Positive/negative counts, durations, size, quality totals
├── drive/
│   ├── DriveManifest.kt               # dataset_manifest.json codec + SHA-256 deduplication planner
│   ├── SafTreeSyncClient.kt           # Android SAF (OpenDocumentTree / DocumentsContract) sync
│   ├── GoogleDriveRestClient.kt       # Optional Drive v3 REST client (user-supplied memory token)
│   ├── DriveTokenHolder.kt            # In-memory-only OAuth bearer token holder
│   ├── DriveSyncRepository.kt         # SAF & REST sync orchestration
│   └── DriveSyncWorker.kt             # WorkManager background sync & retry worker
├── training/
│   ├── TrainingReportParser.kt        # Parses training_report_*.json from Colab
│   └── TrainingRepository.kt          # Bundled .ipynb export & training report import
├── ml/
│   ├── OnnxHeaderInspector.kt         # Pure-Kotlin ONNX ModelProto pre-flight check (rejects .pkl/HTML/ZIP)
│   ├── OnnxModelValidator.kt          # OrtSession validation + zero-tensor sanity inference latency test
│   ├── LogMelExtractor.kt             # Pure-Kotlin torchaudio-compatible 64-bin Log-Mel + CMVN ([1, 64, 151]) & WAV reader
│   ├── OnnxLiveInferenceEngine.kt     # Real-audio ONNX inference for voice_verifier.onnx & hello_max.onnx (OWW feature chain)
│   └── ModelRepository.kt             # Local/URI import, HTTPS download, SAF scan, activate, assistant export
├── diagnostics/
│   ├── CrashAndLogcatManager.kt       # UncaughtExceptionHandler + logcat capture + Downloads export
│   └── CrashActivity.kt               # Isolated `:crash` process non-Compose crash viewer
└── ui/
    ├── theme/                         # Dark navy (#080D1A / #0F172A) + cyan (#00E5FF) + purple (#8B5CF6)
    ├── components/                    # Reusable cards, badges, formatters, adaptive WaveformCanvas
    ├── navigation/                    # Screen routes (lazy topLevelRoutes) & adaptive split-screen VoiceTrainerNavHost
    └── screens/                       # 9 screens (8 main + Live Mic/WAV ModelTester)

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

## 4. App Screens & Key Flows

1. **Dashboard (`DashboardScreen`)**: Live total recordings, positive/negative counts, dataset size, training status (including active headless job %), active/installed ONNX models count, Quick Record CTA, and module navigation.
2. **Recording Studio (`RecordingStudioScreen`)**: Runtime `RECORD_AUDIO` permission & App Settings fallback, Start / Pause / Resume / Stop / Discard, live waveform canvas, duration timer, lifecycle background auto-pause, `AudioTrack` playback, quality validation, mandatory manual Positive/Negative labeling, rename, re-record, and delete (FlowRow wrapping for narrow split-screen panes).
3. **Dataset Manager (`DatasetManagerScreen`)**: Positive/Negative/All tabs, search & quality filters, dataset stats, diversity tips, audio preview, delete confirmation, and ZIP export (`manifest.json` + `positive/` + `negative/`) to Downloads or SAF.
4. **Recording Details (`RecordingDetailsScreen`)**: Playback progress bar, WAV & SHA-256 inspection, category switcher (`Positive` ↔ `Negative`), editable wake phrase / environment tag / notes, rename, and delete.
5. **Google Drive (`GoogleDriveScreen`)**: Android SAF (`OpenDocumentTree`) folder sync (preferred) + optional Drive REST API mode (memory-only user OAuth token), separate `positive/` & `negative/` folders, SHA-256 duplicate skipping, `dataset_manifest.json`, WorkManager progress bar, and failed-upload retry.
6. **Training Center (`TrainingCenterScreen`)**:
   - **3 OAuth tabs**: `Server` (default, pre-filled with `https://voice-trainer-oauth-broker.netlify.app` — zero user GCP setup), `Own OAuth` (BYO PKCE + **Import `client_secret.json`** + **`Client Secret (required for Desktop clients)`**), and `Paste Token`.
   - **Headless Training Runner**: `Wake-Word (Fast)`, `Wake-Word (Full openWakeWord)`, and `Personal Voice Verification` presets, eligible hardware selector (`CPU`, `T4`, etc.), live `[VT_PROGRESS]` console, auto-import of ONNX + evaluation report, and optional auto-delete of temporary Colab VM.
   - **Manual Colab Notebook Fallback**: Collapsible `.ipynb` exporter and browser links + manual `training_report_*.json` import.
7. **Model Manager (`ModelManagerScreen`)**: Single-line scrollable pipeline filters (`All` / `Wake-Word` / `Voice Verification`), SAF `.onnx` import, HTTPS URL download, SAF folder scan, `OrtSession` tensor signature display, zero-tensor `Sanity Test`, **Open Live / WAV Tester** launcher, per-pipeline Activate/Deactivate, assistant-app export (`.onnx` + `*_metadata.json`), and delete.
8. **Live & WAV Tester (`ModelTesterScreen`)**:
   - Live mic input badge + **Use Bluetooth mic when connected** toggle (`BLE Headset` / `SCO`, restores `MODE_NORMAL` on stop/background).
   - Evaluates **both** `hello_max.onnx` (via 1-tap cached `melspectrogram.onnx` + `embedding_model.onnx`, ~2.4 MB) and `voice_verifier.onnx` (pure-Kotlin 64-bin Log-Mel + CMVN) simultaneously on a rolling `2.0 s` ring buffer or any saved/external `.wav` clip.
   - Threshold sliders, latency ms, peak score, wake-word hit counter, and live mic level bar.
9. **Settings (`SettingsScreen`)**: Editable wake phrase (default `"Hello Max"`), audio spec summary, Diagnostics & Logcat viewer/exporter, and ML security limitations.

### Split-Screen & Multi-Window Support
- `android:resizeableActivity="true"` on `<application>` and `MainActivity`, `<layout android:minWidth="260dp" android:minHeight="240dp" />`, and `android:configChanges="orientation|screenSize|smallestScreenSize|screenLayout|keyboardHidden"` (smooth divider dragging without dropping recording or OAuth inputs).
- Adaptive chrome in `VoiceTrainerNavHost.kt`: `NavigationRail` on wide windows (`>= 600dp`), compact `48dp` top bar + `56dp` (`44dp` icon-only `< 380dp`) bottom bar on short split panes (`< 520dp`), auto-hide bottom bar when IME is visible, and compact `84dp` waveform height.

---

## 5. Colab Training Fixes & Real-Device Learnings

- **OAuth PKCE loopback (`ColabAuthManager.kt`)**:
  - Identity-scoped flow tracking (`flowId`, `pendingPkce === pending`, `activeServerSocket === server`) fixes `Socket closed` race when restarting sign-in.
  - Dedicated accept thread + per-connection worker threads + `CompletableDeferred` prevent Chrome preconnects or `/favicon.ico` from blocking `/callback?code=...`.
  - Encrypted pending-PKCE state (`AndroidKeyStore`) survives HyperOS process death; **Paste Redirect Callback URL** fallback works for 15 minutes.
  - `bringAppToForeground()` + `800ms` delay + 3 retries for `UnknownHostException`/`ConnectException` fixes Android/HyperOS background DNS blocks during token exchange.
- **Netlify OAuth Broker (`backend/netlify-oauth-broker/`)**:
  - Live at `https://voice-trainer-oauth-broker.netlify.app` (`GOOGLE_CLIENT_ID` & `GOOGLE_CLIENT_SECRET` stored as Netlify env vars; never in APK or Git). Note: Netlify Free plan (`nf_team_dev`) rejects write-only `is_secret: true` (`403`), so standard encrypted-at-rest env vars are used.
  - Google Consent Screen caveat: **Testing** mode allows max **100** manually added test users with **7-day** refresh token expiry; public distribution for sensitive scopes requires Google OAuth verification.
- **Headless Colab script fixes (`TrainingScriptFactory.kt`)**:
  - Installs `openwakeword>=0.6.0 --no-deps` (avoids missing `tflite-runtime` wheels on Python 3.12+/3.13 Colab runtimes) and downloads `melspectrogram.onnx` + `embedding_model.onnx` directly from `v0.5.1` releases (`inference_framework="onnx"`), fixing `AttributeError: module 'openwakeword.utils' has no attribute 'download_models'`.
  - Passes `dynamo=False` to `torch.onnx.export` when supported (PyTorch 2.8/2.9 legacy exporter compatibility with `dynamic_axes`).
- **Jupyter WebSocket hang at `88%` (`ColabProxyClient.kt`)**:
  - `iopub` `status: idle` can arrive before `shell` `execute_reply`. Now completes regardless of arrival order (with `5s` single-signal safety timeout).
- **Verified real-device runs (Xiaomi `2311DRN14I` / `gale`, Android 15 HyperOS)**:
  - `hello_max.onnx` (Fast `cuda`: `823 KB` & Full openWakeWord `cuda` `RIR=80`: `1.2 MB`) and `voice_verifier.onnx` (`331.4 KB`, auto-downloaded & `onnxruntime-android` inference `31 ms`).
  - Live Mic / WAV + Bluetooth Tester verified working on-device by user (`2026-12-31`).

---

## 6. ML & Security Principles

- Wake-word detection (`hello_max.onnx`) and speaker verification (`voice_verifier.onnx`) are two separate systems; wake-word detection alone does not authenticate speaker identity.
- Passive acoustic speaker verification remains vulnerable to replayed-voice attacks.
- Evaluation metrics (`FAR`, `FRR`, `precision`, `recall`, `accuracy`) are computed on an unseen held-out split separate from training/augmentation.
- Python `.pkl` files are rejected on Android.
- Zero OAuth secrets, client secrets, API keys, or tokens are hardcoded in the repo or APK.

---

## 7. Verification Status (2026-12-31)

- **Android JVM Unit Tests (`./build.sh --offline test`)**: `18` test suites, `36` tests passed (`0` failures, `0` errors, `0` skipped).
- **Android Debug Build (`./build.sh --offline`)**: `BUILD SUCCESSFUL`, `apksigner verify --verbose` passed (`v2: true`, 1 signer).
- **Netlify Broker Unit Tests (`node --test test/broker.test.mjs`)**: `5/5` passed.
- **Live Netlify Smoke Tests**: `GET /health` → `200`, `GET /oauth/config` → `200` (`has_client_id=True`, `secret_leaked=False`), `POST /oauth/exchange` (non-loopback redirect) → `400`.
- **GitHub `main`**: Pushed through commit `5e492f8` (`v0.1.0` remains the latest tagged GitHub Release).
