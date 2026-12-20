package cz.jan.conversationreader

import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import androidx.core.view.doOnLayout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.Markwon
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

private val ReaderCornerRadius = 12.dp
private val ReaderCardShape = RoundedCornerShape(ReaderCornerRadius)
private val ReaderTextTopPadding = 8.dp

private data class SearchOrigin(
    val anchor: ReadingAnchor,
    val versions: List<Int>,
    val groups: List<Int>,
    val prompts: Set<String>,
    val thinking: Set<String>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationReader(entry: LibraryEntry, store: LibraryStore, fontSize: Float, style: ReaderStyle, collapsePrompts: Boolean, backRequest: Int, resumeReading: Boolean, onBack: () -> Unit, onPreferences: () -> Unit, onFontSizeChange: (Float) -> Unit = {}) {
    val conversation = entry.conversation
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val viewportWidth = LocalWindowInfo.current.containerSize.width
    val titleSize = MaterialTheme.typography.titleLarge.fontSize
    val layoutKey = "reader-thinking-typography:$viewportWidth:${density.density}:${density.fontScale}:$fontSize:$style:$titleSize"
    val displayRenderer = rememberMarkdownRenderer()
    val cache = remember(entry.id) { ReadingRenderCache(conversation, createMarkdownRenderer(context.applicationContext)) }
    val saved = remember(entry.id) { ((if (resumeReading) store.reading.resumeAnchor(entry.id) else store.reading.anchor(entry.id)) ?: if (store.preferences.contains("position_${entry.id}")) ReadingAnchor(store.preferences.getInt("position_${entry.id}", 0)) else null)?.takeIf { conversation.messages.isNotEmpty() }?.let {
        val m = it.message.coerceIn(conversation.messages.indices)
        val v = it.version.coerceIn(conversation.messages[m].versions.indices)
        val parts = conversation.messages[m].versions[v].parts
        val answer = parts.indices.firstOrNull { p -> p >= it.part && !parts[p].thinking } ?: parts.indices.firstOrNull { p -> !parts[p].thinking }
        if (!resumeReading && parts.getOrNull(it.part)?.thinking == true && answer != null) it.copy(message = m, version = v, part = answer, character = 0)
        else it.copy(message = m, version = v)
    } }
    var selectedVersions by rememberSaveable { mutableStateOf(conversation.messages.mapIndexed { i, m -> (saved?.takeIf { it.message == i }?.version ?: store.preferences.getInt("version_${entry.id}_$i", m.selected)).coerceIn(m.versions.indices) }) }
    val versions = remember(selectedVersions) { selectedVersions.mapIndexed { i, v -> i to v }.toMap() }
    val groups = remember(conversation, versions) { promptGroups(conversation, versions) }
    var highlightedGroup by rememberSaveable {
        mutableStateOf(store.reading.resumeAnchor(entry.id)?.message?.let { groups.getOrNull(it) })
    }
    var expanded by rememberSaveable { mutableStateOf(if (resumeReading && saved != null) saved.openGroups.filter { it in groups }.ifEmpty { listOf(groups[saved.message]) } else emptyList()) }
    var pendingRaw by remember { mutableStateOf(saved?.json()) }
    var pendingPromptStart by remember { mutableStateOf(false) }
    var requestedGroup by remember { mutableStateOf<Int?>(null) }
    var jumpGeneration by remember { mutableIntStateOf(0) }
    val pending = ReadingAnchor.parse(pendingRaw)
    var expandedPrompts by remember { mutableStateOf(saved?.takeIf { (it.character > 0 || (resumeReading && it.rowKey?.startsWith("text:") == true)) && conversation.messages[it.message].versions[it.version].role == "user" }?.let { setOf("${it.message}:${it.version}") } ?: emptySet<String>()) }
    var longPrompts by remember { mutableStateOf(emptySet<String>()) }
    var expandedThinking by remember {
        val anchor = saved?.takeIf { resumeReading && conversation.messages[it.message].versions[it.version].parts.getOrNull(it.part)?.thinking == true }
        mutableStateOf(anchor?.let { setOf("${it.message}:${it.version}:${it.part}") }.orEmpty())
    }
    var pendingFooter by remember { mutableStateOf<Int?>(null) }
    var liveAnchor by remember { mutableStateOf(saved ?: ReadingAnchor(0, versions[0] ?: 0)) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchOrigin by remember { mutableStateOf<SearchOrigin?>(null) }
    var hit by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf(false) }
    var contentsAnchor by remember { mutableStateOf<ReadingAnchor?>(null) }
    var bookmarked by remember { mutableStateOf(store.reading.isBookmarked(entry.id)) }
    var notice by remember { mutableStateOf<String?>(null) }
    var pinchSizeNotice by remember { mutableStateOf<Int?>(null) }
    var pinchActive by remember { mutableStateOf(false) }
    LaunchedEffect(pinchActive, pinchSizeNotice) { if (!pinchActive && pinchSizeNotice != null) { delay(1500); pinchSizeNotice = null } }
    val list = rememberLazyListState()
    val views = remember { mutableMapOf<String, WeakReference<TextView>>() }
    val words = entry.words
    val rendered by produceState<Map<Int, RenderedVersion>>(emptyMap(), versions, cache) {
        val previous = value
        value = withContext(Dispatchers.Default) {
            buildMap {
                conversation.messages.indices.forEach { i ->
                    ensureActive()
                    val version = versions.getValue(i)
                    put(i, previous[i]?.takeIf { it.parts.firstOrNull()?.blocks?.firstOrNull()?.version == version }
                        ?: cache.version(i, version))
                }
            }
        }
    }
    val rows = remember(rendered, versions, expanded, collapsePrompts, expandedThinking, expandedPrompts) { readerRows(conversation, versions, rendered, groups, expanded, collapsePrompts, expandedThinking, expandedPrompts) }
    val replyGroups = remember(conversation, versions, groups) {
        conversation.messages.indices.filter { conversation.messages[it].versions[versions.getValue(it)].role == "assistant" }
            .groupBy { groups[it] }
    }
    val thinkingGroups = remember(replyGroups, conversation, versions) {
        replyGroups.filterValues { messages ->
            messages.any { index -> conversation.messages[index].versions[versions.getValue(index)].parts.any {
                it.thinking && it.text.isNotBlank()
            } }
        }.keys
    }
    val replyPreviews = remember(replyGroups, rendered) {
        replyGroups.mapNotNull { (group, messages) ->
                if (messages.any { it !in rendered }) null else {
                    val parts = messages.flatMap { rendered.getValue(it).parts }.filterNot { it.thinking }
                    group to (parts.sumOf { countWords(it.text) } to parts.flatMap { it.headings })
                }
            }.toMap()
    }
    val rowIndexes = remember(rows) { rows.mapIndexed { i, row -> row.key to i }.toMap() }
    val targetRow = remember(rows, pending, layoutKey) {
        pending?.takeUnless { it.layoutKey == layoutKey && it.rowKey in rowIndexes }
            ?.let { rows.getOrNull(rowForAnchor(rows, it))?.key }
    }
    LaunchedEffect(rows, pendingFooter) {
        pendingFooter?.let { message ->
            val index = rows.indexOfFirst { it.kind == "footer" && it.message == message }
            if (index >= 0) list.scrollToItem(index)
            pendingFooter = null
        }
    }
    val currentRows by rememberUpdatedState(rows)
    val progressOffsets by rememberUpdatedState(remember(rows, rendered) { readingOffsets(rows, rendered, conversation.messages.size) })
    var savedProgress by remember { mutableIntStateOf(store.readingProgress(entry.id) ?: 0) }
    val currentPending by rememberUpdatedState(pending)
    val currentRendered by rememberUpdatedState(rendered)
    val currentSearching by rememberUpdatedState(searching)
    val currentLayoutKey by rememberUpdatedState(layoutKey)
    val currentDensity by rememberUpdatedState(density)
    var observedLayoutKey by remember { mutableStateOf(layoutKey) }
    fun excerpt(anchor: ReadingAnchor): String {
        val renderedVersion = currentRendered[anchor.message] ?: return ""
        val part = renderedVersion.parts.getOrNull(anchor.part) ?: return ""
        if (part.blocks.firstOrNull()?.version != anchor.version) return ""
        val offset = anchor.character.coerceIn(0, part.text.length)
        return part.text.subSequence(offset, (offset + 150).coerceAtMost(part.text.length)).toString().trim()
    }
    fun saveResumePosition(anchor: ReadingAnchor) {
        if (currentSearching || currentRendered.isEmpty() || (collapsePrompts && groups.getOrNull(anchor.message) !in expanded)) return
        val (offsets, total) = progressOffsets
        savedProgress = readingPercentage(list, currentRows, offsets, total, conversation.messages.size)
        store.reading.saveResumeAnchor(entry.id, anchor.copy(openGroups = expanded), savedProgress)
        store.reading.record(entry, store.reference(entry), excerpt(anchor))
    }
    fun capture(): ReadingAnchor {
        val row = currentRows.getOrNull(list.firstVisibleItemIndex) ?: return liveAnchor
        if (row.kind == "preview" || row.kind == "promptPreview") return row.anchor
        val block = row.block ?: list.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { item ->
            currentRows.getOrNull(item.index)?.takeIf { it.key == item.key }?.block
        } ?: return row.anchor
        if (row.block == null) return block.anchor
        val view = views[block.key]?.get()
        val layout = view?.layout
        val y = (list.firstVisibleItemScrollOffset - with(currentDensity) { readerBlockTopPadding(joinsReaderBlocks(currentRows.getOrNull(list.firstVisibleItemIndex - 1)?.block, block)).roundToPx() }).coerceAtLeast(0)
        if (layout == null) return liveAnchor.takeIf { it.message == block.message && it.version == block.version && it.part == block.part && it.character in block.start..block.end } ?: block.anchor
        val offset = layout.getLineStart(layout.getLineForVertical(y))
        return block.anchor.copy(character = (block.start + offset).coerceAtMost(block.end))
    }
    fun captureViewport(): ReadingAnchor {
        val row = currentRows.getOrNull(list.firstVisibleItemIndex) ?: return liveAnchor
        return capture().copy(rowKey = row.key, scrollOffset = list.firstVisibleItemScrollOffset, layoutKey = currentLayoutKey)
    }
    fun jump(anchor: ReadingAnchor, promptStart: Boolean = false) {
        if (conversation.messages.isEmpty()) return
        jumpGeneration++
        val m = anchor.message.coerceIn(conversation.messages.indices)
        val v = anchor.version.coerceIn(conversation.messages[m].versions.indices)
        if (!promptStart && conversation.messages[m].versions[v].role == "user") expandedPrompts = expandedPrompts + "$m:$v"
        selectedVersions = selectedVersions.toMutableList().apply { set(m, v) }
        highlightedGroup = groups[m]
        expanded = (expanded + groups[m]).distinct()
        if (conversation.messages[m].versions[v].parts.getOrNull(anchor.part)?.thinking == true) expandedThinking = expandedThinking + "$m:$v:${anchor.part}"
        pendingPromptStart = promptStart
        requestedGroup = groups[m].takeIf { promptStart }
        pendingRaw = anchor.copy(message = m, version = v).json()
        contentsAnchor = null
        if (!searching) keyboard?.hide()
    }
    fun startSearch() {
        searchOrigin = SearchOrigin(currentPending ?: captureViewport(), selectedVersions, expanded, expandedPrompts, expandedThinking)
        searching = true
    }
    fun leaveSearch() {
        searchOrigin?.let { origin ->
            jumpGeneration++
            selectedVersions = origin.versions
            expanded = origin.groups
            expandedPrompts = origin.prompts
            expandedThinking = origin.thinking
            highlightedGroup = groups.getOrNull(origin.anchor.message)
            pendingPromptStart = false
            requestedGroup = null
            pendingRaw = origin.anchor.json()
        }
        searchOrigin = null
        searching = false
        keyboard?.hide()
    }
    fun back() {
        when {
            searching -> leaveSearch()
            collapsePrompts && expanded.isNotEmpty() -> {
                val anchor = captureViewport()
                saveResumePosition(anchor)
                highlightedGroup = groups.getOrNull(anchor.message)
                jumpGeneration++
                pendingPromptStart = false
                requestedGroup = null
                expanded = emptyList()
                pendingRaw = anchor.json()
            }
            else -> { if (currentPending == null) saveResumePosition(captureViewport()); onBack() }
        }
    }
    var handledBack by remember { mutableIntStateOf(backRequest) }
    LaunchedEffect(backRequest) { if (handledBack != backRequest) { handledBack = backRequest; back() } }
    LaunchedEffect(rows, pendingRaw) {
        if (pending != null && rows.isNotEmpty()) {
            if (pendingPromptStart) {
                val index = rows.indexOfFirst { it.kind == "header" && it.message == pending.message && it.version == pending.version }
                if (index >= 0) {
                    list.scrollToItem(index)
                    liveAnchor = pending
                    pendingPromptStart = false
                    pendingRaw = null
                }
                return@LaunchedEffect
            }
            // Restore the group location without automatically opening its prompt/replies.
            if (collapsePrompts && expanded.isEmpty() && groups[pending.message] !in expanded) {
                val index = rows.indexOfFirst { it.kind == "preview" && it.message == groups[pending.message] }
                if (index >= 0) {
                    list.scrollToItem(index)
                    liveAnchor = pending
                    pendingRaw = null
                }
                return@LaunchedEffect
            }
            if (pending.layoutKey == layoutKey && rendered.isNotEmpty()) {
                val index = rows.indexOfFirst { it.key == pending.rowKey }
                if (index >= 0) {
                    snapshotFlow { list.layoutInfo.totalItemsCount }.first { it == rows.size }
                    list.scrollToItem(index, pending.scrollOffset.coerceAtLeast(0))
                    liveAnchor = pending
                    pendingRaw = null
                    return@LaunchedEffect
                }
            }
            val previewIndex = rows.indexOfFirst { it.kind == "preview" && it.message == groups[pending.message] }
            if (previewIndex >= 0) {
                list.scrollToItem(previewIndex)
                liveAnchor = pending
                pendingRaw = null
                return@LaunchedEffect
            }
            val promptPreview = rows.indexOfFirst { it.kind == "promptPreview" && it.message == pending.message && it.version == pending.version }
            if (promptPreview >= 0) {
                list.scrollToItem(promptPreview)
                liveAnchor = rows[promptPreview].anchor
                pendingRaw = null
                return@LaunchedEffect
            }
            val parts = rendered[pending.message]?.parts
            val available = parts?.flatMap { it.blocks }?.firstOrNull()?.version == pending.version
            val closedThinking = conversation.messages.getOrNull(pending.message)?.versions?.getOrNull(pending.version)?.parts?.getOrNull(pending.part)?.thinking == true && "${pending.message}:${pending.version}:${pending.part}" !in expandedThinking
            if (closedThinking) {
                val index = rows.indexOfFirst { it.kind == "thinking" && it.message == pending.message && it.version == pending.version && it.part == pending.part }
                if (index >= 0) { list.scrollToItem(index); liveAnchor = pending.copy(character = 0); pendingRaw = null }
            } else if (parts != null && parts.isEmpty()) {
                list.scrollToItem(rowForAnchor(rows, pending))
                liveAnchor = pending.copy(part = 0, character = 0)
                pendingRaw = null
            } else if (available) {
                val part = pending.part.coerceIn(0, parts!!.lastIndex)
                val normalized = pending.copy(part = part, character = pending.character.coerceIn(0, (parts[part].text.length - 1).coerceAtLeast(0)))
                if (normalized != pending) pendingRaw = normalized.json()
                else {
                    val index = rowForAnchor(rows, normalized)
                    if (list.layoutInfo.visibleItemsInfo.none { it.key == rows[index].key }) list.scrollToItem(index)
                }
            }
        }
    }
    // Re-layout uses the last semantic position, not a pixel offset from the old font or screen width.
    LaunchedEffect(layoutKey) {
        if (observedLayoutKey != layoutKey && liveAnchor.rowKey != null && pendingRaw == null) {
            val anchor = liveAnchor
            val keepRow = anchor.rowKey?.let { it in rowIndexes && !it.startsWith("text:") } == true
            pendingRaw = if (keepRow) anchor.copy(layoutKey = layoutKey, scrollOffset = 0).json()
                else anchor.copy(rowKey = null, layoutKey = null).json()
        }
        observedLayoutKey = layoutKey
    }
    LaunchedEffect(list, entry.id) {
        snapshotFlow {
            val index = list.firstVisibleItemIndex
            val key = currentRows.getOrNull(index)?.key
            val measuredKey = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key
            if (currentSearching || observedLayoutKey != currentLayoutKey || list.isScrollInProgress || currentPending != null || key == null || key != measuredKey) null
            else Triple(key, list.firstVisibleItemScrollOffset, currentLayoutKey)
        }
            .filterNotNull().collect {
                val anchor = captureViewport()
                liveAnchor = anchor
                if (!currentSearching) {
                    saveResumePosition(anchor)
                    store.reading.saveAnchor(entry.id, anchor)
                }
            }
    }
    DisposableEffect(entry.id) { onDispose {
        val anchor = liveAnchor
        if (!currentSearching) store.reading.saveAnchor(entry.id, anchor)
    } }
    val searchResult by produceState<Pair<String, List<SearchMatch>>?>(null, query, searching, cache) {
        value = null
        if (searching && query.isNotBlank()) {
            delay(180)
            val visibleVersions = currentRendered
            val normalizedQuery = normalizeReaderQuery(query)
            val baseline = searchOrigin?.versions ?: selectedVersions
            val found = withContext(Dispatchers.Default) {
                val result = mutableListOf<SearchMatch>()
                conversation.messages.forEachIndexed { m, message ->
                    ensureActive()
                    val v = baseline[m]
                    val visible = visibleVersions[m]?.takeIf { it.parts.firstOrNull()?.blocks?.firstOrNull()?.version == v }
                    cache.searchParts(m, v, visible).forEachIndexed { p, text ->
                        if (message.versions[v].parts.getOrNull(p)?.thinking == true) return@forEachIndexed
                        text.ranges(normalizedQuery).forEach { result += SearchMatch(m, v, p, it.first, it.last + 1) }
                    }
                }
                result
            }
            value = query to found
        }
    }
    val currentSearchResult = searchResult?.takeIf { searching && it.first == query }
    val matches = currentSearchResult?.second.orEmpty()
    fun goHit(index: Int) {
        if (index !in matches.indices) return
        hit = index
        val match = matches[hit]
        jump(ReadingAnchor(match.message, match.version, match.part, match.start))
    }
    LaunchedEffect(matches) {
        hit = 0
        if (searching && matches.isNotEmpty()) {
            val start = searchOrigin?.anchor
            val nearest = start?.let { anchor ->
                matches.indexOfFirst { it.message > anchor.message ||
                    (it.message == anchor.message && (it.part > anchor.part ||
                        (it.part == anchor.part && it.start >= anchor.character))) }
            } ?: 0
            goHit(if (nearest >= 0) nearest else matches.lastIndex)
        }
    }
    val activeMatch = if (searching) matches.getOrNull(hit) else null
    val matchesByPart = remember(matches, searching) {
        if (searching) matches.groupBy { Triple(it.message, it.version, it.part) } else emptyMap()
    }
    val outline = remember(rendered, versions) { buildList {
        var prompt = 0
        conversation.messages.forEachIndexed { i, message ->
            val v = versions.getValue(i)
            val version = message.versions[v]
            when (version.role) {
                "user" -> {
                    prompt++
                    val excerpt = version.parts.joinToString(" ") { it.text }.trim().take(130)
                    add(OutlineEntry(listOf("Prompt $prompt", excerpt).filter(String::isNotBlank).joinToString(" · "),
                        0, ReadingAnchor(i, v), true))
                }
                "assistant" -> rendered[i]?.parts?.forEach { part ->
                    if (!part.thinking) addAll(part.headings.filter { it.anchor.version == v })
                }
            }
        }
    } }
    val visibleRow = rows.getOrNull(list.firstVisibleItemIndex)
    val position = visibleRow?.let { row ->
        if (liveAnchor.rowKey == row.key) liveAnchor else row.anchor
    } ?: liveAnchor
    val promptGroups = remember(groups, conversation, versions) {
        conversation.messages.indices.filter { conversation.messages[it].versions[versions.getValue(it)].role == "user" }.map { groups[it] }.distinct()
    }
    val currentGroup = pending?.takeIf { pendingPromptStart }?.message?.let(groups::getOrNull)
        ?: requestedGroup?.takeIf { group ->
            !list.canScrollForward && list.layoutInfo.visibleItemsInfo.any { rows.getOrNull(it.index)?.message == group }
        }
        ?: groups.getOrNull(position.message)
    val promptNumber = promptGroups.indexOf(currentGroup).takeIf { it >= 0 }?.plus(1)
    val readingWidth = with(density) {
        (fontSize.sp.toDp() * if (style.font == "Monospaced") 44f else 39f).coerceIn(540.dp, 880.dp)
    }
    val readingColumn = Modifier.widthIn(max = readingWidth).fillMaxWidth()
    val controlsColumn = Modifier.widthIn(max = readingWidth + 16.dp).fillMaxWidth().padding(horizontal = 12.dp)
    val availableWidth = with(density) { viewportWidth.toDp() }
    val controlsOverhang = (minOf(availableWidth, readingWidth + 16.dp) - minOf(availableWidth, readingWidth)) / 2
    val upButtonEndPadding = 12.dp - controlsOverhang
    val currentFontSize by rememberUpdatedState(fontSize)
    val currentFontSizeChange by rememberUpdatedState(onFontSizeChange)
    val pinchModifier = Modifier.pointerInput(entry.id) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var factor = 1f
            var pinching = false
            val initialSize = currentFontSize
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    factor *= event.calculateZoom()
                    if (abs(factor - 1f) >= .04f) pinching = true
                    if (pinching) {
                        pinchActive = true
                        pinchSizeNotice = (initialSize * factor).roundToInt().coerceIn(14, 26)
                        event.changes.forEach { it.consume() }
                    }
                }
            } while (event.changes.any { it.pressed })
            if (pinching) {
                val next = (initialSize * factor).roundToInt().coerceIn(14, 26)
                if (next.toFloat() != currentFontSize) {
                    liveAnchor = currentPending ?: captureViewport()
                    currentFontSizeChange(next.toFloat())
                }
                pinchSizeNotice = next
                pinchActive = false
            }
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        ReaderToolbar(searching, query, { query = it }, { startSearch() }, { leaveSearch() }, onPreferences, onBack = { back() },
            backActionLabel = if (collapsePrompts && expanded.isNotEmpty()) "Back to prompts" else "Back to library", extraActions = {
            IconButton(onClick = { contentsAnchor = currentPending ?: captureViewport() }) { Icon(painterResource(R.drawable.ic_contents), "Contents") }
            BookmarkButton(bookmarked, { bookmarked = !bookmarked; store.reading.setBookmarked(entry.id, bookmarked) })
        })
        if (searching && query.isNotBlank()) {
            SearchResultsBar(hit.coerceAtMost((matches.size - 1).coerceAtLeast(0)),
                matches.size, currentSearchResult != null, { goHit(hit - 1) }, { goHit(hit + 1) })
        }
        Surface(
            modifier = controlsColumn.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = ReaderCardShape
        ) {
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Open conversation info") { info = true }
                .padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(conversation.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = Typography().titleLarge, color = readerLinkColor())
                val promptOpen = !collapsePrompts || currentGroup in expanded
                if (promptOpen && promptNumber != null) {
                    Text("Prompt $promptNumber of ${promptGroups.size}", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!promptOpen || promptNumber == null) {
                    val counts = remember(conversation, versions) { conversation.messageCounts(versions) }
                    val numberFormat = remember { java.text.NumberFormat.getIntegerInstance() }
                    val (count, unit) = when {
                        counts.prompts > 0 -> counts.prompts to if (counts.prompts == 1) "prompt" else "prompts"
                        counts.replies > 0 -> counts.replies to if (counts.replies == 1) "reply" else "replies"
                        else -> counts.total to if (counts.total == 1) "message" else "messages"
                    }
                    Text("${numberFormat.format(count)} $unit · ${numberFormat.format(words)} words",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (rows.isEmpty() && conversation.messages.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(readingColumn.weight(1f).then(pinchModifier)) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = style.margin.dp, vertical = 4.dp)) {
                itemsIndexed(rows, key = { _, row -> row.key }, contentType = { _, row -> if (row.key.startsWith("preview:")) "promptGroup" else row.kind }) { index, row ->
                    val message = conversation.messages[row.message]
                    val version = message.versions[row.version]
                    val collapseGroup: (() -> Unit)? = if (collapsePrompts && version.role == "user" && groups[row.message] in expanded) {
                        {
                            val group = groups[row.message]
                            saveResumePosition(captureViewport())
                            highlightedGroup = group
                            expanded = expanded - group
                            pendingRaw = null
                            scope.launch {
                                val position = snapshotFlow { currentRows.indexOfFirst { it.kind == "preview" && it.message == group } }.first { it >= 0 }
                                list.scrollToItem(position)
                            }
                        }
                    } else null
                    if (collapsePrompts && row.message == groups[row.message] && row.kind == "preview") {
                        val highlighted = row.message == highlightedGroup
                        Card(shape = ReaderCardShape, onClick = {
                            highlightedGroup = groups[row.message]
                            expanded = (expanded + groups[row.message]).distinct()
                        },
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = .8f)),
                            colors = CardDefaults.cardColors(
                                containerColor = when {
                                    highlighted -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceContainer
                                },
                                contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).semantics {
                                stateDescription = if (highlighted) "Collapsed, last opened" else "Collapsed"
                                onClick(label = "Expand prompt and replies", action = null)
                            }) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        PromptPreviewText(version, style, fontSize)
                                        replyPreviews[row.message]?.let { (words, headings) ->
                                            Row(Modifier.fillMaxWidth().padding(top = 4.dp),
                                                horizontalArrangement = Arrangement.End,
                                                verticalAlignment = Alignment.CenterVertically) {
                                                if (row.message in thinkingGroups) {
                                                    Icon(painterResource(R.drawable.ic_brain), "Thinking available",
                                                        Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                }
                                                Text("${java.text.NumberFormat.getIntegerInstance().format(words)} words",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = androidx.compose.material3.LocalContentColor.current.copy(alpha = .75f))
                                            }
                                            if (headings.isNotEmpty()) Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                headings.forEach { heading ->
                                                    Text(heading.label, Modifier.padding(start = (10 + (heading.level - 1).coerceIn(0, 5) * 12).dp),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontWeight = if (heading.level == 1) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal)
                                                }
                                            }
                                        }
                                    }
                                ExpansionChevron(false, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    when (row.kind) {
                        "header" -> Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
                            if (version.role != "user" || message.versions.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                                if (version.role != "user") {
                                    val modelName = version.parts.mapNotNull { it.model }.distinct().joinToString(" · ")
                                    Text(
                                        modelName.ifBlank { version.role },
                                        modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else Spacer(Modifier.weight(1f))
                                if (message.versions.size > 1) {
                                    NavigationArrowButton(false, "Previous message version", row.version > 0, { selectedVersions = selectedVersions.toMutableList().apply { set(row.message, row.version - 1) }; store.preferences.edit().putInt("version_${entry.id}_${row.message}", row.version - 1).apply() })
                                    Text("${row.version + 1}/${message.versions.size}", Modifier.semantics { contentDescription = "Version ${row.version + 1} of ${message.versions.size}" }, style = MaterialTheme.typography.labelSmall)
                                    NavigationArrowButton(true, "Next message version", row.version < message.versions.lastIndex, { selectedVersions = selectedVersions.toMutableList().apply { set(row.message, row.version + 1) }; store.preferences.edit().putInt("version_${entry.id}_${row.message}", row.version + 1).apply() })
                                }
                            }
                        }
                        "thinking" -> Unit
                        "thinkingEnd" -> TextButton(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                            modifier = Modifier.semantics { contentDescription = "Close thinking section" }, onClick = {
                            expandedThinking = expandedThinking - "${row.message}:${row.version}:${row.part}"
                            pendingRaw = null
                            val owner = groups[row.message]
                            pendingFooter = if (conversation.messages[owner].versions[versions.getValue(owner)].role == "user") owner else row.message
                        }) { ExpansionLabel("Collapse thinking", true, MaterialTheme.typography.labelSmall) }
                        "promptPreview" -> {
                            val promptKey = "${row.message}:${row.version}"
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).then(
                                    if (collapseGroup != null) Modifier.clickable(onClickLabel = "Collapse prompt and replies", onClick = collapseGroup)
                                    else Modifier
                                ),
                                shape = ReaderCardShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PromptPreviewText(version, style, fontSize, Modifier.weight(1f)) { layout ->
                                        longPrompts = if (layout.hasVisualOverflow) longPrompts + promptKey else longPrompts - promptKey
                                    }
                                    if (collapseGroup != null) {
                                        ExpansionChevron(true, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                                    } else Spacer(Modifier.width(22.dp))
                                }
                            }
                        }
                        "text" -> row.block?.let { block ->
                            val partMatches = matchesByPart[Triple(block.message, block.version, block.part)].orEmpty()
                            val target = pending?.takeIf { anchor ->
                                row.key == targetRow && anchor.message == block.message && anchor.version == block.version
                            }
                            val prompt = version.role == "user"
                            val joinsPrevious = joinsReaderBlocks(rows.getOrNull(index - 1)?.block, block)
                            val joinsNext = joinsReaderBlocks(block, rows.getOrNull(index + 1)?.block)
                            ReadingTextBlock(block, displayRenderer, fontSize, style, partMatches, activeMatch, prompt,
                                joinsPrevious = joinsPrevious, joinsNext = joinsNext, highlighted = row.message == highlightedGroup,
                                target = target, onCollapse = collapseGroup, onView = { view, anchor ->
                                views[block.key] = WeakReference(view)
                                if (anchor != null && currentPending == anchor && currentLayoutKey == layoutKey) {
                                    val layout = view.layout
                                    if (layout != null) {
                                        val offset = (anchor.character - block.start).coerceIn(0, block.text.length)
                                        val line = layout.getLineForOffset(offset)
                                        val y = layout.getLineTop(line) + with(density) { readerBlockTopPadding(joinsPrevious).roundToPx() }
                                        val centerMatch = activeMatch?.let {
                                            it.message == anchor.message && it.version == anchor.version && it.part == anchor.part && it.start == anchor.character
                                        } == true
                                        val generation = jumpGeneration
                                        scope.launch {
                                            if (generation == jumpGeneration && currentPending == anchor && currentLayoutKey == layoutKey) {
                                                val index = currentRows.indexOfFirst { it.key == row.key }
                                                if (index >= 0) {
                                                    val scrollOffset = if (centerMatch) {
                                                        y + (layout.getLineBottom(line) - layout.getLineTop(line)) / 2 - list.layoutInfo.viewportSize.height / 2
                                                    } else y.coerceAtLeast(0)
                                                    list.scrollToItem(index, scrollOffset)
                                                    if (generation == jumpGeneration && currentPending == anchor && currentLayoutKey == layoutKey) {
                                                        liveAnchor = anchor
                                                        pendingRaw = null
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            })
                            DisposableEffect(block.key) { onDispose { views.remove(block.key) } }
                        }
                        "footer" -> Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
                            val statistics = version.parts.mapNotNull { it.stats }
                            val copyBesideStats = version.role != "user" && statistics.isNotEmpty()
                            val copyAction: @Composable RowScope.() -> Unit = {
                                IconButton(enabled = version.parts.any { !it.thinking && it.text.isNotBlank() }, onClick = { clipboard.setText(AnnotatedString(version.parts.filter { !it.thinking }.joinToString("\n\n") { it.text })) }) {
                                    Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_copy), if (version.role == "user") "Copy prompt" else "Copy reply", modifier = Modifier.size(18.dp))
                                }
                            }
                            rendered[row.message]?.parts?.filterIndexed { p, part -> !part.thinking || "${row.message}:${row.version}:$p" in expandedThinking }?.flatMap { it.code }?.forEachIndexed { index, code ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Code ${index + 1}", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                                    IconButton(onClick = { clipboard.setText(AnnotatedString(code)) }) {
                                        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_copy), "Copy code ${index + 1}", Modifier.size(18.dp))
                                    }
                                }
                            }
                            val promptKey = "${row.message}:${row.version}"
                            val expandablePrompt = version.role == "user" && promptKey in longPrompts
                            val targets = thinkingTargets(conversation, versions, groups, row.message)
                            Column(Modifier.fillMaxWidth()) {
                                if (!copyBesideStats) Row(
                                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (expandablePrompt) TextButton(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClick = {
                                        val opening = promptKey !in expandedPrompts
                                        expandedPrompts = if (opening) expandedPrompts + promptKey else expandedPrompts - promptKey
                                        pendingRaw = ReadingAnchor(row.message, row.version).json()
                                    }, modifier = Modifier.semantics {
                                        val open = promptKey in expandedPrompts
                                        contentDescription = if (open) "Collapse prompt" else "Expand prompt"
                                        stateDescription = if (open) "Expanded" else "Collapsed"
                                    }) {
                                        val open = promptKey in expandedPrompts
                                        ExpansionLabel(if (open) "Collapse prompt" else "Expand prompt", open, MaterialTheme.typography.labelSmall)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    copyAction()
                                }
                                if (targets.isNotEmpty()) {
                                        val keys = targets.map { "${it.message}:${it.version}:${it.part}" }.toSet()
                                        val open = keys.any { it in expandedThinking }
                                        TextButton(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClick = {
                                            expandedThinking = if (open) expandedThinking - keys else expandedThinking + keys
                                            pendingRaw = null
                                        }, modifier = Modifier.semantics {
                                            contentDescription = if (open) "Hide thinking" else "Show thinking"
                                            stateDescription = if (open) "Expanded" else "Collapsed"
                                        }) {
                                            ExpansionLabel(if (open) "Collapse thinking" else "Expand thinking", open, MaterialTheme.typography.labelSmall)
                                        }
                                }
                            }
                            statistics.forEachIndexed { index, stats ->
                                Stats(stats, if (copyBesideStats && index == 0) copyAction else null)
                            }
                        }
                    }
                }
                if (conversation.messages.isEmpty()) item { Text("This conversation has no messages yet.") }
            }
            LazyScrollSlider(list, listOf(rows.map { it.key }, fontSize, style.lineSpacing, style.font, style.margin, viewportWidth))
            pinchSizeNotice?.let { size ->
                Surface(modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp), shape = ReaderCardShape, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Text size: $size sp", color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.labelMedium)
                        Text("Reading preview", color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = size.sp, fontFamily = readerFontFamily(style.font))
                    }
                }
            }
            if (!searching && currentGroup in promptGroups && (!collapsePrompts || currentGroup in expanded) &&
                list.layoutInfo.visibleItemsInfo.none { item ->
                    rows.getOrNull(item.index)?.let { it.message == currentGroup && it.kind == "header" && item.offset >= 0 } == true
                }) {
                SmallFloatingActionButton(onClick = {
                    currentGroup?.let { jump(ReadingAnchor(it, versions.getValue(it)), promptStart = true) }
                }, modifier = Modifier.align(Alignment.BottomEnd).padding(end = upButtonEndPadding, bottom = 16.dp)) {
                    Icon(painterResource(R.drawable.ic_up), contentDescription = "Go to start of current prompt")
                }
            }
        }
        val readingMode = !searching && (!collapsePrompts || currentGroup in expanded)
        val progress by remember(list, rows, progressOffsets, readingMode) { derivedStateOf {
            val (offsets, total) = progressOffsets
            if (readingMode && pendingRaw == null) readingPercentage(list, rows, offsets, total, conversation.messages.size) else savedProgress
        } }
        if (readingMode) ReaderBlockNavigation(progress, promptGroups, currentGroup, controlsColumn,
            onSeek = { percent ->
                readingAnchorAtPercentage(percent, rendered, versions, conversation.messages.size)?.let { jump(it) }
            }, onNavigate = { forward ->
                val from = (if (pendingPromptStart) ReadingAnchor.parse(pendingRaw)?.message else null) ?: currentGroup ?: -1
                val target = if (forward) promptGroups.firstOrNull { it > from } else promptGroups.lastOrNull { it < from }
                target?.let { jump(ReadingAnchor(it, versions.getValue(it)), promptStart = true) }
            })

    }
    if (info) ConversationInfoDialog(entry, versions) { info = false }
    contentsAnchor?.let { anchor -> ReaderContents(outline, anchor, { contentsAnchor = null }) { item -> jump(item.anchor, promptStart = item.prompt) } }
    notice?.let { AlertDialog(onDismissRequest = { notice = null }, text = { Text(it) }, confirmButton = { TextButton(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClick = { notice = null }) { Text("OK") } }) }
}

