@file:OptIn(UnstableApi::class)

package com.vedanth.film24a

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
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
import androidx.annotation.OptIn
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.exoplayer.MetadataRetriever
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.Transformer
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
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.graphics.Color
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

private const val TAG = "24a"
// Calibration knob: 35mm-equivalent focal length of the phone's main lens (most Galaxy S main cameras are 23-24mm).
private const val MAIN_LENS_MM = 24f
// Calibration knob: zoom ratio at which the back camera switches to its telephoto lens (3x = 72mm on the S25).
// Framings within 10% of it use the real lens instead of cropping the main one.
private const val TELE_ZOOM = 3f
private val FOCALS = listOf(24, 35, 50, 70)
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
private const val FULL_PX = 4096 // roll viewer: every pixel of a 12MP shot, under GPU texture limits
// MP4 metadata (mdta keys) on 24A videos. The quicktime ones are what other apps show.
private const val KEY_SOFTWARE = "com.apple.quicktime.software"
private const val KEY_DESCRIPTION = "com.apple.quicktime.description"
private const val KEY_RECIPE = "com.vedanth.film24a.recipe" // JSON, read back by "From photo"
private const val KEY_RECIPE_X100 = "com.vedanth.x100.recipe" // videos from the app's X100 days
private const val KEY_ID = "com.vedanth.film24a.id"         // finds the clean original for later edits
// Recorder outcomes that still leave a playable file.
private val KEPT = setOf(
    VideoRecordEvent.Finalize.ERROR_NONE, VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED,
    VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE, VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
    VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED,
)
private var resumedPending = false // once per process, not per activity

/** A photo or video open in the editor. [src] is the untouched original; [stacked] means we only had the developed copy. */
private class Edit(val src: Uri, val id: String, val stacked: Boolean, val focalMm: Int?, val video: Boolean)

/** One photo or video in DCIM/24A. */
private class Shot(val uri: Uri, val video: Boolean)

