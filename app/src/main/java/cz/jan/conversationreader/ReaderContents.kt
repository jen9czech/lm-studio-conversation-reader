package cz.jan.conversationreader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderContents(outline: List<OutlineEntry>, anchor: ReadingAnchor, onClose: () -> Unit, onJump: (OutlineEntry) -> Unit) {
    val current = currentOutlineIndex(outline, anchor)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))
    var positioned by remember { mutableStateOf(current >= 0) }
    LaunchedEffect(current) {
        if (!positioned && current >= 0) {
            state.scrollToItem(current)
            positioned = true
        }
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Contents", Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
            style = Typography().titleLarge)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)
        ) {
            if (outline.isEmpty()) item { Text("No prompts or headings in this conversation.") }
            itemsIndexed(outline, key = { _, item ->
                val target = item.anchor
                "${item.prompt}:${target.message}:${target.version}:${target.part}:${target.character}"
            }) { index, item ->
                val active = index == current
                val indent = if (item.prompt) 0.dp else (16 + (item.level - 1).coerceIn(0, 3) * 8).dp
                Surface(
                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().clickable { onJump(item) }
                        .semantics { selected = active }
                ) {
                    Box(Modifier.heightIn(min = 48.dp).padding(start = 12.dp + indent, end = 12.dp),
                        contentAlignment = Alignment.CenterStart) {
                        Text(
                            item.label.replace(Regex("\\s+"), " ").ifBlank { "Prompt" },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else readerLinkColor(),
                            style = if (item.prompt) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                            textDecoration = if (item.prompt) null else TextDecoration.Underline
                        )
                    }
                }
            }
        }
    }
}
