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
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import java.io.File
import java.util.regex.Pattern
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class MegaFireCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var encoder: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var muxerTrack = -1
    private var muxerStarted = false
    private val bufferInfo = MediaCodec.BufferInfo()
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var lastOcrAt = 0L
    private var lastVideoFrameAt = 0L
    private var lastHistorySignature = ""
    @Volatile private var latestHistoryNumbers: List<Int> = emptyList()
    @Volatile private var latestHistoryAt = 0L
    private var latestOcrLabel = "Esperando resultado reconocido"
    private var overlay: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var frameWidth = 0
    private var frameHeight = 0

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
            val liveNumbers = if (System.currentTimeMillis() - latestHistoryAt <= 5_000L) latestHistoryNumbers else emptyList()
            val fireSample = try { MegaFireStore(this@MegaFireCaptureService).latestSessionFireObservationCount() } catch (_: Exception) { 0 }
            val fireTop = try { MegaFireStore(this@MegaFireCaptureService).topFireNumbers(5) } catch (_: Exception) { emptyList() }
            val fireCandidates = if (fireTop.isEmpty()) "sin muestra Fire confirmada" else
                fireTop.joinToString("  ") { "${it.first} (${it.second})" }
            val liveStatus = if (liveNumbers.isEmpty()) "Historial OCR: sin fila reconocida" else
                "Historial OCR en vivo: ${liveNumbers.joinToString(" · ")}"
            overlay?.text = "MEGA FIRE · SPORTS PILOT\nCANDIDATOS FIRE HISTÓRICOS (top 5)\n$fireCandidates\nRondas Fire verificadas: $fireSample\n$liveStatus\nOCR: $latestOcrLabel\nExploratorio; no predice el siguiente giro"
            handler.postDelayed(this, 2000)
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
        try {
            createChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }

            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            val data = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_DATA) as? Intent
            }
            requireNotNull(data) { "projection_consent_data_missing" }

            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SESSION_ID, System.currentTimeMillis().toString())
                .remove(KEY_STARTUP_ERROR).apply()

            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("media_projection_unavailable")
            projection?.registerCallback(projectionCallback, handler)

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            require(metrics.widthPixels > 0 && metrics.heightPixels > 0) { "invalid_display_metrics" }
            val captureScale = minOf(1f, 720f / metrics.widthPixels.toFloat())
            frameWidth = ((metrics.widthPixels * captureScale).toInt() and -2).coerceAtLeast(2)
            frameHeight = ((metrics.heightPixels * captureScale).toInt() and -2).coerceAtLeast(2)

            // Video encoding is isolated from projection/OCR startup. Some device codecs reject
            // the requested YUV layout; that must not crash or prevent screen analysis.
            try {
                val dir = getExternalFilesDir("MegaFire") ?: filesDir
                if (!dir.exists()) dir.mkdirs()
                val output = File(dir, "mega-fire-${System.currentTimeMillis()}.mp4")
                prepareEncoder(output.absolutePath, frameWidth, frameHeight)
                latestOcrLabel = "Captura activa · vídeo y OCR"
            } catch (codecError: Throwable) {
                Log.e(TAG, "Video encoder initialization failed", codecError)
                releaseEncoderOnly()
                latestOcrLabel = "OCR activo · códec de vídeo no disponible"
                saveStartupError("encoder: ${codecError.javaClass.simpleName}: ${codecError.message}")
            }

            imageReader = ImageReader.newInstance(
                frameWidth, frameHeight, android.graphics.ImageFormat.YUV_420_888, 3
            ).also { reader ->
                reader.setOnImageAvailableListener({ source -> processFrame(source) }, handler)
            }
            val density = metrics.densityDpi
            virtualDisplay = projection!!.createVirtualDisplay(
                "SportsPilot-MegaFire", frameWidth, frameHeight, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader!!.surface, null, handler
            ) ?: throw IllegalStateException("virtual_display_creation_failed")

            showOverlay()
        } catch (failure: Throwable) {
            Log.e(TAG, "Mega Fire capture startup failed", failure)
            saveStartupError("inicio: ${failure.javaClass.simpleName}: ${failure.message}")
            latestOcrLabel = "Error al iniciar captura"
            stopCaptureSafely()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun saveStartupError(message: String) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_STARTUP_ERROR, message.take(500)).apply()
    }

    private fun releaseEncoderOnly() {
        try { encoder?.stop() } catch (_: Throwable) {}
        try { encoder?.release() } catch (_: Throwable) {}
        encoder = null
        try { if (muxerStarted) muxer?.stop() } catch (_: Throwable) {}
        try { muxer?.release() } catch (_: Throwable) {}
        muxer = null
        muxerStarted = false
        muxerTrack = -1
    }

    private fun stopCaptureSafely() {
        try { virtualDisplay?.release() } catch (_: Throwable) {}
        virtualDisplay = null
        try { imageReader?.setOnImageAvailableListener(null, null); imageReader?.close() } catch (_: Throwable) {}
        imageReader = null
        releaseEncoderOnly()
        val activeProjection = projection
        projection = null
        try { activeProjection?.stop() } catch (_: Throwable) {}
    }

    private fun prepareEncoder(path: String, width: Int, height: Int) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 15)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
            it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            it.start()
        }
        muxer = MediaMuxer(path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    private fun processFrame(source: ImageReader) {
        val image = try { source.acquireLatestImage() } catch (_: Exception) { null } ?: return
        val now = System.currentTimeMillis()
        val encodeFrame = now - lastVideoFrameAt >= 66L
        val runOcr = now - lastOcrAt >= 900L
        if (!encodeFrame && !runOcr) { image.close(); return }
        if (encodeFrame) lastVideoFrameAt = now
        if (runOcr) lastOcrAt = now

        if (encodeFrame) {
            try {
                val codec = encoder
                if (codec != null) {
                    val frame = yuv420ToNv12(image)
                    val inputIndex = codec.dequeueInputBuffer(0)
                    if (inputIndex >= 0) {
                        val input = codec.getInputBuffer(inputIndex) ?: throw IllegalStateException("encoder_input_buffer_missing")
                        input.clear()
                        input.put(frame)
                        codec.queueInputBuffer(inputIndex, 0, frame.size, image.timestamp / 1000L, 0)
                        drainEncoder(false)
                    }
                }
            } catch (_: Exception) {
                latestOcrLabel = "Error de codificación de vídeo"
            }
        }

        if (runOcr) {
            try {
                recognizer.process(InputImage.fromMediaImage(image, 0))
                    .addOnSuccessListener { result ->
                        val history = findHistoryNumbers(result, image.width, image.height)
                        val numericTokens = result.textBlocks.sumOf { block ->
                            block.lines.sumOf { line -> line.elements.count { element ->
                                element.text.trim().matches(Regex("^(?:[0-9]|[1-2][0-9]|3[0-6])$"))
                            } }
                        }
                        latestOcrLabel = "OCR: ${result.textBlocks.size} bloques · ${numericTokens} tokens 0–36 · fila historial ${history.size}"
                        val observedAt = System.currentTimeMillis()
                        latestHistoryNumbers = history.take(12).map { it.first }
                        latestHistoryAt = if (history.isNotEmpty()) observedAt else 0L
                        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putString(KEY_LIVE_HISTORY, latestHistoryNumbers.joinToString(","))
                            .putLong(KEY_LIVE_OCR_AT, if (history.isNotEmpty()) observedAt else 0L)
                            .putString(KEY_LIVE_OCR_STATUS, latestOcrLabel)
                            .apply()
                        val candidate = history.firstOrNull()
                        if (candidate != null) {
                            val (number, confidence, label) = candidate
                            val fireNumbers = findFireNumbers(result, image.width, image.height)
                            val signature = history.take(12).joinToString(",") { it.first.toString() }
                            val timestamp = System.currentTimeMillis()
                            latestOcrLabel = "$number · ${(confidence * 100).toInt()}% · historial Bwin"
                            if (signature.isNotBlank() && lastHistorySignature.isBlank()) {
                                // Establish a baseline; do not pair an already-visible old result with a new Fire reveal.
                                lastHistorySignature = signature
                                latestOcrLabel = "Historial sincronizado · esperando nuevo giro"
                            } else if (signature.isNotBlank() && signature != lastHistorySignature) {
                                lastHistorySignature = signature
                                getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                    .putInt(KEY_NUMBER, number).putFloat(KEY_CONFIDENCE, confidence)
                                    .putLong(KEY_TIMESTAMP, timestamp).putString(KEY_SOURCE_TEXT, label.take(120))
                                    .putString(KEY_FIRE_NUMBERS, fireNumbers.joinToString(","))
                                    .putString(KEY_HISTORY, signature).apply()
                            }
                        }
                    }
                    .addOnFailureListener { latestOcrLabel = "OCR temporalmente no disponible" }
                    .addOnCompleteListener { image.close() }
            } catch (_: Exception) { image.close() }
        } else {
            image.close()
        }
    }

    /** Convert Android YUV_420_888 planes to the NV12 layout requested by the H.264 encoder. */
    private fun yuv420ToNv12(image: Image): ByteArray {
        val width = image.width
        val height = image.height
        val output = ByteArray(width * height * 3 / 2)
        val planes = image.planes
        val y = planes[0]
        val u = planes[1]
        val v = planes[2]
        val yBuffer = y.buffer
        val uBuffer = u.buffer
        val vBuffer = v.buffer
        var offset = 0
        for (row in 0 until height) {
            val rowStart = row * y.rowStride
            for (col in 0 until width) output[offset++] = yBuffer.get(rowStart + col * y.pixelStride)
        }
        val chromaOffset = width * height
        for (row in 0 until height / 2) {
            val uRow = row * u.rowStride
            val vRow = row * v.rowStride
            for (col in 0 until width / 2) {
                val index = chromaOffset + row * width + col * 2
                output[index] = uBuffer.get(uRow + col * u.pixelStride)
                output[index + 1] = vBuffer.get(vRow + col * v.pixelStride)
            }
        }
        return output
    }

    private fun drainEncoder(endOfStream: Boolean) {
        val codec = encoder ?: return
        if (endOfStream) {
            val inputIndex = codec.dequeueInputBuffer(10_000)
            if (inputIndex >= 0) codec.queueInputBuffer(inputIndex, 0, 0, System.nanoTime() / 1000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        var endDrainAttempts = 0
        while (true) {
            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000 else 0)
            when {
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                    endDrainAttempts++
                    if (endDrainAttempts > 100) return
                }
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (muxerStarted) throw IllegalStateException("encoder_format_changed_twice")
                    muxerTrack = muxer!!.addTrack(codec.outputFormat)
                    muxer!!.start()
                    muxerStarted = true
                }
                outputIndex >= 0 -> {
                    val encoded = codec.getOutputBuffer(outputIndex)
                    if (encoded != null && bufferInfo.size > 0 && muxerStarted) {
                        encoded.position(bufferInfo.offset)
                        encoded.limit(bufferInfo.offset + bufferInfo.size)
                        muxer!!.writeSampleData(muxerTrack, encoded, bufferInfo)
                    }
                    val eos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (eos) return
                }
            }
        }
    }

    /**
     * Locate the horizontal history row from OCR geometry instead of assuming a fixed
     * screen Y coordinate. Chrome viewport, browser bars and display scaling move it.
     * Select the densest row of roulette-number tokens in the lower 60% of the display.
     */
    private fun findHistoryNumbers(text: Text, width: Int, height: Int): List<Triple<Int, Float, String>> {
        data class Token(val number: Int, val confidence: Float, val box: android.graphics.Rect)
        val tokens = mutableListOf<Token>()
        val numberPattern = Regex("(?<![0-9])(?:[0-9]|[1-2][0-9]|3[0-6])(?![0-9])")
        for (block in text.textBlocks) for (line in block.lines) {
            val box = line.boundingBox ?: continue
            if (box.exactCenterY() < height * 0.40f) continue
            val raw = line.text
            val matches = numberPattern.findAll(raw).toList()
            if (matches.isEmpty()) continue
            // ML Kit often returns an entire roulette history row as one element ("12 7 31...").
            // Parse the line text as well as individual elements and map token offsets to x positions.
            for (match in matches) {
                val number = match.value.toIntOrNull() ?: continue
                val fraction = (match.range.first.toFloat() / raw.length.coerceAtLeast(1)).coerceIn(0f, 1f)
                val tokenWidth = (box.width().toFloat() * match.value.length / raw.length.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                val left = box.left + (box.width() * fraction).toInt()
                val tokenBox = android.graphics.Rect(left, box.top, (left + tokenWidth).coerceAtMost(box.right), box.bottom)
                tokens.add(Token(number, 0.75f, tokenBox))
            }
        }
        if (tokens.isEmpty()) return emptyList()
        val rowTolerance = (height * 0.045f).coerceAtLeast(18f)
        val rows = mutableListOf<MutableList<Token>>()
        for (token in tokens.sortedBy { it.box.exactCenterY() }) {
            val row = rows.lastOrNull()?.takeIf { existing ->
                kotlin.math.abs(token.box.exactCenterY() - existing.map { it.box.exactCenterY() }.average().toFloat()) <= rowTolerance
            }
            if (row == null) rows.add(mutableListOf(token)) else row.add(token)
        }
        val bestRow = rows.filter { it.size in 3..20 }
            .maxWithOrNull(compareBy< List<Token> > { it.size }.thenBy { row -> row.map { it.box.exactCenterY() }.average() })
            ?: return emptyList()
        return bestRow.sortedBy { it.box.left }.map { Triple(it.number, it.confidence, it.number.toString()) }.take(12)
    }

    /** Large glyphs in the upper video panel are the Fire reveal; static grid cells are smaller. */
    private fun findFireNumbers(text: Text, width: Int, height: Int): List<Int> {
        val found = mutableListOf<Pair<Int, Int>>()
        for (block in text.textBlocks) for (line in block.lines) for (element in line.elements) {
            val box = element.boundingBox ?: continue
            val x = box.exactCenterX() / width.toFloat()
            val y = box.exactCenterY() / height.toFloat()
            val glyphHeight = box.height().toFloat() / height.toFloat()
            if (x !in 0.27f..0.73f || y !in 0.18f..0.43f || glyphHeight < 0.025f) continue
            val token = element.text.trim()
            if (!token.matches(Regex("^(?:[0-9]|[1-2][0-9]|3[0-6])$"))) continue
            val number = token.toIntOrNull() ?: continue
            found.add(box.left to number)
        }
        return found.sortedBy { it.first }.map { it.second }.distinct().take(5)
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xDD10251A.toInt())
            textSize = 12f
            setPadding(16, 12, 16, 12)
            text = "MEGA FIRE · SportsPilot"
        }
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 12; y = 110 }
        try { wm.addView(view, params); overlay = view; handler.post(refresh) } catch (_: Exception) { overlay = null }
    }

    private fun stopCapture() {
        handler.removeCallbacks(refresh)
        overlay?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {} }
        overlay = null
        try { virtualDisplay?.release() } catch (_: Exception) {}; virtualDisplay = null
        try { imageReader?.setOnImageAvailableListener(null, null); imageReader?.close() } catch (_: Exception) {}; imageReader = null
        try { drainEncoder(true) } catch (_: Exception) {}
        try { encoder?.stop() } catch (_: Exception) {}
        try { encoder?.release() } catch (_: Exception) {}; encoder = null
        try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}; muxer = null
        muxerStarted = false
        try { recognizer.close() } catch (_: Exception) {}
        val activeProjection = projection
        projection = null
        try { activeProjection?.stop() } catch (_: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val stop = Intent(this, MegaFireCaptureService::class.java).setAction(ACTION_STOP)
        val pending = PendingIntent.getService(this, 7402, stop, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("SportsPilot · Mega Fire").setContentText("Grabación y análisis OCR activos. Usa Detener para finalizar.")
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
        const val KEY_FIRE_NUMBERS = "fire_numbers"
        const val KEY_HISTORY = "history"
        const val KEY_SESSION_ID = "session_id"
        const val KEY_STARTUP_ERROR = "startup_error"
        const val KEY_LIVE_HISTORY = "live_history"
        const val KEY_LIVE_OCR_AT = "live_ocr_at"
        const val KEY_LIVE_OCR_STATUS = "live_ocr_status"
        private const val TAG = "MegaFireCapture"
    }
}
