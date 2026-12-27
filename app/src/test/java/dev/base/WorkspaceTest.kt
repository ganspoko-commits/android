package dev.base

import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class WorkspaceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun lookup() {
        val root = tmp.root
        root.inside("src").mkdir()
        val file = root.inside("src/worker.py")
        file.writeText("one\n  TeSt\nthree\ntest again\n")
        root.resolve(".git").mkdir()
        root.resolve(".git/a.py").writeText("test")
        root.inside("a.bin").writeText("test")
        val results = ProjectSearch(root,"test")
        assertEquals(2,results.page(1).single().column)
        assertEquals(4,results.page().single().line)
        assertFalse(results.more)
        val log = "File \"${file.absolutePath}\", line 2\n[ERROR] src/worker.py:4 · error\n[ERROR] ../x.py:8 · bad"
        assertEquals(listOf(4,2),locations(root,log).map { it.line })
    }

    @Test fun hints() {
        assertTrue("print" in proposals("pri","python","pri"))
        assertTrue("playerName" in proposals("let playerName; pla","javascript","pla"))
    }
}
