package dev.base

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.util.zip.ZipInputStream
import org.json.JSONObject

fun File.inside(path: String): File {
    require(path.isNotBlank() && !path.startsWith('/') && '\\' !in path)
    var f = canonicalFile
    for (part in path.trimEnd('/').split('/')) {
        require(part !in listOf("", ".", "..", ".git"))
        f = File(f, part)
        require(!Files.isSymbolicLink(f.toPath()))
    }
    return f
}

fun File.replaceFrom(input: InputStream): Long {
    parentFile!!.mkdirs()
    val tmp = File.createTempFile("write", null, parentFile)
    try {
        val size = tmp.outputStream().use { input.copyTo(it) }
        Files.move(tmp.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        return size
    } finally { tmp.delete() }
}

fun unpack(input: InputStream, dest: File) {
    ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val out = dest.inside(entry.name)
            if (entry.isDirectory) require(out.mkdirs() || out.isDirectory)
            else {
                out.parentFile!!.mkdirs()
                require(out.createNewFile()) { "Duplicate: ${entry.name}" }
                out.outputStream().use { zip.copyTo(it) }
            }
        }
    }
}

fun File.describe(): String {
    val manifest = inside("manifest.json")
    val pkg = inside("package.json")
    val entries = mutableListOf<String>()
    if (manifest.isFile) {
        val obj = JSONObject(manifest.readText())
        if (obj.has("apiVersion")) {
            require(obj.getInt("apiVersion") == 1 && obj.getJSONArray("capabilities").length() == 0)
            require(obj.getString("id").isNotBlank() && obj.getString("version").isNotBlank())
            entries += obj.getString("entry").also { require(inside(it).isFile) }
        }
    }
    val info = mutableListOf<String>()
    if (pkg.isFile) {
        val obj = JSONObject(pkg.readText())
        obj.optString("main").removePrefix("./").takeIf { it.isNotBlank() }?.let { entries += it }
        info += "package.json: ${obj.optJSONObject("dependencies") ?: "{}"}"
    }
    entries += listOf("index.html","main.py","app.py","__main__.py","main.js","index.js","main.mjs","main.wgsl","src/main.wgsl",
        "src/main.py","src/app.py","src/__main__.py","src/index.html","src/main.js","src/index.js",
        "public/index.html","dist/index.html","web/index.html")
    val entry = entries.firstOrNull { it.substringAfterLast('.') in sources && inside(it).isFile }
        ?: listFiles()?.singleOrNull { it.isFile && it.extension in sources }?.name
    if (entry != null) info += when (entry.substringAfterLast('.')) {
        "wgsl" -> "Rust · wgpu · WGSL"
        "py" -> "Python 3.12"
        "html","htm" -> "HTML · WebView"
        else -> "JavaScript · ES modules"
    }
    if (inside("requirements.txt").isFile || inside("pyproject.toml").isFile) info += "Python · pkg sync"
    if (pkg.isFile) info += "Для Node.js или сборщика нужен готовый веб-проект"
    return (listOf(entry ?: "Выберите файл") + info).joinToString("\n")
}

val sources = setOf("html","htm","js","mjs","py","wgsl")

class Store(val base: File) {
    val projects = base.resolve("projects")
    init {
        for (dir in listOf("projects","packages","modules","editor","engines","runtimes","cache","config"))
            base.resolve(dir).mkdirs()
    }

    fun create(name: String, load: (File) -> Unit): File {
        require(name.matches(Regex("[\\p{L}0-9_-][\\p{L}0-9_.-]*")))
        val target = projects.inside(name)
        require(!target.exists()) { "Уже существует: $name" }
        val tmp = Files.createTempDirectory(base.toPath(), "stage").toFile()
        try {
            load(tmp)
            require(tmp.listFiles()?.isNotEmpty() == true)
            Files.move(tmp.toPath(), target.toPath(), ATOMIC_MOVE)
            return target
        } finally { tmp.deleteRecursively() }
    }
}

class Modules(private val root: File) {
    private fun token(value: String): String {
        require(value.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*")))
        return value
    }

    fun installed(): List<String> = root.listFiles().orEmpty().filter {
        it.isDirectory && it.resolve("active").isFile
    }.map { it.name }.sorted()

    fun versions(id: String): List<String> = root.inside(token(id) + "/versions")
        .listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.sorted()

    fun install(input: InputStream): String {
        val temp = Files.createTempDirectory(root.toPath(), "stage").toFile()
        try {
            unpack(input, temp)
            val payload = temp.listFiles()?.singleOrNull()?.takeIf { it.isDirectory } ?: temp
            val manifest = JSONObject(payload.inside("manifest.json").readText())
            val id = token(manifest.getString("id"))
            val version = token(manifest.getString("version"))
            require(manifest.getInt("apiVersion") == 1 && manifest.getJSONArray("capabilities").length() == 0)
            val entry = manifest.getString("entry")
            require(payload.inside(entry).isFile && entry.substringAfterLast('.') in sources - setOf("py","wgsl"))
            val versions = root.inside("$id/versions")
            versions.mkdirs()
            val dest = versions.inside(version)
            require(!dest.exists())
            Files.move(payload.toPath(),dest.toPath(),ATOMIC_MOVE)
            use(id,version)
            return "module run $id · $version"
        } finally { temp.deleteRecursively() }
    }

    fun use(id: String, version: String): File {
        val dir = root.inside(token(id))
        val selected = dir.inside("versions/" + token(version))
        require(selected.isDirectory)
        dir.inside("active").replaceFrom(version.byteInputStream())
        return selected
    }

    fun current(id: String): File {
        val dir = root.inside(token(id))
        return dir.inside("versions/" + token(dir.inside("active").readText()))
    }
}

fun exportProject(folder: File, output: OutputStream) {
    java.util.zip.ZipOutputStream(output.buffered()).use { zip ->
        folder.walkTopDown().onEnter {
            it.name != ".git" && !Files.isSymbolicLink(it.toPath())
        }.onFail { _, error -> throw error }.forEach { file ->
            if (file == folder || file.name == ".git" || Files.isSymbolicLink(file.toPath())) return@forEach
            val relative = file.relativeTo(folder).invariantSeparatorsPath
            val suffix = if (file.isDirectory) "/" else ""
            zip.putNextEntry(java.util.zip.ZipEntry("${folder.name}/$relative$suffix"))
            if (file.isFile) file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
}

fun Store.importProject(input: InputStream): File {
    val target = create("zip-" + System.currentTimeMillis()) { stage -> unpack(input,stage) }
    val child = target.listFiles()?.singleOrNull()
    if (child == null || !child.isDirectory) return target
    val root = projects.resolve(target.name + "-root")
    if (!child.renameTo(root)) return target
    target.delete()
    return root
}
