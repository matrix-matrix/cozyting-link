package com.cozyting.app.capture.shell

import android.content.Context
import android.os.SystemClock
import com.cozyting.app.R
import com.cozyting.app.capture.AudioCaptureBackend
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.diag.AppLog
import com.cozyting.app.ui.AppLocaleManager
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.DataInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 内置无线调试音频采集后端（API 30+，零外部 App 依赖）。
 *
 * 生命周期：
 * 1. 仅在本机环回 `127.0.0.1` 打开两个临时随机端口（`.ctl` + `.pcm`）并生成 256-bit 随机 Token
 *    （规避 Android 11–17 SELinux MLS 对 `shell` 连接 `untrusted_app` 抽象 `LocalSocket` 的拦截）；
 * 2. 发现本机 `_adb-tls-connect._tcp.` 端口，通过已保存的无线调试证书经 `WirelessAdbShellClient` 点火拉起
 *    `uid=2000` 的 `ShellAudioHelperMain`；
 * 3. 双通道完成常量时间 Token 校验后立即关闭监听端口，下发 `start_single_uid` 或 `start_global_media`；
 * 4. 启动 `500ms` 心跳线程（容忍短暂后台调度超时）与 `MAX_PRIORITY` PCM 读取线程，运行期支持 `update_uid`
 *    零弹窗热切源；若 Helper 因系统省电冻结或内存回收意外退出，在限频窗口内自动尝试静默重建，保持音箱会话不断。
 */
