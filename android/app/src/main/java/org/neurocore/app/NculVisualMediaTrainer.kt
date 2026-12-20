package org.neurocore.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Feeds package-owned still images and sampled video frames through the same visual encoder as CameraX. */
object NculVisualMediaTrainer {
    private const val WIDTH = 96
    private const val HEIGHT = 96
    private const val FRAME_INTERVAL_MS = 250L
    private const val MAX_VIDEO_FRAMES = 64

    data class Result(val frameCount: Int, val lastVisualTrackId: Long)

    suspend fun process(file: File, mediaType: String): Result = withContext(Dispatchers.IO) {
        require(file.isFile) { "Медиафайл не найден." }
        require(NeuroCoreBridge.isLoaded()) { "Нативное ядро NeuroCore ещё не загружено." }
        when (mediaType) {
            "image/png", "image/jpeg", "image/webp" -> {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                    ?: throw IllegalArgumentException("Не удалось прочитать изображение.")
                try { Result(1, processBitmap(bitmap)) } finally { bitmap.recycle() }
            }
            "video/mp4" -> processVideo(file)
            else -> throw IllegalArgumentException("Формат $mediaType пока не поддерживается.")
        }
    }

    private fun processVideo(file: File): Result {
        val retriever = MediaMetadataRetriever()
        var processed = 0
        var lastTrackId = 0L
        try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            require(duration > 0L) { "Не удалось определить длительность видео." }
            var timeMs = 0L
            while (timeMs < duration && processed < MAX_VIDEO_FRAMES) {
                val frame = retriever.getFrameAtTime(
                    timeMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST
                )
                if (frame != null) {
                    try {
                        val observed = processBitmap(frame)
                        if (observed > 0L) lastTrackId = observed
                        processed++
                    } finally { frame.recycle() }
                }
                timeMs += FRAME_INTERVAL_MS
            }
        } finally {
            retriever.release()
        }
        require(processed > 0) { "В видео не удалось извлечь кадры." }
        return Result(processed, lastTrackId)
    }

    private fun processBitmap(source: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(source, WIDTH, HEIGHT, true)
        try {
            val argb = IntArray(WIDTH * HEIGHT)
            scaled.getPixels(argb, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
            val grayscale = ByteArray(WIDTH * HEIGHT)
            for (index in argb.indices) {
                val pixel = argb[index]
                val red = (pixel shr 16) and 0xff
                val green = (pixel shr 8) and 0xff
                val blue = pixel and 0xff
                grayscale[index] = ((red * 299 + green * 587 + blue * 114) / 1000).toByte()
            }
            NeuroCoreBridge.processVisualFrame(grayscale, WIDTH, HEIGHT)
            return NeuroCoreBridge.observeVisualFrame()
        } finally {
            if (scaled !== source) scaled.recycle()
        }
    }
}