private fun joinsReaderBlocks(previous: ReadingBlock?, next: ReadingBlock?): Boolean =
    previous != null && next != null && previous.message == next.message &&
        previous.version == next.version && previous.thinking == next.thinking &&
        (previous.part != next.part || previous.end == next.start)

private fun readerBlockTopPadding(continues: Boolean) = if (continues) 0.dp else ReaderTextTopPadding

@Composable
private fun PromptPreviewText(version: MessageVersion, style: ReaderStyle, fontSize: Float, modifier: Modifier = Modifier,
    onTextLayout: (androidx.compose.ui.text.TextLayoutResult) -> Unit = {}) {
    val text = remember(version) { version.parts.joinToString("\n") { it.text }.ifBlank { "Empty prompt" } }
    Text(text, modifier, maxLines = 2, overflow = TextOverflow.Ellipsis, onTextLayout = onTextLayout,
        fontFamily = readerFontFamily(style.font), fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
        style = readerPreviewTypography(fontSize))
}

@Composable
private fun ReadingTextBlock(block: ReadingBlock, renderer: Markwon, fontSize: Float, style: ReaderStyle, matches: List<SearchMatch>, active: SearchMatch?, prompt: Boolean, joinsPrevious: Boolean, joinsNext: Boolean, highlighted: Boolean, target: ReadingAnchor?, onCollapse: (() -> Unit)? = null, onView: (TextView, ReadingAnchor?) -> Unit) {
    val color = (if (prompt) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface).toArgb()
    val link = readerLinkColor().toArgb()
    val paragraphGap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val text = remember(block, matches, active, paragraphGap) { thinkingParagraphSpacing(block.text, if (block.thinking) paragraphGap else 0).apply {
        val index = matches.binarySearchBy(block.start + 1) { it.end }
        val first = if (index >= 0) index else -index - 1
        for (i in first until matches.size) {
            val match = matches[i]
            if (match.start >= block.end) break
            val range = match.rangeIn(block.start, block.end) ?: continue
            setSpan(BackgroundColorSpan(if (active == match) 0xFFFFB74D.toInt() else 0xFFFFE082.toInt()), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(0xFF171A17.toInt()), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    } }
    val callback by rememberUpdatedState(onView)
    val cardColor = when {
        prompt && highlighted -> androidx.compose.ui.graphics.lerp(
            MaterialTheme.colorScheme.primaryContainer, androidx.compose.ui.graphics.Color.White, .18f
        )
        prompt -> MaterialTheme.colorScheme.primaryContainer
        block.thinking -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val topRadius = if (readerBlockTopPadding(joinsPrevious) == 0.dp) 0.dp else ReaderCornerRadius
    val bottomRadius = if (joinsNext) 0.dp else ReaderCornerRadius
    val shape = RoundedCornerShape(topStart = topRadius, topEnd = topRadius, bottomStart = bottomRadius, bottomEnd = bottomRadius)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = if (joinsNext) 0.dp else 6.dp).then(
            if (onCollapse != null) Modifier.clickable(onClickLabel = "Collapse prompt and replies", onClick = onCollapse)
            else Modifier
        ),
        border = if (prompt && highlighted && !joinsNext && !joinsPrevious) {
            androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else null,
        color = cardColor,
        shape = shape
    ) {
        AndroidView(factory = { BlockTextView(it).apply { setPadding(0, 0, 0, 0) } }, update = { view ->
            view.setTextIsSelectable(onCollapse == null)
            view.setOnClickListener(if (onCollapse != null) android.view.View.OnClickListener { onCollapse() } else null)
            if (view.currentTextColor != color) view.setTextColor(color)
            if (view.linkTextColors.defaultColor != link) view.setLinkTextColor(link)
            if (view.tag !== text) { renderer.setParsedMarkdown(view, text); view.tag = text }
            val textSize = when {
                block.thinking -> fontSize * 0.75f
                prompt -> fontSize * 0.85f
                else -> fontSize
            }
            applyReaderTypography(view, textSize, style, italic = prompt || block.thinking)
            view.doOnLayout {
                if (view.isAttachedToWindow) callback(view, target)
            }
        }, modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = readerBlockTopPadding(joinsPrevious), bottom = if (joinsNext) 0.dp else 8.dp))
    }
}

private class BlockTextView(context: android.content.Context) : TextView(context)

@Composable
private fun ReaderBlockNavigation(progress: Int, prompts: List<Int>, currentGroup: Int?, controlsColumn: Modifier, onSeek: (Int) -> Unit, onNavigate: (Boolean) -> Unit) {
    val current = currentGroup ?: -1
    val previous = prompts.lastOrNull { it < current }
    val next = prompts.firstOrNull { it > current }
    BottomNavigationSurface {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(controlsColumn.fillMaxHeight()) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavigationArrowButton(false, "Previous prompt", previous != null) {
                        onNavigate(false)
                    }
                    ReadingProgress(progress, onSeek, Modifier.weight(1f))
                    NavigationArrowButton(true, "Next prompt", next != null) {
                        onNavigate(true)
                    }
                }
            }
        }
    }
}
