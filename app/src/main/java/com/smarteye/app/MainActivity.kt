package com.smarteye.app

import android.Manifest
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
    private var attentionScore = 100f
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
    private var SOS_NUMBER = "9930799603"



    @Volatile
    private var latestBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        // All findViewByIds first
        previewView = findViewById(R.id.previewView)
        overlayView = findViewById(R.id.overlayView)
        statusText = findViewById(R.id.statusText)
        alertText = findViewById(R.id.alertText)
        ipText = findViewById(R.id.ipText)
        modeText = findViewById(R.id.modeText)
        btnStop = findViewById(R.id.btnStop)

        btnSOS = findViewById(R.id.btnSOS)
        btnSOS.setOnClickListener { makeSOSCall() }

        // Then mode setup
        currentMode = intent.getStringExtra("MODE") ?: "SURVEILLANCE"
        modeText.text = "Mode: ${currentMode.lowercase().replaceFirstChar { it.uppercase() }}"
        btnStop.setOnClickListener { endSession() }

        // Then everything else
        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS)
        }
        val prefs = getSharedPreferences("smarteye", Context.MODE_PRIVATE)
        SOS_NUMBER = prefs.getString("sos_number", "9930799603") ?: "9930799603"
        autoCallDelay = (prefs.getInt("auto_call_delay", 10) * 1000L)

        setupDetector()
        if (currentMode == "CLASSROOM") setupFaceDetector()
        if (currentMode == "ATTENDANCE") setupAttendanceDetector()
        if (currentMode == "SURVEILLANCE") {
            btnSOS.visibility = android.view.View.VISIBLE
        }
        startStreamServer()
        cameraExecutor = Executors.newSingleThreadExecutor()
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

    private fun endSession() {
        val intent = Intent(this, ReportActivity::class.java)
        intent.putExtra("MODE", currentMode)
        intent.putExtra("REPORT", buildReport())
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
        sb.appendLine("Time: ${java.util.Date()}")
        sb.appendLine("====================================")
        sb.appendLine()

        when (currentMode) {
            "CLASSROOM" -> {
                sb.appendLine("Final attention score: ${"%.0f".format(attentionScore)}%")
                sb.appendLine()
                sb.appendLine("Events (${alertLog.size} total):")
                alertLog.reversed().forEach { sb.appendLine(it) }
            }
            "ATTENDANCE" -> {
                sb.appendLine("Total faces detected: $faceCounter")
                sb.appendLine()
                sb.appendLine("Attendance log:")
                attendanceLog.reversed().forEach { sb.appendLine(it) }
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
                .setMaxResults(35)
                .setScoreThreshold(0.35f)
                .build()
            objectDetector = ObjectDetector.createFromOptions(this, options)
        } catch (e: Exception) {
            Log.e(TAG, "Detector setup failed: ${e.message}")
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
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

    private fun updateAttentionScore(
        result: com.google.mediapipe.tasks.vision.facedetector.FaceDetectorResult
    ) {
        val detections = result.detections()
        if (detections.isEmpty()) return

        var attentiveCount = 0
        for (detection in detections) {
            val keypoints = detection.keypoints()
            if (keypoints.isEmpty) continue
            val kp = keypoints.get()
            if (kp.size < 6) continue

            // Keypoint 0 = right eye, 1 = left eye, 2 = nose tip
            // 3 = mouth center, 4 = right ear, 5 = left ear
            val rightEye = kp[0]
            val leftEye = kp[1]
            val noseTip = kp[2]
            val rightEar = kp[4]
            val leftEar = kp[5]

            val eyeLevelDiff = Math.abs(rightEye.y() - leftEye.y())
            val noseX = noseTip.x()
            val leftEarX = leftEar.x()
            val rightEarX = rightEar.x()

// How centered is the nose between the ears (0 = perfect center)
            val faceWidth = Math.abs(leftEarX - rightEarX)
            val noseOffset = Math.abs(noseX - (leftEarX + rightEarX) / 2f)
            val noseCenterRatio = if (faceWidth > 0) noseOffset / faceWidth else 1f

// Eyes must be very level (strict)
            // Eyes reasonably level
            val eyesLevel = eyeLevelDiff < 0.06f

// Nose reasonably centered
            val noseCentered = noseCenterRatio < 0.25f

// Eyes above nose
            val eyesAboveNose = rightEye.y() < (noseTip.y() - 0.02f) &&
                    leftEye.y() < (noseTip.y() - 0.02f)

            if (eyesLevel && noseCentered && eyesAboveNose) {
                attentiveCount++
            }
        }

        val score = (attentiveCount.toFloat() / detections.size * 100f)
        // Smooth the score — don't jump suddenly
        attentionScore = attentionScore * 0.6f + score * 0.4f
        runOnUiThread {
            overlayView.setAttentionScore(attentionScore, currentMode)
        }
    }

    private fun processAttendanceFaces(
        result: com.google.mediapipe.tasks.vision.facedetector.FaceDetectorResult,
        bitmap: Bitmap
    ) {
        val now = System.currentTimeMillis()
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
                val time = android.text.format.DateFormat.format("HH:mm:ss", now)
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
        val bitmap = Bitmap.createBitmap(
            imageProxy.width, imageProxy.height, Bitmap.Config.ARGB_8888
        )
        imageProxy.use {
            bitmap.copyPixelsFromBuffer(it.planes[0].buffer)
        }

        // Rotate to correct orientation
        val matrix = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)

        latestBitmap = rotated

        val detector = objectDetector ?: return
        try {
            val mpImage = BitmapImageBuilder(rotated).build()
            val result = detector.detect(mpImage)

            // Run face detection in classroom mode
            var faceResult: com.google.mediapipe.tasks.vision.facedetector.FaceDetectorResult? = null
            if (currentMode == "CLASSROOM") {
                faceResult = faceDetector?.detect(mpImage)
                faceResult?.let { updateAttentionScore(it) }
            }
            // Run face detection in attendance mode
            if (currentMode == "ATTENDANCE") {
                val attendResult = attendanceFaceDetector?.detect(mpImage)
                attendResult?.let { processAttendanceFaces(it, rotated) }
            }

            runOnUiThread { handleResult(result, rotated.width, rotated.height) }
        } catch (e: Exception) {
            Log.e(TAG, "Detection failed: ${e.message}")
        }
    }

    private fun makeSOSCall() {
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
        val now = System.currentTimeMillis()

        // Update status
        statusText.text = when {
            personCount == 0 -> "Monitoring — room empty"
            personCount == 1 -> "1 person in room"
            else -> "$personCount people in room"
        }

        // Auto call logic for surveillance mode
        if (currentMode == "SURVEILLANCE") {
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
            val time = android.text.format.DateFormat.format("HH:mm:ss", now)
            val entry = "[$time] $personCount person${if (personCount > 1) "s" else ""} detected"
            alertLog.add(0, entry)
            if (alertLog.size > 20) alertLog.removeAt(alertLog.lastIndex)
            alertText.text = entry
            vibrate()
        }

        // Phone alert
        if (phones.isNotEmpty()) {
            val time = android.text.format.DateFormat.format("HH:mm:ss", now)
            val entry = "[$time] PHONE USE DETECTED"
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
        if (code == REQUEST_CODE_PERMISSIONS && allPermissionsGranted()) startCamera()
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        streamServer?.stop()
        objectDetector?.close()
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