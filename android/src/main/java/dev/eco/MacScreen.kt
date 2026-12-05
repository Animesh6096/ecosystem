package dev.eco

import android.app.Activity
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlin.math.hypot
import org.json.JSONObject

/**
 * The phone as the Mac's extra monitor (mac/Sources/Display.swift): full screen, landscape. Own socket, AES-GCM with the
 * one-time key from the paired link (nonce = direction byte + counter). Says its size, then decodes H.264 into a
 * SurfaceView. Touches go back: tap = click, drag = drag, two fingers = scroll, two-finger tap = right click.
 * Back gesture or socket closed = done (the Mac removes the monitor).
 */
class MacScreen : Activity(), SurfaceHolder.Callback {
    private lateinit var key: SecretKeySpec
    private lateinit var view: SurfaceView
    private var sock: Socket? = null
    private var out: DataOutputStream? = null
    private val writer = Executors.newSingleThreadExecutor()
    @Volatile private var codec: MediaCodec? = null
    private var nt = 0L
    private var nr = 0L

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        key = SecretKeySpec(intent.getStringExtra("k")!!.unb64(), "AES")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        window.setDecorFitsSystemWindows(false)
        view = SurfaceView(this).also { it.holder.addCallback(this); setContentView(it) }
        window.insetsController?.run { hide(WindowInsets.Type.systemBars()); systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
    }

    override fun surfaceCreated(h: SurfaceHolder) { thread { run(h.surface) } }
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {}
    override fun surfaceDestroyed(h: SurfaceHolder) = finish()

    override fun onDestroy() {
        super.onDestroy()
        codec?.let { codec = null; runCatching { it.stop(); it.release() } }
        runCatching { sock?.close() }
        writer.shutdown()
    }

    private fun gcm(mode: Int, dir: Int, n: Long, d: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding")
        .run { init(mode, key, GCMParameterSpec(128, ByteBuffer.allocate(12).put(3, dir.toByte()).putLong(4, n).array())); doFinal(d) }

    private fun send(m: JSONObject) = runCatching { writer.execute { runCatching {
        val b = gcm(Cipher.ENCRYPT_MODE, 1, nt++, m.toString().toByteArray())
        out!!.run { writeInt(b.size); write(b); flush() }
    } } }

    private fun run(surface: Surface) {
        runCatching {
            val r = windowManager.maximumWindowMetrics.bounds
            val w = maxOf(r.width(), r.height()) and 1.inv()
            val h = minOf(r.width(), r.height()) and 1.inv()
            val s = Socket().apply { tcpNoDelay = true; connect(InetSocketAddress(intent.getStringExtra("host"), intent.getIntExtra("port", 0)), 5000) }
            sock = s; out = DataOutputStream(s.getOutputStream().buffered())
            send(JSONObject().put("w", w).put("h", h))
            val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            c.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply { setInteger(MediaFormat.KEY_LOW_LATENCY, 1) }, surface, null, 0)
            c.start(); codec = c
            thread { // show each frame as soon as it's decoded
                val info = MediaCodec.BufferInfo()
                runCatching { while (codec === c) c.dequeueOutputBuffer(info, 20_000).let { if (it >= 0) c.releaseOutputBuffer(it, true) } }
            }
            val inp = DataInputStream(s.getInputStream().buffered(1 shl 16))
            while (true) { // [type 0: SPS+PPS | type 1: 8-byte pts µs + Annex B frame]
                val d = gcm(Cipher.DECRYPT_MODE, 0, nr++, ByteArray(inp.readInt()).also(inp::readFully))
                val config = d[0] == 0.toByte()
                val off = if (config) 1 else 9
                var i: Int
                do i = c.dequeueInputBuffer(20_000) while (i < 0)
                c.getInputBuffer(i)!!.put(d, off, d.size - off)
                c.queueInputBuffer(i, 0, d.size - off, if (config) 0 else ByteBuffer.wrap(d, 1, 8).long, if (config) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0)
            }
        }.onFailure { android.util.Log.i("eco", "mac screen ended", it) }
        runOnUiThread { finish() }
    }

    private var x0 = 0f
    private var y0 = 0f
    private var pressed = false // mouse button down on the Mac (sent once a finger moves past slop, or on tap)
    private var multi = false // two-finger gesture: scroll, or right click if it never moved
    private var travel = 0f // two-finger movement so far: past slop = scroll, not right click
    private var rebase = true
    private var cx = 0f
    private var cy = 0f
    private val slop by lazy { ViewConfiguration.get(this).scaledTouchSlop.toFloat() }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val vw = view.width.toFloat()
        val vh = view.height.toFloat()
        fun ev(a: String, x: Float, y: Float, dx: Float = 0f, dy: Float = 0f) =
            send(JSONObject().put("a", a).put("x", (x / vw).toDouble()).put("y", (y / vh).toDouble()).put("dx", (dx / vw).toDouble()).put("dy", (dy / vh).toDouble()))
        val mx = (0 until e.pointerCount).map { e.getX(it) }.average().toFloat()
        val my = (0 until e.pointerCount).map { e.getY(it) }.average().toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; pressed = false; multi = false; travel = 0f }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> { if (!pressed) multi = true; rebase = true }
            MotionEvent.ACTION_MOVE -> when {
                multi && rebase -> { cx = mx; cy = my; rebase = false }
                multi -> { if (hypot(mx - cx, my - cy) > 0.5f) { travel += hypot(mx - cx, my - cy); ev("scroll", mx, my, mx - cx, my - cy); cx = mx; cy = my } }
                else -> {
                    if (!pressed && hypot(e.x - x0, e.y - y0) > slop) { ev("down", x0, y0); pressed = true }
                    if (pressed) ev("move", e.x, e.y)
                }
            }
            MotionEvent.ACTION_UP -> if (multi) { if (travel < slop) ev("right", x0, y0) } else { if (!pressed) ev("down", e.x, e.y); ev("up", e.x, e.y) }
            MotionEvent.ACTION_CANCEL -> if (pressed) ev("up", e.x, e.y)
        }
        return true
    }
}
