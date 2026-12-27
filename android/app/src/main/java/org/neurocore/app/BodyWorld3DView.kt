package org.neurocore.app

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

data class BodyWorldObject(
    val id: String,
    val kind: String,
    val x: Float,
    val z: Float,
    val scale: Float = 1f
)

class BodyWorld3DView(context: Context) : GLSurfaceView(context) {
    private val sceneRenderer = SceneRenderer()

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(sceneRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun updateScene(bodyX: Float, walking: Boolean, objects: List<BodyWorldObject>) {
        sceneRenderer.update(bodyX, walking, objects)
        renderMode = if (walking) RENDERMODE_CONTINUOUSLY else RENDERMODE_WHEN_DIRTY
        requestRender()
    }

    private var lastTouchX = 0f
    private var lastTouchY = 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                lastTouchX = event.x
                lastTouchY = event.y
                sceneRenderer.orbit(dx * 0.45f, dy * 0.35f)
                requestRender()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    private class Mesh(val vertices: FloatArray, val mode: Int = GLES20.GL_TRIANGLES) {
        val buffer: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(vertices)
                position(0)
            }
        val count: Int = vertices.size / 3
    }

    private class SceneRenderer : Renderer {
        @Volatile private var bodyX = 0f
        @Volatile private var walking = false
        @Volatile private var objects: List<BodyWorldObject> = emptyList()
        @Volatile private var yaw = 0f
        @Volatile private var pitch = 28f

        private var program = 0
        private var positionLocation = 0
        private var matrixLocation = 0
        private var colorLocation = 0
        private val projection = FloatArray(16)
        private val view = FloatArray(16)
        private val viewProjection = FloatArray(16)
        private val model = FloatArray(16)
        private val mvp = FloatArray(16)
        private lateinit var cube: Mesh
        private lateinit var sphere: Mesh
        private lateinit var cylinder: Mesh
        private lateinit var grid: Mesh
        private var frame = 0L

        fun update(x: Float, isWalking: Boolean, sceneObjects: List<BodyWorldObject>) {
            bodyX = x.coerceIn(-4f, 4f)
            walking = isWalking
            objects = sceneObjects.take(64).toList()
        }

        fun orbit(deltaYaw: Float, deltaPitch: Float) {
            yaw = (yaw + deltaYaw) % 360f
            pitch = (pitch + deltaPitch).coerceIn(12f, 72f)
        }

