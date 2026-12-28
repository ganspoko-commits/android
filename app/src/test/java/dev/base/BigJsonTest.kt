package dev.base

import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.StringReader

class BigJsonTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun streamedInputAndEveryPreviewPage() {
        val folder = tmp.newFolder()
        val engine = Updates(folder,tmp.newFolder())
        val content = "Ж🌍".repeat(120000) + "конец"
        val source = "\ufeff" + """{"files":[{"file":"data/world.txt","create":"$content"},{"create":"2","file":"next.txt"}]}"""
        val plan = engine.preview(object:StringReader(source) {
            override fun read(dst:CharArray,offset:Int,length:Int) = super.read(dst,offset,minOf(37,length))
        })
        val pages = DiffPages(plan).pages
        assertTrue(pages.size > 10)
        val reconstructed = pages.flatten().filter { it.sign == "+ " }.joinToString("") {
            assertFalse(it.value[it.end-1].isHighSurrogate())
            it.value.substring(it.start,it.end)
        }
        assertEquals(content+"2",reconstructed)
        engine.commit(plan)
        assertEquals(content,folder.inside("data/world.txt").readText())
        val undo = engine.undo()
        assertEquals(content,undo.changes.first().blocks.single().old)
        engine.commit(undo)
        assertFalse(folder.inside("data/world.txt").exists())
    }

    @Test fun noPartialChangesOnTruncationOrDuplicate() {
        val root = tmp.newFolder()
        val engine = Updates(root,tmp.newFolder())
        for (invalid in listOf(
            """{"files":[{"file":"x.txt","create":"a"},""",
            """{"file":"x.txt","file":"y.txt","create":"b"}""",
            """{"file":"x.txt","create":"a"} extra""",
            """{"file":"x.txt","create":100}"""
        )) assertTrue(runCatching { engine.preview(invalid.reader()) }.isFailure)
        assertTrue(root.listFiles()!!.isEmpty())
        assertTrue(engine.records().isEmpty())
    }
}
