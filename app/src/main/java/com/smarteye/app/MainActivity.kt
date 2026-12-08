package com.smarteye.app

import android.Manifest
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.ImageView
import android.view.View
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.net.wifi.WifiManager
import android.os.*
import android.text.format.Formatter
import android.util.*
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetectorResult
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import androidx.camera.core.ImageProcessor.Response
import android.widget.Button
import android.content.Intent

class MainActivity : AppCompatActivity() {

    private val personTracker = PersonTracker()
    private val trackingStart = android.os.SystemClock.elapsedRealtime()
    private var trackingFile: String? = null
    private var videoMode = false
    @Volatile private var sessionEnded = false
    @Volatile private var videoTimeMs = 0L
    private lateinit var videoView: android.view.TextureView
    private var player: android.media.MediaPlayer? = null
    private var videoSurface: android.view.Surface? = null
    private val videoHandler = Handler(Looper.getMainLooper())
    private var videoBusy = false
    private var videoReady = false
    private var videoCompleted = false
    private var videoWidth = 0
    private var videoHeight = 0
    private var resumeVideo = false
    private val sampleVideo = object : Runnable {
        override fun run() {
            if (sessionEnded || !videoReady) return
            val p = player ?: return
            if (p.isPlaying && !videoBusy && videoView.isAvailable && videoWidth > 0 && videoHeight > 0) {
                val scale = minOf(1f, (if (currentMode == "CLASSROOM") 1280f else 960f) / maxOf(videoWidth, videoHeight))
                val frame = videoView.getBitmap((videoWidth * scale).toInt().coerceAtLeast(1), (videoHeight * scale).toInt().coerceAtLeast(1))
                if (frame != null) {
                    videoBusy = true
                    videoTimeMs = p.currentPosition.toLong()
                    ipText.text = "Video: ${videoTimeMs / 1000}s / ${p.duration / 1000}s"
                    cameraExecutor.execute {
                        try { processBitmap(frame) }
                        finally { videoHandler.post { videoBusy = false } }
                    }
                }
            }
            videoHandler.postDelayed(this, 120L)
        }
    }
    private fun fitVideoView() {
        if (videoWidth <= 0 || videoHeight <= 0 || overlayView.width == 0 || overlayView.height == 0) return
        val scale = minOf(overlayView.width.toFloat() / videoWidth, overlayView.height.toFloat() / videoHeight)
        val lp = videoView.layoutParams
        val w = (videoWidth * scale).toInt().coerceAtLeast(1)
        val h = (videoHeight * scale).toInt().coerceAtLeast(1)
        if (lp.width != w || lp.height != h) { lp.width = w; lp.height = h; videoView.layoutParams = lp }
    }
    override fun onPause() {
        super.onPause()
        if (videoReady) { resumeVideo = player?.isPlaying == true; player?.pause() }
    }
    override fun onResume() {
        super.onResume()
        if (videoReady && resumeVideo && !sessionEnded) player?.start()
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        compactControls()
        overlayView.invalidate()
    }
    private fun compactControls() {
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val panel = findViewById<android.widget.LinearLayout>(R.id.controlPanel)
        val dp = resources.displayMetrics.density
        panel.setPadding((8*dp).toInt(), (4*dp).toInt(), (8*dp).toInt(), (4*dp).toInt())
        val lp = panel.layoutParams
        lp.width = if (landscape) (220*dp).toInt() else -1
        panel.layoutParams = lp
        for (b in listOf(btnSOS, btnStop)) {
            b.textSize = if (landscape) 12f else 14f
            b.layoutParams = b.layoutParams.apply { height = ((if (landscape) 40 else 48)*dp).toInt() }
        }
    }
    private var orientationWatcher: android.view.OrientationEventListener? = null
    private lateinit var previewView: PreviewView
    private lateinit var overlayView: OverlayView
    private lateinit var statusText: TextView
    private lateinit var alertText: TextView
    private lateinit var ipText: TextView

    private lateinit var cameraExecutor: ExecutorService
    private var objectDetector: ObjectDetector? = null
    private var streamServer: MjpegServer? = null

