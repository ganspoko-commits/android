package dev.base

import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.*
import java.util.zip.*

class StoreTest {
    @get:Rule val dir = TemporaryFolder()

    private fun archive(vararg entries: Pair<String,String>): InputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name,text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray().inputStream()
    }

    @Test fun importAndRestart() {
        val s = Store(dir.root)
        s.create("demo") { unpack(archive("src/start.js" to "console.log(42)",
            "package.json" to """{"main":"./src/start.js"}"""),it) }
        val project = Store(dir.root).projects.inside("demo")
        assertEquals("src/start.js",project.describe().lines().first())
        assertEquals("console.log(42)",project.inside("src/start.js").readText())
    }

    @Test fun rollback() {
        val s = Store(dir.root)
        for (path in listOf("../x","/x","dir/../../x","a\\b",".git/config")) {
            assertThrows(IllegalArgumentException::class.java) {
                s.create("bad") { unpack(archive("ok" to "1",path to "2"),it) }
            }
            assertFalse(s.projects.resolve("bad").exists())
        }
    }

    @Test fun packageSelection() {
        val pkg = dir.newFolder()
        val name = "demo-1.0-py3-none-any.whl"
        val file = dir.newFile(name)
        file.replaceFrom(archive("demo.py" to "x=3","demo-1.0.dist-info/METADATA" to "Name: demo"))
        Wheels(pkg).install(name,dir.root)
        assertEquals("* $name", Wheels(pkg).list())
    }

    @Test fun streamBeyond4GiB() {
        val size = (1L shl 32) + 77
        val src = dir.newFile()
        RandomAccessFile(src,"rw").use { it.setLength(size) }
        val sink = object: OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) {}
        }
        assertEquals(size,src.inputStream().use { it.copyTo(sink) })
    }

    @Test fun moduleRollback() {
        val modules = Modules(dir.root)
        fun install(v: String, api: Int) = modules.install(archive(
            "manifest.json" to """{"id":"demo","version":"$v","entry":"index.html","capabilities":[],"apiVersion":$api}""",
            "index.html" to v))
        install("1",1)
        install("2",1)
        assertThrows(IllegalArgumentException::class.java) { install("3",2) }
        assertEquals("2",modules.current("demo").name)
        modules.use("demo","1")
        assertEquals("1",Modules(dir.root).current("demo").name)
    }

    @Test fun cloneAndExecuteOffline() {
        val source = dir.newFolder()
        org.eclipse.jgit.api.Git.init().setDirectory(source).call().use { git ->
            source.resolve("main.py").writeText("import demo; print(demo.x)")
            git.add().addFilepattern(".").call()
            git.commit().setMessage("init").setAuthor("Test","test@example.org").call()
        }
        val clone = dir.newFolder()
        org.eclipse.jgit.api.Git.cloneRepository().setURI(source.toURI().toString()).setDirectory(clone).call().close()
        val packages = dir.newFolder()
        val wheel = dir.newFile("demo-1.0-py3-none-any.whl")
        wheel.replaceFrom(archive("demo.py" to "x=42","demo-1.0.dist-info/METADATA" to "Name: demo"))
        Wheels(packages).install(wheel.name,dir.root)
        val out = dir.newFile()
        repeat(2) {
            val process = ProcessBuilder("python3","-B","-c",
                "import sys; sys.path.insert(0,'src/main/python'); import base_runner; base_runner.run(*sys.argv[1:])",
                clone.path,clone.describe(),packages.path,out.path).inheritIO().start()
            assertEquals(0,process.waitFor())
            assertEquals("42",out.readText().trim())
        }
    }

    @Test fun detectRequirements() {
        val project = dir.newFolder()
        val packages = Wheels(dir.newFolder())
        project.resolve("requirements.txt").writeText("Demo-Lib==1.0 # test\nsix\nsix\nother>=2\n-r nested.txt")
        val name = "demo_lib-1.0-py3-none-any.whl"
        project.resolve(name).replaceFrom(archive("demo_lib-1.0.dist-info/METADATA" to "Name: demo-lib"))
        packages.install(name,project)
        val deps = packages.check(project)
        assertEquals(listOf("six"),deps.missing)
        assertEquals(listOf("other>=2","-r nested.txt"),deps.manual)
    }

    @Test fun projectZipRoundTrip() {
        val store = Store(dir.root)
        val project = store.create("demo") {
            it.resolve("src/empty").mkdirs()
            it.resolve("src/data.bin").writeBytes(byteArrayOf(0,1,-1))
            it.resolve(".git").mkdir()
            it.resolve(".git/config").writeText("private")
        }
        val output = ByteArrayOutputStream()
        exportProject(project, output)
        val restored = store.importProject(output.toByteArray().inputStream())
        assertArrayEquals(byteArrayOf(0,1,-1),restored.inside("src/data.bin").readBytes())
        assertTrue(restored.inside("src/empty").isDirectory)
        assertFalse(restored.resolve(".git").exists())
    }
}
