# Voice Trainer

Android application (Kotlin + Jetpack Compose) for collecting wake-word & negative speech datasets (`WAV, PCM 16-bit, mono, 16 kHz`), syncing datasets to Google Drive, training custom wake-word (`openWakeWord` -> `hello_max.onnx`) and separate personal voice-verification (`voice_verifier.onnx`) models in Google Colab, and validating/managing ONNX models on Android.

See [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md) for the complete architecture, database schema, screen breakdown, and ML context summary.

## Architecture Overview

- `audio`: `AudioRecord` PCM capture (Start/Pause/Resume/Stop), `AudioFocus` interruption handling, 44-byte RIFF/WAVE encoding & validation, `AudioTrack` playback, and quality validation (RMS dBFS, peak amplitude, clipping, minimum duration).
- `storage`: App-private dataset/model file storage, SHA-256 hashing (`FileHashUtil`), and ZIP export (`ZipDatasetExporter`) with `manifest.json`.
- `data`: Room database (`recordings`, `upload_records`, `training_runs`, `models` with non-destructive migrations v1 -> v4), repositories, and `AppPreferences`.
- `dataset`: Positive/negative categorization (always user-selected), search/quality filters, statistics (`DatasetStatsCalculator`), and Recording Details editor.
- `drive`: Zero-credential Google Drive sync via Android Storage Access Framework (`SafTreeSyncClient`) or user-provided OAuth token (`GoogleDriveRestClient`), SHA-256 deduplication (`DriveManifestCodec`), `dataset_manifest.json`, and WorkManager retryable uploads (`DriveSyncWorker`).
- `training`: Bundled Colab notebooks (`colab/` & `assets/colab/`), manual Colab workflow launcher, and JSON training report parser (`TrainingReportParser`).
- `ml`: ONNX Runtime Android (`onnxruntime-android`) header inspection, tensor signature validation, sanity inference check (`OnnxModelValidator`), model activation, and assistant-app bundle export (`ModelRepository`).
- `diagnostics`: In-app crash & logcat capture (`CrashAndLogcatManager`, isolated `:crash` `CrashActivity`, and Settings logcat exporter).
- `ui`: Jetpack Compose Material 3 dark navy/cyan/purple theme across 8 screens: Dashboard, Recording Studio, Dataset Manager, Recording Details, Google Drive, Training Center, Model Manager, and Settings.

## Machine Learning Design & Security

- **Two Separate Systems**: Wake-word detection (`hello_max.onnx`) detects *what* phrase was spoken and does **not** authenticate speaker identity. Personal speaker verification (`voice_verifier.onnx`) is trained separately.
- **Evaluation Metrics**: Both Colab notebooks compute FAR, FRR, Precision, Recall, and Accuracy on an unseen held-out split separate from training/augmentation.
- **Known Limitations**: Passive acoustic speaker verification models remain susceptible to replayed-voice attacks and should not be used alone for high-security authentication.
- **Android Compatibility**: Python `.pkl` files are rejected; both pipelines export standard ONNX models verified on-device via `onnxruntime-android`.

## Colab Notebooks

1. [01_wake_word_openwakeword.ipynb](colab/01_wake_word_openwakeword.ipynb) — Mounts Drive, validates `16 kHz / 16-bit / mono` WAVs, applies synthetic augmentation on training split, trains `openWakeWord` classifier, evaluates unseen test clips, and exports `hello_max.onnx` + `training_report_wakeword.json`.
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
./build.sh test         # Run JVM unit tests
./build.sh release      # Build release APK
```

Output debug APK: `app/build/outputs/apk/debug/app-debug.apk`

## Building in Android Studio

Open the project root in Android Studio (JDK 17+, Android SDK 36) and run `./gradlew assembleDebug` or Run on device.
