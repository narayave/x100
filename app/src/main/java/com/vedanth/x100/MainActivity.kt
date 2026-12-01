package com.vedanth.x100

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.media.MediaActionSound
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.Surface
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val TAG = "x100"
// Calibration knob: 35mm-equivalent focal length of the phone's main lens (most Galaxy S main cameras are 23-24mm).
private const val MAIN_LENS_MM = 24f
private val FOCALS = listOf(35, 50, 70)
private val GRAIN = floatArrayOf(0f, 0.06f, 0.12f) // off / weak / strong
private val GRAIN_NAMES = listOf("OFF", "WEAK", "STRONG")
private val MODE_NAMES = mapOf(
    ExtensionMode.NONE to "STD", ExtensionMode.AUTO to "AUTO", ExtensionMode.HDR to "HDR", ExtensionMode.NIGHT to "NIGHT",
)
private val AMBER = Color(0xFFFFB300)
private val EXIF_TAGS = listOf(
    ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
    ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
    ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
    ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
    ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_WHITE_BALANCE,
    ExifInterface.TAG_FLASH, ExifInterface.TAG_METERING_MODE,
    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
    ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
)

class MainActivity : ComponentActivity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: PreviewRenderer
    private val still = StillProcessor()
    private val worker = Executors.newSingleThreadExecutor() // LUT loading + developing, in order
    private val sound = MediaActionSound()
    private val prefs by lazy { getSharedPreferences("x100", MODE_PRIVATE) }

    private var provider: ProcessCameraProvider? = null
    private var extensions: ExtensionsManager? = null
    private var camera by mutableStateOf<Camera?>(null)
    private var imageCapture: ImageCapture? = null

    private var luts by mutableStateOf<List<CubeLut>>(emptyList())
    private var sim by mutableIntStateOf(0)
    private var strength by mutableFloatStateOf(1f)
    private var grain by mutableIntStateOf(0)
    private var focal by mutableIntStateOf(35)
    private var ev by mutableIntStateOf(0)
    private var modes by mutableStateOf(listOf(ExtensionMode.NONE))
    private var mode by mutableIntStateOf(ExtensionMode.NONE)
    private var lastShot by mutableStateOf<Pair<Uri, Bitmap>?>(null)
    private var developing by mutableIntStateOf(0)

    private val orientation by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                imageCapture?.targetRotation = when (o) {
                    in 45 until 135 -> Surface.ROTATION_270
                    in 135 until 225 -> Surface.ROTATION_180
                    in 225 until 315 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sim = prefs.getInt("sim", 0)
        sound.load(MediaActionSound.SHUTTER_CLICK)

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            preserveEGLContextOnPause = true
        }
        renderer = PreviewRenderer(glView) { bindCamera() }
        renderer.lutIndex = sim
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        glView.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_UP) focusAt(e.x, e.y, v.width, v.height)
            true
        }

        worker.execute(::loadLuts)
        worker.execute { Log.i(TAG, "GL max texture size: ${still.ready().maxTextureSize}") }

        val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) startCamera() else toast("X100 needs the camera permission")
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else askCamera.launch(Manifest.permission.CAMERA)

        setContent { Ui() }
    }

    override fun onStart() { super.onStart(); orientation.enable() }
    override fun onStop() { orientation.disable(); super.onStop() }
    override fun onResume() { super.onResume(); glView.onResume() }
    override fun onPause() { glView.onPause(); super.onPause() }
    override fun onDestroy() { worker.shutdown(); sound.release(); super.onDestroy() }

    // ---- LUTs -------------------------------------------------------------------------------

    private fun loadLuts() {
        val files = assets.list("luts").orEmpty().filter { it.endsWith(".cube", true) }.sorted()
        val loaded = files.mapNotNull { f ->
            try {
                assets.open("luts/$f").bufferedReader().useLines { CubeLut.parse(f.substringBeforeLast('.'), it) }
            } catch (e: Exception) {
                Log.e(TAG, "bad LUT $f", e)
                runOnUiThread { toast("Skipped bad LUT: $f") }
                null
            }
        }
        runOnUiThread {
            luts = loaded
            renderer.luts = loaded
            if (sim >= loaded.size) selectSim(0)
        }
    }

    private fun selectSim(i: Int) {
        sim = i
        renderer.lutIndex = i
        prefs.edit().putInt("sim", i).apply()
    }

    // ---- Camera -----------------------------------------------------------------------------

    private fun startCamera() {
        val pf = ProcessCameraProvider.getInstance(this)
        pf.addListener({
            val p = pf.get()
            provider = p
            val ef = ExtensionsManager.getInstanceAsync(this, p)
            ef.addListener({
                val em = ef.get()
                extensions = em
                val back = CameraSelector.DEFAULT_BACK_CAMERA
                modes = listOf(ExtensionMode.NONE) +
                    listOf(ExtensionMode.AUTO, ExtensionMode.HDR, ExtensionMode.NIGHT).filter { em.isExtensionAvailable(back, it) }
                Log.i(TAG, "extension modes: ${modes.map { MODE_NAMES[it] }}")
                bindCamera()
            }, mainExecutor)
        }, mainExecutor)
    }

    private fun bindCamera() {
        val p = provider ?: return
        val back = CameraSelector.DEFAULT_BACK_CAMERA
        val selector = extensions?.takeIf { mode != ExtensionMode.NONE }?.getExtensionEnabledCameraSelector(back, mode) ?: back
        val ratio43 = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio43).build())
            .build()
        preview.setSurfaceProvider(renderer.surfaceProvider)
        // Cap at 12MP: 50/200MP frames blow past GPU texture limits and memory.
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(ratio43).setResolutionStrategy(
                    ResolutionStrategy(Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                ).build(),
            )
            .build()
        p.unbindAll()
        camera = try {
            p.bindToLifecycle(this, selector, preview, capture)
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            toast("Camera failed: ${e.message}")
            return
        }
        imageCapture = capture
        camera?.cameraInfo?.zoomState?.value?.let { Log.i(TAG, "zoom range ${it.minZoomRatio}..${it.maxZoomRatio}") }
        applyZoom()
        camera?.cameraControl?.setExposureCompensationIndex(ev)
    }

    private fun applyZoom() {
        val cam = camera ?: return
        val z = cam.cameraInfo.zoomState.value
        val ratio = focal / MAIN_LENS_MM
        cam.cameraControl.setZoomRatio(if (z == null) ratio else ratio.coerceIn(z.minZoomRatio, z.maxZoomRatio))
    }

    private fun stepEv(dir: Int) {
        val st = camera?.cameraInfo?.exposureState ?: return
        if (!st.isExposureCompensationSupported) return
        val third = max(1, ((1f / 3f) / st.exposureCompensationStep.toFloat()).roundToInt())
        ev = (ev + dir * third).coerceIn(st.exposureCompensationRange.lower, st.exposureCompensationRange.upper)
        camera?.cameraControl?.setExposureCompensationIndex(ev)
    }

    private fun focusAt(x: Float, y: Float, w: Int, h: Int) {
        val cam = camera ?: return
        val display = glView.display ?: return
        val f = DisplayOrientedMeteringPointFactory(display, cam.cameraInfo, w.toFloat(), h.toFloat())
        cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(f.createPoint(x, y)).build())
    }

    // ---- Capture -> develop -> save -----------------------------------------------------------

    private fun shoot() {
        val ic = imageCapture ?: return
        val tmp = File(cacheDir, "cap_${System.nanoTime()}.jpg")
        val lut = luts.getOrNull(sim)
        val s = strength
        val g = GRAIN[grain]
        val mm = focal
        sound.play(MediaActionSound.SHUTTER_CLICK)
        glView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        developing++
        ic.takePicture(ImageCapture.OutputFileOptions.Builder(tmp).build(), worker, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                val uri = develop(tmp, lut, s, g, mm)
                val thumb = uri?.let { runCatching { contentResolver.loadThumbnail(it, Size(240, 240), null) }.getOrNull() }
                runOnUiThread {
                    developing--
                    if (uri != null && thumb != null) lastShot = uri to thumb
                }
            }

            override fun onError(e: ImageCaptureException) {
                Log.e(TAG, "capture failed", e)
                runOnUiThread { developing--; toast("Capture failed: ${e.message}") }
            }
        })
    }

    /** Never lose a shot: if the film sim step fails, save the untouched original instead. */
    private fun develop(tmp: File, lut: CubeLut?, strength: Float, grain: Float, focalMm: Int): Uri? {
        val out = File(cacheDir, "dev.jpg")
        return try {
            try {
                render(tmp, out, lut, strength, grain, focalMm)
            } catch (e: Throwable) {
                Log.e(TAG, "develop failed, saving original", e)
                runOnUiThread { toast("Film sim failed: saved the original") }
                tmp.copyTo(out, overwrite = true)
            }
            save(out)
        } catch (e: Exception) {
            Log.e(TAG, "save failed", e)
            runOnUiThread { toast("Save failed: ${e.message}") }
            null
        } finally {
            tmp.delete()
            out.delete()
        }
    }

    private fun render(src: File, out: File, lut: CubeLut?, strength: Float, grain: Float, focalMm: Int) {
        val exif = ExifInterface(src)
        val opts = BitmapFactory.Options().apply { inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB) }
        var bmp = checkNotNull(BitmapFactory.decodeFile(src.path, opts)) { "could not decode capture" }

        // Crop to 3:2 (long:short) around the center, then rotate upright, in one allocation.
        val w = bmp.width
        val h = bmp.height
        val long = max(w, h)
        val short = min(w, h)
        val cropLong = min(long, short * 3 / 2)
        val cropShort = min(short, long * 2 / 3)
        val cw = if (w >= h) cropLong else cropShort
        val ch = if (w >= h) cropShort else cropLong
        val m = Matrix().apply { postRotate(exif.rotationDegrees.toFloat()) }
        bmp = Bitmap.createBitmap(bmp, (w - cw) / 2, (h - ch) / 2, cw, ch, m, true)

        val maxTex = still.ready().maxTextureSize
        if (max(bmp.width, bmp.height) > maxTex) {
            val k = maxTex.toFloat() / max(bmp.width, bmp.height)
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true)
        }

        val graded = still.process(bmp, lut, strength, grain)
        bmp.recycle()
        out.outputStream().use { graded.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val outExif = ExifInterface(out)
        for (tag in EXIF_TAGS) exif.getAttribute(tag)?.let { outExif.setAttribute(tag, it) }
        outExif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, focalMm.toString())
        outExif.setAttribute(ExifInterface.TAG_SOFTWARE, "x100 ${lut?.name ?: "STD"}")
        outExif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, graded.width.toString())
        outExif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, graded.height.toString())
        outExif.saveAttributes()
        graded.recycle()
    }

    private fun save(file: File): Uri {
        val n = prefs.getInt("counter", 0) % 9999 + 1
        prefs.edit().putInt("counter", n).apply()
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "DSCF%04d.JPG".format(n))
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/X100")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = checkNotNull(contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "MediaStore insert failed" }
        checkNotNull(contentResolver.openOutputStream(uri)).use { o -> file.inputStream().use { it.copyTo(o) } }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
        return uri
    }

    private fun openShot(uri: Uri) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { toast("No gallery app found") }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---- UI ---------------------------------------------------------------------------------

    @Composable
    private fun Label(text: String, selected: Boolean = false, onClick: () -> Unit) = Text(
        text,
        color = if (selected) AMBER else Color.White,
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        letterSpacing = 1.sp,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
    )

    @Composable
    private fun Ui() {
        Column(
            Modifier.fillMaxSize().background(Color.Black).systemBarsPadding().padding(horizontal = 8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Label(MODE_NAMES.getValue(mode), selected = mode != ExtensionMode.NONE) {
                    mode = modes[(modes.indexOf(mode) + 1) % modes.size]
                    bindCamera()
                }
                Row {
                    FOCALS.forEach { mm -> Label("$mm", selected = focal == mm) { focal = mm; applyZoom() } }
                }
                Label("GRAIN ${GRAIN_NAMES[grain]}", selected = grain > 0) {
                    grain = (grain + 1) % GRAIN.size
                    renderer.grain = GRAIN[grain]
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                AndroidView({ glView }, Modifier.aspectRatio(2f / 3f)) // 3:2 frame, held upright
            }

            Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
                val step = camera?.cameraInfo?.exposureState?.exposureCompensationStep?.toFloat() ?: 0f
                Label("−") { stepEv(-1) }
                Text("%+.1f EV".format(ev * step), color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                Label("+") { stepEv(1) }
            }

            Row(Modifier.fillMaxWidth(), Arrangement.Center) {
                if (luts.isEmpty()) {
                    Text("NO FILM SIMS: add .cube files to assets/luts", color = Color.Gray, fontSize = 12.sp)
                }
                luts.forEachIndexed { i, l -> Label(l.name.uppercase(), selected = i == sim) { selectSim(i) } }
            }
            Slider(
                value = strength,
                onValueChange = { strength = it; renderer.strength = it },
                colors = SliderDefaults.colors(thumbColor = AMBER, activeTrackColor = AMBER),
                modifier = Modifier.padding(horizontal = 24.dp),
            )

            Row(Modifier.fillMaxWidth().height(100.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).background(Color.DarkGray)
                        .clickable { lastShot?.let { openShot(it.first) } },
                    contentAlignment = Alignment.Center,
                ) {
                    lastShot?.let {
                        Image(it.second.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    if (developing > 0) Text("…", color = AMBER, fontSize = 20.sp)
                }
                Box(
                    Modifier.size(76.dp).border(3.dp, Color.White, CircleShape).padding(7.dp)
                        .clip(CircleShape).background(Color.White).clickable { shoot() },
                )
                Spacer(Modifier.size(56.dp))
            }
        }
    }
}
