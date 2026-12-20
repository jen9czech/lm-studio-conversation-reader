package cz.jan.conversationreader

import android.content.*
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StorageAuditTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var provider: AuditDocumentsProvider
    @Before fun setup() {
        context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().putString("linkedFolder", "content://audit.documents/tree/root").commit()
        File(context.filesDir, "folder-index.json").delete()
        File(context.filesDir, "conversations").listFiles().orEmpty().forEach { it.delete() }
        provider = AuditDocumentsProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = "audit.documents" })
        ShadowContentResolver.registerProviderInternal("audit.documents", provider)
    }
    @Test fun unchangedScanDoesNotReopenJsonAndLinkedReadCreatesNoImport() = runBlocking {
        val store = LibraryStore(context)
        val first = store.scanFolder()
        assertEquals(1, provider.opens)
        assertEquals("Cached title", first.single().title)
        assertEquals(1, store.cachedFolder().size)
        store.scanFolder()
        assertEquals(1, provider.opens)
        val entry = store.openLinked(first.single())
        assertEquals("Cached title", entry.conversation.title)
        assertTrue(store.load().first.isEmpty())
    }
    @Test fun changedSizeAndTimestampInvalidateIndex() = runBlocking {
        val store = LibraryStore(context)
        store.scanFolder()
        provider.raw = provider.raw.replace("Cached title", "A changed conversation title")
        provider.modified++
        val updated = store.scanFolder()
        assertEquals(2, provider.opens)
        assertEquals("A changed conversation title", updated.single().title)
    }
    @Test fun scanSkipsTheVersionArchiveAndOnlyDeduplicatesTheSameDocument() = runBlocking {
        val store = LibraryStore(context)
        val archive = ".stversions"
        val archivedId = "root/$archive/old.conversation.json"
        val firstDocument = "root/first.conversation.json" to "first.conversation.json"
        val secondDocument = "root/second.conversation.json" to "second.conversation.json"
        provider.children = mapOf(
            "root" to listOf(firstDocument, firstDocument, secondDocument, "root/$archive" to archive),
            "root/$archive" to listOf(archivedId to "old.conversation.json")
        )
        val tree = Uri.parse("content://audit.documents/tree/root")
        val archivedKey = store.linkedId(DocumentsContract.buildDocumentUriUsingTree(tree, archivedId))
        store.searchIndex.put(archivedKey, ConversationParser.parse(provider.raw))

        val files = store.scanFolder()

        assertEquals(listOf(firstDocument.second, secondDocument.second), files.map { it.path })
        assertEquals(listOf("Cached title", "Cached title"), files.map { it.title })
        assertEquals(2, provider.opens)
        assertFalse(store.searchIndex.contains(archivedKey))
        assertEquals(files, store.cachedFolder())
    }
    @Test fun failedFolderRefreshRetainsLastCompleteIndex() = runBlocking {
        val store = LibraryStore(context)
        store.scanFolder()
        val index = File(context.filesDir, "folder-index.json")
        val before = index.readBytes()
        provider.failQuery = true
        assertTrue(runCatching { store.scanFolder() }.isFailure)
        assertArrayEquals(before, index.readBytes())
        assertEquals("Cached title", store.cachedFolder().single().title)
    }

    @Test fun recentAndSavedStateSurvivesAChangeOfTreeForTheSameDocument() = runBlocking {
        val store = LibraryStore(context)
        val original = store.openLinked(store.scanFolder().single())
        val reference = store.reference(original)
        store.reading.record(original, reference, "Hello world")
        store.reading.setBookmarked(original.id, true)
        val anchor = ReadingAnchor(0, character = 4)
        store.reading.saveResumeAnchor(original.id, anchor)
        store.preferences.edit().putInt("readingProgress_${original.id}", 42)
            .putInt("version_${original.id}_0", 1).putString("linkedFolder", "content://audit.documents/tree/replacement").commit()
        provider.deniedTrees = setOf("root")

        val reopened = store.openReference(reference)

        assertNotEquals(original.id, reopened.id)
        assertEquals("replacement", android.provider.DocumentsContract.getTreeDocumentId(reopened.sourceUri!!))
        assertEquals(original.conversation, reopened.conversation)
        assertEquals(anchor, store.reading.resumeAnchor(reopened.id))
        assertEquals(42, store.readingProgress(reopened.id))
        assertEquals(1, store.preferences.getInt("version_${reopened.id}_0", -1))
        assertTrue(store.reading.isBookmarked(reopened.id))
        val recent = store.reading.recent().single()
        assertEquals(store.reference(reopened), recent.reference)
        assertEquals("Hello world", recent.excerpt)
    }

    @Test fun unavailableConversationKeepsItsHistoryAndBookmark() = runBlocking {
        val store = LibraryStore(context)
        val original = store.openLinked(store.scanFolder().single())
        val reference = store.reference(original)
        store.reading.record(original, reference)
        store.reading.setBookmarked(original.id, true)
        store.preferences.edit().putString("linkedFolder", "content://audit.documents/tree/replacement").commit()
        provider.deniedTrees = setOf("root", "replacement")

        assertTrue(runCatching { store.openReference(reference) }.exceptionOrNull() is LinkedConversationUnavailable)
        assertEquals(reference, store.reading.recent().single().reference)
        assertTrue(store.reading.isBookmarked(original.id))
    }

    @Test fun movedExternalStorageFileKeepsItsReadingState() {
        val (store, original, newUri) = movedExternalStorageConversation()
        val reopened = store.openReference(store.reference(original))

        assertEquals(newUri, reopened.sourceUri)
        assertEquals(original.conversation, reopened.conversation)
        assertTrue(store.reading.isBookmarked(reopened.id))
        assertEquals(ReadingAnchor(0, character = 4), store.reading.resumeAnchor(reopened.id))
        assertEquals("Hello world", store.reading.recent().single().excerpt)
        assertEquals(reopened.id, store.referenceId(store.reading.recent().single().reference))
    }

    @Test fun differentConversationAtTheNewPathDoesNotReplaceTheSavedEntry() {
        val (store, original) = movedExternalStorageConversation()
        provider.raw = provider.raw.replace("Cached title", "Another conversation")

        assertThrows(LinkedConversationUnavailable::class.java) { store.openReference(store.reference(original)) }
        assertEquals(store.reference(original), store.reading.recent().single().reference)
        assertTrue(store.reading.isBookmarked(original.id))
    }

    private fun movedExternalStorageConversation(): Triple<LibraryStore, LibraryEntry, Uri> {
        val externalAuthority = "com.android.externalstorage.documents"
        provider = AuditDocumentsProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = externalAuthority })
        ShadowContentResolver.registerProviderInternal(externalAuthority, provider)
        val store = LibraryStore(context)
        val oldRoot = "primary:SyncFolder/conversations"
        val newRoot = "primary:SyncFolder/LMStudio"
        val path = "Skyfall/sample.conversation.json"
        val oldTree = DocumentsContract.buildTreeDocumentUri(externalAuthority, oldRoot)
        val oldUri = DocumentsContract.buildDocumentUriUsingTree(oldTree, "$oldRoot/$path")
        val newTree = DocumentsContract.buildTreeDocumentUri(externalAuthority, newRoot)
        val newUri = DocumentsContract.buildDocumentUriUsingTree(newTree, "$newRoot/$path")
        val original = store.openLinked(LibraryStore.FolderFile(path, oldUri, 100L))
        store.reading.record(original, store.reference(original), "Hello world")
        store.reading.setBookmarked(original.id, true)
        store.reading.saveResumeAnchor(original.id, ReadingAnchor(0, character = 4))
        store.preferences.edit().putString("linkedFolder", newTree.toString()).commit()
        provider.deniedTrees = setOf(oldRoot)
        provider.missingExternalDocument = "$oldRoot/$path"
        return Triple(store, original, newUri)
    }
    @Test fun corruptFileKeepsFilenameAndDoesNotCrashWholeScan() = runBlocking {
        provider.raw = "not json"
        val files = LibraryStore(context).scanFolder()
        assertEquals("sample.conversation.json", files.single().title)
        assertNull(files.single().words)
    }

    @Test fun savedImportsReuseMetadataAndReindexAfterChange() {
        val directory = File(context.filesDir, "conversations").apply { mkdirs() }
        val file = File(directory, "cached.json").apply { writeText(provider.raw) }
        val store = LibraryStore(context)
        val conversation = ConversationParser.parse(provider.raw)
        store.searchIndex.putImport("cached", conversation, ImportMetadata(
            file.lastModified(), file.length(), conversation.title, conversation.createdAt,
            conversation.wordCount(), conversation.models))
        assertEquals("Cached title", store.load().first.single().metadata.title)
        assertEquals("Cached title", LibraryStore(context).load().first.single().metadata.title)

        file.writeText(provider.raw.replace("Cached title", "Changed synthetic title"))
        val updated = store.load().first.single().metadata
        assertEquals("Changed synthetic title", updated.title)
        assertTrue(store.searchIndex.search("Changed synthetic title").containsKey("cached"))
        assertFalse(store.searchIndex.search("Cached title").containsKey("cached"))
    }

    @Test fun successfulFolderChangePrunesOldLinkedSearchRowsWithoutRemovingImports() = runBlocking {
        val store = LibraryStore(context)
        val old = store.scanFolder().single()
        val oldId = store.linkedId(old.uri)
        File(context.filesDir, "conversations/manual.json").writeText(provider.raw.replace("Cached title", "Manual example"))
        store.load()

        store.preferences.edit().putString("linkedFolder", "content://audit.documents/tree/replacement").commit()
        provider.failQuery = true
        assertTrue(runCatching { store.scanFolder() }.isFailure)
        assertTrue(store.searchIndex.contains(oldId))

        provider.failQuery = false
        provider.raw = provider.raw.replace("Hello world", "Replacement passage")
        val current = store.scanFolder().single()
        assertFalse(store.searchIndex.contains(oldId))
        assertTrue(store.searchIndex.search("Replacement passage").containsKey(store.linkedId(current.uri)))
        assertTrue(store.searchIndex.search("Manual example").containsKey("manual"))
    }

    @Test fun removedImportLeavesTheNextReadingAndClearsItsOwnState() {
        val store = LibraryStore(context)
        val kept = LibraryEntry("sample-other", ConversationParser.parse(provider.raw), 1)
        val removed = kept.copy(id = "sample")
        val file = File(context.filesDir, "conversations/sample.json").apply { writeText(provider.raw) }
        store.load()
        for (item in listOf(kept, removed)) {
            store.reading.record(item, store.reference(item))
            store.reading.setBookmarked(item.id, true)
            store.reading.saveResumeAnchor(item.id, ReadingAnchor(0, character = 4))
            store.opened(item.id)
        }
        store.preferences.edit().putInt("version_sample_0", 1).putInt("version_sample-other_0", 2)
            .putBoolean("favorite_sample", true).putInt("readingProgress_sample", 42).commit()

        store.remove(removed.id)
        assertFalse(file.exists())
        assertFalse(store.searchIndex.contains(removed.id))
        assertTrue(store.searchIndex.importedMetadata().isEmpty())
        assertEquals(kept.id, store.referenceId(store.reading.recent().single().reference))
        assertEquals(setOf(kept.id), store.reading.bookmarkedIds())
        assertNull(store.reading.resumeAnchor(removed.id))
        assertEquals(0L, store.recent(removed.id))
        assertFalse(store.preferences.contains("version_sample_0"))
        assertFalse(store.preferences.contains("readingProgress_sample"))
        assertEquals(2, store.preferences.getInt("version_sample-other_0", 0))
    }
}

