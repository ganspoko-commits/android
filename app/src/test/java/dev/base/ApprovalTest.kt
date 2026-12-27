package dev.base

import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class ApprovalTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun requiresSameEntryCodeAndPackages() {
        val project = temp.newFolder("demo")
        val packages = temp.newFolder("packages")
        val source = project.resolve("main.py").apply { writeText("import dep") }
        val dep = project.resolve("dep.py").apply { writeText("x=1") }
        fun snapshot(entry: String = "main.py") = RunApproval.capture(project,entry,packages)
        val before = snapshot()
        source.writeText("import dep")
        assertEquals(before,snapshot())
        assertNotEquals(before,snapshot("dep.py"))
        source.writeText("import sys")
        assertNotEquals(before,snapshot())
        source.writeText("import dep")
        dep.writeText("x=2")
        assertNotEquals(before,snapshot())
        dep.writeText("x=1")
        packages.resolve("active").writeText("v2")
        assertNotEquals(before,snapshot())
    }
}
