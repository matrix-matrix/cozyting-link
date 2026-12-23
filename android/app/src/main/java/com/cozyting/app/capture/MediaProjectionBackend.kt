package com.cozyting.app.capture

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.projection.MediaProjection
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 标准投屏采集后端（API 29–36 默认零依赖兜底）。
 *
 * 此引擎只处理全局媒体。开关手机静音无需重建 AudioRecord 或再次请求授权。
 */
class MediaProjectionBackend(
    private val projection: MediaProjection,
    private val isSessionRunning: () -> Boolean,
    private val onEvent: (String) -> Unit,
) : AudioCaptureBackend {
    private val captureGen = AtomicLong(0L)
    private val active = AtomicBoolean(false)

    @Volatile private var record: AudioRecord? = null
    @Volatile private var captureThread: Thread? = null
    @Volatile private var frameCallback: ((ByteArray, Int) -> Unit)? = null
    @Volatile private var fatalCallback: ((String) -> Unit)? = null
    override fun start(
        request: AudioCaptureBackend.CaptureRequest,
        onPcmFrame: (pcm: ByteArray, length: Int) -> Unit,
        onFatalError: (reasonZh: String) -> Unit,
    ): AudioCaptureBackend.StartResult {
        if (!request.isGlobalProjection())
            return AudioCaptureBackend.StartResult.Failed("系统投屏需要选择全局媒体")
        frameCallback = onPcmFrame
        fatalCallback = onFatalError
        return startInternal(request.keepLocalOutput)
    }

    override fun switchCapture(request: AudioCaptureBackend.CaptureRequest): AudioCaptureBackend.StartResult {
        if (!active.get() || !isSessionRunning() || !request.isGlobalProjection()) {
            return AudioCaptureBackend.StartResult.Failed("无效的全局媒体会话")
        }
        return started(request.keepLocalOutput)
    }

    override fun hotSwitchUid(newUid: Int, keepLocalOutput: Boolean) =
        AudioCaptureBackend.StartResult.Failed("系统投屏仅支持全局媒体")

    private fun started(keepLocalOutput: Boolean) = AudioCaptureBackend.StartResult.Started(
        if (keepLocalOutput) AudioCaptureBackend.LocalMuteHandling.KEEP_LOCAL_OUTPUT
        else AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE,
        "AudioPlaybackCapture scope=GLOBAL_MEDIA",
    )

    override fun stop() {
        active.set(false)
        stopCaptureLoopOnly()
        frameCallback = null
        fatalCallback = null
    }

    private fun stopCaptureLoopOnly() {
        captureGen.incrementAndGet()
        val oldRec = record
        record = null
        val oldThread = captureThread
        captureThread = null
        runCatching { oldRec?.stop() }
        oldThread?.interrupt()
        if (oldThread != null && oldThread !== Thread.currentThread()) {
            runCatching { oldThread.join(500) }
        }
        runCatching { oldRec?.release() }
    }

    private fun startInternal(keepLocalOutput: Boolean): AudioCaptureBackend.StartResult {
        val config = try {
            PlaybackCaptureFactory.build(projection, CaptureScopeMode.GLOBAL_MEDIA, -1)
        } catch (e: Exception) {
            return AudioCaptureBackend.StartResult.Failed("无法构建媒体采集规则：${e.message}")
        }
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(AudioCaptureBackend.SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val chunk = AudioCaptureBackend.BYTES_PER_FRAME
        val minBuf = AudioRecord.getMinBufferSize(
            AudioCaptureBackend.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )

        val retryDelaysMs = longArrayOf(0L, 60L, 150L)
        var rec: AudioRecord? = null
        var lastBuildErr: String? = null
        for (delayMs in retryDelaysMs) {
            if (!isSessionRunning()) {
                return AudioCaptureBackend.StartResult.Failed("投送会话已停止")
            }
            if (delayMs > 0L) {
                runCatching { Thread.sleep(delayMs) }
                if (!isSessionRunning()) {
                    return AudioCaptureBackend.StartResult.Failed("投送会话已停止")
                }
            }
            @Suppress("MissingPermission")
            val attempt = try {
                AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setAudioPlaybackCaptureConfig(config)
                    // 4×chunk ≈ 85ms 紧致捕获环缓，降低捕获侧积压
                    .setBufferSizeInBytes(maxOf(chunk * 4, minBuf))
                    .build()
            } catch (e: Exception) {
                lastBuildErr = "AudioRecord 创建失败（可能被拒绝捕获）：${e.message}"
                null
            }
            if (attempt != null) {
                if (attempt.state == AudioRecord.STATE_INITIALIZED) {
                    rec = attempt
                    break
                } else {
                    lastBuildErr = "AudioRecord 未初始化，拒绝捕获或设备不支持"
                    runCatching { attempt.release() }
                }
            }
        }
        val initializedRec = rec
            ?: return AudioCaptureBackend.StartResult.Failed(
                lastBuildErr ?: "AudioRecord 未初始化，拒绝捕获或设备不支持",
            )

        try {
            initializedRec.startRecording()
            check(initializedRec.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        } catch (e: Exception) {
            runCatching { initializedRec.release() }
            return AudioCaptureBackend.StartResult.Failed("启动媒体采集失败：${e.javaClass.simpleName}")
        }
        record = initializedRec
        active.set(true)
        val myGen = captureGen.incrementAndGet()
        val status = "AudioPlaybackCapture 已开始（scope=GLOBAL_MEDIA, state=${initializedRec.recordingState}）"
        onEvent(status)

        captureThread = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
            val buf = ByteArray(chunk)
            while (active.get() && isSessionRunning() && captureGen.get() == myGen) {
                var off = 0
                while (off < chunk && active.get() && isSessionRunning() && captureGen.get() == myGen) {
                    val n = initializedRec.read(buf, off, chunk - off)
                    if (n <= 0) {
                        if (active.get() && isSessionRunning() && captureGen.get() == myGen) {
                            onEvent("AudioRecord.read 返回 $n")
                        }
                        return@Thread
                    }
                    off += n
                }
                if (captureGen.get() != myGen || !active.get()) break
                frameCallback?.invoke(buf, chunk)
            }
        }, "audio-capture-$myGen").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }

        return started(keepLocalOutput)
    }
}