    private var lastAlertTime = 0L
    private val alertCooldown = 3000L
    private val alertLog = mutableListOf<String>()
    private var currentMode = "SURVEILLANCE"
    private lateinit var modeText: TextView
    private lateinit var btnStop: Button
    private var faceDetector: com.google.mediapipe.tasks.vision.facedetector.FaceDetector? = null
    private var attentionScore = Float.NaN
    private var attendanceFaceDetector: com.google.mediapipe.tasks.vision.facedetector.FaceDetector? = null
    private var faceNetInterpreter: Any? = null
    private val knownFaceEmbeddings = mutableListOf<FloatArray>()
    private var faceCounter = 0
    private val attendanceLog = mutableListOf<String>()
    private var lastFaceRegisteredTime = 0L
    private val faceRegistrationCooldown = 3000L
    private lateinit var btnSOS: android.widget.Button
    private var intruderStartTime = 0L
    private var autoCallDelay = 10000L
    private var autoCallTriggered = false
    private var SOS_NUMBER = "8369610730"
    private var deviceRotation = 0



    @Volatile
    private var latestBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        applySmartEyeInsets()

        val display = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        deviceRotation = display?.rotation ?: android.view.Surface.ROTATION_0

        val orientationListener = object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                val newRotation = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    this@MainActivity.display?.rotation ?: android.view.Surface.ROTATION_0
                } else {
                    @Suppress("DEPRECATION")
                    windowManager.defaultDisplay.rotation
                }
                if (newRotation != deviceRotation) {
                    deviceRotation = newRotation
                }
            }
        }
        orientationWatcher = orientationListener
        orientationListener.enable()

        // All findViewByIds first
        previewView = findViewById(R.id.previewView)
        videoView = findViewById(R.id.videoView)
        videoMode = intent.getStringExtra("SOURCE") == "VIDEO"
        overlayView = findViewById(R.id.overlayView)
        overlayView.fitVideo = videoMode
        statusText = findViewById(R.id.statusText)
        alertText = findViewById(R.id.alertText)
        ipText = findViewById(R.id.ipText)
        modeText = findViewById(R.id.modeText)
        btnStop = findViewById(R.id.btnStop)

        btnSOS = findViewById(R.id.btnSOS)
        btnSOS.setOnClickListener { makeSOSCall() }
        compactControls()
        overlayView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (videoMode) fitVideoView() }

        // Then mode setup
        currentMode = intent.getStringExtra("MODE") ?: "SURVEILLANCE"
        overlayView.monitorMode = currentMode
        modeText.text = "Mode: ${currentMode.lowercase().replaceFirstChar { it.uppercase() }}"
        btnStop.setOnClickListener { endSession() }

        val prefs = getSharedPreferences("smarteye", Context.MODE_PRIVATE)
        SOS_NUMBER = prefs.getString("sos_number", "9930799603") ?: "9930799603"
        autoCallDelay = (prefs.getInt("auto_call_delay", 10) * 1000L)

        setupDetector()
        setupFaceDetector()
        cameraExecutor = Executors.newSingleThreadExecutor()
        if (videoMode) {
            previewView.visibility = View.GONE
            videoView.visibility = View.VISIBLE
            btnSOS.visibility = View.GONE
            modeText.text = "${modeText.text} — Video file"
            ipText.text = "Preparing video..."
            val uri = intent.data
            if (uri != null) startVideo(uri)
            else statusText.text = "No video selected"
        } else {
            if (currentMode == "SURVEILLANCE") btnSOS.visibility = View.VISIBLE
            startStreamServer()
            if (allPermissionsGranted()) startCamera()
            else ActivityCompat.requestPermissions(this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS)
        }
    }


    private fun setupFaceDetector() {
        try {
            val baseOptions = com.google.mediapipe.tasks.core.BaseOptions.builder()
                .setModelAssetPath("face_detection_short_range.tflite")
                .build()
            val options = com.google.mediapipe.tasks.vision.facedetector.FaceDetector
                .FaceDetectorOptions.builder()
                .setBaseOptions(baseOptions)
                .setMinDetectionConfidence(0.5f)
                .build()
            faceDetector = com.google.mediapipe.tasks.vision.facedetector.FaceDetector
                .createFromOptions(this, options)
        } catch (e: Exception) {
            android.util.Log.e("SmartEye", "Face detector setup failed: ${e.message}")
        }
    }

    @Volatile private var cancelDeepScan = false
    @Volatile private var reportSourceNote = "Playback/live samples"
    private fun endSession() {
        if (sessionEnded) return
        if(videoMode && intent.data!=null) {
            val wasPlaying=runCatching { player?.isPlaying == true }.getOrDefault(false)
            if(videoReady) player?.pause()
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Finish video session")
                .setMessage("Deep analysis replays the watched portion at 250 ms intervals and higher resolution. It can take longer, but collects more observations. The original playback report is kept separately.")
                .setPositiveButton("Deep analysis") { _,_-> finishSession(true) }
                .setNegativeButton("Quick report") { _,_-> finishSession(false) }
                .setNeutralButton("Continue") { _,_-> if(videoReady && wasPlaying) player?.start() }
                .setOnCancelListener { if(videoReady && wasPlaying) player?.start() }.show()
        } else finishSession(false)
    }
    private fun finishSession(deep:Boolean) {
        if(sessionEnded) return
        sessionEnded=true
        val endMs=if(videoMode && videoReady) runCatching{(if(videoCompleted) player?.duration else player?.currentPosition)?.toLong() ?: videoTimeMs}.getOrDefault(videoTimeMs) else if(videoMode) videoTimeMs else android.os.SystemClock.elapsedRealtime()-trackingStart
        if(videoReady) player?.pause()
        videoHandler.removeCallbacks(sampleVideo)
        btnStop.isEnabled=deep
        if(deep) { btnStop.text="Cancel deep scan";btnStop.setOnClickListener { cancelDeepScan=true;btnStop.isEnabled=false } }
        cameraExecutor.execute {
            val dir=java.io.File(cacheDir,"person_sessions/${System.currentTimeMillis()}")
            try {
                val original=personTracker.save(java.io.File(dir,"playback"), endMs = endMs)
                trackingFile=original.absolutePath
                if(deep) {
                    try {
                        val deepFile=DeepVideoScan.run(this,intent.data!!,checkNotNull(objectDetector),faceDetector,java.io.File(dir,"deep"),endMs,
                            {cancelDeepScan || isDestroyed}) { message -> runOnUiThread { if(!isDestroyed) statusText.text=message } }
                        trackingFile=deepFile.absolutePath
                        reportSourceNote="Deep video analysis; original playback observations kept separately. Legacy alerts below describe playback only."
                    } catch(e:Exception) {
                        Log.w(TAG,"Deep analysis stopped; using playback samples",e)
                        reportSourceNote="Deep scan stopped or failed (${e.message}); using original playback samples."
                    }
                }
            } catch(e:Exception) { Log.e(TAG,"Tracking report failed",e) }
            runOnUiThread { if(!isDestroyed && !isFinishing) showReport() }
        }
    }

    private fun showReport() {
        val intent = Intent(this, ReportActivity::class.java)
        intent.putExtra("MODE", currentMode)
        intent.putExtra("REPORT", buildReport())
        intent.putExtra("PEOPLE_FILE", trackingFile)
        startActivity(intent)
        finish()
    }

    private fun setupAttendanceDetector() {
        try {
            // Setup face detector
            val baseOptions = com.google.mediapipe.tasks.core.BaseOptions.builder()
                .setModelAssetPath("face_detection_short_range.tflite")
                .build()
            val options = com.google.mediapipe.tasks.vision.facedetector.FaceDetector
                .FaceDetectorOptions.builder()
                .setBaseOptions(baseOptions)
                .setMinDetectionConfidence(0.5f)
                .build()
            attendanceFaceDetector = com.google.mediapipe.tasks.vision.facedetector.FaceDetector
                .createFromOptions(this, options)

            // Setup MobileFaceNet interpreter
            android.util.Log.d("SmartEye", "MobileFaceNet loaded successfully")
        } catch (e: Exception) {
            android.util.Log.e("SmartEye", "Attendance setup failed: ${e.message}")
        }
    }

    private fun buildReport(): String {
        val sb = StringBuilder()
        sb.appendLine("===== Smart Eye Session Report =====")
        sb.appendLine("Mode: $currentMode")
        sb.appendLine("Source: ${if (videoMode) "Video file" else "Live camera"}")
        sb.appendLine("Time: ${java.util.Date()}")
        sb.appendLine("Analysis: $reportSourceNote")
        sb.appendLine("====================================")
        sb.appendLine()

        when (currentMode) {
            "CLASSROOM" -> {
                sb.appendLine("Final live attention estimate: ${if(attentionScore.isFinite()) "%.0f%%".format(attentionScore) else "Unavailable"}")
                sb.appendLine()
                sb.appendLine("Events (${alertLog.size} total):")
                alertLog.reversed().forEach { sb.appendLine(it) }
            }
            "ATTENDANCE" -> {
                sb.appendLine("Attendance is calculated from reviewed person tracks after the session.")
            }
            "SURVEILLANCE" -> {
                sb.appendLine("Events (${alertLog.size} total):")
                alertLog.reversed().forEach { sb.appendLine(it) }
            }
        }

        sb.appendLine()
        sb.appendLine("====================================")
        return sb.toString()
    }
    private fun setupDetector() {
        try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath("efficientdet_lite2.tflite")
                .build()
            val options = ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.IMAGE)
                .setMaxResults(75)
                .setScoreThreshold(0.30f)
                .build()
            objectDetector = ObjectDetector.createFromOptions(this, options)
        } catch (e: Exception) {
            Log.e(TAG, "Detector setup failed: ${e.message}")
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            if (sessionEnded) return@addListener
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setResolutionSelector(
                    androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            androidx.camera.core.resolutionselector.ResolutionStrategy(
                                Size(1280, 720),
                                androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        processFrame(imageProxy)
                    }
                }

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalyzer
                )
            } catch (e: Exception) {
                Log.e(TAG, "Camera binding failed: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processAttendanceFaces(
        result: com.google.mediapipe.tasks.vision.facedetector.FaceDetectorResult,
        bitmap: Bitmap
    ) {
        val now = if (videoMode) videoTimeMs + 10000L else System.currentTimeMillis()
        if (now - lastFaceRegisteredTime < faceRegistrationCooldown) return

        for (detection in result.detections()) {
            val box = detection.boundingBox()

            // Crop and resize face to 112x112 (MobileFaceNet input size)
            val x = box.left.coerceAtLeast(0f).toInt()
            val y = box.top.coerceAtLeast(0f).toInt()
            val w = box.width().toInt().coerceAtMost(bitmap.width - x)
            val h = box.height().toInt().coerceAtMost(bitmap.height - y)
            if (w <= 0 || h <= 0) continue

            val faceBitmap = Bitmap.createScaledBitmap(
                Bitmap.createBitmap(bitmap, x, y, w, h), 112, 112, true
            )

            // Extract embedding using MobileFaceNet
            val embedding = extractFaceNetEmbedding(faceBitmap)
            // Compare to known faces
            val isKnown = knownFaceEmbeddings.any { known ->
                cosineSimilarity(known, embedding) > 0.75f
            }

            if (!isKnown) {
                lastFaceRegisteredTime = now
                faceCounter++
                knownFaceEmbeddings.add(embedding)
                val time = eventTime(now)
                val entry = "[$time] Face $faceCounter marked present"
                attendanceLog.add(0, entry)
                alertLog.add(0, entry)
                if (alertLog.size > 20) alertLog.removeAt(alertLog.lastIndex)

                runOnUiThread {
                    statusText.text = "$faceCounter face${if (faceCounter > 1) "s" else ""} marked present"
                    alertText.text = entry
                }
            }
        }
    }

    private fun extractFaceNetEmbedding(faceBitmap: Bitmap): FloatArray {
        val scaled = Bitmap.createScaledBitmap(faceBitmap, 64, 64, true)
        val embedding = FloatArray(64 * 64)
        var idx = 0
        for (py in 0 until 64) {
            for (px in 0 until 64) {
                val pixel = scaled.getPixel(px, py)
                val r = android.graphics.Color.red(pixel) / 255f
                val g = android.graphics.Color.green(pixel) / 255f
                val b = android.graphics.Color.blue(pixel) / 255f
                embedding[idx++] = 0.299f * r + 0.587f * g + 0.114f * b
            }
        }
        val mean = embedding.average().toFloat()
        val std = Math.sqrt(embedding.map { ((it - mean) * (it - mean)).toDouble() }
            .average()).toFloat().coerceAtLeast(0.001f)
        return FloatArray(embedding.size) { (embedding[it] - mean) / std }
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        return if (normA == 0f || normB == 0f) 0f
        else dot / (Math.sqrt(normA.toDouble()) * Math.sqrt(normB.toDouble())).toFloat()
    }
    private fun processFrame(imageProxy: ImageProxy) {
        if (sessionEnded) { imageProxy.close(); return }
        val bitmap = Bitmap.createBitmap(
            imageProxy.width, imageProxy.height, Bitmap.Config.ARGB_8888
        )
        imageProxy.use {
            bitmap.copyPixelsFromBuffer(it.planes[0].buffer)
        }

        // Rotate to correct orientation
        val rotationDegrees = when (deviceRotation) {
            android.view.Surface.ROTATION_0 -> 90f
            android.view.Surface.ROTATION_90 -> 0f
            android.view.Surface.ROTATION_180 -> 270f
            android.view.Surface.ROTATION_270 -> 180f
            else -> 90f
        }
        val matrix = Matrix().apply { postRotate(rotationDegrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        processBitmap(rotated)
    }

    private fun eventTime(now: Long): String {
        if (!videoMode) return android.text.format.DateFormat.format("HH:mm:ss", now).toString()
        val seconds = (now - 10000L).coerceAtLeast(0L) / 1000L
        return String.format(java.util.Locale.US, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    }

    private fun startVideo(uri: Uri) {
        fun prepare(texture: android.graphics.SurfaceTexture) {
            if (sessionEnded) return
            try {
                videoSurface = android.view.Surface(texture)
                player = android.media.MediaPlayer().apply {
                    setDataSource(this@MainActivity, uri)
                    setSurface(videoSurface)
                    setVolume(0f, 0f)
                    setOnVideoSizeChangedListener { _, w, h -> this@MainActivity.videoWidth = w; this@MainActivity.videoHeight = h; fitVideoView() }
                    setOnPreparedListener { p ->
                        videoReady = true
                        this@MainActivity.videoWidth = p.videoWidth; this@MainActivity.videoHeight = p.videoHeight; fitVideoView()
                        if (!sessionEnded && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) p.start() else resumeVideo = true
                        videoHandler.post(sampleVideo)
                    }
                    setOnCompletionListener { videoCompleted=true; videoHandler.removeCallbacks(sampleVideo); ipText.text = "Video finished — End Session for report" }
                    setOnErrorListener { _, _, _ -> videoReady = false; videoHandler.removeCallbacks(sampleVideo); ipText.text = "Unable to play video"; true }
                    prepareAsync()
                }
            } catch (e: Exception) { ipText.text = "Video error: ${e.message}" }
        }
        videoView.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, w: Int, h: Int) = prepare(surface)
            override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) {}
            override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean { releaseVideo(); return true }
        }
        if (videoView.isAvailable) videoView.surfaceTexture?.let { prepare(it) }
    }
    private fun releaseVideo() {
        videoHandler.removeCallbacks(sampleVideo)
        videoReady = false
        player?.release(); player = null
        videoSurface?.release(); videoSurface = null
    }

    private fun processBitmap(rotated: Bitmap, done: CountDownLatch? = null, duration: Long = 0L) {
        if (sessionEnded) { done?.countDown(); return }
        latestBitmap = rotated
        val detector = objectDetector ?: run { done?.countDown(); return }
        try {
            val mpImage = BitmapImageBuilder(rotated).build()
            val result = detector.detect(mpImage)

            // Run face detection in classroom mode
            val faceResult = faceDetector?.detect(mpImage)
            val labels = personTracker.update(result, faceResult, rotated,
                if (videoMode) videoTimeMs else android.os.SystemClock.elapsedRealtime()-trackingStart) { head ->
                val image = BitmapImageBuilder(head).build()
                try { faceDetector?.detect(image) } finally { image.close() }
            }
            if (currentMode == "CLASSROOM") {
                val score = personTracker.currentOrientation
                attentionScore = if(score == null) Float.NaN else if(attentionScore.isFinite()) attentionScore*.6f + score*.4f else score
                val displayScore = attentionScore
                val assessed = personTracker.assessedCount
                val detected = personTracker.detectedCount
                runOnUiThread { if(!sessionEnded) overlayView.setAttentionScore(displayScore,currentMode,assessed,detected) }
            }

            runOnUiThread {
                try {
                    if (!sessionEnded) {
                        overlayView.personLabels = labels
                        handleResult(result, rotated.width, rotated.height)
                    }
                } finally { done?.countDown() }
            }
        } catch (e: Exception) {
            done?.countDown()
            Log.e(TAG, "Detection failed: ${e.message}")
        }
    }

    private fun makeSOSCall() {
        if (videoMode || sessionEnded) return
        try {
            val intent = android.content.Intent(android.content.Intent.ACTION_CALL)
            intent.data = android.net.Uri.parse("tel:$SOS_NUMBER")
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    this, android.Manifest.permission.CALL_PHONE
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                val time = android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())
                alertLog.add(0, "[$time] SOS CALL TRIGGERED — $SOS_NUMBER")
                startActivity(intent)
            } else {
                androidx.core.app.ActivityCompat.requestPermissions(
                    this,
                    arrayOf(android.Manifest.permission.CALL_PHONE),
                    99
                )
            }
        } catch (e: Exception) {
            android.util.Log.e("SmartEye", "Call failed: ${e.message}")
        }
    }
    private fun handleResult(result: ObjectDetectorResult, w: Int, h: Int) {
        overlayView.setResults(result, w, h)

        val persons = result.detections().filter { d ->
            d.categories().any { it.categoryName() == "person" }
        }

        val phones = result.detections().filter { d ->
            d.categories().any { it.categoryName() == "cell phone" }
        }

        val personCount = persons.size
        val now = if (videoMode) videoTimeMs + 10000L else System.currentTimeMillis()

        // Update status
        statusText.text = when {
            personCount == 0 -> "Monitoring — room empty"
            personCount == 1 -> "1 person in room"
            else -> "$personCount people in room"
        }

        if (currentMode == "ATTENDANCE") {
            statusText.text = "$personCount visible · final attendance after review"
            alertText.text = "Recording observed presence"
            return
        }
        // Auto call logic for surveillance mode
        if (currentMode == "SURVEILLANCE" && !videoMode) {
            if (persons.isNotEmpty()) {
                if (intruderStartTime == 0L) {
                    intruderStartTime = now
                } else if (!autoCallTriggered && now - intruderStartTime > autoCallDelay) {
                    autoCallTriggered = true
                    makeSOSCall()
                }
            } else {
                intruderStartTime = 0L
                autoCallTriggered = false
            }
        }
        // Person alert
        if (persons.isNotEmpty() && now - lastAlertTime > alertCooldown) {
            lastAlertTime = now
            val conf = persons.first().categories().first().score()
            val time = eventTime(now)
            val entry = "[$time] $personCount person${if (personCount > 1) "s" else ""} detected"
            alertLog.add(0, entry)
            if (alertLog.size > 20) alertLog.removeAt(alertLog.lastIndex)
            alertText.text = entry
            vibrate()
        }

        // Phone alert
        if (phones.isNotEmpty()) {
            val time = eventTime(now)
            val entry = "[$time] ${if(currentMode == "SURVEILLANCE") "PHONE USE DETECTED" else "PHONE DETECTED"}"
            if (alertLog.isEmpty() || alertLog[0] != entry) {
                alertLog.add(0, entry)
                if (alertLog.size > 20) alertLog.removeAt(alertLog.lastIndex)
            }
            alertText.text = "PHONE DETECTED"
            if (now - lastAlertTime > alertCooldown) {
                lastAlertTime = now
                vibrate()
            }
        }

        if (persons.isEmpty() && phones.isEmpty()) {
            alertText.text = "Zone clear"
        }
    }

    private fun vibrate() {
        if (videoMode) return
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun getLocalIpAddress(): String {
        try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
            for (intf in interfaces) {
                val addrs = intf.inetAddresses
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is java.net.Inet4Address) {
                        return addr.hostAddress ?: "unknown"
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("SmartEye", "IP error: ${e.message}")
        }
        return "unknown"
    }
    private fun startStreamServer() {
        val ip = getLocalIpAddress()
        ipText.text = "Stream: http://$ip:9090"
        try {
            streamServer = MjpegServer(9090, alertLog) { latestBitmap }
            streamServer?.start()
            Log.d("SmartEye", "Stream server started on port 9090")
        } catch (e: Exception) {
            Log.e("SmartEye", "Server failed to start: ${e.message}")
        }
    }
    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (!videoMode && !sessionEnded && code == REQUEST_CODE_PERMISSIONS && allPermissionsGranted()) startCamera()
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroy() {
        super.onDestroy()
        sessionEnded = true
        orientationWatcher?.disable()
        releaseVideo()
        streamServer?.stop()
        if (::cameraExecutor.isInitialized) {
            cameraExecutor.execute {
                objectDetector?.close()
                faceDetector?.close()
                attendanceFaceDetector?.close()
            }
            cameraExecutor.shutdown()
        }
    }

    companion object {
        private const val TAG = "SmartEye"
        private const val REQUEST_CODE_PERMISSIONS = 10
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA)
    }
}


