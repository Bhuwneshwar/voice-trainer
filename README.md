# Voice Trainer

Android application (Kotlin + Jetpack Compose) for collecting wake-word & negative speech/noise datasets (`WAV, PCM 16-bit, mono, 16 kHz`) manually or via background **Auto Negative Collector** (`Silero VAD V5 ONNX` + `YAMNet TFLite`), training custom wake-word (`openWakeWord` → `hello_max.onnx`) and separate personal voice-verification (`voice_verifier.onnx`) models headlessly in Google Colab, managing ONNX models on Android, and testing both models live (phone or Bluetooth headset mic) or on WAV clips.

See [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md) for the complete architecture, Room v7 schema, screen breakdown, removed legacy features, real-device fixes, and ML context summary.

## Architecture Overview

- `audio`: `AudioRecord` PCM capture (Start/Pause/Resume/Stop), `AudioFocus` interruption handling, 44-byte RIFF/WAVE encoding & validation, `AudioTrack` playback, quality validation, and `BluetoothAudioRouter` (BLE Headset / SCO mic routing with `MODE_NORMAL` restore — enabled by default in **Recording Studio**, **Auto Collector**, and **Live & WAV Tester**).
- `autocollect`: Foreground microphone collector (`AutoCollectService` with `8h` Partial WakeLock, `stopWithTask=false`, silent 10s timer notification, and unrestricted battery prompt for screen-off pocket mode), immutable 10-min raw WAV splitter (`RawWavSplitter`), streaming `WavPcmReader`, Pass 1 `SileroVad` V5 ONNX (with wake-word leakage guard `>= 0.35` → `Review`), Pass 2 `YamnetClassifier` TFLite (521 classes, excluding speech ±0.5 s), persistent Room queue (`AutoCollectQueue`), and review-first `AutoCollectRepository` with shared confidence filters (`All`, `≥50%`, `≥70%`, `≥75%`, `>90%`), filtered import to `NEGATIVE`, and per-tab / remaining unimported cleanup.
- `storage`: App-private dataset/model file storage, SHA-256 hashing (`FileHashUtil`), and ZIP export (`ZipDatasetExporter`) with `manifest.json`.
- `data`: Room database v7 (`recordings`, `training_runs`, `models`, `remote_jobs`, `auto_raw_recordings`, `auto_clips` with non-destructive migrations `v1 → v7`), repositories, and `AppPreferences`.
- `dataset`: Positive/negative categorization (always user-selected), search/quality filters, statistics (`DatasetStatsCalculator`), and Recording Details editor.
- `training`: JSON training evaluation report parser (`TrainingReportParser`) and import/history repository (`TrainingRepository`).
- `colab`: Headless in-app Google Colab training engine using the official Colab Public API (`colaboratory.googleapis.com/v1beta`), AndroidKeyStore-encrypted OAuth 2.0 PKCE login via the **Netlify OAuth Broker** (`Server` flow + redirect-URL paste fallback), Jupyter Runtime Proxy chunked upload/download + live WebSocket kernel execution, `TrainingScriptFactory` (Fast Wake-Word, Full `openWakeWord`, and Voice Verification), and WorkManager foreground worker (`RemoteTrainingWorker`).
- `ml`: ONNX Runtime Android (`onnxruntime-android`) header inspection and tensor signature validation (`OnnxModelValidator`), pure-Kotlin 64-bin Log-Mel + CMVN extractor (`LogMelExtractor`), real-audio inference engine (`OnnxLiveInferenceEngine`), model activation, and assistant-app bundle export (`ModelRepository`).
- `diagnostics`: In-app crash & logcat capture (`CrashAndLogcatManager`, isolated `:crash` `CrashActivity`, and Settings logcat exporter).
- `ui`: Adaptive dark navy/cyan/purple Compose Material 3 UI with split-screen/multi-window support (`NavigationRail` on wide panes, compact bars on short panes, IME-aware layout) across 9 active screens: Dashboard, Recording Studio, Auto Collector, Dataset Manager, Recording Details, Training Center, Model Manager, Live & WAV Tester, and Settings.
- `backend/netlify-oauth-broker`: Zero-dependency Netlify Functions v2 HTTPS OAuth broker holding `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` server-side so end users do not need their own GCP OAuth credentials.

