package cz.jan.conversationreader

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal val LibraryViews = listOf("Folders", "All files", "Models", "Imported", "Recent", "Bookmarked")

@Composable
fun ReaderToolbar(searching: Boolean, query: String, onQuery: (String) -> Unit, onSearch: () -> Unit, onCloseSearch: () -> Unit, onPreferences: () -> Unit, title: String? = null, subtitle: String? = null, onBack: (() -> Unit)? = null, extraActions: @Composable RowScope.() -> Unit = {}, currentView: String? = null, onMenuView: ((String) -> Unit)? = null, searchHint: String = "Search", backActionLabel: String = "Back") {
    var menuOpen by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val searchButton = remember { FocusRequester() }
    var returnToSearchButton by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val inputMode = LocalInputModeManager.current
    fun exitSearch() {
        returnToSearchButton = true
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        onCloseSearch()
    }
    LaunchedEffect(searching) {
        if (searching) {
            focus.requestFocus()
            keyboard?.show()
        } else if (returnToSearchButton) {
            searchButton.requestFocus()
            returnToSearchButton = false
        }
    }
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp)
            .onPreviewKeyEvent { event ->
                if (searching && event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                    inputMode.requestInputMode(InputMode.Keyboard)
                    exitSearch()
                    true
                } else false
            }, verticalAlignment = Alignment.CenterVertically) {
            if (searching) {
                IconButton(onClick = ::exitSearch) { Icon(painterResource(R.drawable.ic_back), "Exit search") }
                BasicTextField(query, onQuery, singleLine = true, textStyle = MaterialTheme.typography.titleLarge.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = searchHint }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }), decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { if (query.isEmpty()) Text(searchHint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); inner() }
                })
                if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(painterResource(R.drawable.ic_close), "Clear search") }
            } else {
                if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.semantics {
                    onClick(label = backActionLabel, action = null)
                }) { Icon(painterResource(R.drawable.ic_back), "Back") }
                else Box(Modifier.padding(end = 8.dp)) {
                    if (onMenuView != null) {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(painterResource(R.drawable.ic_reader), "Open navigation menu", tint = androidx.compose.ui.graphics.Color.Unspecified, modifier = Modifier.size(36.dp))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            LibraryViews.forEach { view ->
                                DropdownMenuItem(text = { Text(view) }, leadingIcon = { Text(if (view == currentView) "✓" else "", Modifier.width(24.dp)) }, modifier = Modifier.semantics { selected = view == currentView }, onClick = { menuOpen = false; onMenuView(view) })
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(painterResource(R.drawable.ic_settings), null) }, onClick = { menuOpen = false; onPreferences() })
                            HorizontalDivider()
                            Text("Version ${BuildConfig.VERSION_NAME}", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else Icon(painterResource(R.drawable.ic_reader), "LM Conversation Reader", tint = androidx.compose.ui.graphics.Color.Unspecified, modifier = Modifier.size(36.dp))
                }
                Column(Modifier.weight(1f)) {
                    ToolbarTitle(title, subtitle)
                }
                IconButton(onClick = onSearch, modifier = Modifier.focusRequester(searchButton)) { Icon(painterResource(R.drawable.ic_search), "Search") }
                extraActions()
            }
            if (!searching) IconButton(onClick = onPreferences, modifier = if (title == null) Modifier.semantics { contentDescription = "Reading preferences" } else Modifier) {
                if (title != null) Icon(painterResource(R.drawable.ic_settings), "Settings") else Text("Aa", style = Typography().titleMedium)
            }
        }
    }
}

