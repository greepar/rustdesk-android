package com.carriez.flutter_hbb

import android.annotation.TargetApi
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

@TargetApi(29)
internal class SurfaceEncoder private constructor(
    private val codec: MediaCodec,
    val surface: Surface,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrate: Int,
    private val capabilities: MediaCodecInfo.VideoCapabilities
) : Closeable {
    val name: String get() = codec.name
    private val info = MediaCodec.BufferInfo()

    companion object {
        // Keep the negotiated MIME type. Only the session may choose another codec.
        fun open(mime: String, width: Int, height: Int, maxEdge: Int,
                 refreshHz: Float, requestedFps: Int, bitrate: Int): SurfaceEncoder {
            require(mime == "video/avc" || mime == "video/hevc")
            require(width > 0 && height > 0 && maxEdge > 0 && bitrate > 0)
            val limit = minOf(requestedFps, refreshHz.roundToInt(), 120)
            require(limit > 0)
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
                it.isEncoder && it.isHardwareAccelerated && !it.isAlias && mime in it.supportedTypes
            }
            val longest = maxOf(width, height)
            val failure = IOException("No usable hardware encoder for $mime")
            for (edge in listOf(minOf(longest, maxEdge), 1920, 1280, 960, 640)
                .distinct().filter { it <= minOf(longest, maxEdge) }) {
                for (rate in listOf(limit, 60, 30, 24, 15).distinct().filter { it <= limit }) {
                    for (encoder in codecs) {
                        val caps = encoder.getCapabilitiesForType(mime)
                        if (MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in caps.colorFormats) continue
                        val video = caps.videoCapabilities ?: continue
                        fun scale(value: Int, alignment: Int) =
                            (value.toLong() * edge / longest / alignment * alignment).toInt()
                        val w = scale(width, maxOf(2, video.widthAlignment))
                        val h = scale(height, maxOf(2, video.heightAlignment))
                        if (!video.areSizeAndRateSupported(w, h, rate.toDouble())) continue
                        val bits = video.bitrateRange.clamp(bitrate)
                        val format = MediaFormat.createVideoFormat(mime, w, h).apply {
                            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                            val cbr = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                            if (caps.encoderCapabilities.isBitrateModeSupported(cbr)) {
                                setInteger(MediaFormat.KEY_BITRATE_MODE, cbr)
                            }
                            setInteger(MediaFormat.KEY_BIT_RATE, bits)
                            setInteger(MediaFormat.KEY_FRAME_RATE, rate)
                            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, rate.toFloat())
                            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                        }
                        try {
                            val codec = MediaCodec.createByCodecName(encoder.name)
                            var surface: Surface? = null
                            try {
                                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                                surface = codec.createInputSurface()
                                codec.start()
                                return SurfaceEncoder(codec, surface, w, h, rate, bits, video)
                            } catch (e: Exception) {
                                surface?.release()
                                codec.release()
                                throw e
                            }
                        } catch (e: Exception) {
                            if (e !is IOException && e !is IllegalArgumentException && e !is IllegalStateException) throw e
                            failure.addSuppressed(e)
                        }
                    }
                }
            }
            throw failure
        }
    }

    fun updateBitrate(bits: Int): Int {
        require(bits > 0)
        val target = capabilities.bitrateRange.clamp(bits)
        codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, target) })
        return target
    }

    fun requestKeyFrame() {
        codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
    }

    fun finish() = codec.signalEndOfInputStream()

    // Consume synchronously, including codec config. Both arguments expire on return.
    fun drain(timeoutUs: Long, consume: (ByteBuffer, MediaCodec.BufferInfo) -> Unit): Boolean {
        val index = codec.dequeueOutputBuffer(info, timeoutUs)
        if (index < 0) return false
        try {
            if (info.size > 0) consume(checkNotNull(codec.getOutputBuffer(index)), info)
            return info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        } finally {
            codec.releaseOutputBuffer(index, false)
        }
    }

    override fun close() {
        surface.release()
        codec.release()
    }
}
