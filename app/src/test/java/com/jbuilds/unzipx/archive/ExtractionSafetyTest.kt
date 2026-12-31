package com.jbuilds.unzipx.archive

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ExtractionSafetyTest {
    private fun file(index: Int, path: String, size: Long) =
        ArchiveEntry(index, path, size, size, directory = false, encrypted = false)

    @Test
    fun storageCheckAllowsUnknownProvider() {
        checkAvailableStorage(requiredBytes = 10_000_000L, availableBytes = null)
    }

    @Test
    fun storageCheckAllowsWhenEnoughSpace() {
        checkAvailableStorage(requiredBytes = 1024L, availableBytes = 2048L)
    }

    @Test
    fun storageCheckRejectsInsufficientSpace() {
        try {
            checkAvailableStorage(
                requiredBytes = 50L * 1024 * 1024,
                availableBytes = 10L * 1024 * 1024,
            )
            fail("Expected IOException for insufficient free space")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("Not enough free storage space"))
        }
    }

    @Test
    fun safeTotalBytesDetectsOverflow() {
        val entries = listOf(file(0, "a", Long.MAX_VALUE), file(1, "b", 1L))
        try {
            safeTotalBytes(entries)
            fail("Expected ArithmeticException on size overflow")
        } catch (_: ArithmeticException) {
            // expected
        }
    }

    @Test
    fun formatExtractionFailureCoversCleanupAndRetainedStates() {
        val cleanedCancel =
            formatExtractionFailure(
                "Cancelled",
                cancelled = true,
                extractedFiles = 2,
                retainedItems = 0,
            )
        assertTrue(cleanedCancel.contains("cleaned up"))

        val partial =
            formatExtractionFailure(
                "Disk full",
                cancelled = false,
                extractedFiles = 3,
                retainedItems = 2,
            )
        assertTrue(partial.contains("3 file(s)"))
        assertTrue(partial.contains("2 item(s)"))
    }
}
