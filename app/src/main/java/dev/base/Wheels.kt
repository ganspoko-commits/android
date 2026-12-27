package dev.base

import java.io.File
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.json.JSONObject

class Wheels(val root: File) {
    private fun fetch(url: URL) = url.openConnection().apply {
        connectTimeout = 15000
        readTimeout = 30000
    }.getInputStream()
    private val pattern = Regex("([A-Za-z0-9_][A-Za-z0-9_.]*)-([A-Za-z0-9.+!_]+)-(?:py2\\.)?py3-none-any[.]whl")
    fun list() = root.listFiles().orEmpty().filter { it.isDirectory }.joinToString("\n") { pkg ->
        val active = pkg.resolve("active").takeIf { it.isFile }?.readText()
        pkg.list().orEmpty().filter { it.endsWith(".whl") }.joinToString("\n") {
            (if (active == it) "* " else "  ") + it
        }
    }

    fun install(spec: String, project: File): String {
        if (spec.endsWith(".whl")) {
            val file = project.inside(spec)
            return activate(file.name, file)
        }
        require(spec.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]*(==[a-zA-Z0-9.+!_]+)?")))
        val path = spec.replace("==","/")
        val response = fetch(URL("https://pypi.org/pypi/$path/json")).bufferedReader().use { it.readText() }
        val files = JSONObject(response).getJSONArray("urls")
        for (i in 0 until files.length()) {
            val item = files.getJSONObject(i)
            val name = item.getString("filename")
            if (!pattern.matches(name) || item.optBoolean("yanked")) continue
            val url = URL(item.getString("url"))
            require(url.protocol == "https" && url.host == "files.pythonhosted.org")
            val tmp = File.createTempFile("wheel", null, root)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                DigestInputStream(fetch(url), digest).use { tmp.replaceFrom(it) }
                require(digest.digest().joinToString("") { "%02x".format(it) } ==
                    item.getJSONObject("digests").getString("sha256"))
                return activate(name, tmp)
            } finally { tmp.delete() }
        }
        error("Нет совместимого pure Python wheel")
    }

    fun activate(name: String, file: File? = null): String {
        val match = requireNotNull(pattern.matchEntire(name)) { "Нужен py3-none-any.whl" }
        val dir = root.inside(match.groupValues[1].lowercase())
        val target = dir.inside(name)
        val deps = ZipFile(file ?: target).use { zip ->
            val meta = zip.entries().asSequence().first { it.name.endsWith(".dist-info/METADATA") }
            zip.getInputStream(meta).bufferedReader().useLines { lines ->
                lines.takeWhile { it.isNotBlank() }.filter { it.startsWith("Requires-Dist:") }.joinToString("\n")
            }
        }
        if (file != null) file.inputStream().use { target.replaceFrom(it) }
        dir.resolve("active").replaceFrom(name.byteInputStream())
        return "$name\n$deps"
    }
}
