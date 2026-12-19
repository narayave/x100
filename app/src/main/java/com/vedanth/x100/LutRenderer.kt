package com.vedanth.x100

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

// One shader "look" used for both the viewfinder and the saved photo, so what you see is what you get.

private const val VERT = """#version 300 es
in vec2 aPos;
in vec2 aTex;
uniform mat4 uTexMatrix;
out vec2 vTex;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vTex = (uTexMatrix * vec4(aTex, 0.0, 1.0)).xy;
}"""

private const val FRAG_COPY_OES = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES uTex;
in vec2 vTex;
out vec4 outColor;
void main() { outColor = texture(uTex, vTex); }"""

// Recipe pipeline, in Fuji's order as far as we can tell:
// sharpness/clarity -> WB -> film sim LUT -> highlight/shadow -> color -> color chrome -> grain.
private const val FRAG_LOOK = """#version 300 es
precision highp float;
uniform sampler2D uTex;          // needs mipmaps when clarity is on
uniform mediump sampler3D uLut;
uniform vec2 uTexel;             // one source pixel, in texture coords
uniform vec3 uWb;
uniform float uLutSize, uStrength, uHighlight, uShadow, uSaturation, uChrome, uChromeBlue;
uniform float uSharpness, uClarity, uClarityLod, uGrain, uGrainScale, uSeed;
in vec2 vTex;
out vec4 outColor;

float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
float hash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
float noise(vec2 p) { // smooth value noise: grain clumps instead of square pixels
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}