class ShellCaptureBackend(
    private val context: Context,
    private val isSessionRunning: () -> Boolean,
    private val onEvent: (String) -> Unit,
    private val onRoute: ((Int, String) -> Unit)? = null,
    private val prepareRestart: () -> Boolean = { true },
    private val afterRestart: (Boolean) -> Unit = {},
    private val onDiscoveryUnavailable: () -> Unit = {},
) : AudioCaptureBackend {
    companion object {
        private const val TAG = "ShellCaptureBackend"
    }

    private sealed class CommandOutcome {
        data class Ok(val response: ShellCaptureProtocol.ParsedResponse) : CommandOutcome()
        data class Rejected(val response: ShellCaptureProtocol.ParsedResponse) : CommandOutcome()
        data object Timeout : CommandOutcome()
        data class Disconnected(val detail: String) : CommandOutcome()
    }

    private sealed class ConnectResult {
        data class Ok(
            val ctlSocket: Socket,
            val pcmSocket: Socket,
            val ctlWriter: BufferedWriter,
            val ctlReader: BufferedReader,
            val muteHandling: AudioCaptureBackend.LocalMuteHandling,
            val statusLine: String,
        ) : ConnectResult()

        data class Failed(val message: String) : ConnectResult()
    }

    private val active = AtomicBoolean(false)
    private val sessionGen = AtomicLong(0L)
    private val controlLock = Any()
    private val respawnLock = Any()
    private val heartbeatPolicy = HelperHeartbeatPolicy()

    @Volatile private var ctlServer: ServerSocket? = null
    @Volatile private var pcmServer: ServerSocket? = null
    @Volatile private var ctlSocket: Socket? = null
    @Volatile private var pcmSocket: Socket? = null
    @Volatile private var ctlWriter: BufferedWriter? = null
    @Volatile private var ctlReader: BufferedReader? = null
    @Volatile private var heartbeatThread: Thread? = null
    @Volatile private var pcmThread: Thread? = null
    @Volatile private var currentRequest = AudioCaptureBackend.CaptureRequest(CaptureScopeMode.SINGLE_APP, -1, false)
    private val currentUid get() = currentRequest.targetUid
    private val currentKeepLocal get() = currentRequest.keepLocalOutput
    private val currentScope get() = currentRequest.scopeMode
    @Volatile private var activePcmCallback: ((ByteArray, Int) -> Unit)? = null
    @Volatile private var activeFatalCallback: ((String) -> Unit)? = null

    override fun start(
        request: AudioCaptureBackend.CaptureRequest,
        onPcmFrame: (pcm: ByteArray, length: Int) -> Unit,
        onFatalError: (reasonZh: String) -> Unit,
    ): AudioCaptureBackend.StartResult {
        heartbeatPolicy.resetAll()
        activePcmCallback = onPcmFrame
        activeFatalCallback = onFatalError
        currentRequest = request

        return when (val connected = connectAndStartHelper(request, isRespawn = false)) {
            is ConnectResult.Ok -> {
                val gen = sessionGen.incrementAndGet()
                installTransport(connected)
                active.set(true)
                startHeartbeatThread(gen, onFatalError)
                startPcmReaderThread(gen, connected.pcmSocket, onPcmFrame, onFatalError)
                onEvent(connected.statusLine)
                AudioCaptureBackend.StartResult.Started(connected.muteHandling, connected.statusLine)
            }
            is ConnectResult.Failed -> {
                stop()
                AudioCaptureBackend.StartResult.Failed(connected.message)
            }
        }
    }

    override fun hotSwitchUid(newUid: Int, keepLocalOutput: Boolean): AudioCaptureBackend.StartResult =
        switchCapture(AudioCaptureBackend.CaptureRequest(CaptureScopeMode.SINGLE_APP, newUid, keepLocalOutput))

    private fun encodeRoute(request: AudioCaptureBackend.CaptureRequest, update: Boolean): String {
        val global = request.scopeMode == CaptureScopeMode.GLOBAL_MEDIA
        return ShellCaptureProtocol.encodeCommand(
            cmd = when {
                global -> ShellCaptureProtocol.CMD_START_GLOBAL_MEDIA
                update -> ShellCaptureProtocol.CMD_UPDATE_UID
                else -> ShellCaptureProtocol.CMD_START_SINGLE_UID
            },
            uid = if (global) -1 else request.targetUid,
            muteLocal = !request.keepLocalOutput,
            muteTargetTracks = !global && !request.keepLocalOutput && request.muteTargetTracks,
        )
    }

    /** Serialize route changes with helper recovery. Store one snapshot so a
     * respawn cannot combine the scope and UID of two different requests. */
    override fun switchCapture(request: AudioCaptureBackend.CaptureRequest): AudioCaptureBackend.StartResult =
        synchronized(respawnLock) {
            if (!active.get()) return@synchronized AudioCaptureBackend.StartResult.Failed("无感采集未处于运行状态")
            if (request.scopeMode == CaptureScopeMode.SINGLE_APP && request.targetUid < 0)
                return@synchronized AudioCaptureBackend.StartResult.Failed("目标 UID 无效")
            val prior = currentRequest
            val result = sendCommandBlocking(encodeRoute(request, update = true))
            if (result is CommandOutcome.Ok) {
                val mode = runCatching {
                    AudioCaptureBackend.LocalMuteHandling.valueOf(result.response.muteHandling)
                }.getOrNull()
                if (mode != null && request.accepts(mode)) {
                    currentRequest = request
                    return@synchronized AudioCaptureBackend.StartResult.Started(mode, result.response.status)
                }
            }
            // After a request to narrow the scope, never resume a global capture.
            if (prior.scopeMode == CaptureScopeMode.SINGLE_APP && prior.targetUid >= 0 && isSessionRunning() &&
                sendCommandBlocking(encodeRoute(prior, update = true)) is CommandOutcome.Ok) {
                return@synchronized AudioCaptureBackend.StartResult.Failed("音轨切换失败，已恢复原音源")
            }
            AudioCaptureBackend.StartResult.Failed("无感采集切换失败")
        }

    /** Only the global path can relinquish its record while the phone stays muted. */
    internal fun parkGlobal(): Boolean = synchronized(respawnLock) {
        active.get() && currentScope==CaptureScopeMode.GLOBAL_MEDIA &&
            sendCommandBlocking(ShellCaptureProtocol.encodeCommand(ShellCaptureProtocol.CMD_PARK_GLOBAL)) is CommandOutcome.Ok
    }

    internal fun refreshCapture(): Boolean = synchronized(respawnLock) {
        if (!active.get() || !isSessionRunning()) return@synchronized false
        switchCapture(currentRequest) is AudioCaptureBackend.StartResult.Started
    }

    internal fun restoreGlobal(): Boolean = synchronized(respawnLock) {
        if(!active.get() || currentScope!=CaptureScopeMode.GLOBAL_MEDIA) return@synchronized false
        val result=switchCapture(currentRequest)
        result is AudioCaptureBackend.StartResult.Started &&
            result.muteHandling==AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE
    }

    override fun stop() {
        val wasActive = active.getAndSet(false)
        sessionGen.incrementAndGet()
        if (wasActive) {
            runCatching {
                sendCommandBlocking(ShellCaptureProtocol.encodeCommand(ShellCaptureProtocol.CMD_STOP))
            }
        }
        val hb = heartbeatThread
        heartbeatThread = null
        hb?.interrupt()
        val pt = pcmThread
        pcmThread = null
        pt?.interrupt()

        closeTransportAndServers()
        activePcmCallback = null
        activeFatalCallback = null

        if (pt != null && pt !== Thread.currentThread()) runCatching { pt.join(400L) }
        if (hb != null && hb !== Thread.currentThread()) runCatching { hb.join(300L) }
    }

    private fun connectAndStartHelper(
        request: AudioCaptureBackend.CaptureRequest,
        isRespawn: Boolean,
    ): ConnectResult {
        val keyStore = PairingNotificationGuide.keyStore(context)
        if (!keyStore.isPaired()) {
            return ConnectResult.Failed(locStr(R.string.shell_err_not_paired))
        }
        val attemptGeneration = sessionGen.get()
        fun valid() = isSessionRunning() && sessionGen.get() == attemptGeneration
        val discovery = WirelessAdbDiscovery(context)
        val endpoint = discovery.waitForLocalConnection(
            timeoutMs = if (isRespawn) 8_000L else 6_000L, valid = ::valid
        ) ?: run {
            if (valid()) onDiscoveryUnavailable()
            return ConnectResult.Failed(locStr(R.string.shell_err_no_wireless_service))
        }

        val tokenBytes = ShellCaptureProtocol.generateRandomTokenBytes()
        val tokenHex = ShellCaptureProtocol.toHex(tokenBytes)

        var localCtlSrv: ServerSocket? = null
        var localPcmSrv: ServerSocket? = null
        var localCtl: Socket? = null
        var localPcm: Socket? = null
        return try {
            val loopback = InetAddress.getByName(ShellCaptureProtocol.LOOPBACK_HOST)
            val ctlSrv = ServerSocket(0, 2, loopback).apply { soTimeout = 7_000 }
            val pcmSrv = ServerSocket(0, 2, loopback).apply { soTimeout = 7_000 }
            localCtlSrv = ctlSrv
            localPcmSrv = pcmSrv
            val ctlPort = ctlSrv.localPort
            val pcmPort = pcmSrv.localPort
            ctlServer = ctlSrv
            pcmServer = pcmSrv

            val ctlRef = AtomicReference<Pair<Socket, BufferedReader>?>(null)
            val pcmRef = AtomicReference<Socket?>(null)
            val errRef = AtomicReference<String?>(null)
            val launchErrRef = AtomicReference<String?>(null)
            val handshakeDone = AtomicBoolean(false)
            val readyLatch = CountDownLatch(2)

            Thread({
                try {
                    val accepted = acceptVerifiedControlSocket(ctlSrv, tokenBytes)
                    if (accepted == null) {
                        errRef.compareAndSet(null, locStr(R.string.shell_err_helper_handshake))
                    } else {
                        ctlRef.set(accepted)
                    }
                } catch (e: Exception) {
                    errRef.compareAndSet(null, "${locStr(R.string.shell_err_helper_handshake)} (${e.message})")
                } finally {
                    readyLatch.countDown()
                }
            }, "shell-accept-ctl").start()

            Thread({
                try {
                    val accepted = acceptVerifiedPcmSocket(pcmSrv, tokenBytes)
                    if (accepted == null) {
                        errRef.compareAndSet(null, locStr(R.string.shell_err_helper_handshake))
                    } else {
                        pcmRef.set(accepted)
                    }
                } catch (e: Exception) {
                    errRef.compareAndSet(null, "${locStr(R.string.shell_err_helper_handshake)} (${e.message})")
                } finally {
                    readyLatch.countDown()
                }
            }, "shell-accept-pcm").start()

            // 在独立守护线程并发通过本机无线 ADB 发射点火命令：
            // 命令末尾保留 `sleep 1` 保护 setsid 脱离窗口，并发等待 readyLatch 让回连（通常 ~250ms）立即推进，
            // 不叠加 1 秒启动延迟；若无线 ADB 自身报错（证书未信任/端口拒绝）则立刻关闭监听以快速报错。
            val apkPath = context.applicationInfo.sourceDir
            val cmd = ShellCaptureProtocol.buildAppProcessLaunchCommand(apkPath, ctlPort, pcmPort, tokenHex)
            val identity = keyStore.getOrCreateIdentity()
            if (!isRespawn) {
                onEvent("正在经内置无线调试（127.0.0.1:${endpoint.port}）启动无感采集引擎…")
            }
            Thread({
                if (!valid()) return@Thread
                val first = WirelessAdbShellClient.runShellCommand(endpoint.host, endpoint.port, identity, cmd)
                // Only a refused connect is known to precede command execution.
                // An uncertain launch, authentication error or timeout is never replayed.
                val launch = if (first is WirelessAdbShellClient.ShellResult.Error &&
                    first.cause is java.net.ConnectException && valid() && !handshakeDone.get()) {
                    val next = discovery.waitForLocalConnection(2200L,endpoint.port) {
                        valid() && !handshakeDone.get() && !ctlSrv.isClosed
                    }
                    if (next != null && valid() && !handshakeDone.get() && !ctlSrv.isClosed)
                        WirelessAdbShellClient.runShellCommand(next.host,next.port,identity,cmd)
                    else first
                } else first
                when (launch) {
                    is WirelessAdbShellClient.ShellResult.Error -> {
                        if (!handshakeDone.get()) {
                            launchErrRef.compareAndSet(null, launch.messageZh)
                            runCatching { ctlSrv.close() }
                            runCatching { pcmSrv.close() }
                        }
                    }
                    is WirelessAdbShellClient.ShellResult.Ok -> {
                        val out = launch.output.trim()
                        if (out.isNotEmpty() && !handshakeDone.get()) {
                            onEvent("无线调试点火输出：${out.take(120)}")
                        }
                    }
                }
            }, "shell-adb-ignite").apply {
                isDaemon = true
                start()
            }

            if (!readyLatch.await(6_000L, TimeUnit.MILLISECONDS)) {
                val launchErr = launchErrRef.get()
                closeQuietly(localCtlSrv, localPcmSrv, localCtl, localPcm)
                return ConnectResult.Failed(launchErr ?: locStr(R.string.shell_err_helper_timeout))
            }
            val launchErr = launchErrRef.get()
            val acceptErr = errRef.get()
            val ctlPair = ctlRef.get()
            val pcm = pcmRef.get()
            if (launchErr != null) {
                closeQuietly(localCtlSrv, localPcmSrv, ctlPair?.first, pcm)
                return ConnectResult.Failed(launchErr)
            }
            if (acceptErr != null || ctlPair == null || pcm == null) {
                closeQuietly(localCtlSrv, localPcmSrv, ctlPair?.first, pcm)
                return ConnectResult.Failed(acceptErr ?: locStr(R.string.shell_err_helper_handshake))
            }
            handshakeDone.set(true)
            val (ctl, reader) = ctlPair
            localCtl = ctl
            localPcm = pcm

            // 关闭监听句柄，避免后续任何额外连接
            runCatching { ctlSrv.close() }
            runCatching { pcmSrv.close() }
            if (ctlServer === ctlSrv) ctlServer = null
            if (pcmServer === pcmSrv) pcmServer = null

            val writer = BufferedWriter(OutputStreamWriter(ctl.outputStream, Charsets.UTF_8))

            val startCmd = encodeRoute(request, update = false)
            val startOutcome = sendCommandOnStreams(writer, reader, startCmd)
            val resp = when (startOutcome) {
                is CommandOutcome.Ok -> startOutcome.response
                is CommandOutcome.Rejected -> {
                    closeQuietly(null, null, ctl, pcm)
                    return ConnectResult.Failed(
                        startOutcome.response.error.ifBlank { locStr(R.string.shell_err_helper_start_failed) },
                    )
                }
                is CommandOutcome.Timeout, is CommandOutcome.Disconnected -> {
                    closeQuietly(null, null, ctl, pcm)
                    return ConnectResult.Failed(locStr(R.string.shell_err_helper_no_response))
                }
            }

            val muteHandling = runCatching {
                AudioCaptureBackend.LocalMuteHandling.valueOf(resp.muteHandling)
            }.getOrNull()
            if (muteHandling == null || !request.accepts(muteHandling)) {
                closeQuietly(null, null, ctl, pcm)
                return ConnectResult.Failed(locStr(R.string.shell_err_helper_start_failed))
            }
            val statusLine = resp.status.ifBlank { "内置无线调试无感采集已启动" }
            ConnectResult.Ok(
                ctlSocket = ctl,
                pcmSocket = pcm,
                ctlWriter = writer,
                ctlReader = reader,
                muteHandling = muteHandling,
                statusLine = statusLine,
            )
        } catch (e: Exception) {
            closeQuietly(localCtlSrv, localPcmSrv, localCtl, localPcm)
            ConnectResult.Failed(
                "${locStr(R.string.shell_err_helper_start_failed)}: ${e.message ?: e.javaClass.simpleName}",
            )
        }
    }

    private fun installTransport(connected: ConnectResult.Ok) {
        synchronized(controlLock) {
            ctlSocket = connected.ctlSocket
            pcmSocket = connected.pcmSocket
            ctlWriter = connected.ctlWriter
            ctlReader = connected.ctlReader
        }
    }

    private fun closeTransportAndServers() {
        val oldPcm: Socket?
        val oldCtl: Socket?
        synchronized(controlLock) {
            oldPcm = pcmSocket
            oldCtl = ctlSocket
            pcmSocket = null
            ctlSocket = null
            ctlWriter = null
            ctlReader = null
        }
        val oldPcmSrv = pcmServer
        val oldCtlSrv = ctlServer
        pcmServer = null
        ctlServer = null
        closeQuietly(oldCtlSrv, oldPcmSrv, oldCtl, oldPcm)
    }

    @Volatile internal var probeQuietInput = false
    @Volatile internal var inputHint = com.cozyting.app.CaptureHealth.Input.UNKNOWN
        private set
    @Volatile internal var lastBeat = 0L
        private set

    private fun startHeartbeatThread(gen: Long, onFatalError: (String) -> Unit) {
        heartbeatThread = Thread({
            val pingJson = ShellCaptureProtocol.encodeCommand(ShellCaptureProtocol.CMD_PING)
            val query = ShellCaptureProtocol.encodeCommand(ShellCaptureProtocol.CMD_PROBE)
            while (active.get() && isSessionRunning() && sessionGen.get() == gen) {
                try {
                    Thread.sleep(ShellCaptureProtocol.HEARTBEAT_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
                if (!active.get() || !isSessionRunning() || sessionGen.get() != gen) break
                when (val outcome = sendCommandBlocking(if (probeQuietInput) query else pingJson)) {
                    is CommandOutcome.Ok -> {
                        heartbeatPolicy.onHeartbeatSuccess()
                        if (sessionGen.get() != gen) return@Thread
                        lastBeat = SystemClock.elapsedRealtime()
                        inputHint = com.cozyting.app.CaptureHealth.Input.entries.firstOrNull {
                            it.name == outcome.response.status.substringAfter('|', "")
                        } ?: com.cozyting.app.CaptureHealth.Input.UNKNOWN
                        val status = outcome.response.status.substringBefore('|')
                        val uid = status.substringBefore(':').toIntOrNull()
                        if (uid != null && uid == currentUid && !currentKeepLocal &&
                            currentScope == CaptureScopeMode.SINGLE_APP && sessionGen.get() == gen) {
                            onRoute?.invoke(uid, status.substringAfter(':'))
                        }
                    }
                    is CommandOutcome.Timeout -> {
                        val canRetry = heartbeatPolicy.onHeartbeatTimeout()
                        val count = heartbeatPolicy.consecutiveTimeoutCount()
                        AppLog.w(TAG, "helper ping timeout #$count (canRetry=$canRetry)")
                        if (!canRetry) {
                            handleUnexpectedDisconnect(
                                failedGen = gen,
                                isPcmStreamError = false,
                                detail = "ping timeout x$count",
                                onFatalError = onFatalError,
                            )
                            break
                        }
                    }
                    is CommandOutcome.Disconnected -> {
                        AppLog.w(TAG, "helper heartbeat disconnected: ${outcome.detail}")
                        handleUnexpectedDisconnect(
                            failedGen = gen,
                            isPcmStreamError = false,
                            detail = outcome.detail,
                            onFatalError = onFatalError,
                        )
                        break
                    }
                    is CommandOutcome.Rejected -> {
                        val err = outcome.response.error.ifBlank { "ping rejected" }
                        AppLog.w(TAG, "helper ping rejected: $err")
                        handleUnexpectedDisconnect(
                            failedGen = gen,
                            isPcmStreamError = false,
                            detail = err,
                            onFatalError = onFatalError,
                        )
                        break
                    }
                }
            }
        }, "shell-capture-hb-$gen").apply {
            isDaemon = true
            start()
        }
    }

    private fun startPcmReaderThread(
        gen: Long,
        pcm: Socket,
        onPcmFrame: (ByteArray, Int) -> Unit,
        onFatalError: (String) -> Unit,
    ) {
        pcmThread = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
            val chunk = AudioCaptureBackend.BYTES_PER_FRAME
            val buf = ByteArray(chunk)
            val dis = DataInputStream(pcm.inputStream)
            while (active.get() && isSessionRunning() && sessionGen.get() == gen) {
                try {
                    dis.readFully(buf, 0, chunk)
                } catch (e: Exception) {
                    if (active.get() && isSessionRunning() && sessionGen.get() == gen) {
                        val detail = e.message ?: "EOF"
                        AppLog.w(TAG, "helper PCM stream interrupted: $detail")
                        handleUnexpectedDisconnect(
                            failedGen = gen,
                            isPcmStreamError = true,
                            detail = detail,
                            onFatalError = onFatalError,
                        )
                    }
                    break
                }
                if (!active.get() || sessionGen.get() != gen) break
                onPcmFrame(buf, chunk)
            }
        }, "shell-pcm-read-$gen").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun handleUnexpectedDisconnect(
        failedGen: Long,
        isPcmStreamError: Boolean,
        detail: String,
        onFatalError: (String) -> Unit,
    ) {
        synchronized(respawnLock) {
            if (!active.get() || !isSessionRunning() || sessionGen.get() != failedGen) {
                return
            }

            // 递增代数并释放旧连接，确保另一条伴生线程（PCM 或心跳）立即安静退出，不重复触发重建
            val nextGen = sessionGen.incrementAndGet()
            closeTransportAndServers()

            val pcmCb = activePcmCallback
            val canRespawn = pcmCb != null && heartbeatPolicy.tryAcquireRespawnBudget(SystemClock.elapsedRealtime())
            if (canRespawn) {
                AppLog.i(TAG, "attempting silent Helper auto-respawn (reason=$detail, uid=$currentUid)")
                onEvent(locStr(R.string.shell_event_helper_reconnecting))
                val req = currentRequest
                // A dead helper may need a new temporary debug window. A route
                // change or a live parked helper never comes through here.
                val reconnected = runCatching {
                    if (prepareRestart() && active.get() && isSessionRunning() && sessionGen.get() == nextGen)
                        connectAndStartHelper(req, isRespawn = true)
                    else ConnectResult.Failed("debug unavailable")
                }.getOrElse { ConnectResult.Failed("restart failed") }
                lastBeat = 0L
                afterRestart(reconnected is ConnectResult.Ok && active.get() && isSessionRunning())
                if (reconnected is ConnectResult.Ok && active.get() && isSessionRunning() && sessionGen.get() == nextGen) {
                    heartbeatPolicy.resetTimeouts()
                    installTransport(reconnected)
                    startHeartbeatThread(nextGen, onFatalError)
                    startPcmReaderThread(nextGen, reconnected.pcmSocket, pcmCb!!, onFatalError)
                    AppLog.i(TAG, "silent Helper auto-respawn succeeded (gen=$nextGen)")
                    onEvent(locStr(R.string.shell_event_helper_recovered))
                    return
                }
                if (reconnected is ConnectResult.Ok) {
                    closeQuietly(null, null, reconnected.ctlSocket, reconnected.pcmSocket)
                    return
                }
                val failMsg = (reconnected as? ConnectResult.Failed)?.message ?: "unknown"
                AppLog.w(TAG, "silent Helper auto-respawn failed: $failMsg")
            } else {
                AppLog.w(TAG, "Helper auto-respawn budget exhausted (reason=$detail)")
            }

            if (active.getAndSet(false) && isSessionRunning()) {
                closeTransportAndServers()
                val reason = if (isPcmStreamError) {
                    locStr(R.string.shell_err_pcm_stream_lost, detail)
                } else {
                    locStr(R.string.shell_err_helper_heartbeat_lost)
                }
                onFatalError(reason)
            }
        }
    }

    private fun sendCommandBlocking(jsonLine: String): CommandOutcome =
        synchronized(controlLock) {
            val w = ctlWriter ?: return CommandOutcome.Disconnected("control writer closed")
            val r = ctlReader ?: return CommandOutcome.Disconnected("control reader closed")
            sendCommandOnStreams(w, r, jsonLine)
        }

    private fun sendCommandOnStreams(
        writer: BufferedWriter,
        reader: BufferedReader,
        jsonLine: String,
    ): CommandOutcome = try {
        writer.write(jsonLine)
        writer.newLine()
        writer.flush()
        val line = reader.readLine()
            ?: return CommandOutcome.Disconnected("EOF")
        val parsed = ShellCaptureProtocol.parseResponse(line)
            ?: return CommandOutcome.Disconnected("malformed response")
        if (parsed.ok) CommandOutcome.Ok(parsed) else CommandOutcome.Rejected(parsed)
    } catch (_: SocketTimeoutException) {
        CommandOutcome.Timeout
    } catch (e: Exception) {
        CommandOutcome.Disconnected(e.message ?: e.javaClass.simpleName)
    }

    private fun acceptVerifiedControlSocket(
        server: ServerSocket,
        expectedToken: ByteArray,
    ): Pair<Socket, BufferedReader>? {
        for (attempt in 0 until 4) {
            val sock = server.accept()
            sock.tcpNoDelay = true
            sock.soTimeout = ShellCaptureProtocol.CONTROL_SOCKET_TIMEOUT_MS
            val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.UTF_8))
            val firstLine = runCatching { reader.readLine() }.getOrNull()
            val tokenHex = ShellCaptureProtocol.parseAuthTokenHex(firstLine)
            val actualBytes = tokenHex?.let { ShellCaptureProtocol.fromHex(it) }
            if (actualBytes != null && ShellCaptureProtocol.constantTimeTokenEquals(expectedToken, actualBytes)) {
                sock.soTimeout = ShellCaptureProtocol.CONTROL_SOCKET_TIMEOUT_MS
                return sock to reader
            }
            runCatching { sock.close() }
        }
        return null
    }

    private fun acceptVerifiedPcmSocket(
        server: ServerSocket,
        expectedToken: ByteArray,
    ): Socket? {
        for (attempt in 0 until 4) {
            val sock = server.accept()
            sock.tcpNoDelay = true
            sock.soTimeout = ShellCaptureProtocol.CONTROL_SOCKET_TIMEOUT_MS
            val buf = ByteArray(ShellCaptureProtocol.TOKEN_BYTES)
            val ok = runCatching {
                DataInputStream(sock.inputStream).readFully(buf)
                ShellCaptureProtocol.constantTimeTokenEquals(expectedToken, buf)
            }.getOrDefault(false)
            if (ok) {
                sock.soTimeout = 0
                return sock
            }
            runCatching { sock.close() }
        }
        return null
    }

    private fun closeQuietly(
        ctlSrv: ServerSocket?,
        pcmSrv: ServerSocket?,
        ctl: Socket?,
        pcm: Socket?,
    ) {
        runCatching { pcm?.close() }
        runCatching { ctl?.close() }
        runCatching { pcmSrv?.close() }
        runCatching { ctlSrv?.close() }
    }

    private fun locStr(resId: Int, vararg args: Any): String = runCatching {
        val locCtx = AppLocaleManager.localizedContext(context)
        if (args.isEmpty()) locCtx.getString(resId) else locCtx.getString(resId, *args)
    }.getOrElse {
        if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args)
    }
}
