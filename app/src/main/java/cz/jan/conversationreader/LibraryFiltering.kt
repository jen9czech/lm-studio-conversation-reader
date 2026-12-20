package cz.jan.conversationreader

internal fun matchesLibraryName(name: String, query: String): Boolean = name.contains(query.trim(), ignoreCase = true)

internal fun matchesLibraryConversation(title: String, query: String, includeFullText: Boolean, fullTextMatch: Boolean): Boolean =
    matchesLibraryName(title, query) || (includeFullText && fullTextMatch)

internal data class LibraryBranchRow<T>(val item: T, val nested: Boolean = false, val branchCount: Int = 0, val expanded: Boolean = false)

internal fun libraryBranchRoots(
    files: List<LibraryStore.FolderFile>,
    id: (android.net.Uri) -> String
): Map<String, String> {
    val conversations = files.filter { !it.isDirectory }
    val byTitle = conversations.groupBy { it.path.substringBeforeLast('/', "") to it.title }
    val roots = mutableMapOf<String, String>()
    val suffix = " - Branched"
    // LM Studio's exported files have no parent ID. Require a unique title match in the same folder.
    conversations.sortedBy { it.title.length }.forEach { file ->
        val parent = if (file.error == null && file.title.endsWith(suffix)) {
            val parentTitle = file.title.removeSuffix(suffix)
            byTitle[file.path.substringBeforeLast('/', "") to parentTitle]?.singleOrNull()?.takeIf { it.error == null }
        } else null
        val key = id(file.uri)
        roots[key] = parent?.let { roots.getValue(id(it.uri)) } ?: key
    }
    return roots
}

internal fun <T> libraryBranchRows(
    items: List<T>, id: (T) -> String, roots: Map<String, String>, expanded: Collection<String>,
    filtering: Boolean, matches: (T) -> Boolean
): List<LibraryBranchRow<T>> {
    val keys = items.mapTo(mutableSetOf(), id)
    fun root(key: String) = roots[key]?.takeIf { it in keys } ?: key
    val branchesByRoot = items.filter { root(id(it)) != id(it) }.groupBy { root(id(it)) }
    return buildList {
        items.forEach { item ->
            val key = id(item)
            if (root(key) != key) return@forEach
            val branches = branchesByRoot[key].orEmpty().filter(matches)
            if (!matches(item) && branches.isEmpty()) return@forEach
            val open = filtering || key in expanded
            add(LibraryBranchRow(item, branchCount = if (filtering) 0 else branches.size, expanded = open))
            if (open) branches.forEach { add(LibraryBranchRow(it, nested = true)) }
        }
    }
}
