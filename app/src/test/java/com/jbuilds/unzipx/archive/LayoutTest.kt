package com.jbuilds.unzipx.archive

import org.junit.Assert.*
import org.junit.Test

class LayoutTest {
    private fun file(path: String) = ArchiveEntry(0, path, 1, 1, false, false)

    @Test
    fun stripsOnlySingleDirectory() {
        val plan = layout("archive.zip", listOf(file("folder/a.txt"), file("folder/b.txt")), true)
        assertEquals("folder", plan.root)
        assertEquals("a.txt", plan.path("folder/a.txt"))
    }

    @Test
    fun keepsMultipleRoots() {
        val plan = layout("archive.zip", listOf(file("a.txt"), file("b.txt")), true)
        assertEquals("archive", plan.root)
        assertEquals("a.txt", plan.path("a.txt"))
    }

    @Test
    fun keepsRootWhenDisabled() {
        assertEquals("archive", layout("archive.zip", listOf(file("folder/a")), false).root)
    }

    @Test
    fun selectsRequestedEntriesOrAllWhenNull() {
        val entries =
            listOf(
                ArchiveEntry(0, "a.txt", 10, 5, false, false),
                ArchiveEntry(1, "b.txt", 20, 10, false, false),
            )
        assertEquals(entries, selectEntries(entries, null))
        assertEquals(listOf(entries[1]), selectEntries(entries, setOf(1)))
    }

    @Test
    fun togglingDirectorySelectsAndDeselectsDescendants() {
        val dir = ArchiveEntry(0, "docs/", 0, 0, true, false)
        val child = ArchiveEntry(1, "docs/readme.txt", 10, 5, false, false)
        val other = ArchiveEntry(2, "notes.txt", 5, 3, false, false)
        val entries = listOf(dir, child, other)

        val selected = toggleEntrySelection(entries, emptySet(), dir)
        assertEquals(setOf(0, 1), selected)

        val deselected = toggleEntrySelection(entries, selected, dir)
        assertEquals(emptySet<Int>(), deselected)
    }
}
