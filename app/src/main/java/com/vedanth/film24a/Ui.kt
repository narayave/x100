package com.vedanth.film24a

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt

// ---- Tokens: a rangefinder top plate. Black body, engraved warm-white markings, silver secondary, one brass accent. ----

object Ink {
    val Body = Color(0xFF000000)
    val Engraving = Color(0xFFECE9E2)
    val Silver = Color(0xFF9A968E)
    val Plate = Color(0xFF1A1917)     // Q menu surface
    val Raised = Color(0xFF262421)    // selected tile
    val Hairline = Color(0xFF3A3834)
    val Brass = Color(0xFFD4AE63)
    val Record = Color(0xFFD5432F)    // video only
}

val Barlow = FontFamily(Font(R.font.barlow_regular, FontWeight.Normal), Font(R.font.barlow_medium, FontWeight.Medium))

object Type {
    private val base = TextStyle(fontFamily = Barlow, color = Ink.Engraving, fontFeatureSettings = "tnum")
    val label = base.copy(fontSize = 13.sp, lineHeight = 16.sp, color = Ink.Silver)
    val value = base.copy(fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val control = base.copy(fontSize = 16.sp, lineHeight = 20.sp)
    val title = base.copy(fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
    private val legible = Shadow(Color(0x99000000), Offset(0f, 1f), 8f) // over bright viewfinder scenes
    val overlay = value.copy(shadow = legible)
    val overlaySmall = label.copy(color = Ink.Engraving.copy(alpha = 0.8f), shadow = legible)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Ink.Brass, onPrimary = Ink.Body, background = Ink.Body, onBackground = Ink.Engraving,
        surface = Ink.Plate, onSurface = Ink.Engraving, surfaceContainerHigh = Ink.Plate,
        onSurfaceVariant = Ink.Silver, outline = Ink.Hairline,
    ),
    typography = Typography().run {
        copy(
            bodyLarge = bodyLarge.copy(fontFamily = Barlow), bodyMedium = bodyMedium.copy(fontFamily = Barlow),
            titleLarge = titleLarge.copy(fontFamily = Barlow), headlineSmall = headlineSmall.copy(fontFamily = Barlow),
            labelLarge = labelLarge.copy(fontFamily = Barlow, fontSize = 16.sp),
        )
    },
    content = content,
)

/** A tappable word. Min 48dp touch target. */
@Composable
fun Control(text: String, selected: Boolean = false, color: Color? = null, onClick: () -> Unit) = Text(
    text,
    style = Type.control.copy(color = color ?: if (selected) Ink.Engraving else Ink.Silver),
    modifier = Modifier
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(role = Role.Button, onClick = onClick)
        .wrapContentSize()
        .padding(horizontal = 12.dp),
)

private fun tick(view: android.view.View) = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

/**
 * Engraved dial: a ruler of [count] detents you drag or tap, clicking (haptically) at each one.
 * [label] returns the marking for a detent, or null for a minor tick.
 */
@Composable
fun Dial(
    count: Int, index: Int, onChange: (Int) -> Unit, label: (Int) -> String?,
    modifier: Modifier = Modifier, step: Dp = 28.dp, description: String = "",
) {
    val view = LocalView.current
    val measurer = rememberTextMeasurer()
    val stepPx = with(LocalDensity.current) { step.toPx() }
    var drag by remember { mutableFloatStateOf(0f) } // leftover drag within one detent, px
    val current by rememberUpdatedState(index)
    val change by rememberUpdatedState(onChange)
    fun go(i: Int) {
        val next = i.coerceIn(0, count - 1)
        if (next != current) { change(next); tick(view) }
    }
    Canvas(
        modifier.fillMaxWidth().height(56.dp)
            .semantics { contentDescription = description + " " + (label(index) ?: "") }
            .pointerInput(count, stepPx) {
                detectHorizontalDragGestures(onDragEnd = { drag = 0f }, onDragCancel = { drag = 0f }) { _, dx ->
                    drag += dx
                    val steps = (-drag / stepPx).roundToInt()
                    if (steps != 0) {
                        drag += steps * stepPx
                        go(current + steps)
                    }
                }
            }
            .pointerInput(count, stepPx) {
                detectTapGestures { o -> go(current + ((o.x - size.width / 2f) / stepPx).roundToInt()) }
            },
    ) {
        val cx = size.width / 2f
        val half = size.width / 2f
        val major = 14.dp.toPx()
        val minor = 7.dp.toPx()
        val top = 8.dp.toPx()
        for (i in 0 until count) {
            val x = cx + (i - index) * stepPx + drag
            if (x < -stepPx || x > size.width + stepPx) continue
            val fade = (1f - (abs(x - cx) / half).let { it * it }).coerceIn(0f, 1f)
            val text = label(i)
            val c = if (i == index) Ink.Engraving else Ink.Silver
            drawLine(c.copy(alpha = fade), Offset(x, top), Offset(x, top + if (text != null) major else minor), 1.dp.toPx())
            if (text != null) {
                val t = measurer.measure(text, Type.label.copy(fontSize = 12.sp))
                drawText(t, color = c.copy(alpha = fade), topLeft = Offset(x - t.size.width / 2f, top + major + 4.dp.toPx()))
            }
        }
        // Index mark, like the line engraved next to a dial.
        drawLine(Ink.Brass, Offset(cx, 0f), Offset(cx, top + major), 2.dp.toPx())
    }
}

/** Fuji's WB shift grid: red along x, blue along y, -9..+9 each. */
@Composable
fun WbShiftPad(r: Int, b: Int, onChange: (Int, Int) -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val cur by rememberUpdatedState(r to b)
    val change by rememberUpdatedState(onChange)
    val measurer = rememberTextMeasurer()
    fun set(o: Offset, w: Float) {
        val nr = ((o.x / w - 0.5f) * 18f).roundToInt().coerceIn(-9, 9)
        val nb = ((0.5f - o.y / w) * 18f).roundToInt().coerceIn(-9, 9)
        if (nr to nb != cur) { change(nr, nb); tick(view) }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Canvas(
            Modifier.size(168.dp)
                .semantics { contentDescription = "White balance shift " + wbShiftLabel(r, b) }
                .pointerInput(Unit) { detectTapGestures { set(it, size.width.toFloat()) } }
                .pointerInput(Unit) { detectDragGestures { c, _ -> set(c.position, size.width.toFloat()) } },
        ) {
            val cell = size.width / 18f
            for (i in 0..18) for (j in 0..18) {
                val axis = i == 9 || j == 9
                drawCircle(if (axis) Ink.Silver else Ink.Silver.copy(alpha = 0.35f), if (axis) 2f else 1.5f, Offset(i * cell, j * cell))
            }
            drawCircle(Ink.Brass, 6.dp.toPx(), Offset((r + 9) * cell, (9 - b) * cell))
            val s = Type.label.copy(fontSize = 11.sp)
            drawText(measurer.measure("B+", s), Ink.Silver, Offset(9 * cell + 6.dp.toPx(), -2f))
            val rt = measurer.measure("R+", s)
            drawText(rt, Ink.Silver, Offset(size.width - rt.size.width, 9 * cell + 4.dp.toPx()))
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Red  " + signed(r.toFloat()), style = Type.value)
            Text("Blue  " + signed(b.toFloat()), style = Type.value)
            Control("Reset", color = Ink.Brass) { change(0, 0) }
        }
    }
}

/** A row of mutually exclusive choices, for settings with only a few values. */
@Composable
fun Choices(values: List<String>, index: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp).border(1.dp, Ink.Hairline)) {
        values.forEachIndexed { i, v ->
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .background(if (i == index) Ink.Raised else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onChange(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(v, style = Type.control.copy(fontSize = 14.sp, color = if (i == index) Ink.Brass else Ink.Silver), maxLines = 1)
            }
        }
    }
}

