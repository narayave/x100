package com.vedanth.film24a

import android.hardware.camera2.CaptureRequest
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

const val CC = "Classic Chrome"
const val CN = "Classic Neg" // must match the .cube file names in assets/luts
const val PORTRA = "Portra 400"

/** A Fuji-style recipe: film sim + in-camera settings, on Fuji's own scales. */
data class Recipe(
    val id: Long,
    val name: String,
    val sim: String,
    val wb: Int = 0,                   // index into WB_PRESETS, or a Kelvin value (>= 2500)
    val wbR: Int = 0, val wbB: Int = 0, // -9..+9
    val highlight: Float = 0f,         // -2..+4, half steps
    val shadow: Float = 0f,            // -2..+4, half steps
    val color: Int = 0,                // -4..+4
    val chrome: Int = 0,               // Color Chrome Effect: 0 off, 1 weak, 2 strong
    val chromeBlue: Int = 0,           // Color Chrome FX Blue
    val grain: Int = 0,                // 0 off, 1 weak, 2 strong
    val grainLarge: Boolean = false,
    val sharpness: Int = 0,            // -4..+4
    val clarity: Int = 0,              // -5..+5
    val strength: Int = 100,           // % of the film sim LUT (not a Fuji setting)
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("sim", sim).put("wb", wb).put("wbR", wbR).put("wbB", wbB)
        .put("highlight", highlight.toDouble()).put("shadow", shadow.toDouble()).put("color", color)
        .put("chrome", chrome).put("chromeBlue", chromeBlue).put("grain", grain).put("grainLarge", grainLarge)
        .put("sharpness", sharpness).put("clarity", clarity).put("strength", strength)

    companion object {
        fun fromJson(o: JSONObject) = Recipe(
            o.getLong("id"), o.getString("name"), o.getString("sim"), o.optInt("wb"), o.optInt("wbR"), o.optInt("wbB"),
            o.optDouble("highlight", 0.0).toFloat(), o.optDouble("shadow", 0.0).toFloat(), o.optInt("color"),
            o.optInt("chrome"), o.optInt("chromeBlue"), o.optInt("grain"), o.optBoolean("grainLarge"),
            o.optInt("sharpness"), o.optInt("clarity"), o.optInt("strength", 100),
        )

        /** Reads back what [toExif] wrote, or null if this isn't a 24A photo. */
        fun fromExif(s: String?): Recipe? = s?.trim('\u0000', ' ')?.let { runCatching { fromJson(JSONObject(it)) }.getOrNull() }

        fun listToJson(list: List<Recipe>) = JSONArray(list.map { it.toJson() }).toString()
        fun listFromJson(s: String): List<Recipe> = JSONArray(s).let { a -> List(a.length()) { fromJson(a.getJSONObject(it)) } }
    }
}

/** The whole recipe as JSON, for the photo's EXIF UserComment. EXIF strings are ASCII, so escape the rest. */
fun Recipe.toExif(): String = buildString {
    for (c in toJson().toString()) if (c.code < 128) append(c) else append("\\u%04x".format(c.code))
}

/** Human-readable settings, X Weekly style, for the photo's EXIF ImageDescription. */
fun Recipe.describe(): String =
    settings(listOf(sim)).joinToString("; ") { "${it.label}: ${it.values[it.get(this)]}" }.replace('−', '-').replace("  ", " ")

private const val DAYLIGHT = 1

/** Starting recipes, from fujixweekly.com (X-Trans V versions). DR and noise reduction have no equivalent here. */
val PRESETS = listOf(
    Recipe(1, "Kodachrome 64", CC, DAYLIGHT, 2, -5, 0f, 0.5f, 2, 2, 0, 1, false, 1, 3),
    Recipe(2, "Kodak Portra 400 v2", CC, 5200, 1, -6, 0f, -2f, 2, 2, 0, 2, false, -2, -2),
    Recipe(3, "Kodak Gold 200", CC, DAYLIGHT, 4, -5, -1.5f, 0.5f, 3, 1, 0, 2, false, -2, -2),
    Recipe(4, "Reggie's Portra", CC, 0, 2, -4, -1f, -1f, 2, 2, 0, 1, false, -2, 0),
    Recipe(5, "Pacific Blues", CN, 5800, 1, -3, -2f, 3f, 4, 2, 1, 2, true, -2, -3),
    Recipe(6, "Superia Xtra 400", CN, 0, 3, -5, 0f, -1f, 4, 0, 1, 2, false, -1, -2),
    Recipe(7, "Fujicolor Superia 1600", CN, DAYLIGHT, 3, 1, 0f, 2f, -3, 2, 1, 2, true, -1, -4),
    Recipe(8, "Reggie's Superia", CN, 0, 1, -3, -2f, -1f, 1, 2, 2, 2, true, -2, 0),
    Recipe(9, "Portra 400", PORTRA, grain = 1), // the film itself, no Fuji recipe on top
)

