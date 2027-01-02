package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAccentColor

internal fun isTorrentResolutionStatus(statusText: String?): Boolean {
    if (statusText.isNullOrBlank()) return false
    val lower = statusText.lowercase()
    return lower.contains("p2p") ||
        lower.contains("debrid") ||
        lower.contains("torbox") ||
        lower.contains("torrent") ||
        lower.contains("seeder") ||
        lower.contains("peer") ||
        lower.contains("dht") ||
        lower.contains("buffering")
}

/**
 * Shared 16:9 inline resolution & extraction overlay.
 * Shows bare progress text (no background layer beneath it) for torrent/P2P loading & warmup.
 */
@Composable
fun InlineResolutionOverlay(
    statusText: String?,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundColor: Color = Color.Black,
    statusTextColor: Color = Color.White,
    stopButtonContainerColor: Color = Color.Transparent,
    stopButtonContentColor: Color = Color.White,
    stopButtonBorderColor: Color = Color.Transparent,
    stopButtonTestTag: String = "inline_resolution_stop_button"
) {
    val isDarkBg = backgroundColor.luminance() < 0.5f
    val indicatorColor = if (isDarkBg) Color.White else LocalAccentColor.current
    val resolvedTextColor = if (isDarkBg) Color.White.copy(alpha = 0.92f) else statusTextColor
    val showTorrentStatusText = remember(statusText) { isTorrentResolutionStatus(statusText) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 24.dp)
        ) {
            AppCircularLoadingIndicator(
                color = indicatorColor,
                trackColor = indicatorColor.copy(alpha = 0.22f),
                strokeWidth = 3.dp,
                modifier = Modifier.size(38.dp)
            )
            if (showTorrentStatusText && !statusText.isNullOrBlank()) {
                Text(
                    text = statusText,
                    color = resolvedTextColor,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("inline_resolution_progress_text")
                )
            }
        }
    }
}
