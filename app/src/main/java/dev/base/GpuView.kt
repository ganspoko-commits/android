package dev.base

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import java.util.concurrent.Executors

/** A single worker owns the wgpu device, EGL context and native window, in that order of use. */
class GpuView(context: Context, private val code: String, private val backend: Int,
              private val vertices: Int, private val instances: Int,
              private val report: (GpuView,String) -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {
    companion object { init { System.loadLibrary("base_core") } }

    private external fun render(surface: Surface, source: String?, mode: Int, w: Int, h: Int,
        time: Float, delta: Float, x: Float, y: Float, pressed: Float, vertices: Int, instances: Int): String?
    private external fun releaseGpu()

    private val worker = Executors.newSingleThreadExecutor()
    private var target: Surface? = null
    private var running = false
    private var pending = false
    private var closed = false
    private var initial = true
    private var last = 0L
    private var elapsed = 0f
    private var x = 0.5f
    private var y = 0.5f
    private var pressed = 0f
    private val next = Runnable { drawFrame() }

    init {
        surfaceTextureListener = this
        contentDescription = "Native GPU"
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        x = (event.x / width.coerceAtLeast(1)).coerceIn(0f,1f)
        y = (event.y / height.coerceAtLeast(1)).coerceIn(0f,1f)
        pressed = if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP) 0f else 1f
        return true
    }

    fun active(value: Boolean) {
        running = value
        last = 0
        removeCallbacks(next)
        if (value && !closed) postOnAnimation(next)
    }

    private fun drawFrame() {
        val surface = target ?: return
        if (!running || closed || pending || width <= 0 || height <= 0) return
        pending = true
        val now = System.nanoTime()
        val dt = if (last == 0L) 0f else ((now-last)*1e-9f).coerceIn(0f,0.1f)
        last = now
        elapsed += dt
        val t = elapsed
        val w = width
        val h = height
        val px = x
        val py = y
        val down = pressed
        val src = if (initial) code else null
        initial = false
        worker.execute {
            val result = runCatching { render(surface,src,backend,w,h,t,dt,px,py,down,vertices,instances) }
                .getOrElse { "ERR $it" }
            post {
                pending = false
                if (closed) return@post
                if (target === surface && result != null) report(this,result)
                if (running && !closed) postOnAnimation(next)
            }
        }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        if (closed) return
        target = Surface(texture)
        initial = true
        active(true)
    }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        if (running) postOnAnimation(next)
    }
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        active(false)
        val old = target
        target = null
        if (old == null) return true
        // Keep the texture alive until any in-flight native frame has finished.
        worker.execute {
            try { releaseGpu() } finally { old.release(); texture.release() }
        }
        if (closed) worker.shutdown()
        return false
    }

    fun stop() {
        closed = true
        active(false)
        if (target == null) worker.shutdown()
    }
}
