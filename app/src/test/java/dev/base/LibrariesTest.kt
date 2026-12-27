package dev.base

import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LibrariesTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun offlineVersions() {
        val root = dir.root
        val archive = root.resolve("sdk.zip")
        ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(ZipEntry("src/lib.js"))
            it.write("export default 42".toByteArray())
            it.closeEntry()
        }
        for (v in listOf("1","2")) {
            root.resolve("base.json").writeText("""{"libraries":{"sdk":{"version":"$v","entry":"src/lib.js","source":"sdk.zip"}}}""")
            Dependencies(root).missing.single().install(root,false) { fail() }
            assertTrue(Dependencies(root).missing.isEmpty())
        }
        archive.delete()
        assertTrue(Dependencies(root).missing.isEmpty())
        assertEquals("export default 42",root.inside("lib/sdk/1/src/lib.js").readText())
    }

    @Test fun rejectUnsafeAndCorrupt() {
        val root = dir.root
        root.resolve("test.js").writeText("42")
        val item = Library("a","1","test.js","index.js","0".repeat(64))
        assertThrows(IllegalArgumentException::class.java) { item.install(root,false) {} }
        assertFalse(root.resolve(item.path).exists())
        assertThrows(IllegalArgumentException::class.java) { item.copy(entry="../outside.js").install(root,false) {} }
        assertThrows(IllegalArgumentException::class.java) { item.copy(source="https://invalid.local/npm/x") }
        val net = item.copy(source="https://cdn.jsdelivr.net/npm/x@1/index.js")
        assertThrows(IllegalArgumentException::class.java) { net.install(root,false) {} }
    }
}
