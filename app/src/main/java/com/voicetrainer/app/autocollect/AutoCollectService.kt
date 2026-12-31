package com.voicetrainer.app.autocollect

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.voicetrainer.app.MainActivity
import com.voicetrainer.app.R
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.audio.BluetoothAudioRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

data class AutoRecordLiveState(
    val isRecording: Boolean = false,
    val elapsedMs: Long = 0L,
    val rawSegmentsCompleted: Int = 0,
    val micLevel: Float = 0f,
    val inputLabel: String = "Phone Mic",
    val errorMessage: String? = null
)

class AutoCollectActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AutoCollectService.ACTION_STOP) {
            val stopIntent = Intent(context, AutoCollectService::class.java).apply {
                action = AutoCollectService.ACTION_STOP
            }
            context.startService(stopIntent)
        }
    }
}

/**
 * Single foreground microphone service capturing continuous 16 kHz mono PCM16 into
 * immutable 10-minute raw WAV files (Bluetooth headset mic supported via BluetoothAudioRouter).
 */
class AutoCollectService : Service() {
    private val tag = "AutoCollectService"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var wakeLock: PowerManager.WakeLock? = null
    private var btRouter: BluetoothAudioRouter? = null
    private var recorder: AudioRecord? = null
    private var captureJob: Job? = null
    private var splitter: RawWavSplitter? = null
    private var sessionStartMs = 0L
    private val segmentsDone = AtomicInteger(0)
    private val insertJobs = CopyOnWriteArrayList<Job>()
    private val stopRequested = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRequested.set(true)
                stopCaptureAndSelf(joinJob = captureJob)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                stopRequested.set(false)
                val useBt = intent.getBooleanExtra(EXTRA_USE_BT, true)
                startForegroundSafe("Starting Auto Negative Collector...")
                beginRecording(useBt)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep foreground microphone recording alive in pocket / screen-off mode.
        super.onTaskRemoved(rootIntent)
    }

    @SuppressLint("MissingPermission")
    private fun beginRecording(useBluetooth: Boolean) {
        if (_liveState.value.isRecording) return
        val app = application as VoiceTrainerApp
        val repo = app.autoCollectRepository

        val router = btRouter ?: BluetoothAudioRouter(applicationContext).also { btRouter = it }
        val (audioSource, btDev) = router.activatePreferredInput(useBluetooth)

        val minBuf = AudioRecord.getMinBufferSize(
            AudioConfig.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            _liveState.update { it.copy(errorMessage = "16 kHz mono PCM not supported on device.") }
            stopCaptureAndSelf(joinJob = null)
            return
        }

        val bufferBytes = (minBuf * 4).coerceAtLeast(8192)
        val rec = try {
            AudioRecord(
                audioSource,
                AudioConfig.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            ).also {
                if (btDev != null) runCatching { it.setPreferredDevice(btDev) }
            }
        } catch (t: Throwable) {
            _liveState.update { it.copy(errorMessage = t.message ?: "Failed to open microphone") }
            stopCaptureAndSelf(joinJob = null)
            return
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            _liveState.update { it.copy(errorMessage = "AudioRecord failed to initialize") }
            stopCaptureAndSelf(joinJob = null)
            return
        }

        acquireWakeLock()
        recorder = rec
        sessionStartMs = System.currentTimeMillis()
        segmentsDone.set(0)

        val activeLabel = router.status.value.activeInputLabel
        val wavSplitter = RawWavSplitter(
            rawDir = repo.rawDir,
            onSegmentCompleted = { seg ->
                val count = segmentsDone.incrementAndGet()
                lateinit var insertJob: Job
                insertJob = scope.launch {
                    try {
                        repo.recordCompletedRaw(seg)
                        _liveState.update { it.copy(rawSegmentsCompleted = count) }
                    } catch (t: Throwable) {
                        Log.e(tag, "Failed to save raw segment metadata", t)
                        _liveState.update { it.copy(errorMessage = t.message) }
                    }
                }
                insertJobs += insertJob
                insertJob.invokeOnCompletion { insertJobs.remove(insertJob) }
            },
            onError = { err ->
                Log.e(tag, "RawWavSplitter error", err)
                _liveState.update { it.copy(errorMessage = err.message) }
            }
        )
        splitter = wavSplitter

        rec.startRecording()
        _liveState.value = AutoRecordLiveState(
            isRecording = true,
            inputLabel = activeLabel
        )
        updateNotification("Recording • $activeLabel")

        captureJob = scope.launch {
            val chunk = ShortArray(2048)
            var lastUiMs = 0L
            var lastNotifMs = sessionStartMs
            var readErrors = 0
            var failedUnexpectedly = false
            try {
                while (isActive && _liveState.value.isRecording && !stopRequested.get()) {
                    val read = rec.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        readErrors = 0
                        val now = System.currentTimeMillis()
                        wavSplitter.write(chunk, read, now)
                        if (now - lastUiMs >= 180L) {
                            lastUiMs = now
                            var sumSq = 0.0
                            for (i in 0 until read) {
                                val s = chunk[i].toDouble()
                                sumSq += s * s
                            }
                            val level = (sqrt(sumSq / read.toDouble()) / 10000.0).coerceIn(0.0, 1.0).toFloat()
                            val elapsed = now - sessionStartMs
                            val currentLabel = router.status.value.activeInputLabel
                            _liveState.update {
                                it.copy(
                                    elapsedMs = elapsed,
                                    micLevel = level,
                                    inputLabel = currentLabel
                                )
                            }
                            if (now - lastNotifMs >= 10_000L) {
                                lastNotifMs = now
                                updateNotification("Recording ${formatElapsed(elapsed)} • $currentLabel • Raw: ${segmentsDone.get()}")
                            }
                        }
                    } else if (read < 0) {
                        readErrors++
                        Log.w(tag, "AudioRecord read error: $read (attempt $readErrors/3)")
                        if (readErrors >= 3) {
                            failedUnexpectedly = true
                            _liveState.update {
                                it.copy(errorMessage = "Microphone stream interrupted (code $read).")
                            }
                            break
                        }
                        delay(100L)
                    }
                }
            } finally {
                wavSplitter.finish(System.currentTimeMillis())
                if (failedUnexpectedly && !stopRequested.get()) {
                    stopCaptureAndSelf(joinJob = null)
                }
            }
        }
    }

    private fun stopCaptureAndSelf(joinJob: Job?) {
        _liveState.update { it.copy(isRecording = false, micLevel = 0f) }
        captureJob = null
        val rec = recorder
        recorder = null

        scope.launch {
            runCatching {
                if (rec != null && rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { joinJob?.join() }
            insertJobs.toList().forEach { runCatching { it.join() } }
            runCatching { rec?.release() }
            runCatching { btRouter?.release() }
            btRouter = null
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startForegroundSafe(statusText: String) {
        ensureChannel()
        val notif = buildNotification(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(statusText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(statusText))
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Auto Negative Collector", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getBroadcast(
            this,
            1,
            Intent(this, AutoCollectActionReceiver::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Auto Negative Sound Collector")
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun formatElapsed(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, mins, secs)
        } else {
            "%02d:%02d".format(mins, secs)
        }
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceTrainer:AutoCollect").apply {
                setReferenceCounted(false)
                acquire(8 * 60 * 60 * 1000L) // 8h max safety cap for screen-off pocket mode
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        if (_liveState.value.isRecording) {
            _liveState.update { it.copy(isRecording = false, micLevel = 0f) }
        }
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        runCatching { btRouter?.release() }
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.voicetrainer.app.autocollect.START"
        const val ACTION_STOP = "com.voicetrainer.app.autocollect.STOP"
        const val EXTRA_USE_BT = "use_bluetooth"
        private const val CHANNEL_ID = "auto_negative_collector"
        private const val NOTIF_ID = 4201

        private val _liveState = MutableStateFlow(AutoRecordLiveState())
        val liveState: StateFlow<AutoRecordLiveState> = _liveState.asStateFlow()
    }
}
