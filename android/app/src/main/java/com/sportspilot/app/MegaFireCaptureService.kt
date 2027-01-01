package com.sportspilot.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.ImageReader
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import java.io.File
import java.util.regex.Pattern
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class MegaFireCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var ocrDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var lastOcrAt = 0L
    private var lastDetectedNumber = -1
    private var lastDetectionSavedAt = 0L
    private var latestOcrLabel = "Esperando resultado reconocido"
    private var overlay: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            handler.post {
                projection = null
                stopCapture()
            }
        }
    }
    private val refresh = object : Runnable {
        override fun run() {
            val store = MegaFireStore(this@MegaFireCaptureService)
            val top = store.topNumbers(3)
            val spins = store.count()
            overlay?.text = "MEGA FIRE · ${spins} tiradas\nFrecuencia observada: " +
                top.joinToString("  ") { "${it.first} (${it.second})" } +
                "\nOCR: $latestOcrLabel\nFrecuencia ≠ predicción"
            handler.postDelayed(this, 5000)
        }
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopCapture(); return START_NOT_STICKY }
        if (intent?.action == ACTION_START) startCapture(intent)
        return START_NOT_STICKY
    }
    private fun startCapture(intent: Intent) {
        if (projection != null) return
        createChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIFICATION_ID, notification)
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA) as? Intent
        if (data == null) { stopSelf(); return }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            projection?.registerCallback(projectionCallback, handler)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels; val height = metrics.heightPixels; val density = metrics.densityDpi
            val dir = getExternalFilesDir("MegaFire") ?: filesDir
            if (!dir.exists()) dir.mkdirs()
            val output = File(dir, "mega-fire-${System.currentTimeMillis()}.mp4")
            val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            recorder = mr
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setOutputFile(output.absolutePath)
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            mr.setVideoEncodingBitRate(4_000_000); mr.setVideoFrameRate(24)
            mr.setVideoSize(width - (width % 2), height - (height % 2))
            mr.prepare()
            virtualDisplay = projection!!.createVirtualDisplay("SportsPilot-MegaFire-Recorder", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, mr.surface, null, handler)
            imageReader = ImageReader.newInstance(width, height, android.graphics.ImageFormat.YUV_420_888, 2).also { reader ->
                reader.setOnImageAvailableListener({ source -> processOcrFrame(source) }, handler)
            }
            ocrDisplay = projection!!.createVirtualDisplay("SportsPilot-MegaFire-OCR", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader!!.surface, null, handler)
            mr.start()
            showOverlay()
        } catch (_: Exception) { stopCapture() }
    }
    private fun processOcrFrame(source: ImageReader) {
        val image = try { source.acquireLatestImage() } catch (_: Exception) { null } ?: return
        val now = System.currentTimeMillis()
        if (now - lastOcrAt < 900L) { image.close(); return }
        lastOcrAt = now
        val input = try { InputImage.fromMediaImage(image, 0) } catch (_: Exception) { image.close(); return }
        recognizer.process(input)
            .addOnSuccessListener { result ->
                val candidate = findResultCandidate(result.text)
                if (candidate != null) {
                    val (number, confidence, label) = candidate
                    val timestamp = System.currentTimeMillis()
                    latestOcrLabel = "$number · ${(confidence * 100).toInt()}% · pendiente de confirmar"
                    if (number != lastDetectedNumber || timestamp - lastDetectionSavedAt > 15_000L) {
                        lastDetectedNumber = number
                        lastDetectionSavedAt = timestamp
                        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putInt(KEY_NUMBER, number).putFloat(KEY_CONFIDENCE, confidence.toFloat())
                            .putLong(KEY_TIMESTAMP, timestamp).putString(KEY_SOURCE_TEXT, label.take(120)).apply()
                    }
                }
            }
            .addOnFailureListener { latestOcrLabel = "OCR temporalmente no disponible" }
            .addOnCompleteListener { image.close() }
    }

    // Reject arbitrary digits from the betting layout; only accept explicitly labelled result lines.
    private fun findResultCandidate(text: String): Triple<Int, Double, String>? {
        val keyword = Regex("(?i)(últim[oa]|resultado|número ganador|ganador|last\\s+number|winning\\s+number|last\\s+result)")
        val numberPattern = Pattern.compile("(?<![0-9])([0-9]{1,2})(?![0-9])")
        for (line in text.lines()) {
            if (!keyword.containsMatchIn(line)) continue
            val matcher = numberPattern.matcher(line)
            val values = mutableListOf<Int>()
            while (matcher.find()) matcher.group(1)?.toIntOrNull()?.takeIf { it in 0..36 }?.let(values::add)
            val distinct = values.distinct()
            if (distinct.size == 1) return Triple(distinct.first(), 0.75, line.trim())
        }
        return null
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); setBackgroundColor(0xDD10251A.toInt())
            textSize = 12f; setPadding(16, 12, 16, 12); text = "MEGA FIRE · SportsPilot"
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; x = 12; y = 110 }
        try { wm.addView(view, params); overlay = view; handler.post(refresh) } catch (_: Exception) { overlay = null }
    }
    private fun stopCapture() {
        handler.removeCallbacks(refresh)
        overlay?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {} }
        overlay = null
        try { virtualDisplay?.release() } catch (_: Exception) {}; virtualDisplay = null
        try { ocrDisplay?.release() } catch (_: Exception) {}; ocrDisplay = null
        try { imageReader?.close() } catch (_: Exception) {}; imageReader = null
        try { recognizer.close() } catch (_: Exception) {}
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.reset(); recorder?.release() } catch (_: Exception) {}; recorder = null
        val activeProjection = projection
        projection = null
        try { activeProjection?.stop() } catch (_: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
    private fun buildNotification(): Notification {
        val stop = Intent(this, MegaFireCaptureService::class.java).setAction(ACTION_STOP)
        val pending = PendingIntent.getService(this, 7402, stop, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("SportsPilot · Mega Fire").setContentText("Grabación activa. Usa Detener para finalizar.")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .addAction(Notification.Action.Builder(null, "Detener", pending).build()).setOngoing(true).build()
        else @Suppress("DEPRECATION") Notification.Builder(this).setContentTitle("SportsPilot · Mega Fire")
            .setContentText("Grabación activa").setSmallIcon(android.R.drawable.presence_video_online).setOngoing(true).build()
    }
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, "Mega Fire capture", NotificationManager.IMPORTANCE_LOW))
    }
    override fun onDestroy() { if (projection != null) stopCapture(); super.onDestroy() }
    companion object {
        const val ACTION_START = "com.sportspilot.app.MEGA_FIRE_START"
        const val ACTION_STOP = "com.sportspilot.app.MEGA_FIRE_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "projection_data"
        private const val CHANNEL_ID = "mega_fire_capture"
        private const val NOTIFICATION_ID = 7401
        const val PREFS = "mega_fire_live_ocr"
        const val KEY_NUMBER = "number"
        const val KEY_CONFIDENCE = "confidence"
        const val KEY_TIMESTAMP = "timestamp"
        const val KEY_SOURCE_TEXT = "source_text"
    }
}
