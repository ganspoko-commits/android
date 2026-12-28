package dev.base

import java.nio.file.Files
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class StorageReportTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun sizesAndExclusions() {
        val root = tmp.newFolder()
        val sub = root.resolve("assets").apply { mkdir() }
        for (i in 1..12) sub.resolve("$i.bin").writeBytes(ByteArray(i))
        root.resolve(".git").apply { mkdir() }.resolve("private").writeBytes(ByteArray(20))
        Files.createSymbolicLink(root.resolve("alias").toPath(),sub.toPath())
        Files.createSymbolicLink(root.resolve("other").toPath(),sub.resolve("12.bin").toPath())
        val result = storageReport(root)
        assertEquals(78L,result.bytes)
        assertEquals(12L,result.count)
        assertEquals(10,result.largest.size)
        assertEquals("assets/12.bin",result.largest.first().path)
        assertEquals(3L,result.largest.last().bytes)
    }

    @Test fun cacheOnly() {
        val root = tmp.newFolder()
        val index = root.resolve("a".repeat(64)+".idx").apply { writeText("abc") }
        val other = root.resolve("user.idx").apply { writeText("data") }
        val link = root.resolve("f".repeat(64)+".idx")
        Files.createSymbolicLink(link.toPath(),other.toPath())
        assertEquals(3L,root.clearIndexes())
        assertFalse(index.exists())
        assertTrue(link.exists())
        assertEquals("data",other.readText())
    }
}
