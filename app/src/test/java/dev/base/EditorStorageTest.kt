package dev.base

import dev.base.player.Slice
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class EditorStorageTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun splitUtf8AndLargeOffsets() {
        val file = tmp.newFile()
        val text = "a".repeat(65535) + "🌌Я\n"
        file.writeText(text)
        assertEquals(text,file.page(0).text+file.page(1).text)
        assertEquals("🌌",Slice.open(file.inputStream(),"65535,4").bufferedReader().use { it.readText() })
        assertEquals(0,Slice.open(file.inputStream(),"5000000000,8").use { it.readBytes().size })
        assertThrows(java.io.IOException::class.java) { Slice.open(file.inputStream(),"-1,3") }
    }

    @Test fun protectChangesAndDraft() {
        val file = tmp.root.resolve("data")
        val version = file.saveChecked("текст","absent")
        assertEquals(version,file.snapshot().second)
        file.writeText("право")
        assertThrows(IllegalArgumentException::class.java) { file.saveChecked("перезапись",version) }
        assertEquals("право",file.readText())
        val draft = tmp.newFile()
        val value = Draft("p","main.js","copy.js",version,"черновик")
        DraftStore.put(draft,value)
        assertEquals(value,DraftStore.get(draft,"p","main.js"))
        assertNull(DraftStore.get(draft,"p","not.js"))
        DraftStore.put(draft,null)
        assertNull(DraftStore.get(draft,"p","main.js"))
    }
}
