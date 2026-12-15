package org.neurocore.app

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DrawingTrainingResult(
    val processedFrames: Int,
    val learnedPrototypes: Int,
    val skippedFrames: Int,
    val message: String
)

/**
 * Teaches the existing visual cortex prototypes from user-supplied lesson frames.
 * This is visual recognition/association training, not a pixel-generating diffusion model.
 * All decoded frames are transient and released immediately after feature extraction.
 */
object DrawingTrainer {
    private const val INPUT_SIZE = 64
    private const val MAX_VIDEO_FRAMES = 6
    private const val MAX_TOTAL_FRAMES = 80
    private const val MAX_IMAGE_BYTES = 80L * 1024L * 1024L

    suspend fun trainLesson(
        context: android.content.Context,
        title: String,
        stages: List<DrawingStage>
    ): DrawingTrainingResult = withContext(Dispatchers.IO) {
        var processed = 0
        var learned = 0
        var skipped = 0
        var resourcePaused = false
        val governor = ResourceGovernor(context.applicationContext)
        val root = File(context.filesDir, "drawing_lessons/media")
        val safeTitle = title.trim().take(80).ifBlank { "Урок рисования" }

        fun teach(bitmap: Bitmap, label: String) {
            if (processed >= MAX_TOTAL_FRAMES || !governor.mayRunTraining(governor.snapshot())) { skipped++; resourcePaused = true; return }
            val scaled = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
            try {
                val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
                scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
                val gray = ByteArray(pixels.size)
                for (i in pixels.indices) {
                    val color = pixels[i]
                    val r = (color shr 16) and 0xff
                    val g = (color shr 8) and 0xff
                    val b = color and 0xff
                    gray[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
                }
                val learnedId = synchronized(NeuroCoreBridge.stateLock) {
                    NeuroCoreBridge.processVisualFrame(gray, INPUT_SIZE, INPUT_SIZE)
                    // Keep the frame descriptor paired with its label even if the camera is active.
                    NeuroCoreBridge.teachVisual(label, intArrayOf(0))
                }
                if (learnedId > 0L) learned++ else skipped++
                processed++
                gray.fill(0)
                pixels.fill(0)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
        }

        for ((stageIndex, stage) in stages.withIndex()) {
            if (processed >= MAX_TOTAL_FRAMES || resourcePaused) break
            val video = File(root, stage.videoFile)
            val image = File(root, stage.imageFile)
            val label = "$safeTitle · этап ${stageIndex + 1}"
            if (video.isFile && video.length() in 1..MAX_IMAGE_BYTES) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(video.absolutePath)
                    val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()?.coerceAtLeast(1L) ?: 1L
                    val count = minOf(MAX_VIDEO_FRAMES, MAX_TOTAL_FRAMES - processed)
                    for (frameIndex in 0 until count) {
                        val timeUs = (durationMs * 1000L * frameIndex / count).coerceAtLeast(0L)
                        if (resourcePaused) break
                        val frame = if (Build.VERSION.SDK_INT >= 27)
                            retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256)
                        else retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (frame != null) {
                            try { teach(frame, label) } finally { frame.recycle() }
                        } else skipped++
                    }
                } catch (_: Exception) {
                    skipped++
                } finally {
                    runCatching { retriever.release() }
                }
            } else skipped++

            if (!resourcePaused && processed < MAX_TOTAL_FRAMES && image.isFile && image.length() in 1..MAX_IMAGE_BYTES) {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(image.absolutePath, bounds)
                var sampleSize = 1
                while (bounds.outWidth / sampleSize > 256 || bounds.outHeight / sampleSize > 256) sampleSize *= 2
                val options = android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                val bitmap = android.graphics.BitmapFactory.decodeFile(image.absolutePath, options)
                if (bitmap != null) {
                    try { teach(bitmap, label) } finally { bitmap.recycle() }
                } else skipped++
            } else skipped++
        }
        DrawingTrainingResult(
            processed, learned, skipped,
            if (resourcePaused) "Обучение остановлено защитой ресурсов устройства."
            else if (learned > 0) "Зрительная кора получила $learned обучающих образцов из видео и целевых изображений."
            else "Образцы не попали в зрительную память. Проверь, загружено ли нативное ядро."
        )
    }
}
