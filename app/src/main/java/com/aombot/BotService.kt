package com.aombot

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import kotlin.random.Random

/** Foreground service: screen capture, floating control bar and the bot loop. */
class BotService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "com.aombot.STOP"
        private const val CHANNEL = "aombot"
        private const val NOTIF_ID = 7

        @Volatile var instance: BotService? = null
        val isCapturing get() = instance?.projection != null
        val isRunning get() = instance?.engine != null
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var imageThread: HandlerThread
    private var projection: MediaProjection? = null
    private var vDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var screenW = 0
    private var screenH = 0
    private var dpi = 0
    private var cached: Bitmap? = null
    private val frameLock = Any()

    private var wm: WindowManager? = null
    private var bar: LinearLayout? = null
    private var barParams: WindowManager.LayoutParams? = null
    private var playBtn: TextView? = null
    private var statusTxt: TextView? = null

    @Volatile private var engine: Engine? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        imageThread = HandlerThread("capture").also { it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (projection == null) {
            val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
            @Suppress("DEPRECATION")
            val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
                intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else intent?.getParcelableExtra(EXTRA_DATA)
            if (code != Activity.RESULT_OK || data == null) {
                BotLog.add("Screen capture was not allowed")
                stopSelf()
                return START_NOT_STICKY
            }
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mpm.getMediaProjection(code, data)
            if (mp == null) {
                BotLog.add("Could not start screen capture")
                stopSelf()
                return START_NOT_STICKY
            }
            projection = mp
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    main.post { stopSelf() }
                }
            }, main)
            setupCapture()
            showBar()
            BotLog.add("Screen capture started (${screenW}x$screenH)")
        }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "AoEM Helper", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BotService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("AoEM Helper is ready")
            .setContentText("Use the floating bar to start or stop")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    // ---------- Screen capture ----------

    @Suppress("DEPRECATION")
    private fun readScreenSize() {
        val dm = DisplayMetrics()
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        d.getRealMetrics(dm)
        screenW = dm.widthPixels
        screenH = dm.heightPixels
        dpi = dm.densityDpi
    }

    @SuppressLint("WrongConstant")
    private fun setupCapture() {
        readScreenSize()
        val r = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        reader = r
        vDisplay = projection?.createVirtualDisplay(
            "aombot", screenW, screenH, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, Handler(imageThread.looper)
        )
    }

    @SuppressLint("WrongConstant")
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val d = vDisplay ?: return
        val oldW = screenW
        val oldH = screenH
        readScreenSize()
        if (oldW == screenW && oldH == screenH) return
        synchronized(frameLock) {
            val old = reader
            val r = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
            d.resize(screenW, screenH, dpi)
            d.surface = r.surface
            reader = r
            cached = null
            old?.close()
        }
        BotLog.add("Screen rotated: ${screenW}x$screenH")
    }

    /** Latest screen image, or null if none yet. */
    fun grab(): Bitmap? = synchronized(frameLock) {
        val r = reader ?: return null
        val img = try { r.acquireLatestImage() } catch (e: Exception) { null }
        if (img != null) {
            try {
                val plane = img.planes[0]
                val ps = plane.pixelStride
                val rs = plane.rowStride
                val w = img.width
                val h = img.height
                val bw = rs / ps
                val tmp = Bitmap.createBitmap(bw, h, Bitmap.Config.ARGB_8888)
                val buf = plane.buffer
                val need = bw * h * 4
                if (buf.remaining() >= need) {
                    tmp.copyPixelsFromBuffer(buf)
                } else {
                    // Last row is sometimes not padded: copy into a full-size buffer.
                    val full = java.nio.ByteBuffer.allocate(need)
                    full.put(buf)
                    full.rewind()
                    tmp.copyPixelsFromBuffer(full)
                }
                cached = if (bw == w) tmp else Bitmap.createBitmap(tmp, 0, 0, w, h).also { tmp.recycle() }
            } catch (e: Exception) {
                BotLog.add("Frame error: ${e.message}")
            } finally {
                img.close()
            }
        }
        cached
    }

    // ---------- Floating bar ----------

    private fun button(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTextColor(Color.WHITE)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun showBar() {
        if (bar != null) return
        val w = getSystemService(WindowManager::class.java)
        wm = w
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(190, 20, 20, 20)); cornerRadius = dp(18).toFloat()
            }
        }
        val drag = button("≡") {}
        val play = button("▶") { toggleEngine() }
        val cam = button("📷") { captureTemplate() }
        val close = button("✕") { stopSelf() }
        val status = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(200, 230, 200))
            maxWidth = dp(170)
            maxLines = 2
            setPadding(dp(4), 0, dp(10), 0)
            text = "Ready"
        }
        layout.addView(drag); layout.addView(play); layout.addView(cam); layout.addView(status); layout.addView(close)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(60) }

        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        drag.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y }
                MotionEvent.ACTION_MOVE -> {
                    p.x = ox + (e.rawX - sx).toInt(); p.y = oy + (e.rawY - sy).toInt()
                    runCatching { w.updateViewLayout(layout, p) }
                }
            }
            true
        }
        try {
            w.addView(layout, p)
        } catch (e: Exception) {
            BotLog.add("Can't show floating bar: allow 'Display over other apps'")
            return
        }
        bar = layout; barParams = p; playBtn = play; statusTxt = status
    }

    fun status(msg: String) {
        main.post { statusTxt?.text = msg }
    }

    private fun updatePlay() = main.post { playBtn?.text = if (engine != null) "⏸" else "▶" }

    // ---------- Template capture ----------

    private fun captureTemplate() {
        stopEngine()
        bar?.visibility = View.INVISIBLE
        main.postDelayed({
            Thread {
                var bmp: Bitmap? = null
                for (i in 0 until 6) {   // give the screen time to redraw without the bar
                    bmp = grab()
                    if (bmp != null) break
                    Thread.sleep(150)
                }
                Thread.sleep(150)
                bmp = grab() ?: bmp
                val file = File(cacheDir, "capture.png")
                val shot = bmp
                val ok = shot != null && runCatching {
                    FileOutputStream(file).use { out -> shot.compress(Bitmap.CompressFormat.PNG, 100, out) }
                }.isSuccess
                main.post {
                    bar?.visibility = View.VISIBLE
                    if (!ok) { status("No screen image yet, try again"); return@post }
                    startActivity(Intent(this, CropActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(CropActivity.EXTRA_PATH, file.absolutePath))
                }
            }.start()
        }, 450)
    }

    // ---------- Bot loop ----------

    private fun toggleEngine() {
        if (engine != null) { stopEngine(); return }
        if (TapService.instance == null) {
            status("Turn on Accessibility for AoEM Helper first")
            return
        }
        val cfg = Store.load(this)
        val pkg = TapService.currentPackage
        if (pkg.isNotEmpty() && pkg != packageName) {
            cfg.gamePackage = pkg
            Store.save(this, cfg)
        }
        val e = Engine()
        engine = e
        e.start()
        @Suppress("DEPRECATION")
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "aombot:run").also { it.acquire(6 * 60 * 60 * 1000L) }
        BotLog.add("Bot started (game: ${cfg.gamePackage.ifEmpty { "any app" }})")
        status("Running")
        updatePlay()
    }

    private fun stopEngine() {
        val e = engine ?: return
        engine = null
        e.running = false
        e.interrupt()
        runCatching { wakeLock?.release() }
        wakeLock = null
        BotLog.add("Bot stopped")
        status("Stopped")
        updatePlay()
    }

    private class Abort(msg: String) : Exception(msg)

    private inner class Engine : Thread("bot") {
        @Volatile var running = true
        private val nextRun = HashMap<String, Long>()

        override fun run() {
            try {
                while (running) {
                    val cfg = Store.load(this@BotService)
                    if (cfg.tasks.none { it.enabled }) status("No task is switched on")
                    for (t in cfg.tasks) {
                        if (!running) break
                        if (!t.enabled) continue
                        if (System.currentTimeMillis() < (nextRun[t.name] ?: 0L)) continue
                        if (!gameInFront(cfg)) { status("Paused: game not on screen"); break }
                        runTask(t, cfg)
                        nextRun[t.name] = System.currentTimeMillis() + t.intervalMin.coerceAtLeast(1) * 60_000L
                    }
                    if (running) {
                        val soon = cfg.tasks.filter { it.enabled }.minOfOrNull { nextRun[it.name] ?: 0L } ?: 0L
                        val secs = ((soon - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
                        if (secs > 0) status("Waiting… next task in ${secs}s")
                        Thread.sleep(1000)
                    }
                }
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                BotLog.add("Bot error: ${e.message}")
                status("Error: ${e.message}")
                main.post { if (engine === this) stopEngine() }
            }
        }

        private fun gameInFront(cfg: Config): Boolean {
            if (cfg.gamePackage.isEmpty()) return true
            val cur = TapService.currentPackage
            return cur.isEmpty() || cur == cfg.gamePackage
        }

        private fun pause(ms: Int) {
            if (ms <= 0) return
            val jitter = (ms * 0.2).toInt()
            Thread.sleep((ms + Random.nextInt(-jitter, jitter + 1)).toLong().coerceAtLeast(50))
        }

        private fun tap(x: Int, y: Int) {
            val svc = TapService.instance ?: throw Abort("Accessibility service is off")
            svc.tap(x + Random.nextInt(-3, 4).toFloat(), y + Random.nextInt(-3, 4).toFloat())
        }

        private fun runTask(t: BotTask, cfg: Config) {
            status("${t.name}…")
            BotLog.add("▶ ${t.name}")
            try {
                t.steps.forEachIndexed { i, s ->
                    if (!running) return
                    val ok = runStep(s, cfg)
                    if (!ok && !s.optional) throw Abort("step ${i + 1} (${s.summary()}) not found")
                }
                BotLog.add("✔ ${t.name} done")
            } catch (a: Abort) {
                BotLog.add("✖ ${t.name}: ${a.message}")
                cleanup(cfg)
            }
        }

        private fun runStep(s: Step, cfg: Config): Boolean {
            when (s.type) {
                StepType.WAIT -> { pause(s.waitMs); return true }
                StepType.BACK -> {
                    val ok = TapService.instance?.back() ?: false
                    pause(s.waitMs); return ok
                }
                StepType.TAP_POINT -> {
                    val bmp = grab()
                    val w = bmp?.width ?: screenW
                    val h = bmp?.height ?: screenH
                    tap((s.x * w).toInt(), (s.y * h).toInt())
                    pause(s.waitMs); return true
                }
                StepType.FIND_TAP -> {
                    val tpl = Template.load(Store.templateFile(this@BotService, s.template))
                    if (tpl == null) {
                        BotLog.add("  picture \"${s.template}\" not captured yet")
                        return false
                    }
                    val deadline = System.currentTimeMillis() + s.timeoutMs
                    var best = 0f
                    while (running) {
                        val bmp = grab()
                        if (bmp != null) {
                            val r = Matcher.find(Frame(bmp), tpl, s.threshold, cfg.colorTolerance)
                            if (r.score > best) best = r.score
                            if (r.found) {
                                BotLog.add("  tap ${s.template} (match ${pct(r.score)})")
                                tap(r.cx, r.cy)
                                pause(s.waitMs)
                                return true
                            }
                        }
                        if (System.currentTimeMillis() > deadline) break
                        Thread.sleep(350)
                    }
                    BotLog.add("  ${s.template} not seen (best ${pct(best)})")
                    return false
                }
            }
        }

        /** After a failed task, close any open window with pictures named close*. */
        private fun cleanup(cfg: Config) {
            val closers = Store.templateNames(this@BotService).filter { it.startsWith("close") }
                .mapNotNull { Template.load(Store.templateFile(this@BotService, it)) }
            if (closers.isEmpty()) return
            repeat(3) {
                if (!running) return
                val bmp = grab() ?: return
                val frame = Frame(bmp)
                val hit = closers.map { Matcher.find(frame, it, 0.82f, cfg.colorTolerance) }.firstOrNull { it.found }
                    ?: return
                tap(hit.cx, hit.cy)
                pause(900)
            }
        }

        private fun pct(f: Float) = "${(f * 100).toInt()}%"
    }

    override fun onDestroy() {
        stopEngine()
        bar?.let { b -> runCatching { wm?.removeView(b) } }
        bar = null
        runCatching { vDisplay?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        projection = null
        imageThread.quitSafely()
        instance = null
        BotLog.add("Screen capture stopped")
        super.onDestroy()
    }
}
