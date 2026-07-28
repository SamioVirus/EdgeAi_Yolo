package com.samiovirus.edgeaiyolo

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Uri
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.text.InputType
import android.util.Size
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var hostInput: EditText
    private lateinit var portInput: EditText
    private lateinit var fpsInput: EditText
    private lateinit var imgszInput: EditText
    private lateinit var confInput: EditText
    private lateinit var jpegInput: EditText
    private lateinit var sendSizeInput: EditText
    private lateinit var probeButton: Button
    private lateinit var replayImage: ImageView
    private lateinit var inputSourceGroup: RadioGroup
    private lateinit var liveCameraButton: RadioButton
    private lateinit var uploadedVideoButton: RadioButton
    private lateinit var inputSourceHintText: TextView
    private lateinit var pickVideoButton: Button
    private lateinit var networkModeGroup: RadioGroup
    private lateinit var wifiPcModeButton: RadioButton
    private lateinit var fiveGModeButton: RadioButton
    private lateinit var networkModeHintText: TextView
    private lateinit var flipCameraButton: Button
    private lateinit var startStopButton: Button
    private lateinit var viewLogButton: Button
    private lateinit var exportButton: Button
    private lateinit var statusText: TextView
    private lateinit var metricsText: TextView

    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val replayExecutor = Executors.newSingleThreadExecutor()
    private val inFlight = AtomicBoolean(false)
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startSession() else toast("Camera permission is required")
    }
    private val videoPicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            selectedVideoUri = uri
            selectedVideoName = queryDisplayName(uri)
            videoFrames = emptyList()
            updateInputSourceHint()
        }
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var client: FaceFlagSocket? = null
    private var connectivityManager: ConnectivityManager? = null
    private var cellularCallback: ConnectivityManager.NetworkCallback? = null
    private var currentConfig: SessionConfig? = null
    private var selectedCamera = CameraLens.BACK
    private var running = false
    private var lastSentNs = 0L
    private var frameIndex = 0L
    private var skippedThrottle = 0L
    private var skippedBusy = 0L
    private var loggedSkippedThrottle = 0L
    private var loggedSkippedBusy = 0L
    private var probeRunning = false
    private var selectedVideoUri: Uri? = null
    private var selectedVideoName: String = ""
    private var videoFrames: List<VideoFrame> = emptyList()
    private var lastLogFile: File? = null
    private val latenciesMs = mutableListOf<Double>()
    private val logRows = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        buildUi()
        loadPrefs()
        setStatus("Idle")
    }

    override fun onDestroy() {
        stopSession()
        cameraExecutor.shutdown()
        networkExecutor.shutdown()
        replayExecutor.shutdown()
        super.onDestroy()
    }

    private fun buildUi() {
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }

        hostInput = editText("Server IP or host", "192.168.1.10")
        portInput = editText("Port", "8900", InputType.TYPE_CLASS_NUMBER)
        fpsInput = editText("Send FPS", "10", InputType.TYPE_CLASS_NUMBER)
        imgszInput = editText("YOLO imgsz", "320", InputType.TYPE_CLASS_NUMBER)
        confInput = editText("Confidence", "0.35", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        jpegInput = editText("JPEG quality", "85", InputType.TYPE_CLASS_NUMBER)
        // Defaults to 0 so a fresh install reproduces the July baseline; the
        // guide asks for an explicit second run at 320 to compare against it.
        sendSizeInput = editText("Upload long edge", "0", InputType.TYPE_CLASS_NUMBER)
        probeButton = Button(this).apply {
            text = "Run transport probe"
            setOnClickListener { startTransportProbe() }
        }
        replayImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = android.view.View.GONE
        }
        liveCameraButton = RadioButton(this).apply {
            id = android.view.View.generateViewId()
            text = InputSource.LIVE_CAMERA.label
        }
        uploadedVideoButton = RadioButton(this).apply {
            id = android.view.View.generateViewId()
            text = InputSource.UPLOADED_VIDEO.label
        }
        inputSourceGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(liveCameraButton, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(uploadedVideoButton, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
            setOnCheckedChangeListener { _, _ -> updateInputSourceHint() }
        }
        inputSourceHintText = TextView(this).apply {
            textSize = 13f
            setPadding(12, 0, 12, 6)
        }
        pickVideoButton = Button(this).apply {
            text = "Choose video file"
            setOnClickListener { videoPicker.launch("video/*") }
        }
        wifiPcModeButton = RadioButton(this).apply {
            id = android.view.View.generateViewId()
            text = NetworkMode.WIFI_LAN.label
        }
        fiveGModeButton = RadioButton(this).apply {
            id = android.view.View.generateViewId()
            text = NetworkMode.FIVE_G_CELLULAR.label
        }
        networkModeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(wifiPcModeButton, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(fiveGModeButton, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
            setOnCheckedChangeListener { _, _ -> updateNetworkModeHint() }
        }
        networkModeHintText = TextView(this).apply {
            textSize = 13f
            setPadding(12, 0, 12, 6)
        }
        flipCameraButton = Button(this).apply {
            setOnClickListener { flipCamera() }
        }
        startStopButton = Button(this).apply {
            text = "Start"
            setOnClickListener { if (running) stopSession() else ensurePermissionThenStart() }
        }
        viewLogButton = Button(this).apply {
            text = "View last log"
            setOnClickListener { viewLastLog() }
        }
        exportButton = Button(this).apply {
            text = "Export last log"
            setOnClickListener { exportLog() }
        }
        statusText = TextView(this).apply {
            textSize = 16f
            setPadding(16, 12, 16, 6)
        }
        metricsText = TextView(this).apply {
            textSize = 14f
            setPadding(16, 6, 16, 12)
        }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 16)
            addView(TextView(this@MainActivity).apply {
                text = "EdgeAI YOLO Face Test"
                textSize = 20f
                setPadding(12, 4, 12, 8)
            })
            addView(row(
                labeledField("Server IP / host", hostInput),
                labeledField("Port", portInput)
            ))
            addView(TextView(this@MainActivity).apply {
                text = "Input source"
                textSize = 14f
                setPadding(12, 8, 12, 0)
            })
            addView(inputSourceGroup)
            addView(inputSourceHintText)
            addView(pickVideoButton)
            addView(TextView(this@MainActivity).apply {
                text = "Network path"
                textSize = 14f
                setPadding(12, 8, 12, 0)
            })
            addView(networkModeGroup)
            addView(networkModeHintText)
            addView(row(
                labeledField("Send FPS", fpsInput),
                labeledField("YOLO image size", imgszInput)
            ))
            addView(row(
                labeledField("Confidence threshold", confInput),
                labeledField("JPEG quality", jpegInput)
            ))
            addView(labeledField("Upload long edge (px, 0 = no downscale)", sendSizeInput))
            addView(flipCameraButton)
            addView(row(startStopButton, exportButton))
            addView(viewLogButton)
            addView(probeButton)
            addView(statusText)
            addView(metricsText)
        }

        val viewport = FrameLayout(this).apply {
            addView(previewView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            addView(replayImage, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(viewport, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ))
            addView(ScrollView(this@MainActivity).apply { addView(controls) },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        setContentView(root)
    }

    private fun row(left: android.view.View, right: android.view.View): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun labeledField(label: String, input: EditText): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 12f
                setPadding(12, 6, 12, 0)
            })
            addView(input)
        }
    }

    private fun editText(hintText: String, value: String, input: Int = InputType.TYPE_CLASS_TEXT): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(value)
            inputType = input
            setSingleLine(true)
            setPadding(12, 4, 12, 4)
        }
    }

    private fun loadPrefs() {
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        hostInput.setText(prefs.getString("host", hostInput.text.toString()))
        portInput.setText(prefs.getString("port", portInput.text.toString()))
        fpsInput.setText(prefs.getString("fps", fpsInput.text.toString()))
        imgszInput.setText(prefs.getString("imgsz", imgszInput.text.toString()))
        confInput.setText(prefs.getString("conf", confInput.text.toString()))
        jpegInput.setText(prefs.getString("jpeg", jpegInput.text.toString()))
        sendSizeInput.setText(prefs.getString("send_long_edge", sendSizeInput.text.toString()))
        val mode = prefs.getString("network_mode", null)?.let { NetworkMode.fromPrefValue(it) }
            ?: if (prefs.contains("cellular_only") && prefs.getBoolean("cellular_only", true)) {
                NetworkMode.FIVE_G_CELLULAR
            } else {
                DEFAULT_NETWORK_MODE
        }
        setNetworkMode(mode)
        val source = prefs.getString("input_source", null)?.let { InputSource.fromPrefValue(it) }
            ?: InputSource.LIVE_CAMERA
        inputSourceGroup.check(
            when (source) {
                InputSource.LIVE_CAMERA -> liveCameraButton.id
                InputSource.UPLOADED_VIDEO -> uploadedVideoButton.id
            }
        )
        updateInputSourceHint()
        selectedCamera = prefs.getString("camera_lens", null)?.let { CameraLens.fromPrefValue(it) }
            ?: CameraLens.BACK
        updateCameraButton()
    }

    private fun savePrefs() {
        val mode = selectedNetworkMode()
        getSharedPreferences("settings", MODE_PRIVATE).edit()
            .putString("host", hostInput.text.toString().trim())
            .putString("port", portInput.text.toString().trim())
            .putString("fps", fpsInput.text.toString().trim())
            .putString("imgsz", imgszInput.text.toString().trim())
            .putString("conf", confInput.text.toString().trim())
            .putString("jpeg", jpegInput.text.toString().trim())
            .putString("send_long_edge", sendSizeInput.text.toString().trim())
            .putString("input_source", selectedInputSource().prefValue)
            .putString("network_mode", mode.prefValue)
            .putBoolean("cellular_only", mode.requiresCellular)
            .putString("camera_lens", selectedCamera.prefValue)
            .apply()
    }

    private fun ensurePermissionThenStart() {
        // Video replay never touches the camera, so it needs no camera permission.
        if (selectedInputSource() == InputSource.UPLOADED_VIDEO) {
            startSession()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startSession()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun selectedInputSource(): InputSource {
        return if (inputSourceGroup.checkedRadioButtonId == uploadedVideoButton.id) {
            InputSource.UPLOADED_VIDEO
        } else {
            InputSource.LIVE_CAMERA
        }
    }

    private fun updateInputSourceHint() {
        val source = selectedInputSource()
        pickVideoButton.visibility = if (source == InputSource.UPLOADED_VIDEO) {
            android.view.View.VISIBLE
        } else {
            android.view.View.GONE
        }
        inputSourceHintText.text = when (source) {
            InputSource.LIVE_CAMERA ->
                "Uses the phone camera. Frame content differs between runs."
            InputSource.UPLOADED_VIDEO -> {
                val chosen = if (selectedVideoName.isBlank()) "no file chosen" else selectedVideoName
                "Replays identical frames on every run, so local and cloud are " +
                    "compared on the same bytes. Selected: $chosen"
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) return cursor.getString(index) ?: uri.lastPathSegment.orEmpty()
        }
        return uri.lastPathSegment.orEmpty()
    }

    private fun startSession() {
        val config = try {
            readConfig()
        } catch (exc: IllegalArgumentException) {
            toast(exc.message ?: "Invalid settings")
            return
        }
        savePrefs()
        currentConfig = config
        running = true
        startStopButton.text = "Stop"
        resetSessionLog(config)
        setStatus("Starting...")

        if (config.networkMode.requiresCellular) {
            requestCellularNetwork(config)
        } else {
            startSocketAndCamera(config, null)
        }
    }

    private fun stopSession(reason: String? = null) {
        if (!running && client == null && cameraProvider == null) return
        running = false
        currentConfig = null
        startStopButton.text = "Start"
        inFlight.set(false)
        cameraProvider?.unbindAll()
        cameraProvider = null
        // Free the cached JPEGs; the replay loop exits on its own via `running`.
        videoFrames = emptyList()
        replayImage.setImageDrawable(null)
        replayImage.visibility = android.view.View.GONE
        networkExecutor.execute {
            client?.close()
            client = null
        }
        cellularCallback?.let { callback ->
            runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
        }
        cellularCallback = null
        connectivityManager?.bindProcessToNetwork(null)
        val saved = saveLogFileIfNeeded()
        setStatus(
            when {
                reason != null && saved != null -> "$reason. Log saved: ${saved.name}"
                reason != null -> reason
                saved != null -> "Stopped. Log saved: ${saved.name}"
                else -> "Stopped"
            }
        )
    }

    private fun requestCellularNetwork(config: SessionConfig) {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                connectivityManager?.bindProcessToNetwork(network)
                runOnUiThread {
                    if (running) {
                        startSocketAndCamera(config, network)
                    }
                }
            }

            override fun onLost(network: Network) {
                runOnUiThread {
                    stopSession("Cellular network lost")
                }
            }
        }
        cellularCallback = callback
        setStatus("Waiting for cellular network for ${config.networkMode.label}...")
        connectivityManager?.requestNetwork(request, callback)
    }

    private fun startSocketAndCamera(config: SessionConfig, network: Network?) {
        networkExecutor.execute {
            try {
                if (!running) return@execute
                val socketFactory = network?.socketFactory ?: SocketFactory.getDefault()
                val newClient = FaceFlagSocket(config.host, config.port, socketFactory)
                val serverInfo = newClient.connect()
                if (!running) {
                    newClient.close()
                    return@execute
                }
                client = newClient
                runOnUiThread {
                    if (running) {
                        setStatus(
                            "${config.networkMode.label}: connected to ${config.host}:${config.port}\n" +
                                "Model ${serverInfo.model} on ${serverInfo.device}"
                        )
                        if (config.inputSource == InputSource.UPLOADED_VIDEO) {
                            prepareVideoThenReplay(config)
                        } else {
                            startCamera(config)
                        }
                    }
                }
            } catch (exc: Exception) {
                runOnUiThread {
                    if (running) {
                        stopSession("Connection failed: ${exc.message}")
                    }
                }
            }
        }
    }

    /**
     * Decodes and JPEG-encodes the whole clip *before* any measurement starts.
     *
     * Doing the work up front is the point: video decode and JPEG compression
     * stay entirely outside the measured window, so replay swaps only the frame
     * source and leaves the transport path untouched.
     */
    private fun prepareVideoThenReplay(config: SessionConfig) {
        val uri = selectedVideoUri
        if (uri == null) {
            stopSession("No video selected")
            return
        }
        replayImage.visibility = android.view.View.VISIBLE
        setStatus("Preparing video...")
        replayExecutor.execute {
            val prepared = try {
                decodeVideoFrames(config, uri) { done, total ->
                    runOnUiThread { setStatus("Preparing video... $done/$total frames") }
                }
            } catch (exc: Exception) {
                runOnUiThread { stopSession("Video decode failed: ${exc.message}") }
                return@execute
            }
            if (prepared.isEmpty()) {
                runOnUiThread { stopSession("No frames decoded from video") }
                return@execute
            }
            videoFrames = prepared
            runOnUiThread {
                if (running) setStatus("Replaying ${prepared.size} frames at ${config.sendFps} fps")
            }
            replayFrames(config, prepared)
        }
    }

    private fun decodeVideoFrames(
        config: SessionConfig,
        uri: Uri,
        onProgress: (Int, Int) -> Unit
    ): List<VideoFrame> {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val stepMs = (1000L / config.sendFps).coerceAtLeast(1L)
            val expected = ((durationMs / stepMs).toInt() + 1).coerceAtMost(MAX_VIDEO_FRAMES)
            val frames = ArrayList<VideoFrame>(expected)
            var positionMs = 0L
            while (positionMs < durationMs && frames.size < MAX_VIDEO_FRAMES && running) {
                val bitmap = retriever.getFrameAtTime(
                    positionMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST
                )
                if (bitmap != null) {
                    frames.add(VideoFrame(bitmapToJpeg(bitmap, config), positionMs))
                    bitmap.recycle()
                    onProgress(frames.size, expected)
                }
                positionMs += stepMs
            }
            return frames
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Same downscale rule and JPEG quality as the live path, so payloads match. */
    private fun bitmapToJpeg(bitmap: Bitmap, config: SessionConfig): EncodedFrame {
        val longEdge = maxOf(bitmap.width, bitmap.height)
        val scale = if (config.sendLongEdge in 1 until longEdge) {
            config.sendLongEdge.toDouble() / longEdge
        } else {
            1.0
        }
        val width = ((bitmap.width * scale).toInt() / 2 * 2).coerceAtLeast(2)
        val height = ((bitmap.height * scale).toInt() / 2 * 2).coerceAtLeast(2)
        val scaled = if (width != bitmap.width || height != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        } else {
            bitmap
        }
        val stream = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, config.jpegQuality, stream)
        if (scaled !== bitmap) scaled.recycle()
        return EncodedFrame(stream.toByteArray(), width, height)
    }

    /**
     * Sends the cached frames on a monotonic schedule, dropping rather than
     * queueing when a request is still in flight, exactly as the live path does.
     */
    private fun replayFrames(config: SessionConfig, frames: List<VideoFrame>) {
        val intervalMs = (1000L / config.sendFps).coerceAtLeast(1L)
        var dueAt = SystemClock.elapsedRealtime()
        for ((index, frame) in frames.withIndex()) {
            if (!running) return
            dueAt += intervalMs
            val waitMs = dueAt - SystemClock.elapsedRealtime()
            if (waitMs > 0) {
                try {
                    Thread.sleep(waitMs)
                } catch (exc: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            } else {
                skippedThrottle += 1
            }
            if (!running) return
            if (!inFlight.compareAndSet(false, true)) {
                skippedBusy += 1
                continue
            }
            val throttleDelta = skippedThrottle - loggedSkippedThrottle
            val busyDelta = skippedBusy - loggedSkippedBusy
            loggedSkippedThrottle = skippedThrottle
            loggedSkippedBusy = skippedBusy
            val currentFrame = ++frameIndex
            runOnUiThread {
                if (running) {
                    replayImage.setImageBitmap(
                        BitmapFactory.decodeByteArray(frame.encoded.bytes, 0, frame.encoded.bytes.size)
                    )
                }
            }
            submitFrame(
                config = config,
                frame = currentFrame,
                captureWallMs = System.currentTimeMillis(),
                encoded = frame.encoded,
                sourceWidth = frame.encoded.width,
                sourceHeight = frame.encoded.height,
                // Decode and encode happened during preparation, outside the
                // measured window, so there is no per-frame capture cost here.
                cameraToAnalysisMs = 0.0,
                encodeMs = 0.0,
                videoPositionMs = frame.presentationMs,
                videoFrameIndex = index.toLong(),
                throttleAtSend = skippedThrottle,
                busyAtSend = skippedBusy,
                throttleDelta = throttleDelta,
                busyDelta = busyDelta
            )
        }
        runOnUiThread { if (running) stopSession("Replay complete") }
    }

    private fun startCamera(config: SessionConfig) {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            if (!running) return@addListener
            val provider = providerFuture.get()
            cameraProvider = provider
            val preview = Preview.Builder().build().apply {
                setSurfaceProvider(previewView.surfaceProvider)
            }
            // setTargetResolution is only a hint and the old logs never recorded
            // what the camera actually handed back, so the true analysis size was
            // unknown. Pin it explicitly and log source_width/source_height too.
            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(640, 480),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .apply {
                    setAnalyzer(cameraExecutor) { image ->
                        handleImage(config, image)
                    }
                }

            provider.unbindAll()
            provider.bindToLifecycle(
                this,
                selectedCamera.cameraSelector,
                preview,
                analysis
            )
        }, ContextCompat.getMainExecutor(this))
    }

    private fun handleImage(config: SessionConfig, image: ImageProxy) {
        if (!running) {
            image.close()
            return
        }

        val nowNs = System.nanoTime()
        val minIntervalNs = 1_000_000_000L / config.sendFps
        if (nowNs - lastSentNs < minIntervalNs) {
            skippedThrottle += 1
            image.close()
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            skippedBusy += 1
            image.close()
            return
        }

        lastSentNs = nowNs
        val currentFrame = ++frameIndex
        val captureWallMs = System.currentTimeMillis()
        // How long the frame took to reach us from the sensor. CameraX stamps
        // ImageInfo.timestamp on the elapsed-realtime clock.
        val cameraToAnalysisMs =
            (SystemClock.elapsedRealtimeNanos() - image.imageInfo.timestamp) / 1_000_000.0
        val sourceWidth = image.width
        val sourceHeight = image.height
        val encodeStartNs = System.nanoTime()
        val encoded = try {
            imageToJpeg(image, config.jpegQuality, config.sendLongEdge)
        } catch (exc: Exception) {
            inFlight.set(false)
            postError("JPEG encode failed: ${exc.message}")
            return
        } finally {
            image.close()
        }
        val encodeMs = elapsedMs(encodeStartNs)

        // Per-row deltas. The cumulative counters can only ever go up, so a
        // rising total says nothing on its own; the delta is what shows whether
        // the drop rate is stable or actually running away.
        val throttleDelta = skippedThrottle - loggedSkippedThrottle
        val busyDelta = skippedBusy - loggedSkippedBusy
        loggedSkippedThrottle = skippedThrottle
        loggedSkippedBusy = skippedBusy
        val throttleAtSend = skippedThrottle
        val busyAtSend = skippedBusy

        submitFrame(
            config = config,
            frame = currentFrame,
            captureWallMs = captureWallMs,
            encoded = encoded,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            cameraToAnalysisMs = cameraToAnalysisMs,
            encodeMs = encodeMs,
            videoPositionMs = -1L,
            videoFrameIndex = -1L,
            throttleAtSend = throttleAtSend,
            busyAtSend = busyAtSend,
            throttleDelta = throttleDelta,
            busyDelta = busyDelta
        )
    }

    /**
     * The single send path. Live camera frames and replayed video frames both
     * arrive here, so the only difference between the two modes is where the
     * JPEG came from -- the socket, the timing points and the in-flight gate are
     * identical. Caller must already hold the inFlight gate.
     */
    private fun submitFrame(
        config: SessionConfig,
        frame: Long,
        captureWallMs: Long,
        encoded: EncodedFrame,
        sourceWidth: Int,
        sourceHeight: Int,
        cameraToAnalysisMs: Double,
        encodeMs: Double,
        videoPositionMs: Long,
        videoFrameIndex: Long,
        throttleAtSend: Long,
        busyAtSend: Long,
        throttleDelta: Long,
        busyDelta: Long
    ) {
        val enqueueNs = System.nanoTime()
        networkExecutor.execute {
            // Time this frame spent waiting for the network thread. The inFlight
            // gate should keep this at ~0; logging it turns "there is no app
            // queue" from an assertion into a measurement.
            val networkExecutorQueueMs = (System.nanoTime() - enqueueNs) / 1_000_000.0
            try {
                if (!running) return@execute
                val activeClient = client ?: throw IOException("Not connected")
                val response = activeClient.predict(frame, config.imgsz, config.conf, encoded.bytes)
                if (!running) return@execute
                val totalMs = encodeMs + response.roundTripMs
                val captureToResultMs =
                    cameraToAnalysisMs + encodeMs + networkExecutorQueueMs + response.roundTripMs
                runOnUiThread {
                    recordResult(
                        config = config,
                        frame = frame,
                        captureWallMs = captureWallMs,
                        encoded = encoded,
                        sourceWidth = sourceWidth,
                        sourceHeight = sourceHeight,
                        cameraToAnalysisMs = cameraToAnalysisMs,
                        encodeMs = encodeMs,
                        networkExecutorQueueMs = networkExecutorQueueMs,
                        response = response,
                        totalMs = totalMs,
                        captureToResultMs = captureToResultMs,
                        videoPositionMs = videoPositionMs,
                        videoFrameIndex = videoFrameIndex,
                        throttleAtSend = throttleAtSend,
                        busyAtSend = busyAtSend,
                        throttleDelta = throttleDelta,
                        busyDelta = busyDelta
                    )
                }
            } catch (exc: Exception) {
                if (running) {
                    postError("Inference failed: ${exc.message}")
                }
            } finally {
                inFlight.set(false)
            }
        }
    }

    private fun recordResult(
        config: SessionConfig,
        frame: Long,
        captureWallMs: Long,
        encoded: EncodedFrame,
        sourceWidth: Int,
        sourceHeight: Int,
        cameraToAnalysisMs: Double,
        encodeMs: Double,
        networkExecutorQueueMs: Double,
        response: InferenceResponse,
        totalMs: Double,
        captureToResultMs: Double,
        videoPositionMs: Long,
        videoFrameIndex: Long,
        throttleAtSend: Long,
        busyAtSend: Long,
        throttleDelta: Long,
        busyDelta: Long
    ) {
        if (!running) return
        // Percentiles track the same quantity the headline reports.
        latenciesMs.add(captureToResultMs)
        val state = if (response.faceCount > 0) "FACE_PRESENT" else "FACE_NOT_PRESENT"
        logRows.append(
            listOf(
                frame,
                captureWallMs,
                config.networkMode.prefValue,
                config.inputSource.prefValue,
                videoPositionMs,
                videoFrameIndex,
                selectedCamera.prefValue,
                config.host,
                config.port,
                config.sendFps,
                config.imgsz,
                config.conf,
                config.jpegQuality,
                config.sendLongEdge,
                sourceWidth,
                sourceHeight,
                encoded.width,
                encoded.height,
                encoded.bytes.size,
                format(cameraToAnalysisMs),
                format(encodeMs),
                format(networkExecutorQueueMs),
                format(response.socketWriteFlushMs),
                format(response.uplinkOneWayMs),
                format(response.clockSyncRttMs),
                response.clockSyncAgeMs,
                format(response.uploadAckMs),
                format(response.serverRecvSpanMs),
                format(response.timeToFirstResponseByteMs),
                format(response.postAckToFirstByteMs),
                format(response.responseReadMs),
                format(response.roundTripMs),
                format(totalMs),
                format(captureToResultMs),
                response.faceCount,
                state,
                format(response.jpegDecodeMs),
                format(response.modelQueueMs),
                format(response.predictMs),
                format(response.responseBuildMs),
                format(response.serverProcessMs),
                format(response.preprocessMs),
                format(response.inferenceMs),
                format(response.postprocessMs),
                format(response.serverWallMs),
                response.decodedWidth,
                response.decodedHeight,
                response.device,
                response.model,
                throttleAtSend,
                busyAtSend,
                throttleDelta,
                busyDelta
            ).joinToString(",")
        ).append('\n')

        setStatus("$state faces=${response.faceCount}")
        val oneWay = if (response.uplinkOneWayMs >= 0) {
            "${format(response.uplinkOneWayMs)} ms (+/-${format(response.clockSyncRttMs / 2)})"
        } else {
            "n/a"
        }
        metricsText.text =
            "PHONE -> DGX one way $oneWay\n" +
            "End to end ${format(captureToResultMs)} ms | P50 ${format(percentile(0.50))} ms | P95 ${format(percentile(0.95))} ms\n" +
            "Upload-to-ack ${format(response.uploadAckMs)} ms | ${encoded.bytes.size / 1024} KB @ ${encoded.width}x${encoded.height}\n" +
            "Encode ${format(encodeMs)} ms | app queue ${format(networkExecutorQueueMs)} ms | body read ${format(response.responseReadMs)} ms\n" +
            "Server process ${format(response.serverProcessMs)} ms | predict ${format(response.predictMs)} ms\n" +
            "Skipped throttle=$throttleAtSend (+$throttleDelta) busy=$busyAtSend (+$busyDelta)"
    }

    private fun resetSessionLog(config: SessionConfig) {
        lastSentNs = 0L
        frameIndex = 0L
        skippedThrottle = 0L
        skippedBusy = 0L
        loggedSkippedThrottle = 0L
        loggedSkippedBusy = 0L
        latenciesMs.clear()
        lastLogFile = null
        logRows.clear()
        logRows.append("# EdgeAI YOLO mobile session\n")
        logRows.append("# app_version=${appVersionName()}, schema=2\n")
        logRows.append("# endpoint=${config.host}:${config.port}, network_mode=${config.networkMode.prefValue}, cellular_only=${config.networkMode.requiresCellular}, camera=${selectedCamera.prefValue}\n")
        logRows.append("# source_mode=${config.inputSource.prefValue}, source_filename=${selectedVideoName.ifBlank { "n/a" }}\n")
        logRows.append("# send_long_edge=${config.sendLongEdge}, jpeg_quality=${config.jpegQuality}, imgsz=${config.imgsz}\n")
        logRows.append("# request_response_ms replaces v1 round_trip_ms (same measurement point, honest name)\n")
        logRows.append(SESSION_CSV_HEADER)
    }

    /**
     * Sweeps payload size against idle gap with no camera and no inference.
     *
     * Reading the resulting CSV:
     *  - intercept at 0 KB with 0 ms idle  -> fixed path cost (routing, proxy, RTT)
     *  - slope against request_kb          -> achievable uplink throughput
     *  - rise with idle_gap_ms             -> idle/DRX wake-up cost, if any
     *  - server_payload_recv_ms            -> uplink duration measured server-side
     *
     * That separates the four candidate explanations without needing a RAN trace,
     * and it runs on the same socket and port as the real session.
     */
    private fun startTransportProbe() {
        if (running) {
            toast("Stop the session before running the probe")
            return
        }
        if (probeRunning) {
            toast("Probe already running")
            return
        }
        val config = try {
            readConfig()
        } catch (exc: IllegalArgumentException) {
            toast(exc.message ?: "Invalid settings")
            return
        }
        savePrefs()
        probeRunning = true
        probeButton.isEnabled = false
        setStatus("Transport probe starting...")

        val runProbe = { network: Network? ->
            networkExecutor.execute {
                // Randomise the order. Running every 0 ms case first and every
                // 1000 ms case last would confound idle gap with elapsed time,
                // so drift, thermals or Wi-Fi power saving could masquerade as a
                // clean idle penalty. The seed keeps the run reproducible.
                val plan = ArrayList<Pair<Int, Long>>()
                for (idleGapMs in PROBE_IDLE_GAPS_MS) {
                    for (requestKb in PROBE_REQUEST_KB) {
                        repeat(PROBE_REPEATS) { plan.add(requestKb to idleGapMs) }
                    }
                }
                plan.shuffle(java.util.Random(PROBE_SEED))

                val rows = StringBuilder()
                rows.append("# EdgeAI transport probe\n")
                rows.append("# app_version=${appVersionName()}\n")
                rows.append("# endpoint=${config.host}:${config.port}, network_mode=${config.networkMode.prefValue}\n")
                rows.append("# order=randomised, seed=$PROBE_SEED, samples=${plan.size}\n")
                rows.append(PROBE_CSV_HEADER)
                var probeClient: FaceFlagSocket? = null
                try {
                    val socketFactory = network?.socketFactory ?: SocketFactory.getDefault()
                    probeClient = FaceFlagSocket(config.host, config.port, socketFactory)
                    probeClient.connect()

                    var sample = 0
                    var lastResponseAt = SystemClock.elapsedRealtime()
                    for ((requestKb, idleGapMs) in plan) {
                        if (!probeRunning) throw IOException("Probe cancelled")
                        if (idleGapMs > 0) Thread.sleep(idleGapMs)
                        // Actual idle, not the requested sleep: scheduling and
                        // the previous response's tail both add to it.
                        val actualIdleMs = SystemClock.elapsedRealtime() - lastResponseAt
                        val result = probeClient.echo(
                            seq = sample,
                            requestBytes = requestKb * 1024,
                            responseBytes = 0
                        )
                        lastResponseAt = SystemClock.elapsedRealtime()
                        sample += 1
                        rows.append(
                            listOf(
                                sample,
                                requestKb,
                                0,
                                idleGapMs,
                                actualIdleMs,
                                format(result.socketWriteFlushMs),
                                format(result.timeToFirstResponseByteMs),
                                format(result.responseReadMs),
                                format(result.requestResponseMs),
                                format(result.serverPayloadRecvMs)
                            ).joinToString(",")
                        ).append('\n')
                        val progress = "Probe $sample/${plan.size}: ${requestKb} KB / idle " +
                            "${idleGapMs} ms -> ${format(result.requestResponseMs)} ms"
                        runOnUiThread { setStatus(progress) }
                    }
                    val file = saveProbeFile(rows.toString())
                    runOnUiThread {
                        setStatus("Probe complete. Saved ${file.name}")
                        toast("Probe saved: ${file.name}")
                    }
                } catch (exc: Exception) {
                    runOnUiThread { setStatus("Probe failed: ${exc.message}") }
                } finally {
                    runCatching { probeClient?.close() }
                    runOnUiThread {
                        probeRunning = false
                        probeButton.isEnabled = true
                        connectivityManager?.bindProcessToNetwork(null)
                        cellularCallback?.let { cb ->
                            runCatching { connectivityManager?.unregisterNetworkCallback(cb) }
                        }
                        cellularCallback = null
                    }
                }
            }
        }

        if (config.networkMode.requiresCellular) {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                private var started = false
                override fun onAvailable(network: Network) {
                    if (started) return
                    started = true
                    connectivityManager?.bindProcessToNetwork(network)
                    runProbe(network)
                }
            }
            cellularCallback = callback
            connectivityManager?.requestNetwork(request, callback)
        } else {
            runProbe(null)
        }
    }

    private fun saveProbeFile(contents: String): File {
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "sessions")
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "edgeai_transport_probe_$stamp.csv")
        file.writeText(contents, Charsets.UTF_8)
        lastLogFile = file
        return file
    }

    private fun exportLog() {
        if (logRows.isEmpty() && latestLogFile() == null) {
            toast("No session log yet")
            return
        }
        val file = saveLogFileIfNeeded() ?: latestLogFile() ?: run {
            toast("No frame results yet")
            return
        }
        shareLogFile(file)
    }

    private fun shareLogFile(file: File) {
        val uri = FileProvider.getUriForFile(this, "${packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share session log"))
    }

    private fun viewLastLog() {
        val file = saveLogFileIfNeeded() ?: latestLogFile() ?: run {
            toast("No saved log yet")
            return
        }
        val preview = file.readLines(Charsets.UTF_8)
            .take(120)
            .joinToString("\n")
            .ifBlank { "(empty log)" }
        val textView = TextView(this).apply {
            text = preview
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(24, 18, 24, 18)
        }
        AlertDialog.Builder(this)
            .setTitle(file.name)
            .setView(ScrollView(this).apply { addView(textView) })
            .setNegativeButton("Share") { _, _ -> shareLogFile(file) }
            .setPositiveButton("Close", null)
            .show()
    }

    private fun saveLogFileIfNeeded(): File? {
        if (frameIndex == 0L || logRows.isEmpty()) return null
        lastLogFile?.let { existing ->
            existing.writeText(logRows.toString(), Charsets.UTF_8)
            return existing
        }

        val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "sessions")
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "edgeai_yolo_session_$stamp.csv")
        file.writeText(logRows.toString(), Charsets.UTF_8)
        lastLogFile = file
        return file
    }

    private fun latestLogFile(): File? {
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "sessions")
        return dir.listFiles { file -> file.isFile && file.name.endsWith(".csv") }
            ?.maxByOrNull { it.lastModified() }
    }

    private fun readConfig(): SessionConfig {
        val host = hostInput.text.toString().trim()
        require(host.isNotBlank()) { "Host is required" }
        val port = portInput.text.toString().trim().toIntOrNull()
        require(port != null && port in 1..65535) { "Port must be 1-65535" }
        val fps = fpsInput.text.toString().trim().toIntOrNull()
        require(fps != null && fps in 1..30) { "Send FPS must be 1-30" }
        val imgsz = imgszInput.text.toString().trim().toIntOrNull()
        require(imgsz != null && imgsz in 160..1280) { "YOLO imgsz must be 160-1280" }
        val conf = confInput.text.toString().trim().toDoubleOrNull()
        require(conf != null && conf in 0.01..0.99) { "Confidence must be 0.01-0.99" }
        val jpeg = jpegInput.text.toString().trim().toIntOrNull()
        require(jpeg != null && jpeg in 30..100) { "JPEG quality must be 30-100" }
        val sendLongEdge = sendSizeInput.text.toString().trim().toIntOrNull()
        require(sendLongEdge != null && (sendLongEdge == 0 || sendLongEdge in 160..1920)) {
            "Upload long edge must be 0 or 160-1920"
        }
        val inputSource = selectedInputSource()
        require(inputSource != InputSource.UPLOADED_VIDEO || selectedVideoUri != null) {
            "Choose a video file first"
        }
        return SessionConfig(
            host, port, fps, imgsz, conf, jpeg, selectedNetworkMode(), sendLongEdge, inputSource
        )
    }

    private fun flipCamera() {
        selectedCamera = when (selectedCamera) {
            CameraLens.BACK -> CameraLens.FRONT
            CameraLens.FRONT -> CameraLens.BACK
        }
        savePrefs()
        updateCameraButton()
        if (running) {
            currentConfig?.let { startCamera(it) }
        }
    }

    private fun updateCameraButton() {
        flipCameraButton.text = when (selectedCamera) {
            CameraLens.BACK -> "Camera: Back"
            CameraLens.FRONT -> "Camera: Front"
        }
    }

    private fun selectedNetworkMode(): NetworkMode {
        return if (networkModeGroup.checkedRadioButtonId == fiveGModeButton.id) {
            NetworkMode.FIVE_G_CELLULAR
        } else {
            NetworkMode.WIFI_LAN
        }
    }

    private fun setNetworkMode(mode: NetworkMode) {
        networkModeGroup.check(
            when (mode) {
                NetworkMode.WIFI_LAN -> wifiPcModeButton.id
                NetworkMode.FIVE_G_CELLULAR -> fiveGModeButton.id
            }
        )
        updateNetworkModeHint()
    }

    private fun updateNetworkModeHint() {
        val mode = selectedNetworkMode()
        networkModeHintText.text = when (mode) {
            NetworkMode.WIFI_LAN -> "Uses the phone's current Wi-Fi/LAN. Use this first to prove the app and server work."
            NetworkMode.FIVE_G_CELLULAR -> "Binds only this app to cellular. Use for the measured 5G run with a server reachable through the lab network."
        }
    }

    private fun setStatus(message: String) {
        statusText.text = message
    }

    private fun postError(message: String) {
        runOnUiThread {
            setStatus(message)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun percentile(pct: Double): Double {
        if (latenciesMs.isEmpty()) return 0.0
        val sorted = latenciesMs.sorted()
        val pos = (sorted.size - 1) * pct
        val lower = pos.toInt()
        val upper = (lower + 1).coerceAtMost(sorted.lastIndex)
        val weight = pos - lower
        return sorted[lower] * (1.0 - weight) + sorted[upper] * weight
    }

    private fun format(value: Double): String = String.format(Locale.US, "%.3f", value)

    private fun elapsedMs(startNs: Long): Double = (System.nanoTime() - startNs) / 1_000_000.0

    @Suppress("DEPRECATION")
    private fun appVersionName(): String {
        return packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
    }

    /**
     * Encodes the analysis frame, downscaling to [sendLongEdge] first.
     *
     * The server resizes to imgsz before inference anyway, so every pixel above
     * that is paid for on the uplink and then thrown away. Scaling here shrinks
     * both the bytes on the wire and the conversion work.
     */
    private fun imageToJpeg(image: ImageProxy, quality: Int, sendLongEdge: Int): EncodedFrame {
        val srcWidth = image.width
        val srcHeight = image.height
        val longEdge = maxOf(srcWidth, srcHeight)
        val scale = if (sendLongEdge in 1 until longEdge) {
            sendLongEdge.toDouble() / longEdge
        } else {
            1.0
        }
        // JPEG chroma subsampling needs even dimensions.
        val dstWidth = ((srcWidth * scale).toInt() / 2 * 2).coerceAtLeast(2)
        val dstHeight = ((srcHeight * scale).toInt() / 2 * 2).coerceAtLeast(2)

        val nv21 = yuv420ToNv21(image, dstWidth, dstHeight)
        val stream = ByteArrayOutputStream()
        val yuv = YuvImage(nv21, ImageFormat.NV21, dstWidth, dstHeight, null)
        if (!yuv.compressToJpeg(Rect(0, 0, dstWidth, dstHeight), quality, stream)) {
            throw IOException("compressToJpeg returned false")
        }
        return EncodedFrame(stream.toByteArray(), dstWidth, dstHeight)
    }

    /**
     * YUV_420_888 to NV21, optionally downscaling by nearest neighbour.
     *
     * The 1:1 path copies whole rows in bulk. The previous version read one byte
     * per call through ByteBuffer.get(index), which is hundreds of thousands of
     * bounds-checked calls per frame and was the bulk of the ~57 ms encode time.
     */
    private fun yuv420ToNv21(image: ImageProxy, dstWidth: Int, dstHeight: Int): ByteArray {
        val srcWidth = image.width
        val srcHeight = image.height
        val out = ByteArray(dstWidth * dstHeight + dstWidth * dstHeight / 2)
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer

        var outIndex = 0
        if (dstWidth == srcWidth && dstHeight == srcHeight && yPlane.pixelStride == 1) {
            val rowStride = yPlane.rowStride
            for (row in 0 until srcHeight) {
                yBuffer.position(row * rowStride)
                yBuffer.get(out, outIndex, srcWidth)
                outIndex += srcWidth
            }
        } else {
            val yPixelStride = yPlane.pixelStride
            val yRowStride = yPlane.rowStride
            val rowScratch = ByteArray(yRowStride)
            var lastSrcRow = -1
            for (row in 0 until dstHeight) {
                val srcRow = row * srcHeight / dstHeight
                if (srcRow != lastSrcRow) {
                    yBuffer.position(srcRow * yRowStride)
                    yBuffer.get(rowScratch, 0, minOf(yRowStride, yBuffer.remaining()))
                    lastSrcRow = srcRow
                }
                for (col in 0 until dstWidth) {
                    out[outIndex++] = rowScratch[(col * srcWidth / dstWidth) * yPixelStride]
                }
            }
        }

        val dstChromaHeight = dstHeight / 2
        val dstChromaWidth = dstWidth / 2
        val srcChromaHeight = srcHeight / 2
        val srcChromaWidth = srcWidth / 2
        val uPixelStride = uPlane.pixelStride
        val vPixelStride = vPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val uScratch = ByteArray(uRowStride)
        val vScratch = ByteArray(vRowStride)
        var lastChromaRow = -1
        for (row in 0 until dstChromaHeight) {
            val srcRow = row * srcChromaHeight / dstChromaHeight
            if (srcRow != lastChromaRow) {
                uBuffer.position(minOf(srcRow * uRowStride, uBuffer.limit()))
                uBuffer.get(uScratch, 0, minOf(uRowStride, uBuffer.remaining()))
                vBuffer.position(minOf(srcRow * vRowStride, vBuffer.limit()))
                vBuffer.get(vScratch, 0, minOf(vRowStride, vBuffer.remaining()))
                lastChromaRow = srcRow
            }
            for (col in 0 until dstChromaWidth) {
                val srcCol = col * srcChromaWidth / dstChromaWidth
                out[outIndex++] = vScratch[srcCol * vPixelStride]
                out[outIndex++] = uScratch[srcCol * uPixelStride]
            }
        }
        return out
    }
}

/** JPEG bytes plus the dimensions actually encoded (post-downscale). */
private class EncodedFrame(
    val bytes: ByteArray,
    val width: Int,
    val height: Int
)

private const val SESSION_CSV_HEADER =
    "frame,capture_wall_ms,network_mode,source_mode,source_video_ms,video_frame_index," +
        "camera,host,port,send_fps,imgsz,conf,jpeg_quality," +
        "send_long_edge,source_width,source_height,sent_width,sent_height,jpeg_bytes," +
        "camera_to_analysis_ms,encode_ms,network_executor_queue_ms,socket_write_flush_ms," +
        "uplink_one_way_ms,clock_sync_rtt_ms,clock_sync_age_ms,upload_ack_ms,server_recv_span_ms," +
        "time_to_first_response_byte_ms,post_ack_to_first_byte_ms,response_read_ms," +
        "request_response_ms,total_ms,capture_to_result_ms,face_count,state," +
        "jpeg_decode_ms,model_queue_ms,predict_ms,response_build_ms,server_process_ms," +
        "preprocess_ms,inference_ms,postprocess_ms,server_wall_ms,decoded_width,decoded_height," +
        "device,model,skipped_throttle,skipped_busy,skipped_throttle_delta,skipped_busy_delta\n"

/** Payload sizes in KB. 0 isolates fixed path cost from anything size-dependent. */
private val PROBE_REQUEST_KB = intArrayOf(0, 32, 64, 128, 256)

/** Idle gaps in ms before each send, to expose any wake-up or slow-start penalty. */
private val PROBE_IDLE_GAPS_MS = longArrayOf(0, 25, 50, 100, 250, 500, 1000)

private const val PROBE_REPEATS = 5

/** Fixed so a randomised run is still reproducible. Recorded in the CSV header. */
private const val PROBE_SEED = 20260728L

/**
 * How long a clock offset is trusted before re-syncing.
 *
 * Two free-running oscillators drift apart, so the uncertainty band from the
 * initial sync does not cover a five-minute run. Re-syncing keeps the band
 * honest; clock_sync_age_ms records how stale the offset was for each frame.
 */
private const val CLOCK_RESYNC_INTERVAL_MS = 60_000L

private const val PROBE_CSV_HEADER =
    "sample,request_kb,response_kb,idle_gap_ms,actual_idle_ms,socket_write_flush_ms," +
        "time_to_first_response_byte_ms,response_read_ms,request_response_ms,server_recv_span_ms\n"

/** One preprocessed video frame, encoded before any measurement starts. */
private class VideoFrame(
    val encoded: EncodedFrame,
    val presentationMs: Long
)

private enum class InputSource(val prefValue: String, val label: String) {
    LIVE_CAMERA("live_camera", "Live camera"),
    UPLOADED_VIDEO("uploaded_video", "Upload face video");

    companion object {
        fun fromPrefValue(value: String): InputSource? = entries.firstOrNull { it.prefValue == value }
    }
}

/** Safety cap so a long clip cannot exhaust memory during preprocessing. */
private const val MAX_VIDEO_FRAMES = 600

private data class SessionConfig(
    val host: String,
    val port: Int,
    val sendFps: Int,
    val imgsz: Int,
    val conf: Double,
    val jpegQuality: Int,
    val networkMode: NetworkMode,
    /** Longest edge of the frame actually encoded and uploaded. */
    val sendLongEdge: Int,
    val inputSource: InputSource
)

private enum class NetworkMode(
    val prefValue: String,
    val label: String,
    val requiresCellular: Boolean
) {
    WIFI_LAN("wifi_lan", "Wi-Fi / LAN setup", false),
    FIVE_G_CELLULAR("5g_cellular", "5G cellular test", true);

    companion object {
        fun fromPrefValue(value: String): NetworkMode? {
            return entries.firstOrNull { it.prefValue == value }
        }
    }
}

private val DEFAULT_NETWORK_MODE = NetworkMode.WIFI_LAN

private enum class CameraLens(
    val prefValue: String,
    val cameraSelector: CameraSelector
) {
    BACK("back", CameraSelector.DEFAULT_BACK_CAMERA),
    FRONT("front", CameraSelector.DEFAULT_FRONT_CAMERA);

    companion object {
        fun fromPrefValue(value: String): CameraLens? {
            return entries.firstOrNull { it.prefValue == value }
        }
    }
}

private data class InferenceResponse(
    val roundTripMs: Double,
    val faceCount: Int,
    val preprocessMs: Double,
    val inferenceMs: Double,
    val postprocessMs: Double,
    val serverWallMs: Double,
    val device: String,
    val model: String,
    // --- client-side transport decomposition (all milliseconds) ---
    /** Handing header+payload to the kernel and returning from flush(). */
    val socketWriteFlushMs: Double,
    /**
     * Send start until the ack is fully read. Includes uplink, server receive,
     * ack construction and ack downlink -- an upper bound on uplink, not uplink.
     */
    val uploadAckMs: Double,
    /**
     * Application-level one-way estimate: from the start of the phone's send
     * call to completion of the DGX's userspace read, converted with the
     * measured clock offset.
     *
     * This is not radio latency and not an exact figure. It brackets the real
     * transit time and is the closest the application layer can get. Always
     * report it as uplinkOneWayMs +/- clockSyncRttMs / 2; that band covers the
     * path-symmetry assumption plus server scheduling and timestamp noise.
     */
    val uplinkOneWayMs: Double,
    /** Round trip of the best clocksync sample. Bounds the one-way error. */
    val clockSyncRttMs: Double,
    /** Age of that sync when this frame was sent. Drift grows with it. */
    val clockSyncAgeMs: Long,
    /**
     * Server-side first-byte to last-byte span. Shows whether the payload
     * arrived in one burst or spread out; it is not the uplink duration.
     */
    val serverRecvSpanMs: Double,
    /** Send start until the first byte of the result is readable. */
    val timeToFirstResponseByteMs: Double,
    /** Ack received until the first result byte. Server work plus first-byte downlink. */
    val postAckToFirstByteMs: Double,
    /** First result byte until the result is fully read. Body read only, not the full downlink. */
    val responseReadMs: Double,
    // --- server-side decomposition (all milliseconds) ---
    val jpegDecodeMs: Double,
    val modelQueueMs: Double,
    val predictMs: Double,
    /** Building the result dict. Excludes json.dumps and the socket write. */
    val responseBuildMs: Double,
    /** Decode through dict build. Excludes the ack write and the response write. */
    val serverProcessMs: Double,
    val decodedWidth: Int,
    val decodedHeight: Int
)

/** One echo probe sample: no camera, no inference, pure path measurement. */
private data class EchoSample(
    val requestBytes: Int,
    val responseBytes: Int,
    val idleGapMs: Long,
    val socketWriteFlushMs: Double,
    val timeToFirstResponseByteMs: Double,
    val responseReadMs: Double,
    val requestResponseMs: Double,
    val serverPayloadRecvMs: Double
)

private class FaceFlagSocket(
    private val host: String,
    private val port: Int,
    private val socketFactory: SocketFactory
) : Closeable {
    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null

    /** Server clock minus client clock, in ns, from the best clocksync sample. */
    private var clockOffsetNs = 0L

    /** RTT of that best sample. One-way uncertainty is roughly half this. */
    private var clockSyncRttMs = -1.0

    /**
     * Whether [clockOffsetNs] is meaningful.
     *
     * Critical: the two clocks have unrelated arbitrary epochs, so applying an
     * unset offset does not degrade the one-way figure, it produces nonsense
     * that can still be positive and therefore still look like a real reading.
     * Nothing may use the offset unless this is true.
     */
    private var clockSynced = false

    /** elapsedRealtime of the last successful sync, for drift accounting. */
    private var clockSyncAtMs = 0L

    private var capabilities: Set<String> = emptySet()

    fun connect(): ServerInfo {
        close()
        val newSocket = socketFactory.createSocket() as Socket
        newSocket.tcpNoDelay = true
        newSocket.soTimeout = 10_000
        newSocket.connect(InetSocketAddress(host, port), 10_000)
        socket = newSocket
        input = DataInputStream(newSocket.getInputStream())
        output = DataOutputStream(newSocket.getOutputStream())

        send(JSONObject().put("type", "ping"), ByteArray(0))
        val response = receive()
        if (!response.optBoolean("ok", false)) {
            throw IOException(response.optString("error", "Remote server ping failed"))
        }

        capabilities = buildSet {
            response.optJSONArray("capabilities")?.let { array ->
                for (i in 0 until array.length()) add(array.optString(i))
            }
        }

        if (capabilities.contains("clocksync")) {
            // The endpoint says it supports this, so a failure here is a real
            // fault rather than an old server. Refuse the connection instead of
            // running a session whose headline measurement is silently absent.
            if (!syncClock()) {
                throw IOException(
                    "$host:$port advertises clocksync but the handshake failed. " +
                        "One-way latency cannot be measured against this endpoint."
                )
            }
        }
        return ServerInfo(
            device = response.optString("device", "unknown"),
            model = response.optString("model", "unknown")
        )
    }

    /** Re-sync if the offset has aged past [maxAgeMs]. Safe to call between frames. */
    private fun resyncIfStale(maxAgeMs: Long) {
        if (!capabilities.contains("clocksync")) return
        if (clockSynced && SystemClock.elapsedRealtime() - clockSyncAtMs < maxAgeMs) return
        syncClock()
    }

    private fun clockSyncAgeMs(): Long =
        if (clockSynced) SystemClock.elapsedRealtime() - clockSyncAtMs else -1L

    /**
     * NTP-style clock offset estimation over the already-open socket.
     *
     * This is what turns request/response timing into a real "when did the frame
     * leave the phone, when did it reach the DGX" number. Four stamps per
     * sample: t1 client send, t2 server receive, t3 server send, t4 client
     * receive. Offset is ((t2-t1)+(t3-t4))/2 and round trip is (t4-t1)-(t3-t2).
     *
     * The estimate assumes the path is roughly symmetric, so the residual error
     * is bounded by about half the round trip. Keeping the lowest-RTT sample of
     * several is the standard way to minimise that, since a fast sample is the
     * one least distorted by queueing in either direction.
     *
     * Returns whether a usable offset was obtained.
     */
    fun syncClock(samples: Int = 9): Boolean {
        var bestRttNs = Long.MAX_VALUE
        var bestOffsetNs = 0L
        repeat(samples) {
            val t1 = System.nanoTime()
            send(JSONObject().put("type", "clocksync").put("t1", t1), ByteArray(0))
            val reply = receiveTimed()
            val t4 = System.nanoTime()
            if (!reply.header.optBoolean("ok", false)) return@repeat
            val t2 = reply.header.optLong("t2", 0L)
            val t3 = reply.header.optLong("t3", 0L)
            if (t2 == 0L || t3 == 0L) return@repeat
            val rttNs = (t4 - t1) - (t3 - t2)
            if (rttNs in 0 until bestRttNs) {
                bestRttNs = rttNs
                bestOffsetNs = ((t2 - t1) + (t3 - t4)) / 2
            }
        }
        if (bestRttNs == Long.MAX_VALUE) return false
        clockOffsetNs = bestOffsetNs
        clockSyncRttMs = bestRttNs / 1_000_000.0
        clockSyncAtMs = SystemClock.elapsedRealtime()
        clockSynced = true
        return true
    }

    /**
     * Two-phase request.
     *
     * The timer still starts immediately before the socket write, exactly as it
     * did in v1 -- starting it after flush() would hide part of the uplink, and
     * flush() only guarantees the bytes reached the OS, not the radio. What is
     * new is that the server sends a small upload_ack the instant the final
     * payload byte lands, which splits "getting the bytes there" from "decoding
     * and running the model" without the phone and server sharing a clock.
     */
    fun predict(
        frame: Long,
        imgsz: Int,
        conf: Double,
        jpegBytes: ByteArray
    ): InferenceResponse {
        val request = JSONObject()
            .put("type", "infer")
            .put("client_frame", frame)
            .put("imgsz", imgsz)
            .put("conf", conf)
            .put("want_ack", true)
        // Between frames, never mid-measurement. The offset drifts as the two
        // oscillators diverge, so a sync taken once at connect does not stay
        // valid across a five-minute run.
        resyncIfStale(CLOCK_RESYNC_INTERVAL_MS)
        val startNs = System.nanoTime()
        send(request, jpegBytes)
        val writeFlushNs = System.nanoTime()

        val ack = receiveTimed()
        if (!ack.header.optBoolean("ok", false)) {
            throw IOException(ack.header.optString("error", "Remote inference failed"))
        }
        // A v1 server has no ack phase and answers with the result directly.
        val sawAck = ack.header.optString("type") == "upload_ack"
        val result = if (sawAck) receiveTimed() else ack
        if (!result.header.optBoolean("ok", false)) {
            throw IOException(result.header.optString("error", "Remote inference failed"))
        }
        val response = result.header
        val doneNs = result.doneNs

        return InferenceResponse(
            roundTripMs = (doneNs - startNs) / 1_000_000.0,
            faceCount = response.optInt("face_count", 0),
            preprocessMs = response.optDouble("preprocess_ms", 0.0),
            inferenceMs = response.optDouble("inference_ms", 0.0),
            postprocessMs = response.optDouble("postprocess_ms", 0.0),
            serverWallMs = response.optDouble("server_wall_ms", 0.0),
            device = response.optString("device", "unknown"),
            model = response.optString("model", "unknown"),
            socketWriteFlushMs = (writeFlushNs - startNs) / 1_000_000.0,
            uploadAckMs = if (sawAck) (ack.doneNs - startNs) / 1_000_000.0 else -1.0,
            // Requires BOTH the ack and a valid clock offset. Without a real
            // sync the two epochs are unrelated, and the subtraction yields a
            // meaningless value that can still be positive -- i.e. one that
            // looks like a reading. Report nothing rather than that.
            uplinkOneWayMs = if (sawAck && clockSynced) {
                val serverRecvNs = ack.header.optLong("recv_last_byte_ns", 0L)
                if (serverRecvNs != 0L) {
                    ((serverRecvNs - clockOffsetNs) - startNs) / 1_000_000.0
                } else {
                    -1.0
                }
            } else {
                -1.0
            },
            clockSyncRttMs = if (clockSynced) clockSyncRttMs else -1.0,
            clockSyncAgeMs = clockSyncAgeMs(),
            serverRecvSpanMs = if (sawAck) ack.header.optDouble("payload_recv_ms", -1.0) else -1.0,
            timeToFirstResponseByteMs = (result.firstByteNs - startNs) / 1_000_000.0,
            postAckToFirstByteMs = if (sawAck) {
                (result.firstByteNs - ack.doneNs) / 1_000_000.0
            } else {
                -1.0
            },
            responseReadMs = (doneNs - result.firstByteNs) / 1_000_000.0,
            jpegDecodeMs = response.optDouble("jpeg_decode_ms", -1.0),
            modelQueueMs = response.optDouble("model_queue_ms", -1.0),
            predictMs = response.optDouble("predict_ms", -1.0),
            responseBuildMs = response.optDouble("response_build_ms", -1.0),
            serverProcessMs = response.optDouble("server_process_ms", -1.0),
            decodedWidth = response.optInt("decoded_width", 0),
            decodedHeight = response.optInt("decoded_height", 0)
        )
    }

    /** Fixed-size echo with no server-side work, for transport sweeps. */
    fun echo(seq: Int, requestBytes: Int, responseBytes: Int): EchoSample {
        val request = JSONObject()
            .put("type", "echo")
            .put("seq", seq)
            .put("response_bytes", responseBytes)
        val payload = ByteArray(requestBytes)
        val startNs = System.nanoTime()
        send(request, payload)
        val writeFlushNs = System.nanoTime()
        val reply = receiveTimed()
        if (!reply.header.optBoolean("ok", false)) {
            throw IOException(reply.header.optString("error", "Echo failed"))
        }
        return EchoSample(
            requestBytes = requestBytes,
            responseBytes = responseBytes,
            idleGapMs = 0L,
            socketWriteFlushMs = (writeFlushNs - startNs) / 1_000_000.0,
            timeToFirstResponseByteMs = (reply.firstByteNs - startNs) / 1_000_000.0,
            responseReadMs = (reply.doneNs - reply.firstByteNs) / 1_000_000.0,
            requestResponseMs = (reply.doneNs - startNs) / 1_000_000.0,
            serverPayloadRecvMs = reply.header.optDouble("payload_recv_ms", -1.0)
        )
    }

    private fun send(header: JSONObject, imageBytes: ByteArray) {
        val headerBytes = header.toString().toByteArray(Charsets.UTF_8)
        require(headerBytes.size <= MAX_PAYLOAD_BYTES && imageBytes.size <= MAX_PAYLOAD_BYTES) {
            "Payload is too large"
        }
        val activeOutput = output ?: throw IOException("Socket is not connected")
        activeOutput.writeInt(headerBytes.size)
        activeOutput.writeInt(imageBytes.size)
        activeOutput.write(headerBytes)
        if (imageBytes.isNotEmpty()) {
            activeOutput.write(imageBytes)
        }
        activeOutput.flush()
    }

    private fun receive(): JSONObject = receiveTimed().header

    /**
     * Reads one message, stamping when its first bytes became readable and when
     * the last byte arrived. The first stamp lands after the 4-byte length
     * prefix, which is close enough to "first byte of the response" for a
     * message that fits in a single segment.
     */
    private fun receiveTimed(): RawMessage {
        val activeInput = input ?: throw IOException("Socket is not connected")
        val headerLen = activeInput.readInt()
        val firstByteNs = System.nanoTime()
        val imageLen = activeInput.readInt()
        if (headerLen < 0 || imageLen < 0 || headerLen > MAX_PAYLOAD_BYTES || imageLen > MAX_PAYLOAD_BYTES) {
            throw IOException("Payload is too large")
        }
        val headerBytes = ByteArray(headerLen)
        activeInput.readFully(headerBytes)
        if (imageLen > 0) {
            val ignored = ByteArray(imageLen)
            activeInput.readFully(ignored)
        }
        return RawMessage(
            header = JSONObject(String(headerBytes, Charsets.UTF_8)),
            firstByteNs = firstByteNs,
            doneNs = System.nanoTime()
        )
    }

    private class RawMessage(
        val header: JSONObject,
        val firstByteNs: Long,
        val doneNs: Long
    )

    override fun close() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
    }

    companion object {
        private const val MAX_PAYLOAD_BYTES = 64 * 1024 * 1024
    }
}

private data class ServerInfo(
    val device: String,
    val model: String
)