/** Fuji's Q menu: a grid of every setting in the recipe, and an editor for the selected one. */
@Composable
fun QPanel(
    recipe: Recipe, settings: List<Setting>, selected: Int, onSelect: (Int) -> Unit, onChange: (Recipe) -> Unit,
    note: String?, onRename: (() -> Unit)?, onDuplicate: () -> Unit, onImport: () -> Unit, onDelete: (() -> Unit)?,
    onReorder: () -> Unit, onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().background(Ink.Plate).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                recipe.name, style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).then(if (onRename != null) Modifier.clickable(onClickLabel = "Rename", onClick = onRename) else Modifier),
            )
            Control("Reorder", onClick = onReorder)
            Control("Done", color = Ink.Brass, onClick = onDone)
        }
        note?.let { Text(it, style = Type.label) }
        Spacer(Modifier.height(8.dp))
        // 4 x 3 grid with hairline rules between tiles.
        settings.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { s ->
                    val i = settings.indexOf(s)
                    val on = i == selected
                    Column(
                        Modifier.weight(1f).height(76.dp)
                            .background(if (on) Ink.Raised else Color.Transparent)
                            .drawBehind {
                                drawLine(Ink.Hairline, Offset(0f, size.height), Offset(size.width, size.height), 1f)
                                drawLine(Ink.Hairline, Offset(size.width, 0f), Offset(size.width, size.height), 1f)
                            }
                            .clickable(role = Role.Tab) { onSelect(i) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(s.label, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            s.values[s.get(recipe)], style = Type.value.copy(fontSize = 16.sp, lineHeight = 18.sp, color = if (on) Ink.Brass else Ink.Engraving),
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(16.dp))
        val s = settings[selected]
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
            Editor(s, recipe, onChange)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Start) {
            onRename?.let { Control("Rename", onClick = it) }
            Control("Save as new", onClick = onDuplicate)
            Control("From photo", onClick = onImport)
            onDelete?.let { Control("Delete", onClick = it) }
        }
    }
}

