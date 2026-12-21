package com.voicetrainer.app.diagnostics

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.voicetrainer.app.MainActivity
import java.io.File

/**
 * Lightweight, non-Compose fallback Activity running in `:crash` process so
 * startup/Compose crashes remain visible, copyable, and exportable to Downloads.
 */
class CrashActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val crashFilePath = intent.getStringExtra(EXTRA_CRASH_FILE_PATH)
        val reportText = runCatching {
            val file = if (!crashFilePath.isNullOrBlank()) File(crashFilePath)
            else CrashAndLogcatManager.getLatestCrashFile(this)
            if (file.exists()) file.readText() else "No crash log file found."
        }.getOrElse { "Failed to load crash log: ${it.message}" }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#080D1A"))
            setPadding(36, 72, 36, 36)
        }

        val title = TextView(this).apply {
            text = "Voice Trainer Crashed"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#EF4444"))
        }
        root.addView(title)

        val subtitle = TextView(this).apply {
            text = "Saved to Downloads (if permitted) and app logs. Copy or export below:"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 8, 0, 20)
        }
        root.addView(subtitle)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
        }

        val copyBtn = Button(this).apply {
            text = "Copy"
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("VoiceTrainerCrash", reportText))
                Toast.makeText(this@CrashActivity, "Crash log copied", Toast.LENGTH_SHORT).show()
            }
        }
        actionsRow.addView(copyBtn)

        val saveBtn = Button(this).apply {
            text = "Save Downloads"
            setOnClickListener {
                val path = CrashAndLogcatManager.exportToDownloads(
                    this@CrashActivity,
                    "VoiceTrainer_crash",
                    reportText
                )
                val msg = if (path != null) "Saved: $path" else "Could not write to Downloads"
                Toast.makeText(this@CrashActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
        actionsRow.addView(saveBtn)

        val restartBtn = Button(this).apply {
            text = "Restart"
            setOnClickListener {
                val restartIntent = Intent(this@CrashActivity, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                startActivity(restartIntent)
                finish()
            }
        }
        actionsRow.addView(restartBtn)

        root.addView(actionsRow)

        val scrollView = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = 24
            }
        }

        val logView = TextView(this).apply {
            text = reportText
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextIsSelectable(true)
        }
        scrollView.addView(logView)
        root.addView(scrollView)

        setContentView(root)
    }

    companion object {
        const val EXTRA_CRASH_FILE_PATH = "extra_crash_file_path"
    }
}
