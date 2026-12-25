package com.changan.carctrl.gl

import com.changan.carctrl.SxLog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView

/**
 * 原生 3D 视图：SurfaceView + 自建 EGL（内核在 cpp/sx_gl.cpp + sx_gltf.cpp）。
 * 模型从 assets 读 GLB，渲染在独立线程连续跑；UI 线程只处理手势。
 */
class SxGlView(
    context: Context,
    private val modelPath: String? = "3D/C281.glb",
    initialPaint: Int? = null,
    private val bgCenter: Int = 0xF6F7FA,
    private val bgEdge: Int = 0xD8DEE8,
    private val shadow: Float = 1f
) : SurfaceView(context), SurfaceHolder.Callback {

    private var renderThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var paintColor: Int = initialPaint ?: -1
    @Volatile private var openMask: Int = -1
    @Volatile private var mirrorFolded: Boolean = false
    @Volatile private var plateText: String? = null
    private var lastX = 0f
    private var lastY = 0f

    init {
        holder.addCallback(this)
        setWillNotDraw(false)
        applyBackground()
        if (initialPaint != null) applyPaint(initialPaint)
    }

    private fun applyBackground() {
        nativeSetBackground(
            ((bgCenter shr 16) and 0xFF) / 255f,
            ((bgCenter shr 8) and 0xFF) / 255f,
            (bgCenter and 0xFF) / 255f,
            ((bgEdge shr 16) and 0xFF) / 255f,
            ((bgEdge shr 8) and 0xFF) / 255f,
            (bgEdge and 0xFF) / 255f,
            shadow
        )
    }

    /** 车漆：ARGB / RGB 都吃，传 -1 恢复模型原色 */
    fun setPaint(color: Int) {
        paintColor = color
        applyPaint(color)
    }

    private fun applyPaint(color: Int) {
        if (color < 0) {
            nativeSetPaint(1f, 1f, 1f, false)
            return
        }
        nativeSetPaint(
            ((color shr 16) and 0xFF) / 255f,
            ((color shr 8) and 0xFF) / 255f,
            (color and 0xFF) / 255f,
            true
        )
    }

    /**
     * 可动件开合：车位掩码 0~3=左前/右前/左后/右后门，4=尾门，5~8=对应车窗。
     * 与车况联动时就按 doorsOpen/windowsOpen/trunkOpen 拼这个 mask 传进来。
     */
    fun setOpen(mask: Int) {
        if (mask == openMask) return
        openMask = mask
        nativeSetOpen(mask)
    }

    /** 后视镜：车辆上锁时合起，解锁时展开 */
    fun setMirrorFold(folded: Boolean) {
        if (folded == mirrorFolded) return
        mirrorFolded = folded
        nativeSetMirrorFold(folded)
    }

    /**
     * 车牌：把号牌画成一张「蓝底白字」的位图，贴到车模前后保险杠的牌照位上。
     * 传 null / 空串就撤掉贴片。
     */
    fun setPlate(text: String?) {
        if (text.isNullOrBlank()) {
            plateText = null
            nativeSetPlatePixels(null, 0, 0)
            return
        }
        if (text == plateText) return
        plateText = text
        val w = 620
        val h = 197   // 440×140mm 的等比放大，纹理与贴片同比例，号牌数字不会被裁掉
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF1B4FA8.toInt())
        p.style = Paint.Style.STROKE
        p.strokeWidth = 11f
        p.color = 0xFFFFFFFF.toInt()
        c.drawRect(8f, 8f, (w - 8).toFloat(), (h - 8).toFloat(), p)
        p.style = Paint.Style.FILL
        p.color = 0xFFFFFFFF.toInt()
        p.typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        p.textAlign = Paint.Align.CENTER
        // 先按高度定字号，再按实际字宽收紧，保证整串号牌都落在牌面内
        p.textSize = h * 0.66f
        val limit = w * 0.86f
        val tw = p.measureText(text)
        if (tw > limit) p.textSize = p.textSize * (limit / tw)
        val baseline = h / 2f - (p.descent() + p.ascent()) / 2f
        c.drawText(text, w / 2f, baseline, p)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        nativeSetPlatePixels(px, w, h)
    }

    override fun surfaceCreated(h: SurfaceHolder) {
        nativeSetAssetManager(context.assets)
        nativeSetWindow(h.surface)
        running = true
        renderThread = Thread({
            modelPath?.let { path ->
                val err = nativeLoadModel(path)
                if (err != null) SxLog.e("sxgl", "模型加载失败：$err ($path)") else SxLog.i("sxgl", "模型已载入：$path")
            }
            if (openMask >= 0) nativeSetOpen(openMask)
            if (mirrorFolded) nativeSetMirrorFold(true)
            // Surface 重建（切页/锁屏）后纹理可能已随上下文重建丢失，重传一次号牌
            plateText?.let { t ->
                plateText = null
                setPlate(t)
            }
            var last = System.nanoTime()
            while (running) {
                val now = System.nanoTime()
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                nativeRender(dt)
                try {
                    Thread.sleep(16L)
                } catch (e: InterruptedException) {
                    break
                }
            }
        }, "sx-gl-render").apply { isDaemon = true; start() }
    }

    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
        nativeResize(width, height)
    }

    override fun surfaceDestroyed(h: SurfaceHolder) {
        // 先把渲染线程停干净，再交还 surface；顺序反了会往已销毁的窗口继续画（SIGSEGV）
        running = false
        renderThread?.join(2000)
        renderThread = null
        nativeSetWindow(null)
    }

    override fun onDetachedFromWindow() {
        running = false
        renderThread?.join(2000)
        renderThread = null
        nativeSetWindow(null)
        nativeRelease()
        super.onDetachedFromWindow()
    }

    /** 视角旋转：由 Compose 层统一接收拖动并调用（这样父级滚动列表不会被一起拖动） */
    fun rotateBy(dx: Float, dy: Float) {
        if (dx != 0f || dy != 0f) nativeTouch(dx, dy)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 触摸统一交给 Compose 的 pointerInput（见 StatusPage），这里不再消费，
        // 否则事件会被 SurfaceView 和页面滚动同时处理：上下拖车模时整页跟着滚
        return false
    }

    fun release() {
        running = false
        renderThread?.join(500)
        renderThread = null
        nativeRelease()
    }

    private external fun nativeSetWindow(surface: android.view.Surface?)
    private external fun nativeSetAssetManager(assets: android.content.res.AssetManager)
    private external fun nativeSetPaint(r: Float, g: Float, b: Float, on: Boolean)
    private external fun nativeSetOpen(mask: Int)
    private external fun nativeSetMirrorFold(folded: Boolean)
    private external fun nativeSetPlatePixels(pixels: IntArray?, w: Int, h: Int)
    private external fun nativeSetBackground(
        cr: Float, cg: Float, cb: Float,
        er: Float, eg: Float, eb: Float,
        shadow: Float
    )
    private external fun nativeLoadModel(path: String): String?
    private external fun nativeModelReady(): Boolean
    private external fun nativeResize(width: Int, height: Int)
    private external fun nativeRender(dtSeconds: Float)
    private external fun nativeTouch(dx: Float, dy: Float)
    private external fun nativeRelease()

    companion object {
        init {
            System.loadLibrary("sxgl")
        }
    }
}
