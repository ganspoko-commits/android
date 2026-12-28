package dev.base

import java.io.File
import java.util.zip.ZipFile
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class GamePackageTest {
    @get:Rule val tmp = TemporaryFolder()
    val game = GameSpec("Моя игра 🌙","game.test.example",42,"src/main.js")

    @Test fun packsOnlyApprovedFiles() {
        val root = tmp.newFolder()
        val assets = File("build/generated/playerAssets/player")
        root.resolve("src").mkdir()
        root.inside(game.entry).writeText("import './test.mjs'")
        root.inside("src/test.mjs").writeText("export default 1")
        for (f in listOf(".env","key.jks","old.apk","private.py","safe.p12","other.txt"))
            root.resolve(f).writeText("ignored")
        val list = gameFiles(root,game)
        assertEquals(3,list.size)
        val out = tmp.newFile()
        game.pack(root,list.filterNot { it.path == "other.txt" },out) { assets.resolve(it).inputStream() }
        ZipFile(out).use { zip ->
            assertNotNull(zip.getEntry("assets/site/src/main.js"))
            assertNotNull(zip.getEntry("assets/site/src/test.mjs"))
            assertNull(zip.getEntry("assets/site/other.txt"))
            assertEquals(7,zip.size())
            val manifest = zip.getInputStream(zip.getEntry("AndroidManifest.xml")).readBytes()
            assertTrue(String(manifest,Charsets.UTF_16LE).contains(game.name))
            assertTrue(String(manifest,Charsets.UTF_16LE).contains(game.id))
        }
        root.inside(game.entry).writeText("changed")
        assertThrows(IllegalArgumentException::class.java) {
            game.pack(root,list,out) { assets.resolve(it).inputStream() }
        }
    }

    @Test fun rejectsInvalidGames() {
        assertThrows(IllegalArgumentException::class.java) { game.copy(id="../bad") }
        assertThrows(IllegalArgumentException::class.java) { game.copy(version=0) }
        assertThrows(IllegalArgumentException::class.java) { game.copy(entry="script.py") }
        val root = tmp.newFolder()
        root.resolve("server.py").writeText("")
        root.resolve("base.json").writeText("""{"python":"server.py"}""")
        root.resolve("index.html").writeText("")
        assertThrows(IllegalArgumentException::class.java) { gameFiles(root,game.copy(entry="index.html")) }
    }
}
