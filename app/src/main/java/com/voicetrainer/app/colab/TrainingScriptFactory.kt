package com.voicetrainer.app.colab

import com.voicetrainer.app.data.TrainingRunEntity

enum class TrainingPreset(
    val pipelineType: String,
    val displayTitle: String,
    val subtitle: String,
    val recommendsGpu: Boolean
) {
    WAKE_WORD_FAST(
        pipelineType = TrainingRunEntity.PIPELINE_WAKE_WORD,
        displayTitle = "Wake-Word (Fast)",
        subtitle = "1–3 min • User WAVs + noise/shift augmentation (CPU or T4)",
        recommendsGpu = false
    ),
    WAKE_WORD_FULL_OWW(
        pipelineType = TrainingRunEntity.PIPELINE_WAKE_WORD,
        displayTitle = "Wake-Word (Full openWakeWord)",
        subtitle = "10–15 min • Piper TTS + MIT RIRs + user clips (T4 GPU recommended)",
        recommendsGpu = true
    ),
    VOICE_VERIFICATION(
        pipelineType = TrainingRunEntity.PIPELINE_VOICE_VERIFICATION,
        displayTitle = "Personal Voice Verification",
        subtitle = "Separate Log-Mel speaker CNN -> voice_verifier.onnx",
        recommendsGpu = false
    );

    fun defaultModelFileName(wakePhrase: String): String {
        return when (this) {
            VOICE_VERIFICATION -> "voice_verifier.onnx"
            WAKE_WORD_FAST, WAKE_WORD_FULL_OWW -> "${TrainingScriptFactory.slugifyPhrase(wakePhrase)}.onnx"
        }
    }
}

data class ProgressMarker(
    val percent: Int,
    val message: String
)

/**
 * Generates self-contained Python scripts executed headlessly on a Colab runtime VM.
 * All scripts read `/content/vt_work/dataset.zip`, write outputs to `/content/vt_work/output/`,
 * and print `[VT_PROGRESS] <percent>% <step>` markers parsed by Android for live UI updates.
 */
object TrainingScriptFactory {
    const val REMOTE_WORK_DIR = "content/vt_work"
    const val REMOTE_DATASET_ZIP = "content/vt_work/dataset.zip"
    const val REMOTE_OUTPUT_DIR = "content/vt_work/output"
    const val REPORT_FILE_NAME = "training_report.json"
    const val VERIFIER_CONFIG_FILE_NAME = "voice_verifier_config.json"

    private val PROGRESS_REGEX = Regex("\\[VT_PROGRESS]\\s*(\\d{1,3})%\\s*(.+)")

    fun slugifyPhrase(wakePhrase: String): String {
        val cleaned = wakePhrase.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        return cleaned.ifBlank { "hello_max" }
    }

    fun parseProgressMarker(line: String): ProgressMarker? {
        val match = PROGRESS_REGEX.find(line) ?: return null
        val pct = match.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return null
        val msg = match.groupValues[2].trim()
        return ProgressMarker(pct, msg)
    }

    fun buildScript(
        preset: TrainingPreset,
        wakePhrase: String,
        modelVersion: String,
        modelFileName: String
    ): String {
        return when (preset) {
            TrainingPreset.WAKE_WORD_FAST -> buildWakeWordFastScript(wakePhrase, modelVersion, modelFileName)
            TrainingPreset.WAKE_WORD_FULL_OWW -> buildWakeWordFullOwwScript(wakePhrase, modelVersion, modelFileName)
            TrainingPreset.VOICE_VERIFICATION -> buildVoiceVerificationScript(modelVersion, modelFileName)
        }
    }

    private fun escapePy(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")
    }

