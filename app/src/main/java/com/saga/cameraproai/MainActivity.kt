package com.saga.cameraproai

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCamera2Interop::class)
class MainActivity : AppCompatActivity() {
    private lateinit var root: FrameLayout
    private lateinit var preview: PreviewView
    private lateinit var marker: View
    private lateinit var ai: TextView
    private lateinit var torch: TextView
    private lateinit var flash: TextView
    private lateinit var zoomText: TextView
    private lateinit var pro: LinearLayout
    private lateinit var focusSeek: SeekBar
    private lateinit var focusText: TextView
    private lateinit var evSeek: SeekBar
    private lateinit var evText: TextView
    private lateinit var gallery: TextView

    private val executor = Executors.newSingleThreadExecutor()
    private var detector: FaceDetector? = null
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var photoCapture: ImageCapture? = null
    private var lens = CameraSelector.LENS_FACING_BACK
    private var aiEnabled = true
    private var manual = false
    private var flashAuto = true
    private var torchOn = false
    private var proOpen = false
    private var minFocus = 0f
    private var evMin = 0
    private var evMax = 0
    private var evStep = 0f
    private var lastFaceAt = 0L
    private var lastFaceX = -1f
    private var lastFaceY = -1f
    private var lastUri: Uri? = null

    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) bindCamera()
        else toast("Permissão da câmera necessária.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.rgb(8, 11, 18)
        window.navigationBarColor = Color.rgb(8, 11, 18)
        detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.12f).enableTracking().build()
        )
        createUi()
        val requested = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT <= 28) requested.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val missing = requested.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) bindCamera() else permission.launch(missing.toTypedArray())
    }

    private fun createUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(8, 11, 18)) }
        preview = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        marker = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(2.dp, 0xFF63E6F5.toInt()) }
            visibility = View.GONE
        }
        root.addView(marker, FrameLayout.LayoutParams(78.dp, 78.dp))
        createHeader()
        createPanel()
        preview.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                if (!manual) {
                    focusAt(preview.meteringPointFactory.createPoint(event.x, event.y))
                    showMarker(event.x, event.y)
                } else toast("Foco manual ativo. Ajuste no painel PRO.")
            }
            true
        }
        setContentView(root)
    }

    private fun createHeader() {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(18.dp, 18.dp, 18.dp, 8.dp) }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.camera_lens)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(Color.WHITE, 16f)
            clipToOutline = true
        }
        row.addView(icon, LinearLayout.LayoutParams(42.dp, 42.dp))
        val name = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(10.dp, 0, 0, 0) }
        name.addView(txt("LUMEN", 16f, Color.WHITE, true))
        name.addView(txt("CAMERA  /  SMART FOCUS", 9f, 0xFF9AAFC4.toInt(), true))
        row.addView(name)
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(button("JPEG 98", 0xFF122430.toInt(), 0xFF7DE7F5.toInt()))
        val flip = button("↻", 0xFF18202D.toInt(), Color.WHITE)
        row.addView(flip, LinearLayout.LayoutParams(42.dp, 42.dp).apply { leftMargin = 7.dp })
        flip.setOnClickListener { switchLens() }
        val info = button("i", 0xFF18202D.toInt(), Color.WHITE)
        row.addView(info, LinearLayout.LayoutParams(36.dp, 42.dp).apply { leftMargin = 5.dp })
        info.setOnClickListener { showInfo() }
        root.addView(row, FrameLayout.LayoutParams(-1, 70.dp, Gravity.TOP))
    }

    private fun createPanel() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 14.dp, 16.dp, 14.dp)
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xF0151E2D.toInt(), 0xFA080B12.toInt())).apply {
                cornerRadius = 26.dp.toFloat(); setStroke(1.dp, 0x553C5268)
            }
            elevation = 12.dp.toFloat()
        }
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(txt("CAPTURA INTELIGENTE", 11f, Color.WHITE, true))
        heading.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        heading.addView(txt("●  SENSOR AO VIVO", 9f, 0xFF63E6F5.toInt(), true))
        box.addView(heading)

        val quick = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 12.dp, 0, 2.dp) }
        flash = button("FLASH AUTO", 0xFF1C2737.toInt(), Color.WHITE)
        torch = button("LANTERNA OFF", 0xFF1C2737.toInt(), Color.WHITE)
        ai = button("FOCO IA ON", 0xFF103540.toInt(), 0xFF73ECF7.toInt())
        quick.addView(flash, weight().apply { rightMargin = 4.dp })
        quick.addView(torch, weight().apply { leftMargin = 4.dp; rightMargin = 4.dp })
        quick.addView(ai, weight().apply { leftMargin = 4.dp })
        box.addView(quick)

        flash.setOnClickListener {
            flashAuto = !flashAuto
            photoCapture?.flashMode = if (flashAuto) ImageCapture.FLASH_MODE_AUTO else ImageCapture.FLASH_MODE_OFF
            flash.text = if (flashAuto) "FLASH AUTO" else "FLASH OFF"
            tint(flash, flashAuto)
        }
        torch.setOnClickListener {
            val active = camera
            if (active == null || !active.cameraInfo.hasFlashUnit()) { toast("Lanterna indisponível nesta câmera."); return@setOnClickListener }
            torchOn = !torchOn
            active.cameraControl.enableTorch(torchOn)
            torch.text = if (torchOn) "LANTERNA ON" else "LANTERNA OFF"
            tint(torch, torchOn)
        }
        ai.setOnClickListener { aiEnabled = !aiEnabled; updateAi(); toast(if (aiEnabled) "Foco inteligente ativado." else "Foco inteligente pausado.") }

        val zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 12.dp, 0, 0) }
        listOf(0.5f, 1f, 2f, 3f).forEach { ratio ->
            val b = button("${ratio}×", 0xFF1C2737.toInt(), Color.WHITE)
            zoomRow.addView(b, weight().apply { if (ratio != 0.5f) leftMargin = 5.dp })
            b.setOnClickListener { setZoom(ratio) }
        }
        zoomText = txt("1.0×", 10f, 0xFF73ECF7.toInt(), true)
        zoomRow.addView(zoomText, LinearLayout.LayoutParams(44.dp, 38.dp).apply { leftMargin = 5.dp })
        box.addView(zoomRow)

        pro = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, 10.dp, 0, 0) }
        pro.addView(View(this).apply { setBackgroundColor(0x334D6378) }, LinearLayout.LayoutParams(-1, 1.dp))
        val focusMode = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        focusMode.addView(txt("FOCO DA LENTE", 10f, 0xFFACBDD0.toInt(), true), LinearLayout.LayoutParams(0, 38.dp, 1f))
        val auto = button("AUTO", 0xFF11424B.toInt(), 0xFF73ECF7.toInt())
        val manualBtn = button("MANUAL", 0xFF1C2737.toInt(), Color.WHITE)
        focusMode.addView(auto, LinearLayout.LayoutParams(72.dp, 36.dp).apply { rightMargin = 5.dp })
        focusMode.addView(manualBtn, LinearLayout.LayoutParams(82.dp, 36.dp))
        pro.addView(focusMode)
        auto.setOnClickListener { setManual(false) }
        manualBtn.setOnClickListener { setManual(true) }

        val focusLine = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        focusLine.addView(txt("DISTÂNCIA DE FOCO", 9f, 0xFF9BAEC2.toInt(), true), LinearLayout.LayoutParams(0, 28.dp, 1f))
        focusText = txt("∞", 10f, 0xFF73ECF7.toInt(), true)
        focusLine.addView(focusText)
        pro.addView(focusLine)
        focusSeek = slider().apply {
            max = 100; isEnabled = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser && manual) applyManualFocus(p) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        pro.addView(focusSeek, LinearLayout.LayoutParams(-1, 30.dp))

        val evLine = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        evLine.addView(txt("EXPOSIÇÃO", 9f, 0xFF9BAEC2.toInt(), true), LinearLayout.LayoutParams(0, 28.dp, 1f))
        evText = txt("0.0 EV", 10f, 0xFF73ECF7.toInt(), true)
        evLine.addView(evText)
        pro.addView(evLine)
        evSeek = slider().apply {
            max = 100; progress = 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) applyExposure(p) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        pro.addView(evSeek, LinearLayout.LayoutParams(-1, 30.dp))
        box.addView(pro)

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 12.dp, 0, 0) }
        gallery = button("▣  GALERIA", 0xFF1C2737.toInt(), Color.WHITE)
        actions.addView(gallery, LinearLayout.LayoutParams(94.dp, 52.dp))
        gallery.setOnClickListener { openGallery() }
        actions.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val shutter = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(4.dp, Color.WHITE) }
            setPadding(7.dp, 7.dp, 7.dp, 7.dp)
        }
        shutter.addView(View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) } },
            FrameLayout.LayoutParams(-1, -1))
        actions.addView(shutter, LinearLayout.LayoutParams(66.dp, 66.dp))
        shutter.setOnClickListener { takePhoto() }
        actions.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val toggle = button("CONTROLES PRO", 0xFF1C2737.toInt(), 0xFFC4D3E4.toInt())
        actions.addView(toggle, LinearLayout.LayoutParams(108.dp, 52.dp))
        toggle.setOnClickListener {
            proOpen = !proOpen
            pro.visibility = if (proOpen) View.VISIBLE else View.GONE
            toggle.text = if (proOpen) "FECHAR PRO" else "CONTROLES PRO"
        }
        box.addView(actions)
        root.addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = 12.dp; rightMargin = 12.dp; bottomMargin = 12.dp
        })
    }

    private fun bindCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                p.unbindAll()
                val selector = CameraSelector.Builder().requireLensFacing(lens).build()
                val previewUseCase = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                photoCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setJpegQuality(98).setTargetRotation(preview.display?.rotation ?: android.view.Surface.ROTATION_0).build()
                photoCapture?.flashMode = if (flashAuto) ImageCapture.FLASH_MODE_AUTO else ImageCapture.FLASH_MODE_OFF
                val analysis = ImageAnalysis.Builder().setTargetResolution(Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetRotation(preview.display?.rotation ?: android.view.Surface.ROTATION_0).build()
                analysis.setAnalyzer(executor) { frame -> analyze(frame) }
                camera = p.bindToLifecycle(this, selector, previewUseCase, photoCapture, analysis)
                torchOn = false
                camera?.cameraControl?.enableTorch(false)
                readCapabilities()
                setZoom(1f)
            } catch (e: Exception) { toast("Não foi possível iniciar a câmera: ${e.localizedMessage ?: "erro"}") }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(frame: ImageProxy) {
        val image = frame.image
        val faceDetector = detector
        if (!aiEnabled || manual || image == null || faceDetector == null) { frame.close(); return }
        try {
            faceDetector.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees))
                .addOnSuccessListener(executor) { faces ->
                    if (faces.isNotEmpty() && SystemClock.elapsedRealtime() - lastFaceAt > 850L) {
                        val face = faces.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() }
                        if (face != null) {
                            val w = if (frame.imageInfo.rotationDegrees % 180 == 0) frame.width.toFloat() else frame.height.toFloat()
                            val h = if (frame.imageInfo.rotationDegrees % 180 == 0) frame.height.toFloat() else frame.width.toFloat()
                            var x = (face.boundingBox.exactCenterX() / w).coerceIn(0.05f, 0.95f)
                            val y = (face.boundingBox.exactCenterY() / h).coerceIn(0.05f, 0.95f)
                            if (lens == CameraSelector.LENS_FACING_FRONT) x = 1f - x
                            if (lastFaceAt == 0L || kotlin.math.abs(x - lastFaceX) + kotlin.math.abs(y - lastFaceY) > 0.06f) {
                                lastFaceAt = SystemClock.elapsedRealtime(); lastFaceX = x; lastFaceY = y
                                runOnUiThread { focusNormalized(x, y) }
                            }
                        }
                    }
                }.addOnCompleteListener(executor) { frame.close() }
        } catch (_: Exception) { frame.close() }
    }

    private fun focusAt(point: MeteringPoint) {
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        camera?.cameraControl?.startFocusAndMetering(action)
    }

    private fun focusNormalized(x: Float, y: Float) {
        if (manual || preview.width == 0 || preview.height == 0) return
        focusAt(preview.meteringPointFactory.createPoint(x * preview.width, y * preview.height))
        showMarker(x * preview.width, y * preview.height)
    }

    private fun showMarker(x: Float, y: Float) {
        marker.animate().cancel()
        marker.visibility = View.VISIBLE; marker.alpha = 1f
        marker.x = (x - 39.dp).coerceIn(6f, (root.width - 84.dp).toFloat())
        marker.y = (y - 39.dp).coerceIn(74.dp.toFloat(), (root.height - 240.dp).toFloat())
        marker.animate().alpha(0f).setStartDelay(950).setDuration(350).withEndAction { marker.visibility = View.GONE }.start()
    }

    private fun readCapabilities() {
        minFocus = try {
            Camera2CameraInfo.from(camera!!.cameraInfo)
                .getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        } catch (_: Exception) { 0f }
        focusSeek.isEnabled = minFocus > 0f && manual
        focusText.text = if (minFocus > 0f) "∞" else "NÃO SUPORTADO"
        val state = camera?.cameraInfo?.exposureState
        if (state != null) {
            evMin = state.exposureCompensationRange.lower
            evMax = state.exposureCompensationRange.upper
            evStep = state.exposureCompensationStep.toFloat()
            evSeek.isEnabled = evMax > evMin
        }
    }

    private fun setZoom(value: Float) {
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        val actual = value.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        camera?.cameraControl?.setZoomRatio(actual)
        zoomText.text = String.format(Locale.US, "%.1f×", actual)
    }

    private fun applyExposure(progress: Int) {
        if (evMax <= evMin) return
        val index = (evMin + progress / 100f * (evMax - evMin)).toInt().coerceIn(evMin, evMax)
        camera?.cameraControl?.setExposureCompensationIndex(index)
        evText.text = String.format(Locale.US, "%+.1f EV", index * evStep)
    }

    private fun setManual(enabled: Boolean) {
        if (enabled && minFocus <= 0f) { toast("O foco manual não é suportado por esta lente."); return }
        val active = camera ?: return
        manual = enabled
        try {
            val control = Camera2CameraControl.from(active.cameraControl)
            if (enabled) applyManualFocus(focusSeek.progress)
            else {
                control.setCaptureRequestOptions(CaptureRequestOptions.Builder().build())
                focusAt(preview.meteringPointFactory.createPoint(preview.width / 2f, preview.height / 2f))
            }
        } catch (_: Exception) { manual = false; toast("Não foi possível alterar o modo de foco.") }
        focusSeek.isEnabled = manual && minFocus > 0f
    }

    private fun applyManualFocus(progress: Int) {
        if (minFocus <= 0f) return
        val distance = minFocus * progress / 100f
        try {
            val options = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, distance).build()
            Camera2CameraControl.from(camera!!.cameraControl).setCaptureRequestOptions(options)
            focusText.text = if (progress == 0) "∞" else String.format(Locale.US, "%.2f m⁻¹", distance)
        } catch (_: Exception) { toast("Falha ao aplicar foco manual.") }
    }

    private fun updateAi() {
        ai.text = if (aiEnabled) "FOCO IA ON" else "FOCO IA OFF"
        tint(ai, aiEnabled)
    }

    private fun tint(view: TextView, on: Boolean) {
        view.background = shape(if (on) 0xFF103540.toInt() else 0xFF1C2737.toInt(), 18f)
        view.setTextColor(if (on) 0xFF73ECF7.toInt() else Color.WHITE)
    }

    private fun takePhoto() {
        val output = photoCapture ?: run { toast("A câmera ainda está iniciando."); return }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Lumen_$stamp.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Lumen Camera")
        }
        val options = ImageCapture.OutputFileOptions.Builder(contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
        output.takePicture(options, ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                lastUri = result.savedUri; gallery.text = "▣  VER ÚLTIMA"; toast("Foto salva em Imagens / Lumen Camera.")
            }
            override fun onError(exception: ImageCaptureException) { toast("Erro ao salvar: ${exception.message ?: "falha na captura"}") }
        })
    }

    private fun openGallery() {
        try {
            val uri = lastUri
            startActivity(if (uri != null) Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "image/jpeg"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
        } catch (_: Exception) { toast("Não encontrei um app de galeria.") }
    }

    private fun switchLens() {
        lens = if (lens == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        manual = false; torchOn = false; aiEnabled = true; updateAi(); bindCamera()
    }

    private fun showInfo() {
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Lumen Camera")
            .setMessage("O Lumen aproveita os controles expostos pelo aparelho: foco por toque, detecção local de rostos, exposição, zoom e captura JPEG de alta qualidade. O foco manual depende do suporte da lente. As imagens analisadas pelo foco inteligente permanecem no aparelho. A qualidade final ainda depende do sensor e da lente.")
            .setPositiveButton("ENTENDI", null).show()
    }

    private fun weight() = LinearLayout.LayoutParams(0, 38.dp, 1f)
    private fun button(text: String, bg: Int, fg: Int): TextView = TextView(this).apply {
        this.text = text; textSize = 10f; gravity = Gravity.CENTER; maxLines = 1; setTextColor(fg)
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        setPadding(7.dp, 0, 7.dp, 0); background = shape(bg, 18f); isClickable = true; isFocusable = true
    }
    private fun txt(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); maxLines = 1
        if (bold) typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private fun slider() = SeekBar(this).apply {
        progressTintList = android.content.res.ColorStateList.valueOf(0xFF63E6F5.toInt())
        thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x555A6A7F)
    }
    private fun shape(color: Int, radius: Float) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE; cornerRadius = radius * resources.displayMetrics.density; setColor(color)
    }
    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        try { detector?.close() } catch (_: Exception) {}
        executor.shutdown()
    }
}
