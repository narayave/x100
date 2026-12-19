package com.vedanth.x100

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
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
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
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
    ExifInterface.TAG_FLASH, ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
    ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
)

private const val EDIT_PREVIEW_PX = 1600

/** A photo open in the editor. [src] is the untouched original; [stacked] means we only had the developed copy. */
private class Edit(val src: File, val id: String, val stacked: Boolean, val focalMm: Int?)

/** One photo or video in DCIM/X100. */
private class Shot(val uri: Uri, val video: Boolean)

class MainActivity : ComponentActivity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: PreviewRenderer
    private val still = StillProcessor()
    private val worker = Executors.newSingleThreadExecutor() // LUT loading + developing, in order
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

    private var video by mutableStateOf(false)
    private var recording by mutableStateOf(false)
    private var recorder: MediaRecorder? = null
    private var recFile: ParcelFileDescriptor? = null
    private var recUri: Uri? = null
    private var front by mutableStateOf(false)
    private var editing by mutableStateOf<Edit?>(null)
    private var roll by mutableStateOf<List<Shot>?>(null) // the in-app viewer, newest first
    private var editBase: Bitmap? = null // the photo, preview-sized, before the look
    private var editPreview by mutableStateOf<Bitmap?>(null)
    private val editGen = AtomicInteger()
    private var deviceDegrees = 0 // how far the phone is turned from portrait, for the video's rotation flag

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) {} // no = silent video
    private val pickEdit = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { worker.execute { loadEdit(it) } }
    }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::importRecipe) }

    private val orientation by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                deviceDegrees = (o + 45) / 90 * 90 % 360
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
        // Presets added in an update show up once; deleting one later sticks.
        val offered = prefs.getLong("presetsOffered", 8)
        PRESETS.filter { p -> p.id > offered && recipes.none { it.id == p.id } }.takeIf { it.isNotEmpty() }?.let { recipes = recipes + it; saveRecipes() }
        prefs.edit().putLong("presetsOffered", PRESETS.maxOf { it.id }).apply()
        recipeId = prefs.getLong("recipe", recipes.first().id)

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(recordableConfig)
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
        restoreLast()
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
    override fun onPause() { stopVideo(); glView.onPause(); super.onPause() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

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
        renderEdit()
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
                extensions = ef.get()
                bindCamera()
            }, mainExecutor)
        }, mainExecutor)
    }

    private fun bindCamera() {
        val p = provider ?: return
        val lens = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val em = extensions
        modes = listOf(ExtensionMode.NONE) +
            listOf(ExtensionMode.AUTO, ExtensionMode.HDR, ExtensionMode.NIGHT).filter { em?.isExtensionAvailable(lens, it) == true }
        if (mode !in modes) mode = ExtensionMode.NONE
        val selector = em?.takeIf { mode != ExtensionMode.NONE }?.getExtensionEnabledCameraSelector(lens, mode) ?: lens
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
        // Zoom, EV and white balance are dropped if set before the camera is open, so set them once it is.
        val state = camera!!.cameraInfo.cameraState
        state.removeObservers(this)
        state.observe(this) {
            if (it.type != CameraState.Type.OPEN) return@observe
            camera?.cameraInfo?.zoomState?.value?.let { z -> Log.i(TAG, "zoom range ${z.minZoomRatio}..${z.maxZoomRatio}") }
            applyZoom()
            setEv(evThirds)
            awb = -1
            setAwb(recipe.awbMode())
        }
    }

    private fun flip() {
        if (recording) return
        val other = if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        if (provider?.let { runCatching { it.hasCamera(other) }.getOrDefault(false) } != true) return toast("No other camera")
        front = !front
        bindCamera()
    }

    private fun chooseVideo(on: Boolean) {
        if (recording) return
        video = on
        if (on && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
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
        val rec = recipe
        val mm = if (front) null else focal
        glView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        developing++
        ic.takePicture(ImageCapture.OutputFileOptions.Builder(tmp).build(), worker, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                val id = UUID.randomUUID().toString().replace("-", "")
                val src = original(id).takeIf { tmp.renameTo(it) } ?: tmp
                val uri = develop(src, look, rec, mm, id)
                tmp.delete()
                showLast(uri)
                runOnUiThread { developing-- }
            }

            override fun onError(e: ImageCaptureException) {
                Log.e(TAG, "capture failed", e)
                runOnUiThread { developing--; toast("Capture failed: ${e.message}") }
            }
        })
    }

    // ponytail: originals are kept forever (~4MB each); prune old ones if storage ever matters.
    private fun original(id: String) = File(filesDir, "originals").apply { mkdirs() }.resolve("$id.jpg")

    /** Put [uri] in the last-shot thumbnail. Worker thread. */
    private fun showLast(uri: Uri?) {
        val thumb = uri?.let { runCatching { contentResolver.loadThumbnail(it, Size(240, 240), null) }.getOrNull() } ?: return
        runOnUiThread { lastShot = uri to thumb }
    }

    /** Every photo and video in DCIM/X100, newest first. Only sees files this app made (no storage permission). */
    private fun queryRoll(): List<Shot> =
        listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI to false, MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true).flatMap { (c, video) ->
            runCatching {
                contentResolver.query(
                    c, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf("DCIM/X100/"), null,
                )?.use { cur -> buildList { while (cur.moveToNext()) add(Triple(Shot(ContentUris.withAppendedId(c, cur.getLong(0)), video), cur.getLong(1), cur.getLong(0))) } }
            }.getOrNull().orEmpty()
        }.sortedWith(compareByDescending<Triple<Shot, Long, Long>> { it.second }.thenByDescending { it.third }).map { it.first }

    /** So the thumbnail survives restarts. */
    private fun restoreLast() = worker.execute { if (lastShot == null) showLast(queryRoll().firstOrNull()?.uri) }

    private fun openRoll() = Thread {
        val shots = queryRoll()
        runOnUiThread { if (shots.isEmpty()) lastShot?.let { openShot(it.first) } else roll = shots }
    }.start()

    /** Software is "x100 <recipe>" on our photos. */
    private fun recipeOf(uri: Uri): String? = runCatching {
        contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttribute(ExifInterface.TAG_SOFTWARE) }
    }.getOrNull()?.removePrefix("x100 ")

    private fun share(s: Shot) = runCatching {
        val send = Intent(Intent.ACTION_SEND).setType(if (s.video) "video/mp4" else "image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, s.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
    }

    // ---- Edit an earlier photo with any recipe --------------------------------------------------

    /** Opens [uri] in the editor. Uses the untouched original when this app kept one. Worker thread. */
    private fun loadEdit(uri: Uri) {
        val tmp = File(cacheDir, "edit_${System.nanoTime()}.jpg")
        try {
            checkNotNull(contentResolver.openInputStream(uri)).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val exif = ExifInterface(tmp)
            val kept = exif.getAttribute(ExifInterface.TAG_IMAGE_UNIQUE_ID)?.takeIf { original(it).exists() }
            val developed = Recipe.fromExif(exif.getAttribute(ExifInterface.TAG_USER_COMMENT)) != null
            val id = kept ?: UUID.randomUUID().toString().replace("-", "")
            val src = original(id)
            if (kept == null) tmp.copyTo(src) // so edits of the edit start from this photo, not from its new look
            val base = prepare(src, ExifInterface(src), EDIT_PREVIEW_PX)
            val focalMm = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM)?.toIntOrNull()
            runOnUiThread {
                editBase = base
                editing = Edit(src, id, stacked = developed && kept == null, focalMm)
                renderEdit()
            }
        } catch (e: Exception) {
            Log.e(TAG, "could not open photo for editing", e)
            runOnUiThread { toast("Couldn't open that photo") }
        } finally {
            tmp.delete()
        }
    }

    /** Re-render the editor preview with the current recipe; stale renders are skipped. */
    private fun renderEdit() {
        val base = editBase ?: return
        val look = recipe.look(sims[recipe.sim])
        val gen = editGen.incrementAndGet()
        worker.execute {
            if (gen != editGen.get()) return@execute
            val out = still.process(base, look)
            runOnUiThread { if (gen == editGen.get() && editBase === base) editPreview = out }
        }
    }

    private fun saveEdit() {
        val e = editing ?: return
        val look = recipe.look(sims[recipe.sim])
        val r = recipe
        closeEdit()
        developing++
        worker.execute {
            showLast(develop(e.src, look, r, e.focalMm, e.id))
            runOnUiThread { developing--; toast("Saved with ${r.name}") }
        }
    }

    private fun closeEdit() {
        editing = null
        editBase = null
        editPreview = null
        editGen.incrementAndGet()
    }

    /** Never lose a shot: if the film sim step fails, save the untouched original instead. Leaves [src] alone. */
    private fun develop(tmp: File, look: Look, recipe: Recipe, focalMm: Int?, id: String): Uri? {
        val out = File(cacheDir, "dev.jpg")
        return try {
            try {
                render(tmp, out, look, recipe, focalMm, id)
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
            out.delete()
        }
    }

    /** Decode, crop to 3:2 around the center and turn upright, at most [maxLong] pixels on the long side. */
    private fun prepare(src: File, exif: ExifInterface, maxLong: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxLong) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
            inSampleSize = sample
        }
        var bmp = checkNotNull(BitmapFactory.decodeFile(src.path, opts)) { "could not decode photo" }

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

        if (max(bmp.width, bmp.height) > maxLong) {
            val k = maxLong.toFloat() / max(bmp.width, bmp.height)
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true)
        }
        return bmp
    }

    private fun render(src: File, out: File, look: Look, recipe: Recipe, focalMm: Int?, id: String) {
        val exif = ExifInterface(src)
        val bmp = prepare(src, exif, still.ready().maxTextureSize)

        val graded = still.process(bmp, look)
        bmp.recycle()
        out.outputStream().use { graded.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val outExif = ExifInterface(out)
        for (tag in EXIF_TAGS) exif.getAttribute(tag)?.let { outExif.setAttribute(tag, it) }
        focalMm?.let { outExif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, it.toString()) }
        outExif.setAttribute(ExifInterface.TAG_IMAGE_UNIQUE_ID, id) // finds the untouched original for later edits
        outExif.setAttribute(ExifInterface.TAG_SOFTWARE, "x100 ${recipe.name}")
        outExif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "${recipe.name}: ${recipe.describe()}")
        outExif.setAttribute(ExifInterface.TAG_USER_COMMENT, recipe.toExif()) // read back by "From photo"
        outExif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, graded.width.toString())
        outExif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, graded.height.toString())
        outExif.saveAttributes()
        graded.recycle()
    }

    /** A pending DCIM/X100/DSCFnnnn file; photos and videos share Fuji's one counter. */
    private fun newMedia(collection: Uri, ext: String, mime: String): Uri {
        val n = prefs.getInt("counter", 0) % 9999 + 1
        prefs.edit().putInt("counter", n).apply()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "DSCF%04d.%s".format(n, ext))
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/X100")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return checkNotNull(contentResolver.insert(collection, values)) { "MediaStore insert failed" }
    }

    private fun publish(uri: Uri) =
        contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)

    private fun save(file: File): Uri {
        val uri = newMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "JPG", "image/jpeg")
        checkNotNull(contentResolver.openOutputStream(uri)).use { o -> file.inputStream().use { it.copyTo(o) } }
        publish(uri)
        return uri
    }

    // ---- Video: the viewfinder's look pass, drawn a second time into the encoder -----------------

    private fun startVideo() {
        // Encoders want sizes in multiples of 16; the few pixels lost stretch the frame by under 1%.
        val w = glView.width and 15.inv()
        val h = glView.height and 15.inv()
        val audio = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        var uri: Uri? = null
        var file: ParcelFileDescriptor? = null
        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            uri = newMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "MP4", "video/mp4")
            file = checkNotNull(contentResolver.openFileDescriptor(uri, "w"))
            rec.apply {
                if (audio) setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(file.fileDescriptor)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(w, h)
                setVideoFrameRate(30)
                setVideoEncodingBitRate(16_000_000)
                if (audio) {
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(48_000)
                    setAudioEncodingBitRate(192_000)
                }
                setOrientationHint(deviceDegrees)
                prepare()
                start()
            }
        } catch (e: Exception) {
            Log.e(TAG, "video start failed", e)
            toast("Video failed: ${e.message}")
            rec.release()
            file?.close()
            uri?.let { contentResolver.delete(it, null, null) }
            return
        }
        renderer.startRecording(rec.surface, w, h)
        recorder = rec
        recFile = file
        recUri = uri
        recording = true
        glView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun stopVideo() {
        val rec = recorder ?: return
        val file = recFile
        val uri = recUri ?: return
        recorder = null
        recording = false
        glView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        renderer.stopRecording {
            val ok = runCatching { rec.stop() }.onFailure { Log.w(TAG, "video stop failed", it) }.isSuccess
            rec.release()
            file?.close()
            if (!ok) {
                contentResolver.delete(uri, null, null)
                toast("Video too short, not saved")
                return@stopRecording
            }
            worker.execute {
                publish(uri)
                val thumb = runCatching { contentResolver.loadThumbnail(uri, Size(240, 240), null) }.getOrNull()
                runOnUiThread { if (thumb != null) lastShot = uri to thumb }
            }
        }
    }

    /** Save the recipe a photo was taken with (from its EXIF) as a new recipe. */
    private fun importRecipe(uri: Uri) {
        val r = runCatching {
            contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttribute(ExifInterface.TAG_USER_COMMENT) }
        }.getOrNull().let { Recipe.fromExif(it) }
        if (r == null) {
            toast("That photo has no x100 recipe in it")
            return
        }
        val copy = r.copy(id = System.currentTimeMillis())
        recipes = recipes + copy
        selectRecipe(copy)
        toast("Saved ${copy.name}")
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
        BackHandler(editing != null && !qOpen) { closeEdit() }
        BackHandler(roll != null) { roll = null }
        BackHandler(qOpen) { qOpen = false }
        Box(Modifier.fillMaxSize().background(Ink.Body).systemBarsPadding()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Control(MODE_NAMES.getValue(mode), selected = mode != ExtensionMode.NONE) {
                        if (recording) return@Control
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
                        if (recording) RecordTimer(Modifier.align(Alignment.TopCenter).padding(16.dp))
                        if (evThirds != 0) Text(evText(evThirds), style = Type.overlay, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
                    }
                }
                Dial(
                    19, evThirds + 9, { setEv(it - 9) },
                    { i -> if ((i - 9) % 3 == 0) evText(i - 9) else null },
                    step = 17.dp, description = "Exposure", modifier = Modifier.padding(top = 4.dp),
                )
                RecipeStrip(recipes, recipeId, ::selectRecipe)
                // Thumb row: everything used while shooting sits right above the shutter.
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Control("Edit") { if (!recording) pickEdit.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    Row {
                        Control("Photo", selected = !video) { chooseVideo(false) }
                        Control("Video", selected = video) { chooseVideo(true) }
                    }
                    Control("Selfie", selected = front, onClick = ::flip)
                }
                Row(
                    Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 36.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically,
                ) {
                    LastShot()
                    Shutter(video, recording) { if (!video) shoot() else if (recording) stopVideo() else startVideo() }
                    QButton()
                }
            }

            editing?.let { PhotoEditor(it) }
            roll?.let { Roll(it) }

            AnimatedVisibility(
                qOpen, Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(tween(300, easing = ENTER)) { it } + fadeIn(tween(150)),
                exit = slideOutVertically(tween(200, easing = EXIT)) { it } + fadeOut(tween(200)),
            ) {
                val r = recipe
                QPanel(
                    r, settings(sims.keys.sorted().ifEmpty { listOf(r.sim) }), qSetting, { qSetting = it }, ::editRecipe,
                    canDelete = recipes.size > 1, onRename = { naming = r }, onDuplicate = ::duplicateRecipe,
                    onImport = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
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
                    if (!recording) openRoll()
                },
        ) {
            lastShot?.let { Image(it.second.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }

    @Composable
    private fun QButton() = Box(
        Modifier.size(52.dp).border(1.dp, Ink.Hairline, CircleShape).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = "Recipe settings") { qOpen = true },
        contentAlignment = Alignment.Center,
    ) { Text("Q", style = Type.value) }

    /** An earlier photo with the current recipe on it. Pick recipes from the strip, tweak with Q, save as a new photo. */
    @Composable
    private fun PhotoEditor(e: Edit) = Column(Modifier.fillMaxSize().background(Ink.Body)) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
            editPreview?.let { bmp ->
                Box(Modifier.aspectRatio(bmp.width.toFloat() / bmp.height)) {
                    Image(bmp.asImageBitmap(), "Photo with ${recipe.name}", Modifier.fillMaxSize())
                    Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                        Text(recipe.name, style = Type.overlay)
                        Text(recipe.sim, style = Type.overlaySmall)
                    }
                }
            } ?: Text("Developing…", style = Type.label)
        }
        if (e.stacked) Text(
            "This photo was taken before x100 kept originals, so the recipe goes on top of its old look.",
            style = Type.label, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        RecipeStrip(recipes, recipeId, ::selectRecipe)
        Row(
            Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 20.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Control("Cancel", onClick = ::closeEdit)
            Control("Save copy", color = Ink.Brass, onClick = ::saveEdit)
            QButton()
        }
    }

    /** Swipe through everything shot with x100. Tap opens it in the phone's gallery (zoom, delete). */
    @Composable
    private fun Roll(shots: List<Shot>) = Column(Modifier.fillMaxSize().background(Ink.Body)) {
        val pager = rememberPagerState { shots.size }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), key = { shots[it].uri }, beyondViewportPageCount = 1) { RollPage(shots[it]) }
        val s = shots[pager.currentPage.coerceIn(shots.indices)]
        Row(
            Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 20.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Control("Close") { roll = null }
            Text("${pager.currentPage + 1} / ${shots.size}", style = Type.label)
            if (s.video) Control("Play") { openShot(s.uri) }
            else Control("Edit", color = Ink.Brass) { roll = null; worker.execute { loadEdit(s.uri) } }
            Control("Share") { share(s) }
        }
    }

    @Composable
    private fun RollPage(s: Shot) {
        val page by produceState<Pair<Bitmap, String?>?>(null, s.uri) {
            value = withContext(Dispatchers.IO) {
                runCatching { contentResolver.loadThumbnail(s.uri, Size(1600, 1600), null) to if (s.video) "Video" else recipeOf(s.uri) }
                    .onFailure { Log.w(TAG, "could not load ${s.uri}", it) }.getOrNull()
            }
        }
        Box(Modifier.fillMaxSize().clickable(role = Role.Button, onClickLabel = "Open in gallery") { openShot(s.uri) }, contentAlignment = Alignment.Center) {
            page?.let { (bmp, label) ->
                Box(Modifier.aspectRatio(bmp.width.toFloat() / bmp.height)) {
                    Image(bmp.asImageBitmap(), label, Modifier.fillMaxSize())
                    label?.let { Text(it, style = Type.overlay, modifier = Modifier.align(Alignment.BottomStart).padding(16.dp)) }
                    if (s.video) Text("▶", style = Type.overlay, modifier = Modifier.align(Alignment.Center))
                }
            }
        }
    }

    @Composable
    private fun RecordTimer(modifier: Modifier) {
        var seconds by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(1000); seconds++ } }
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(Ink.Record, CircleShape))
            Text("  %d:%02d".format(seconds / 60, seconds % 60), style = Type.overlay)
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
