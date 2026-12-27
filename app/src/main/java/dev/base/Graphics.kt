package dev.base

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlin.math.max

fun File.thumbnail(): Bitmap? {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, size)
    size.inSampleSize = 1
    while (max(size.outWidth,size.outHeight) / size.inSampleSize > 768) size.inSampleSize *= 2
    size.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(path,size)
}
val imageTypes = setOf("png","jpg","jpeg","webp","bmp","gif")

val modelTypes = setOf("glb","gltf")

fun Context.installThree(folder: File) {
    val target = folder.inside("lib/three")
    require(!target.exists()) { "lib/three уже существует" }
    val parent = target.parentFile!!
    parent.mkdirs()
    val stage = Files.createTempDirectory(parent.toPath(), "three-").toFile()
    try {
        for (name in listOf("three.js","three.LICENSE.txt")) {
            assets.open("graphics/$name").use { stage.inside(name).replaceFrom(it) }
        }
        Files.move(stage.toPath(), target.toPath(), ATOMIC_MOVE)
    } finally { stage.deleteRecursively() }
}