class MainActivity : ComponentActivity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: PreviewRenderer
    private val still = StillProcessor()
    private val worker = Executors.newSingleThreadExecutor() // LUT loading + developing, in order
    private val prefs by lazy { getSharedPreferences("24a", MODE_PRIVATE) }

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
    private var reordering by mutableStateOf(false)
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
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRec: Recording? = null
    private var rotation = Surface.ROTATION_0 // which way up the phone is, for photos and videos
    private var front by mutableStateOf(false)
    private var editing by mutableStateOf<Edit?>(null)
    private var roll by mutableStateOf<List<Shot>?>(null) // the in-app gallery, newest first
    private var viewing by mutableStateOf<Int?>(null) // which shot is open full size; null = the grid
    private var lastViewed = 0 // so the grid comes back scrolled to it
    private var editBase: Bitmap? = null // the photo, preview-sized, before the look
    private var editRec by mutableStateOf<Recipe?>(null) // the editor's own recipe; the camera's stays as it is
    private var editPreview by mutableStateOf<Bitmap?>(null)
    private val editGen = AtomicInteger()

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) {} // no = silent video
    private val pickEdit = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { worker.execute { loadEdit(it) } }
    }
    private val pickShot = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::importRecipe) }

    private val orientation by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                rotation = when (o) {
                    in 45 until 135 -> Surface.ROTATION_270
                    in 135 until 225 -> Surface.ROTATION_180
                    in 225 until 315 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                imageCapture?.targetRotation = rotation
                videoCapture?.targetRotation = rotation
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
            if (ok) startCamera() else toast("24A needs the camera permission")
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
            if (!resumedPending) { resumedPending = true; resumePending() }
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

    private fun moveRecipe(from: Int, to: Int) {
        recipes = recipes.toMutableList().apply { add(to, removeAt(from)) }
        saveRecipes()
    }

    private fun renameRecipe(r: Recipe, name: String) {
        recipes = recipes.map { if (it.id == r.id) it.copy(name = name) else it }
        saveRecipes()
        if (editRec?.id == r.id) editRec = editRec?.copy(name = name)
    }

    /** Keep the editor's recipe, tweaks and all, as a new saved recipe. The camera keeps shooting with its own. */
    private fun saveEditRecipe() {
        val r = editRec ?: return
        val copy = r.copy(id = System.currentTimeMillis(), name = "${r.name} copy")
        recipes = recipes + copy
        saveRecipes()
        editRec = copy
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
        // Extensions can't record video, so video always uses the plain camera.
        val selector = em?.takeIf { mode != ExtensionMode.NONE && !video }?.getExtensionEnabledCameraSelector(lens, mode) ?: lens
        val ratio43 = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        // Stabilizing the preview stabilizes the recording the same way, so the framing you see is what you get.
        val stabilize = video && runCatching { Preview.getPreviewCapabilities(p.getCameraInfo(lens)).isStabilizationSupported }.getOrDefault(false)
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio43).build())
            .apply { if (stabilize) setPreviewStabilizationEnabled(true) }
            .build()
        preview.setSurfaceProvider(renderer.surfaceProvider)
        // The clean camera stream at up to 4K, 4:3 like the viewfinder; the look goes on afterwards (developVideo).
        val vc = VideoCapture.Builder(
            Recorder.Builder().setAspectRatio(AspectRatio.RATIO_4_3)
                .setQualitySelector(QualitySelector.from(Quality.UHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.UHD)))
                .build(),
        ).setTargetRotation(rotation).build()
        // Cap at 12MP: 50/200MP frames blow past GPU texture limits and memory.
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(ratio43).setResolutionStrategy(
                    ResolutionStrategy(Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                ).build(),
            )
            .setTargetRotation(rotation)
            .build()
        val output: UseCase = if (video) vc else capture
        p.unbindAll()
        imageCapture = null
        videoCapture = null
        camera = try {
            p.bindToLifecycle(this, selector, preview, output)
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            toast("Camera failed: ${e.message}")
            return
        }
        if (video) videoCapture = vc else imageCapture = capture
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
        if (recording || video == on) return
        video = on
        if (on && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
        bindCamera()
    }

    private fun applyZoom() {
        val cam = camera ?: return
        val z = cam.cameraInfo.zoomState.value
        val want = focal / MAIN_LENS_MM
        // 70mm is 2.92x, just short of the telephoto, which would crop the main lens; use the telephoto itself.
        val ratio = if (!front && abs(want - TELE_ZOOM) < TELE_ZOOM * 0.1f) TELE_ZOOM else want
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
                val id = newId()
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

    // ponytail: originals are kept forever (~4MB a photo, ~400MB a minute of 4K video); prune old ones if storage matters.
    private fun original(id: String, ext: String = "jpg") = File(filesDir, "originals").apply { mkdirs() }.resolve("$id.$ext")

    private fun newId() = UUID.randomUUID().toString().replace("-", "")

    /** Put [uri] in the last-shot thumbnail. Worker thread. */
    private fun showLast(uri: Uri?) {
        val thumb = uri?.let { runCatching { contentResolver.loadThumbnail(it, Size(240, 240), null) }.getOrNull() } ?: return
        runOnUiThread { lastShot = uri to thumb }
    }

    /** Every photo and video in DCIM/24A, newest first. Only sees files this app made (no storage permission). */
    private fun queryRoll(): List<Shot> =
        listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI to false, MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true).flatMap { (c, video) ->
            runCatching {
                contentResolver.query(
                    c, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf("DCIM/24A/"), null,
                )?.use { cur -> buildList { while (cur.moveToNext()) add(Triple(Shot(ContentUris.withAppendedId(c, cur.getLong(0)), video), cur.getLong(1), cur.getLong(0))) } }
            }.getOrNull().orEmpty()
        }.sortedWith(compareByDescending<Triple<Shot, Long, Long>> { it.second }.thenByDescending { it.third }).map { it.first }

    /** So the thumbnail survives restarts. */
    private fun restoreLast() = worker.execute { if (lastShot == null) showLast(queryRoll().firstOrNull()?.uri) }

    private fun openRoll() = Thread {
        val shots = queryRoll()
        runOnUiThread {
            if (shots.isEmpty()) {
                lastShot?.let { openShot(it.first) }
                return@runOnUiThread
            }
            lastViewed = 0
            viewing = null
            roll = shots
        }
    }.start()

    /** Software is "24A <recipe>" on our photos. */
    private fun recipeOf(uri: Uri): String? = runCatching {
        contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttribute(ExifInterface.TAG_SOFTWARE) }
    }.getOrNull()?.removePrefix("24A ")

    private fun share(s: Shot) = runCatching {
        val send = Intent(Intent.ACTION_SEND).setType(if (s.video) "video/mp4" else "image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, s.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
    }

    // ---- Edit an earlier photo with any recipe --------------------------------------------------

    private fun isVideo(uri: Uri) = contentResolver.getType(uri)?.startsWith("video/") == true

    /** Opens [uri] in the editor. Uses the untouched original when this app kept one. Worker thread. */
    private fun loadEdit(uri: Uri) {
        if (isVideo(uri)) return loadVideoEdit(uri)
        val tmp = File(cacheDir, "edit_${System.nanoTime()}.jpg")
        try {
            checkNotNull(contentResolver.openInputStream(uri)).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val exif = ExifInterface(tmp)
            val kept = exif.getAttribute(ExifInterface.TAG_IMAGE_UNIQUE_ID)?.takeIf { original(it).exists() }
            val shotWith = Recipe.fromExif(exif.getAttribute(ExifInterface.TAG_USER_COMMENT))
            val id = kept ?: newId()
            val src = original(id)
            if (kept == null) tmp.copyTo(src) // so edits of the edit start from this photo, not from its new look
            val base = prepare(src, ExifInterface(src), EDIT_PREVIEW_PX)
            val focalMm = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM)?.toIntOrNull()
            runOnUiThread {
                editBase = base
                editRec = shotWith ?: recipe
                editing = Edit(Uri.fromFile(src), id, stacked = shotWith != null && kept == null, focalMm, video = false)
                renderEdit()
            }
        } catch (e: Exception) {
            Log.e(TAG, "could not open photo for editing", e)
            runOnUiThread { toast("Couldn't open that photo") }
        } finally {
            tmp.delete()
        }
    }

    /**
     * Videos aren't copied (they're big and stay in the gallery); 24A's own clips edit from their clean original.
     * The preview is the first frame. Worker thread.
     */
    private fun loadVideoEdit(uri: Uri) {
        try {
            val meta = videoMeta(uri)
            val kept = meta[KEY_ID]?.takeIf { original(it, "mp4").exists() }
            val src = kept?.let { Uri.fromFile(original(it, "mp4")) } ?: uri
            val frame = MediaMetadataRetriever().run {
                try {
                    setDataSource(this@MainActivity, src)
                    getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, EDIT_PREVIEW_PX, EDIT_PREVIEW_PX)
                } finally {
                    release()
                }
            }
            val base = cropTo32(checkNotNull(frame) { "no video frame" }, 0)
            val shotWith = Recipe.fromExif(meta[KEY_RECIPE] ?: meta[KEY_RECIPE_X100])
            runOnUiThread {
                editBase = base
                editRec = shotWith ?: recipe
                editing = Edit(src, kept ?: newId(), stacked = shotWith != null && kept == null, null, video = true)
                renderEdit()
            }
        } catch (e: Exception) {
            Log.e(TAG, "could not open video for editing", e)
            runOnUiThread { toast("Couldn't open that video") }
        }
    }

    /** Re-render the editor preview with the editor's recipe; stale renders are skipped. */
    private fun renderEdit() {
        val base = editBase ?: return
        val r = editRec ?: recipe
        val look = r.look(sims[r.sim])
        val gen = editGen.incrementAndGet()
        worker.execute {
            if (gen != editGen.get()) return@execute
            val out = still.process(base, look)
            runOnUiThread { if (gen == editGen.get() && editBase === base) editPreview = out }
        }
    }

    private fun saveEdit() {
        val e = editing ?: return
        val r = editRec ?: recipe
        val look = r.look(sims[r.sim])
        closeEdit()
        if (e.video) return developVideo(e.src, r, e.id, fallback = null)
        developing++
        worker.execute {
            showLast(develop(File(checkNotNull(e.src.path)), look, r, e.focalMm, e.id))
            runOnUiThread { developing--; toast("Saved with ${r.name}") }
        }
    }

    private fun closeEdit() {
        editing = null
        editBase = null
        editRec = null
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
        var bmp = cropTo32(checkNotNull(BitmapFactory.decodeFile(src.path, opts)) { "could not decode photo" }, exif.rotationDegrees)
        if (max(bmp.width, bmp.height) > maxLong) {
            val k = maxLong.toFloat() / max(bmp.width, bmp.height)
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true)
        }
        return bmp
    }

    /** Crop to 3:2 (long:short) around the center, then turn by [degrees], in one allocation. */
    private fun cropTo32(bmp: Bitmap, degrees: Int): Bitmap {
        val (cw, ch) = crop32(bmp.width, bmp.height)
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(bmp, (bmp.width - cw) / 2, (bmp.height - ch) / 2, cw, ch, m, true)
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
        outExif.setAttribute(ExifInterface.TAG_SOFTWARE, "24A ${recipe.name}")
        outExif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "${recipe.name}: ${recipe.describe()}")
        outExif.setAttribute(ExifInterface.TAG_USER_COMMENT, recipe.toExif()) // read back by "From photo"
        outExif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, graded.width.toString())
        outExif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, graded.height.toString())
        outExif.saveAttributes()
        graded.recycle()
    }

    /** A pending DCIM/24A/24A_nnnn file; photos and videos share one counter. */
    private fun newMedia(collection: Uri, ext: String, mime: String): Uri {
        val n = prefs.getInt("counter", 0) % 9999 + 1
        prefs.edit().putInt("counter", n).apply()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "24A_%04d.%s".format(n, ext))
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/24A")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return checkNotNull(contentResolver.insert(collection, values)) { "MediaStore insert failed" }
    }

    private fun publish(uri: Uri) =
        contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)

    private fun save(file: File, video: Boolean = false): Uri {
        val uri = if (video) newMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "MP4", "video/mp4")
        else newMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "JPG", "image/jpeg")
        checkNotNull(contentResolver.openOutputStream(uri)).use { o -> file.inputStream().use { it.copyTo(o) } }
        publish(uri)
        return uri
    }

    // ---- Video: record the clean camera stream, then develop it with the recipe ------------------------

    @SuppressLint("MissingPermission") // checked right there
    private fun startVideo() {
        val vc = videoCapture ?: return
        val id = newId()
        val file = original(id, "mp4")
        val rec = recipe
        val pending = vc.output.prepareRecording(this, FileOutputOptions.Builder(file).build())
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) pending.withAudioEnabled()
        activeRec = pending.start(mainExecutor) { e ->
            if (e !is VideoRecordEvent.Finalize) return@start
            if (e.error !in KEPT || file.length() == 0L) {
                Log.w(TAG, "video not saved: error ${e.error}", e.cause)
                file.delete()
                toast(if (e.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) "Video too short, not saved" else "Video failed")
                return@start
            }
            pendingMarker(id).writeText(rec.toJson().toString())
            developVideo(Uri.fromFile(file), rec, id, fallback = file)
        }
        recording = true
        glView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun stopVideo() {
        val r = activeRec ?: return
        activeRec = null
        recording = false
        glView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        r.stop()
    }

    /** Marks a recorded clip whose develop hasn't finished; holds the recipe. */
    private fun pendingMarker(id: String) = original(id, "pending")

    /** Clips whose develop was cut short (app killed mid-way) get developed now. */
    private fun resumePending() {
        File(filesDir, "originals").listFiles { f -> f.extension == "pending" }?.forEach { m ->
            val id = m.nameWithoutExtension
            val clip = original(id, "mp4")
            if (!clip.exists()) { m.delete(); return@forEach }
            developVideo(Uri.fromFile(clip), Recipe.fromExif(m.readText()) ?: recipe, id, fallback = clip)
        }
    }

    /**
     * Film-sim [src] into a new DCIM/24A video (3:2, HDR tone-mapped to SDR, recipe in the MP4 metadata).
     * If that fails, [fallback] (a clean recording) is saved as-is so no clip is lost. Main thread.
     */
    private fun developVideo(src: Uri, recipe: Recipe, id: String, fallback: File?) {
        val out = File(cacheDir, "dev_$id.mp4")
        val meta = mapOf(
            KEY_SOFTWARE to "24A ${recipe.name}", KEY_DESCRIPTION to "${recipe.name}: ${recipe.describe()}",
            KEY_RECIPE to recipe.toJson().toString(), KEY_ID to id,
        ).map { (k, v) -> MdtaMetadataEntry(k, v.toByteArray(), MdtaMetadataEntry.TYPE_INDICATOR_STRING) }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(src))
            .setEffects(Effects(emptyList(), listOf<Effect>(LookEffect(recipe.look(sims[recipe.sim])))))
            .build()
        val composition = Composition.Builder(EditedMediaItemSequence(item))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL) // the LUTs are SDR
            .build()
        fun finish(file: File?, msg: String) = worker.execute {
            val uri = file?.let {
                runCatching { save(it, video = true) }.onFailure { e -> Log.e(TAG, "video save failed", e) }.getOrNull()
            }
            out.delete()
            pendingMarker(id).delete()
            showLast(uri)
            runOnUiThread { developing--; toast(if (file != null && uri == null) "Video save failed" else msg) }
        }
        developing++
        Transformer.Builder(this)
            .setMuxerFactory(InAppMp4Muxer.Factory { it.addAll(meta) })
            .addListener(object : Transformer.Listener {
                override fun onCompleted(c: Composition, r: ExportResult) = finish(out, "Video saved with ${recipe.name}")

                override fun onError(c: Composition, r: ExportResult, e: ExportException) {
                    Log.e(TAG, "video develop failed", e)
                    finish(fallback, if (fallback != null) "Film sim failed: saved the original" else "Couldn't develop that video")
                }
            })
            .build()
            .start(composition, out.path)
    }

    /** 24A's metadata from an MP4 (key -> value), or empty. Blocking. */
    private fun videoMeta(uri: Uri): Map<String, String> = runCatching {
        MetadataRetriever.Builder(this, MediaItem.fromUri(uri)).build().use { r ->
            val groups = r.retrieveTrackGroups().get()
            buildMap {
                for (g in 0 until groups.length) {
                    val m = groups[g].getFormat(0).metadata ?: continue
                    for (i in 0 until m.length()) (m[i] as? MdtaMetadataEntry)?.let { put(it.key, String(it.value)) }
                }
            }
        }
    }.onFailure { Log.w(TAG, "no metadata from $uri", it) }.getOrDefault(emptyMap())

    /** Save the recipe a photo or video was made with (from its metadata) as a new recipe. */
    private fun importRecipe(uri: Uri) = worker.execute {
        val json = if (isVideo(uri)) videoMeta(uri).let { it[KEY_RECIPE] ?: it[KEY_RECIPE_X100] } else runCatching {
            contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttribute(ExifInterface.TAG_USER_COMMENT) }
        }.getOrNull()
        val r = Recipe.fromExif(json)
        runOnUiThread {
            if (r == null) return@runOnUiThread toast("That has no 24A recipe in it")
            if (editing != null) { // in the editor it's for this photo only
                editRec = r
                renderEdit()
                return@runOnUiThread toast("Using ${r.name} from that shot")
            }
            val copy = r.copy(id = System.currentTimeMillis())
            recipes = recipes + copy
            selectRecipe(copy)
            toast("Saved ${copy.name}")
        }
    }

    /** The photo itself, up to [FULL_PX] on the long side, for the roll viewer. Blocking. */
    private fun fullImage(uri: Uri): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
        val long = max(info.size.width, info.size.height)
        if (long > FULL_PX) {
            val k = FULL_PX.toFloat() / long
            d.setTargetSize((info.size.width * k).roundToInt(), (info.size.height * k).roundToInt())
        }
    }

    private fun openShot(uri: Uri) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { toast("No gallery app found") }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---- UI ---------------------------------------------------------------------------------

    @Composable
    private fun Ui() = AppTheme {
        BackHandler(editing != null && !qOpen) { closeEdit() }
        BackHandler(roll != null) { if (viewing != null) viewing = null else roll = null }
        BackHandler(qOpen) { qOpen = false }
        BackHandler(reordering) { reordering = false }
        Box(Modifier.fillMaxSize().background(Ink.Body).systemBarsPadding()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    if (video) Spacer(Modifier.size(48.dp)) // extension modes are photo-only
                    else Control(MODE_NAMES.getValue(mode), selected = mode != ExtensionMode.NONE) {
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
                    Control("Edit") { if (!recording) pickEdit.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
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
                // In the editor, Q tweaks the photo's own recipe; saved recipes and the camera are left alone.
                val inEditor = editing != null
                val r = if (inEditor) editRec ?: recipe else recipe
                QPanel(
                    r, settings(sims.keys.sorted().ifEmpty { listOf(r.sim) }), qSetting, { qSetting = it },
                    if (inEditor) { it -> editRec = it; renderEdit() } else ::editRecipe,
                    note = if (inEditor) "Changes here are for this shot only" else null,
                    onRename = if (inEditor) null else { { naming = r } },
                    onDuplicate = if (inEditor) ::saveEditRecipe else ::duplicateRecipe,
                    onImport = { pickShot.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                    onDelete = if (inEditor || recipes.size < 2) null else { { deleting = true } },
                    onReorder = { reordering = true }, onDone = { qOpen = false },
                )
            }

            AnimatedVisibility(reordering, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClickLabel = "Close") { reordering = false })
            }
            AnimatedVisibility(
                reordering, Modifier.align(Alignment.TopEnd),
                enter = slideInHorizontally(tween(300, easing = ENTER)) { it },
                exit = slideOutHorizontally(tween(200, easing = EXIT)) { it },
            ) {
                ReorderPanel(recipes, recipeId, ::moveRecipe, { reordering = false }, Modifier.fillMaxWidth(0.85f))
            }
        }

        naming?.let { r ->
            var text by remember(r.id) { mutableStateOf(r.name) }
            AlertDialog(
                onDismissRequest = { naming = null },
                title = { Text("Recipe name") },
                text = { OutlinedTextField(text, { text = it }, singleLine = true) },
                confirmButton = {
                    TextButton({ renameRecipe(r, text.trim().ifEmpty { r.name }); naming = null }) { Text("Save") }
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

    /**
     * An earlier shot with its own recipe on it: the one it was made with, until you pick another from the strip or
     * tweak it with Q. None of that changes what the camera shoots with. Saves a new copy.
     */
    @Composable
    private fun PhotoEditor(e: Edit) = Column(Modifier.fillMaxSize().background(Ink.Body)) {
        val r = editRec ?: recipe
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
            editPreview?.let { bmp ->
                Box(Modifier.aspectRatio(bmp.width.toFloat() / bmp.height)) {
                    Image(bmp.asImageBitmap(), "Photo with ${r.name}", Modifier.fillMaxSize())
                    Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                        Text(r.name, style = Type.overlay)
                        Text(r.sim, style = Type.overlaySmall)
                    }
                }
            } ?: Text("Developing…", style = Type.label)
        }
        if (e.stacked) Text(
            if (e.video) "This video has no clean original, so the recipe goes on top of its old look."
            else "This photo was taken before the app kept originals, so the recipe goes on top of its old look.",
            style = Type.label, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        RecipeStrip(recipes, r.id, onSelect = { editRec = it; renderEdit() })
        Row(
            Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 20.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Control("Cancel", onClick = ::closeEdit)
            Control("Save copy", color = Ink.Brass, onClick = ::saveEdit)
            QButton()
        }
    }

    /** Everything shot with 24A, newest first, as a grid. Tap one to see it full size. */
    @Composable
    private fun Roll(shots: List<Shot>) {
        val at = viewing
        if (at != null) RollViewer(shots, at.coerceIn(shots.indices))
        else Column(Modifier.fillMaxSize().background(Ink.Body)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(if (shots.size == 1) "1 shot" else "${shots.size} shots", style = Type.label, modifier = Modifier.padding(start = 12.dp))
                Control("Close") { roll = null }
            }
            LazyVerticalGrid(
                GridCells.Fixed(3), Modifier.weight(1f), rememberLazyGridState(initialFirstVisibleItemIndex = lastViewed),
                horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(shots, key = { _, s -> s.uri }) { i, s -> RollCell(s) { viewing = i } }
            }
        }
    }

    @Composable
    private fun RollCell(s: Shot, onOpen: () -> Unit) {
        val thumb by produceState<Bitmap?>(null, s.uri) {
            value = withContext(Dispatchers.IO) { runCatching { contentResolver.loadThumbnail(s.uri, Size(360, 360), null) }.getOrNull() }
        }
        Box(Modifier.aspectRatio(1f).background(Ink.Raised).clickable(role = Role.Button, onClickLabel = "View", onClick = onOpen)) {
            thumb?.let { Image(it.asImageBitmap(), if (s.video) "Video" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (s.video) Text("▶", style = Type.overlaySmall, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
        }
    }

    /** One shot full size; swipe for the next, pinch or double-tap to zoom. */
    @Composable
    private fun RollViewer(shots: List<Shot>, start: Int) = Column(Modifier.fillMaxSize().background(Ink.Body)) {
        val pager = rememberPagerState(start) { shots.size }
        LaunchedEffect(pager.currentPage) { lastViewed = pager.currentPage }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), key = { shots[it].uri }, beyondViewportPageCount = 1) { RollPage(shots[it]) }
        val s = shots[pager.currentPage.coerceIn(shots.indices)]
        Row(
            Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 8.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Control("Grid") { viewing = null }
            Text("${pager.currentPage + 1} / ${shots.size}", style = Type.label)
            Control(if (s.video) "Play" else "Gallery") { openShot(s.uri) }
            Control("Edit", color = Ink.Brass) { roll = null; viewing = null; worker.execute { loadEdit(s.uri) } }
            Control("Share") { share(s) }
        }
    }

    @Composable
    private fun RollPage(s: Shot) {
        val page by produceState<Pair<Bitmap, String?>?>(null, s.uri) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    if (s.video) contentResolver.loadThumbnail(s.uri, Size(1600, 1600), null) to (videoMeta(s.uri)[KEY_SOFTWARE]?.removePrefix("24A ") ?: "Video")
                    else fullImage(s.uri) to recipeOf(s.uri)
                }.onFailure { Log.w(TAG, "could not load ${s.uri}", it) }.getOrNull()
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            page?.let { (bmp, label) ->
                if (s.video) {
                    Image(bmp.asImageBitmap(), label, Modifier.fillMaxSize())
                    Text("▶", style = Type.overlay, modifier = Modifier.align(Alignment.Center))
                } else Zoomable(Modifier.fillMaxSize()) { Image(bmp.asImageBitmap(), label, Modifier.fillMaxSize()) }
                label?.let { Text(it, style = Type.overlay, modifier = Modifier.align(Alignment.BottomStart).padding(16.dp)) }
            } ?: Text("Loading…", style = Type.label)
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