class MjpegServer(
    port: Int,
    private val alertLog: List<String>,
    private val getBitmap: () -> Bitmap?
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/video" -> serveVideo()
            "/log" -> serveLog()
            else -> serveDashboard()
        }
    }


    private fun serveVideo(): Response {
        val stream = PipedInputStream()
        val out = PipedOutputStream(stream)

        Thread {
            try {
                while (true) {
                    val bmp = getBitmap() ?: continue
                    val baos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 70, baos)
                    val bytes = baos.toByteArray()
                    val header = "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${bytes.size}\r\n\r\n"
                    out.write(header.toByteArray())
                    out.write(bytes)
                    out.write("\r\n".toByteArray())
                    out.flush()
                    Thread.sleep(33)
                }
            } catch (e: Exception) {
                out.close()
            }
        }.start()

        return newChunkedResponse(
            Response.Status.OK,
            "multipart/x-mixed-replace; boundary=frame",
            stream
        )
    }

    private fun serveLog(): Response {
        val json = "[" + alertLog.joinToString(",") { "\"$it\"" } + "]"
        return newFixedLengthResponse(json).also {
            it.addHeader("Content-Type", "application/json")
            it.addHeader("Access-Control-Allow-Origin", "*")
        }
    }

    private fun serveDashboard(): Response {
        val html = """
<!DOCTYPE html>
<html>
<head>
  <title>Smart Eye</title>
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <style>
    body{background:#111;color:#eee;font-family:sans-serif;margin:0;padding:16px}
    h2{color:#7cf;margin:0 0 12px}
    img{width:100%;border-radius:8px;border:1px solid #333}
    .log{margin-top:16px}
    .log h3{color:#aaa;font-size:14px;margin:0 0 8px}
    .entry{padding:8px 12px;font-size:12px;border-bottom:1px solid #222;color:#f99}
    .entry.ok{color:#6c6}
  </style>
  <script>
    setInterval(()=>{
      fetch('/log').then(r=>r.json()).then(data=>{
        document.getElementById('log').innerHTML =
          data.length ? data.map(e=>`<div class="entry">${'$'}{e}</div>`).join('') :
          '<div class="entry ok">No alerts yet</div>';
      });
    }, 2000);
  </script>
</head>
<body>
  <h2>Smart Eye</h2>
  <img src="/video">
  <div class="log">
    <h3>Alert log</h3>
    <div id="log"><div class="entry ok">Loading...</div></div>
  </div>
</body>
</html>
        """.trimIndent()
        return newFixedLengthResponse(html)
    }
}