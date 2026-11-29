package cz.jan.conversationreader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.linkify.LinkifyPlugin

@Composable
internal fun rememberMarkdownRenderer(): Markwon {
    val context = LocalContext.current
    return remember(context) { createMarkdownRenderer(context) }
}

internal fun createMarkdownRenderer(context: android.content.Context): Markwon = Markwon.builder(context).usePlugin(TablePlugin.create(context)).usePlugin(StrikethroughPlugin.create()).usePlugin(LinkifyPlugin.create())
        .usePlugin(object : AbstractMarkwonPlugin() {
            override fun configureSpansFactory(builder: io.noties.markwon.MarkwonSpansFactory.Builder) {
                builder.appendFactory(org.commonmark.node.Heading::class.java) { _, props ->
                    val level = io.noties.markwon.core.CoreProps.HEADING_LEVEL.require(props)
                    if (level == 1) arrayOf(ReadingHeading(level), android.text.style.StyleSpan(android.graphics.Typeface.BOLD))
                    else ReadingHeading(level)
                }
            }

            override fun configureTheme(builder: io.noties.markwon.core.MarkwonTheme.Builder) {
                builder.headingTextSizeMultipliers(floatArrayOf(1f, 1f, 1f, 1f, 1f, 1f))
                    .blockMargin(4)
                    .isLinkUnderlined(true)
            }
            override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                builder.linkResolver { view, link ->
                    val uri = android.net.Uri.parse(link)
                    if (uri.scheme?.lowercase() in listOf("https", "http", "mailto")) runCatching {
                        view.context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
                    }
                }
            }
        }).build()