@Composable
private fun Editor(s: Setting, recipe: Recipe, onChange: (Recipe) -> Unit) {
    val i = s.get(recipe)
    when {
        s.label == WB_SHIFT -> WbShiftPad(recipe.wbR, recipe.wbB, { r, b -> onChange(recipe.copy(wbR = r, wbB = b)) })
        s.label == "White balance" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val kelvin = recipe.wb >= 2500
            Choices(listOf("Auto", "Daylight", "Shade", "Fluor.", "Incand.", "Kelvin"), if (kelvin) 5 else recipe.wb) {
                onChange(recipe.copy(wb = if (it == 5) 5500 else it))
            }
            if (kelvin) Dial(
                76, (recipe.wb - 2500) / 100, { onChange(recipe.copy(wb = 2500 + it * 100)) },
                { k -> if (k % 5 == 0) "${2500 + k * 100}K" else null }, step = 12.dp, description = "Kelvin",
            )
        }
        s.values.size <= 5 -> Choices(s.values.map { it.replace(", small", " S").replace(", large", " L") }, i) {
            onChange(s.set(recipe, it))
        }
        else -> Dial(
            s.values.size, i, { onChange(s.set(recipe, it)) },
            { k -> s.values[k].takeUnless { '.' in it } }, step = if (s.values.size > 11) 22.dp else 30.dp,
            description = s.label,
        )
    }
}

/** Saved recipes as a horizontally scrolling strip; the current one is centered and lit. */
@Composable
fun RecipeStrip(recipes: List<Recipe>, currentId: Long, onSelect: (Recipe) -> Unit, modifier: Modifier = Modifier) {
    val state = rememberLazyListState()
    val index = recipes.indexOfFirst { it.id == currentId } // -1: a recipe that isn't saved (the editor's, from a photo)
    LaunchedEffect(index, recipes.size) {
        if (index < 0) return@LaunchedEffect
        if (state.layoutInfo.visibleItemsInfo.none { it.index == index }) state.scrollToItem(index)
        val item = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return@LaunchedEffect
        val center = (state.layoutInfo.viewportStartOffset + state.layoutInfo.viewportEndOffset) / 2
        state.animateScrollBy((item.offset + item.size / 2 - center).toFloat())
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val pad = maxWidth / 2 - 40.dp
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = pad), verticalAlignment = Alignment.CenterVertically) {
            itemsIndexed(recipes, key = { _, r -> r.id }) { i, r ->
                val on = i == index
                Text(
                    r.name,
                    style = Type.control.copy(color = if (on) Ink.Engraving else Ink.Silver, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal),
                    maxLines = 1,
                    modifier = Modifier.height(48.dp).clickable(role = Role.Tab) { onSelect(r) }.wrapContentHeight().padding(horizontal = 14.dp),
                )
            }
        }
    }
}

