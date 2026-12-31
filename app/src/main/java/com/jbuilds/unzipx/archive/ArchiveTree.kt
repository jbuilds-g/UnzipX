package com.jbuilds.unzipx.archive

internal const val MAX_ARCHIVE_TREE_NODES = 250_000

/** Thrown when building the browsable folder tree would exceed the safe node limit. */
internal class ArchiveTreeLimitException(message: String) : IllegalStateException(message)

/** A real directory tree, including folders implicitly created by file paths. */
internal data class ArchiveNode(
    val path: String,
    val directory: Boolean,
    val entry: ArchiveEntry? = null,
    val entryCount: Int = 1,
) {
    val name: String
        get() = path.substringAfterLast('/')
}

internal class ArchiveTree(
    private val entries: List<ArchiveEntry>,
    private val maxNodes: Int = MAX_ARCHIVE_TREE_NODES,
) {
    private val nodes: Map<String, ArchiveNode>
    private val entriesByIndex = entries.associateBy { it.index }
    private val entryCounts: Map<String, Int>
    private val childNodes: Map<String, List<ArchiveNode>>

    init {
        require(maxNodes > 0) { "maxNodes must be positive" }
        val byPath = linkedMapOf<String, ArchiveNode>()
        val counts = mutableMapOf<String, Int>()
        for (entry in entries) {
            val path = entry.path.trimEnd('/')
            if (path !in byPath && byPath.size >= maxNodes) {
                throw ArchiveTreeLimitException(
                    "Archive folder structure exceeds the safe display limit ($maxNodes items).",
                )
            }
            byPath[path] = ArchiveNode(path, entry.directory, entry)
            var parent = path
            while (parent.isNotEmpty()) {
                counts[parent] = (counts[parent] ?: 0) + 1
                parent = parent.substringBeforeLast('/', "")
                if (parent.isNotEmpty() && parent !in byPath) {
                    if (byPath.size >= maxNodes) {
                        throw ArchiveTreeLimitException(
                            "Archive folder structure exceeds the safe display limit ($maxNodes items).",
                        )
                    }
                    byPath[parent] = ArchiveNode(parent, true)
                }
            }
        }
        entryCounts = counts
        nodes =
            byPath.mapValuesTo(linkedMapOf()) { (path, node) ->
                node.copy(entryCount = counts.getValue(path))
            }
        val order =
            compareByDescending<ArchiveNode> { it.directory }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.path }
        childNodes =
            nodes.values
                .groupBy { it.path.substringBeforeLast('/', "") }
                .mapValues { (_, children) -> children.sortedWith(order) }
    }

    val nodeCount: Int
        get() = nodes.size

    fun children(folder: String): List<ArchiveNode> = childNodes[folder].orEmpty()

    fun search(query: String): List<ArchiveNode> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        return nodes.values
            .filter { it.path.contains(term, ignoreCase = true) }
            .sortedWith(
                compareByDescending<ArchiveNode> { it.directory }.thenBy { it.path.lowercase() },
            )
    }

    fun indices(node: ArchiveNode): Set<Int> {
        if (!node.directory) return node.entry?.let { setOf(it.index) }.orEmpty()
        val prefix = node.path + "/"
        return entries
            .asSequence()
            .filter { it.path.trimEnd('/') == node.path || it.path.startsWith(prefix) }
            .map { it.index }
            .toSet()
    }

    fun selectionCounts(selected: Set<Int>): Map<String, Int> {
        if (selected.isEmpty()) return emptyMap()
        if (selected.size == entries.size && selected.all { it in entriesByIndex })
            return entryCounts
        val counts = mutableMapOf<String, Int>()
        for (index in selected) {
            val entry = entriesByIndex[index] ?: continue
            var path = entry.path.trimEnd('/')
            while (path.isNotEmpty()) {
                counts[path] = (counts[path] ?: 0) + 1
                path = path.substringBeforeLast('/', "")
            }
        }
        return counts
    }
}

internal fun canDeleteOriginal(entries: List<ArchiveEntry>, selectedIndices: Set<Int>?): Boolean =
    entries.isNotEmpty() && (selectedIndices == null || entries.all { it.index in selectedIndices })
