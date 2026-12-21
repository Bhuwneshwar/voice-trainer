package com.voicetrainer.app.ui.components

import java.util.Locale

fun formatDurationMs(durationMs: Long): String {
    val totalTenths = (durationMs.coerceAtLeast(0L) / 100L)
    val tenths = totalTenths % 10
    val totalSeconds = totalTenths / 10
    val seconds = totalSeconds % 60
    val minutes = totalSeconds / 60
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / kb)
        else -> String.format(Locale.US, "%.2f MB", bytes / mb)
    }
}
