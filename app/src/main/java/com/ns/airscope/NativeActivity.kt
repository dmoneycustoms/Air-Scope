package com.ns.airscope

import android.Manifest
import com.ns.airscope.decode.AnomalyDecoder
import com.ns.airscope.sensor.Sonifier
import android.content.ContentValues
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import kotlin.math.hypot
import kotlin.math.sqrt
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.pow

/** Native camera screen with manual controls and a live difference view. */
@OptIn(markerClass = [ExperimentalCamera2Interop::class])
class NativeActivity : AppCompatActivity(), SensorEventListener {
    @Volatile private var mode = 0
    @Volatile private var bandIndex = 0
    @Volatile private var gain = 20f
    private var magnifier: Magnifier? = null
    private var zoomIndex = 0
    private var frequency: FrequencyMap? = null
    private var activity = FloatArray(0)
    private var dominant = 0f
    private val decoder = AnomalyDecoder().apply { colormapFallback = true }
    @Volatile private var level = 0f
    private val sonifier by lazy { Sonifier(this) { level } }
    private var test: DetectionTest? = null
    private var gpu: GpuBos? = null
    private var gpuError: String? = null
    private var csv: StringBuilder? = null
    private lateinit var csvButton: Button
    private var lastRow = 0L
    private var motion = 0.0
    private var pixels = IntArray(0)
    // Heat palette: black, blue, teal, yellow, white.
    private val heat = IntArray(256) { i ->
        val stops = intArrayOf(Color.rgb(4, 6, 10), Color.rgb(30, 50, 160), Color.rgb(62, 230, 209), Color.rgb(255, 184, 77), Color.WHITE)
        val at = i / 255f * 4
        val k = at.toInt().coerceAtMost(3)
        val f = at - k
        fun mix(a: Int, b: Int) = (a + (b - a) * f).toInt()
        Color.rgb(mix(Color.red(stops[k]), Color.red(stops[k + 1])), mix(Color.green(stops[k]), Color.green(stops[k + 1])), mix(Color.blue(stops[k]), Color.blue(stops[k + 1])))
    }
    private lateinit var view: ImageView
    private lateinit var readout: TextView
    private val worker = Executors.newSingleThreadExecutor()
    private var camera: Camera? = null

