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

private const val LOOK = """
uniform mediump sampler3D uLut;
uniform float uLutSize;
uniform float uStrength;
uniform float uGrain;
uniform float uGrainScale;
uniform float uSeed;
in vec2 vTex;
out vec4 outColor;
float hash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
vec3 look(vec3 c) {
    if (uStrength > 0.0) {
        vec3 g = texture(uLut, c * ((uLutSize - 1.0) / uLutSize) + 0.5 / uLutSize).rgb;
        c = mix(c, g, uStrength);
    }
    // Film grain, strongest in midtones like the real thing.
    float l = dot(c, vec3(0.299, 0.587, 0.114));
    float n = hash(floor(gl_FragCoord.xy / uGrainScale) + uSeed * vec2(1.0, 0.618)) - 0.5;
    c += n * uGrain * (1.0 - abs(2.0 * l - 1.0));
    return clamp(c, 0.0, 1.0);
}
void main() { outColor = vec4(look(texture(uTex, vTex).rgb), 1.0); }
"""

private const val FRAG_OES = "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n" +
    "precision highp float;\nuniform mediump samplerExternalOES uTex;\n" + LOOK
private const val FRAG_2D = "#version 300 es\nprecision highp float;\nuniform mediump sampler2D uTex;\n" + LOOK

private val QUAD = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
private val CORNERS = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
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

private fun newTexture(target: Int): Int {
    val id = IntArray(1)
    glGenTextures(1, id, 0)
    glBindTexture(target, id[0])
    glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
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

private class LookProgram(fragment: String) {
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
    private fun u(name: String) = glGetUniformLocation(id, name)
    private val uTexMatrix = u("uTexMatrix")
    private val uTex = u("uTex")
    private val uLut = u("uLut")
    private val uLutSize = u("uLutSize")
    private val uStrength = u("uStrength")
    private val uGrain = u("uGrain")
    private val uGrainScale = u("uGrainScale")
    private val uSeed = u("uSeed")
    private val texCoords = floatBuffer(FloatArray(8))

    fun draw(
        target: Int, tex: Int, texMatrix: FloatArray, coords: FloatArray,
        lutTex: Int, lutSize: Int, strength: Float, grain: Float, grainScale: Float, seed: Float,
    ) {
        glUseProgram(id)
        glActiveTexture(GL_TEXTURE0); glBindTexture(target, tex); glUniform1i(uTex, 0)
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_3D, lutTex); glUniform1i(uLut, 1)
        glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
        glUniform1f(uLutSize, lutSize.toFloat())
        glUniform1f(uStrength, if (lutTex == 0) 0f else strength)
        glUniform1f(uGrain, grain)
        glUniform1f(uGrainScale, grainScale)
        glUniform1f(uSeed, seed)
        texCoords.put(coords).position(0)
        glEnableVertexAttribArray(aPos)
        glVertexAttribPointer(aPos, 2, GL_FLOAT, false, 0, QUAD)
        glEnableVertexAttribArray(aTex)
        glVertexAttribPointer(aTex, 2, GL_FLOAT, false, 0, texCoords)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }
}

/** Live viewfinder: camera frames (OES texture) -> look shader -> GLSurfaceView, center-cropped to the view's aspect. */
class PreviewRenderer(
    private val view: GLSurfaceView,
    private val onNewContext: () -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var luts: List<CubeLut> = emptyList()
    @Volatile var lutIndex = 0
    @Volatile var strength = 1f
    @Volatile var grain = 0f
    @Volatile private var rotation = 0
    private val pending = AtomicReference<SurfaceRequest?>()
    private val main = Handler(Looper.getMainLooper())

    // GL-thread state only.
    private var program: LookProgram? = null
    private var generation = 0
    private var uploaded: List<CubeLut>? = null
    private var lutTex = IntArray(0)
    private var st: SurfaceTexture? = null
    private var oesTex = 0
    private var bufW = 1
    private var bufH = 1
    private var viewW = 1
    private var viewH = 1
    private val stMatrix = FloatArray(16)
    private var frame = 0

    val surfaceProvider = Preview.SurfaceProvider { req ->
        req.setTransformationInfoListener({ it.run() }) { info ->
            rotation = info.rotationDegrees
            view.requestRender()
        }
        pending.getAndSet(req)?.willNotProvideSurface()
        view.requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // New GL context: everything from the old one is gone, including the camera's SurfaceTexture.
        generation++
        program = LookProgram(FRAG_OES)
        uploaded = null
        lutTex = IntArray(0)
        st = null
        main.post(onNewContext) // rebind camera so it asks for a fresh surface
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        glViewport(0, 0, width, height)
        viewW = width
        viewH = height
    }

    override fun onDrawFrame(gl: GL10?) {
        pending.getAndSet(null)?.let(::attach)
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        val tex = st ?: return
        tex.updateTexImage()
        tex.getTransformMatrix(stMatrix)

        val luts = luts
        if (uploaded !== luts) {
            glDeleteTextures(lutTex.size, lutTex, 0)
            lutTex = IntArray(luts.size) { uploadLut(luts[it]) }
            uploaded = luts
        }
        val i = lutIndex
        program!!.draw(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex, stMatrix, texCoords(),
            lutTex.getOrElse(i) { 0 }, luts.getOrNull(i)?.size ?: 2, strength,
            grain, 1f, ((frame++ * 7919) % 10007).toFloat(),
        )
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

    /** Per-corner texture coords: center-crop the upright frame to the view aspect, then undo the sensor rotation. */
    private fun texCoords(): FloatArray {
        val rot = rotation
        val bufAspect = if (rot % 180 == 0) bufW.toFloat() / bufH else bufH.toFloat() / bufW
        val viewAspect = viewW.toFloat() / viewH
        val sx = if (bufAspect > viewAspect) viewAspect / bufAspect else 1f
        val sy = if (bufAspect > viewAspect) 1f else bufAspect / viewAspect
        val out = FloatArray(8)
        for (k in 0 until 4) {
            val x = 0.5f + (CORNERS[2 * k] - 0.5f) * sx
            val y = 0.5f + (CORNERS[2 * k + 1] - 0.5f) * sy
            // Buffer is rotated `rot` degrees clockwise to be upright; map display coords back into it.
            val (u, v) = when (rot) {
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

/** Full-res stills: bitmap -> same look shader -> offscreen framebuffer -> bitmap. Call from ONE thread only. */
class StillProcessor {
    private var program: LookProgram? = null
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
        program = LookProgram(FRAG_2D)
    }

    fun ready(): StillProcessor = apply { ensureGl() }

    fun process(src: Bitmap, lut: CubeLut?, strength: Float, grain: Float): Bitmap {
        ensureGl()
        val w = src.width
        val h = src.height
        val inTex = newTexture(GL_TEXTURE_2D)
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, src, 0)
        val outTex = newTexture(GL_TEXTURE_2D)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        val fbo = IntArray(1)
        glGenFramebuffers(1, fbo, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, outTex, 0)
        try {
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "framebuffer incomplete" }
            glViewport(0, 0, w, h)
            val lt = lut?.let { lutTex.getOrPut(it) { uploadLut(it) } } ?: 0
            // Identity coords: bitmap row 0 lands on framebuffer row 0, which glReadPixels returns first.
            program!!.draw(
                GL_TEXTURE_2D, inTex, IDENTITY, CORNERS, lt, lut?.size ?: 2, strength,
                grain, min(w, h) / 1080f, Random.nextInt(10007).toFloat(),
            )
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
