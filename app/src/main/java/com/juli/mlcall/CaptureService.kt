package com.juli.mlcall

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private lateinit var tts: TextToSpeech
    private var ttsReady = false
    private var overlay: TextView? = null
    private lateinit var wm: WindowManager

    private val thread = HandlerThread("scan").apply { start() }
    private val bg = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val engine = CallEngine()
    @Volatile private var busy = false
    @Volatile private var running = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotif()
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra("data", Intent::class.java) else @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) { tts.language = Locale("id", "ID"); ttsReady = true } }
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        showOverlay()

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data).also {
            it.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, main) // wajib di Android 14+
        }

        val dm = resources.displayMetrics
        val w = dm.widthPixels / 2
        val h = dm.heightPixels / 2
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        display = projection!!.createVirtualDisplay(
            "mlcall", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, bg
        )
        running = true
        bg.post(scanLoop)
        return START_NOT_STICKY
    }

    private val scanLoop = object : Runnable {
        override fun run() {
            if (!running) return
            if (!busy) scanOnce()
            bg.postDelayed(this, Config.SCAN_INTERVAL_MS)
        }
    }

    private fun scanOnce() {
        val img = reader?.acquireLatestImage() ?: return
        val bmp: Bitmap
        try {
            val p = img.planes[0]
            val pad = (p.rowStride - p.pixelStride * img.width) / p.pixelStride
            val full = Bitmap.createBitmap(img.width + pad, img.height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(p.buffer)
            val x = (Config.TIMER_L * img.width).toInt()
            val y = (Config.TIMER_T * img.height).toInt()
            val cw = ((Config.TIMER_R - Config.TIMER_L) * img.width).toInt()
            val ch = ((Config.TIMER_B - Config.TIMER_T) * img.height).toInt()
            val crop = Bitmap.createBitmap(full, x, y, cw.coerceAtLeast(1), ch.coerceAtLeast(1))
            // Perbesar supaya OCR lebih akurat
            bmp = Bitmap.createScaledBitmap(crop, crop.width * 3, crop.height * 3, true)
        } finally { img.close() }

        busy = true
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { res ->
                parseTime(res.text)?.let { sec ->
                    engine.onGameTime(sec, SystemClock.elapsedRealtime())?.let { say(it) }
                    main.post { overlay?.text = "⏱ %d:%02d".format(sec / 60, sec % 60) }
                }
            }
            .addOnCompleteListener { busy = false }
    }

    /** Ambil pola mm:ss dari teks OCR. */
    private fun parseTime(raw: String): Int? {
        val m = Regex("(\\d{1,2})\\s*[:.]\\s*(\\d{2})").find(raw) ?: return null
        val mm = m.groupValues[1].toInt()
        val ss = m.groupValues[2].toInt()
        if (ss > 59 || mm > 60) return null
        return mm * 60 + ss
    }

    private fun say(text: String) {
        main.post { overlay?.text = text }
        if (ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "call")
    }

    private fun showOverlay() {
        overlay = TextView(this).apply {
            text = "ML Call aktif"; setTextColor(Color.WHITE); textSize = 16f
            setBackgroundColor(0x99000000.toInt()); setPadding(24, 12, 24, 12)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 80 }
        wm.addView(overlay, lp)
    }

    private fun startForegroundNotif() {
        val ch = "mlcall"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ch, "ML Call", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, ch)
            .setContentTitle("ML Call berjalan").setSmallIcon(android.R.drawable.ic_media_play).build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    override fun onDestroy() {
        running = false
        display?.release(); reader?.close(); projection?.stop()
        overlay?.let { runCatching { wm.removeView(it) } }
        if (ttsReady) tts.shutdown()
        recognizer.close(); thread.quitSafely()
        super.onDestroy()
    }
}
