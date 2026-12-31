# Voice Trainer

Android application (Kotlin + Jetpack Compose) for collecting wake-word & negative speech datasets (`WAV, PCM 16-bit, mono, 16 kHz`), syncing datasets to Google Drive, training custom wake-word (`openWakeWord` → `hello_max.onnx`) and separate personal voice-verification (`voice_verifier.onnx`) models headlessly in Google Colab, managing ONNX models on Android, and testing both models live (phone or Bluetooth headset mic) or on WAV clips.

See [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md) for the complete architecture, database schema, screen breakdown, real-device fixes, and ML context summary.

## Architecture Overview

- `audio`: `AudioRecord` PCM capture (Start/Pause/Resume/Stop), `AudioFocus` interruption handling, 44-byte RIFF/WAVE encoding & validation, `AudioTrack` playback, quality validation, and `BluetoothAudioRouter` (BLE Headset / SCO mic routing with `MODE_NORMAL` restore).
- `storage`: App-private dataset/model file storage, SHA-256 hashing (`FileHashUtil`), and ZIP export (`ZipDatasetExporter`) with `manifest.json`.
- `data`: Room database v5 (`recordings`, `upload_records`, `training_runs`, `models`, `remote_jobs` with non-destructive migrations v1 → v5), repositories, and `AppPreferences`.
- `dataset`: Positive/negative categorization (always user-selected), search/quality filters, statistics (`DatasetStatsCalculator`), and Recording Details editor.
- `drive`: Zero-credential Google Drive sync via Android Storage Access Framework (`SafTreeSyncClient`) or user-provided OAuth token (`GoogleDriveRestClient`), SHA-256 deduplication (`DriveManifestCodec`), `dataset_manifest.json`, and WorkManager retryable uploads (`DriveSyncWorker`).
- `training`: Bundled Colab notebooks (`colab/` & `assets/colab/`), manual Colab workflow launcher, and JSON training report parser (`TrainingReportParser`).
- `colab`: Headless in-app Google Colab training engine using the official Colab Public API (`colaboratory.googleapis.com/v1beta`), AndroidKeyStore-encrypted OAuth 2.0 PKCE login (via Netlify OAuth broker, own `client_secret.json`, or manual token), Jupyter Runtime Proxy chunked upload/download + live WebSocket kernel execution, `TrainingScriptFactory` (Fast Wake-Word, Full `openWakeWord`, and Voice Verification), and WorkManager foreground worker (`RemoteTrainingWorker`).
- `ml`: ONNX Runtime Android (`onnxruntime-android`) header inspection, tensor signature validation, sanity inference check (`OnnxModelValidator`), pure-Kotlin 64-bin Log-Mel + CMVN extractor (`LogMelExtractor`), real-audio inference engine (`OnnxLiveInferenceEngine`), model activation, and assistant-app bundle export (`ModelRepository`).
- `diagnostics`: In-app crash & logcat capture (`CrashAndLogcatManager`, isolated `:crash` `CrashActivity`, and Settings logcat exporter).
- `ui`: Adaptive dark navy/cyan/purple Compose Material 3 UI with split-screen/multi-window support (`NavigationRail` on wide panes, compact bars on short panes, IME-aware layout) across 9 screens: Dashboard, Recording Studio, Dataset Manager, Recording Details, Google Drive, Training Center, Model Manager, Live & WAV Tester, and Settings.
- `backend/netlify-oauth-broker`: Zero-dependency Netlify Functions v2 HTTPS OAuth broker holding `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` server-side so end users do not need their own GCP OAuth credentials.

## Machine Learning Design & Security

- **Two Separate Systems**: Wake-word detection (`hello_max.onnx`) detects *what* phrase was spoken and does **not** authenticate speaker identity. Personal speaker verification (`voice_verifier.onnx`) is trained separately.
- **Evaluation Metrics**: Both pipelines compute FAR, FRR, Precision, Recall, and Accuracy on an unseen held-out split separate from training/augmentation.
- **Known Limitations**: Passive acoustic speaker verification models remain susceptible to replayed-voice attacks and should not be used alone for high-security authentication.
- **Android Compatibility**: Python `.pkl` files are rejected; both pipelines export standard ONNX models verified on-device via `onnxruntime-android`.
- **Zero Secrets in APK/Git**: `GOOGLE_CLIENT_SECRET` lives only in Netlify environment variables, never in Android source code, APKs, or Git.

## Headless In-App Colab Training Setup (No Colab Website Required)

1. Open **Voice Trainer → Train → Colab API Connection**:
   - **Server tab (default):** Pre-configured with the public OAuth broker URL (`https://voice-trainer-oauth-broker.netlify.app`) — tap **Sign in with Google** (no Client ID/Secret needed on device; note Google Consent Screen Testing mode supports up to 100 test users / 7-day refresh expiry until verified).
   - **Own OAuth tab:** Tap **Import `client_secret.json`** (from your own GCP project with `colaboratory.googleapis.com` enabled) or enter Client ID & **Client Secret (required for Desktop clients)** manually.
   - **Paste Token tab:** Paste a temporary OAuth access token with `https://www.googleapis.com/auth/colaboratory` scope.
2. Tap **Refresh GPUs** to verify subscription tier and eligible hardware specs (`CPU`, `T4`, etc.).
3. Choose a preset (**Wake-Word Fast**, **Wake-Word Full openWakeWord**, or **Personal Voice Verification**) and tap **Start Training in App**.

## Live Mic / WAV Testing (Phone & Bluetooth Headset)

Open **Models → Open Live / WAV Tester** to score **both** `hello_max.onnx` (one-tap download of `melspectrogram.onnx` + `embedding_model.onnx`, ~2.4 MB) and `voice_verifier.onnx` live via phone mic or connected Bluetooth headset mic (`BLE Headset` / `SCO`), or test any saved/external `.wav` clip.

## Colab Notebooks (Manual Fallback)

1. [01_wake_word_openwakeword.ipynb](colab/01_wake_word_openwakeword.ipynb) — Mounts Drive, validates `16 kHz / 16-bit / mono` WAVs, applies synthetic augmentation on training split, downloads `openWakeWord` ONNX feature models, evaluates unseen test clips, and exports `hello_max.onnx` + `training_report_wakeword.json`.
2. [02_personal_voice_verification.ipynb](colab/02_personal_voice_verification.ipynb) — Extracts `64`-bin Log-Mel features, trains a speaker verification CNN, evaluates unseen test clips, and exports `voice_verifier.onnx` + `voice_verifier_config.json` + `training_report_voice_verification.json`.

## Building on Android (Termux + Ubuntu Proot)

Prerequisites in `ubuntu` proot:
- OpenJDK 21 (`/usr/lib/jvm/java-21-openjdk-arm64`)
- Android SDK (`/root/android-sdk`, `android-36`, `build-tools 36.0.0`)
- Native ARM64 `aapt2` (`/data/data/ai.antigem/files/usr/bin/aapt2`)
- Cached Gradle `9.4.1`

```bash
chmod +x build.sh
./build.sh              # Build debug APK and verify signature (also copies to Downloads)
./build.sh --offline    # Offline debug APK build
./build.sh test         # Run JVM unit tests (18 suites, 36 tests)
./build.sh release      # Build release APK
```

Backend OAuth broker tests:
```bash
cd backend/netlify-oauth-broker
node --test test/broker.test.mjs
```

## Building in Android Studio

Open the project root in Android Studio (JDK 17+, Android SDK 36) and run `./gradlew assembleDebug` or Run on device.
