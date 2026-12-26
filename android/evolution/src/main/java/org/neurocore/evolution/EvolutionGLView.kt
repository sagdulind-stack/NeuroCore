package org.neurocore.evolution

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

class EvolutionGLView(context: Context) : GLSurfaceView(context) {
    private val sceneRenderer = EvolutionRenderer()
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            sceneRenderer.zoom(detector.scaleFactor)
            return true
        }
    })
    private var lastX = 0f
    private var lastY = 0f

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(sceneRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        contentDescription = "Интерактивная трёхмерная модель человеческого тела"
        keepScreenOn = true
    }

    fun setSimulationState(running: Boolean, speed: Float, skeleton: Boolean) {
        sceneRenderer.setState(running, speed, skeleton)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    sceneRenderer.orbit((event.x - lastX) * 0.45f, (event.y - lastY) * 0.35f)
                }
                lastX = event.x
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }
}

private class EvolutionRenderer : GLSurfaceView.Renderer {
    @Volatile private var moving = false
    @Volatile private var speed = 1f
    @Volatile private var skeletonMode = false
    @Volatile private var yaw = 18f
    @Volatile private var pitch = 8f
    @Volatile private var distance = 6.8f

    private var program = 0
    private var positionHandle = 0
    private var normalHandle = 0
    private var mvpHandle = 0
    private var modelHandle = 0
    private var colorHandle = 0
    private var sphere: Mesh? = null
    private var cylinder: Mesh? = null
    private var grid: Mesh? = null
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val mvp = FloatArray(16)
    private var phase = 0f
    private var lastFrameNs = 0L

    fun setState(running: Boolean, newSpeed: Float, skeleton: Boolean) {
        moving = running
        speed = newSpeed.coerceIn(0.25f, 4f)
        skeletonMode = skeleton
    }

    fun orbit(dx: Float, dy: Float) {
        yaw = (yaw + dx) % 360f
        pitch = (pitch + dy).coerceIn(-35f, 55f)
    }

    fun zoom(factor: Float) {
        distance = (distance / factor).coerceIn(3.2f, 12f)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.025f, 0.055f, 0.09f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        normalHandle = GLES20.glGetAttribLocation(program, "aNormal")
        mvpHandle = GLES20.glGetUniformLocation(program, "uMvp")
        modelHandle = GLES20.glGetUniformLocation(program, "uModel")
        colorHandle = GLES20.glGetUniformLocation(program, "uColor")
        sphere = createSphere()
        cylinder = createCylinder()
        grid = createGrid()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        Matrix.perspectiveM(projection, 0, 48f, width.toFloat() / max(1, height), 0.1f, 80f)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val now = System.nanoTime()
        if (lastFrameNs != 0L && moving) {
            val dt = ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
            phase += dt * speed * 2.2f
        }
        lastFrameNs = now

        val angle = Math.toRadians(yaw.toDouble())
        val elev = Math.toRadians(pitch.toDouble())
        val cx = (sin(angle) * cos(elev) * distance).toFloat()
        val cy = 1.45f + (sin(elev) * distance).toFloat()
        val cz = (cos(angle) * cos(elev) * distance).toFloat()
        Matrix.setLookAtM(view, 0, cx, cy, cz, 0f, 1.45f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, projection, 0, view, 0)

        GLES20.glUseProgram(program)
        draw(grid, identity(), floatArrayOf(0.16f, 0.27f, 0.36f, 1f), GLES20.GL_LINES)
        drawHuman()
    }

