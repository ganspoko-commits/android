package dev.base

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import java.util.concurrent.Executors

fun Context.sizeText(bytes:Long):String = Formatter.formatShortFileSize(this,bytes)

data class MemorySample(val pss:Long,val heap:Long,val heapLimit:Long,val nativeHeap:Long,
                        val available:Long,val total:Long,val low:Boolean) {
    fun summary(c:Context) = "Base PSS " + c.sizeText(pss) + "   ·   Доступно " +
        c.sizeText(available) + if (low) "  ⚠" else ""
    fun detail(c:Context) = listOf(
        "Процесс Base (PSS) · " + c.sizeText(pss),
        "Куча JVM · " + c.sizeText(heap) + " из " + c.sizeText(heapLimit),
        "Нативная куча · " + c.sizeText(nativeHeap),
        "Телефон · доступно " + c.sizeText(available) + " из " + c.sizeText(total),
        if (low) "Android сообщает о нехватке памяти" else "Сигнала нехватки памяти нет"
    ).joinToString("\n")
}

fun Context.memorySample():MemorySample {
    val info = ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java).getMemoryInfo(info)
    val rt = Runtime.getRuntime()
    return MemorySample(Debug.getPss()*1024L,rt.totalMemory()-rt.freeMemory(),rt.maxMemory(),
        Debug.getNativeHeapAllocatedSize(),info.availMem,info.totalMem,info.lowMemory)
}

class MemoryMeter(context:Context, private val display:(MemorySample)->Unit) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var generation = 0L
    private val tick = Runnable { sample() }

    private fun sample() {
        val token = generation
        worker.execute {
            val value = runCatching { app.memorySample() }.getOrNull()
            main.post {
                if (generation == token) {
                    if (value != null) display(value)
                    main.postDelayed(tick,2500)
                }
            }
        }
    }

    fun active(on:Boolean) {
        generation++
        main.removeCallbacks(tick)
        if (on && !worker.isShutdown) sample()
    }

    fun close() {
        active(false)
        worker.shutdownNow()
    }
}
