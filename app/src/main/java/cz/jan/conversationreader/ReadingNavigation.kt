package cz.jan.conversationreader

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Content offsets include every message, even when its group is collapsed. Thinking is excluded. */
internal fun readingOffsets(rows: List<ReaderRow>, rendered: Map<Int, RenderedVersion>, messageCount: Int): Pair<List<LongRange>, Long> {
    val messageStarts = LongArray(messageCount + 1)
    val partStarts = List(messageCount) { message ->
        var length = 0L
        val starts = rendered[message]?.parts.orEmpty().map { part ->
            val start = length
            if (!part.thinking) length += part.text.length
            start
        }
        messageStarts[message + 1] = messageStarts[message] + length
        starts
    }
    val offsets = rows.map { row ->
        val start = messageStarts[row.message]
        val block = row.block
        when {
            row.kind == "footer" -> messageStarts[row.message + 1].let { it..it }
            row.kind == "promptPreview" || block == null -> start..start
            else -> {
                val partStart = start + partStarts[row.message].getOrElse(block.part) { 0L }
                if (block.thinking) partStart..partStart
                else (partStart + block.start)..(partStart + block.end)
            }
        }
    }
    return offsets to messageStarts.last()
}

internal fun readingPercentage(list: LazyListState, rows: List<ReaderRow>, offsets: List<LongRange>, total: Long, messageCount: Int): Int {
        val index = list.firstVisibleItemIndex
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        val offset = offsets.getOrNull(index)
        return when {
            total == 0L || offset == null || !list.canScrollBackward -> 0
            !list.canScrollForward && rows.lastOrNull()?.let { it.kind == "footer" && it.message == messageCount - 1 } == true -> 100
            else -> {
                val fraction = (list.firstVisibleItemScrollOffset.toDouble() / (first?.size ?: 1).coerceAtLeast(1)).coerceIn(0.0, 1.0)
                ((offset.first + (offset.last - offset.first) * fraction) / total * 100).toInt().coerceIn(0, 100)
            }
        }
}

/** Seek through the same non-thinking text used by the progress calculation. */
internal fun readingAnchorAtPercentage(percent: Int, rendered: Map<Int, RenderedVersion>, versions: Map<Int, Int>, messageCount: Int): ReadingAnchor? {
    val parts = (0 until messageCount).flatMap { message ->
        rendered[message]?.parts.orEmpty().mapIndexedNotNull { part, text ->
            if (text.thinking || text.text.isEmpty()) null else ReadingAnchor(message, versions[message] ?: 0, part) to text.text.length
        }
    }
    if (parts.isEmpty()) return null
    val total = parts.sumOf { it.second.toLong() }
    var remaining = (total * percent.coerceIn(0, 100) / 100).coerceAtMost(total - 1)
    for ((anchor, length) in parts) {
        if (remaining < length) return anchor.copy(character = remaining.toInt())
        remaining -= length
    }
    return parts.last().first
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadingProgress(progress: Int, onSeek: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    var dragged by remember { mutableStateOf<Float?>(null) }
    val value = dragged ?: progress.toFloat()
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Slider(
            value = value,
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let { onSeek(it.toInt()) }
                dragged = null
            },
            valueRange = 0f..100f,
            modifier = Modifier.weight(1f).height(48.dp).semantics {
                contentDescription = "Reading progress: ${value.toInt()} percent"
            },
            thumb = { SlimSliderThumb() },
            track = { state -> SlimSliderTrack(state.value / 100f) }
        )
        Text("${value.toInt()}%", Modifier.widthIn(min = 40.dp), style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
    }
}

/** Both reader sliders use the same low-profile track and handle. */
@Composable
internal fun SlimSliderThumb() {
    // Reserve Slider's thumb space; the visible handle is drawn with the track.
    Box(Modifier.size(12.dp))
}

@Composable
internal fun SlimSliderTrack(fraction: Float) {
    val colors = MaterialTheme.colorScheme
    // Draw the track and handle together so they share exactly the same centerline.
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val strokeWidth = 4.dp.toPx()
        val start = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width
        val end = size.width - start
        val current = start + (end - start) * fraction.coerceIn(0f, 1f)
        drawLine(colors.outlineVariant, Offset(start, center.y), Offset(end, center.y), strokeWidth, StrokeCap.Round)
        if (fraction > 0f) drawLine(colors.primary.copy(alpha = .7f), Offset(start, center.y), Offset(current, center.y), strokeWidth, StrokeCap.Round)
        drawCircle(colors.primary, radius = 6.dp.toPx(), center = Offset(current, center.y))
    }
}