## Bundled Models (`app/src/main/assets/models/`)

- `silero_vad.onnx` (`2.2M`) — Silero VAD V5 ONNX speech detection
- `yamnet.tflite` (`4.0M`) + `yamnet_label_list.txt` (`6.1K`) — YAMNet 521-class environmental noise classification

## Machine Learning Design & Security

- **Two Separate Systems**: Wake-word detection (`hello_max.onnx`) detects *what* phrase was spoken and does **not** authenticate speaker identity. Personal speaker verification (`voice_verifier.onnx`) is trained separately.
- **No Auto-Positive Labeling**: Auto Negative Collector clips are staged for review first, guarded against wake-word leakage (`>= 0.35` → `Review` when an active wake-word model + OWW features are present), and **never** automatically labeled `POSITIVE`.
- **Evaluation Metrics**: Both pipelines compute FAR, FRR, Precision, Recall, and Accuracy on an unseen held-out split separate from training/augmentation.
- **Known Limitations**: Passive acoustic speaker verification models remain susceptible to replayed-voice attacks and should not be used alone for high-security authentication.
- **Android Compatibility**: Python `.pkl` files are rejected; both pipelines export standard ONNX models verified on-device via `onnxruntime-android`.
- **Zero Secrets in APK/Git**: `GOOGLE_CLIENT_SECRET` lives only in Netlify environment variables, never in Android source code, APKs, or Git.

## Headless In-App Colab Training Setup

1. Open **Voice Trainer → Train → Colab API Connection**.
2. Keep the default Netlify OAuth broker URL (`https://voice-trainer-oauth-broker.netlify.app`) and tap **Sign in with Google** (if the browser stays on `http://127.0.0.1:.../callback?code=...`, paste that URL into the fallback box).
   - *Note:* Google Consent Screen Testing mode supports up to 100 test users / 7-day refresh expiry until verified.
3. Tap **Refresh GPUs** to verify subscription tier and eligible hardware specs (`CPU`, `T4`, etc.).
4. Choose a preset (**Wake-Word Fast**, **Wake-Word Full openWakeWord**, or **Personal Voice Verification**) and tap **Start Training in App**.

## Auto Negative Sound Collector (Pocket Mode)

1. Open **Dashboard → Auto Collector** (or **Dataset Manager → Auto Negative Collector**).
2. Grant Mic (and optionally Bluetooth + Notifications), and tap **Allow Screen-Off / Pocket Mode** to disable battery optimization (recommended on Xiaomi HyperOS).
3. Tap **Start Recording** (uses connected Bluetooth headset mic automatically when enabled) and lock the screen for ambient capture, then **Stop Recording** when done.
4. Tap **Start Queue** to run Pass 1 (Silero VAD) and Pass 2 (YAMNet).
5. Filter **Speech** or **Noise** (`All`, `≥50%`, `≥70%`, `≥75%`, `>90%`), tap **`Import <filter> to Negative (N)`**, and clean up leftover unimported staging clips with **`Delete Remaining Clean (M)`** or per-tab **`Delete All <Tab> (K)`** (already-imported clips in `Dataset > Negative` stay safe; raw WAVs are deleted manually only).

## Live Mic / WAV Testing (Phone & Bluetooth Headset)

Open **Models → Open Live / WAV Tester** to score **both** `hello_max.onnx` (one-tap download of `melspectrogram.onnx` + `embedding_model.onnx`, ~2.4 MB) and `voice_verifier.onnx` live via phone mic or connected Bluetooth headset mic (`BLE Headset` / `SCO`), or test any saved/external `.wav` clip.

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
./build.sh test         # Run JVM unit tests (21 suites, 44 tests)
./build.sh release      # Build release APK
```

Backend OAuth broker tests:
```bash
cd backend/netlify-oauth-broker
node --test test/broker.test.mjs
```

## Building in Android Studio

Open the project root in Android Studio (JDK 17+, Android SDK 36) and run `./gradlew assembleDebug` or Run on device.