    private fun buildWakeWordFastScript(
        wakePhrase: String,
        modelVersion: String,
        modelFileName: String
    ): String {
        val safePhrase = escapePy(wakePhrase)
        val safeVersion = escapePy(modelVersion)
        val safeFile = escapePy(modelFileName)
        return """
import glob, inspect, json, os, random, shutil, subprocess, sys, time, urllib.request, wave, zipfile
import numpy as np

print("[VT_PROGRESS] 5% Installing openWakeWord & ONNX dependencies...", flush=True)
subprocess.run([sys.executable, "-m", "pip", "install", "-q", "onnx", "onnxruntime", "torch", "soundfile", "scipy", "scikit-learn", "tqdm", "requests"], check=True)
# Install openwakeword>=0.6.0 with --no-deps to avoid missing tflite-runtime wheels on Python 3.12+/3.13 Colab runtimes.
r = subprocess.run([sys.executable, "-m", "pip", "install", "-q", "--no-deps", "openwakeword>=0.6.0"])
if r.returncode != 0:
    subprocess.run([sys.executable, "-m", "pip", "install", "-q", "openwakeword"], check=True)

import soundfile as sf
import torch
import torch.nn as nn
from torch.utils.data import DataLoader, TensorDataset
from sklearn.model_selection import train_test_split
from sklearn.metrics import confusion_matrix, precision_score, recall_score
import openwakeword
from openwakeword.utils import AudioFeatures
import onnxruntime as ort

WORK_DIR = "/content/vt_work"
DATASET_DIR = os.path.join(WORK_DIR, "dataset")
OUTPUT_DIR = os.path.join(WORK_DIR, "output")
os.makedirs(DATASET_DIR, exist_ok=True)
os.makedirs(OUTPUT_DIR, exist_ok=True)

print("[VT_PROGRESS] 15% Extracting dataset.zip...", flush=True)
with zipfile.ZipFile(os.path.join(WORK_DIR, "dataset.zip"), "r") as zf:
    zf.extractall(DATASET_DIR)

WAKE_PHRASE = "$safePhrase"
MODEL_FILENAME = "$safeFile"
MODEL_VERSION = "$safeVersion"
POS_DIR = os.path.join(DATASET_DIR, "positive")
NEG_DIR = os.path.join(DATASET_DIR, "negative")
EXPECTED_SR = 16000
TARGET_SAMPLES = 32000

def load_wavs(folder):
    valid = []
    if not os.path.isdir(folder):
        return valid
    for path in sorted(glob.glob(os.path.join(folder, "*.wav"))):
        try:
            with wave.open(path, "rb") as wf:
                if wf.getnchannels() != 1 or wf.getsampwidth() != 2 or wf.getframerate() != EXPECTED_SR:
                    continue
                dur = wf.getnframes() / float(EXPECTED_SR)
                if dur < 0.35:
                    continue
            audio, _ = sf.read(path, dtype="int16")
            if audio.ndim > 1:
                audio = audio[:, 0]
            valid.append(audio)
        except Exception:
            pass
    return valid

pos_clips = load_wavs(POS_DIR)
neg_clips = load_wavs(NEG_DIR)
print(f"Loaded valid WAVs -> positive: {len(pos_clips)}, negative: {len(neg_clips)}", flush=True)
if len(pos_clips) < 5 or len(neg_clips) < 5:
    raise RuntimeError(f"Need at least 5 positive and 5 negative valid 16kHz mono WAVs (got {len(pos_clips)} pos, {len(neg_clips)} neg).")

random.seed(42); np.random.seed(42); torch.manual_seed(42)
pos_train_raw, pos_unseen_raw = train_test_split(pos_clips, test_size=0.2, random_state=42)
neg_train_raw, neg_unseen_raw = train_test_split(neg_clips, test_size=0.2, random_state=42)

def pad_or_crop(arr):
    if len(arr) >= TARGET_SAMPLES:
        return arr[:TARGET_SAMPLES]
    return np.concatenate([arr, np.zeros(TARGET_SAMPLES - len(arr), dtype=np.int16)])

print("[VT_PROGRESS] 30% Augmenting training clips (keeping 20% unseen test set separate)...", flush=True)
pos_train_audio = []
for arr in pos_train_raw:
    pos_train_audio.append(pad_or_crop(arr))
    base = arr.astype(np.float32)
    for _ in range(6):
        shifted = np.roll(base, random.randint(-1600, 1600))
        gain = random.uniform(0.65, 1.25)
        mixed = pad_or_crop((shifted * gain).astype(np.int16)).astype(np.float32)
        if neg_train_raw:
            noise = pad_or_crop(random.choice(neg_train_raw)).astype(np.float32)
            mixed = mixed + noise * random.uniform(0.02, 0.18)
        pos_train_audio.append(np.clip(mixed, -32768, 32767).astype(np.int16))

neg_train_audio = [pad_or_crop(arr) for arr in neg_train_raw]
for arr in neg_train_raw:
    if len(arr) > TARGET_SAMPLES:
        for start in range(TARGET_SAMPLES // 2, len(arr) - TARGET_SAMPLES + 1, TARGET_SAMPLES // 2):
            neg_train_audio.append(arr[start:start + TARGET_SAMPLES])

pos_test_audio = [pad_or_crop(arr) for arr in pos_unseen_raw]
neg_test_audio = [pad_or_crop(arr) for arr in neg_unseen_raw]

print("[VT_PROGRESS] 45% Extracting openWakeWord AudioFeatures embeddings...", flush=True)
def init_audio_features():
    oww_ver = getattr(openwakeword, "__version__", "unknown")
    print(f"openWakeWord version: {oww_ver}", flush=True)
    oww_models_dir = os.path.join(WORK_DIR, "oww_models")
    pkg_models_dir = os.path.join(os.path.dirname(openwakeword.__file__), "resources", "models")
    os.makedirs(oww_models_dir, exist_ok=True)
    os.makedirs(pkg_models_dir, exist_ok=True)
    base_url = "https://github.com/dscripka/openWakeWord/releases/download/v0.5.1"
    paths = {}
    for fname in ("melspectrogram.onnx", "embedding_model.onnx"):
        dest = os.path.join(oww_models_dir, fname)
        if not os.path.exists(dest) or os.path.getsize(dest) < 100_000:
            print(f"Downloading {fname}...", flush=True)
            urllib.request.urlretrieve(f"{base_url}/{fname}", dest)
        pkg_dest = os.path.join(pkg_models_dir, fname)
        if not os.path.exists(pkg_dest) or os.path.getsize(pkg_dest) < 100_000:
            shutil.copy2(dest, pkg_dest)
        paths[fname] = dest
    sig = inspect.signature(AudioFeatures.__init__).parameters
    kwargs = {}
    if "melspec_model_path" in sig:
        kwargs["melspec_model_path"] = paths["melspectrogram.onnx"]
    if "embedding_model_path" in sig:
        kwargs["embedding_model_path"] = paths["embedding_model.onnx"]
    if "inference_framework" in sig:
        kwargs["inference_framework"] = "onnx"
    return AudioFeatures(**kwargs)

fe = init_audio_features()

def embed_windows(clips):
    embs = fe.embed_clips(np.stack(clips, axis=0), batch_size=32)
    wins = []
    for emb in embs:
        if emb.shape[0] >= 16:
            wins.append(emb[-16:, :])
        else:
            wins.append(np.concatenate([np.zeros((16 - emb.shape[0], emb.shape[1]), dtype=np.float32), emb], axis=0))
    return np.stack(wins, axis=0).astype(np.float32)

X_train = np.concatenate([embed_windows(pos_train_audio), embed_windows(neg_train_audio)], axis=0)
y_train = np.concatenate([np.ones(len(pos_train_audio), dtype=np.float32), np.zeros(len(neg_train_audio), dtype=np.float32)], axis=0)
X_unseen = np.concatenate([embed_windows(pos_test_audio), embed_windows(neg_test_audio)], axis=0)
y_unseen = np.concatenate([np.ones(len(pos_test_audio), dtype=np.float32), np.zeros(len(neg_test_audio), dtype=np.float32)], axis=0)

class WakeWordNet(nn.Module):
    def __init__(self, n_frames=16, n_feats=96):
        super().__init__()
        self.net = nn.Sequential(
            nn.Flatten(),
            nn.Linear(n_frames * n_feats, 128),
            nn.LayerNorm(128),
            nn.ReLU(),
            nn.Dropout(0.25),
            nn.Linear(128, 64),
            nn.ReLU(),
            nn.Linear(64, 1),
            nn.Sigmoid()
        )
    def forward(self, x):
        return self.net(x)

device = "cuda" if torch.cuda.is_available() else "cpu"
print(f"[VT_PROGRESS] 60% Training WakeWordNet on {device}...", flush=True)
model = WakeWordNet().to(device)
opt = torch.optim.AdamW(model.parameters(), lr=1e-3, weight_decay=1e-4)
crit = nn.BCELoss()
loader = DataLoader(TensorDataset(torch.from_numpy(X_train), torch.from_numpy(y_train).unsqueeze(1)), batch_size=32, shuffle=True)

for epoch in range(25):
    model.train()
    loss_sum = 0.0
    for bx, by in loader:
        bx, by = bx.to(device), by.to(device)
        opt.zero_grad(); loss = crit(model(bx), by); loss.backward(); opt.step()
        loss_sum += loss.item()
    if (epoch + 1) % 5 == 0:
        pct = 60 + int(((epoch + 1) / 25.0) * 20)
        print(f"[VT_PROGRESS] {pct}% Epoch {epoch+1}/25 loss={loss_sum/max(len(loader),1):.4f}", flush=True)

print("[VT_PROGRESS] 85% Evaluating on unseen recordings...", flush=True)
model.eval()
with torch.no_grad():
    probs = model(torch.from_numpy(X_unseen).to(device)).cpu().numpy().reshape(-1)
preds = (probs >= 0.5).astype(np.int32)
y_true = y_unseen.astype(np.int32)
tn, fp, fn, tp = confusion_matrix(y_true, preds, labels=[0, 1]).ravel()
far = float(fp / max(fp + tn, 1))
frr = float(fn / max(fn + tp, 1))
precision = float(precision_score(y_true, preds, zero_division=0))
recall = float(recall_score(y_true, preds, zero_division=0))
accuracy = float((tp + tn) / max(len(y_true), 1))

print("[VT_PROGRESS] 92% Exporting ONNX & training report...", flush=True)
onnx_path = os.path.join(OUTPUT_DIR, MODEL_FILENAME)
export_kwargs = dict(
    input_names=["input"],
    output_names=["score"],
    dynamic_axes={"input": {0: "batch"}, "score": {0: "batch"}},
    opset_version=13,
)
if "dynamo" in inspect.signature(torch.onnx.export).parameters:
    export_kwargs["dynamo"] = False
torch.onnx.export(model.to("cpu").eval(), torch.randn(1, 16, 96), onnx_path, **export_kwargs)
sess = ort.InferenceSession(onnx_path)
_ = sess.run(None, {"input": X_unseen[:1]})

report = {
    "schema_version": 1,
    "pipeline_type": "WAKE_WORD",
    "model_name": MODEL_FILENAME,
    "model_version": MODEL_VERSION,
    "wake_phrase": WAKE_PHRASE,
    "trained_at_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
    "positive_samples_used": len(pos_train_raw),
    "negative_samples_used": len(neg_train_raw),
    "unseen_test_samples": len(y_true),
    "false_acceptance_rate": round(far, 4),
    "false_rejection_rate": round(frr, 4),
    "precision": round(precision, 4),
    "recall": round(recall, 4),
    "accuracy": round(accuracy, 4),
    "notes": f"Headless openWakeWord fast training ({device}); does not authenticate speaker identity."
}
with open(os.path.join(OUTPUT_DIR, "training_report.json"), "w") as f:
    json.dump(report, f, indent=2)

print(f"[VT_PROGRESS] 100% Done! Acc={accuracy:.3f} FAR={far:.3f} FRR={frr:.3f}", flush=True)
""".trimIndent()
    }

