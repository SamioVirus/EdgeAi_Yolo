package com.samiovirus.edgeaiyolo

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.util.Size
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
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
    private val inFlight = AtomicBoolean(false)
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startSession() else toast("Camera permission is required")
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
            addView(flipCameraButton)
            addView(row(startStopButton, exportButton))
            addView(viewLogButton)
            addView(statusText)
            addView(metricsText)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(previewView, LinearLayout.LayoutParams(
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
        val mode = prefs.getString("network_mode", null)?.let { NetworkMode.fromPrefValue(it) }
            ?: if (prefs.contains("cellular_only") && prefs.getBoolean("cellular_only", true)) {
                NetworkMode.FIVE_G_CELLULAR
            } else {
                DEFAULT_NETWORK_MODE
        }
        setNetworkMode(mode)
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
            .putString("network_mode", mode.prefValue)
            .putBoolean("cellular_only", mode.requiresCellular)
            .putString("camera_lens", selectedCamera.prefValue)
            .apply()
    }

    private fun ensurePermissionThenStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startSession()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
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
                        startCamera(config)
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

    private fun startCamera(config: SessionConfig) {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            if (!running) return@addListener
            val provider = providerFuture.get()
            cameraProvider = provider
            val preview = Preview.Builder().build().apply {
                setSurfaceProvider(previewView.surfaceProvider)
            }
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(640, 480))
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
        val encodeStartNs = System.nanoTime()
        val jpegBytes = try {
            imageToJpeg(image, config.jpegQuality)
        } catch (exc: Exception) {
            inFlight.set(false)
            postError("JPEG encode failed: ${exc.message}")
            return
        } finally {
            image.close()
        }
        val encodeMs = elapsedMs(encodeStartNs)

        networkExecutor.execute {
            try {
                if (!running) return@execute
                val activeClient = client ?: throw IOException("Not connected")
                val response = activeClient.predict(currentFrame, config.imgsz, config.conf, jpegBytes)
                if (!running) return@execute
                val totalMs = encodeMs + response.roundTripMs
                runOnUiThread {
                    recordResult(
                        config = config,
                        frame = currentFrame,
                        captureWallMs = captureWallMs,
                        jpegBytes = jpegBytes.size,
                        encodeMs = encodeMs,
                        response = response,
                        totalMs = totalMs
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
        jpegBytes: Int,
        encodeMs: Double,
        response: InferenceResponse,
        totalMs: Double
    ) {
        if (!running) return
        latenciesMs.add(totalMs)
        val state = if (response.faceCount > 0) "FACE_PRESENT" else "FACE_NOT_PRESENT"
        logRows.append(
            listOf(
                frame,
                captureWallMs,
                config.networkMode.prefValue,
                selectedCamera.prefValue,
                config.host,
                config.port,
                config.sendFps,
                config.imgsz,
                config.conf,
                config.jpegQuality,
                jpegBytes,
                format(encodeMs),
                format(response.roundTripMs),
                format(totalMs),
                response.faceCount,
                state,
                format(response.preprocessMs),
                format(response.inferenceMs),
                format(response.postprocessMs),
                format(response.serverWallMs),
                response.device,
                response.model,
                skippedThrottle,
                skippedBusy
            ).joinToString(",")
        ).append('\n')

        setStatus("$state faces=${response.faceCount}")
        metricsText.text = "Total latency ${format(totalMs)} ms | P50 ${format(percentile(0.50))} ms | P95 ${format(percentile(0.95))} ms\n" +
            "Network round trip ${format(response.roundTripMs)} ms | JPEG encode ${format(encodeMs)} ms\n" +
            "Server wall ${format(response.serverWallMs)} ms | YOLO inference ${format(response.inferenceMs)} ms\n" +
            "Skipped throttle=$skippedThrottle busy=$skippedBusy | device=${response.device}"
    }

    private fun resetSessionLog(config: SessionConfig) {
        lastSentNs = 0L
        frameIndex = 0L
        skippedThrottle = 0L
        skippedBusy = 0L
        latenciesMs.clear()
        lastLogFile = null
        logRows.clear()
        logRows.append("# EdgeAI YOLO mobile session\n")
        logRows.append("# app_version=${appVersionName()}\n")
        logRows.append("# endpoint=${config.host}:${config.port}, network_mode=${config.networkMode.prefValue}, cellular_only=${config.networkMode.requiresCellular}, camera=${selectedCamera.prefValue}\n")
        logRows.append("frame,capture_wall_ms,network_mode,camera,host,port,send_fps,imgsz,conf,jpeg_quality,jpeg_bytes,encode_ms,round_trip_ms,total_ms,face_count,state,preprocess_ms,inference_ms,postprocess_ms,server_wall_ms,device,model,skipped_throttle,skipped_busy\n")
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
        return SessionConfig(host, port, fps, imgsz, conf, jpeg, selectedNetworkMode())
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

    private fun imageToJpeg(image: ImageProxy, quality: Int): ByteArray {
        val nv21 = yuv420ToNv21(image)
        val stream = ByteArrayOutputStream()
        val yuv = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
        if (!yuv.compressToJpeg(Rect(0, 0, image.width, image.height), quality, stream)) {
            throw IOException("compressToJpeg returned false")
        }
        return stream.toByteArray()
    }

    private fun yuv420ToNv21(image: ImageProxy): ByteArray {
        val width = image.width
        val height = image.height
        val ySize = width * height
        val out = ByteArray(ySize + ySize / 2)
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        var outIndex = 0
        for (row in 0 until height) {
            val rowStart = row * yPlane.rowStride
            for (col in 0 until width) {
                out[outIndex++] = yPlane.buffer.get(rowStart + col * yPlane.pixelStride)
            }
        }

        val chromaHeight = height / 2
        val chromaWidth = width / 2
        for (row in 0 until chromaHeight) {
            val uRowStart = row * uPlane.rowStride
            val vRowStart = row * vPlane.rowStride
            for (col in 0 until chromaWidth) {
                out[outIndex++] = vPlane.buffer.get(vRowStart + col * vPlane.pixelStride)
                out[outIndex++] = uPlane.buffer.get(uRowStart + col * uPlane.pixelStride)
            }
        }
        return out
    }
}

private data class SessionConfig(
    val host: String,
    val port: Int,
    val sendFps: Int,
    val imgsz: Int,
    val conf: Double,
    val jpegQuality: Int,
    val networkMode: NetworkMode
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
    val model: String
)

private class FaceFlagSocket(
    private val host: String,
    private val port: Int,
    private val socketFactory: SocketFactory
) : Closeable {
    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null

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
        return ServerInfo(
            device = response.optString("device", "unknown"),
            model = response.optString("model", "unknown")
        )
    }

    fun predict(frame: Long, imgsz: Int, conf: Double, jpegBytes: ByteArray): InferenceResponse {
        val request = JSONObject()
            .put("type", "infer")
            .put("client_frame", frame)
            .put("imgsz", imgsz)
            .put("conf", conf)
        val startNs = System.nanoTime()
        send(request, jpegBytes)
        val response = receive()
        val roundTripMs = (System.nanoTime() - startNs) / 1_000_000.0
        if (!response.optBoolean("ok", false)) {
            throw IOException(response.optString("error", "Remote inference failed"))
        }
        return InferenceResponse(
            roundTripMs = roundTripMs,
            faceCount = response.optInt("face_count", 0),
            preprocessMs = response.optDouble("preprocess_ms", 0.0),
            inferenceMs = response.optDouble("inference_ms", 0.0),
            postprocessMs = response.optDouble("postprocess_ms", 0.0),
            serverWallMs = response.optDouble("server_wall_ms", 0.0),
            device = response.optString("device", "unknown"),
            model = response.optString("model", "unknown")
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

    private fun receive(): JSONObject {
        val activeInput = input ?: throw IOException("Socket is not connected")
        val headerLen = activeInput.readInt()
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
        return JSONObject(String(headerBytes, Charsets.UTF_8))
    }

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
