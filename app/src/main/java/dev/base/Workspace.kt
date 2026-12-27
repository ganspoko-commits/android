package dev.base

import java.io.File
import java.nio.file.Files

data class Location(val path: String, val line: Int, val sample: String, val column: Int = 0) {
    override fun toString() = "$path:$line\n$sample"
}

fun File.visibleChildren() = listFiles().orEmpty().filter {
    it.name != ".git" && !Files.isSymbolicLink(it.toPath())
}.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name })

private val textTypes = setOf("js","mjs","cjs","ts","tsx","jsx","json","html","htm","css","svg","xml",
    "py","pyi","rs","kt","kts","java","c","cpp","h","sh","txt","md","yaml","yml","toml","ini","cfg",
    "csv","glsl","frag","vert","wgsl","lua","sql","gradle","gltf","properties","obj","mtl","gd","wat")

/** Resume with the next line, keeping no open descriptor between result pages. */
class ProjectSearch(private val root: File, private val term: String) {
    private val files = root.walkTopDown().onEnter {
        it.name != ".git" && !Files.isSymbolicLink(it.toPath())
    }.filter { !Files.isSymbolicLink(it.toPath()) && it.isFile &&
        (it.extension.lowercase() in textTypes || it.extension.isEmpty()) }.iterator()
    private var current: File? = null
    private var offset = 0
    var more = true
        private set

    fun page(size: Int = 60): List<Location> {
        require(term.isNotBlank() && size > 0)
        val results = ArrayList<Location>()
        while (current != null || files.hasNext()) {
            val file = current ?: files.next()
            current = file
            val path = file.relativeTo(root).invariantSeparatorsPath
            file.bufferedReader().use { reader ->
                var number = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if ('\u0000' in line) break
                    if (++number <= offset) continue
                    val at = line.indexOf(term,ignoreCase=true)
                    if (at < 0) continue
                    results.add(Location(path,number,line.drop((at-30).coerceAtLeast(0)).take(130).trim(),at))
                    if (results.size == size) {
                        offset = number
                        return results
                    }
                }
            }
            current = null
            offset = 0
        }
        more = false
        return results
    }
}

private val trace = Regex("""File "([^"]+)", line (\d+)""")
private val web = Regex("""^\[(?:ERROR|WARNING)] (.+?):(\d+) · """)
fun locations(root: File, log: String): List<Location> = log.lineSequence().mapNotNull { line ->
    val match = web.find(line) ?: trace.find(line) ?: return@mapNotNull null
    val path = match.groupValues[1].removePrefix(root.path + "/").removePrefix(root.canonicalPath + "/")
    val number = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
    if (number <= 0 || runCatching { root.inside(path).isFile }.getOrDefault(false).not()) return@mapNotNull null
    Location(path,number,line.trim().take(160))
}.toList().asReversed().distinctBy { it.path to it.line }

private val words = mapOf(
    "python" to "and as assert async await break class continue def elif else except False finally for from if import in is lambda None not or pass raise return True try while with yield print range input len enumerate isinstance self str int float dict list base_core base_bridge",
    "javascript" to "async await break case catch class const continue default document else export false fetch finally for function if import let new null of return switch this throw true try typeof undefined var while window console log requestAnimationFrame addEventListener querySelector WebAssembly Promise",
    "markup" to "html head body style script title canvas div class id src href button input meta viewport",
    "kotlin" to "fun val var class interface return private override suspend import package object when else null true false"
)
private val identifier = Regex("""[\p{L}_$][\p{L}\p{N}_$]*""")
fun proposals(code: String, mode: String, prefix: String): List<String> {
    if (prefix.isEmpty()) return emptyList()
    return (words[mode].orEmpty().split(' ').asSequence() + identifier.findAll(code).map { it.value })
        .filter { it.length > prefix.length && it.startsWith(prefix,true) }.distinct().sorted().toList()
}
