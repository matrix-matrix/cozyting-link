package com.cozyting.app

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat

/** AAC-LC 48 kHz 立体声 256 kbps；每输入 1024 帧 PCM 产出一个原始 AU（不含 ADTS）。 */
class AacEncoder(private val onAu: (ByteArray) -> Unit) {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48_000, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 4 * 2)
        }
        configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
    }
    private val info = MediaCodec.BufferInfo()
    private var frames = 0L
    var produced = 0L
        private set
    @Volatile var lostInput = 0L
        private set
    @Volatile var recoveredInput = 0L
        private set
    @Volatile var peakCaptureMs = 0
        private set
    @Volatile var peakOutputMs = 0
        private set
    private var lastInputNs = 0L
    private var lastOutputNs = 0L

    fun resetTiming() {
        lastInputNs = 0
        lastOutputNs = 0
        peakCaptureMs = 0
        peakOutputMs = 0
    }

    fun encode(pcm: ByteArray, len: Int) {
        val start = System.nanoTime()
        if (lastInputNs != 0L) peakCaptureMs = maxOf(peakCaptureMs, ((start-lastInputNs)/1_000_000).toInt())
        lastInputNs = start
        var inIdx = codec.dequeueInputBuffer(0)
        if (inIdx < 0) {
            // Returning ready output buffers can free the input queue.
            // Retry only within the original 20 ms deadline.
            val end = start + 20_000_000L
            while (inIdx < 0) {
                drain()
                val remainingUs = (end-System.nanoTime())/1_000
                if (remainingUs <= 0) break
                inIdx = codec.dequeueInputBuffer(minOf(remainingUs, 4_000L))
            }
            if (inIdx >= 0) recoveredInput++
        }
        if (inIdx >= 0) {
            codec.getInputBuffer(inIdx)!!.apply { clear(); put(pcm, 0, len) }
            codec.queueInputBuffer(inIdx, 0, len, frames * 1_000_000 / 48_000, 0)
            frames += len / 4
        } else lostInput++
        drain()
    }

    private fun drain() {
        while (true) {
            val out = codec.dequeueOutputBuffer(info, 0)
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (out < 0) break
            try {
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                    val b = ByteArray(info.size)
                    codec.getOutputBuffer(out)!!.apply { position(info.offset); get(b) }
                    val now = System.nanoTime()
                    if (lastOutputNs != 0L) peakOutputMs = maxOf(peakOutputMs, ((now-lastOutputNs)/1_000_000).toInt())
                    lastOutputNs = now
                    produced++
                    onAu(b)
                }
            } finally {
                codec.releaseOutputBuffer(out, false)
            }
        }
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release()
    }
}
