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
import android.hardware.camera2.CaptureRequest
import androidx.activity.compose.BackHandler
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val TAG = "x100"
// Calibration knob: 35mm-equivalent focal length of the phone's main lens (most Galaxy S main cameras are 23-24mm).
private const val MAIN_LENS_MM = 24f
private val FOCALS = listOf(35, 50, 70)
private val MODE_NAMES = mapOf(
    ExtensionMode.NONE to "Standard", ExtensionMode.AUTO to "Auto", ExtensionMode.HDR to "HDR", ExtensionMode.NIGHT to "Night",
)
private val ENTER = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f) // M3 emphasized decelerate
private val EXIT = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)  // M3 emphasized accelerate

/** Exposure in thirds of a stop, written the way a camera dial reads: +1⅓, −⅔, ±0. */
fun evText(thirds: Int): String {
    if (thirds == 0) return "±0"
    val whole = abs(thirds) / 3
    val frac = listOf("", "⅓", "⅔")[abs(thirds) % 3]
    return (if (thirds > 0) "+" else "−") + (if (whole > 0) "$whole" else "") + frac
}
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

    private var sims by mutableStateOf<Map<String, CubeLut>>(emptyMap())
    private var recipes by mutableStateOf(PRESETS)
    private var recipeId by mutableLongStateOf(PRESETS.first().id)
    private val recipe get() = recipes.firstOrNull { it.id == recipeId } ?: recipes.first()
    private var qOpen by mutableStateOf(false)
    private var qSetting by mutableIntStateOf(0)
    private var naming by mutableStateOf<Recipe?>(null) // recipe being renamed
    private var deleting by mutableStateOf(false)
    private var awb = -1

    private var focal by mutableIntStateOf(35)
    private var evThirds by mutableIntStateOf(0)
    private var focusPoint by mutableStateOf<Offset?>(null)
    private var focusTaps by mutableIntStateOf(0)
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
        prefs.getString("recipes", null)
            ?.let { runCatching { Recipe.listFromJson(it) }.onFailure { e -> Log.e(TAG, "bad saved recipes", e) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }?.let { recipes = it }
        recipeId = prefs.getLong("recipe", recipes.first().id)
        sound.load(MediaActionSound.SHUTTER_CLICK)

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            preserveEGLContextOnPause = true
        }
        renderer = PreviewRenderer(glView) { bindCamera() }
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        applyRecipe()
        glView.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                focusAt(e.x, e.y, v.width, v.height)
                focusPoint = Offset(e.x, e.y)
                focusTaps++
            }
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

    // ---- Film sims + recipes -------------------------------------------------------------------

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
            sims = loaded.associateBy { it.name }
            applyRecipe()
        }
    }

    /** Push the current recipe to the viewfinder and the camera's white balance. */
    private fun applyRecipe() {
        val r = recipe
        renderer.look = r.look(sims[r.sim])
        renderer.refresh()
        setAwb(r.awbMode())
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun setAwb(mode: Int) {
        val cam = camera ?: return
        if (mode == awb) return
        awb = mode
        runCatching {
            Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(
                CaptureRequestOptions.Builder().setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, mode).build(),
            )
        }.onFailure { Log.w(TAG, "white balance preset not applied", it) }
    }

    private fun saveRecipes() =
        prefs.edit().putString("recipes", Recipe.listToJson(recipes)).putLong("recipe", recipeId).apply()

    private fun selectRecipe(r: Recipe) {
        recipeId = r.id
        saveRecipes()
        applyRecipe()
    }

    private fun editRecipe(r: Recipe) {
        recipes = recipes.map { if (it.id == r.id) r else it }
        saveRecipes()
        applyRecipe()
    }

    private fun duplicateRecipe() {
        val src = recipe
        val copy = src.copy(id = System.currentTimeMillis(), name = "${src.name} copy")
        recipes = recipes.toMutableList().apply { add(indexOf(src) + 1, copy) }
        selectRecipe(copy)
        naming = copy
    }

    private fun deleteRecipe() {
        val i = recipes.indexOf(recipe)
        recipes = recipes.filterIndexed { k, _ -> k != i }
        selectRecipe(recipes[min(i, recipes.size - 1)])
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
        setEv(evThirds)
        awb = -1
        setAwb(recipe.awbMode())
    }

    private fun applyZoom() {
        val cam = camera ?: return
        val z = cam.cameraInfo.zoomState.value
        val ratio = focal / MAIN_LENS_MM
        cam.cameraControl.setZoomRatio(if (z == null) ratio else ratio.coerceIn(z.minZoomRatio, z.maxZoomRatio))
    }

    private fun setEv(thirds: Int) {
        val st = camera?.cameraInfo?.exposureState ?: return
        if (!st.isExposureCompensationSupported) return
        val idx = (thirds / 3f / st.exposureCompensationStep.toFloat()).roundToInt()
            .coerceIn(st.exposureCompensationRange.lower, st.exposureCompensationRange.upper)
        evThirds = thirds
        camera?.cameraControl?.setExposureCompensationIndex(idx)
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
        val look = renderer.look
        val name = recipe.name
        val mm = focal
        sound.play(MediaActionSound.SHUTTER_CLICK)
        glView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        developing++
        ic.takePicture(ImageCapture.OutputFileOptions.Builder(tmp).build(), worker, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                val uri = develop(tmp, look, name, mm)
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
    private fun develop(tmp: File, look: Look, name: String, focalMm: Int): Uri? {
        val out = File(cacheDir, "dev.jpg")
        return try {
            try {
                render(tmp, out, look, name, focalMm)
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

    private fun render(src: File, out: File, look: Look, name: String, focalMm: Int) {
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

        val graded = still.process(bmp, look)
        bmp.recycle()
        out.outputStream().use { graded.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val outExif = ExifInterface(out)
        for (tag in EXIF_TAGS) exif.getAttribute(tag)?.let { outExif.setAttribute(tag, it) }
        outExif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, focalMm.toString())
        outExif.setAttribute(ExifInterface.TAG_SOFTWARE, "x100 $name")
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
    private fun Ui() = X100Theme {
        BackHandler(qOpen) { qOpen = false }
        Box(Modifier.fillMaxSize().background(Ink.Body).systemBarsPadding()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Control(MODE_NAMES.getValue(mode), selected = mode != ExtensionMode.NONE) {
                        mode = modes[(modes.indexOf(mode) + 1) % modes.size]
                        bindCamera()
                    }
                    Row {
                        FOCALS.forEach { mm -> Control("${mm}mm", selected = focal == mm) { focal = mm; applyZoom() } }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.aspectRatio(2f / 3f)) { // 3:2 frame, held upright
                        AndroidView({ glView }, Modifier.fillMaxSize())
                        focusPoint?.let { p -> key(focusTaps) { FocusMark(p) } }
                        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                            Text(recipe.name, style = Type.overlay)
                            Text(if (recipe.sim in sims) recipe.sim else "${recipe.sim} (missing)", style = Type.overlaySmall)
                        }
                        if (evThirds != 0) Text(evText(evThirds), style = Type.overlay, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
                    }
                }
                Dial(
                    19, evThirds + 9, { setEv(it - 9) },
                    { i -> if ((i - 9) % 3 == 0) evText(i - 9) else null },
                    step = 17.dp, description = "Exposure", modifier = Modifier.padding(top = 4.dp),
                )
                RecipeStrip(recipes, recipeId, ::selectRecipe)
                Row(
                    Modifier.fillMaxWidth().height(104.dp).padding(horizontal = 36.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically,
                ) {
                    LastShot()
                    Shutter(::shoot)
                    Box(
                        Modifier.size(52.dp).border(1.dp, Ink.Hairline, CircleShape).clip(CircleShape)
                            .clickable(role = Role.Button, onClickLabel = "Recipe settings") { qOpen = true },
                        contentAlignment = Alignment.Center,
                    ) { Text("Q", style = Type.value) }
                }
            }

            AnimatedVisibility(
                qOpen, Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(tween(300, easing = ENTER)) { it } + fadeIn(tween(150)),
                exit = slideOutVertically(tween(200, easing = EXIT)) { it } + fadeOut(tween(200)),
            ) {
                val r = recipe
                QPanel(
                    r, settings(sims.keys.sorted().ifEmpty { listOf(r.sim) }), qSetting, { qSetting = it }, ::editRecipe,
                    canDelete = recipes.size > 1, onRename = { naming = r }, onDuplicate = ::duplicateRecipe,
                    onDelete = { deleting = true }, onDone = { qOpen = false },
                )
            }
        }

        naming?.let { r ->
            var text by remember(r.id) { mutableStateOf(r.name) }
            AlertDialog(
                onDismissRequest = { naming = null },
                title = { Text("Recipe name") },
                text = { OutlinedTextField(text, { text = it }, singleLine = true) },
                confirmButton = {
                    TextButton({ editRecipe(recipe.copy(name = text.trim().ifEmpty { r.name })); naming = null }) { Text("Save") }
                },
                dismissButton = { TextButton({ naming = null }) { Text("Cancel") } },
            )
        }
        if (deleting) AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${recipe.name}?") },
            text = { Text("The recipe is removed from this phone. Photos already taken stay as they are.") },
            confirmButton = { TextButton({ deleteRecipe(); deleting = false }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
        )
    }

    @Composable
    private fun LastShot() {
        val pulse by rememberInfiniteTransition(label = "developing")
            .animateFloat(0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(4.dp)).background(Ink.Raised)
                .then(if (developing > 0) Modifier.border(2.dp, Ink.Brass.copy(alpha = pulse), RoundedCornerShape(4.dp)) else Modifier)
                .clickable(enabled = lastShot != null, role = Role.Button, onClickLabel = "Open last photo") {
                    lastShot?.let { openShot(it.first) }
                },
        ) {
            lastShot?.let { Image(it.second.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }

    /** Brass focus brackets where you tapped; they fade once the camera has had a moment to focus. */
    @Composable
    private fun FocusMark(p: Offset) {
        val alpha = remember { Animatable(1f) }
        LaunchedEffect(Unit) {
            delay(700)
            alpha.animateTo(0f, tween(300))
        }
        Canvas(Modifier.fillMaxSize()) {
            val h = 36.dp.toPx()
            val arm = 10.dp.toPx()
            val c = Ink.Brass.copy(alpha = alpha.value)
            val w = 1.5.dp.toPx()
            for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) {
                val corner = Offset(p.x + sx * h, p.y + sy * h)
                drawLine(c, corner, Offset(corner.x - sx * arm, corner.y), w)
                drawLine(c, corner, Offset(corner.x, corner.y - sy * arm), w)
            }
        }
    }
}