void main() {
    vec3 c = texture(uTex, vTex).rgb;
    if (uSharpness != 0.0) { // unsharp mask against the 4 neighbours; negative softens
        vec3 n = texture(uTex, vTex + vec2(uTexel.x, 0.0)).rgb + texture(uTex, vTex - vec2(uTexel.x, 0.0)).rgb
               + texture(uTex, vTex + vec2(0.0, uTexel.y)).rgb + texture(uTex, vTex - vec2(0.0, uTexel.y)).rgb;
        c += (c - 0.25 * n) * uSharpness;
    }
    if (uClarity != 0.0) { // local contrast against a wide blur from the mip chain, mostly in the midtones
        vec2 d = uTexel * exp2(uClarityLod) * 0.75;
        vec3 b = 0.25 * (textureLod(uTex, vTex + d, uClarityLod).rgb + textureLod(uTex, vTex - d, uClarityLod).rgb
               + textureLod(uTex, vTex + vec2(d.x, -d.y), uClarityLod).rgb + textureLod(uTex, vTex + vec2(-d.x, d.y), uClarityLod).rgb);
        c += (c - b) * uClarity * (1.0 - abs(2.0 * luma(c) - 1.0));
    }
    c = clamp(c * uWb, 0.0, 1.0);
    if (uStrength > 0.0) {
        vec3 g = texture(uLut, c * ((uLutSize - 1.0) / uLutSize) + 0.5 / uLutSize).rgb;
        c = mix(c, g, uStrength);
    }
    // Highlight / shadow: bumps peaking near 0.83 and 0.17, zero at black, mid-grey and white, always monotonic.
    vec3 h = max(c - 0.5, 0.0);
    vec3 s = max(0.5 - c, 0.0);
    c += 54.0 * (uHighlight * h * h * (0.5 - h) - uShadow * s * s * (0.5 - s));
    c = mix(vec3(luma(c)), c, uSaturation);
    // Color Chrome Effect deepens strongly saturated colours; FX Blue does the same for blues only.
    float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    float blue = smoothstep(0.0, 0.25, c.b - max(c.r, c.g));
    c *= 1.0 - smoothstep(0.2, 0.8, sat) * (uChrome + uChromeBlue * blue);
    float n = noise(gl_FragCoord.xy / uGrainScale + uSeed) - 0.5;
    c += n * uGrain * (1.0 - abs(2.0 * luma(c) - 1.0));
    outColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}"""

private val QUAD = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
private val CORNERS = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
private val MIRRORED = floatArrayOf(1f, 0f, 0f, 0f, 1f, 1f, 0f, 1f)
private val IDENTITY = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

private fun floatBuffer(a: FloatArray): FloatBuffer =
    ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(a).also { it.position(0) }

private fun compile(type: Int, src: String): Int {
    val s = glCreateShader(type)
    glShaderSource(s, src)
    glCompileShader(s)
    val ok = IntArray(1)
    glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
    check(ok[0] != 0) { "shader compile failed: " + glGetShaderInfoLog(s) }
    return s
}

private fun newTexture(target: Int, minFilter: Int = GL_LINEAR): Int {
    val id = IntArray(1)
    glGenTextures(1, id, 0)
    glBindTexture(target, id[0])
    glTexParameteri(target, GL_TEXTURE_MIN_FILTER, minFilter)
    glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
    glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
    glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
    if (target == GL_TEXTURE_3D) glTexParameteri(target, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE)
    return id[0]
}

private fun uploadLut(lut: CubeLut): Int {
    val id = newTexture(GL_TEXTURE_3D)
    val n = lut.size
    glTexImage3D(GL_TEXTURE_3D, 0, GL_RGB16F, n, n, n, 0, GL_RGB, GL_FLOAT, floatBuffer(lut.data))
    return id
}

private class Program(fragment: String) {
    private val id = glCreateProgram().also {
        glAttachShader(it, compile(GL_VERTEX_SHADER, VERT))
        glAttachShader(it, compile(GL_FRAGMENT_SHADER, fragment))
        glLinkProgram(it)
        val ok = IntArray(1)
        glGetProgramiv(it, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "program link failed: " + glGetProgramInfoLog(it) }
    }
    private val aPos = glGetAttribLocation(id, "aPos")
    private val aTex = glGetAttribLocation(id, "aTex")
    private val texCoords = floatBuffer(FloatArray(8))

    fun u(name: String) = glGetUniformLocation(id, name)
    fun f(name: String, v: Float) = glUniform1f(u(name), v)

    fun draw(target: Int, tex: Int, texMatrix: FloatArray, coords: FloatArray, uniforms: Program.() -> Unit = {}) {
        glUseProgram(id)
        glActiveTexture(GL_TEXTURE0); glBindTexture(target, tex); glUniform1i(u("uTex"), 0)
        glUniformMatrix4fv(u("uTexMatrix"), 1, false, texMatrix, 0)
        uniforms()
        texCoords.put(coords).position(0)
        glEnableVertexAttribArray(aPos)
        glVertexAttribPointer(aPos, 2, GL_FLOAT, false, 0, QUAD)
        glEnableVertexAttribArray(aTex)
        glVertexAttribPointer(aTex, 2, GL_FLOAT, false, 0, texCoords)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Look uniforms for a [w]x[h] source. Sizes scale with the short side so preview and photo match. */
    fun setLook(look: Look, lutTex: Int, w: Int, h: Int, seed: Float) {
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_3D, lutTex); glUniform1i(u("uLut"), 1)
        val short = min(w, h).toFloat()
        f("uLutSize", (look.lut?.size ?: 2).toFloat())
        f("uStrength", if (lutTex == 0) 0f else look.strength)
        glUniform3fv(u("uWb"), 1, look.wb, 0)
        glUniform2f(u("uTexel"), 1f / w, 1f / h)
        f("uHighlight", look.highlight); f("uShadow", look.shadow); f("uSaturation", look.saturation)
        f("uChrome", look.chrome); f("uChromeBlue", look.chromeBlue)
        f("uSharpness", look.sharpness); f("uClarity", look.clarity)
        f("uClarityLod", max(0f, log2(short / CLARITY_DIV)))
        f("uGrain", look.grain); f("uGrainScale", short / GRAIN_DIV * look.grainSize); f("uSeed", seed)
    }
}

// Calibration knobs: clarity blur radius and grain size, as fractions of the short side.
private const val CLARITY_DIV = 60f
private const val GRAIN_DIV = 900f

/**
 * Live viewfinder: camera frame (OES) -> view-sized mipmapped texture, center-cropped and upright ->
 * look shader -> screen. The second pass is the same shader the stills use.
 */
class PreviewRenderer(
    private val view: GLSurfaceView,
    private val onNewContext: () -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var look: Look = Look.NONE
    @Volatile private var rotation = 0
    @Volatile private var cameraTransform = false
    @Volatile private var mirror = false // CameraX: the screen should show a mirror image (selfie camera)
    private val pending = AtomicReference<SurfaceRequest?>()
    private val main = Handler(Looper.getMainLooper())

    // GL-thread state only.
    private var copy: Program? = null
    private var program: Program? = null
    private var generation = 0
    private val lutTex = HashMap<CubeLut, Int>()
    private var st: SurfaceTexture? = null
    private var oesTex = 0
    private var bufW = 1
    private var bufH = 1
    private var viewW = 1
    private var viewH = 1
    private var fbo = 0
    private var fboTex = 0
    private val stMatrix = FloatArray(16)
    private var frame = 0
    private var rec: android.opengl.EGLSurface? = null // video encoder input, drawn after the screen
    private var recDisplay = EGL14.EGL_NO_DISPLAY
    private var recW = 0
    private var recH = 0

    val surfaceProvider = Preview.SurfaceProvider { req ->
        req.setTransformationInfoListener({ it.run() }) { info ->
            rotation = info.rotationDegrees
            cameraTransform = info.hasCameraTransform()
            mirror = info.isMirroring
            view.requestRender()
        }
        pending.getAndSet(req)?.willNotProvideSurface()
        view.requestRender()
    }

    /**
     * Also draw every frame into [surface] (a video encoder's input) at [w]x[h]. Needs the recordable
     * EGL config from [recordableConfig].
     */
    fun startRecording(surface: Surface, w: Int, h: Int) = view.queueEvent {
        val d = EGL14.eglGetCurrentDisplay()
        val ctx = EGL14.eglGetCurrentContext()
        val id = IntArray(1)
        EGL14.eglQueryContext(d, ctx, EGL14.EGL_CONFIG_ID, id, 0)
        val cfg = arrayOfNulls<android.opengl.EGLConfig>(1)
        EGL14.eglChooseConfig(d, intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE), 0, cfg, 0, 1, IntArray(1), 0)
        val s = EGL14.eglCreateWindowSurface(d, cfg[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (s == null || s == EGL14.EGL_NO_SURFACE) {
            android.util.Log.e("x100", "encoder surface failed: EGL error ${EGL14.eglGetError()}")
            return@queueEvent
        }
        rec = s
        recDisplay = d
        recW = w
        recH = h
    }

    /** Stop feeding the encoder, then run [done] on the main thread (safe to stop the recorder there). */
    fun stopRecording(done: () -> Unit) = view.queueEvent {
        rec?.let { EGL14.eglDestroySurface(recDisplay, it) }
        rec = null
        main.post(done)
    }

    /** Redraw now (e.g. a recipe setting changed while the camera is idle). */
    fun refresh() = view.requestRender()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // New GL context: everything from the old one is gone, including the camera's SurfaceTexture.
        generation++
        copy = Program(FRAG_COPY_OES)
        program = Program(FRAG_LOOK)
        lutTex.clear()
        st = null
        fbo = 0
        main.post(onNewContext) // rebind camera so it asks for a fresh surface
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width
        viewH = height
        if (fbo != 0) {
            glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            glDeleteTextures(1, intArrayOf(fboTex), 0)
        }
        fboTex = newTexture(GL_TEXTURE_2D, GL_LINEAR_MIPMAP_LINEAR)
        glTexStorage2D(GL_TEXTURE_2D, 1 + log2(max(width, height).toFloat()).toInt(), GL_RGBA8, width, height)
        val id = IntArray(1)
        glGenFramebuffers(1, id, 0)
        fbo = id[0]
        glBindFramebuffer(GL_FRAMEBUFFER, fbo)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, fboTex, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    override fun onDrawFrame(gl: GL10?) {
        pending.getAndSet(null)?.let(::attach)
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        val tex = st ?: return
        tex.updateTexImage()
        tex.getTransformMatrix(stMatrix)

        glBindFramebuffer(GL_FRAMEBUFFER, fbo)
        glViewport(0, 0, viewW, viewH)
        copy!!.draw(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex, stMatrix, texCoords())
        val look = look
        if (look.clarity != 0f) {
            glBindTexture(GL_TEXTURE_2D, fboTex)
            glGenerateMipmap(GL_TEXTURE_2D)
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, viewW, viewH)
        val lt = look.lut?.let { lutTex.getOrPut(it) { uploadLut(it) } } ?: 0
        val seed = ((frame++ * 7919) % 997).toFloat()
        // Some camera drivers already mirror selfie frames. SurfaceTexture matrices carry a y-flip (det < 0), so an
        // extra x-flip shows up as det > 0. The screen ends up mirrored for selfies; the recording never is.
        val flipped = stMatrix[0] * stMatrix[5] - stMatrix[4] * stMatrix[1] > 0
        program!!.draw(GL_TEXTURE_2D, fboTex, IDENTITY, if (mirror != flipped) MIRRORED else CORNERS) {
            setLook(look, lt, viewW, viewH, seed)
        }

        val r = rec ?: return
        val d = EGL14.eglGetCurrentDisplay()
        val draw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val read = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        val ctx = EGL14.eglGetCurrentContext()
        if (!EGL14.eglMakeCurrent(d, r, r, ctx)) return
        glViewport(0, 0, recW, recH)
        program!!.draw(GL_TEXTURE_2D, fboTex, IDENTITY, if (flipped) MIRRORED else CORNERS) { setLook(look, lt, viewW, viewH, seed) }
        EGL14.eglSwapBuffers(d, r)
        EGL14.eglMakeCurrent(d, draw, read, ctx)
    }

    private fun attach(req: SurfaceRequest) {
        val gen = generation
        val id = newTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        val tex = SurfaceTexture(id)
        tex.setDefaultBufferSize(req.resolution.width, req.resolution.height)
        tex.setOnFrameAvailableListener { view.requestRender() }
        val surface = Surface(tex)
        req.provideSurface(surface, { it.run() }) {
            view.queueEvent {
                if (st === tex) st = null
                surface.release()
                tex.release()
                if (gen == generation) glDeleteTextures(1, intArrayOf(id), 0)
            }
        }
        st = tex
        oesTex = id
        bufW = req.resolution.width
        bufH = req.resolution.height
    }

    /**
     * Per-corner texture coords: center-crop the upright frame to the view aspect, then undo the sensor rotation.
     * When the camera wrote its orientation into the buffer, the SurfaceTexture matrix already rotates the frame
     * upright for the natural (portrait) orientation, so only the crop is left to do here. The activity is
     * portrait-locked, so no display rotation remains on top of that.
     */
    private fun texCoords(): FloatArray {
        val rot = rotation
        val mapRot = if (cameraTransform) 0 else rot
        val bufAspect = if (rot % 180 == 0) bufW.toFloat() / bufH else bufH.toFloat() / bufW
        val viewAspect = viewW.toFloat() / viewH
        val sx = if (bufAspect > viewAspect) viewAspect / bufAspect else 1f
        val sy = if (bufAspect > viewAspect) 1f else bufAspect / viewAspect
        val out = FloatArray(8)
        for (k in 0 until 4) {
            val x = 0.5f + (CORNERS[2 * k] - 0.5f) * sx
            val y = 0.5f + (CORNERS[2 * k + 1] - 0.5f) * sy
            // Buffer is rotated `rot` degrees clockwise to be upright; map display coords back into it.
            val (u, v) = when (mapRot) {
                90 -> (1f - y) to x
                180 -> (1f - x) to (1f - y)
                270 -> y to (1f - x)
                else -> x to y
            }
            out[2 * k] = u
            out[2 * k + 1] = v
        }
        return out
    }
}

/** GLSurfaceView config that a video encoder's surface can also use (EGL_RECORDABLE_ANDROID). */
val recordableConfig = GLSurfaceView.EGLConfigChooser { egl, display ->
    fun pick(vararg extra: Int): javax.microedition.khronos.egl.EGLConfig? {
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, *extra, EGL14.EGL_NONE,
        )
        val out = arrayOfNulls<javax.microedition.khronos.egl.EGLConfig>(1)
        val n = IntArray(1)
        return if (egl.eglChooseConfig(display, attribs, out, 1, n) && n[0] > 0) out[0] else null
    }
    checkNotNull(pick(EGLExt.EGL_RECORDABLE_ANDROID, 1) ?: pick()) { "no EGL config" }
}

/** Full-res stills: bitmap -> same look shader -> offscreen framebuffer -> bitmap. Call from ONE thread only. */
class StillProcessor {
    private var program: Program? = null
    private val lutTex = HashMap<CubeLut, Int>()
    var maxTextureSize = 4096
        private set

    private fun ensureGl() {
        if (program != null) return
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)) { "eglInitialize failed" }
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, n, 0) && n[0] > 0) { "no EGL config" }
        val ctx = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        check(EGL14.eglMakeCurrent(display, surface, surface, ctx)) { "eglMakeCurrent failed" }
        val max = IntArray(1)
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, max, 0)
        maxTextureSize = max[0]
        program = Program(FRAG_LOOK)
    }

    fun ready(): StillProcessor = apply { ensureGl() }

    fun process(src: Bitmap, look: Look): Bitmap {
        ensureGl()
        val w = src.width
        val h = src.height
        val inTex = newTexture(GL_TEXTURE_2D, GL_LINEAR_MIPMAP_LINEAR)
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, src, 0)
        glGenerateMipmap(GL_TEXTURE_2D)
        val outTex = newTexture(GL_TEXTURE_2D)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        val fbo = IntArray(1)
        glGenFramebuffers(1, fbo, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, outTex, 0)
        try {
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "framebuffer incomplete" }
            glViewport(0, 0, w, h)
            val lt = look.lut?.let { lutTex.getOrPut(it) { uploadLut(it) } } ?: 0
            // Identity coords: bitmap row 0 lands on framebuffer row 0, which glReadPixels returns first.
            program!!.draw(GL_TEXTURE_2D, inTex, IDENTITY, CORNERS) {
                setLook(look, lt, w, h, Random.nextInt(997).toFloat())
            }
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf)
            check(glGetError() == GL_NO_ERROR) { "GL error during still processing" }
            buf.rewind()
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glDeleteFramebuffers(1, fbo, 0)
            glDeleteTextures(2, intArrayOf(inTex, outTex), 0)
        }
    }
}
