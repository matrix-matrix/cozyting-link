package com.cozyting.app

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.HandoffLevels
import com.cozyting.app.link.TransferState
import com.cozyting.app.link.DirectSnapshot
import com.cozyting.app.link.packet
import com.cozyting.app.link.rooms
import com.cozyting.app.link.linkPrefs
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.cozyting.app.diag.AppLog
import com.cozyting.app.capture.AndroidPackageIdentityLookup
import com.cozyting.app.capture.AudioCaptureBackend
import com.cozyting.app.capture.AutoSourceSelectionPolicy
import com.cozyting.app.capture.CaptureEngineCapabilities
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.CaptureFailReason
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.cast.CastVolumeRoute
import com.cozyting.app.cast.NoticeVolume
import com.cozyting.app.capture.FanqieRoute
import com.cozyting.app.capture.SmartMuteProbe
import com.cozyting.app.cast.CastVolumeSession
import com.cozyting.app.cast.VolumeKeyCastSession
import com.cozyting.app.cast.VolumeKeyServiceControl
import com.cozyting.app.cast.RoomBalance
import com.cozyting.app.capture.CaptureTargetResolver
import com.cozyting.app.capture.CaptureTargetResult
import com.cozyting.app.capture.MediaProjectionBackend
import com.cozyting.app.capture.PcmProbe
import com.cozyting.app.capture.PrefsTargetAppStore
import com.cozyting.app.capture.ProjectionSessionPolicy
import com.cozyting.app.capture.TargetAppSelection
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.ShellCaptureBackend
import com.cozyting.app.cast.ActiveMediaSessionSelector
import com.cozyting.app.cast.AndroidStreamMusicVolume
import com.cozyting.app.cast.CastNotificationFormatter
import com.cozyting.app.cast.SessionNotice
import com.cozyting.app.cast.CastStopDiagnostics
import com.cozyting.app.cast.LocalOutputMute
import com.cozyting.app.cast.CommunicationMonitor
import com.cozyting.app.cast.MediaMuteReceipt
import com.cozyting.app.cast.MediaProjectionLifecycleGuard
import com.cozyting.app.cast.NowPlayingTracker
import com.cozyting.app.cast.PrefsDiscoveredDeviceStore
import com.cozyting.app.compat.AcceptanceAudioDefaults
import com.cozyting.app.compat.CaptureSelectionLayers
import com.cozyting.app.compat.QuickSettingsTileCompat
import com.cozyting.app.ui.AppLocaleManager
import com.cozyting.app.ui.PrefsCastSettingsStore
import com.cozyting.app.ui.VolumeSafetyGuard
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 前台服务：持有 Rust 投送会话（多台同步、暂停恢复、中途加入、心跳断线重连）。
 * - 静音测试源：Rust 内置 AAC 静音帧；
 * - 选定 App：MediaProjection → AudioPlaybackCapture(UID+usage) → AAC → NativeBridge.pushAac。
 *
 * Android 14+：用户授权 → mediaProjection FGS → getMediaProjection；不采集麦克风。
 */
