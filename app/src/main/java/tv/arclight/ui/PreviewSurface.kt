package tv.arclight.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import tv.arclight.playback.DetailPreview
import kotlin.math.min
import kotlin.math.roundToInt

/** Anchor a 16:9 frame against the right edge. Centre a narrow frame over the
 * open area, and centre-crop extra-wide frames without stretching the video. */
internal fun previewPlacement(view: Float, video: Float, portrait: Boolean = false): Pair<Float, Float> {
    val width = (video / view).takeIf { it.isFinite() && it > 0f }?.coerceIn(.08f, 8f) ?: 1f
    val start = if (portrait || width > 1f) (1f - width) / 2 else minOf(1f - width, .70f - width / 2)
    return start to width
}

/** A non-interactive texture behind the detail controls. The decoder's output
 * goes directly to a GL texture. No screenshots or per-frame CPU bitmaps. */
internal class PreviewSurface(context: Context) : TextureView(context) {
    @Volatile var portrait = false
    constructor(context: Context, session: DetailPreview, limited: Boolean) : this(context) {
        isFocusable = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        surfaceTextureListener = PreviewOutput(this, session, if (limited) 854 else 1280)
    }
}

private class PreviewOutput(
    private val view: PreviewSurface,
    private val session: DetailPreview,
    private val maxWidth: Int,
) : TextureView.SurfaceTextureListener {
    private var window: PreviewWindow? = null
    private var presented = false

    override fun onSurfaceTextureAvailable(output: SurfaceTexture, width: Int, height: Int) {
        val render = PreviewWindow(maxWidth) { view.portrait }
        window = render
        presented = false
        render.open(output, width, height, { surface ->
            view.post { if (window === render && view.isAttachedToWindow) session.attach(surface, render::aspect) }
        }, {
            view.post { if (window === render) session.close() }
        })
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (!presented && window?.rendered == true) {
            presented = true
            session.firstFrame()
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        window?.resize(surface, width, height)
    }

    override fun onSurfaceTextureDestroyed(output: SurfaceTexture): Boolean {
        val render = window ?: return true
        window = null
        session.close()
        // Keep ownership until the EGL thread has detached the producer.
        render.close(output)
        return false
    }
}

private class PreviewWindow(private val maxWidth: Int, private val portrait: () -> Boolean) {
    private val thread = HandlerThread("ArcVideoEdges").apply { start() }
    private val handler = Handler(thread.looper)
    private var display: EGLDisplay? = null
    private var context: EGLContext? = null
    private var window: EGLSurface? = null
    private var input: SurfaceTexture? = null
    private var surface: Surface? = null
    private var program: GlProgram? = null
    private var texture = 0
    private val matrix = FloatArray(16)
    private var width = 1
    private var height = 1
    private var videoRatio = 16f / 9f
    private var centered = false
    private var placement = 0f to 1f
    @Volatile private var closed = false
    @Volatile var rendered = false
        private set

    fun open(output: SurfaceTexture, w: Int, h: Int, ready: (Surface) -> Unit, failed: () -> Unit) {
        handler.post {
            if (closed) return@post
            try {
                size(output, w, h)
                val d = GlUtil.getDefaultEglDisplay().also { display = it }
                val c = GlUtil.createEglContext(d).also { context = it }
                val s = GlUtil.createEglSurface(d, output, C.COLOR_TRANSFER_SDR, false).also { window = it }
                GlUtil.focusEglSurface(d, c, s, width, height)
                program = GlProgram(VERTEX, FRAGMENT).apply {
                    setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), 4)
                    texture = GlUtil.createExternalTexture()
                    setSamplerTexIdUniform("uVideo", texture, 0)
                }
                val decoder = SurfaceTexture(texture).also { input = it }
                decoder.setOnFrameAvailableListener({ frame ->
                    if (!closed) try {
                        frame.updateTexImage()
                        frame.getTransformMatrix(matrix)
                        if (centered != portrait()) reposition()
                        val (start, span) = placement
                        program!!.apply {
                            use()
                            setFloatsUniform("uTransform", matrix)
                            setFloatUniform("uStart", start)
                            setFloatUniform("uSpan", span)
                            setFloatUniform("uPortrait", if (centered) 1f else 0f)
                            bindAttributesAndUniforms()
                        }
                        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                        GlUtil.checkGlError()
                        check(EGL14.eglSwapBuffers(d, s))
                        rendered = true
                    } catch (_: Exception) {
                        frame.setOnFrameAvailableListener(null)
                        failed()
                    }
                }, handler)
                ready(Surface(decoder).also { surface = it })
            } catch (_: Exception) {
                failed()
            }
        }
    }

    fun aspect(value: Float) {
        if (!closed) handler.post { videoRatio = value; reposition() }
    }

    private fun reposition() {
        centered = portrait()
        placement = previewPlacement(width.toFloat() / height, videoRatio, centered)
    }

    private fun size(output: SurfaceTexture, w: Int, h: Int) {
        // Only the composited preview is bounded. Full-screen decoding and
        // high-resolution still selection are independent of this buffer.
        width = min(w, maxWidth).coerceAtLeast(1)
        height = (width.toFloat() * h / w.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
        reposition()
        output.setDefaultBufferSize(width, height)
    }

    fun resize(output: SurfaceTexture, w: Int, h: Int) {
        if (!closed) handler.post {
            if (closed) return@post
            size(output, w, h)
            GLES20.glViewport(0, 0, width, height)
        }
    }

    fun close(output: SurfaceTexture) {
        closed = true
        handler.post {
            try {
                input?.setOnFrameAvailableListener(null)
                surface?.release()
                input?.release()
                runCatching { program?.delete() }
                if (texture != 0) runCatching { GlUtil.deleteTexture(texture) }
                display?.let { d ->
                    window?.let { runCatching { GlUtil.destroyEglSurface(d, it) } }
                    context?.let { runCatching { GlUtil.destroyEglContext(d, it) } }
                }
            } finally {
                output.release()
                thread.quitSafely()
            }
        }
    }
}

