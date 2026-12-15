package org.neurocore.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Lightweight CPU 3D perspective renderer for the articulated NeuroCore humanoid.
 * Uses Android Canvas rather than a dedicated GL surface so it can safely live
 * inside a scrolling Compose screen on a wide range of Android GPU drivers.
 */
class HumanBody3DView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    @Volatile private var positionX = 0f
    @Volatile private var walking = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var frame = 0

    fun setAgentPose(positionX: Float, walking: Boolean) {
        this.positionX = positionX.coerceIn(-4f, 4f)
        this.walking = walking
        invalidate()
    }

    private data class P(val x: Float, val y: Float, val z: Float)

    private fun project(p: P, w: Float, h: Float): android.graphics.PointF {
        val cameraZ = 7.8f
        val depth = (cameraZ - p.z).coerceAtLeast(1.2f)
        val focal = min(w, h) * 1.48f
        val sx = w * 0.5f + p.x * focal / depth
        val sy = h * 0.77f - (p.y - 0.72f) * focal / depth
        return android.graphics.PointF(sx, sy)
    }

    private fun line(canvas: Canvas, a: P, b: P, w: Float, h: Float, color: Int, width: Float) {
        val pa = project(a, w, h)
        val pb = project(b, w, h)
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width * (7.8f / (7.8f - (a.z + b.z) * 0.5f)).coerceIn(0.55f, 1.5f)
        canvas.drawLine(pa.x, pa.y, pb.x, pb.y, paint)
    }

    private fun joint(canvas: Canvas, p: P, w: Float, h: Float, color: Int, radius: Float) {
        val s = project(p, w, h)
        val depth = (7.8f - p.z).coerceAtLeast(1.2f)
        paint.color = color
        paint.style = Paint.Style.FILL
        canvas.drawCircle(s.x, s.y, radius * 7.8f / depth, paint)
    }

    private fun volume(canvas: Canvas, p: P, rx: Float, ry: Float, w: Float, h: Float, color: Int) {
        val c = project(p, w, h)
        val depth = (7.8f - p.z).coerceAtLeast(1.2f)
        val scale = 7.8f / depth
        paint.color = color
        paint.style = Paint.Style.FILL
        canvas.drawOval(c.x - rx * scale, c.y - ry * scale, c.x + rx * scale, c.y + ry * scale, paint)
        paint.color = 0x335FFFFFF
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, 1.2f * scale)
        canvas.drawArc(c.x - rx * scale, c.y - ry * scale, c.x + rx * scale, c.y + ry * scale, 205f, 125f, false, paint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        canvas.drawColor(0xFF07111F.toInt())

        // Perspective ground plane, drawn in the same 3D coordinate system.
        for (i in -8..8) {
            line(canvas, P(i * 0.5f, 0f, -4f), P(i * 0.5f, 0f, 4f), w, h, 0xFF28445F.toInt(), 1f)
            line(canvas, P(-4f, 0f, i * 0.5f), P(4f, 0f, i * 0.5f), w, h, 0xFF28445F.toInt(), 1f)
        }

        val t = frame * 0.10f
        val gait = if (walking) kotlin.math.sin(t).toFloat() else 0f
        val stride = if (walking) kotlin.math.cos(t).toFloat() * 0.12f else 0f
        val x = positionX * 0.24f
        fun p(px: Float, py: Float, pz: Float = 0f) = P(px + x, py, pz)

        // Soft ground shadow.
        val shadow = project(p(0f, 0.015f, 0.12f), w, h)
        paint.color = 0x55000000
        paint.style = Paint.Style.FILL
        canvas.drawOval(shadow.x - 42f, shadow.y - 7f, shadow.x + 42f, shadow.y + 7f, paint)

        // Body volumes behind the articulated skeleton.
        volume(canvas, p(0f, 1.82f), 0.13f, 0.16f, w, h, 0xFFE0B79C.toInt())
        volume(canvas, p(0f, 1.27f), 0.25f, 0.34f, w, h, 0xFF347DB6.toInt())
        volume(canvas, p(0f, 0.91f), 0.20f, 0.14f, w, h, 0xFF315F8C.toInt())
        volume(canvas, p(0f, 1.61f), 0.07f, 0.10f, w, h, 0xFFE0B79C.toInt())

        for (side in listOf(-1f, 1f)) {
            volume(canvas, p(side * 0.36f, 1.23f), 0.10f, 0.22f, w, h, 0xFF347DB6.toInt())
            volume(canvas, p(side * 0.49f, 0.95f, 0.03f), 0.075f, 0.18f, w, h, 0xFFE0B79C.toInt())
            volume(canvas, p(side * 0.57f, 0.73f, 0.04f), 0.075f, 0.09f, w, h, 0xFFE0B79C.toInt())
            volume(canvas, p(side * 0.14f, 0.69f, 0.01f), 0.11f, 0.24f, w, h, 0xFF315F8C.toInt())
            volume(canvas, p(side * (0.17f + stride), 0.30f, 0.02f), 0.08f, 0.21f, w, h, 0xFF315F8C.toInt())
            volume(canvas, p(side * (0.18f + stride), 0.07f, 0.19f), 0.10f, 0.06f, w, h, 0xFFE0B79C.toInt())
        }

        val boneColor = 0xFFDCEBFA.toInt()
        val jointColor = 0xFFFFC49D.toInt()
        fun bone(a: P, b: P, thickness: Float = 4f) {
            line(canvas, a, b, w, h, boneColor, thickness)
            joint(canvas, a, w, h, jointColor, 4f)
            joint(canvas, b, w, h, jointColor, 4f)
        }

        // Spine, pelvis, neck.
        bone(p(0f, 0.92f), p(0f, 1.42f), 5f)
        bone(p(0f, 1.42f), p(0f, 1.63f), 4f)
        bone(p(-0.22f, 0.91f), p(0.22f, 0.91f), 4f)
        bone(p(-0.25f, 1.39f), p(0.25f, 1.39f), 4f)

        // Arms, palms and five individually articulated fingers on each hand.
        for (side in listOf(-1f, 1f)) {
            val shoulder = p(side * 0.28f, 1.37f)
            val elbow = p(side * (0.43f + gait * 0.025f), 1.08f, 0.02f)
            val wrist = p(side * (0.53f + gait * 0.045f), 0.82f, 0.04f)
            val palm = p(side * 0.57f, 0.73f, 0.04f)
            bone(shoulder, elbow, 5f); bone(elbow, wrist, 4f); bone(wrist, palm, 3f)
            for (finger in 0..4) {
                val spread = (finger - 2) * 0.045f
                val endX = side * (0.57f + spread)
                val endY = 0.66f - (if (finger == 2) 0.10f else 0f) - abs(finger - 2) * 0.012f
                val mid = p(endX, endY + 0.055f, 0.045f)
                val tip = p(endX + side * 0.008f, endY, 0.055f)
                bone(palm, mid, 2.3f); bone(mid, tip, 2f)
            }
        }

        // Legs, knees, ankles, feet and five toes on each foot.
        for (side in listOf(-1f, 1f)) {
            val hip = p(side * 0.13f, 0.90f)
            val knee = p(side * (0.16f + stride), 0.49f, 0.02f)
            val ankle = p(side * 0.17f, 0.10f, 0.02f)
            val foot = p(side * 0.18f, 0.07f, 0.22f)
            bone(hip, knee, 6f); bone(knee, ankle, 5f); bone(ankle, foot, 3f)
            for (toe in 0..4) {
                val spread = (toe - 2) * 0.045f
                bone(foot, p(side * (0.18f + spread), 0.045f, 0.39f - abs(toe - 2) * 0.018f), 2f)
            }
        }

        // Head and torso highlights.
        joint(canvas, p(0f, 1.83f), w, h, 0xFFFFD6B8.toInt(), 15f)
        joint(canvas, p(0f, 1.23f), w, h, 0xFF65B7EF.toInt(), 10f)

        frame++
        if (walking) postInvalidateDelayed(33L)
    }
}
