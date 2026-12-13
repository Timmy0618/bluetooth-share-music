package com.soundlink.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun AudioLevelMeter(
    level: Float,
    activeColor: Color,
    inactiveColor: Color = Color(0xFF273349),
    modifier: Modifier = Modifier
) {
    val animatedLevel by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 80),
        label = "audio_level"
    )
    val barCount = 16

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until barCount) {
            val threshold = (i + 1).toFloat() / barCount.toFloat()
            val isLit = animatedLevel >= threshold * 0.85f && animatedLevel > 0.01f
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(if (isLit) 18.dp else 8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (isLit) activeColor else inactiveColor)
            )
        }
    }
}