class CastService : Service() {
    companion object {
        @Volatile private var castWifiLock: WifiManager.WifiLock? = null
        internal fun relayWifiHeld()=castWifiLock?.isHeld==true
        @Volatile internal var scanCount = 0
            private set
        // Read-only display state for Settings. The service remains the owner of restoration.
        @Volatile private var visibleKeySession: java.lang.ref.WeakReference<VolumeKeyCastSession>? = null
        internal val keysTemporarilyEnabled get() = visibleKeySession?.get()?.isTemporary() == true || DeskLink.bt?.keys?.temporary==true
        @Volatile private var visibleDebugSession: java.lang.ref.WeakReference<WirelessDebugSession>? = null
        internal val wirelessTemporarilyEnabled get() = visibleDebugSession?.get()?.isTemporary() == true

        const val TAG = "CozyTing"
        const val ACTION_START = "com.cozyting.app.START"
        internal const val EXTRA_DESKTOP_MIX = "user_selected_desktop_mix"
        internal const val EXTRA_REQUEST_WIRELESS_DEBUG = "request_wireless_debug_for_cast"
        internal const val EXTRA_LINK_REQUEST = "paired_link_request"
        internal const val EXTRA_REQUEST_VOLUME_KEYS = "request_volume_keys_for_cast"
        const val ACTION_STOP = "com.cozyting.app.STOP"
        const val ACTION_VOLUME = "com.cozyting.app.VOLUME"
        const val ACTION_PAUSE = "com.cozyting.app.PAUSE"
        const val ACTION_RESUME = "com.cozyting.app.RESUME"
        const val ACTION_ADD = "com.cozyting.app.ADD"
        const val ACTION_REMOVE = "com.cozyting.app.REMOVE"
        const val ACTION_SWITCH_SOURCE = "com.cozyting.app.SWITCH_SOURCE"
        const val ACTION_APPLY_AUDIO_SETTINGS = "com.cozyting.app.APPLY_AUDIO_SETTINGS"
        const val ACTION_SET_DELAY = "com.cozyting.app.SET_DELAY"
        const val EXTRA_IPS = "ips"
        const val EXTRA_IP = "ip"
        const val EXTRA_SOURCE = "source" // "silent" | "app"
        const val EXTRA_DELAY = "delay_ms"
        const val EXTRA_PREMUTE = "premute"
        const val EXTRA_REF = "ref_function"
        const val EXTRA_AUTH = "auth"
        const val EXTRA_PROJ_CODE = "proj_code"
        const val EXTRA_PROJ_DATA = "proj_data"
        const val EXTRA_VOLUME = "volume"
        const val EXTRA_VOLUME_CONFIRMED = "volume_confirmed"
        const val EXTRA_SPEAKER_VOLUMES = "speaker_volumes_json"
        const val EXTRA_SECS = "secs"
        const val EXTRA_TARGET_PACKAGE = "target_package"
        const val EXTRA_TARGET_LABEL = "target_label"
        const val EXTRA_TARGET_CERT = "target_cert"
        const val EXTRA_TARGET_AUTO_DETECTED = "target_auto_detected"
        const val EXTRA_MANUAL_OVERRIDE_BLOCKED_PKG = "manual_override_blocked_pkg"
        const val EXTRA_GRANT_SESSION = "grant_session"
        const val EXTRA_LOCAL_MUTE_POLICY = "local_mute_policy"
        const val EXTRA_CAPTURE_ENGINE = "capture_engine" // "standard" | "wireless_debug"
        const val EXTRA_CAPTURE_SCOPE = "capture_scope" // "single_app" | "global_media"
        const val EXTRA_STOP_SOURCE = "stop_source"
        const val STOP_SOURCE_MAIN_UI = CastStopDiagnostics.SOURCE_MAIN_UI
        const val STOP_SOURCE_NOTIFICATION = CastStopDiagnostics.SOURCE_NOTIFICATION
        const val STOP_SOURCE_AUTOMATION = CastStopDiagnostics.SOURCE_AUTOMATION
        const val STOP_SOURCE_UNSPECIFIED = CastStopDiagnostics.SOURCE_UNSPECIFIED
        private const val MAX_RECENT_EVENTS = 80
        private const val MAX_OPS_LOG_BYTES = 64 * 1024L
        private val eventsLock = Any()
        private val recentEvents = ArrayDeque<String>()
        private val activeReceiversLock = Any()
        private val activeReceiverIpsSet = linkedSetOf<String>()

        @Volatile var handle = 0L
        @Volatile var limitedApp: String = ""
            private set
        @Volatile var audioStatus: String = ""
            private set
        fun audioLabel(ctx: Context, value: String): String? = when (value) {
            "idle" -> ctx.getString(R.string.input_idle)
            "quiet" -> ctx.getString(R.string.input_quiet)
            "limited" -> ctx.getString(R.string.input_limited)
            "checking" -> ctx.getString(R.string.input_checking)
            "stalled" -> ctx.getString(R.string.input_stalled)
            "muted" -> ctx.getString(R.string.input_muted)
            else -> null
        }
        @Volatile var networkStatus: String = ""
            private set
        fun routeLabel(ctx: Context, status:String=networkStatus):String? = when(status){
            "wifi" -> ctx.getString(R.string.net_wifi)
            "retry" -> ctx.getString(R.string.net_retry)
            "mix" -> ctx.getString(R.string.net_mix)
            "local" -> ctx.getString(R.string.net_local)
            "partial" -> ctx.getString(R.string.net_partial)
            else -> null
        }
        @Volatile var lastStats: String = ""
        @Volatile var lastEvent: String = "空闲"
        @Volatile var paused = false
        @Volatile var source = "silent"
        @Volatile var activeEngineMode: CaptureEngineMode = CaptureEngineMode.STANDARD
        @Volatile var activeScopeMode: CaptureScopeMode = CaptureScopeMode.SINGLE_APP
        @Volatile var targetPackage: String = ""
        @Volatile var targetLabel: String = ""
        @Volatile var targetAutoDetected: Boolean = false
        @Volatile var targetChangeListener: (() -> Unit)? = null
        internal var retryDirect: ((String, String) -> Boolean)? = null
        @Volatile var remoteVolumeRevision = 0L
            private set
        internal fun levelsChanged() { remoteVolumeRevision++ }
        @Volatile private var volumePendingUntil=0L
        internal fun localVolumePending()=android.os.SystemClock.elapsedRealtime()<volumePendingUntil
        internal fun markVolumePending(){ volumePendingUntil=android.os.SystemClock.elapsedRealtime()+1600 }
        @Volatile var lastFailMessage: String = ""
        private val hotSwitchFeedback = AtomicReference("")
        /** 最近一次捕获 PCM 探针摘要（验收变体用于 A/B 量化；静音时不可证明过滤） */
        @Volatile var lastPcmProbe: String = ""
        /** 本机 STREAM_MUSIC 静音状态文案（估计/回退说明，非听感保证）。 */
        @Volatile var localMuteStatusZh: String = "本机出声（未尝试静音）"
        @Volatile var localMuteStatus: LocalOutputMute.Status = LocalOutputMute.Status.IDLE
        @Volatile var localMuteStatusResId: Int = R.string.cast_mute_status_idle
        internal val speakerGate = com.cozyting.app.cast.SpeakerGate()
        val running = AtomicBoolean(false)

        fun localizedLocalMuteStatus(context: Context): String {
            val res = localMuteStatusResId
            return if (res != 0) context.getString(res) else localMuteStatusZh
        }

        /** 一次性读取并清空最近一次投送中热切音源反馈（成功或失败回滚原音源）。 */
        fun consumeHotSwitchFeedback(): String? =
            hotSwitchFeedback.getAndSet("").takeIf { it.isNotBlank() }

        fun autoDelayMs(ctx: Context): Int {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION") val f = runCatching { wm.connectionInfo.frequency }.getOrDefault(0)
            return try {
                NativeBridge.delayForFrequency(f)
            } catch (_: LinkageError) {
                // 仅在桌面 JVM 预览单测（无 arm64 JNI .so）时回退，与 L1 delay_for_frequency 一致
                if (f >= 4900) 800 else 1000
            }
        }

        fun parseIps(raw: String): List<String> =
            raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        fun mergeConnectingReceivers(statsJson: String, connectingIps: Set<String>): String {
            val clean = connectingIps.map { it.trim() }.filter { it.isNotEmpty() }
            if (clean.isEmpty()) return statsJson
            val root = runCatching {
                if (statsJson.isBlank()) JSONObject() else JSONObject(statsJson)
            }.getOrElse { JSONObject() }
            val rs = root.optJSONArray("receivers") ?: JSONArray().also { root.put("receivers", it) }
            val seen = HashSet<String>()
            for (i in 0 until rs.length()) {
                rs.optJSONObject(i)?.optString("ip")?.takeIf { it.isNotBlank() }?.let(seen::add)
            }
            for (ip in clean) {
                if (seen.add(ip)) {
                    rs.put(
                        JSONObject()
                            .put("ip", ip)
                            .put("phase", "connecting")
                            .put("latency_e2e_est_ms", JSONObject.NULL)
                            .put("error", JSONObject.NULL),
                    )
                }
            }
            return root.toString()
        }

        fun removeReceiverFromStatsJson(statsJson: String, ip: String): String {
            val target = ip.trim()
            if (statsJson.isBlank() || target.isEmpty()) return statsJson
            val root = runCatching { JSONObject(statsJson) }.getOrNull() ?: return statsJson
            val rs = root.optJSONArray("receivers") ?: return statsJson
            val filtered = JSONArray()
            for (i in 0 until rs.length()) {
                val item = rs.optJSONObject(i) ?: continue
                if (item.optString("ip") != target) {
                    filtered.put(item)
                }
            }
            root.put("receivers", filtered)
            return root.toString()
        }

        fun primeConnectingReceivers(ips: Collection<String>) {
            val clean = ips.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            if (clean.isEmpty()) return
            addActiveReceiverIps(clean)
            lastStats = mergeConnectingReceivers(lastStats, clean)
        }

        fun primeRemovingReceiver(ip: String) {
            val target = ip.trim()
            if (target.isEmpty()) return
            removeActiveReceiverIp(target)
            lastStats = removeReceiverFromStatsJson(lastStats, target)
        }

        fun extractReceiverIpsFromStats(statsJson: String): Set<String> {
            if (statsJson.isBlank()) return emptySet()
            return runCatching {
                val root = JSONObject(statsJson)
                val rs = root.optJSONArray("receivers") ?: return@runCatching emptySet<String>()
                val out = linkedSetOf<String>()
                for (i in 0 until rs.length()) {
                    rs.optJSONObject(i)?.optString("ip")?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
                }
                out
            }.getOrDefault(emptySet())
        }

        /**
         * 返回当前活跃投送会话的接收端 IP 集合（`CastService` 单一事实来源）：
         * 仅在 `running == true` 时非空，优先取 L1 `lastStats.receivers`，空时回退内存活跃集合。
         */
        fun activeReceiverIps(): Set<String> {
            if (!running.get()) return emptySet()
            val fromStats = extractReceiverIpsFromStats(lastStats)
            if (fromStats.isNotEmpty()) return fromStats
            return synchronized(activeReceiversLock) { activeReceiverIpsSet.toSet() }
        }

        internal fun setActiveReceiverIps(ips: Collection<String>) {
            val clean = ips.map { it.trim() }.filter { it.isNotEmpty() }
            synchronized(activeReceiversLock) {
                activeReceiverIpsSet.clear()
                activeReceiverIpsSet.addAll(clean)
            }
        }

        internal fun addActiveReceiverIps(ips: Collection<String>) {
            val clean = ips.map { it.trim() }.filter { it.isNotEmpty() }
            if (clean.isEmpty()) return
            synchronized(activeReceiversLock) {
                activeReceiverIpsSet.addAll(clean)
            }
        }

        internal fun removeActiveReceiverIp(ip: String) {
            val target = ip.trim()
            if (target.isEmpty()) return
            synchronized(activeReceiversLock) {
                activeReceiverIpsSet.remove(target)
            }
        }

        internal fun clearActiveReceiverIps() {
            synchronized(activeReceiversLock) {
                activeReceiverIpsSet.clear()
            }
        }

        fun recordOperationEvent(line: String, opsFile: File? = null): String {
            val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            val entry = "$ts $line"
            synchronized(eventsLock) {
                while (recentEvents.size >= MAX_RECENT_EVENTS) {
                    recentEvents.removeFirst()
                }
                recentEvents.addLast(entry)
                if (opsFile != null) {
                    runCatching {
                        if (opsFile.exists() && opsFile.length() >= MAX_OPS_LOG_BYTES) {
                            val rotated = File(opsFile.parentFile, "${opsFile.name}.1")
                            opsFile.copyTo(rotated, overwrite = true)
                            opsFile.writeText("")
                        }
                        opsFile.appendText("$entry\n")
                    }
                }
            }
            return entry
        }

        fun recentEventsSnapshot(): List<String> = synchronized(eventsLock) { recentEvents.toList() }

        fun clearRecentEventsForTest() = synchronized(eventsLock) { recentEvents.clear() }
    }

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private val projectionLifecycleGuard = MediaProjectionLifecycleGuard()
    @Volatile private var captureBackend: AudioCaptureBackend? = null
    private var encoder: AacEncoder? = null
    private val captureLock = Any()
    // A direct -> mixed handoff replaces the native sink but keeps the
    // same capture backend. Invalidate its callbacks on capture replacement
    // or stop, never simply because the speaker handle has changed.
    @Volatile private var captureOwner = Any()
    @Volatile private var wireless: WirelessCaptureSession? = null
    @Volatile private var phoneRecovery = PhoneCastRecovery()
    private val returningLocal get() = phoneRecovery.ending != null
    @Volatile private var serviceHint: PhoneReturn? = null
    private val audioHealth = CaptureHealth()
    private val outputs = OutputProgress()
    private val heardPcm = java.util.concurrent.atomic.AtomicBoolean()
    private var quietTicks = 0
    private var keyRequestRevision: Long? = null
    @Volatile private var keySession: VolumeKeyCastSession? = null
    private var unwatchKeys: (() -> Unit)? = null
    private val pcmBlocks = AtomicInteger(0)
    private var pcmPeak = 0
    @Volatile private var activeMuteHandling: AudioCaptureBackend.LocalMuteHandling =
        AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE
    @Volatile private var activeKeepLocalOutput: Boolean = false
    @Volatile private var routeProbe: SmartMuteProbe? = null
    private val switchExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "capture-switch") }
    private val screenPlayers by lazy { ScreenPlayers(this) }
    @Volatile private var displayPausedHandle = 0L
    @Volatile private var listenAfter = Long.MAX_VALUE
    @Volatile private var playerRestarted = false
    private fun reflectScreenButton(h: Long, hold: Boolean) {
        if (hold == (displayPausedHandle == h)) return
        // Serialize native group transitions off the UI and PCM threads. The
        // control sockets and heartbeats stay live. Resume rebases group time.
        playerRestarted = false
        listenAfter = if (hold) android.os.SystemClock.elapsedRealtime() + 850 else Long.MAX_VALUE
        displayPausedHandle = if (hold) h else 0L
        switchExecutor.execute {
            if (running.get() && h == handle && !DeskLink.relay && !paused) runCatching {
                if (hold) NativeBridge.pause(h) else NativeBridge.resume(h)
            }.onFailure { main.post { if (h == handle) displayPausedHandle = 0L } }
        }
    }
    private val pollScreenButtons = object : Runnable {
        override fun run() {
            val h = handle
            if (!running.get() || h == 0L) return
            if (DeskLink.relay || DeskLink.recovering || returningLocal || dropWhileAway) {
                screenPlayers.reset()
                if (displayPausedHandle != 0L) {
                    if (displayPausedHandle == h && !DeskLink.relay) reflectScreenButton(h,false)
                    else displayPausedHandle = 0L
                }
            } else {
                val key = NativeBridge.takeReceiverKey(h)
                if ((key != 0 || displayPausedHandle != 0L) && !paused && h == handle) {
                    val devices = activeReceiverIps()
                    val group = "$h/" + devices.sorted().joinToString(",") + "/$targetPackage"
                    if (playerRestarted || devices.isEmpty()) screenPlayers.reset()
                    if (key != 0 && devices.isNotEmpty()) screenPlayers.direct(key,group)
                    reflectScreenButton(h,screenPlayers.heldIn(group).isNotEmpty())
                }
            }
            main.postDelayed(this, if (DeskLink.relay) 500L else 140L)
        }
    }

    private var sessionTracker: NowPlayingTracker? = null
    private var blockedUntilNewPlaySeq: Map<String, Long> = emptyMap()
    private var initialBlockedPackage: String? = null
    private var initialSessionsSnapshotted = false
    @Volatile private var switchingToPackage: String? = null
    private val main = Handler(Looper.getMainLooper())
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var pushed = 0L
    @Volatile private var dropped = 0L
    private var projectionType = false
    private var activeGrantSession: String? = null
    private var captureUid: Int = -1
    private val sessionPolicy = ProjectionSessionPolicy()
    private var noAudioHintPosted = false
    /**
     * 禁止在属性初始化器里 `AndroidStreamMusicVolume(this)`：Service 构造时 base context
     * 尚未 attach，getApplicationContext() 会 NPE（真机 0.9.1 已复现）。
     * 仅在 [onCreate] 之后赋值。
     */
    private lateinit var localMute: LocalOutputMute
    private var communication: CommunicationMonitor? = null

    private fun monitorPhoneMute() {
        val session = phoneRecovery
        communication?.close()
        communication = CommunicationMonitor(
            getSystemService(android.media.AudioManager::class.java), main,
            enabled = {
                session === phoneRecovery && running.get() && !returningLocal &&
                    !activeKeepLocalOutput && activeMuteHandling ==
                    AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE
            },
            observe = { active ->
                localMute.communicationMode(active)?.let { snap ->
                    publishMute(snap)
                    AppLog.i(TAG, "LOCAL_MUTE after communication muted=" + snap.streamMuted)
                }
            },
        )
    }
    private var remoteVolume: CastVolumeSession? = null
    private lateinit var settingsStore: PrefsCastSettingsStore
    private lateinit var targetStore: PrefsTargetAppStore
    private lateinit var deviceStore: PrefsDiscoveredDeviceStore
    @Volatile private var activeInitialIps: List<String> = emptyList()

    override fun onCreate() {
        super.onCreate()
        retryDirect = ::retrySpeaker
        AppLog.init(applicationContext)
        settingsStore = PrefsCastSettingsStore(applicationContext)
        targetStore = PrefsTargetAppStore(applicationContext)
        deviceStore = PrefsDiscoveredDeviceStore(applicationContext)
        localMute = LocalOutputMute(
            AndroidStreamMusicVolume.fromAttachedContext(applicationContext),
            restoreVolumeIndex = AcceptanceAudioDefaults.restoreLocalVolumeIndex(BuildConfig.IS_ACCEPTANCE),
            // Once muted audio has been captured, a spoken-word pause must
            // not turn the phone speaker back on.
            verifyAudibleSamples = 1,
            journal = MediaMuteReceipt(applicationContext),
            elapsedMs = android.os.SystemClock::elapsedRealtime,
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun publishMute(snap: LocalOutputMute.Snapshot) {
        localMuteStatus = snap.status
        localMuteStatusResId = when (snap.status) {
            LocalOutputMute.Status.ACTIVE_VERIFIED -> R.string.smart_compat_on
            LocalOutputMute.Status.PENDING_VERIFY, LocalOutputMute.Status.UNVERIFIED_NO_CAPTURE_ENERGY ->
                R.string.smart_compat_wait
            LocalOutputMute.Status.EXTERNAL_UNMUTED -> R.string.smart_local_restored
            else -> 0
        }
        localMuteStatusZh = snap.messageZh
        AppLog.i(
            TAG,
            "LOCAL_MUTE status=${snap.status} isStreamMute=${snap.streamMuted} " +
                "probeLocked=${snap.probeLocked} policy=${snap.policy} api=${snap.api} msg=${snap.messageZh}",
        )
    }

    private fun event(s: String) {
        lastEvent = s.substringBefore('{').trim().trimEnd('：', ':').take(80).ifEmpty { s.take(80) }
        val opsFile = runCatching { applicationContext?.filesDir?.let { File(it, "cast_ops.log") } }.getOrNull()
        val stamped = recordOperationEvent(s, opsFile)
        AppLog.i(TAG, "OP_EVENT $stamped")
    }

    private fun bg(name: String, f: () -> Unit) = Thread(f, name).start()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val linkRequest = intent?.getIntExtra(EXTRA_LINK_REQUEST, 0) ?: 0
        if (linkRequest != 0 && (running.get() || DeskLink.service?.routes?.accepts(
                linkRequest, intent?.getBooleanExtra(EXTRA_DESKTOP_MIX, false) == true) != true)) {
            if (!running.get()) stopSelf(startId)
            return START_NOT_STICKY
        }
        val h = handle
        if(DeskLink.relay && running.get() && intent!=null && relayCommand(intent))return START_NOT_STICKY
        when (intent?.action) {
            ACTION_APPLY_AUDIO_SETTINGS -> {
                if (!running.get()) stopSelf()
                else if (source == "app" && activeEngineMode == settingsStore.captureEngineMode) {
                    switchExecutor.execute { applyAudioSettings(h) }
                }
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                val stopSource = CastStopDiagnostics.normalizeActionStopSource(
                    intent.getStringExtra(EXTRA_STOP_SOURCE),
                )
                event(CastStopDiagnostics.actionStopEvent(stopSource, running.get()))
                stopCast(CastStopDiagnostics.actionStopTriggerLabel(stopSource))
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_VOLUME -> {
                val v = intent.getIntExtra(EXTRA_VOLUME, 0).coerceIn(0, 100)
                val confirmed = intent.getBooleanExtra(EXTRA_VOLUME_CONFIRMED, false)
                val ip = intent.getStringExtra(EXTRA_IP).orEmpty().trim()
                if (h != 0L && running.get()) {
                    val targets=if(ip.isNotEmpty()) mapOf(ip to v) else {
                        val payload=runCatching { JSONObject(intent.getStringExtra(EXTRA_SPEAKER_VOLUMES).orEmpty()) }.getOrNull()
                        val saved=settingsStore.loadSpeakerVolumes()
                        val current=settingsStore.loadMasterVolume(v)
                        val rooms=activeReceiverIps().associateWith{saved[it]?:current}
                        val fallback=RoomBalance.plan(current,rooms,v,settingsStore.roomBalance)
                        rooms.mapValues { (id,_) ->
                            payload?.optInt(id,-1)?.takeIf { it in 0..100 } ?: fallback.levels.getValue(id)
                        }
                    }
                    val applied=applyDirectLevels(h,targets,confirmed)
                    if (ip.isEmpty()) remoteVolume?.localChange("",v,applied)
                    else applied[ip]?.let { remoteVolume?.localChange(ip,it) }
                    QuickSettingsTileCompat.requestListeningState(this)
                }
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> { bg("pause") { paused = true; event("暂停: " + NativeBridge.pause(h)); updateNotification(); QuickSettingsTileCompat.requestListeningState(this) }; return START_NOT_STICKY }
            ACTION_RESUME -> { bg("resume") { event("恢复: " + NativeBridge.resume(h)); paused = false; updateNotification(); QuickSettingsTileCompat.requestListeningState(this) }; return START_NOT_STICKY }
            ACTION_ADD -> {
                val ip = intent.getStringExtra(EXTRA_IP).orEmpty().trim()
                val reqVol = intent.getIntExtra(EXTRA_VOLUME, -1)
                val confirmed = intent.getBooleanExtra(EXTRA_VOLUME_CONFIRMED, false)
                if (ip.isNotEmpty() && running.get() && h != 0L) {
                    addActiveReceiverIps(listOf(ip))
                    NativeBridge.adjustRoom(h,ip,DeskLink.roomTrim(this,ip))
                    activeInitialIps = activeReceiverIps().toList()
                    resetChecks()
                    val res = NativeBridge.queueAddReceiver(h, ip)
                    if (reqVol in 0..100) {
                        VolumeSafetyGuard.syncToNative(settingsStore.volumeGuardPolicy())
                        NativeBridge.queueSetVolumeChecked(h, ip, reqVol, confirmed)
                    }
                    lastStats = NativeBridge.stats(h)
                    event("协调加入 $ip: $res")
                    updateNotification(force = true)
                    QuickSettingsTileCompat.requestListeningState(this)
                }
                return START_NOT_STICKY
            }
            ACTION_REMOVE -> {
                val ip = intent.getStringExtra(EXTRA_IP).orEmpty().trim()
                if (ip.isNotEmpty() && h != 0L) {
                    removeActiveReceiverIp(ip)
                    activeInitialIps = activeReceiverIps().toList()
                    resetChecks()
                    NativeBridge.queueRemoveReceiver(h, ip)
                    lastStats = NativeBridge.stats(h)
                    event("协调移除 $ip")
                    updateNotification(force = true)
                    QuickSettingsTileCompat.requestListeningState(this)
                }
                return START_NOT_STICKY
            }
            ACTION_SWITCH_SOURCE -> {
                val pkg = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty().trim()
                val label = intent.getStringExtra(EXTRA_TARGET_LABEL).orEmpty().trim()
                val blocked = intent.getStringExtra(EXTRA_MANUAL_OVERRIDE_BLOCKED_PKG)?.trim()
                    ?.takeIf { it.isNotEmpty() }
                if (running.get() && source == "app" && pkg.isNotEmpty()) {
                    if (blocked != null) {
                        val currentSnaps = sessionTracker?.currentSessionsSnapshot().orEmpty()
                        val blockedSeq = currentSnaps
                            .filter { it.packageName == blocked && it.isPlaying }
                            .maxOfOrNull { it.lastBecamePlayingSeq }
                            ?: Long.MAX_VALUE
                        blockedUntilNewPlaySeq = blockedUntilNewPlaySeq + (blocked to blockedSeq)
                    }
                    if (pkg != targetPackage && pkg != switchingToPackage) {
                        requestHotSwitchTarget(pkg, label.ifEmpty { resolveAppLabel(pkg) }, autoDetected = false)
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_SET_DELAY -> {
                val reqDelay = intent.getIntExtra(EXTRA_DELAY, 0)
                val effectiveMs = if (reqDelay > 0) reqDelay else autoDelayMs(this)
                if (h != 0L && running.get()) {
                    bg("set-delay") {
                        val res = NativeBridge.setPlaybackDelay(h, effectiveMs)
                        if (handle == h && running.get()) {
                            lastStats = NativeBridge.stats(h)
                            event("热更新播放缓冲延迟(${effectiveMs}ms): $res")
                            main.post { updateNotification() }
                        }
                    }
                }
                return START_NOT_STICKY
            }
        }

        val ips = intent?.getStringExtra(EXTRA_IPS).orEmpty()
        val initialIps = parseIps(ips)
        // An additional receiver must not overwrite an existing capture scope.
        if (running.get()) {
            if (initialIps.isNotEmpty() && h != 0L) {
                if(DeskLink.relay){
                    initialIps.forEach{DeskLink.send(packet("room","id" to it,"on" to true))}
                    return START_NOT_STICKY
                }
                addActiveReceiverIps(initialIps)
                activeInitialIps = activeReceiverIps().toList()
                initialIps.forEach { ip -> NativeBridge.queueAddReceiver(h, ip) }
                lastStats = NativeBridge.stats(h)
                event("已在投送中，合并目标音箱: ${initialIps.joinToString(",")}")
                updateNotification(force = true)
            } else {
                event("已在投送中，忽略重复开始")
            }
            return START_NOT_STICKY
        }
        source = intent?.getStringExtra(EXTRA_SOURCE) ?: "silent"
        val requestedEngine = CaptureEngineMode.fromId(
            intent?.getStringExtra(EXTRA_CAPTURE_ENGINE) ?: settingsStore.captureEngineMode.id,
        )
        val requestedScope = CaptureScopeMode.fromId(
            intent?.getStringExtra(EXTRA_CAPTURE_SCOPE),
        )
        val policyArgEarly = intent?.getStringExtra(EXTRA_LOCAL_MUTE_POLICY).orEmpty()
        activeKeepLocalOutput = policyArgEarly == "keep_local"
        activeEngineMode = if (source == "app") requestedEngine else CaptureEngineMode.STANDARD
        activeScopeMode = if (source == "app") {
            requestedScope
        } else {
            CaptureScopeMode.SINGLE_APP
        }
        activeInitialIps = initialIps
        setActiveReceiverIps(initialIps)
        if (source == "app" && activeScopeMode == CaptureScopeMode.SINGLE_APP) {
            val earlyPkg = intent?.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty().trim()
            val earlyLabel = intent?.getStringExtra(EXTRA_TARGET_LABEL).orEmpty().trim()
            if (earlyPkg.isNotEmpty()) targetPackage = earlyPkg
            if (earlyLabel.isNotEmpty()) targetLabel = earlyLabel
        }
        // 无感模式无需 mediaProjection 前台类型，彻底避免「正在投屏」系统状态栏提示
        projectionType = source == "app" && activeEngineMode == CaptureEngineMode.STANDARD

        // Android 14+：先进入对应类型的 FGS，再 getMediaProjection（无感模式仅用 mediaPlayback）
        communication?.close()
        communication = null
        phoneRecovery = PhoneCastRecovery()
        serviceHint = null
        startForegroundCompat()

        speakerGate.begin()
        running.set(true)
        paused = false
        lastFailMessage = ""
        noAudioHintPosted = false
        lastStats = mergeConnectingReceivers("", initialIps.toSet())
        updateNotification(force = true)
        acquireLocks()

        if (source == "app") {
            if (activeEngineMode == CaptureEngineMode.WIRELESS_DEBUG) {
                val pairing = PairingNotificationGuide.keyStore(this)
                if (pairing.trust.rejected) {
                    serviceHint = PhoneReturn.PAIRING_REJECTED
                    lastFailMessage = getString(R.string.adb_pairing_rejected)
                    abortEarlyStart()
                    return START_NOT_STICKY
                }
                val caps = CaptureEngineCapabilities.forSdkInt(Build.VERSION.SDK_INT)
                val validation = caps.validate(
                    requestedEngine = activeEngineMode,
                    requestedScope = activeScopeMode,
                    hasPairedCertificate = pairing.isPaired(),
                    keepLocalOutput = activeKeepLocalOutput,
                )
                if (validation is CaptureEngineCapabilities.ValidationResult.Rejected) {
                    lastFailMessage = validation.messageZh
                    event("无感采集前置校验拒绝：${validation.messageZh}")
                    abortEarlyStart()
                    return START_NOT_STICKY
                }
            }

            if (activeScopeMode == CaptureScopeMode.SINGLE_APP) {
                val pkg = intent?.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
                val cert = intent?.getStringExtra(EXTRA_TARGET_CERT).orEmpty()
                val resolved = resolveTargetOrFail(pkg, cert)
                if (resolved == null) {
                    abortEarlyStart()
                    return START_NOT_STICKY
                }
                targetPackage = resolved.packageName
                targetLabel = intent?.getStringExtra(EXTRA_TARGET_LABEL)?.takeIf { it.isNotBlank() }
                    ?: resolveAppLabel(resolved.packageName)
                targetAutoDetected = intent?.getBooleanExtra(EXTRA_TARGET_AUTO_DETECTED, false) ?: false
                initialBlockedPackage = intent?.getStringExtra(EXTRA_MANUAL_OVERRIDE_BLOCKED_PKG)?.trim()
                    ?.takeIf { it.isNotEmpty() && it != resolved.packageName }
                captureUid = resolved.uid
                event(CaptureSelectionLayers.statusLine(targetPackage, captureUid))
            } else {
                targetPackage = ""
                targetLabel = AppLocaleManager.localizedContext(this).getString(R.string.cast_notif_global_media)
                targetAutoDetected = false
                initialBlockedPackage = null
                captureUid = -1
                event("已显式启用全局媒体捕获模式 engine=$activeEngineMode")
            }

            if (activeEngineMode == CaptureEngineMode.STANDARD) {
                val code = intent!!.getIntExtra(EXTRA_PROJ_CODE, 0)
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_PROJ_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_PROJ_DATA)
                }
                val grantSession = intent.getStringExtra(EXTRA_GRANT_SESSION) ?: UUID.randomUUID().toString()
                val decision = sessionPolicy.beginAfterUserGrant(grantSession, code)
                if (decision !is ProjectionSessionPolicy.Decision.ProceedToFgsThenGetProjection ||
                    code != Activity.RESULT_OK || data == null
                ) {
                    event("缺少或无效的 MediaProjection 授权（每次会话需重新授权）")
                    lastFailMessage = AppLocaleManager.localizedContext(this).getString(R.string.cast_err_projection_invalid)
                    abortEarlyStart()
                    return START_NOT_STICKY
                }
                activeGrantSession = grantSession
                // FGS 已启动 → 现在才 getMediaProjection
                val createdProjection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
                if (createdProjection == null) {
                    event("getMediaProjection 返回 null")
                    lastFailMessage = AppLocaleManager.localizedContext(this).getString(R.string.cast_err_projection_null)
                    abortEarlyStart()
                    return START_NOT_STICKY
                }
                registerProjectionCallback(createdProjection)
            }
        }

        val reqDelay = intent?.getIntExtra(EXTRA_DELAY, 0) ?: 0
        val delay = if (reqDelay > 0) reqDelay else autoDelayMs(this)
        var premute = intent?.getIntExtra(EXTRA_PREMUTE, 0) ?: 0
        val volumeConfirmed = intent?.getBooleanExtra(EXTRA_VOLUME_CONFIRMED, false) ?: false
        val speakerVolumesMap = linkedMapOf<String, Int>()
        intent?.getStringExtra(EXTRA_SPEAKER_VOLUMES)?.takeIf { it.isNotBlank() }?.let { rawJson ->
            runCatching {
                val obj = JSONObject(rawJson)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next().trim()
                    val v = obj.optInt(key, -1)
                    if (key.isNotEmpty() && v in 0..100) {
                        speakerVolumesMap[key] = v
                    }
                }
            }
        }
        val ref = intent?.getStringExtra(EXTRA_REF).orEmpty()
        val secs = intent?.getIntExtra(EXTRA_SECS, 0) ?: 0
        if (source == "app" && activeEngineMode == CaptureEngineMode.WIRELESS_DEBUG) {
            val request = intent?.action == ACTION_START && initialIps.isNotEmpty() &&
                intent.getBooleanExtra(EXTRA_REQUEST_WIRELESS_DEBUG, false)
            val session = WirelessCaptureSession(
                applicationContext, main, { settingsStore.wirelessDebugMode },
                online = { lan.address != null },
                live = { running.get() && captureOwner === it && !returningLocal },
                progress = { ((captureBackend as? ShellCaptureBackend)?.lastBeat ?: 0L) to pcmBlocks.get() },
                visible = { visibleDebugSession = it?.let { lease -> java.lang.ref.WeakReference(lease) } },
            )
            wireless = session
            val result = session.start(request)
            if (result != WirelessDebugControl.Result.SUBMITTED) {
                val wifiMissing = result == WirelessDebugControl.Result.NEED_WIFI
                if (!wifiMissing) serviceHint = PhoneReturn.START_BLOCKED
                lastFailMessage = getString(if (wifiMissing) R.string.wifi_debug_need_wifi else R.string.cast_debug_retry_detail)
                event(lastFailMessage)
                abortEarlyStart()
                return START_NOT_STICKY
            }
        }
        synchronized(captureLock) {
            keyRequestRevision = if (source == "app" && !BuildConfig.IS_ACCEPTANCE && initialIps.isNotEmpty() &&
                intent?.action == ACTION_START && intent.getBooleanExtra(EXTRA_REQUEST_VOLUME_KEYS, false) &&
                settingsStore.volumeKeysOnDemand && settingsStore.remoteKeys
            ) VolumeKeyServiceControl.manualRevision else null
            reconcileKeysLocked()
        }
        val mixRequested=source=="app" && intent?.getBooleanExtra(EXTRA_DESKTOP_MIX,false)==true
        if(mixRequested && !DeskLink.canMix){abortEarlyStart();return START_NOT_STICKY}
        val sessionHandle = NativeBridge.create(source == "silent")
        handle = sessionHandle
        DeskLink.awaitingResume=false
        DeskLink.relay=mixRequested
        main.removeCallbacks(pollScreenButtons)
        main.postDelayed(pollScreenButtons,250)
        DeskLink.suspended=false
        DeskLink.recovering=false
        networkStatus=""
        receiverNames.clear()
        restoredGeneration.clear()
        dropWhileAway=false; inputRestarting=false; outstandingSince=null
        resetAudioHealth()
        lan.start()
        if (lan.address == null && source == "app") onLanChanged()
        resetChecks()
        DeskLink.castAction=::linkAction
        DeskLink.transferAction=::receiveTransfer
        bg("cast-start") {
            val srcLabel = if (source == "app") "app=$targetPackage uid=$captureUid" else "silent"
            event("连接音箱 $ips（source=$srcLabel, delay=${delay}ms${if (reqDelay <= 0) "(自动)" else ""}, 音量=$premute）")
            if (source == "app") {
                val started = synchronized(captureLock) {
                    if (!running.get() || handle != sessionHandle) return@bg
                    startCaptureLocked(captureUid, reuseEncoder = false)
                }
                if (!started) {
                    if (handle == sessionHandle) {
                        stopCast(CastStopDiagnostics.TRIGGER_CAPTURE_START_FAILED)
                        stopSelf()
                    }
                    return@bg
                }
            }
            if (linkRequest != 0) {
                if (!running.get() || handle != sessionHandle) return@bg
                val ready = runCatching { DeskLink.service?.routes?.beforeConnect(linkRequest, mixRequested) }.getOrNull()
                if (!running.get() || handle != sessionHandle) return@bg
                if (ready != true) {
                    stopCast(CastStopDiagnostics.TRIGGER_CONNECT_FAILED)
                    stopSelf()
                    return@bg
                }
            }
            if (linkRequest != 0 && !mixRequested) {
                // The final state sent before releaseOK can be newer than the start intent.
                val saved = settingsStore.loadSpeakerVolumes()
                val guard = settingsStore.volumeGuardPolicy()
                val latest = settingsStore.loadMasterVolume(premute)
                for (id in initialIps) saved[id]?.let {
                    speakerVolumesMap[id] = VolumeSafetyGuard.clampForColdStartRestore(guard,it)
                }
                premute = VolumeSafetyGuard.clampForColdStartRestore(guard,
                    initialIps.singleOrNull()?.let { speakerVolumesMap[it] } ?: latest)
            }
            val authReq = intent?.getIntExtra(EXTRA_AUTH, 0) ?: 0
            event("auth_mode_requested=$authReq (${AuthModeResolve.label(authReq)})")
            NativeBridge.setAuthMode(authReq)
            VolumeSafetyGuard.syncToNative(settingsStore.volumeGuardPolicy())
            initialIps.forEach{NativeBridge.adjustRoom(sessionHandle,it,DeskLink.roomTrim(this,it))}
            val initialLevel=if(premute>=0 && initialIps.size>1)
                initialIps.minOfOrNull { speakerVolumesMap[it]?:premute }?:premute else premute
            val st = if(mixRequested){
                if (!DeskLink.canMix) {
                    stopCast(CastStopDiagnostics.TRIGGER_CONNECT_FAILED);stopSelf();return@bg
                }
                DeskLink.sendJoin()
                scheduleJoinTimeout(sessionHandle)
                mergeConnectingReceivers("",initialIps.toSet())
            }else NativeBridge.connectWithVolumeConfirm(
                sessionHandle,
                ips,
                delay,
                initialLevel,
                initialLevel,
                ref,
                Build.MODEL ?: "Android",
                volumeConfirmed,
            )
            if (!running.get() || handle != sessionHandle) {
                return@bg
            }
            event("connect 返回：$st")
            if (st.contains("\"error\"") && !st.contains("\"receivers\"")) {
                stopCast(CastStopDiagnostics.TRIGGER_CONNECT_FAILED); stopSelf(); return@bg
            }
            if(!mixRequested && source=="app") NativeBridge.verifyRoutes(sessionHandle,"")
            if(!mixRequested) markVolumePending()
            if(!mixRequested) speakerVolumesMap.forEach { (ip, vol) ->
                if (vol != initialLevel) {
                    NativeBridge.queueSetVolumeChecked(sessionHandle, ip, vol, volumeConfirmed)
                }
            }
            lastStats = st
            if (source == "app") {
                synchronized(captureLock) {
                    if (!running.get() || handle != sessionHandle) return@bg
                    applyLocalMuteForActiveBackend()
                }
                event(localMuteStatusZh)
                if (activeScopeMode == CaptureScopeMode.SINGLE_APP) {
                    main.post { startAutoSourceMonitor() }
                }
            } else {
                publishMute(localMute.skip("silent source"))
            }
            statsLoop()
            if (secs > 0) {
                main.postDelayed(
                    {
                        event("定时 ${secs}s 到，停止")
                        stopCast(CastStopDiagnostics.TRIGGER_TIMER_EXPIRED)
                        stopSelf()
                    },
                    secs * 1000L,
                )
            }
        }
        return START_NOT_STICKY
    }

    private fun resolveTargetOrFail(pkgExtra: String, certExtra: String): CaptureTargetResult.Ok? {
        val store = PrefsTargetAppStore(this)
        val saved = store.loadSelection()
        val pkg = pkgExtra.ifBlank { saved?.packageName }
        val expectCert = certExtra.ifBlank { saved?.signingCertSha256 }
        val approvedShared = pkg?.let { store.loadSharedUidConsent(it) }
        val locCtx = com.cozyting.app.ui.AppLocaleManager.localizedContext(this)
        val resolver = CaptureTargetResolver(AndroidPackageIdentityLookup(this))
        return when (val r = resolver.resolveForCapture(pkg, expectCert, approvedShared)) {
            is CaptureTargetResult.Ok -> {
                // 开始时写回最新签名摘要（仍不存 UID）
                val label = saved?.label?.ifBlank { r.packageName } ?: r.packageName
                store.saveSelection(
                    com.cozyting.app.capture.TargetAppSelection(
                        packageName = r.packageName,
                        label = label,
                        signingCertSha256 = r.signingCertSha256,
                    ),
                )
                r
            }
            is CaptureTargetResult.Fail -> {
                lastFailMessage = r.localizedMessage(locCtx)
                event("目标解析失败[${r.reason}]: ${r.messageZh}")
                // 身份变化/卸载时清掉过期选择与旧授权
                if (r.reason == CaptureFailReason.NOT_FOUND ||
                    r.reason == CaptureFailReason.IDENTITY_CHANGED
                ) {
                    pkg?.let { store.clearSharedUidConsent(it) }
                    store.clearSelection()
                }
                null
            }
        }
    }

    private var statsTick = 0
    @Volatile private var yieldRequested:Boolean?=null

    internal fun directNoticeVolume(): NoticeVolume? {
        if (source != "app" || !running.get() || handle == 0L || paused || returningLocal ||
            DeskLink.relay || inputRestarting || activeScopeMode != CaptureScopeMode.SINGLE_APP ||
            speakerGate.id.isEmpty() || !lastStats.contains("streaming")) return null
        return NoticeVolume(NoticeVolume.Owner.DIRECT, speakerGate.id,
            settingsStore.loadMasterVolume(30), speakerGate.muted)
    }

    internal fun applyNoticeLevels(session: String, levels: Map<String, Int>): Boolean {
        if (directNoticeVolume()?.session != session) return false
        return applyDirectLevels(handle, levels, false).isNotEmpty()
    }

    private fun applyDirectLevels(h:Long, targets:Map<String,Int>, confirmed:Boolean):Map<String,Int> {
        val ids=activeReceiverIps()
        val saved=settingsStore.loadSpeakerVolumes()
        val accepted=linkedMapOf<String,Int>()
        VolumeSafetyGuard.syncToNative(settingsStore.volumeGuardPolicy())
        markVolumePending()
        for((id,level) in targets){
            if(id !in ids) continue
            val reply=runCatching { JSONObject(NativeBridge.queueSetVolumeChecked(h,id,level,confirmed)) }.getOrNull()
            val actual=reply?.optInt("volume",-1)?:-1
            if(reply?.optBoolean("queued")==true && actual in 0..100) accepted[id]=actual
        }
        if(accepted.any { saved[it.key]!=it.value }){
            settingsStore.saveSpeakerVolumes(saved+accepted)
            levelsChanged()
        }
        return accepted
    }

    private fun acceptDeviceLevels(stats:JSONObject) {
        if(DeskLink.relay || DeskLink.recovering || localVolumePending() || outstandingSince!=null || inputRestarting)return
        val receivers=stats.optJSONArray("receivers")?:return
        val ids=activeReceiverIps()
        val saved=settingsStore.loadSpeakerVolumes()
        val changed=mutableMapOf<String,Int>()
        for(i in 0 until receivers.length()){
            val room=receivers.optJSONObject(i)?:continue
            val ip=room.optString("ip")
            val v=room.optInt("volume_now",-1)
            if(ip in ids && room.optString("phase")=="streaming" && v in 0..100 && saved[ip]!=v)changed[ip]=v
        }
        if(changed.isNotEmpty()){
            settingsStore.saveSpeakerVolumes(saved+changed)
            settingsStore.roomBalance=null
            levelsChanged()
        }
    }

    private fun releaseRemoteVolume() {
        remoteVolume?.release()
        remoteVolume = null
    }

    private fun ownsVolumeKeys(h: Long) = running.get() && handle == h && !paused && !returningLocal &&
        activeScopeMode == CaptureScopeMode.GLOBAL_MEDIA && !DeskLink.btLive && settingsStore.remoteKeys

    private fun updateRemoteVolume(h: Long, stats: JSONObject) {
        if (!running.get() || handle != h || source != "app" || BuildConfig.IS_ACCEPTANCE) return
        runCatching {
            acceptDeviceLevels(stats)
            if (!ownsVolumeKeys(h)) {
                releaseRemoteVolume()
                return
            }
            val volume = remoteVolume ?: CastVolumeSession(this, enabledForCast = { ownsVolumeKeys(h) }) { current,wanted,levels ->
                if (!ownsVolumeKeys(h) || levels.isEmpty()) return@CastVolumeSession null
                val policy=settingsStore.volumeGuardPolicy()
                val origin=if(DeskLink.relay && !DeskLink.waitingVolume) DeskLink.desktopBalance()
                    else settingsStore.roomBalance
                val limit=if(policy.enabled && current>policy.normalizedSafeLimit) minOf(wanted,current) else wanted
                val plan=RoomBalance.safe(current,levels,limit,policy,origin)
                if (plan.volume==current) return@CastVolumeSession current
                val applied=if(DeskLink.relay) {
                    if(!DeskLink.roomVolume("",plan.volume))return@CastVolumeSession null
                    plan.levels
                }else applyDirectLevels(h,plan.levels,false)
                if(applied.isEmpty())return@CastVolumeSession null
                settingsStore.saveMasterVolume(plan.volume)
                settingsStore.roomBalance=plan.origin
                if(DeskLink.relay)settingsStore.saveSpeakerVolumes(settingsStore.loadSpeakerVolumes()+applied)
                remoteVolumeRevision++
                AppLog.i(TAG,"REMOTE_VOLUME before=$current target=$wanted applied=${plan.volume}")
                plan.volume
            }.also { remoteVolume=it }
            volume.sync(stats,settingsStore.remoteKeys && !paused,settingsStore.loadMasterVolume(30))
            if (volume.acceptsKeys() &&
                keySession?.onStreaming(settingsStore.volumeKeysOnDemand && settingsStore.remoteKeys) == false
            ) {
                android.widget.Toast.makeText(this, R.string.cast_keys_auto_failed,
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }.onFailure {
            remoteVolume?.release()
            remoteVolume=null
            AppLog.w(TAG,"REMOTE_VOLUME unavailable: ${it.javaClass.simpleName}")
        }
    }


    private fun relayCommand(intent:Intent):Boolean {
        val ip=intent.getStringExtra(EXTRA_IP).orEmpty()
        when(intent.action){
            ACTION_VOLUME -> {
                val value=intent.getIntExtra(EXTRA_VOLUME,0).coerceIn(0,100)
                DeskLink.roomVolume(ip,value)
                remoteVolume?.localChange(ip,value)
            }
            ACTION_PAUSE, ACTION_RESUME -> {
                paused=intent.action==ACTION_PAUSE
                DeskLink.clearAudio()
                updateNotification(force=true)
                QuickSettingsTileCompat.requestListeningState(this)
            }
            ACTION_ADD, ACTION_REMOVE -> DeskLink.send(packet("room","id" to ip,"on" to (intent.action==ACTION_ADD)))
            ACTION_SET_DELAY -> DeskLink.send(packet("delay","v" to intent.getIntExtra(EXTRA_DELAY,400).coerceIn(50,3000)))
            else -> return false
        }
        return true
    }

    // All route changes are serialized on the main looper. In-flight discoveries
    // and callbacks are discarded on stop, handoff or selection changes.
    private val recovery = RouteRecovery()
    private var scanGeneration = 0
    private var scanRunning = false
    @Volatile private var outstandingSince: Long? = null
    private val checkOfflineDeadline = Runnable {
        if (running.get() && phoneRecovery.waitingForLan) {
            lan.refresh()
            checkPhoneNetwork()
        }
    }
    @Volatile private var dropWhileAway = false
    @Volatile private var inputRestarting = false
    private val receiverNames = mutableMapOf<String,RoomIdentity>()
    private val restoredGeneration = mutableMapOf<String,Int>()
    private val lan by lazy { CastLan(this,main) { onLanChanged() } }

    private fun retrySpeaker(ip: String, expected: String): Boolean {
        val h = handle
        if (!running.get() || h == 0L || paused || returningLocal || DeskLink.relay ||
            expected.isBlank() || speakerGate.id != expected || ip !in activeInitialIps ||
            lan.address == null || !NativeBridge.retryReceiver(h, ip)) return false
        // The supervisor closes the old socket asynchronously. Give discovery a
        // fresh chance once it has done so, retaining the normal identity checks.
        main.postDelayed({
            if (handle == h && speakerGate.id == expected && ip in activeInitialIps) recovery.probeSoon()
        }, 1250)
        AppLog.i(TAG, "ROUTE requested individual retry slot=" + activeInitialIps.indexOf(ip))
        return true
    }

    private fun resetChecks() {
        scanGeneration++
        scanRunning=false
        recovery.clear()
        outputs.reset()
        if(handle!=0L && !DeskLink.relay) NativeBridge.verifyRoutes(handle,"")
    }

    private fun onLanChanged() {
        if (!running.get()) return
        cancelTransfer()
        wireless?.networkChanged()
        if (!checkPhoneNetwork()) return
        resetChecks()
        if (lan.address==null) {
            resetAudioHealth()
            showRecovery("wifi")
            noteOutage()
        } else {
            if (networkStatus=="wifi") showRecovery(if(DeskLink.relay)"mix" else "retry")
        }
    }

    private fun checkPhoneNetwork(): Boolean {
        if (!running.get() || returningLocal) return false
        if (source != "app") return true
        val now = android.os.SystemClock.elapsedRealtime()
        main.removeCallbacks(checkOfflineDeadline)
        when (phoneRecovery.network(now, lan.address != null)) {
            PhoneLanOutage.Step.RETURN_LOCAL -> {
                returnPhoneOutput(PhoneReturn.LAN_TIMEOUT)
                return false
            }
            PhoneLanOutage.Step.WAIT ->
                main.postDelayed(checkOfflineDeadline, phoneRecovery.remaining(now))
            PhoneLanOutage.Step.ONLINE -> Unit
        }
        return true
    }

    /** Only an actual receiver or relay failure requests a pause. Capture loss
     * and the LAN deadline restore the current Android route without a player command. */
    private fun returnPhoneOutput(cause: PhoneReturn) {
        if (!running.get()) return
        val session = phoneRecovery
        val result = session.beginReturn(cause) ?: return
        val h = handle
        DeskLink.afterRelease = null
        AppLog.i(TAG, "ROUTE local return reason=" + result.trigger + " relay=" + DeskLink.relay)
        fun complete() {
            if (session !== phoneRecovery || !running.get() || handle != h) return
            lastFailMessage = if (result.pauseFirst) getString(result.detail) else ""
            stopCast(result.trigger, nextOutput = "pc")
            stopSelf()
        }
        if (result.pauseFirst) {
            showRecovery("local")
            runCatching { pauseSource() }
            main.postDelayed({ complete() }, 450)
        } else complete()
    }

    private fun showRecovery(status:String) {
        if (networkStatus==status) return
        networkStatus=status
        AppLog.i(TAG,"ROUTE state="+status.ifEmpty{"ready"})
        updateNotification(force=true)
        QuickSettingsTileCompat.requestListeningState(this)
    }

    private fun noteOutage() {
        val now=android.os.SystemClock.elapsedRealtime()
        val since=outstandingSince ?: now.also { outstandingSince=it }
        if (now-since<15_000) return
        if (!dropWhileAway) {
            dropWhileAway=true
            encoder?.resetTiming()
        }
        // Keep the original capture for brief LAN drops. The independent
        // deadline releases the capture and both locks even without a PC.
    }

    private fun restartInputLocked(h: Long): Boolean {
        if (h != handle || !running.get() || returningLocal || lan.address == null ||
            wireless?.canReuse() != true) return false
        stopCaptureOnlyLocked()
        val ok = startCaptureLocked(captureUid, reuseEncoder = true)
        if (ok) applyLocalMuteForActiveBackend()
        return ok
    }

    private fun wakeInput():Boolean {
        if (inputRestarting) return false
        if (!phoneRecovery.inputMissing) {
            outstandingSince=null
            dropWhileAway=false
            return true
        }
        val h=handle
        inputRestarting=true
        switchExecutor.execute {
            val ok=runCatching {
                synchronized(captureLock) {
                    if (!running.get() || h!=handle) return@execute
                    // Never open debugging just to recover an interrupted network.
                    // A still-running helper has already taken the fast path.
                    restartInputLocked(h)
                }
            }.getOrDefault(false)
            main.post {
                if (h!=handle || !running.get()) return@post
                inputRestarting=false
                if (!ok) {
                    AppLog.w(TAG,"ROUTE capture unavailable after reconnect")
                    if (lan.address != null) returnPhoneOutput(phoneRecovery.inputFailure)
                    return@post
                }
                phoneRecovery.inputReady()
                resetAudioHealth()
                if (lan.address!=null) {
                    outstandingSince=null
                    dropWhileAway=false
                    AppLog.i(TAG,"ROUTE capture restored")
                } else dropWhileAway=false
            }
        }
        return false
    }

    private fun pauseSource() {
        val mgr=getSystemService(android.media.session.MediaSessionManager::class.java)
        val cn=android.content.ComponentName(this,NowPlayingNotificationListener::class.java)
        val players=runCatching { mgr.getActiveSessions(cn) }.getOrDefault(emptyList())
        var sent=false
        for (player in players) {
            if (player.packageName==packageName ||
                (activeScopeMode==CaptureScopeMode.SINGLE_APP && player.packageName!=targetPackage)) continue
            if (player.playbackState?.state in listOf(android.media.session.PlaybackState.STATE_PLAYING,
                    android.media.session.PlaybackState.STATE_BUFFERING)) {
                if (runCatching { player.transportControls.pause() }.isSuccess) sent=true
            }
        }
        if (!sent && activeScopeMode!=CaptureScopeMode.SINGLE_APP) {
            remoteVolume?.release(); remoteVolume=null
            val am=getSystemService(android.media.AudioManager::class.java)
            if(am.isMusicActive) for(action in 0..1) runCatching {
                am.dispatchMediaKeyEvent(android.view.KeyEvent(action,android.view.KeyEvent.KEYCODE_MEDIA_PAUSE))
            }
        }
    }

    private fun routeSample(h:Long, stats:JSONObject) {
        if (!running.get() || h!=handle || returningLocal || source!="app" || DeskLink.recovering) return
        if (!checkPhoneNetwork()) return
        val now=android.os.SystemClock.elapsedRealtime()
        val list=stats.optJSONArray("receivers") ?: JSONArray()
        val rows=(0 until list.length()).mapNotNull { list.optJSONObject(it) }
        val targets=activeInitialIps.toSet()
        val playing=rows.filter { it.optString("phase")=="streaming" && it.optString("ip") in targets }
        if (DeskLink.relay) {
            if (lan.address==null || !DeskLink.online || DeskLink.awaitingResume || !DeskLink.state.optBoolean("receiving")) {
                noteOutage()
                showRecovery(if(lan.address==null)"wifi" else "mix")
            } else {
                if (wakeInput()) showRecovery(DeskLink.state.optString("networkStatus"))
            }
            return
        }
        if(targets.isEmpty() || paused) return
        val labels = deviceStore.updateLabels(playing, localSocket = true)
        if (labels.isNotEmpty()) {
            for (d in labels) receiverNames[d.id] = RoomIdentity(d.id,d.name,d.roomName,d.deviceKey)
            updateNotification(force = true)
            DeskLink.service?.shareTransport()
        }
        if(receiverNames.keys!=targets) {
            receiverNames.keys.retainAll(targets)
            for(d in deviceStore.loadDevices()) if(d.id in targets)
                receiverNames.putIfAbsent(d.id,RoomIdentity(d.id,d.name,d.roomName,d.deviceKey))
        }
        val live=playing.map { it.optString("ip") }.toSet()
        val lost=targets-live
        val claimed=rows.filter { it.optString("error")=="taken_over" }.map { it.optString("ip") }.toSet()
        if(claimed.containsAll(targets)) { returnPhoneOutput(PhoneReturn.TAKEN_OVER); return }
        val step=recovery.evaluate(now,lan.address!=null,live.size,targets.size)
        if(step==RouteRecovery.Step.WAIT_NETWORK) { showRecovery("wifi"); noteOutage(); return }
        if(step==RouteRecovery.Step.PAUSE_LOCAL) { returnPhoneOutput(PhoneReturn.RECEIVERS_GONE); return }
        if(live.isEmpty()) noteOutage()
        // Restore saved levels before accepting initial PLAY acknowledgements.
        if(live.isNotEmpty()){
            for (row in playing) {
                val id=row.optString("ip")
                val count=row.optInt("reconnects")
                if (restoredGeneration.put(id,count)!=count && count>0) {
                    settingsStore.loadSpeakerVolumes()[id]?.let {
                        val v=VolumeSafetyGuard.clampForColdStartRestore(settingsStore.volumeGuardPolicy(),it)
                        markVolumePending()
                        NativeBridge.queueSetVolumeChecked(h,id,v,false)
                    }
                }
            }
        }
        if (live.isNotEmpty() && !wakeInput())return
        showRecovery(when { lost.isEmpty()->""; live.isNotEmpty()->"partial";else->"retry" })
        if (lost.isEmpty() || scanRunning || !recovery.due(now,live.isNotEmpty())) return
        val blocked=rows.filter { it.optBoolean("restart_suggested") }.map { it.optString("ip") }.toSet()
        val missing=lost-claimed-blocked
        if(missing.isEmpty())return
        val address=lan.address?:return
        val revision=scanGeneration
        val original=receiverNames.values.toList()
        scanRunning=true
        bg("route-rediscovery") {
            val seen=runCatching { lan.discover(address) }.getOrDefault(emptyList())
            main.post {
                if (scanGeneration!=revision || handle!=h || !running.get()) return@post
                scanRunning=false
                if(DeskLink.relay || returningLocal || paused || lan.address!=address || targets!=activeInitialIps.toSet())return@post
                val ids=seen.map { RoomIdentity(it.id,it.name,it.roomName,it.deviceKey) }
                val permits=mutableListOf<String>()
                for(old in original.filter { it.address in missing }){
                    val match=old.locate(original,ids)?:continue
                    if(match.address==old.address)permits.add(old.address)
                    else replaceAddress(h,old.address,seen.first {it.id==match.address})
                }
                AppLog.i(TAG,"ROUTE scan="+seen.size+" wanted="+missing.size+" verified="+permits.size)
                if(permits.isNotEmpty()) {
                    NativeBridge.verifyRoutes(h,permits.joinToString(","))
                }
            }
        }
    }

    private fun replaceAddress(h:Long,old:String,d:com.cozyting.app.cast.CastRouteSelection.Device) {
        val next=d.id
        val volumes=settingsStore.loadSpeakerVolumes()
        val level=VolumeSafetyGuard.clampForColdStartRestore(settingsStore.volumeGuardPolicy(),volumes[old]?:settingsStore.loadMasterVolume(35))
        settingsStore.saveSpeakerVolumes((volumes-old)+(next to level))
        settingsStore.roomBalance=null
        DeskLink.setTrim(this,next,DeskLink.roomTrim(this,old))
        activeInitialIps=activeInitialIps.map { if(it==old) next else it }.distinct()
        setActiveReceiverIps(activeInitialIps)
        deviceStore.saveDevices(deviceStore.loadDevices().filterNot { it.id==old || it.id==next }+d)
        deviceStore.saveLastSelectedSpeakerIds(activeInitialIps)
        NativeBridge.queueRemoveReceiver(h,old)
        NativeBridge.adjustRoom(h,next,DeskLink.roomTrim(this,next))
        NativeBridge.queueAddReceiver(h,next)
        NativeBridge.queueSetVolumeChecked(h,next,level,false)
        targetChangeListener?.invoke()
    }

    private var retryRelayGeneration = 0

    private fun endRelay() {
        if (!DeskLink.relay) return
        DeskLink.invite(this, R.string.link_relay_ended)
        stopCast(nextOutput = "pc")
        stopSelf()
    }

    // Losing the PC control connection says nothing about ownership of
    // the speaker. Resume only the same mix, never start a second sender.
    private fun recoverRelay() {
        DeskLink.clearAudio()
        val generation = ++retryRelayGeneration
        val expected = handle
        val session = DeskLink.mixSession
        val peer=DeskLink.host
        val rooms=activeInitialIps.toSet()
        val window=RouteRecovery()
        var lastRequest:Long?=null
        DeskLink.awaitingResume=true
        showRecovery(if(lan.address==null)"wifi" else "mix")
        val retry = object : Runnable {
            override fun run() {
                if(generation!=retryRelayGeneration || handle!=expected || !running.get() || !DeskLink.relay || returningLocal) return
                if (!checkPhoneNetwork()) return
                if (lan.address==null) {
                    window.clear()
                    main.postDelayed(this,1000)
                    return
                }
                val state=DeskLink.state
                val now=android.os.SystemClock.elapsedRealtime()
                val online=DeskLink.online && state.has("active")
                val currentRooms=state.rooms().filter { it.optBoolean("on") }.map { it.optString("id") }.toSet()
                val step=window.evaluate(now,lan.address!=null,0,1)
                val allowed=linkPrefs().getBoolean("control",false) && DeskLink.pcLive && DeskLink.canMix && DeskLink.mode!=2
                val next=RelayRecovery.next(online && lan.address!=null,
                    peer!=null && peer.fingerprint==DeskLink.host?.fingerprint, allowed,
                    session,state.optString("mixSession"), currentRooms==rooms && rooms.isNotEmpty(),
                    state.optBoolean("receiving"),lastRequest?.let { now-it<4000 }==true,
                    step==RouteRecovery.Step.PAUSE_LOCAL)
                when(next.withInputReady { wakeInput() }){
                    RelayRecovery.END -> { returnPhoneOutput(PhoneReturn.RELAY_ENDED); return }
                    RelayRecovery.DONE -> {
                        DeskLink.awaitingResume=false
                        showRecovery(state.optString("networkStatus"))
                        AppLog.i(TAG,"RELAY restored")
                        return
                    }
                    RelayRecovery.REJOIN -> if (DeskLink.send(packet("resumeMix","mixSession" to session,
                        "rooms" to JSONArray(rooms)))) lastRequest=now
                    RelayRecovery.WAIT -> Unit
                }
                main.postDelayed(this,1000)
            }
        }
        main.postDelayed(retry, 600)
    }

    private fun scheduleJoinTimeout(expected:Long){
        main.postDelayed({
            if(running.get() && handle==expected && DeskLink.relay && !DeskLink.awaitingResume && !DeskLink.state.optBoolean("receiving")){
                endRelay()
            }
        },16500)
    }

    private var transfer:TransferState?=null
    private var preparedSender=0L
    private fun cancelTransfer(t:TransferState?=transfer, notify:Boolean=true){
        if(t==null || t!==transfer)return
        transfer=null
        DeskLink.preparing=false
        val unused=preparedSender
        preparedSender=0L
        if(unused!=0L)bg("cancel-stage"){NativeBridge.stop(unused)}
        if(notify && DeskLink.online)DeskLink.send(packet("cancelTransfer","ref" to t.ref))
    }

    private fun transferIds(direct:Boolean):Set<String> {
        val active=activeReceiverIps().toSet()
        val assignment=DeskLink.assignment
        return if(direct && assignment!=null) assignment.directTargets(active).orEmpty() else active
    }

    private fun beginTransfer(ref:String,direct:Boolean):TransferState? {
        val ids=transferIds(direct)
        if(transfer!=null || ref.length!=32 || ids.isEmpty() || !running.get() ||
            !DeskLink.stagedTransfer || DeskLink.recovering || DeskLink.awaitingResume ||
            direct!=DeskLink.relay || returningLocal || !linkPrefs().getBoolean("control",false))return null
        val t=TransferState(ref,handle,ids,DeskLink.mixSession,direct,android.os.SystemClock.elapsedRealtime())
        transfer=t
        DeskLink.preparing=true
        main.postDelayed({cancelTransfer(t)},12000L)
        return t
    }

    private fun validTransfer(t:TransferState)=transfer===t && running.get() && !returningLocal &&
        t.direct==DeskLink.relay && DeskLink.stagedTransfer && !DeskLink.awaitingResume &&
        linkPrefs().getBoolean("control",false) &&
        t.accepts(t.ref,handle,transferIds(t.direct),DeskLink.mixSession,android.os.SystemClock.elapsedRealtime())

    private fun receiveTransfer(msg:JSONObject) {
        val ref=msg.optString("ref")
        when(msg.optString("op")){
            "cancelTransfer"->{transfer?.takeIf{it.ref==ref}?.let{cancelTransfer(it,false)}}
            "stageDirect"->{
                val session=DeskLink.mixSession
                if(session.isEmpty() || msg.optString("session")!=session ||
                    !DeskLink.state.optBoolean("receiving") ||
                    DirectSnapshot.read(msg,transferIds(true))==null) {
                    DeskLink.send(packet("cancelTransfer","ref" to ref));return
                }
                val t=beginTransfer(ref,true)?:run{DeskLink.send(packet("cancelTransfer","ref" to ref));return}
                val sender=NativeBridge.create(false)
                if(sender==0L){cancelTransfer(t);return}
                preparedSender=sender
                bg("stage-direct"){
                    val ok=runCatching{NativeBridge.stageTransfer(sender,t.rooms.joinToString(","),Build.MODEL?:"Android")}.getOrDefault(false)
                    main.post {
                        if(!ok || !validTransfer(t) || !DeskLink.send(packet("directReady","ref" to ref,"session" to session))){
                            cancelTransfer(t)
                        }
                    }
                }
            }
            "mixReady"->{
                val t=transfer?.takeIf{!it.direct && it.ref==ref}?:return
                if(!validTransfer(t) || !DeskLink.canMix || paused || !lastStats.contains("streaming")){
                    cancelTransfer(t);return
                }
                cancelTransfer(t,false)
                commitMix(ref)
            }
            "commitDirect"->{
                val t=transfer?.takeIf{it.direct && it.ref==ref}?:return
                val final=DirectSnapshot.read(msg,t.rooms)
                if(final==null || preparedSender==0L || msg.optString("session")!=t.session ||
                    !validTransfer(t) || DeskLink.recovering){cancelTransfer(t);return}
                val next=preparedSender
                preparedSender=0L
                cancelTransfer(t,false)
                val old=handle
                handle=next
                bg("release-relay"){NativeBridge.stop(old)}
                resumeDirect(final)
            }
        }
    }

    private fun linkAction(action:String){
        if(action=="cancelTransfer"){cancelTransfer(notify=false);return}
        if (action == "exitOffline") {
            // Revalidate on the service thread. Cancelling recovery is an explicit
            // local stop, not a request to stop the other sender on reconnect.
            if (running.get() && DeskLink.relay &&
                (!DeskLink.canControl || DeskLink.awaitingResume || networkStatus == "wifi")) {
                DeskLink.afterRelease = null
                stopCast(trigger = "offline_local", nextOutput = "pc")
                stopSelf()
                DeskLink.service?.refreshNotice(force = true)
            }
            return
        }
        if(action=="appUpdate"){
            if(running.get()){
                stopCast(trigger="app_update",nextOutput=if(DeskLink.relay)"pc" else "")
                stopSelf()
            }
            return
        }
        if(!running.get() || handle==0L || source!="app")return
        when(action){
            "sync"->{
                if(!DeskLink.relay || !DeskLink.state.optBoolean("receiving"))return
                val state=DeskLink.state
                val known=deviceStore.loadDevices().filter{it.isCastSink}.map{it.id}.toSet()+activeInitialIps
                val selected=state.rooms().filter{it.optBoolean("on") && it.optString("id") in known}
                if(selected.isEmpty())return
                val ids=selected.map{it.optString("id")}
                if(activeInitialIps!=ids){activeInitialIps=ids;setActiveReceiverIps(ids)}
                if(DeskLink.waitingVolume)return
                val origin=DeskLink.desktopBalance()
                if(settingsStore.roomBalance!=origin)settingsStore.roomBalance=origin
                val master=state.optInt("master",35).coerceIn(0,100)
                val volumes=settingsStore.loadSpeakerVolumes()
                val changes=selected.associate { it.optString("id") to it.optInt("volume",master).coerceIn(0,100) }
                if(settingsStore.loadMasterVolume(35)!=master || changes.any{volumes[it.key]!=it.value}){
                    settingsStore.saveMasterVolume(master)
                    settingsStore.saveSpeakerVolumes(volumes+changes)
                    remoteVolumeRevision++
                }
                for(d in selected) {
                    val ip=d.optString("id")
                    val adjust=d.optInt("trim")
                    if(DeskLink.roomTrim(this,ip)!=adjust) DeskLink.setTrim(this,ip,adjust)
                }
            }
            "suspend"->{
                if(DeskLink.relay){DeskLink.suspended=!DeskLink.suspended;DeskLink.clearAudio()}
            }
            "mix"->{
                if(DeskLink.relay || !DeskLink.canMix || DeskLink.recovering || DeskLink.preparing || paused)return
                if(!lastStats.contains("streaming"))return
                if(DeskLink.stagedTransfer) {
                    val ref=java.util.UUID.randomUUID().toString().replace("-","")
                    val t=beginTransfer(ref,false)?:return
                    val ids=JSONArray()
                    t.rooms.forEach{ids.put(JSONObject().put("id",it))}
                    if(!DeskLink.send(packet("stageMix","ref" to ref,"rooms" to ids,
                            "delay" to settingsStore.delayMs,"castMuted" to speakerGate.muted)))cancelTransfer(t)
                }else commitMix("")
            }
            "pcOnly", "bothLocal" -> {
                if (!DeskLink.relay || !DeskLink.canControl) return
                stopCast(nextOutput = if (action == "pcOnly") "pc" else "local")
                stopSelf()
            }
            "yield","remoteYield"->{
                if(!DeskLink.canControl || DeskLink.relay)return
                yieldRequested=action=="remoteYield"
                stopCast()
                stopSelf()
            }
            "requestBack"->{
                if(DeskLink.relay && !DeskLink.preparing){
                    if(DeskLink.stagedTransfer)DeskLink.send(packet("returnDirect","session" to DeskLink.mixSession))
                    else DeskLink.requestRelease {resumeDirect()}
                }
            }
            "direct"->{
                if(DeskLink.relay)resumeDirect()
            }
            "endRelay"->if(DeskLink.awaitingResume)returnPhoneOutput(PhoneReturn.RELAY_ENDED) else endRelay()
            "lostSpeakers"->returnPhoneOutput(PhoneReturn.RECEIVERS_GONE)
            "lost"->if(DeskLink.relay)recoverRelay()
        }
    }

    private fun commitMix(prepared:String){
        resetChecks()
        val old=handle
        val fresh=NativeBridge.create(false)
        if(fresh==0L)return
        val ids=activeReceiverIps()
        if(ids.isEmpty()){NativeBridge.stop(fresh);return}
        val lastDirect=lastStats
        val editing=localVolumePending()
        val desired=settingsStore.loadSpeakerVolumes()
        val master=settingsStore.loadMasterVolume(35)
        val transferDelay=settingsStore.delayMs.takeIf { it in 50..3000 } ?: autoDelayMs(this)
        activeInitialIps=ids.toList()
        remoteVolume?.release()
        remoteVolume=null
        DeskLink.clearAudio()
        DeskLink.mixSession=""
        speakerGate.begin(speakerGate.muted)
        DeskLink.relay=true
        DeskLink.suspended=false
        handle=fresh
        lastStats=mergeConnectingReceivers("",ids)
        bg("phone-to-desktop"){
            val latest=runCatching { NativeBridge.stats(old) }.getOrNull()
            val snapshot=HandoffLevels.direct(ids, master, desired,
                latest?.takeIf { it.contains("streaming") } ?: lastDirect, editing)
            AppLog.i(TAG,"MIX_HANDOFF master=$master editing=$editing levels="+snapshot.items.values.joinToString(","))
            NativeBridge.stop(old)
            if(handle==fresh && running.get() && DeskLink.relay){
                if(DeskLink.canMix) {
                    DeskLink.sendJoin(transferDelay, snapshot,prepared)
                    scheduleJoinTimeout(fresh)
                }else main.post{if(handle==fresh)endRelay()}
            }
        }
    }

    /** The relay's native engine is unused until hand-back. Keep the same capture,
     * audio permission and on-demand session through the change of output. */
    private fun resumeDirect(final:DirectSnapshot?=null){
        if(!running.get() || !DeskLink.relay || DeskLink.recovering)return
        val h=handle
        val ids=final?.levels?.keys?.toList() ?: DeskLink.assignment?.assigned(1)?.filter { it in activeInitialIps } ?: activeInitialIps
        if(ids.isEmpty()){stopCast();stopSelf();return}
        activeInitialIps=ids
        setActiveReceiverIps(ids)
        val delay=final?.delay ?: DeskLink.state.optInt("delay").takeIf { it in 50..3000 }
            ?: settingsStore.delayMs.takeIf{it>0} ?: autoDelayMs(this)
        settingsStore.delayMs=delay
        val policy=settingsStore.volumeGuardPolicy()
        val saved=settingsStore.loadSpeakerVolumes()
        val master=final?.master ?: VolumeSafetyGuard.clampForColdStartRestore(policy,settingsStore.loadMasterVolume(35))
        val levels=final?.levels ?: ids.associateWith { VolumeSafetyGuard.clampForColdStartRestore(policy,saved[it]?:master) }
        // A live transfer inherits the receiver levels. Don't turn a handoff
        // into a cold start. Any real increase still goes through the guard.
        val initial=if(final!=null) -1 else levels.values.minOrNull()?:0
        resetChecks()
        restoredGeneration.clear()
        outstandingSince=null
        dropWhileAway=false
        networkStatus=""
        if(final!=null){
            settingsStore.saveMasterVolume(master)
            settingsStore.saveSpeakerVolumes(saved+levels)
            settingsStore.roomBalance=final.origin?.takeIf {it.fits(master,levels)}
            for((ip,trim) in final.trims)DeskLink.setTrim(this,ip,trim)
            markVolumePending()
            levelsChanged()
        }
        DeskLink.recovering=true
        speakerGate.begin(final?.muted?:speakerGate.muted)
        DeskLink.mixSession=""
        DeskLink.relay=false
        DeskLink.suspended=false
        DeskLink.clearAudio()
        DeskLink.send(packet("leave"))
        remoteVolume?.release(); remoteVolume=null
        lastStats=mergeConnectingReceivers("",ids.toSet())
        bg("desktop-to-phone"){
            val result=runCatching{
                ids.forEach{NativeBridge.adjustRoom(h,it,DeskLink.roomTrim(this,it))}
                VolumeSafetyGuard.syncToNative(policy)
                NativeBridge.connectWithVolumeConfirm(h,ids.joinToString(","),delay,initial,initial,
                    if(ids.size>1)"multi_room" else "single_room",Build.MODEL?:"Android",false)
            }
            main.post{
                if(handle!=h || !running.get())return@post
                DeskLink.recovering=false
                val data=result.getOrNull()
                if(data==null || !data.contains("\"receivers\"")){
                    DeskLink.invite(this,R.string.desk_failed_direct)
                    stopCast(CastStopDiagnostics.TRIGGER_CONNECT_FAILED)
                    stopSelf()
                }else{
                    NativeBridge.verifyRoutes(h,"")
                    lastStats=data
                    val observed=runCatching{JSONObject(data).optJSONArray("receivers")}.getOrNull()
                    val matches=mutableSetOf<String>()
                    if(initial<0 && observed!=null)for(i in 0 until observed.length()){
                        val r=observed.optJSONObject(i)?:continue
                        val id=r.optString("ip")
                        if(r.optInt("volume_now",-1)==levels[id])matches+=id
                    }
                    val pending=levels.filterKeys{it !in matches}.mapValues{(_,v)->
                        VolumeSafetyGuard.clampForColdStartRestore(settingsStore.volumeGuardPolicy(),v)
                    }
                    applyDirectLevels(h,pending,false)
                    AppLog.i(TAG,"HANDOFF direct ready matched="+matches.size+" total="+levels.size)
                    if(paused)bg("pause-return"){NativeBridge.pause(h)}
                    updateNotification(force=true)
                    QuickSettingsTileCompat.requestListeningState(this)
                }
            }
        }
    }

    private fun resetAudioHealth() {
        audioHealth.reset()
        outputs.reset()
        heardPcm.set(false)
        quietTicks = 0
        audioStatus = ""
    }

    private fun restrictedLabel():String {
        if(activeScopeMode==CaptureScopeMode.SINGLE_APP) return targetLabel.take(36)
        return runCatching {
            val mgr=getSystemService(android.media.session.MediaSessionManager::class.java)
            val cn=android.content.ComponentName(this,NowPlayingNotificationListener::class.java)
            val pkg=mgr.getActiveSessions(cn).filter { it.packageName!=packageName &&
                it.playbackState?.state==android.media.session.PlaybackState.STATE_PLAYING }
                .map{it.packageName}.distinct().singleOrNull() ?:return ""
            resolveAppLabel(pkg).replace(Regex("[\\r\\n]")," ").take(36)
        }.getOrDefault("")
    }

    private fun sessionPlaying(): Boolean? = runCatching {
        val mgr = getSystemService(android.media.session.MediaSessionManager::class.java)
        val cn = android.content.ComponentName(this, NowPlayingNotificationListener::class.java)
        val states = mgr.getActiveSessions(cn).filter {
            it.packageName != packageName &&
                (activeScopeMode == CaptureScopeMode.GLOBAL_MEDIA || it.packageName == targetPackage)
        }.mapNotNull { it.playbackState?.state }
        when {
            states.isEmpty() -> null
            android.media.session.PlaybackState.STATE_PLAYING in states -> true
            else -> false
        }
    }.getOrNull()

    /** The bootstrap and network watchdogs are independent of source loudness. */
    private fun sampleInput(h: Long, stats: JSONObject) {
        if (!running.get() || h != handle || source != "app") return
        if (displayPausedHandle == h && !DeskLink.relay) {
            if (audioStatus != "idle") {
                audioStatus = "idle"
                updateNotification(force=true)
            }
            return
        }
        if (paused || dropWhileAway || returningLocal || phoneRecovery.inputMissing ||
            lan.address == null || DeskLink.suspended || DeskLink.recovering) {
            resetAudioHealth()
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        val backend = captureBackend as? ShellCaptureBackend
        val heard = heardPcm.getAndSet(false)
        if (heard) quietTicks = 0 else quietTicks++
        val playing = if (quietTicks >= 2) sessionPlaying() else null
        backend?.probeQuietInput = quietTicks >= 2 && playing != false
        val hint = if (quietTicks >= 2) backend?.inputHint else null
        val input = CaptureHealth.resolve(playing, hint)
        val rows = stats.optJSONArray("receivers")
        val ready = if (DeskLink.relay) {
            DeskLink.online && DeskLink.state.optBoolean("receiving") &&
                DeskLink.state.optBoolean("active") && DeskLink.state.optBoolean("outputHealthy", true)
        } else {
            val live = (0 until (rows?.length() ?: 0)).mapNotNull { rows?.optJSONObject(it) }
                .filter { it.optString("phase") == "streaming" && it.optString("ip") in activeInitialIps }
            val seen = live.map {
                outputs.sample(it.optString("ip"), now, it.optLong("aus_written"),
                    it.optLong("timer_requests") + it.optLong("heartbeat_acks"))
            }
            seen.isNotEmpty() && seen.all { it }
        }
        val muted = if (DeskLink.relay) DeskLink.state.optBoolean("castMuted") ||
            DeskLink.state.optInt("mobile", 100) == 0 else speakerGate.muted
        val blocks = pcmBlocks.get().toLong()
        val next = audioHealth.tick(now, input, blocks, heard, pushed, ready, muted)
        val label=if(next=="limited")restrictedLabel() else ""
        if (next != audioStatus || limitedApp!=label) {
            limitedApp=label
            audioStatus = next
            AppLog.i(TAG, "INPUT state=$next input=$input output=$ready")
            if (next=="limited" && DeskLink.online) DeskLink.main.post {
                if (running.get() && audioStatus=="limited" && DeskLink.online) DeskLink.bt?.tick()
            }
            updateNotification(force = true)
        }
        // Missing PCM blocks are different from PCM containing zeros. Keep
        // the same approved scope and never retry merely on quiet content.
        if (backend != null && next == "stalled" && audioHealth.takeRepair(now)) {
            switchExecutor.execute {
                synchronized(captureLock) {
                    if (running.get() && h == handle && captureBackend === backend && !paused &&
                        !dropWhileAway && pcmBlocks.get().toLong() == blocks) {
                        val restored = backend.refreshCapture()
                        AppLog.i(TAG, "INPUT refresh=$restored")
                    }
                }
            }
        }
    }

    private fun statsLoop() {
        val session = phoneRecovery
        main.post(object : Runnable {
            override fun run() {
                if (!running.get() || session !== phoneRecovery || handle == 0L) return
                if (communication == null) monitorPhoneMute()
                communication?.tick()
                val h = handle
                if (statsTick%5==0) lan.refresh()
                bg("stats") {
                    if (!running.get() || handle != h) return@bg
                    val rawStats = if (DeskLink.relay) DeskLink.desktopStats() else NativeBridge.stats(h)
                    if (!running.get() || handle != h) return@bg
                    lastStats = rawStats
                    AppLog.i(TAG, "STATS pushed=$pushed dropped=$dropped " + com.cozyting.app.cast.SpeakerLabels.forLog(lastStats))
                    if(!DeskLink.relay)encoder?.let { enc ->
                        AppLog.i(TAG, "DIRECT captureMax=${enc.peakCaptureMs} encodeMax=${enc.peakOutputMs} inputLost=${enc.lostInput} inputRecovered=${enc.recoveredInput}")
                    }
                    runCatching {
                        val stats = JSONObject(rawStats)
                        main.post {
                            routeSample(h,stats)
                            sampleInput(h,stats)
                            if(!returningLocal) updateRemoteVolume(h,stats)
                        }
                        val lat = stats.optJSONObject("latency")
                        if (lat != null) {
                            AppLog.i(
                                TAG,
                                "LATENCY kind=${lat.optString("kind")} e2e=${lat.opt("e2e_est_ms")} " +
                                    "ahead=${lat.opt("schedule_ahead_ms")} delay_ms=${lat.optLong("playback_delay_ms")} " +
                                    "flushed_aus=${lat.optLong("feed_flushed_aus_at_start")} " +
                                    "def=${lat.optString("definition").take(120)}",
                            )
                        }
                    }
                    if (source == "app" && pushed == 0L && !noAudioHintPosted && statsTick >= 5) {
                        noAudioHintPosted = true
                        event("未收到可捕获音频，可能未播放/禁止捕获/不支持")
                    }
                    val tick = ++statsTick
                    // 主路径为系统 MediaSession 事件回调；此处仅每 10 秒低频兜底一次且仅在快照变化时触发业务
                    if (source == "app" && tick % 10 == 0 && settingsStore.autoDetectAudioSource) {
                        main.post {
                            if (running.get() && source == "app") sessionTracker?.refresh()
                        }
                    }
                    // 文案或设备状态变化时立即刷新通知，无变化时不重复打扰系统通知栏
                    main.post { updateNotification(force = false) }
                }
                // 1s 刷新，供界面持续更新延迟诊断
                main.postDelayed(this, 1000)
            }
        })
    }

    private fun cachedDeviceNamesByIp(): Map<String, String> = runCatching {
        if (!::deviceStore.isInitialized) return@runCatching emptyMap<String, String>()
        val rooms = if (DeskLink.online && DeskLink.canControl && (!running.get() || DeskLink.relay)) DeskLink.state.rooms() else emptyList()
        com.cozyting.app.cast.SpeakerLabels.labels(deviceStore.loadDevices(), rooms)
    }.getOrDefault(emptyMap())

    private fun formatNotificationCopy(): CastNotificationFormatter.NotificationCopy {
        val locCtx = com.cozyting.app.ui.AppLocaleManager.localizedContext(this)
        return CastNotificationFormatter.format(
            source = source,
            scopeMode = activeScopeMode,
            targetLabel = targetLabel,
            targetPackage = targetPackage,
            paused = paused,
            statsJson = lastStats,
            fallbackIps = activeInitialIps,
            deviceNamesByIp = cachedDeviceNamesByIp(),
            strings = CastNotificationFormatter.Strings.fromContext(locCtx),
        )
    }

    private fun castNotice() = SessionNotice.Cast(formatNotificationCopy(), paused, networkStatus, audioStatus)

    private fun updateNotification(force: Boolean = true) {
        if (!running.get()) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { updateNotification(force) }
            return
        }
        SessionNotice.shared.updateCast(this, castNotice(), force)
    }

    private fun finishCastNotice() {
        val session = phoneRecovery
        val hint = serviceHint ?: session.ending?.takeUnless { it.pauseFirst }
        fun finish() {
            if (running.get() || session !== phoneRecovery) return
            SessionNotice.shared.finish(this)
            if (hint != null) SessionNotice.shared.showHint(this, hint)
        }
        if (Looper.myLooper()==Looper.getMainLooper()) finish() else main.post { finish() }
    }

    private fun resolveAppLabel(pkg: String): String =
        runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.substringAfterLast('.').ifBlank { pkg })

    private fun startAutoSourceMonitor() {
        val pendingInitialBlocked = initialBlockedPackage
        stopAutoSourceMonitor()
        if (!running.get() || source != "app") return
        initialBlockedPackage = pendingInitialBlocked
        initialSessionsSnapshotted = false
        blockedUntilNewPlaySeq = emptyMap()
        sessionTracker = NowPlayingTracker(
            context = this,
            onUpdate = {},
            onSessionsChanged = { sessions -> onActiveSessionsChanged(sessions) },
            publishMetadata = false,
        ).also { it.start() }
    }

    private fun stopAutoSourceMonitor() {
        sessionTracker?.stop()
        sessionTracker = null
        blockedUntilNewPlaySeq = emptyMap()
        initialBlockedPackage = null
        initialSessionsSnapshotted = false
    }

    private fun onActiveSessionsChanged(sessions: List<ActiveMediaSessionSelector.SessionSnapshot>) {
        if (activeScopeMode != CaptureScopeMode.SINGLE_APP) return
        remoteVolume?.onSourcePlaying(sessions.firstOrNull { it.packageName == targetPackage && it.isPlaying }?.tokenKey)
        if (!running.get() || source != "app") return
        if (!initialSessionsSnapshotted) {
            initialSessionsSnapshotted = true
            val initialBlocked = linkedMapOf<String, Long>()
            for (snap in sessions) {
                if (snap.isPlaying && snap.packageName.isNotBlank() && snap.packageName != targetPackage) {
                    val prev = initialBlocked[snap.packageName]
                    if (prev == null || snap.lastBecamePlayingSeq > prev) {
                        initialBlocked[snap.packageName] = snap.lastBecamePlayingSeq
                    }
                }
            }
            initialBlockedPackage?.let { pkg ->
                if (pkg !in initialBlocked) {
                    val maxSeq = sessions
                        .filter { it.packageName == pkg && it.isPlaying }
                        .maxOfOrNull { it.lastBecamePlayingSeq }
                    if (maxSeq != null) initialBlocked[pkg] = maxSeq
                }
            }
            blockedUntilNewPlaySeq = initialBlocked
        } else {
            blockedUntilNewPlaySeq = ActiveMediaSessionSelector.pruneBlockedPackages(
                blockedUntilNewPlaySeq = blockedUntilNewPlaySeq,
                sessions = sessions,
            )
        }

        if (!settingsStore.autoDetectAudioSource || settingsStore.sourceMode != "app") return
        // Do not move a second app onto the speaker while both are playing.
        // Once the selected source pauses, the normal auto-selection rules apply.
        val favs = targetStore.loadFavoriteSources()
        if (favs.isEmpty()) return

        val candidate = ActiveMediaSessionSelector.selectAutoDetectCandidate(
            sessions = sessions,
            favoriteSources = favs,
            isCasting = true,
            currentSelectedPackage = targetPackage,
            selfPackage = packageName,
            blockedUntilNewPlaySeq = blockedUntilNewPlaySeq,
            separateLocalPlayback = activeEngineMode == CaptureEngineMode.WIRELESS_DEBUG,
        ) ?: return

        val decision = AutoSourceSelectionPolicy.decide(
            AutoSourceSelectionPolicy.Input(
                globalAutoDetectEnabled = settingsStore.autoDetectAudioSource,
                isCasting = true,
                sourceMode = settingsStore.sourceMode,
                currentSelectedPackage = targetPackage,
                selfPackage = packageName,
                nowPlayingPackage = candidate.packageName,
                nowPlayingIsPlaying = candidate.isPlaying,
                favoriteSources = favs,
            ),
        )
        val nextPkg = (decision as? AutoSourceSelectionPolicy.Decision.AutoSelect)?.packageName ?: return
        if (nextPkg == targetPackage || nextPkg == switchingToPackage) return
        requestHotSwitchTarget(nextPkg, resolveAppLabel(nextPkg), autoDetected = true)
    }

    private fun requestHotSwitchTarget(newPackage: String, newLabel: String, autoDetected: Boolean) {
        // Snapshot on the main thread. Session state is only a routing hint.
        // The capture UID is still verified in hotSwitchCaptureTarget.
        val alreadyPlaying = autoDetected || sessionTracker?.currentSessionsSnapshot().orEmpty().any {
            it.packageName == newPackage && it.isPlaying
        }
        switchingToPackage = newPackage
        switchExecutor.execute {
            try {
                hotSwitchCaptureTarget(newPackage, newLabel, autoDetected, alreadyPlaying)
            } finally {
                if (switchingToPackage == newPackage) switchingToPackage = null
            }
        }
    }

    private fun routeFor(pkg: String, previous: String = "", playing: Boolean = false) = FanqieRoute.resolve(
        pkg, activeEngineMode, activeScopeMode, activeKeepLocalOutput, previous, playing, settingsStore.muteMode(pkg)
    )

    /** Change the audio mix without recreating the encoder or MiPlay connections.
     * Scope changes originate only in the user's capture settings. */
    private fun applyAudioSettings(session: Long) = synchronized(captureLock) {
        if (!running.get() || handle != session ||
            settingsStore.captureEngineMode != activeEngineMode) return@synchronized
        val backend = captureBackend ?: return@synchronized
        val scope = settingsStore.captureScopeMode
        val keep = settingsStore.keepLocalOutput
        val single = scope == CaptureScopeMode.SINGLE_APP
        val resolved = if (single) resolveTargetOrFail("", "") else null
        val pkg = resolved?.packageName.orEmpty()
        val uid = resolved?.uid ?: -1
        val route = FanqieRoute.resolve(pkg, activeEngineMode, scope, keep, mode = settingsStore.muteMode(pkg))
        routeProbe = null
        val result = if (single && resolved == null) null else backend.switchCapture(
            AudioCaptureBackend.CaptureRequest(scope, uid, keep, route.muteTargetTracks)
        )
        if (!running.get() || handle != session) return@synchronized
        if (result !is AudioCaptureBackend.StartResult.Started) {
            // Do not keep a global mix running when switching back failed.
            lastFailMessage = AppLocaleManager.localizedContext(this).getString(R.string.scope_switch_failed)
            event(lastFailMessage)
            stopCast(CastStopDiagnostics.TRIGGER_HOT_SWITCH_FAILED)
            main.post { stopSelf(); targetChangeListener?.invoke() }
            return@synchronized
        }
        val oldHandling = activeMuteHandling
        activeScopeMode = scope
        reconcileKeysLocked()
        activeKeepLocalOutput = keep
        targetPackage = pkg
        targetLabel = if (single) resolveAppLabel(pkg)
            else AppLocaleManager.localizedContext(this).getString(R.string.cast_notif_global_media)
        targetAutoDetected = false
        captureUid = uid
        activeMuteHandling = result.muteHandling
        if (oldHandling != activeMuteHandling) {
            if (oldHandling == AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE)
                publishMute(localMute.restore())
            applyLocalMuteForActiveBackend()
        }
        armProbe(route, uid)
        noAudioHintPosted = false
        event("CAPTURE_SCOPE scope=$scope uid=$uid mute=$activeMuteHandling")
        main.post {
            if (running.get() && handle == session && activeScopeMode == scope) {
                if (single) {
                    releaseRemoteVolume()
                    startAutoSourceMonitor()
                } else {
                    stopAutoSourceMonitor()
                    runCatching { updateRemoteVolume(session, JSONObject(lastStats)) }
                }
                updateNotification()
                targetChangeListener?.invoke()
            }
        }
        Unit
    }

    private fun armProbe(route: FanqieRoute, uid: Int) {
        val generation = handle
        main.post { if (running.get() && handle == generation) resetAudioHealth() }
        routeProbe = if (route.watch && uid >= 0)
            SmartMuteProbe(uid,route.legacyTrack) else null
    }

    private fun reportIsolatedRoute(uid: Int, name: String) {
        val probe = routeProbe ?: return
        if (probe.uid != uid) return
        val hint = SmartMuteProbe.Route.entries.firstOrNull { it.name == name } ?: return
        main.post {
            if (probe !== routeProbe || !running.get() || paused ||
                activeMuteHandling != AudioCaptureBackend.LocalMuteHandling.ISOLATED_APP_LOOPBACK) return@post
            val matching = sessionTracker?.currentSessionsSnapshot().orEmpty()
                .filter { it.packageName == targetPackage }
            val playing = matching.takeIf { it.isNotEmpty() }?.any { it.isPlaying }
            if (!probe.shouldRetry(hint,playing,android.os.SystemClock.elapsedRealtime())) return@post
            switchExecutor.execute {
                synchronized(captureLock) {
                    if (probe !== routeProbe || !running.get() || uid != captureUid ||
                        activeKeepLocalOutput || activeScopeMode != CaptureScopeMode.SINGLE_APP ||
                        probe.heard) return@synchronized
                    val backend = captureBackend as? ShellCaptureBackend ?: return@synchronized
                    routeProbe = null
                    AppLog.i(TAG,"SMART_MUTE retry uid=$uid route=$hint captured=${probe.heard}")
                    val result = backend.switchCapture(AudioCaptureBackend.CaptureRequest(
                        CaptureScopeMode.SINGLE_APP, uid, keepLocalOutput = false, muteTargetTracks = true
                    ))
                    if (!running.get()) return@synchronized
                    if (result is AudioCaptureBackend.StartResult.Started) {
                        activeMuteHandling = result.muteHandling
                        applyLocalMuteForActiveBackend()
                        main.post { updateNotification() }
                    } else if (result is AudioCaptureBackend.StartResult.Failed) {
                        localMuteStatusResId = R.string.smart_retry_failed
                        if (!result.messageZh.contains("已恢复原音源")) main.post {
                            if (captureBackend === backend && uid == captureUid) {
                                stopCast(CastStopDiagnostics.TRIGGER_HOT_SWITCH_FAILED)
                                stopSelf()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun applyLocalMuteForActiveBackend() {
        when (activeMuteHandling) {
            AudioCaptureBackend.LocalMuteHandling.TARGET_TRACK_MUTE -> {
                localMute.skip("per-player gain on single-app secondary mix")
                localMuteStatus = LocalOutputMute.Status.PENDING_VERIFY
                localMuteStatusResId = R.string.target_track_mute
                localMuteStatusZh = "单 App 兼容投送，仅处理目标应用的媒体音轨"
                AppLog.i(TAG, "LOCAL_MUTE mode=TARGET_TRACK_MUTE")
            }
            AudioCaptureBackend.LocalMuteHandling.ISOLATED_APP_LOOPBACK -> {
                localMute.skip("isolated single-app loopback mute")
                localMuteStatus = LocalOutputMute.Status.ACTIVE_VERIFIED
                localMuteStatusResId = R.string.cast_mute_status_single_app
                localMuteStatusZh = "单 App 本机静音已生效（无感环回，不影响其他 App 手机出声）"
                AppLog.i(TAG, "LOCAL_MUTE mode=ISOLATED_APP_LOOPBACK msg=$localMuteStatusZh")
            }
            AudioCaptureBackend.LocalMuteHandling.SYSTEM_ROUTE_LOOPBACK -> {
                localMute.skip("system route loopback")
                localMuteStatus = LocalOutputMute.Status.ACTIVE_VERIFIED
                localMuteStatusResId = R.string.cast_mute_status_global
                localMuteStatusZh = "全局媒体本机静音已生效（无感环回路由）"
                AppLog.i(TAG, "LOCAL_MUTE mode=SYSTEM_ROUTE_LOOPBACK msg=$localMuteStatusZh")
            }
            AudioCaptureBackend.LocalMuteHandling.KEEP_LOCAL_OUTPUT -> {
                localMuteStatusResId = 0
                publishMute(localMute.beginMuteForCast(LocalOutputMute.Policy.KEEP_LOCAL_OUTPUT))
            }
            AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE -> {
                localMuteStatusResId = 0
                publishMute(localMute.beginMuteForCast(LocalOutputMute.Policy.GLOBAL_STREAM_MUTE))
            }
        }
    }

    /**
     * 在保持当前采集后端与音箱投送会话不断线的前提下，按严格单 UID 热切换捕获目标。
     * 任何解析或重建失败一律 fail-closed（尝试恢复原 UID，无法恢复则停止会话），绝不退化全系统捕获。
     */
    private fun hotSwitchCaptureTarget(newPackage: String, newLabel: String, autoDetected: Boolean, alreadyPlaying: Boolean) {
        synchronized(captureLock) {
            val backend = captureBackend ?: return
            if (!running.get() || source != "app" || activeScopeMode != CaptureScopeMode.SINGLE_APP) return
            if (newPackage.isBlank() || newPackage == targetPackage) return

            val locCtx = com.cozyting.app.ui.AppLocaleManager.localizedContext(this)
            val modeLabel = if (autoDetected) "自动" else "手动"
            val approvedShared = targetStore.loadSharedUidConsent(newPackage)
            val resolver = CaptureTargetResolver(AndroidPackageIdentityLookup(this))
            val resolved = when (val r = resolver.resolveForCapture(newPackage, approvedSharedUidPackages = approvedShared)) {
                is CaptureTargetResult.Ok -> r
                is CaptureTargetResult.Fail -> {
                    event("${modeLabel}切换音源被拒绝[${r.reason}]: ${r.messageZh}")
                    if (!autoDetected) {
                        hotSwitchFeedback.set(locCtx.getString(R.string.cast_hotswitch_rejected, r.localizedMessage(locCtx)))
                        main.post { targetChangeListener?.invoke() }
                    }
                    return
                }
            }
            val prevPkg = targetPackage
            val prevUid = captureUid
            val prevLabel = targetLabel.ifBlank { prevPkg.substringAfterLast('.') }
            event("正在${modeLabel}热切换音源：$prevLabel -> $newLabel（uid $prevUid -> ${resolved.uid}）")

            val route = routeFor(resolved.packageName, prevPkg, alreadyPlaying)
            val change = if (backend is ShellCaptureBackend) {
                backend.switchCapture(AudioCaptureBackend.CaptureRequest(
                    CaptureScopeMode.SINGLE_APP, resolved.uid, route.renderLocally, route.muteTargetTracks
                ))
            } else backend.hotSwitchUid(resolved.uid, route.renderLocally)
            when (val switched = change) {
                is AudioCaptureBackend.StartResult.Started -> {
                    if (!running.get()) return
                    val next = switched.muteHandling
                    val previous = activeMuteHandling
                    if (previous != next) {
                        activeMuteHandling = next
                        if (previous == AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE) {
                            publishMute(localMute.restore())
                        }
                        applyLocalMuteForActiveBackend()
                    }
                    targetPackage = resolved.packageName
                    targetLabel = newLabel
                    targetAutoDetected = autoDetected
                    captureUid = resolved.uid
                    armProbe(route, resolved.uid)
                    noAudioHintPosted = false
                    lastFailMessage = ""
                    targetStore.saveSelection(
                        TargetAppSelection(
                            packageName = resolved.packageName,
                            label = newLabel,
                            signingCertSha256 = resolved.signingCertSha256,
                        ),
                    )
                    if (!autoDetected) {
                        hotSwitchFeedback.set(locCtx.getString(R.string.cast_hotswitch_ok, newLabel))
                    }
                    event(
                        if (autoDetected) {
                            "已自动切换音源：$newLabel（uid=${resolved.uid}）"
                        } else {
                            "已切换音源：$newLabel（uid=${resolved.uid}）"
                        },
                    )
                    main.post {
                        remoteVolume?.onSourcePlaying(sessionTracker?.currentSessionsSnapshot()
                            ?.firstOrNull { it.packageName==targetPackage && it.isPlaying }?.tokenKey)
                        updateNotification()
                        targetChangeListener?.invoke()
                    }
                }
                is AudioCaptureBackend.StartResult.Failed -> {
                    if (switched.messageZh.contains("已恢复原音源")) {
                        lastFailMessage = ""
                        event("无法热切换至 $newLabel，已保持当前音源 $prevLabel：${switched.messageZh}")
                        if (!autoDetected) {
                            hotSwitchFeedback.set(locCtx.getString(R.string.cast_hotswitch_reverted, newLabel, prevLabel))
                        }
                        main.post {
                            updateNotification()
                            targetChangeListener?.invoke()
                        }
                    } else {
                        lastFailMessage = locCtx.getString(R.string.cast_hotswitch_stopped, newLabel, switched.messageZh)
                        event(lastFailMessage)
                        main.post {
                            stopCast(CastStopDiagnostics.TRIGGER_HOT_SWITCH_FAILED)
                            stopSelf()
                            targetChangeListener?.invoke()
                        }
                    }
                }
            }
        }
    }

    /** 仅停止当前采集后端（保留编码器、MediaProjection 与音箱连接）。 */
    private fun stopCaptureOnlyLocked() {
        captureOwner = Any()
        val oldBackend = captureBackend
        captureBackend = null
        runCatching { oldBackend?.stop() }
    }

    /** 启动当前采集后端（MediaProjectionBackend 或 ShellCaptureBackend）；失败一律 fail-closed。 */
    private fun startCaptureLocked(uid: Int, reuseEncoder: Boolean): Boolean {
        val owner = Any()
        captureOwner = owner
        val debug = wireless
        val session = phoneRecovery
        val backend: AudioCaptureBackend = when (activeEngineMode) {
            CaptureEngineMode.STANDARD -> {
                val proj = projection
                if (proj == null) {
                    lastFailMessage = AppLocaleManager.localizedContext(this).getString(R.string.cast_err_projection_unavailable)
                    event(lastFailMessage)
                    return false
                }
                MediaProjectionBackend(
                    projection = proj,
                    isSessionRunning = { running.get() && captureOwner === owner },
                    onEvent = { event(it) },
                )
            }
            CaptureEngineMode.WIRELESS_DEBUG -> {
                ShellCaptureBackend(
                    context = applicationContext,
                    isSessionRunning = { running.get() && captureOwner === owner },
                    onEvent = { event(it) },
                    onRoute = ::reportIsolatedRoute,
                    prepareRestart = { debug?.prepareRestart(owner) == true },
                    onDiscoveryUnavailable = { debug?.discoveryFailed(owner) },
                    onPairingRejected = { debug?.pairingRejected(owner) },
                    afterRestart = { debug?.handshake(owner, it) },
                )
            }
        }

        val enc = if (reuseEncoder && encoder != null) {
            encoder!!
        } else {
            AacEncoder { au ->
                val h = handle
                if (h != 0L && h != displayPausedHandle) {
                    if (NativeBridge.pushAac(h, au) == 0) pushed++ else dropped++
                }
            }.also { encoder = it }
        }

        pcmBlocks.set(0)
        pcmPeak = 0
        val route = routeFor(targetPackage)
        val req = AudioCaptureBackend.CaptureRequest(
            scopeMode = activeScopeMode,
            targetUid = uid,
            keepLocalOutput = route.renderLocally,
            muteTargetTracks = route.muteTargetTracks,
        )
        val result = backend.start(
            request = req,
            onPcmFrame = { buf, len -> onCapturedPcmFrame(enc, buf, len) },
            onFatalError = failure@{ reason ->
                // The reader can end immediately, even before start() returns.
                // Ownership, not the publication order of captureBackend, identifies this cast.
                if (!running.get() || captureOwner !== owner) return@failure
                main.post {
                    if (!running.get() || session !== phoneRecovery || captureOwner !== owner ||
                        returningLocal) return@post
                    if (backend is ShellCaptureBackend) {
                        lan.refresh()
                        if (!checkPhoneNetwork()) return@post
                        val cause = debug?.failure() ?: PhoneReturn.INPUT_LOST
                        AppLog.w(TAG, "CAPTURE ended reason=" + cause.trigger)
                        session.inputEnded(cause, lan.address != null, DeskLink.awaitingResume)
                            ?.let { returnPhoneOutput(it) }
                        return@post
                    }
                    lastFailMessage = reason
                    event(reason)
                    stopCast(CastStopDiagnostics.TRIGGER_CAPTURE_FATAL_ERROR)
                    stopSelf()
                    targetChangeListener?.invoke()
                }
            },
        )
        return when (result) {
            is AudioCaptureBackend.StartResult.Started -> {
                captureBackend = backend
                if (backend is ShellCaptureBackend) debug?.handshake(owner, true)
                activeMuteHandling = result.muteHandling
                armProbe(route, uid)
                true
            }
            is AudioCaptureBackend.StartResult.Failed -> {
                if (backend is ShellCaptureBackend) debug?.handshake(owner, false)
                if (captureOwner === owner) captureOwner = Any()
                if (!reuseEncoder && running.get() && session === phoneRecovery) {
                    if (backend is ShellCaptureBackend) when (debug?.failure()) {
                        PhoneReturn.DEBUG_UNAVAILABLE -> serviceHint = PhoneReturn.START_BLOCKED
                        PhoneReturn.PAIRING_REJECTED -> serviceHint = PhoneReturn.PAIRING_REJECTED
                        else -> Unit
                    }
                    lastFailMessage = result.messageZh
                    event(lastFailMessage)
                }
                runCatching { backend.stop() }
                false
            }
        }
    }

    private fun onCapturedPcmFrame(enc: AacEncoder, buf: ByteArray, len: Int) {
        if (paused || !running.get() || dropWhileAway || returningLocal) return
        var i = 0
        var blockPeak = 0
        while (i + 1 < len) {
            val s = (buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)
            val a = kotlin.math.abs(s.toShort().toInt())
            if (a > blockPeak) blockPeak = a
            i += 2
        }
        if (blockPeak > pcmPeak) pcmPeak = blockPeak
        if (blockPeak >= 16) heardPcm.lazySet(true)
        if (blockPeak >= 80 && displayPausedHandle != 0L &&
            android.os.SystemClock.elapsedRealtime() >= listenAfter) playerRestarted = true
        val blocks = pcmBlocks.incrementAndGet().toLong()
        if (blocks % 12 == 0L) {
            val snap = PcmProbe.analyzeInterleavedS16LeStereo(buf, len)
            if (snap.rms >= 80.0) routeProbe?.heard = true
            if (BuildConfig.IS_ACCEPTANCE) {
                lastPcmProbe =
                    "RMS=${"%.0f".format(snap.rms)} peak=${snap.peak} " +
                        "A=${"%.2e".format(snap.energyA)} B=${"%.2e".format(snap.energyB)} " +
                        "⇒ ${snap.dominant} | ${snap.verdictZh}"
                AppLog.i(TAG, "PCM_PROBE $lastPcmProbe")
            }
            if (activeMuteHandling == AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE) {
                val prevLocked = localMute.snapshot().probeLocked
                val muteSnap = localMute.onCaptureEnergy(snap.rms)
                if (muteSnap.status != localMuteStatus || muteSnap.probeLocked != prevLocked) {
                    publishMute(muteSnap)
                    event(muteSnap.messageZh)
                }
            }
        }
        if (blocks % 470 == 0L) {
            AppLog.i(TAG, "capture blocks=$blocks peak=$pcmPeak aacProduced=${enc.produced}")
            pcmPeak = 0
        }
        if(DeskLink.relay){
            enc.resetTiming()
            DeskLink.audio(buf,len)
            pushed++
        }else {
            // Measure capture and local mute recovery before silencing the speaker bus.
            enc.encode(speakerGate.output(buf,len),len)
        }
    }

    internal fun registerProjectionCallback(createdProjection: MediaProjection): MediaProjection.Callback {
        val token = projectionLifecycleGuard.registerProjection()
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                handleProjectionCallbackStop(token)
            }
        }
        synchronized(captureLock) {
            projection = createdProjection
            projectionCallback = callback
        }
        createdProjection.registerCallback(callback, main)
        return callback
    }

    internal fun handleProjectionCallbackStop(token: Long) {
        when (val decision = projectionLifecycleGuard.onProjectionCallbackStop(token, running.get())) {
            is MediaProjectionLifecycleGuard.StopCallbackDecision.Ignore -> {
                AppLog.i(
                    TAG,
                    "MEDIA_PROJECTION_ON_STOP_IGNORED reason=${decision.reason} token=$token running=${running.get()}",
                )
            }
            MediaProjectionLifecycleGuard.StopCallbackDecision.HandleExternalRevocation -> {
                event(CastStopDiagnostics.externalRevocationEvent())
                lastFailMessage = AppLocaleManager.localizedContext(this@CastService)
                    .getString(R.string.cast_err_projection_revoked)
                stopCast(CastStopDiagnostics.TRIGGER_MEDIA_PROJECTION_REVOKED)
                stopSelf()
            }
        }
    }

    // A hot scope switch owns only the key helper. Never finish wireless debugging here.
    private fun reconcileKeysLocked() {
        if (activeScopeMode != CaptureScopeMode.GLOBAL_MEDIA) {
            finishKeysLocked()
            return
        }
        if (keySession != null || keyRequestRevision != VolumeKeyServiceControl.manualRevision ||
            !settingsStore.volumeKeysOnDemand || !settingsStore.remoteKeys) return
        runCatching {
            val session = VolumeKeyServiceControl.newSession(applicationContext)
            unwatchKeys = VolumeKeyServiceControl.observe(applicationContext, session)
            keySession = session
            visibleKeySession = java.lang.ref.WeakReference(session)
        }.onFailure { AppLog.w(TAG, "Volume key helper observation unavailable") }
    }

    private fun finishKeysLocked() {
        val keys = keySession
        keySession = null
        if (visibleKeySession?.get() === keys) visibleKeySession = null
        runCatching { unwatchKeys?.invoke() }
        unwatchKeys = null
        if (keys != null && !runCatching { keys.finish() }.getOrDefault(false)) {
            AppLog.w(TAG, "Could not restore volume key helper after cast")
            main.post {
                android.widget.Toast.makeText(applicationContext, R.string.cast_keys_restore_failed,
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun finishOnDemandSettingsLocked() {
        keyRequestRevision = null
        finishKeysLocked()
        if (wireless?.finish() == false) serviceHint = PhoneReturn.SWITCH_RESTORE
        wireless = null
    }

    private fun abortEarlyStart() {
        synchronized(captureLock) { finishOnDemandSettingsLocked() }
        projectionLifecycleGuard.reset()
        running.set(false)
        speakerGate.end()
        lastStats = ""
        activeInitialIps = emptyList()
        clearActiveReceiverIps()
        releaseLocks()
        finishCastNotice()
        QuickSettingsTileCompat.requestListeningState(this)
        stopSelf()
        main.post { targetChangeListener?.invoke() }
    }

    internal fun stopCast(trigger: String = CastStopDiagnostics.SOURCE_UNSPECIFIED, nextOutput: String = "") {
        if (!running.getAndSet(false)) return
        val endedSession = phoneRecovery
        main.post {
            if (phoneRecovery === endedSession && !running.get()) {
                communication?.close()
                communication = null
            }
        }
        main.removeCallbacks(pollScreenButtons)
        main.removeCallbacks(checkOfflineDeadline)
        screenPlayers.reset()
        displayPausedHandle = 0L
        playerRestarted = false
        listenAfter = Long.MAX_VALUE
        speakerGate.end()
        retryRelayGeneration++
        scanGeneration++
        networkStatus=""
        audioStatus=""
        outstandingSince=null
        lan.stop()
        if(DeskLink.relay)DeskLink.send(packet("leave","next" to nextOutput))
        DeskLink.mixSession=""
        DeskLink.relay=false
        DeskLink.suspended=false
        DeskLink.recovering=false
        DeskLink.awaitingResume=false
        cancelTransfer()
        DeskLink.transferAction=null
        DeskLink.castAction=null
        DeskLink.clearAudio()
        val oldRemote=remoteVolume
        remoteVolume=null
        main.post { oldRemote?.release() }
        projectionLifecycleGuard.beginIntentionalStop()
        event(CastStopDiagnostics.stopCleanupEvent(trigger))
        switchingToPackage = null
        routeProbe = null
        hotSwitchFeedback.set("")
        main.post { stopAutoSourceMonitor() }
        synchronized(captureLock) {
            val ended = if (phoneRecovery.ending?.pauseFirst == false) localMute.restoreCurrentOutput() else localMute.restore()
            publishMute(ended)
            if(ended.status==LocalOutputMute.Status.RESTORE_PENDING) {
                main.postDelayed({ MediaMuteReceipt.recoverIfIdle(applicationContext) },350)
            } else if(!ended.streamMuted){
                localMuteStatus = LocalOutputMute.Status.IDLE
                localMuteStatusResId = R.string.cast_mute_status_stopped
                localMuteStatusZh = "本机出声（已停止投送）"
            }
            activeMuteHandling = AudioCaptureBackend.LocalMuteHandling.MANAGED_BY_GLOBAL_STREAM_MUTE
            // Release any in-flight startup window and the session volume-key lease.
            try {
                stopCaptureOnlyLocked()
            } finally {
                finishOnDemandSettingsLocked()
            }
            encoder?.release(); encoder = null
            val proj = projection
            val cb = projectionCallback
            projection = null
            projectionCallback = null
            if (proj != null && cb != null) {
                runCatching { proj.unregisterCallback(cb) }
            }
            runCatching { proj?.stop() }
        }
        val h = handle
        handle = 0L
        val notifyYield=yieldRequested
        yieldRequested=null
        lastStats = ""
        activeInitialIps = emptyList()
        clearActiveReceiverIps()
        if (h != 0L) {
            Thread {
                val finalStats = NativeBridge.stats(h)
                AppLog.i(TAG, "FINAL $finalStats")
                NativeBridge.stop(h)
                if(notifyYield!=null && !running.get())DeskLink.send(packet("yielded","requested" to notifyYield))
            }.start()
        }
        activeGrantSession?.let { sessionPolicy.hasReusableGrant(it) }
        activeGrantSession = null
        captureUid = -1
        releaseLocks()
        finishCastNotice()
        QuickSettingsTileCompat.requestListeningState(this)
        main.post { targetChangeListener?.invoke() }
    }

    override fun onDestroy() {
        retryDirect = null
        val wasRunning = running.get()
        if (wasRunning) {
            event(CastStopDiagnostics.onDestroyActiveEvent())
        } else {
            AppLog.i(TAG, "STOP_TRIGGER trigger=${CastStopDiagnostics.TRIGGER_ON_DESTROY} running=false")
        }
        stopCast(CastStopDiagnostics.TRIGGER_ON_DESTROY)
        finishCastNotice()
        synchronized(captureLock) { finishOnDemandSettingsLocked() }
        stopAutoSourceMonitor()
        switchExecutor.shutdownNow()
        super.onDestroy()
    }

    private var stopScanCounter: (() -> Unit)? = null
    private var renewWakeAt=0L
    private val checkStreamLocks=object:Runnable {
        override fun run() {
            if(!running.get() || castWifiLock!==wifiLock)return
            val now=android.os.SystemClock.elapsedRealtime()
            // Android can retire a lock while switching networks. Recover only
            // during an active session, without toggling Wi-Fi or waking the display.
            runCatching { wifiLock?.let { if(!it.isHeld)it.acquire() } }
            runCatching {
                wakeLock?.let {
                    if(!it.isHeld || now>=renewWakeAt) {
                        it.acquire(6*60*60*1000L)
                        renewWakeAt=now+5*60*60*1000L
                    }
                }
            }
            main.postDelayed(this,30_000L)
        }
    }

    @android.annotation.TargetApi(30)
    private fun observeScanCompletions(wm:WifiManager) {
        // Count system notifications only. Never request a scan, read SSIDs,
        // BSSIDs or location data, or change any user network preference.
        val callback=object:WifiManager.ScanResultsCallback(){
            override fun onScanResultsAvailable() {
                if(stopScanCounter!=null)scanCount++
            }
        }
        wm.registerScanResultsCallback(mainExecutor,callback)
        stopScanCounter={ wm.unregisterScanResultsCallback(callback) }
    }

    private fun acquireLocks() {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val wifiMode=if(android.os.Build.VERSION.SDK_INT>=34)
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        // Lock ownership doesn't imply low latency while the screen is off.
        wifiLock = runCatching {
            wm.createWifiLock(wifiMode,"miplay").apply { setReferenceCounted(false); acquire() }
        }.onFailure { AppLog.w(TAG, "Wi-Fi lock unavailable: "+it.javaClass.simpleName) }.getOrNull()
        castWifiLock=wifiLock
        scanCount=0
        if(android.os.Build.VERSION.SDK_INT>=30 && stopScanCounter==null)
            runCatching { observeScanCompletions(wm) }
        renewWakeAt=android.os.SystemClock.elapsedRealtime()+5*60*60*1000L
        main.removeCallbacks(checkStreamLocks)
        main.postDelayed(checkStreamLocks,30_000L)
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "miplay:cast")
            .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        val pm = getSystemService(PowerManager::class.java)
        val exempt = pm.isIgnoringBatteryOptimizations(packageName)
        AppLog.i(
            TAG,
            "locks acquired; wakeHeld=${wakeLock?.isHeld} wifiHeld=${wifiLock?.isHeld} battery-exempt=$exempt" +
                if (exempt) "" else "（部分品牌后台仍可能冻结，省电豁免≠保活保证）",
        )
    }

    private fun releaseLocks() {
        main.removeCallbacks(checkStreamLocks)
        runCatching { stopScanCounter?.invoke() }
        stopScanCounter=null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        if(castWifiLock===wifiLock)castWifiLock=null
        wifiLock = null
        wakeLock = null
        AppLog.i(TAG, "locks released")
    }

    private fun startForegroundCompat() {
        val type = if (projectionType) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        SessionNotice.shared.startCast(this, type, castNotice())
        QuickSettingsTileCompat.requestListeningState(this)
    }
}