@Composable
private fun ToolbarTitle(title: String?, subtitle: String?) {
    if (title != null) Text(title, Modifier.semantics { heading() }, style = Typography().titleLarge,
        color = MaterialTheme.colorScheme.onSurface, softWrap = true)
    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun InfoRow(label: String, value: String) {
    val typography = MaterialTheme.typography.bodySmall
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(2f), style = typography, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = typography,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
internal fun ExpansionChevron(expanded: Boolean, modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color = LocalContentColor.current) {
    Icon(painterResource(if (expanded) R.drawable.ic_collapse else R.drawable.ic_expand), null, modifier, tint)
}

@Composable
internal fun ExpansionLabel(label: String, expanded: Boolean, style: androidx.compose.ui.text.TextStyle) {
    Text(label, style = style)
    Spacer(Modifier.width(4.dp))
    ExpansionChevron(expanded, Modifier.size(20.dp))
}

@Composable
internal fun DirectionalArrow(
    forward: Boolean, modifier: Modifier = Modifier, label: String? = null,
    tint: androidx.compose.ui.graphics.Color = LocalContentColor.current
) {
    Icon(painterResource(if (forward) R.drawable.ic_forward else R.drawable.ic_back), label, modifier, tint)
}

@Composable
internal fun NavigationArrowButton(forward: Boolean, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    NavigationActionButton(label, enabled, onClick) {
        DirectionalArrow(forward, Modifier.size(24.dp))
    }
}

@Composable
internal fun NavigationActionButton(label: String, enabled: Boolean = true, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        FilledIconButton(
            modifier = Modifier.size(40.dp).semantics { contentDescription = label },
            enabled = enabled,
            onClick = onClick,
            shape = FloatingActionButtonDefaults.smallShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer
            )
        ) {
            icon()
        }
    }
}

