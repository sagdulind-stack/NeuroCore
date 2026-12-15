package org.neurocore.app

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.AttributeSet
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight OpenGL ES 2.0 3D articulated humanoid prototype.
 * Coordinates are 3D; joints, limbs, palms, five fingers per hand and five toes per foot
 * are drawn as a skeletal mannequin. This is intentionally a bounded on-device preview,
 * not a photorealistic anatomical asset or a physics engine.
 */
class HumanBody3DView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {
    private val bodyRenderer = HumanBodyRenderer()
    init {
        setEGLContextClientVersion(2)
        setRenderer(bodyRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }
    fun setAgentPose(positionX: Float, walking: Boolean) {
        bodyRenderer.positionX = positionX.coerceIn(-4f, 4f)
        bodyRenderer.walking = walking
        renderMode = if (walking) RENDERMODE_CONTINUOUSLY else RENDERMODE_WHEN_DIRTY
        requestRender()
    }
}

private class HumanBodyRenderer : GLSurfaceView.Renderer {
    @Volatile var positionX = 0f
    @Volatile var walking = false
    private var program = 0
    private var positionHandle = 0
    private var matrixHandle = 0
    private var colorHandle = 0
    private var pointSizeHandle = 0
    private var width = 1
    private var height = 1
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private var startedAt = System.nanoTime()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.025f, 0.045f, 0.075f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        val vertex = """
            uniform mat4 uMvp;
            attribute vec3 aPosition;
            uniform float uPointSize;
            void main() { gl_Position = uMvp * vec4(aPosition, 1.0); gl_PointSize = uPointSize; }
        """.trimIndent()
        val fragment = """
            precision mediump float;
            uniform vec4 uColor;
            void main() { gl_FragColor = uColor; }
        """.trimIndent()
        program = linkProgram(vertex, fragment)
        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        matrixHandle = GLES20.glGetUniformLocation(program, "uMvp")
        colorHandle = GLES20.glGetUniformLocation(program, "uColor")
        pointSizeHandle = GLES20.glGetUniformLocation(program, "uPointSize")
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w.coerceAtLeast(1); height = h.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, height)
        Matrix.perspectiveM(projection, 0, 42f, width.toFloat() / height, 0.1f, 40f)
        Matrix.setLookAtM(view, 0, 0f, 1.65f, 7.8f, 0f, 1.0f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, projection, 0, view, 0)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glUseProgram(program)
        val t = (System.nanoTime() - startedAt) / 1_000_000_000.0
        val gait = if (walking) sin(t * 5.2).toFloat() else 0f
        val stride = if (walking) cos(t * 5.2).toFloat() * 0.16f else 0f
        val x = positionX * 0.24f
        // Rounded low-poly body volumes give the articulated rig a human silhouette.
        drawEllipsoid(x, 1.82f, 0f, 0.13f, 0.16f, 0.12f, floatArrayOf(0.82f, 0.61f, 0.49f, 1f))
        drawEllipsoid(x, 1.27f, 0f, 0.25f, 0.34f, 0.14f, floatArrayOf(0.22f, 0.48f, 0.72f, 1f))
        drawEllipsoid(x, 0.91f, 0f, 0.20f, 0.14f, 0.12f, floatArrayOf(0.24f, 0.40f, 0.60f, 1f))
        drawEllipsoid(x, 1.61f, 0f, 0.07f, 0.10f, 0.08f, floatArrayOf(0.82f, 0.61f, 0.49f, 1f))
        for (side in listOf(-1f, 1f)) {
            drawEllipsoid(x + side*0.36f, 1.23f, 0f, 0.10f, 0.22f, 0.095f, floatArrayOf(0.22f, 0.48f, 0.72f, 1f))
            drawEllipsoid(x + side*0.49f, 0.95f, 0.03f, 0.075f, 0.18f, 0.075f, floatArrayOf(0.82f, 0.61f, 0.49f, 1f))
            drawEllipsoid(x + side*0.57f, 0.73f, 0.04f, 0.075f, 0.09f, 0.045f, floatArrayOf(0.82f, 0.61f, 0.49f, 1f))
            drawEllipsoid(x + side*0.14f, 0.69f, 0.01f, 0.11f, 0.24f, 0.12f, floatArrayOf(0.24f, 0.40f, 0.60f, 1f))
            drawEllipsoid(x + side*0.17f, 0.30f, 0.02f, 0.08f, 0.21f, 0.09f, floatArrayOf(0.24f, 0.40f, 0.60f, 1f))
            drawEllipsoid(x + side*0.18f, 0.07f, 0.19f, 0.10f, 0.06f, 0.20f, floatArrayOf(0.82f, 0.61f, 0.49f, 1f))
        }
        // Ground grid in the same 3D coordinate space.
        val floor = ArrayList<Float>()
        for (i in -8..8) {
            floor.addAll(listOf(i * 0.5f, 0f, -4f, i * 0.5f, 0f, 4f))
            floor.addAll(listOf(-4f, 0f, i * 0.5f, 4f, 0f, i * 0.5f))
        }
        drawLines(floor.toFloatArray(), floatArrayOf(0.12f, 0.23f, 0.34f, 1f), 1.2f)

