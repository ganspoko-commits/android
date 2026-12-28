package dev.base

import java.io.File
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.util.PriorityQueue

data class SizedFile(val path:String,val bytes:Long)
data class StorageReport(val count:Long,val bytes:Long,val largest:List<SizedFile>,val skipped:Long)

fun storageReport(root:File):StorageReport {
    val base = root.toPath()
    require(Files.isDirectory(base,LinkOption.NOFOLLOW_LINKS)) { "Папка проекта недоступна" }
    val largest = PriorityQueue(compareBy<SizedFile> { it.bytes }.thenByDescending { it.path })
    var total = 0L
    var count = 0L
    var skipped = 0L
    Files.walkFileTree(base,object:SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir:Path,attrs:BasicFileAttributes):FileVisitResult =
            if (dir != base && dir.fileName.toString() == ".git") FileVisitResult.SKIP_SUBTREE
            else FileVisitResult.CONTINUE

        override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult {
            if (attrs.isRegularFile && file.fileName.toString() != ".git") {
                count++
                total += attrs.size()
                if (largest.size < 10 || attrs.size() >= largest.peek().bytes) {
                    largest.add(SizedFile(base.relativize(file).toString(),attrs.size()))
                    if (largest.size > 10) largest.remove()
                }
            }
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file:Path,exc:java.io.IOException):FileVisitResult {
            skipped++
            return FileVisitResult.CONTINUE
        }
    })
    return StorageReport(count,total,largest.toList().sortedWith(
        compareByDescending<SizedFile> { it.bytes }.thenBy { it.path }),skipped)
}

private val indexName = Regex("[0-9a-f]{64}[.]idx")
fun File.lineIndexes():List<File> {
    if (!Files.isDirectory(toPath(),LinkOption.NOFOLLOW_LINKS)) return emptyList()
    return listFiles().orEmpty().filter {
        indexName.matches(it.name) && Files.isRegularFile(it.toPath(),LinkOption.NOFOLLOW_LINKS)
    }
}

fun File.clearIndexes():Long = lineIndexes().sumOf {
    val bytes = it.length()
    check(it.delete()) { "Не удалось удалить индекс " + it.name }
    bytes
}