private const val VERTEX = """
    attribute vec4 aPosition;
    varying vec2 vPosition;
    void main() {
        gl_Position = aPosition;
        vPosition = (aPosition.xy + 1.0) * 0.5;
    }
"""

// Coordinates run from the bottom up. The video stays sharp in the middle.
// A progressively wider sampling kernel softens only the perimeter. The dark
// gradient reaches the exact page colour where the episode grid begins.
private const val FRAGMENT = """
    #extension GL_OES_EGL_image_external : require
    precision mediump float;
    uniform samplerExternalOES uVideo;
    uniform mat4 uTransform;
    uniform float uStart;
    uniform float uSpan;
    uniform float uPortrait;
    varying vec2 vPosition;
    void main() {
        vec2 p = vPosition;
        vec2 uv = vec2((p.x - uStart) / uSpan, p.y);
        vec3 base = vec3(0.03137, 0.03529, 0.04706);
        float sides = min(uv.x, 1.0 - uv.x);
        float rim = min(min(sides * 1.65, p.y * 0.66), (1.0 - p.y) * 1.7);
        float blend = smoothstep(-0.15, 0.095, sides) * smoothstep(0.0, 0.36, p.y);
        if (uPortrait > 0.5) {
            // The phone title is below the video. Keep both halves bright and
            // feather into the page above the frame as well as below it.
            blend = smoothstep(-0.045, 0.055, sides) * smoothstep(0.0, 0.23, p.y)
                * smoothstep(0.0, 0.13, 1.0 - p.y);
        }
        if (blend <= 0.0001) {
            gl_FragColor = vec4(base, 1.0);
            return;
        }
        float softness = 1.0 - smoothstep(0.0, 0.18, rim);
        if (uPortrait < 0.5) softness = max(softness, 1.0 - smoothstep(0.27, 0.57, p.x));
        vec2 pos = (uTransform * vec4(clamp(uv, 0.0, 1.0), 0.0, 1.0)).xy;
        vec3 rgb = texture2D(uVideo, pos).rgb;
        if (softness > 0.015) {
            vec2 r = vec2(0.0055 / uSpan, 0.012) * softness;
            vec2 s = vec2(r.x, -r.y);
            vec3 neighbours = texture2D(uVideo, pos + r).rgb + texture2D(uVideo, pos - r).rgb
                + texture2D(uVideo, pos + s).rgb + texture2D(uVideo, pos - s).rgb;
            vec3 near = texture2D(uVideo, pos + vec2(r.x, 0.0)).rgb + texture2D(uVideo, pos - vec2(r.x, 0.0)).rgb
                + texture2D(uVideo, pos + vec2(0.0, r.y)).rgb + texture2D(uVideo, pos - vec2(0.0, r.y)).rgb;
            rgb = (4.0 * rgb + 2.0 * near + neighbours) / 16.0;
        }
        // Keep light backgrounds behind the synopsis below text contrast
        // levels. The last character can reach 54.5% of the display width.
        float light = 0.11 + 0.17 * smoothstep(0.18, 0.51, p.x)
            + 0.72 * smoothstep(0.51, 0.735, p.x);
        light *= 1.0 - 0.32 * smoothstep(0.78, 1.0, p.y);
        if (uPortrait > 0.5) light = 1.0;
        gl_FragColor = vec4(mix(base, rgb, blend * light), 1.0);
    }
"""