        val bones = ArrayList<Float>()
        val joints = ArrayList<Float>()
        fun point(px: Float, py: Float, pz: Float) { joints.addAll(listOf(px + x, py, pz)) }
        fun bone(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) {
            bones.addAll(listOf(ax+x, ay, az, bx+x, by, bz))
            point(ax, ay, az); point(bx, by, bz)
        }
        // Spine, pelvis, neck and head.
        bone(0f, 0.92f, 0f, 0f, 1.42f, 0f)
        bone(0f, 1.42f, 0f, 0f, 1.63f, 0f)
        bone(-0.22f, 0.91f, 0f, 0.22f, 0.91f, 0f)
        bone(-0.25f, 1.39f, 0f, 0.25f, 1.39f, 0f)
        // Arms, elbows, wrists and palms.
        for (side in listOf(-1f, 1f)) {
            val shoulderX = side * 0.28f
            val elbowX = side * (0.43f + gait * 0.025f)
            val wristX = side * (0.53f + gait * 0.045f)
            bone(shoulderX, 1.37f, 0f, elbowX, 1.08f, 0.02f)
            bone(elbowX, 1.08f, 0.02f, wristX, 0.82f, 0.04f)
            bone(wristX, 0.82f, 0.04f, side * 0.57f, 0.73f, 0.04f)
            // Five separate digits per hand, each with two phalange segments.
            for (finger in 0..4) {
                val spread = (finger - 2) * 0.045f
                val endX = side * (0.57f + spread)
                val endY = 0.66f - (if (finger == 2) 0.10f else 0f) - kotlin.math.abs(finger-2) * 0.012f
                bone(side*0.57f, 0.73f, 0.04f, endX, endY + 0.055f, 0.045f)
                bone(endX, endY + 0.055f, 0.045f, endX + side*0.008f, endY, 0.055f)
            }
        }
        // Legs, knees, ankles, feet and five toes per foot.
        for (side in listOf(-1f, 1f)) {
            val hipX = side * 0.13f
            val kneeX = side * (0.16f + stride)
            val ankleX = side * 0.17f
            bone(hipX, 0.90f, 0f, kneeX, 0.49f, 0.02f)
            bone(kneeX, 0.49f, 0.02f, ankleX, 0.10f, 0.02f)
            bone(ankleX, 0.10f, 0.02f, side*0.18f, 0.07f, 0.22f)
            for (toe in 0..4) {
                val spread = (toe - 2) * 0.045f
                bone(side*0.18f, 0.07f, 0.22f, side*(0.18f+spread), 0.045f, 0.39f - kotlin.math.abs(toe-2)*0.018f)
            }
        }
        drawLines(bones.toFloatArray(), floatArrayOf(0.78f, 0.86f, 0.96f, 1f), 5f)
        drawPoints(joints.toFloatArray(), floatArrayOf(0.98f, 0.72f, 0.52f, 1f), 10f)
        // Head and torso volume markers, still in 3D perspective.
        drawPoints(floatArrayOf(x, 1.83f, 0f), floatArrayOf(0.91f, 0.73f, 0.60f, 1f), 34f)
        drawPoints(floatArrayOf(x, 1.23f, 0f), floatArrayOf(0.30f, 0.62f, 0.88f, 1f), 30f)
    }

    private fun drawEllipsoid(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, color: FloatArray) {
        val vertices = ArrayList<Float>()
        val latSteps = 6
        val lonSteps = 8
        fun vertex(lat: Int, lon: Int): FloatArray {
            val theta = PI * lat / latSteps
            val phi = 2.0 * PI * lon / lonSteps
            return floatArrayOf(
                cx + sx * (sin(theta) * cos(phi)).toFloat(),
                cy + sy * cos(theta).toFloat(),
                cz + sz * (sin(theta) * sin(phi)).toFloat()
            )
        }
        fun tri(a: FloatArray, b: FloatArray, c: FloatArray) {
            vertices.addAll(a.toList()); vertices.addAll(b.toList()); vertices.addAll(c.toList())
        }
        for (lat in 0 until latSteps) for (lon in 0 until lonSteps) {
            val a = vertex(lat, lon)
            val b = vertex(lat + 1, lon)
            val c = vertex(lat, lon + 1)
            val d = vertex(lat + 1, lon + 1)
            tri(a, b, c); tri(c, b, d)
        }
        draw(vertices.toFloatArray(), GLES20.GL_TRIANGLES, color, 1f)
    }

    private fun drawLines(values: FloatArray, color: FloatArray, lineWidth: Float) {
        draw(values, GLES20.GL_LINES, color, lineWidth)
    }
    private fun drawPoints(values: FloatArray, color: FloatArray, pointSize: Float) {
        draw(values, GLES20.GL_POINTS, color, pointSize)
    }
    private fun draw(values: FloatArray, mode: Int, color: FloatArray, size: Float) {
        if (values.isEmpty()) return
        val buffer: FloatBuffer = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buffer.put(values).position(0)
        Matrix.setIdentityM(model, 0)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        GLES20.glUniformMatrix4fv(matrixHandle, 1, false, mvp, 0)
        GLES20.glUniform4fv(colorHandle, 1, color, 0)
        GLES20.glUniform1f(pointSizeHandle, size)
        GLES20.glLineWidth(size)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 0, buffer)
        GLES20.glDrawArrays(mode, 0, values.size / 3)
        GLES20.glDisableVertexAttribArray(positionHandle)
    }
    private fun linkProgram(vertex: String, fragment: String): Int {
        fun shader(type: Int, source: String): Int {
            val id = GLES20.glCreateShader(type)
            GLES20.glShaderSource(id, source); GLES20.glCompileShader(id)
            val status = IntArray(1)
            GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) { "OpenGL shader compilation failed" }
            return id
        }
        val vs = shader(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = shader(GLES20.GL_FRAGMENT_SHADER, fragment)
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs); GLES20.glAttachShader(it, fs); GLES20.glLinkProgram(it)
            val status = IntArray(1); GLES20.glGetProgramiv(it, GLES20.GL_LINK_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) { "OpenGL program link failed" }
        }
    }
}