    private fun drawHuman() {
        val skin = floatArrayOf(0.76f, 0.52f, 0.38f, 1f)
        val skinLight = floatArrayOf(0.88f, 0.67f, 0.52f, 1f)
        val clothing = floatArrayOf(0.13f, 0.42f, 0.57f, 1f)
        val clothingDark = floatArrayOf(0.10f, 0.27f, 0.39f, 1f)
        val boneColor = floatArrayOf(0.83f, 0.88f, 0.91f, 1f)
        val gait = if (moving) sin(phase).toFloat() * 0.12f else 0f
        val armSwing = if (moving) sin(phase + Math.PI.toFloat()).toFloat() * 0.10f else 0f

        if (!skeletonMode) {
            spherePart(0f, 2.05f, 0f, 0.40f, 0.57f, 0.25f, clothing)
            spherePart(0f, 1.47f, 0f, 0.31f, 0.25f, 0.22f, clothingDark)
            spherePart(0f, 2.39f, 0f, 0.11f, 0.17f, 0.12f, skin)
            for (side in listOf(-1f, 1f)) {
                spherePart(side * 0.43f, 2.35f, 0f, 0.16f, 0.18f, 0.17f, clothing)
                spherePart(side * 0.13f, 1.45f, 0f, 0.18f, 0.22f, 0.18f, clothingDark)
            }
        }

        for (side in listOf(-1f, 1f)) {
            val shoulder = Vec3(side * 0.42f, 2.34f, 0f)
            val elbow = Vec3(side * 0.55f, 1.92f + armSwing, 0.02f)
            val wrist = Vec3(side * 0.61f, 1.52f + armSwing, 0.05f)
            val palm = Vec3(side * 0.64f, 1.37f + armSwing, 0.06f)
            val armColor = if (skeletonMode) boneColor else skin
            val handColor = if (skeletonMode) boneColor else skinLight
            segment(shoulder, elbow, if (skeletonMode) 0.045f else 0.105f, armColor)
            segment(elbow, wrist, if (skeletonMode) 0.035f else 0.078f, handColor)
            spherePart(palm.x, palm.y, palm.z, 0.075f, 0.12f, 0.045f, handColor)

            // Five separately rendered fingers per hand.
            for (finger in 0..4) {
                val spread = (finger - 2) * 0.045f
                val start = Vec3(side * (0.64f + spread * 0.35f), palm.y - 0.06f, 0.07f)
                val tip = Vec3(side * (0.64f + spread), palm.y - 0.22f + kotlin.math.abs(finger - 2) * 0.025f, 0.09f)
                val mid = Vec3((start.x + tip.x) * 0.5f, (start.y + tip.y) * 0.5f, 0.08f)
                segment(start, mid, 0.018f, handColor)
                segment(mid, tip, 0.014f, handColor)
            }

            val hip = Vec3(side * 0.16f, 1.38f, 0f)
            val knee = Vec3(side * (0.18f + gait), 0.76f, 0f)
            val ankle = Vec3(side * 0.18f, 0.16f, 0.02f)
            val foot = Vec3(side * 0.18f, 0.12f, 0.25f)
            val legUpper = if (skeletonMode) boneColor else clothing
            val legLower = if (skeletonMode) boneColor else clothingDark
            segment(hip, knee, if (skeletonMode) 0.05f else 0.13f, legUpper)
            segment(knee, ankle, if (skeletonMode) 0.04f else 0.09f, legLower)
            segment(ankle, foot, 0.045f, if (skeletonMode) boneColor else skin)
            spherePart(foot.x, foot.y, foot.z, 0.11f, 0.055f, 0.18f, if (skeletonMode) boneColor else skin)

            // Five toes per foot.
            for (toe in 0..4) {
                val spread = (toe - 2) * 0.035f
                val toeStart = Vec3(side * (0.18f + spread * 0.3f), 0.10f, 0.31f)
                val toeEnd = Vec3(side * (0.18f + spread), 0.08f, 0.43f - kotlin.math.abs(toe - 2) * 0.025f)
                segment(toeStart, toeEnd, 0.018f, if (skeletonMode) boneColor else skinLight)
            }
        }

        if (skeletonMode) {
            segment(Vec3(0f, 1.45f, 0f), Vec3(0f, 2.38f, 0f), 0.045f, boneColor)
            spherePart(0f, 2.72f, 0f, 0.17f, 0.22f, 0.16f, boneColor)
            spherePart(0f, 1.43f, 0f, 0.28f, 0.12f, 0.18f, boneColor)
        }
        spherePart(
            0f, 2.72f, 0f,
            if (skeletonMode) 0.18f else 0.22f,
            if (skeletonMode) 0.22f else 0.27f,
            0.19f,
            if (skeletonMode) boneColor else skinLight
        )
    }

    private fun segment(a: Vec3, b: Vec3, radius: Float, color: FloatArray) {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dz = b.z - a.z
        val length = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.001f)
        val transform = identity()
        Matrix.translateM(transform, 0, (a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f, (a.z + b.z) * 0.5f)
        val axisX = dz
        val axisZ = -dx
        val axisLength = sqrt(axisX * axisX + axisZ * axisZ)
        if (axisLength > 0.0001f) {
            val degrees = Math.toDegrees(acos((dy / length).coerceIn(-1f, 1f).toDouble())).toFloat()
            Matrix.rotateM(transform, 0, degrees, axisX / axisLength, 0f, axisZ / axisLength)
        } else if (dy < 0f) {
            Matrix.rotateM(transform, 0, 180f, 1f, 0f, 0f)
        }
        Matrix.scaleM(transform, 0, radius, length, radius)
        draw(cylinder, transform, color)
        spherePart(a.x, a.y, a.z, radius, radius, radius, color)
        spherePart(b.x, b.y, b.z, radius, radius, radius, color)
    }

    private fun spherePart(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, color: FloatArray) {
        val transform = identity()
        Matrix.translateM(transform, 0, x, y, z)
        Matrix.scaleM(transform, 0, sx, sy, sz)
        draw(sphere, transform, color)
    }

