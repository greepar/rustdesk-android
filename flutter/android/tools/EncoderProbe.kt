package com.carriez.flutter_hbb

import android.graphics.Bitmap
import android.graphics.Paint
import android.media.MediaCodec
import android.os.SystemClock
import java.io.File
import java.nio.channels.FileChannel
import java.util.Random

fun main(args: Array<String>) {
    val directory = File(args[0])
    for (mime in listOf("video/avc", "video/hevc")) {
        for (edge in listOf(1280, 1920)) {
            SurfaceEncoder.open(mime, 1080, 2160, edge, args[1].toFloat(), 120, 6000000).use { encoder ->
                check(encoder.fps <= args[1].toFloat() + 0.5 && encoder.height <= edge)
                val file = File(directory, "${edge}.${mime.substringAfter('/')}")
                file.outputStream().channel.use { output -> exercise(encoder, output) }
            }
        }
    }
}

private fun exercise(encoder: SurfaceEncoder, output: FileChannel) {
    var frames = 0
    var keys = 0
    val bytes = LongArray(2)
    var first = -1L
    var last = 0L
    fun drain(timeout: Long) = encoder.drain(timeout) { buffer, info ->
        while (buffer.hasRemaining()) output.write(buffer)
        if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) keys++
        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
            frames++
            if (first < 0) first = info.presentationTimeUs
            last = info.presentationTimeUs
            val elapsed = last - first
            if (elapsed in 500000L until 1500000L) bytes[0] += info.size.toLong()
            if (elapsed in 2500000L until 3500000L) bytes[1] += info.size.toLong()
        }
    }
    val paint = Paint().apply { color = -1 }
    val random = Random(1)
    val texture = Bitmap.createBitmap(IntArray(512 * 512) { random.nextInt() or 0xff000000.toInt() },
        512, 512, Bitmap.Config.ARGB_8888)
    val start = SystemClock.elapsedRealtime()
    var i = 0
    while (SystemClock.elapsedRealtime() - start < 4000) {
        if (i == 2 * encoder.fps) {
            check(encoder.updateBitrate(2000000) == 2000000)
            encoder.requestKeyFrame()
        }
        val canvas = encoder.surface.lockHardwareCanvas()
        try {
            canvas.drawColor(0xff123456.toInt())
            canvas.drawBitmap(texture, -random.nextInt(64).toFloat(), -random.nextInt(128).toFloat(), null)
            canvas.drawCircle((i * 9 % encoder.width).toFloat(), 150f, 80f, paint)
        } finally {
            encoder.surface.unlockCanvasAndPost(canvas)
        }
        i++
        val deadline = start + i * 1000L / encoder.fps
        do {
            drain(1000)
        } while (SystemClock.elapsedRealtime() < deadline)
    }
    texture.recycle()
    encoder.finish()
    val timeout = SystemClock.elapsedRealtime() + 3000
    while (!drain(10000)) check(SystemClock.elapsedRealtime() < timeout)
    check(keys >= 2 && frames > 1 && last > first)
    println("${encoder.name} ${encoder.width}x${encoder.height} bps=${bytes[0]*8}->${bytes[1]*8} cap=${encoder.fps} frames=$frames keys=$keys fps=${(frames - 1) * 1e6 / (last - first)}")
}