    private fun buildWakeWordFullOwwScript(
        wakePhrase: String,
        modelVersion: String,
        modelFileName: String
    ): String {
        val safePhrase = escapePy(wakePhrase)
        val safeVersion = escapePy(modelVersion)
        val safeFile = escapePy(modelFileName)
        return """
import glob, inspect, json, os, random, shutil, subprocess, sys, time, urllib.request, wave, zipfile
import numpy as np

print("[VT_PROGRESS] 5% Checking GPU & installing openWakeWord / Piper dependencies...", flush=True)
subprocess.run([sys.executable, "-m", "pip", "install", "-q", "onnx", "onnxruntime", "torch", "torchaudio", "soundfile", "scipy", "scikit-learn", "tqdm", "requests", "datasets", "pyyaml", "mutagen", "audiomentations", "torch-audiomentations", "torchinfo", "torchmetrics"], check=True)
r = subprocess.run([sys.executable, "-m", "pip", "install", "-q", "--no-deps", "openwakeword>=0.6.0"])
if r.returncode != 0:
    subprocess.run([sys.executable, "-m", "pip", "install", "-q", "openwakeword"], check=True)

import soundfile as sf
import torch
import torch.nn as nn
from torch.utils.data import DataLoader, TensorDataset
from sklearn.model_selection import train_test_split
from sklearn.metrics import confusion_matrix, precision_score, recall_score
import openwakeword
from openwakeword.utils import AudioFeatures
import onnxruntime as ort

WORK_DIR = "/content/vt_work"
DATASET_DIR = os.path.join(WORK_DIR, "dataset")
OUTPUT_DIR = os.path.join(WORK_DIR, "output")
os.makedirs(DATASET_DIR, exist_ok=True)
os.makedirs(OUTPUT_DIR, exist_ok=True)

print("[VT_PROGRESS] 12% Extracting user dataset.zip...", flush=True)
with zipfile.ZipFile(os.path.join(WORK_DIR, "dataset.zip"), "r") as zf:
    zf.extractall(DATASET_DIR)

WAKE_PHRASE = "$safePhrase"
MODEL_FILENAME = "$safeFile"
MODEL_VERSION = "$safeVersion"
EXPECTED_SR = 16000
TARGET_SAMPLES = 32000

def load_wavs(folder):
    valid = []
    if not os.path.isdir(folder):
        return valid
    for path in sorted(glob.glob(os.path.join(folder, "*.wav"))):
        try:
            with wave.open(path, "rb") as wf:
                if wf.getnchannels() != 1 or wf.getsampwidth() != 2 or wf.getframerate() != EXPECTED_SR:
                    continue
                if wf.getnframes() / float(EXPECTED_SR) < 0.35:
                    continue
            audio, _ = sf.read(path, dtype="int16")
            if audio.ndim > 1:
                audio = audio[:, 0]
            valid.append(audio)
        except Exception:
            pass
    return valid

pos_clips = load_wavs(os.path.join(DATASET_DIR, "positive"))
neg_clips = load_wavs(os.path.join(DATASET_DIR, "negative"))
print(f"User clips -> positive: {len(pos_clips)}, negative: {len(neg_clips)}", flush=True)
if len(pos_clips) < 5 or len(neg_clips) < 5:
    raise RuntimeError("Need at least 5 positive and 5 negative valid 16kHz mono WAVs.")

random.seed(42); np.random.seed(42); torch.manual_seed(42)
pos_train_raw, pos_unseen_raw = train_test_split(pos_clips, test_size=0.2, random_state=42)
neg_train_raw, neg_unseen_raw = train_test_split(neg_clips, test_size=0.2, random_state=42)

def pad_or_crop(arr):
    if len(arr) >= TARGET_SAMPLES:
        return arr[:TARGET_SAMPLES]
    return np.concatenate([arr, np.zeros(TARGET_SAMPLES - len(arr), dtype=np.int16)])

# Attempt MIT RIR background convolution + openWakeWord validation features download
rir_pool = []
try:
    print("[VT_PROGRESS] 25% Downloading MIT Room Impulse Responses (RIR)...", flush=True)
    from datasets import load_dataset
    rir_ds = load_dataset("davidscripka/MIT_environmental_impulse_responses", split="train", streaming=True)
    for idx, row in enumerate(rir_ds):
        if idx >= 80:
            break
        arr = np.asarray(row["audio"]["array"], dtype=np.float32)
        if len(arr) > 0:
            rir_pool.append(arr / (np.max(np.abs(arr)) + 1e-6))
    print(f"Loaded {len(rir_pool)} MIT RIR filters", flush=True)
except Exception as e:
    print(f"RIR download skipped: {e}", flush=True)

# Attempt optional Piper TTS synthetic wake-word clip generation
synth_pos = []
try:
    print("[VT_PROGRESS] 38% Generating synthetic TTS positives via Piper (if supported)...", flush=True)
    piper_dir = os.path.join(WORK_DIR, "piper-sample-generator")
    if not os.path.isdir(piper_dir):
        subprocess.run(["git", "clone", "-q", "https://github.com/rhasspy/piper-sample-generator", piper_dir], check=True, timeout=120)
    model_pt = os.path.join(piper_dir, "models", "en_US-libritts_r-medium.pt")
    os.makedirs(os.path.dirname(model_pt), exist_ok=True)
    if not os.path.exists(model_pt):
        subprocess.run(["wget", "-q", "-O", model_pt, "https://github.com/rhasspy/piper-sample-generator/releases/download/v2.0.0/en_US-libritts_r-medium.pt"], check=True, timeout=180)
    subprocess.run([sys.executable, "-m", "pip", "install", "-q", "piper-phonemize"], check=True, timeout=120)
    synth_dir = os.path.join(WORK_DIR, "synth_pos")
    os.makedirs(synth_dir, exist_ok=True)
    subprocess.run([
        sys.executable, os.path.join(piper_dir, "generate_samples.py"),
        WAKE_PHRASE, "--model", model_pt, "--max-samples", "200", "--output-dir", synth_dir
    ], check=True, timeout=420)
    synth_pos = load_wavs(synth_dir)
    print(f"Generated {len(synth_pos)} synthetic Piper TTS positives", flush=True)
except Exception as e:
    print(f"Piper synthetic TTS skipped (continuing with user-clip augmentation): {e}", flush=True)

print("[VT_PROGRESS] 52% Mixing RIR + noise augmentation & extracting openWakeWord features...", flush=True)
from scipy.signal import fftconvolve

def augment_clip(arr, noise_pool, variants=8):
    out = [pad_or_crop(arr)]
    base = arr.astype(np.float32)
    for _ in range(variants):
        x = np.roll(base, random.randint(-2000, 2000)) * random.uniform(0.6, 1.3)
        if rir_pool and random.random() < 0.5:
            rir = random.choice(rir_pool)[:4000]
            x = fftconvolve(x, rir, mode="same")
        x = pad_or_crop(np.clip(x, -32768, 32767).astype(np.int16)).astype(np.float32)
        if noise_pool:
            noise = pad_or_crop(random.choice(noise_pool)).astype(np.float32)
            x = x + noise * random.uniform(0.02, 0.22)
        out.append(np.clip(x, -32768, 32767).astype(np.int16))
    return out

pos_train_audio = []
for arr in pos_train_raw:
    pos_train_audio.extend(augment_clip(arr, neg_train_raw, variants=8))
for arr in synth_pos:
    pos_train_audio.extend(augment_clip(arr, neg_train_raw, variants=2))

neg_train_audio = []
for arr in neg_train_raw:
    neg_train_audio.append(pad_or_crop(arr))
    if len(arr) > TARGET_SAMPLES:
        for start in range(TARGET_SAMPLES // 2, len(arr) - TARGET_SAMPLES + 1, TARGET_SAMPLES // 2):
            neg_train_audio.append(arr[start:start + TARGET_SAMPLES])

pos_test_audio = [pad_or_crop(arr) for arr in pos_unseen_raw]
neg_test_audio = [pad_or_crop(arr) for arr in neg_unseen_raw]

def init_audio_features():
    oww_ver = getattr(openwakeword, "__version__", "unknown")
    print(f"openWakeWord version: {oww_ver}", flush=True)
    oww_models_dir = os.path.join(WORK_DIR, "oww_models")
    pkg_models_dir = os.path.join(os.path.dirname(openwakeword.__file__), "resources", "models")
    os.makedirs(oww_models_dir, exist_ok=True)
    os.makedirs(pkg_models_dir, exist_ok=True)
    base_url = "https://github.com/dscripka/openWakeWord/releases/download/v0.5.1"
    paths = {}
    for fname in ("melspectrogram.onnx", "embedding_model.onnx"):
        dest = os.path.join(oww_models_dir, fname)
        if not os.path.exists(dest) or os.path.getsize(dest) < 100_000:
            print(f"Downloading {fname}...", flush=True)
            urllib.request.urlretrieve(f"{base_url}/{fname}", dest)
        pkg_dest = os.path.join(pkg_models_dir, fname)
        if not os.path.exists(pkg_dest) or os.path.getsize(pkg_dest) < 100_000:
            shutil.copy2(dest, pkg_dest)
        paths[fname] = dest
    sig = inspect.signature(AudioFeatures.__init__).parameters
    kwargs = {}
    if "melspec_model_path" in sig:
        kwargs["melspec_model_path"] = paths["melspectrogram.onnx"]
    if "embedding_model_path" in sig:
        kwargs["embedding_model_path"] = paths["embedding_model.onnx"]
    if "inference_framework" in sig:
        kwargs["inference_framework"] = "onnx"
    return AudioFeatures(**kwargs)

fe = init_audio_features()

def embed_windows(clips):
    embs = fe.embed_clips(np.stack(clips, axis=0), batch_size=32)
    wins = []
    for emb in embs:
        if emb.shape[0] >= 16:
            wins.append(emb[-16:, :])
        else:
            wins.append(np.concatenate([np.zeros((16 - emb.shape[0], emb.shape[1]), dtype=np.float32), emb], axis=0))
    return np.stack(wins, axis=0).astype(np.float32)

X_pos_tr = embed_windows(pos_train_audio)
X_neg_tr = embed_windows(neg_train_audio)

# Optional openWakeWord negative validation feature set to suppress false accepts
extra_neg_feats = None
try:
    val_feat_path = os.path.join(WORK_DIR, "validation_set_features.npy")
    if not os.path.exists(val_feat_path):
        subprocess.run(["wget", "-q", "-O", val_feat_path, "https://huggingface.co/datasets/davidscripka/openwakeword_features/resolve/main/validation_set_features.npy"], check=True, timeout=180)
    raw_val = np.load(val_feat_path, mmap_mode="r")
    if raw_val.shape[0] > 300:
        idxs = np.random.choice(raw_val.shape[0] - 16, size=min(400, max(len(X_pos_tr) * 2, 200)), replace=False)
        extra_neg_feats = np.stack([raw_val[i:i+16, :] for i in idxs], axis=0).astype(np.float32)
        print(f"Added {len(extra_neg_feats)} openWakeWord negative feature windows", flush=True)
except Exception as e:
    print(f"Extra negative feature download skipped: {e}", flush=True)

neg_parts = [X_neg_tr] + ([extra_neg_feats] if extra_neg_feats is not None else [])
X_neg_all = np.concatenate(neg_parts, axis=0)
X_train = np.concatenate([X_pos_tr, X_neg_all], axis=0)
y_train = np.concatenate([np.ones(len(X_pos_tr), dtype=np.float32), np.zeros(len(X_neg_all), dtype=np.float32)], axis=0)

X_unseen = np.concatenate([embed_windows(pos_test_audio), embed_windows(neg_test_audio)], axis=0)
y_unseen = np.concatenate([np.ones(len(pos_test_audio), dtype=np.float32), np.zeros(len(neg_test_audio), dtype=np.float32)], axis=0)

class WakeWordClassifier(nn.Module):
    def __init__(self, n_frames=16, n_feats=96):
        super().__init__()
        self.net = nn.Sequential(
            nn.Flatten(),
            nn.Linear(n_frames * n_feats, 192),
            nn.LayerNorm(192),
            nn.ReLU(),
            nn.Dropout(0.3),
            nn.Linear(192, 64),
            nn.LayerNorm(64),
            nn.ReLU(),
            nn.Dropout(0.2),
            nn.Linear(64, 1),
            nn.Sigmoid()
        )
    def forward(self, x):
        return self.net(x)

device = "cuda" if torch.cuda.is_available() else "cpu"
print(f"[VT_PROGRESS] 68% Training full openWakeWord classifier on {device}...", flush=True)
model = WakeWordClassifier().to(device)
opt = torch.optim.AdamW(model.parameters(), lr=8e-4, weight_decay=2e-4)
crit = nn.BCELoss()
loader = DataLoader(TensorDataset(torch.from_numpy(X_train), torch.from_numpy(y_train).unsqueeze(1)), batch_size=32, shuffle=True)

for epoch in range(35):
    model.train()
    loss_sum = 0.0
    for bx, by in loader:
        bx, by = bx.to(device), by.to(device)
        opt.zero_grad(); loss = crit(model(bx), by); loss.backward(); opt.step()
        loss_sum += loss.item()
    if (epoch + 1) % 7 == 0:
        pct = 68 + int(((epoch + 1) / 35.0) * 18)
        print(f"[VT_PROGRESS] {pct}% Epoch {epoch+1}/35 loss={loss_sum/max(len(loader),1):.4f}", flush=True)

print("[VT_PROGRESS] 88% Evaluating on unseen user recordings...", flush=True)
model.eval()
with torch.no_grad():
    probs = model(torch.from_numpy(X_unseen).to(device)).cpu().numpy().reshape(-1)
preds = (probs >= 0.5).astype(np.int32)
y_true = y_unseen.astype(np.int32)
tn, fp, fn, tp = confusion_matrix(y_true, preds, labels=[0, 1]).ravel()
far = float(fp / max(fp + tn, 1))
frr = float(fn / max(fn + tp, 1))
precision = float(precision_score(y_true, preds, zero_division=0))
recall = float(recall_score(y_true, preds, zero_division=0))
accuracy = float((tp + tn) / max(len(y_true), 1))

print("[VT_PROGRESS] 94% Exporting ONNX & training report...", flush=True)
onnx_path = os.path.join(OUTPUT_DIR, MODEL_FILENAME)
export_kwargs = dict(
    input_names=["input"],
    output_names=["score"],
    dynamic_axes={"input": {0: "batch"}, "score": {0: "batch"}},
    opset_version=13,
)
if "dynamo" in inspect.signature(torch.onnx.export).parameters:
    export_kwargs["dynamo"] = False
torch.onnx.export(model.to("cpu").eval(), torch.randn(1, 16, 96), onnx_path, **export_kwargs)
sess = ort.InferenceSession(onnx_path)
_ = sess.run(None, {"input": X_unseen[:1]})

report = {
    "schema_version": 1,
    "pipeline_type": "WAKE_WORD",
    "model_name": MODEL_FILENAME,
    "model_version": MODEL_VERSION,
    "wake_phrase": WAKE_PHRASE,
    "trained_at_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
    "positive_samples_used": len(pos_train_raw) + len(synth_pos),
    "negative_samples_used": len(neg_train_raw),
    "unseen_test_samples": len(y_true),
    "false_acceptance_rate": round(far, 4),
    "false_rejection_rate": round(frr, 4),
    "precision": round(precision, 4),
    "recall": round(recall, 4),
    "accuracy": round(accuracy, 4),
    "notes": f"Full openWakeWord hybrid pipeline ({device}, RIR={len(rir_pool)}, PiperTTS={len(synth_pos)}). Does not verify speaker identity."
}
with open(os.path.join(OUTPUT_DIR, "training_report.json"), "w") as f:
    json.dump(report, f, indent=2)

print(f"[VT_PROGRESS] 100% Done! Acc={accuracy:.3f} FAR={far:.3f} FRR={frr:.3f}", flush=True)
""".trimIndent()
    }

