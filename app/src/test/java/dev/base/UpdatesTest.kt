package dev.base

import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class UpdatesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val patch = """{"file":"main.js","edits":[{"old":"a=1","new":"a=123"},{"old":"b=2","new":"b=3"}]}"""
    private val batch = """{"files":[$patch,{"file":"src/test.py","create":"print('да')"}]}"""

    @Test fun batchPersistsAndUndoes() {
        val root = tmp.newFolder()
        val history = tmp.newFolder()
        val file = root.resolve("main.js")
        file.writeText("a=1\r\nb=2")
        val engine = Updates(root,history)
        val plan = engine.preview(batch)
        assertFalse(root.resolve("src").exists())
        engine.commit(plan)
        assertEquals("a=123\r\nb=3",file.readText())
        val next = Updates(root,history)
        val undo = next.undo()
        assertEquals(7,undo.changes.first().blocks.last().offset)
        next.commit(undo)
        assertEquals("a=1\r\nb=2",file.readText())
        assertFalse(root.resolve("src/test.py").exists())
        assertTrue(next.records().isEmpty())
    }

    @Test fun rejectsBadInputAndStaleWrites() {
        val root = tmp.newFolder()
        val engine = Updates(root,tmp.newFolder())
        val file = root.resolve("main.js")
        file.writeText("a=1 b=2")
        listOf(patch.replace("main.js","../main.js"),patch.replace("b=2","=1"),
            patch.replace("b=2","absent"),batch.replace("src/test.py","MAIN.js")).forEach {
            assertTrue(runCatching { engine.preview(it) }.isFailure)
        }
        val plan = engine.preview(patch)
        file.writeText("a=1 b=2 a=1")
        assertTrue(runCatching { engine.preview(patch) }.isFailure)
        assertTrue(runCatching { engine.commit(plan) }.isFailure)
        file.writeText("a=1 b=2")
        engine.commit(plan)
        file.writeText("manual")
        assertTrue(runCatching { engine.commit(engine.preview("""{"file":"main.js","undo":true}""")) }.isFailure)
        assertEquals("manual",file.readText())
        assertEquals(1,engine.records().size)
    }

    @Test fun failureRestoresEarlierFile() {
        val root = tmp.newFolder()
        val engine = Updates(root,tmp.newFolder())
        val file = root.resolve("main.js")
        file.writeText("a=1 b=2")
        root.resolve("src").writeText("occupied")
        val plan = engine.preview(batch)
        assertTrue(runCatching { engine.commit(plan) }.isFailure)
        assertEquals("a=1 b=2",file.readText())
        assertTrue(engine.records().isEmpty())
    }
}
