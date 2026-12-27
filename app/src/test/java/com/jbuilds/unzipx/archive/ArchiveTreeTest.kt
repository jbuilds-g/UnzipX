package com.jbuilds.unzipx.archive

import org.junit.Assert.*
import org.junit.Test

class ArchiveTreeTest {
    private fun entry(index: Int, path: String, directory: Boolean = false) =
        ArchiveEntry(index, path, if (directory) 0 else 5, 0, directory, false)

    @Test fun implicitFoldersAreNavigable() {
        val tree = ArchiveTree(listOf(entry(0, "docs/folder/a.txt"), entry(1, "readme.txt")))
        assertEquals(listOf("docs", "readme.txt"), tree.children("").map { it.path })
        assertEquals(listOf("docs/folder"), tree.children("docs").map { it.path })
        assertEquals(listOf("docs/folder/a.txt"), tree.children("docs/folder").map { it.path })
    }

    @Test fun explicitFolderAndImpliedFolderMerge() {
        val tree = ArchiveTree(listOf(entry(0, "docs/", true), entry(1, "docs/a.txt"), entry(2, "docs2.txt")))
        val folder = tree.children("").first()
        assertTrue(folder.directory)
        assertEquals(2, folder.entryCount)
        assertEquals(setOf(0, 1), tree.indices(folder))
        assertEquals(1, tree.selectionCounts(setOf(1)).getValue("docs"))
        assertEquals(2, tree.selectionCounts(setOf(0, 1)).getValue("docs"))
    }

    @Test fun searchMatchesNestedPathsIgnoringCase() {
        val tree = ArchiveTree(listOf(entry(0, "docs/Notes.TXT"), entry(1, "elsewhere/photo.png")))
        assertEquals(listOf("docs/Notes.TXT"), tree.search("notes.txt").map { it.path })
        assertTrue(tree.search("missing").isEmpty())
    }

    @Test fun emptyDirectoryCanBeSelected() {
        val tree = ArchiveTree(listOf(entry(0, "empty", true)))
        assertEquals(setOf(0), tree.indices(tree.children("").single()))
        assertTrue(tree.children("empty").isEmpty())
    }

    @Test fun deletionRequiresEveryEntry() {
        val entries = listOf(entry(0, "a.txt"), entry(1, "b.txt"))
        assertFalse(canDeleteOriginal(entries, setOf(0)))
        assertFalse(canDeleteOriginal(entries, emptySet()))
        assertTrue(canDeleteOriginal(entries, setOf(0, 1)))
        assertTrue(canDeleteOriginal(entries, null))
        assertFalse(canDeleteOriginal(emptyList(), null))
    }
}