    private var manual = false
    private var exposurePos = 50
    private var isoPos = 20
    private var focusPos = 0
    @Volatile private var newReference = true
    private var reference: ByteArray? = null
    private var lastFrame = 0L
    private var settings = "Auto"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(4, 6, 10))
            setPadding(24, 24, 24, 24)
        }
        view = ImageView(this)
        view.scaleType = ImageView.ScaleType.FIT_CENTER
        root.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
        readout = label("Starting camera…")
        root.addView(readout)
        slider(root, "Shutter", exposurePos) { exposurePos = it }
        slider(root, "ISO", isoPos) { isoPos = it }
        slider(root, "Focus (left = far)", focusPos) { focusPos = it }
        root.addView(Button(this).apply {
            text = "Manual: off"
            setOnClickListener {
                manual = !manual
                text = if (manual) "Manual: on" else "Manual: off"
                applyControls()
            }
        })
        root.addView(Button(this).apply {
            text = "Set reference"
            setOnClickListener { newReference = true }
        })
        fun row() = LinearLayout(this).also { root.addView(it) }
        fun button(parent: LinearLayout, name: String, action: Button.() -> Unit) {
            parent.addView(Button(this).apply {
                text = name
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val first = row()
        val second = row()
        val views = arrayOf("Difference", "Dense BOS", "Magnify", "Activity", "Frequency", "Anomaly")
        button(first, "View: Difference") {
            mode = (mode + 1) % 6
            text = "View: ${views[mode]}"
            newReference = true
        }
        button(first, "Zoom 1x") {
            val cam = camera
            if (cam != null) {
                val factors = floatArrayOf(1f, 3f, 10f)
                zoomIndex = (zoomIndex + 1) % factors.size
                val most = cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
                val zoom = factors[zoomIndex].coerceAtMost(most)
                cam.cameraControl.setZoomRatio(zoom)
                text = "Zoom ${zoom.toInt()}x"
                newReference = true
            }
        }
        button(second, "Band: Pulse") {
            bandIndex = (bandIndex + 1) % BANDS.size
            text = "Band: ${BANDS[bandIndex].first}"
            newReference = true
        }
        button(second, "Gain x20") {
            gain = if (gain >= 80f) 10f else gain * 2
            text = "Gain x${gain.toInt()}"
        }
        val third = row()
        button(third, "Sound: off") {
            sonifier.mode = (sonifier.mode + 1) % 3
            if (sonifier.mode == 0) sonifier.stop() else sonifier.start()
            text = arrayOf("Sound: off", "Clicks", "Clicks + buzz")[sonifier.mode]
        }
        button(third, "Detection test") {
            test = if (test == null) DetectionTest() else null
            text = if (test == null) "Detection test" else "Cancel test"
        }
        button(third, "Sonar") {
            startActivity(android.content.Intent(this@NativeActivity, SonarActivity::class.java))
        }
        csvButton = Button(this).apply {
            text = "Log CSV"
            setOnClickListener {
                if (csv == null) {
                    csv = StringBuilder("time_utc,view,width,height,fps,camera,change,bos_peak_px,bos_active,bos_valid,motion_ms2,dominant_hz\n")
                    text = "Stop log"
                } else stopLog()
            }
        }
        root.addView(csvButton)
        setContentView(root)
        startCamera()
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        setTextColor(Color.rgb(62, 230, 209))
        typeface = android.graphics.Typeface.MONOSPACE
    }

    private fun slider(root: LinearLayout, name: String, start: Int, onValue: (Int) -> Unit) {
        root.addView(label(name))
        root.addView(SeekBar(this).apply {
            max = 100
            progress = start
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    onValue(value)
                    if (manual) applyControls()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        })
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val analysis = ImageAnalysis.Builder()
                    // 4:3, about twice the pixels of the default. Portrait coordinates.
                    .setTargetResolution(android.util.Size(720, 960))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(worker) { image -> analyse(image) }
                val provider = future.get()
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
            } catch (e: Exception) {
                readout.text = "Camera failed: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun applyControls() {
        val cam = camera ?: return
        val control = Camera2CameraControl.from(cam.cameraControl)
        newReference = true
        if (!manual) {
            control.clearCaptureRequestOptions()
            settings = "Auto"
            return
        }
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val times = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val isos = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        if (times == null || isos == null) {
            settings = "Manual exposure not supported"
            return
        }
        // Logarithmic shutter slider, capped at 1/30 s.
        val low = times.lower.toDouble()
        val high = minOf(times.upper.toDouble(), 33_000_000.0).coerceAtLeast(low)
        val time = (low * (high / low).pow(exposurePos / 100.0)).toLong()
        val iso = isos.lower + (isos.upper - isos.lower) * isoPos / 100
        val nearest = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val focus = nearest * focusPos / 100f
        control.setCaptureRequestOptions(
            CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, time)
                .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focus)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
                .build()
        )
        settings = "1/${(1_000_000_000L / time.coerceAtLeast(1))} s · ISO $iso · ${"%.1f".format(focus)} dioptres"
    }

    private fun analyse(image: ImageProxy) {
        val w = image.width
        val h = image.height
        val rotation = image.imageInfo.rotationDegrees
        val plane = image.planes[0]
        val luma = ByteArray(w * h)
        for (y in 0 until h) {
            plane.buffer.position(y * plane.rowStride)
            plane.buffer.get(luma, y * w, w)
        }
        image.close()

        var base = reference
        val fresh = newReference || base == null || base.size != luma.size
        if (newReference || base == null || base.size != luma.size) {
            base = luma.copyOf()
            reference = base
            newReference = false
        }
        if (pixels.size != w * h) pixels = IntArray(w * h)
        var total = 0L
        for (i in luma.indices) {
            val diff = abs((luma[i].toInt() and 255) - (base[i].toInt() and 255))
            total += diff
            val v = minOf(255, diff * 6)
            pixels[i] = heat[v]
        }
        val raw = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        var peak = 0f
        var active = 0
        var valid = 0
        var note = ""
        var picture = raw
        val ref = base!!
        val current = mode
        var index = 0f
        if (current == 5) {
            if (fresh) decoder.reset()
            val d = decoder.process(java.nio.ByteBuffer.wrap(luma), w, 1, w, h, rotation, System.nanoTime(), motion.toFloat())
            picture = Bitmap.createBitmap(d.pixels, d.w, d.h, Bitmap.Config.ARGB_8888)
            index = d.anomalyIndex
            note = " · ${d.status} · unexplained ${d.unexplainedCount}\n${d.note}"
        } else if (current == 4) {
            var f = frequency
            if (f == null || fresh) f = FrequencyMap(w, h).also { frequency = it }
            f.add(luma)
            dominant = f.strongestHz
            for (i in luma.indices) {
                val g = (luma[i].toInt() and 255) * 2 / 3
                pixels[i] = Color.rgb(g, g, g)
            }
            picture = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                .copy(Bitmap.Config.ARGB_8888, true)
            val small = Bitmap.createBitmap(f.colours, f.columns, f.rows, Bitmap.Config.ARGB_8888)
            val area = RectF(0f, 0f, f.columns * 8f, f.rows * 8f)
            Canvas(picture).drawBitmap(small, null, area, Paint(Paint.FILTER_BITMAP_FLAG))
            note = if (f.topHz == 0f) " · collecting ${f.filled}%"
            else " · strongest ${"%.1f".format(dominant)} Hz\nblue 1 Hz → red ${"%.1f".format(f.topHz)} Hz"
        } else if (current == 2) {
            var m = magnifier
            if (m == null || fresh) m = Magnifier(w, h).also { magnifier = it }
            val range = BANDS[bandIndex]
            m.process(luma, pixels, range.second, range.third, gain)
            picture = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
            note = " · magnify ${range.first} ${range.second}-${range.third} Hz x${gain.toInt()}"
        } else if ((current == 1 || current == 3) && gpuError != null) {
            note = " · GPU BOS failed: $gpuError"
        } else if (current == 1 || current == 3) {
            try {
                val engine = gpu ?: GpuBos(w, h).also { gpu = it; it.setReference(ref) }
                if (fresh) engine.setReference(ref)
                val began = System.nanoTime()
                val result = engine.match(luma)
                val gpuMs = (System.nanoTime() - began) / 1_000_000
                val cells = engine.columns * engine.rows
                val good = (0 until cells).filter { result[it * 4 + 2] > 0f }
                valid = good.size
                val mx = good.map { result[it * 4] }.sorted().getOrElse(valid / 2) { 0f }
                val my = good.map { result[it * 4 + 1] }.sorted().getOrElse(valid / 2) { 0f }
                val field = IntArray(cells)
                val sizes = FloatArray(valid)
                good.forEachIndexed { n, i ->
                    val size = hypot(result[i * 4] - mx, result[i * 4 + 1] - my)
                    sizes[n] = size
                    if (size >= 0.25f) {
                        active++
                        val level = heat[(60 + size * 70).toInt().coerceAtMost(255)]
                        val alpha = (size * 140).toInt().coerceAtMost(200)
                        field[i] = (level and 0x00FFFFFF) or (alpha shl 24)
                    }
                }
                sizes.sort()
                if (current == 3) {
                    // Running average of movement, a few seconds long. Unmatched cells fade.
                    if (fresh || activity.size != cells) activity = FloatArray(cells)
                    for (i in 0 until cells) {
                        val size = if (result[i * 4 + 2] > 0f) hypot(result[i * 4] - mx, result[i * 4 + 1] - my) else 0f
                        activity[i] += (size.coerceAtMost(4f) - activity[i]) * 0.03f
                        val a = activity[i]
                        field[i] = if (a < 0.08f) 0 else
                            (heat[(60 + a * 200).toInt().coerceAtMost(255)] and 0x00FFFFFF) or
                                ((a * 400).toInt().coerceAtMost(210) shl 24)
                    }
                }
                // 98th percentile, so one bad block does not set the peak.
                if (valid > 0) peak = sizes[(valid - 1) * 98 / 100]
                for (i in luma.indices) {
                    val g = luma[i].toInt() and 255
                    pixels[i] = Color.rgb(g, g, g)
                }
                picture = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                    .copy(Bitmap.Config.ARGB_8888, true)
                // Scaling the small field with filtering gives a smooth overlay.
                val small = Bitmap.createBitmap(field, engine.columns, engine.rows, Bitmap.Config.ARGB_8888)
                val left = (GpuBos.MARGIN - GpuBos.STEP / 2).toFloat()
                val area = RectF(left, left, left + engine.columns * GpuBos.STEP, left + engine.rows * GpuBos.STEP)
                Canvas(picture).drawBitmap(small, null, area, Paint(Paint.FILTER_BITMAP_FLAG))
                note = " · GPU $gpuMs ms · peak ${"%.2f".format(peak)} px · matched ${100 * valid / cells}%"
                if (valid * 10 < cells) note += "\nLOW MATCH: add light or texture, focus, or set reference again"
            } catch (e: Exception) {
                gpuError = e.message ?: "unknown error"
            }
        }
        val turn = Matrix().apply { if (current != 5) postRotate(rotation.toFloat()) }
        val shown = Bitmap.createBitmap(picture, 0, 0, w, h, turn, false)
        val now = System.nanoTime()
        val fps = if (lastFrame == 0L) 0.0 else 1e9 / (now - lastFrame)
        lastFrame = now
        val mean = total.toDouble() / luma.size
        runOnUiThread {
            view.setImageBitmap(shown)
            readout.text = "$settings\n${w}x$h · ${"%.0f".format(fps)} FPS · change ${"%.2f".format(mean)}$note"
            val value = when (current) {
                1, 3 -> peak.toDouble()
                4 -> dominant.toDouble()
                5 -> index.toDouble()
                else -> mean
            }
            level = (value / when (current) { 1, 3 -> 4.0; 4 -> 10.0; 5 -> 1.0; else -> 20.0 }).toFloat().coerceIn(0f, 1f)
            test?.let {
                readout.append("\n" + it.tick(value))
                val done = it.report
                if (done != null) {
                    test = null
                    saveText("airscope-test-${System.currentTimeMillis()}.txt", "view $current, $settings\n$done\n")
                    android.app.AlertDialog.Builder(this).setTitle("Detection test").setMessage(done).setPositiveButton("OK", null).show()
                }
            }
            val log = csv
            val time = System.currentTimeMillis()
            if (log != null && time - lastRow >= 500) {
                lastRow = time
                val kind = arrayOf("difference", "bos", "magnify", "activity", "frequency", "anomaly")[mode]
                log.append("${java.time.Instant.now()},$kind,$w,$h,$fps,\"$settings\",$mean,$peak,$active,$valid,$motion,${if (mode == 4) dominant else 0f}\n")
                if (log.length > 2_000_000) stopLog()
            }
        }
    }

    private fun stopLog() {
        val text = csv?.toString() ?: return
        csv = null
        csvButton.text = "Log CSV"
        saveText("airscope-pro-${System.currentTimeMillis()}.csv", text)
    }

    private fun saveText(name: String, text: String) {
        val message = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, if (name.endsWith(".csv")) "text/csv" else "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AirScope")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
                contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
                "Saved to Downloads/AirScope"
            } else {
                File(getExternalFilesDir(null), name).writeText(text)
                "Saved in app files"
            }
        } catch (e: Exception) {
            "Save failed: ${e.message}"
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onStart() {
        super.onStart()
        val sensors = getSystemService(SENSOR_SERVICE) as SensorManager
        sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onStop() {
        sonifier.stop()
        sonifier.mode = 0
        test = null
        (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        if (csv != null) stopLog()
        super.onStop()
    }

    override fun onSensorChanged(event: SensorEvent) {
        // Smoothed acceleration magnitude, gravity excluded.
        val v = event.values
        motion = motion * 0.9 + 0.1 * sqrt((v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).toDouble())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        val BANDS = arrayOf(Triple("Pulse", 0.8f, 2.5f), Triple("Breathing", 0.1f, 0.6f), Triple("Shake", 3f, 10f))
    }

    override fun onDestroy() {
        if (!worker.isShutdown) worker.execute { gpu?.release() }
        worker.shutdown()
        super.onDestroy()
    }
}
