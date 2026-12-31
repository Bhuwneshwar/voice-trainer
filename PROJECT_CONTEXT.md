# Voice Trainer — Project & App Context Summary

> Complete technical context for future development, onboarding, and AI coding agents.

## 1. Project Overview

- **Application Name**: Voice Trainer
- **Package ID**: `com.voicetrainer.app`
- **Current Version**: `0.1.0` (`versionCode = 1`)
- **Repository**: `https://github.com/Bhuwneshwar/voice-trainer`
- **Primary Goal**: Collect high-quality voice recordings on Android (`WAV, PCM 16-bit, mono, 16 kHz`), organize Positive wake-phrase and Negative speech/noise datasets, sync datasets to Google Drive, train custom wake-word (`openWakeWord` -> `hello_max.onnx`) and separate personal voice-verification (`voice_verifier.onnx`) models in Google Colab, and validate/manage ONNX models on-device.

---

## 2. Build Environment & Toolchain

Designed to build both in **Android Studio** and directly on an **Android phone (Termux + Ubuntu `proot-distro`)**:

- **JDK**: OpenJDK 21 (`sourceCompatibility` / `targetCompatibility` Java 17)
- **Android SDK**: `compileSdk = 36`, `buildToolsVersion = "36.0.0"`, `minSdk = 26`, `targetSdk = 36`
- **Gradle / AGP / Kotlin**: Gradle `9.4.1`, AGP `9.2.1`, Kotlin `2.2.10` (Compose plugin `2.2.10`), KSP `2.2.10-2.0.2`
- **On-Device Termux/Proot Flags** (`gradle.properties` & `build.sh`):
  - `android.aapt2FromMavenOverride=/data/data/ai.antigem/files/usr/bin/aapt2` (uses native ARM64 `aapt2` instead of Maven x86-64 `aapt2`)
  - `android.disallowKotlinSourceSets=false` (enables KSP generated source sets with AGP 9 built-in Kotlin)
  - `org.gradle.jvmargs=-Xmx1536m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8`, `org.gradle.workers.max=1`
- **Core Libraries**:
  - Jetpack Compose BOM `2025.02.00` + Material 3 + Material Icons Extended + Navigation Compose `2.8.9`
  - Room `2.7.1` (`room-runtime`, `room-ktx`, `room-compiler`)
  - WorkManager `2.10.0` (`work-runtime-ktx`)
  - OkHttp `4.12.0`
  - Microsoft ONNX Runtime Android `1.24.3` (`com.microsoft.onnxruntime:onnxruntime-android`)

---

## 3. Modular Architecture

```text
app/src/main/java/com/voicetrainer/app/
├── VoiceTrainerApp.kt                 # Lazy singleton container (prefs, Room DB, repos) + crash handler
├── MainActivity.kt                    # Compose host activity
├── audio/
│   ├── AudioConfig.kt                 # 16 kHz / 16-bit / mono constants & SampleCategory
│   ├── WavFormat.kt                   # 44-byte RIFF/WAVE header builder, PCM->WAV writer, validator
│   ├── AudioQualityValidator.kt       # Peak, RMS dBFS, clipping, silence, min-duration (400 ms) checks
│   ├── AudioRecordEngine.kt           # AudioRecord capture, pause/resume PCM stitching, AudioFocus handling
│   └── AudioPlayer.kt                 # AudioTrack WAV playback with progress tracking
├── storage/
│   ├── LocalRecordingStore.kt         # App-private datasets/{positive,negative}/ WAV storage
│   ├── FileHashUtil.kt                # SHA-256 checksum utility
│   └── ZipDatasetExporter.kt          # ZIP dataset export with manifest.json
├── data/
│   ├── VoiceTrainerDatabase.kt        # Room DB v5 (non-destructive MIGRATION_1_2, 2_3, 3_4, 4_5)
│   ├── RecordingEntity.kt / Dao.kt    # Dataset recording metadata & SHA-256
│   ├── UploadRecordEntity.kt / Dao.kt # Per-target Drive sync status & retry tracking
│   ├── TrainingRunEntity.kt / Dao.kt  # Imported Colab evaluation reports
│   ├── ModelEntity.kt / Dao.kt        # ONNX model versions, tensor signatures, active flags
│   ├── RemoteJobEntity.kt / Dao.kt    # Headless Colab training jobs, progress & live log tail
│   ├── DatasetRepository.kt           # Disk <-> Room sync & CRUD
│   └── AppPreferences.kt              # SharedPreferences (wake phrase, SAF/REST, Colab prefs)
├── colab/
│   ├── MiniJson.kt                    # Pure-Kotlin RFC 8259 JSON parser/serializer
│   ├── ColabModels.kt / JsonCodec.kt  # Typed models for colaboratory.googleapis.com v1/v1beta
│   ├── ColabTokenStore.kt             # AndroidKeyStore AES-256-GCM encrypted OAuth token store
│   ├── ColabAuthManager.kt            # PKCE loopback browser OAuth 2.0 + token refresh + manual token
│   ├── ColabPublicApiClient.kt        # REST client (subscription, runtimespecs, runtimes LRO, delete)
│   ├── JupyterProtocol.kt             # Jupyter Wire Protocol v5.3 framing & chunking helpers
│   ├── ColabProxyClient.kt            # Runtime proxy chunked upload, /files download, WebSocket exec
│   ├── TrainingScriptFactory.kt       # Fast Wake-Word, Full openWakeWord, & Voice Verification scripts
│   ├── RemoteTrainingOrchestrator.kt  # End-to-end headless Colab job runner + auto-import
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
│   ├── OnnxModelValidator.kt          # OrtSession validation + sanity inference latency test
│   └── ModelRepository.kt             # Import, HTTPS download, SAF scan, activate, assistant export
├── diagnostics/
│   ├── CrashAndLogcatManager.kt       # UncaughtExceptionHandler + logcat capture + Downloads export
│   └── CrashActivity.kt               # Isolated `:crash` process non-Compose crash viewer
└── ui/
    ├── theme/                         # Dark navy (#080D1A / #0F172A) + cyan (#00E5FF) + purple (#8B5CF6)
    ├── components/                    # Reusable cards, badges, formatters, WaveformCanvas
    ├── navigation/                    # Screen routes (lazy topLevelRoutes) & VoiceTrainerNavHost
    └── screens/                       # 8 feature screens
```

