package dev.base

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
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

fun Context.installBuiltin(folder:File, item:Builtin) {
    item.install(folder) { assets.open("graphics/$it") }
}