        override fun onSurfaceCreated(gl: javax.microedition.khronos.opengles.GL10?, config: javax.microedition.khronos.egl.EGLConfig?) {
            GLES20.glClearColor(0.025f, 0.045f, 0.075f, 1f)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LEQUAL)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_BACK)
            program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            positionLocation = GLES20.glGetAttribLocation(program, "aPosition")
            matrixLocation = GLES20.glGetUniformLocation(program, "uMvp")
            colorLocation = GLES20.glGetUniformLocation(program, "uColor")
            cube = createCube()
            sphere = createSphere(16, 20)
            cylinder = createCylinder(16)
            grid = createGrid()
        }

        override fun onSurfaceChanged(gl: javax.microedition.khronos.opengles.GL10?, width: Int, height: Int) {
            GLES20.glViewport(0, 0, width, max(1, height))
            Matrix.perspectiveM(projection, 0, 48f, width.toFloat() / max(1, height), 0.1f, 80f)
        }

        override fun onDrawFrame(gl: javax.microedition.khronos.opengles.GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            if (program == 0) return
            GLES20.glUseProgram(program)

            val yawRad = Math.toRadians(yaw.toDouble()).toFloat()
            val pitchRad = Math.toRadians(pitch.toDouble()).toFloat()
            val distance = 8.5f
            val targetY = 0.85f
            val eyeX = sin(yawRad) * cos(pitchRad) * distance
            val eyeY = targetY + sin(pitchRad) * distance
            val eyeZ = cos(yawRad) * cos(pitchRad) * distance
            Matrix.setLookAtM(view, 0, eyeX, eyeY, eyeZ, 0f, targetY, 0f, 0f, 1f, 0f)
            Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)

            drawBox(0f, -0.12f, 0f, 16f, 0.2f, 16f, 0.12f, 0.19f, 0.29f)
            drawMesh(grid, identity(), floatArrayOf(0.15f, 0.25f, 0.36f, 1f))
            drawHumanoid(bodyX, walking, frame)
            objects.forEach { drawObject(it) }
            frame++
        }

        private fun drawHumanoid(x: Float, moving: Boolean, tick: Long) {
            val gait = if (moving) sin(tick * 0.12).toFloat() else 0f
            val stride = if (moving) cos(tick * 0.12).toFloat() * 0.16f else 0f
            val px = x.coerceIn(-4f, 4f)
            drawSphere(px, 1.82f, 0f, 0.18f, 0.22f, 0.17f, 0.86f, 0.69f, 0.57f)
            drawBox(px, 1.25f, 0f, 0.48f, 0.62f, 0.25f, 0.16f, 0.42f, 0.68f)
            drawSphere(px, 0.91f, 0f, 0.34f, 0.20f, 0.20f, 0.13f, 0.30f, 0.48f)
            drawCylinderBetween(px, 1.54f, 0f, px, 1.68f, 0f, 0.075f, 0.80f, 0.61f, 0.50f)

            for (side in listOf(-1f, 1f)) {
                val shoulderX = px + side * 0.31f
                val elbowX = px + side * (0.44f + gait * 0.04f)
                val wristX = px + side * (0.55f + gait * 0.06f)
                drawSphere(shoulderX, 1.39f, 0f, 0.12f, 0.12f, 0.12f, 0.16f, 0.42f, 0.68f)
                drawCylinderBetween(shoulderX, 1.37f, 0f, elbowX, 1.08f, 0.03f, 0.075f, 0.78f, 0.58f, 0.47f)
                drawCylinderBetween(elbowX, 1.08f, 0.03f, wristX, 0.82f, 0.05f, 0.055f, 0.86f, 0.70f, 0.58f)
                drawSphere(wristX, 0.78f, 0.05f, 0.075f, 0.10f, 0.07f, 0.86f, 0.70f, 0.58f)

                val hipX = px + side * 0.15f
                val kneeX = px + side * (0.17f + stride)
                drawCylinderBetween(hipX, 0.88f, 0f, kneeX, 0.48f, 0.04f, 0.105f, 0.16f, 0.30f, 0.48f)
                drawSphere(kneeX, 0.48f, 0.04f, 0.105f, 0.10f, 0.10f, 0.19f, 0.34f, 0.52f)
                drawCylinderBetween(kneeX, 0.48f, 0.04f, px + side * 0.17f, 0.10f, 0.05f, 0.085f, 0.16f, 0.30f, 0.48f)
                drawBox(px + side * 0.18f, 0.045f, 0.18f, 0.16f, 0.08f, 0.36f, 0.83f, 0.67f, 0.55f)
            }
        }

        private fun drawObject(item: BodyWorldObject) {
            val x = item.x.coerceIn(-6f, 6f)
            val z = item.z.coerceIn(-6f, 6f)
            val s = item.scale.coerceIn(0.35f, 2f)
            when (item.kind.lowercase()) {
                "sphere", "шар" -> drawSphere(x, 0.48f * s, z, 0.48f * s, 0.48f * s, 0.48f * s, 0.95f, 0.62f, 0.24f)
                "tree", "дерево" -> {
                    drawCylinderBetween(x, 0f, z, x, 1.15f * s, z, 0.12f * s, 0.48f, 0.29f, 0.16f)
                    drawSphere(x, 1.42f * s, z, 0.66f * s, 0.72f * s, 0.66f * s, 0.24f, 0.68f, 0.40f)
                }
                "drawing", "рисунок" -> {
                    drawBox(x, 0.035f, z, 0.95f * s, 0.04f, 0.95f * s, 0.82f, 0.35f, 0.72f)
                    drawSphere(x, 0.12f, z, 0.08f * s, 0.08f * s, 0.08f * s, 0.95f, 0.74f, 0.83f)
                }
                else -> drawBox(x, 0.48f * s, z, 0.85f * s, 0.85f * s, 0.85f * s, 0.55f, 0.66f, 0.83f)
            }
        }

        private fun drawBox(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, r: Float, g: Float, b: Float) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, x, y, z)
            Matrix.scaleM(model, 0, sx, sy, sz)
            drawMesh(cube, model, floatArrayOf(r, g, b, 1f))
        }

        private fun drawSphere(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, r: Float, g: Float, b: Float) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, x, y, z)
            Matrix.scaleM(model, 0, sx, sy, sz)
            drawMesh(sphere, model, floatArrayOf(r, g, b, 1f))
        }

        private fun drawCylinderBetween(
            ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
            radius: Float, r: Float, g: Float, b: Float
        ) {
            val dx = bx - ax
            val dy = by - ay
            val dz = bz - az
            val length = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
            if (length < 0.0001f) return
            val axisX = dz
            val axisY = 0f
            val axisZ = -dx
            val axisLength = kotlin.math.sqrt(axisX * axisX + axisZ * axisZ)
            val angle = Math.toDegrees(acos((dy / length).coerceIn(-1f, 1f)).toDouble()).toFloat()
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, (ax + bx) * 0.5f, (ay + by) * 0.5f, (az + bz) * 0.5f)
            if (axisLength > 0.0001f) Matrix.rotateM(model, 0, angle, axisX / axisLength, axisY, axisZ / axisLength)
            else if (dy < 0f) Matrix.rotateM(model, 0, 180f, 1f, 0f, 0f)
            Matrix.scaleM(model, 0, radius, length, radius)
            drawMesh(cylinder, model, floatArrayOf(r, g, b, 1f))
        }

        private fun drawMesh(mesh: Mesh, transform: FloatArray, color: FloatArray) {
            Matrix.multiplyMM(mvp, 0, viewProjection, 0, transform, 0)
            GLES20.glUniformMatrix4fv(matrixLocation, 1, false, mvp, 0)
            GLES20.glUniform4fv(colorLocation, 1, color, 0)
            GLES20.glEnableVertexAttribArray(positionLocation)
            GLES20.glVertexAttribPointer(positionLocation, 3, GLES20.GL_FLOAT, false, 0, mesh.buffer)
            GLES20.glDrawArrays(mesh.mode, 0, mesh.count)
            GLES20.glDisableVertexAttribArray(positionLocation)
        }

        private fun identity(): FloatArray = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

        private fun createProgram(vertex: String, fragment: String): Int {
            fun compile(type: Int, source: String): Int {
                val shader = GLES20.glCreateShader(type)
                GLES20.glShaderSource(shader, source)
                GLES20.glCompileShader(shader)
                val status = IntArray(1)
                GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
                check(status[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shader) }
                return shader
            }
            val vs = compile(GLES20.GL_VERTEX_SHADER, vertex)
            val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
            val result = GLES20.glCreateProgram()
            GLES20.glAttachShader(result, vs)
            GLES20.glAttachShader(result, fs)
            GLES20.glLinkProgram(result)
            val status = IntArray(1)
            GLES20.glGetProgramiv(result, GLES20.GL_LINK_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(result) }
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            return result
        }

        private fun createCube(): Mesh {
            val v = floatArrayOf(
                -0.5f,-0.5f,0.5f, 0.5f,-0.5f,0.5f, 0.5f,0.5f,0.5f, -0.5f,-0.5f,0.5f, 0.5f,0.5f,0.5f, -0.5f,0.5f,0.5f,
                0.5f,-0.5f,-0.5f, -0.5f,-0.5f,-0.5f, -0.5f,0.5f,-0.5f, 0.5f,-0.5f,-0.5f, -0.5f,0.5f,-0.5f, 0.5f,0.5f,-0.5f,
                -0.5f,-0.5f,-0.5f, -0.5f,-0.5f,0.5f, -0.5f,0.5f,0.5f, -0.5f,-0.5f,-0.5f, -0.5f,0.5f,0.5f, -0.5f,0.5f,-0.5f,
                0.5f,-0.5f,0.5f, 0.5f,-0.5f,-0.5f, 0.5f,0.5f,-0.5f, 0.5f,-0.5f,0.5f, 0.5f,0.5f,-0.5f, 0.5f,0.5f,0.5f,
                -0.5f,0.5f,0.5f, 0.5f,0.5f,0.5f, 0.5f,0.5f,-0.5f, -0.5f,0.5f,0.5f, 0.5f,0.5f,-0.5f, -0.5f,0.5f,-0.5f,
                -0.5f,-0.5f,-0.5f, 0.5f,-0.5f,-0.5f, 0.5f,-0.5f,0.5f, -0.5f,-0.5f,-0.5f, 0.5f,-0.5f,0.5f, -0.5f,-0.5f,0.5f
            )
            return Mesh(v)
        }

        private fun createSphere(latitudes: Int, longitudes: Int): Mesh {
            val values = ArrayList<Float>()
            for (lat in 0 until latitudes) {
                val a0 = Math.PI * (-0.5 + lat.toDouble() / latitudes)
                val a1 = Math.PI * (-0.5 + (lat + 1).toDouble() / latitudes)
                for (lon in 0 until longitudes) {
                    val b0 = 2.0 * Math.PI * lon / longitudes
                    val b1 = 2.0 * Math.PI * (lon + 1) / longitudes
                    fun point(a: Double, b: Double) = floatArrayOf(
                        (cos(a) * cos(b)).toFloat(), sin(a).toFloat(), (cos(a) * sin(b)).toFloat()
                    )
                    val p00 = point(a0, b0); val p01 = point(a0, b1)
                    val p10 = point(a1, b0); val p11 = point(a1, b1)
                    listOf(p00,p10,p11, p00,p11,p01).forEach { values.addAll(it.toList()) }
                }
            }
            return Mesh(values.toFloatArray())
        }

        private fun createCylinder(segments: Int): Mesh {
            val values = ArrayList<Float>()
            for (i in 0 until segments) {
                val a0 = 2.0 * Math.PI * i / segments
                val a1 = 2.0 * Math.PI * (i + 1) / segments
                val x0 = cos(a0).toFloat(); val z0 = sin(a0).toFloat()
                val x1 = cos(a1).toFloat(); val z1 = sin(a1).toFloat()
                val quad = floatArrayOf(
                    x0,-0.5f,z0, x1,-0.5f,z1, x1,0.5f,z1,
                    x0,-0.5f,z0, x1,0.5f,z1, x0,0.5f,z0
                )
                values.addAll(quad.toList())
            }
            return Mesh(values.toFloatArray())
        }

        private fun createGrid(): Mesh {
            val values = ArrayList<Float>()
            for (i in -12..12) {
                val v = i * 0.5f
                values.addAll(listOf(-6f, 0.006f, v, 6f, 0.006f, v))
                values.addAll(listOf(v, 0.006f, -6f, v, 0.006f, 6f))
            }
            return Mesh(values.toFloatArray(), GLES20.GL_LINES)
        }

        companion object {
            private const val VERTEX_SHADER = """
                attribute vec3 aPosition;
                uniform mat4 uMvp;
                void main() { gl_Position = uMvp * vec4(aPosition, 1.0); }
            """
            private const val FRAGMENT_SHADER = """
                precision mediump float;
                uniform vec4 uColor;
                void main() { gl_FragColor = uColor; }
            """
        }
    }
}