---

## 4. App Screens & User Flow

1. **Dashboard (`DashboardScreen`)**: Live total recordings, positive/negative counts, dataset size, training status, active/installed ONNX models count, Quick Record CTA, and navigation to all modules.
2. **Recording Studio (`RecordingStudioScreen`)**: Runtime `RECORD_AUDIO` permission & App Settings fallback, Start / Pause / Resume / Stop / Discard, live waveform canvas, duration timer, lifecycle background auto-pause, `AudioTrack` playback, quality validation, mandatory manual Positive/Negative labeling (never auto-classified positive), rename, re-record, and delete.
3. **Dataset Manager (`DatasetManagerScreen`)**: Positive/Negative/All tabs, search & quality filters, dataset stats, diversity tips, audio preview, delete confirmation, and ZIP export (`manifest.json` + `positive/` + `negative/`) to Downloads or SAF.
4. **Recording Details (`RecordingDetailsScreen`)**: Playback progress bar, WAV & SHA-256 inspection, category switcher (`Positive` ↔ `Negative`), editable wake phrase / environment tag / notes, rename, and delete.
5. **Google Drive (`GoogleDriveScreen`)**: Android SAF (`OpenDocumentTree`) folder sync (preferred) + optional Drive REST API mode (memory-only user OAuth token), separate `positive/` & `negative/` folders, SHA-256 duplicate skipping, `dataset_manifest.json`, WorkManager progress bar, and failed-upload retry.
6. **Training Center (`TrainingCenterScreen`)**: Dataset readiness summary, step-by-step instructions, editable Colab links with browser launch (explicitly manual Colab execution), `.ipynb` export to Downloads, and Colab training report JSON importer displaying FAR, FRR, Precision, Recall, and Accuracy.
7. **Model Manager (`ModelManagerScreen`)**: Pipeline filters (`Wake-Word` / `Voice Verification`), SAF `.onnx` import, HTTPS URL download with progress, SAF folder scan, `OrtSession` tensor signature display, live sanity inference test, per-pipeline Activate/Deactivate, assistant-app export (`.onnx` + `*_metadata.json`), and delete.
8. **Settings (`SettingsScreen`)**: Editable wake phrase (default `"Hello Max"`), audio spec summary, Diagnostics & Logcat viewer/exporter, and ML security limitations.

---

## 5. Colab Notebooks & ML Security Rules

- **`colab/01_wake_word_openwakeword.ipynb`** (also bundled in `app/src/main/assets/colab/`):
  - Mounts Google Drive, validates `16 kHz / 16-bit / mono` WAVs, splits an unseen test set before applying synthetic augmentation, extracts `openWakeWord` `AudioFeatures`, trains classifier, evaluates FAR/FRR/Precision/Recall/Accuracy on unseen clips, exports `hello_max.onnx` and `training_report_wakeword.json`.
- **`colab/02_personal_voice_verification.ipynb`** (also bundled in `app/src/main/assets/colab/`):
  - Separate speaker verification pipeline: extracts 64-bin Log-Mel features, trains a speaker verification CNN, evaluates FAR/FRR/Precision/Recall/Accuracy on unseen clips, exports Android-compatible `voice_verifier.onnx`, `voice_verifier_config.json`, and `training_report_voice_verification.json`.
- **Security Principles**:
  - Wake-word detection and speaker verification are two independent models; wake-word detection alone does not authenticate the speaker.
  - Passive acoustic verification remains vulnerable to replayed-voice attacks.
  - Python `.pkl` files are rejected on Android; zero OAuth secrets, API keys, or tokens are hardcoded.

---

## 6. Verification Status (`v0.1.0`)

- **JVM Unit Tests (`./build.sh --offline test`)**: `11` test suites, `19` tests passed (`0` failures, `0` errors, `0` skipped).
- **Debug & Release APKs**: Signed and verified with `apksigner verify --verbose` (APK Signature Scheme v2 & v3 on release APK, `VoiceTrainer-release.apk`, `37 MB`).
- **GitHub Release**: Published at `https://github.com/Bhuwneshwar/voice-trainer/releases/tag/v0.1.0`.