class AuditDocumentsProvider : ContentProvider() {
    var opens = 0
    @Volatile var queries = 0
        private set
    var failQuery = false
    @Volatile var children: Map<String, List<Pair<String, String>>>? = null
    var contents = emptyMap<String, String>()
    var deniedTrees = emptySet<String>()
    var missingExternalDocument: String? = null
    var modified = 100L
    var raw = """{"name":"Cached title","messages":[{"versions":[{"role":"user","content":[{"type":"text","text":"Hello world"}]}]}]}"""
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
        queries++
        if (failQuery) throw java.io.IOException("Synthetic unavailable folder")
        val columns = projection ?: arrayOf("document_id", "_display_name", "mime_type", "last_modified", "_size")
        val listings = children
        val documents = if (listings == null) listOf("root/sample" to "sample.conversation.json")
            else listings[DocumentsContract.getDocumentId(uri)].orEmpty()
        return MatrixCursor(columns).apply {
            documents.forEach { (id, name) ->
                addRow(columns.map { column -> when (column) {
                    "document_id" -> id
                    "_display_name" -> name
                    "mime_type" -> if (listings?.containsKey(id) == true) DocumentsContract.Document.MIME_TYPE_DIR else "application/json"
                    "last_modified" -> modified
                    "_size" -> (contents[id] ?: raw).toByteArray().size.toLong()
                    else -> null
                } })
            }
        }
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (android.provider.DocumentsContract.isTreeUri(uri) &&
            android.provider.DocumentsContract.getTreeDocumentId(uri) in deniedTrees) throw SecurityException("Synthetic unavailable tree")
        if (missingExternalDocument != null && DocumentsContract.getDocumentId(uri) == missingExternalDocument) {
            throw IllegalArgumentException("Failed to determine tree membership: java.io.FileNotFoundException")
        }
        opens++
        val document = contents[DocumentsContract.getDocumentId(uri)] ?: raw
        val file = File.createTempFile("audit-provider-", ".json", context!!.cacheDir).apply { writeText(document) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
}
