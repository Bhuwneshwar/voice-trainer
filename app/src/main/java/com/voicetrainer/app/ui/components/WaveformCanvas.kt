package com.voicetrainer.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.NavyBorder
import com.voicetrainer.app.ui.theme.NavySurface
import com.voicetrainer.app.ui.theme.PurpleAccent

@Composable
fun WaveformCanvas(
    bars: List<Float>,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val isCompactHeight = LocalConfiguration.current.screenHeightDp < 520
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(if (isCompactHeight) 84.dp else 132.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(NavySurface)
            .border(
                width = 1.dp,
                color = if (isActive) CyanPrimary.copy(alpha = 0.55f) else NavyBorder,
                shape = RoundedCornerShape(16.dp)
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val midY = size.height / 2f
            drawLine(
                color = NavyBorder.copy(alpha = 0.7f),
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1.5f
            )

            val slotCount = 64
            val slotWidth = size.width / slotCount
            val barWidth = (slotWidth * 0.58f).coerceAtLeast(3f)
            val maxBarHeight = size.height * 0.82f

            val padded = if (bars.size >= slotCount) {
                bars.takeLast(slotCount)
            } else {
                List(slotCount - bars.size) { 0.03f } + bars
            }

            val brush = Brush.verticalGradient(
                colors = listOf(CyanPrimary, PurpleAccent, CyanPrimary)
            )

            padded.forEachIndexed { idx, level ->
                val clamped = level.coerceIn(0.03f, 1f)
                val barHeight = (clamped * maxBarHeight).coerceAtLeast(6f)
                val x = idx * slotWidth + (slotWidth - barWidth) / 2f
                val top = midY - barHeight / 2f
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(x, top),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                    alpha = if (isActive) 0.95f else 0.45f
                )
            }
        }
    }
}