// ---- Settings: every setting is an ordered list of values, so one dial edits any of them ----------------

class Setting(val label: String, val values: List<String>, val get: (Recipe) -> Int, val set: (Recipe, Int) -> Recipe)

const val WB_SHIFT = "WB shift"
private val WB_PRESETS = listOf("Auto", "Daylight", "Shade", "Fluorescent", "Incandescent")
private val KELVINS = (2500..10000 step 100).toList()
private val FX = listOf("Off", "Weak", "Strong")
private val GRAINS = listOf("Off", "Weak, small", "Weak, large", "Strong, small", "Strong, large")

fun signed(v: Float): String = when {
    v == 0f -> "0"
    v % 1f == 0f -> String.format(Locale.ROOT, "%+d", v.toInt())
    else -> String.format(Locale.ROOT, "%+.1f", v)
}.replace('-', '−')

fun wbShiftLabel(r: Int, b: Int) = "R${signed(r.toFloat())}  B${signed(b.toFloat())}"

private fun ints(label: String, lo: Int, hi: Int, get: (Recipe) -> Int, set: (Recipe, Int) -> Recipe) =
    Setting(label, (lo..hi).map { signed(it.toFloat()) }, { get(it) - lo }, { r, i -> set(r, i + lo) })

private fun tone(label: String, get: (Recipe) -> Float, set: (Recipe, Float) -> Recipe) =
    Setting(label, (-4..8).map { signed(it / 2f) }, { (get(it) * 2).roundToInt() + 4 }, { r, i -> set(r, (i - 4) / 2f) })

fun settings(sims: List<String>) = listOf(
    Setting("Film sim", sims, { sims.indexOf(it.sim).coerceAtLeast(0) }, { r, i -> r.copy(sim = sims[i]) }),
    Setting(
        "White balance", WB_PRESETS + KELVINS.map { "${it}K" },
        { if (it.wb < WB_PRESETS.size) it.wb else WB_PRESETS.size + KELVINS.indexOf(it.wb).coerceAtLeast(0) },
        { r, i -> r.copy(wb = if (i < WB_PRESETS.size) i else KELVINS[i - WB_PRESETS.size]) },
    ),
    // 19x19 grid, index = (r+9)*19 + (b+9); the UI edits it with a 2D pad.
    Setting(
        WB_SHIFT, (-9..9).flatMap { r -> (-9..9).map { b -> wbShiftLabel(r, b) } },
        { (it.wbR + 9) * 19 + it.wbB + 9 }, { r, i -> r.copy(wbR = i / 19 - 9, wbB = i % 19 - 9) },
    ),
    tone("Highlight", { it.highlight }) { r, v -> r.copy(highlight = v) },
    tone("Shadow", { it.shadow }) { r, v -> r.copy(shadow = v) },
    ints("Color", -4, 4, { it.color }) { r, v -> r.copy(color = v) },
    Setting("Color chrome", FX, { it.chrome }, { r, i -> r.copy(chrome = i) }),
    Setting("FX blue", FX, { it.chromeBlue }, { r, i -> r.copy(chromeBlue = i) }),
    Setting(
        "Grain", GRAINS,
        { if (it.grain == 0) 0 else (it.grain - 1) * 2 + (if (it.grainLarge) 1 else 0) + 1 },
        { r, i -> if (i == 0) r.copy(grain = 0) else r.copy(grain = (i - 1) / 2 + 1, grainLarge = (i - 1) % 2 == 1) },
    ),
    ints("Sharpness", -4, 4, { it.sharpness }) { r, v -> r.copy(sharpness = v) },
    ints("Clarity", -5, 5, { it.clarity }) { r, v -> r.copy(clarity = v) },
    Setting("Sim strength", (0..10).map { "${it * 10}%" }, { it.strength / 10 }, { r, i -> r.copy(strength = i * 10) }),
)