@Composable
internal fun DirectionalLabel(label: String, forward: Boolean, style: androidx.compose.ui.text.TextStyle, maxLines: Int = Int.MAX_VALUE) {
    if (!forward) {
        DirectionalArrow(false, Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
    }
    Text(label, maxLines = maxLines, style = style)
    if (forward) {
        Spacer(Modifier.width(4.dp))
        DirectionalArrow(true, Modifier.size(16.dp))
    }
}

@Composable
fun SearchResultsBar(current: Int, total: Int, complete: Boolean, onPrevious: () -> Unit, onNext: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val status = when {
            !complete -> "Searching…"
            total == 0 -> "No matches"
            else -> "${current + 1} of $total"
        }
        Text(status, Modifier.weight(1f).padding(vertical = 8.dp).semantics {
            if (complete) liveRegion = LiveRegionMode.Polite
            if (total > 0) contentDescription = "Match ${current + 1} of $total"
        }, style = MaterialTheme.typography.labelSmall)
        if (total > 1) {
            NavigationArrowButton(false, "Previous result", current > 0, onPrevious)
            NavigationArrowButton(true, "Next result", current < total - 1, onNext)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreferencesScreen(main: Boolean, folder: String?, fontSize: Float, theme: String, collapse: Boolean, onClose: () -> Unit, onFolder: () -> Unit, onFont: (Float) -> Unit, onTheme: (String) -> Unit, onCollapse: (Boolean) -> Unit, style: ReaderStyle = ReaderStyle(), onStyle: (ReaderStyle) -> Unit = {}) {
    val context = LocalContext.current
    if (main) {
        ReaderDetailScreen("Settings", onClose, compact = true) {
            Text("Linked folder", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClick = onFolder, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (folder == null) Text("Link a folder", style = MaterialTheme.typography.labelLarge)
                    else Column(Modifier.fillMaxWidth()) {
                        Text(Uri.decode(folder).substringAfterLast(":"), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("Change folder", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Collapse by prompts", style = MaterialTheme.typography.titleMedium)
                    Text("Show prompt previews when opening a conversation", style = MaterialTheme.typography.bodySmall)
                }
                Switch(collapse, onCollapse, modifier = Modifier.semantics { contentDescription = "Collapse by prompts" })
            }
            Spacer(Modifier.height(8.dp))
            TextSizeControls(fontSize, onFont)
            Spacer(Modifier.height(8.dp))
            Text("Theme", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Light", "Dark", "System").forEach { choice -> ThemeChoice(choice, theme, onTheme, Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
            Text("About", style = MaterialTheme.typography.titleMedium)
            TextButton(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/jen9czech/lm-studio-conversation-reader"))) },
                contentPadding = PaddingValues(horizontal = 0.dp), modifier = Modifier.semantics { onClick(label = "Open GitHub project", action = null) }) {
                Text("Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) · ${BuildConfig.UPDATED_DATE} ↗", style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { UpdateCheckButton() }
        }
        return
    }
    val controls: @Composable ColumnScope.() -> Unit = {
        TextSizeControls(fontSize, onFont)
        Text("You can also pinch to change text size while reading.", modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.bodySmall,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
        DetailSection("Font", compact = true, largerHeading = true) {
            FontChoices(style, onStyle)
        }
        DetailSection("Theme", compact = true, largerHeading = true) {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Light", "Dark", "System").forEach { choice -> ThemeChoice(choice, theme, onTheme, Modifier.weight(1f)) }
            }
        }

    }
    ControlsSheet("Reading preferences", onClose, allowPartial = true, content = controls)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextSizeControls(fontSize: Float, onFont: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Text size", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
            Text("${fontSize.toInt()} sp", Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelLarge)
        }
    }
    Slider(
        value = fontSize, onValueChange = onFont, valueRange = 14f..26f, steps = 11,
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "Text size"
            stateDescription = "${fontSize.toInt()} sp"
        },
        thumb = { SlimSliderThumb() },
        track = { state -> SlimSliderTrack((state.value - 14f) / 12f) }
    )
}

@Composable
private fun FontChoices(style: ReaderStyle, onStyle: (ReaderStyle) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Sans-serif", "Serif", "Monospaced").forEach { font ->
            val selected = style.font == font
            Surface(modifier = Modifier.weight(1f).heightIn(min = 64.dp).selectable(selected, role = Role.RadioButton) { onStyle(style.copy(font = font)) },
                shape = MaterialTheme.shapes.medium, color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                Box(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    val label = when (font) { "Sans-serif" -> "Sans-\nserif"; "Serif" -> "Liberation\nSerif"; else -> "Courier\nPrime" }
                    Text(label, fontFamily = readerFontFamily(font), style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ControlsSheet(title: String, onClose: () -> Unit, allowPartial: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val height = with(density) { window.height.toDp() }
    val expanded = !allowPartial || height < 600.dp || window.width > window.height || density.fontScale >= 1.5f
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = expanded)) {
        Column(Modifier.fillMaxWidth().heightIn(max = height * .82f).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = Typography().titleLarge)
            }
            val scroll = rememberScrollState()
            Box(Modifier.weight(1f, fill = false)) {
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(if (allowPartial) 6.dp else 12.dp), content = content)
                PlainScrollSlider(scroll)
            }
        }
    }
}

@Composable
internal fun ReaderDetailScreen(title: String, onClose: () -> Unit, compact: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_back), "Back") }
                    Text(title, style = Typography().titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                }
                val scroll = rememberScrollState()
                Box(Modifier.weight(1f)) {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(if (compact) 16.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 20.dp), content = content)
                    PlainScrollSlider(scroll)
                }
            }
        }
    }
}

@Composable
internal fun DetailSection(title: String, compact: Boolean = false, largerHeading: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp)) {
        Text(title, Modifier.padding(start = 4.dp).semantics { heading() }, style = if (largerHeading) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(if (compact) 12.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp), content = content)
        }
    }
}

@Composable
private fun ThemeChoice(choice: String, theme: String, onTheme: (String) -> Unit, modifier: Modifier) {
    val selected = choice == theme
    Surface(modifier = modifier.heightIn(min = 52.dp).selectable(selected = selected, role = Role.RadioButton, onClick = { onTheme(choice) }), shape = MaterialTheme.shapes.large,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
        Box(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            if (choice == "System") Text("System", style = MaterialTheme.typography.labelMedium)
            else Icon(painterResource(if (choice == "Light") R.drawable.ic_sun else R.drawable.ic_moon), "$choice theme", Modifier.size(25.dp))
        }
    }
}
