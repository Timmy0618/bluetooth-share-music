package com.soundlink.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun AudioLevelMeter(
    level: Float,
    activeColor: Color,
    inactiveColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    modifier: Modifier = Modifier
) {
    val animatedLevel by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 80),
        label = "audio_level"
    )
    val barCount = 16

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
    ) {
        val gapPx = 4.dp.toPx()
        val totalGap = gapPx * (barCount - 1)
        val barWidth = ((size.width - totalGap) / barCount).coerceAtLeast(1f)
        val litHeight = 18.dp.toPx().coerceAtMost(size.height)
        val idleHeight = 8.dp.toPx().coerceAtMost(size.height)
        val cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())

        for (i in 0 until barCount) {
            val threshold = (i + 1).toFloat() / barCount.toFloat()
            val isLit = animatedLevel >= threshold * 0.85f && animatedLevel > 0.01f
            val barHeight = if (isLit) litHeight else idleHeight
            val left = i * (barWidth + gapPx)
            val top = (size.height - barHeight) / 2f

            drawRoundRect(
                color = if (isLit) activeColor else inactiveColor,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = cornerRadius
            )
        }
    }
}
