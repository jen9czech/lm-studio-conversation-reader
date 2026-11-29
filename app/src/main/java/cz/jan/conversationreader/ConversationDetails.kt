package cz.jan.conversationreader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

@Composable
internal fun ConversationInfoDialog(entry: LibraryEntry, versions: Map<Int, Int>, onDismiss: () -> Unit) {
    val conversation = entry.conversation
    val words = entry.words
    val context = LocalContext.current
    var browserError by remember { mutableStateOf<String?>(null) }
    val numberFormat = remember { java.text.NumberFormat.getIntegerInstance() }
    ReaderDetailScreen("Conversation info", onDismiss, compact = true) {
        Text(conversation.title, style = MaterialTheme.typography.headlineSmall)
        DetailSection("Overview", compact = true) {
            InfoRow("Created", date(conversation.createdAt))
            val counts = remember(conversation, versions) { conversation.messageCounts(versions) }
            InfoRow("Prompts", numberFormat.format(counts.prompts))
            InfoRow("Replies", numberFormat.format(counts.replies))
            InfoRow("Total messages", numberFormat.format(counts.total))
            InfoRow("Words", numberFormat.format(words))
            val tokenCount = conversation.savedTokenCount ?: conversation.selectedGeneratedTokens(versions)
            InfoRow("Tokens", tokenCount?.let { numberFormat.format(it) } ?: "Not recorded")
            if (tokenCount != null) Text(if (conversation.savedTokenCount != null) "Token count saved by LM Studio" else "Generated tokens in selected replies", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        DetailSection("File", compact = true) {
            val uriForText = entry.textUri ?: entry.sourceUri
            Text(entry.fileName.ifBlank { "Filename unavailable" }, modifier = Modifier.padding(vertical = 4.dp).then(if (uriForText != null) Modifier.clickable {
                browserError = try {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uriForText, "text/plain").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    null
                } catch (_: Exception) { "No text reader could open this file. Install a text editor or choose another reader." }
            } else Modifier), color = if (uriForText != null) readerLinkColor() else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge.copy(textDecoration = if (uriForText != null) androidx.compose.ui.text.style.TextDecoration.Underline else null))

            InfoRow("Size", entry.fileSize?.let { android.text.format.Formatter.formatShortFileSize(context, it) } ?: "Not available")

            entry.sourceUri?.let { uri ->
                FilledTonalButton(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClick = {
                    val parent = runCatching {
                        if (android.provider.DocumentsContract.isTreeUri(uri)) {
                            val id = android.provider.DocumentsContract.getDocumentId(uri)
                            android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, id.substringBeforeLast('/', android.provider.DocumentsContract.getTreeDocumentId(uri)))
                        } else null
                    }.getOrNull()
                    browserError = try {
                        check(parent != null)
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(parent, "vnd.android.document/directory").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(intent); null
                    } catch (_: Exception) {
                        try {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(android.content.Intent.CATEGORY_OPENABLE).putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, parent ?: uri))
                            null
                        } catch (_: Exception) { "No compatible file browser is available. Open your Files app and locate ${entry.fileName}." }
                    }
                }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("Show in file browser") }
            }
            browserError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        DetailSection("Models", compact = true) {
            if (conversation.models.isEmpty()) Text("Not recorded", style = MaterialTheme.typography.bodyMedium)
            conversation.models.forEach { model -> ConversationModelAction(model) }
        }
        if (conversation.systemPrompt.isNotBlank()) {
            DetailSection("System prompt", compact = true) {
                SelectionContainer { Text(conversation.systemPrompt, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
internal fun Stats(stats: GenerationStats, trailingAction: (@Composable RowScope.() -> Unit)? = null) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f)) {
                TextButton(
                    onClick = { expanded = !expanded },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(if (expanded) "Hide generation info ↑" else "Generation info ↓", style = MaterialTheme.typography.labelSmall)
                }
            }
            trailingAction?.invoke(this)
        }
        if (expanded) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val decimals = remember { NumberFormat.getNumberInstance().apply {
                minimumFractionDigits = 2
                maximumFractionDigits = 2
            } }
            val integers = remember { NumberFormat.getIntegerInstance() }
            listOf(
                "Generation speed (tok/s)" to stats.speed?.let { decimals.format(it) },
                "Time to first token (s)" to stats.firstToken?.let { decimals.format(it) },
                "Total generation time (s)" to stats.duration?.let { decimals.format(it) },
                "Prompt (tokens)" to stats.prompt?.let { integers.format(it) },
                "Generated (tokens)" to stats.generated?.let { integers.format(it) },
                "Total (tokens)" to stats.total?.let { integers.format(it) }
            ).forEach { (label, value) ->
                InfoRow(label, value ?: "Not recorded")
            }
            val reason = when (stats.stop) {
                "eosFound" -> "EOS token found"
                else -> stats.stop?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() } ?: "Not recorded"
            }
            Text("Stop reason: $reason", Modifier.fillMaxWidth().padding(vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Start)
        }
    }
}