// ---- Recipe -> shader amounts -------------------------------------------------------------------------

// Calibration knobs. Fuji publishes no formulas, so these map Fuji's steps to shader amounts by eye.
// Tune them against in-camera RAW conversions from a real Fuji, one setting at a time.
private const val WB_SHIFT_STEP = 0.025f // channel gain per WB shift step
private const val DAYLIGHT_K = 5500f    // what the camera's DAYLIGHT preset is assumed to be
private const val TONE_STEP = 0.03f     // peak tone-curve offset per highlight/shadow step
private const val COLOR_STEP = 0.08f    // saturation per Color step
private val CHROME = floatArrayOf(0f, 0.08f, 0.16f)
private const val SHARP_STEP = 0.2f
private const val CLARITY_STEP = 0.07f
private val GRAIN_AMOUNT = floatArrayOf(0f, 0.10f, 0.18f)

/** Everything the look shader needs, precomputed from a recipe. */
class Look(
    val lut: CubeLut?, val strength: Float, val wb: FloatArray, val highlight: Float, val shadow: Float,
    val saturation: Float, val chrome: Float, val chromeBlue: Float, val sharpness: Float, val clarity: Float,
    val grain: Float, val grainSize: Float,
) {
    companion object {
        val NONE = Look(null, 0f, floatArrayOf(1f, 1f, 1f), 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f)
    }
}

fun Recipe.look(lut: CubeLut?): Look {
    // Kelvin: the camera shoots with its daylight preset and we re-balance from there.
    val k = if (wb >= KELVINS.first()) blackbody(DAYLIGHT_K).zip(blackbody(wb.toFloat())) { d, t -> d / t } else listOf(1f, 1f, 1f)
    val g = floatArrayOf(k[0] / k[1] * (1 + WB_SHIFT_STEP * wbR), 1f, k[2] / k[1] * (1 + WB_SHIFT_STEP * wbB))
    val luma = 0.299f * g[0] + 0.587f * g[1] + 0.114f * g[2] // keep brightness steady
    return Look(
        lut, strength / 100f, FloatArray(3) { g[it] / luma }, highlight * TONE_STEP, shadow * TONE_STEP,
        1f + color * COLOR_STEP, CHROME[chrome], CHROME[chromeBlue], sharpness * SHARP_STEP, clarity * CLARITY_STEP,
        GRAIN_AMOUNT[grain], if (grainLarge) 2f else 1f,
    )
}

/** What the camera's own white balance should be set to before the shader takes over. */
fun Recipe.awbMode(): Int = when (wb) {
    0 -> CaptureRequest.CONTROL_AWB_MODE_AUTO
    2 -> CaptureRequest.CONTROL_AWB_MODE_SHADE
    3 -> CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
    4 -> CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
    else -> CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT // daylight and every Kelvin value
}

/** Approximate sRGB colour of a blackbody at [kelvin] (Tanner Helland's fit), 0..1. */
fun blackbody(kelvin: Float): List<Float> {
    val t = kelvin / 100f
    val r = if (t <= 66) 255f else 329.6987f * (t - 60).pow(-0.1332048f)
    val g = if (t <= 66) 99.4708f * ln(t) - 161.1196f else 288.1222f * (t - 60).pow(-0.0755148f)
    val b = if (t >= 66) 255f else if (t <= 19) 0f else 138.5177f * ln(t - 10) - 305.0448f
    return listOf(r, g, b).map { (it / 255f).coerceIn(0.01f, 1f) }
}

/** The 3:2 (long:short) center crop of a [w]x[h] frame, same orientation, even sizes so video encoders take it. */
fun crop32(w: Int, h: Int): Pair<Int, Int> {
    val long = min(max(w, h), min(w, h) * 3 / 2) and 1.inv()
    val short = min(min(w, h), max(w, h) * 2 / 3) and 1.inv()
    return if (w >= h) long to short else short to long
}