    private fun buildVoiceVerificationScript(
        modelVersion: String,
        modelFileName: String
    ): String {
        val safeVersion = escapePy(modelVersion)
        val safeFile = escapePy(modelFileName)
        return """
import glob, inspect, json, os, subprocess, sys, time, wave, zipfile
import numpy as np

print("[VT_PROGRESS] 5% Installing PyTorch, Torchaudio & ONNX Runtime...", flush=True)
subprocess.run([sys.executable, "-m", "pip", "install", "-q", "torch", "torchaudio", "onnx", "onnxruntime", "soundfile", "scikit-learn"], check=True)

import soundfile as sf
import torch
import torch.nn as nn
import torchaudio
from torch.utils.data import DataLoader, TensorDataset
from sklearn.model_selection import train_test_split
from sklearn.metrics import confusion_matrix, precision_score, recall_score
import onnxruntime as ort

WORK_DIR = "/content/vt_work"
DATASET_DIR = os.path.join(WORK_DIR, "dataset")
OUTPUT_DIR = os.path.join(WORK_DIR, "output")
os.makedirs(DATASET_DIR, exist_ok=True)
os.makedirs(OUTPUT_DIR, exist_ok=True)

print("[VT_PROGRESS] 18% Extracting dataset.zip...", flush=True)
with zipfile.ZipFile(os.path.join(WORK_DIR, "dataset.zip"), "r") as zf:
    zf.extractall(DATASET_DIR)

MODEL_FILENAME = "$safeFile"
MODEL_VERSION = "$safeVersion"
SAMPLE_RATE = 16000
TARGET_SAMPLES = 24000
N_MELS = 64

mel_tf = torchaudio.transforms.MelSpectrogram(sample_rate=SAMPLE_RATE, n_fft=512, win_length=400, hop_length=160, n_mels=N_MELS)

def load_feats(folder):
    out = []
    if not os.path.isdir(folder):
        return out
    for path in sorted(glob.glob(os.path.join(folder, "*.wav"))):
        try:
            with wave.open(path, "rb") as wf:
                if wf.getnchannels() != 1 or wf.getsampwidth() != 2 or wf.getframerate() != SAMPLE_RATE:
                    continue
            audio, _ = sf.read(path, dtype="float32")
            if audio.ndim > 1:
                audio = audio[:, 0]
            if len(audio) < SAMPLE_RATE * 0.4:
                continue
            audio = audio[:TARGET_SAMPLES] if len(audio) >= TARGET_SAMPLES else np.pad(audio, (0, TARGET_SAMPLES - len(audio)))
            audio = audio / (np.max(np.abs(audio)) + 1e-6)
            lm = torch.log(mel_tf(torch.from_numpy(audio).unsqueeze(0)) + 1e-6).squeeze(0)
            lm = (lm - lm.mean(dim=-1, keepdim=True)) / (lm.std(dim=-1, keepdim=True) + 1e-6)
            out.append(lm.numpy().astype(np.float32))
        except Exception:
            pass
    return out

print("[VT_PROGRESS] 35% Extracting 64-bin Log-Mel speaker features...", flush=True)
target_feats = load_feats(os.path.join(DATASET_DIR, "positive"))
other_feats = load_feats(os.path.join(DATASET_DIR, "negative"))
if len(target_feats) < 5 or len(other_feats) < 5:
    raise RuntimeError(f"Need at least 5 target and 5 non-target clips (got {len(target_feats)}, {len(other_feats)}).")

torch.manual_seed(42); np.random.seed(42)
t_train, t_unseen = train_test_split(target_feats, test_size=0.25, random_state=42)
n_train, n_unseen = train_test_split(other_feats, test_size=0.25, random_state=42)

X_train = np.stack(t_train + n_train, axis=0)
y_train = np.array([1.0] * len(t_train) + [0.0] * len(n_train), dtype=np.float32)
X_unseen = np.stack(t_unseen + n_unseen, axis=0)
y_unseen = np.array([1.0] * len(t_unseen) + [0.0] * len(n_unseen), dtype=np.float32)

class SpeakerVerifierCNN(nn.Module):
    def __init__(self, n_mels=64):
        super().__init__()
        self.encoder = nn.Sequential(
            nn.Conv1d(n_mels, 96, kernel_size=5, padding=2),
            nn.BatchNorm1d(96),
            nn.ReLU(),
            nn.Conv1d(96, 128, kernel_size=3, padding=1),
            nn.BatchNorm1d(128),
            nn.ReLU()
        )
        self.head = nn.Sequential(
            nn.Linear(256, 64),
            nn.ReLU(),
            nn.Dropout(0.3),
            nn.Linear(64, 1),
            nn.Sigmoid()
        )
    def forward(self, log_mel):
        feat = self.encoder(log_mel)
        emb = torch.cat([feat.mean(dim=-1), feat.std(dim=-1, unbiased=False)], dim=-1)
        return self.head(emb)

device = "cuda" if torch.cuda.is_available() else "cpu"
print(f"[VT_PROGRESS] 55% Training SpeakerVerifierCNN on {device}...", flush=True)
model = SpeakerVerifierCNN(N_MELS).to(device)
opt = torch.optim.AdamW(model.parameters(), lr=1e-3, weight_decay=1e-4)
crit = nn.BCELoss()
loader = DataLoader(TensorDataset(torch.from_numpy(X_train), torch.from_numpy(y_train).unsqueeze(1)), batch_size=16, shuffle=True)

for epoch in range(30):
    model.train()
    loss_sum = 0.0
    for bx, by in loader:
        bx, by = bx.to(device), by.to(device)
        opt.zero_grad(); loss = crit(model(bx), by); loss.backward(); opt.step()
        loss_sum += loss.item()
    if (epoch + 1) % 10 == 0:
        pct = 55 + int(((epoch + 1) / 30.0) * 25)
        print(f"[VT_PROGRESS] {pct}% Epoch {epoch+1}/30 loss={loss_sum/max(len(loader),1):.4f}", flush=True)

print("[VT_PROGRESS] 85% Evaluating speaker verification on unseen clips...", flush=True)
model.eval()
with torch.no_grad():
    probs = model(torch.from_numpy(X_unseen).to(device)).cpu().numpy().reshape(-1)
THRESHOLD = 0.60
preds = (probs >= THRESHOLD).astype(np.int32)
y_true = y_unseen.astype(np.int32)
tn, fp, fn, tp = confusion_matrix(y_true, preds, labels=[0, 1]).ravel()
far = float(fp / max(fp + tn, 1))
frr = float(fn / max(fn + tp, 1))
precision = float(precision_score(y_true, preds, zero_division=0))
recall = float(recall_score(y_true, preds, zero_division=0))
accuracy = float((tp + tn) / max(len(y_true), 1))

print("[VT_PROGRESS] 92% Exporting voice_verifier.onnx & config...", flush=True)
onnx_path = os.path.join(OUTPUT_DIR, MODEL_FILENAME)
export_kwargs = dict(
    input_names=["log_mel"],
    output_names=["speaker_probability"],
    dynamic_axes={"log_mel": {0: "batch", 2: "frames"}, "speaker_probability": {0: "batch"}},
    opset_version=13,
)
if "dynamo" in inspect.signature(torch.onnx.export).parameters:
    export_kwargs["dynamo"] = False
torch.onnx.export(model.to("cpu").eval(), torch.randn(1, N_MELS, X_train.shape[-1]), onnx_path, **export_kwargs)
sess = ort.InferenceSession(onnx_path)
_ = sess.run(None, {"log_mel": X_unseen[:1]})

config = {
    "schema_version": 1,
    "model_file": MODEL_FILENAME,
    "model_version": MODEL_VERSION,
    "sample_rate_hz": SAMPLE_RATE,
    "window_samples": TARGET_SAMPLES,
    "n_fft": 512,
    "win_length": 400,
    "hop_length": 160,
    "n_mels": N_MELS,
    "cmvn": True,
    "decision_threshold": THRESHOLD,
    "limitations": "Passive acoustic speaker verification is susceptible to replay attacks."
}
with open(os.path.join(OUTPUT_DIR, "voice_verifier_config.json"), "w") as f:
    json.dump(config, f, indent=2)

report = {
    "schema_version": 1,
    "pipeline_type": "VOICE_VERIFICATION",
    "model_name": MODEL_FILENAME,
    "model_version": MODEL_VERSION,
    "wake_phrase": "",
    "trained_at_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
    "positive_samples_used": len(t_train),
    "negative_samples_used": len(n_train),
    "unseen_test_samples": len(y_true),
    "false_acceptance_rate": round(far, 4),
    "false_rejection_rate": round(frr, 4),
    "precision": round(precision, 4),
    "recall": round(recall, 4),
    "accuracy": round(accuracy, 4),
    "notes": f"Separate Log-Mel speaker verification CNN ({device}). Vulnerable to replay attacks."
}
with open(os.path.join(OUTPUT_DIR, "training_report.json"), "w") as f:
    json.dump(report, f, indent=2)

print(f"[VT_PROGRESS] 100% Done! Acc={accuracy:.3f} FAR={far:.3f} FRR={frr:.3f}", flush=True)
""".trimIndent()
    }
}