/**
 * Pinch or double-tap to zoom, drag to look around while zoomed. At 1x one-finger swipes pass through, so it sits
 * inside a pager. The gestures live on the outer box and the transform on the inner one, so moving the picture
 * doesn't move the coordinates the gestures are measured in.
 */
@Composable
fun Zoomable(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    fun clamp(o: Offset, s: Float): Offset {
        val mx = box.width * (s - 1) / 2
        val my = box.height * (s - 1) / 2
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }
    Box(
        modifier.clipToBounds().onSizeChanged { box = it }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { p ->
                    if (scale > 1f) { scale = 1f; offset = Offset.Zero }
                    else { scale = 2.5f; offset = clamp((Offset(box.width / 2f, box.height / 2f) - p) * 1.5f, 2.5f) } // keeps p under the finger
                })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val e = awaitPointerEvent()
                        if (e.changes.size > 1 || scale > 1f) {
                            scale = (scale * e.calculateZoom()).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else clamp(offset + e.calculatePan(), scale)
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

private val ROW = 56.dp

/** Every recipe in strip order. Hold one, then drag it up or down; [onMove] fires at each slot it passes. */
@Composable
fun ReorderPanel(
    recipes: List<Recipe>, currentId: Long, onMove: (from: Int, to: Int) -> Unit, onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val rowPx = with(LocalDensity.current) { ROW.toPx() }
    val list by rememberUpdatedState(recipes)
    val move by rememberUpdatedState(onMove)
    var held by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableFloatStateOf(0f) } // how far the held row is from its slot, px
    Column(modifier.fillMaxHeight().background(Ink.Plate).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Recipe order", style = Type.title, modifier = Modifier.weight(1f))
            Control("Done", color = Ink.Brass, onClick = onDone)
        }
        Text("Hold a recipe, then drag it", style = Type.label, modifier = Modifier.padding(bottom = 8.dp))
        // The gesture lives on the list, not the rows: rows move under the finger while it drags.
        Column(
            Modifier.verticalScroll(rememberScrollState()).pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { p ->
                        held = list.getOrNull((p.y / rowPx).toInt())?.id
                        offset = 0f
                        if (held != null) tick(view)
                    },
                    onDragEnd = { held = null },
                    onDragCancel = { held = null },
                ) { change, d ->
                    val id = held ?: return@detectDragGesturesAfterLongPress
                    change.consume()
                    offset += d.y
                    val from = list.indexOfFirst { it.id == id }
                    val to = (from + (offset / rowPx).roundToInt()).coerceIn(0, list.lastIndex)
                    if (to != from) {
                        move(from, to)
                        offset -= (to - from) * rowPx
                        tick(view)
                    }
                }
            },
        ) {
            recipes.forEach { r ->
                key(r.id) {
                    val on = r.id == held
                    Row(
                        Modifier.fillMaxWidth().height(ROW).zIndex(if (on) 1f else 0f)
                            .graphicsLayer { translationY = if (on) offset else 0f }
                            .background(if (on) Ink.Raised else Ink.Plate)
                            .drawBehind { drawLine(Ink.Hairline, Offset(0f, size.height), Offset(size.width, size.height), 1f) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            r.name, style = Type.control.copy(color = if (r.id == currentId) Ink.Brass else Ink.Engraving),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text("≡", style = Type.value.copy(color = Ink.Silver))
                    }
                }
            }
        }
    }
}

/** Shutter release: dips under the finger like a real button. Red for video; a square stops recording. */
@Composable
fun Shutter(video: Boolean, recording: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val k by animateFloatAsState(if (pressed) 0.9f else 1f, label = "shutter")
    val inner by animateDpAsState(if (recording) 28.dp else 64.dp, label = "record")
    val label = if (recording) "Stop recording" else if (video) "Start recording" else "Take photo"
    Box(
        Modifier.size(76.dp).scale(k).border(2.dp, Ink.Engraving, CircleShape)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val shape = if (recording) RoundedCornerShape(4.dp) else CircleShape
        Box(Modifier.size(inner).background(if (video) Ink.Record else Ink.Engraving, shape))
    }
}
