package dev.base

import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File

class BuiltinTest {
    @get:Rule val tmp = TemporaryFolder()
    private val assets = File("src/main/assets/graphics")

    @Test fun offlineCatalog() {
        val root = tmp.newFolder()
        root.inside("base.json").writeText("""{"libraries":{"rapier2d":{"version":"0.19.3"},"rapier3d":{"version":"0.19.3"},"three":{"version":"0.180.0"}}}""")
        val plan = Dependencies(root)
        assertEquals(3,plan.missing.size)
        plan.missing.forEach { lib ->
            lib.install(root,false) { item -> item.install(root) { assets.resolve(it).inputStream() } }
        }
        assertTrue(Dependencies(root).missing.isEmpty())
        Builtin.catalog.values.forEach { item ->
            assertEquals("Установлено",item.status(root))
            assertTrue(item.snippet("src/scene/main.js").contains("../../" + item.path))
            item.install(root) { error("Repeated installation") }
        }
    }

    @Test fun refusesConflicts() {
        val folder = tmp.newFolder()
        val item = Builtin.catalog.getValue("rapier3d")
        val file = folder.inside(item.path + "/" + item.entry)
        file.parentFile!!.mkdirs()
        file.writeText("custom")
        assertThrows(IllegalArgumentException::class.java) { item.install(folder) { error("No copy") } }
        assertThrows(IllegalArgumentException::class.java) { item.library.installed(folder) }
        assertThrows(IllegalArgumentException::class.java) { item.library.copy(version="0.1") }
        assertEquals("custom",file.readText())
    }
}
