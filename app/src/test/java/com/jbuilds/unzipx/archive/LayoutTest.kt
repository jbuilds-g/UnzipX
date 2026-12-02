package com.jbuilds.unzipx.archive

import org.junit.Assert.*
import org.junit.Test

class LayoutTest {
    private fun file(path: String) = ArchiveEntry(0, path, 1, 1, false, false)
    @Test fun stripsOnlySingleDirectory() {
        val plan = layout("archive.zip", listOf(file("folder/a.txt"), file("folder/b.txt")), true)
        assertEquals("folder", plan.root)
        assertEquals("a.txt", plan.path("folder/a.txt"))
    }
    @Test fun keepsMultipleRoots() {
        val plan = layout("archive.zip", listOf(file("a.txt"), file("b.txt")), true)
        assertEquals("archive", plan.root)
        assertEquals("a.txt", plan.path("a.txt"))
    }
    @Test fun keepsRootWhenDisabled() {
        assertEquals("archive", layout("archive.zip", listOf(file("folder/a")), false).root)
    }
}