    private fun draw(mesh: Mesh?, transform: FloatArray, color: FloatArray, mode: Int = GLES20.GL_TRIANGLES) {
        if (mesh == null || program == 0) return
        Matrix.multiplyMM(mvp, 0, vp, 0, transform, 0)
        GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(modelHandle, 1, false, transform, 0)
        GLES20.glUniform4fv(colorHandle, 1, color, 0)
        mesh.vertices.position(0)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 24, mesh.vertices)
        mesh.vertices.position(3)
        GLES20.glEnableVertexAttribArray(normalHandle)
        GLES20.glVertexAttribPointer(normalHandle, 3, GLES20.GL_FLOAT, false, 24, mesh.vertices)
        GLES20.glDrawArrays(mode, 0, mesh.count)
        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(normalHandle)
    }

    private fun identity(): FloatArray = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    private fun createSphere(): Mesh {
        val data = ArrayList<Float>()
        val stacks = 14
        val slices = 20
        for (stack in 0 until stacks) {
            val lat0 = Math.PI * (-0.5 + stack.toDouble() / stacks)
            val lat1 = Math.PI * (-0.5 + (stack + 1).toDouble() / stacks)
            for (slice in 0 until slices) {
                val lon0 = 2.0 * Math.PI * slice / slices
                val lon1 = 2.0 * Math.PI * (slice + 1) / slices
                val p0 = pointOnSphere(lat0, lon0)
                val p1 = pointOnSphere(lat1, lon0)
                val p2 = pointOnSphere(lat1, lon1)
                val p3 = pointOnSphere(lat0, lon1)
                addVertex(data, p0); addVertex(data, p1); addVertex(data, p2)
                addVertex(data, p0); addVertex(data, p2); addVertex(data, p3)
            }
        }
        return mesh(data)
    }

    private fun pointOnSphere(lat: Double, lon: Double): Vec3 =
        Vec3((cos(lat) * cos(lon)).toFloat(), sin(lat).toFloat(), (cos(lat) * sin(lon)).toFloat())

    private fun createCylinder(): Mesh {
        val data = ArrayList<Float>()
        val sides = 16
        for (i in 0 until sides) {
            val a0 = 2.0 * Math.PI * i / sides
            val a1 = 2.0 * Math.PI * (i + 1) / sides
            val p0 = Vec3(cos(a0).toFloat(), -0.5f, sin(a0).toFloat())
            val p1 = Vec3(cos(a1).toFloat(), -0.5f, sin(a1).toFloat())
            val p2 = Vec3(cos(a1).toFloat(), 0.5f, sin(a1).toFloat())
            val p3 = Vec3(cos(a0).toFloat(), 0.5f, sin(a0).toFloat())
            addVertex(data, p0); addVertex(data, p1); addVertex(data, p2)
            addVertex(data, p0); addVertex(data, p2); addVertex(data, p3)
        }
        return mesh(data)
    }

    private fun createGrid(): Mesh {
        val data = ArrayList<Float>()
        for (i in -10..10) {
            val v = i * 0.5f
            addLineVertex(data, Vec3(v, 0f, -5f))
            addLineVertex(data, Vec3(v, 0f, 5f))
            addLineVertex(data, Vec3(-5f, 0f, v))
            addLineVertex(data, Vec3(5f, 0f, v))
        }
        return mesh(data)
    }

    private fun addLineVertex(data: MutableList<Float>, p: Vec3) {
        data.add(p.x); data.add(p.y); data.add(p.z)
        data.add(0f); data.add(1f); data.add(0f)
    }

    private fun addVertex(data: MutableList<Float>, p: Vec3) {
        data.add(p.x); data.add(p.y); data.add(p.z)
        data.add(p.x); data.add(p.y); data.add(p.z)
    }

    private fun mesh(data: List<Float>): Mesh {
        val buffer = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        data.forEach { buffer.put(it) }
        buffer.position(0)
        return Mesh(buffer, data.size / 6)
    }

    private fun createProgram(vertex: String, fragment: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
        val linked = GLES20.glCreateProgram()
        GLES20.glAttachShader(linked, vertexShader)
        GLES20.glAttachShader(linked, fragmentShader)
        GLES20.glLinkProgram(linked)
        val status = IntArray(1)
        GLES20.glGetProgramiv(linked, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { "OpenGL program link failed: " + GLES20.glGetProgramInfoLog(linked) }
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
        return linked
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { "OpenGL shader compile failed: " + GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    private data class Mesh(val vertices: FloatBuffer, val count: Int)
    private data class Vec3(val x: Float, val y: Float, val z: Float)

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            uniform mat4 uModel;
            attribute vec3 aPosition;
            attribute vec3 aNormal;
            varying float vLight;
            void main() {
                vec3 normal = normalize(mat3(uModel) * aNormal);
                vec3 lightDir = normalize(vec3(-0.35, 0.8, 0.55));
                vLight = 0.38 + 0.62 * max(dot(normal, lightDir), 0.0);
                gl_Position = uMvp * vec4(aPosition, 1.0);
            }
        """
        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec4 uColor;
            varying float vLight;
            void main() {
                gl_FragColor = vec4(uColor.rgb * vLight, uColor.a);
            }
        """
    }
}
