package com.cozyting.app

import android.Manifest
import android.animation.ObjectAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import com.cozyting.app.diag.AppLog
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.cozyting.app.capture.AndroidLaunchableApps
import com.cozyting.app.capture.AndroidPackageIdentityLookup
import com.cozyting.app.capture.AutoSourceSelectionPolicy
import com.cozyting.app.capture.CaptureEngineCapabilities
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.capture.CaptureTargetResolver
import com.cozyting.app.capture.CaptureTargetResult
import com.cozyting.app.capture.FavoriteAudioSource
import com.cozyting.app.capture.LaunchableApp
import com.cozyting.app.capture.LaunchableAppCatalog
import com.cozyting.app.capture.ManualSourceSwitchPolicy
import com.cozyting.app.capture.PrefsTargetAppStore
import com.cozyting.app.capture.TargetAppSelection
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.WirelessDebugGuideActivity
import com.cozyting.app.cast.ActiveMediaSessionSelector
import com.cozyting.app.cast.CastProtocol
import com.cozyting.app.cast.CastRouteSelection
import com.cozyting.app.cast.SpeakerLabels
import com.cozyting.app.cast.CastRouteSelection.Effect
import com.cozyting.app.cast.CastRouteSelection.Kind
import com.cozyting.app.cast.InlineCast
import com.cozyting.app.cast.SessionNotice
import com.cozyting.app.cast.NowPlayingInfo
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.PcPlayerDock
import com.cozyting.app.link.PcPlayerHeader
import com.cozyting.app.link.PcPlayerPage
import com.cozyting.app.link.DeviceCount
import com.cozyting.app.link.showDeviceMenu
import com.cozyting.app.link.PlayerKeys
import com.cozyting.app.link.PhoneDiscovery
import com.cozyting.app.link.rooms
import com.cozyting.app.link.packet
import com.cozyting.app.link.OutputChoice
import com.cozyting.app.link.RouteControls
import com.cozyting.app.link.addOutputChoices
import com.cozyting.app.cast.NowPlayingTracker
import com.cozyting.app.cast.PrefsDiscoveredDeviceStore
import com.cozyting.app.cast.ProtocolBadge
import com.cozyting.app.compat.AcceptanceAudioDefaults
import com.cozyting.app.compat.BlurCompat
import com.cozyting.app.compat.NotificationPermissionCompat
import com.cozyting.app.compat.QuickSettingsTileCompat
import com.cozyting.app.compat.WindowInsetsApplyCompat
import com.cozyting.app.ui.AppLocaleManager
import com.cozyting.app.ui.HardwareVolumeKeyController
import com.cozyting.app.ui.LatencyModePreset
import com.cozyting.app.ui.LatencyModeSelection
import com.cozyting.app.ui.LatencyModeTone
import com.cozyting.app.ui.LinearDragReorderController
import com.cozyting.app.ui.NowPlayingCardController
import com.cozyting.app.ui.PrefsCastSettingsStore
import com.cozyting.app.ui.ThemeMode
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiIconCache
import com.cozyting.app.ui.UiPalette
import com.cozyting.app.ui.VolumeSafetyGuard
import com.cozyting.app.cast.RoomBalance
import com.cozyting.app.update.AppUpdateManager
import com.cozyting.app.update.UpdateCheckState
import com.cozyting.app.update.UpdateDialogController
import org.json.JSONObject
import java.util.UUID

/**
 * 主界面（对齐跨端设计规范 `design/UI_SPEC.md` 第一版样式 B · 明暗双主题）：
 * 顶栏（状态胶囊 + 刷新 + 明暗快切 + 设置）→ 正在播放卡 → 音源卡 → 输出设备列表。
 * 配置与调试选项统一收纳至独立 [SettingsActivity]，保持主面板克制清晰。
 */
class MainActivity : Activity() {
    companion object {
        /** Reuse the app task without opening a separate panel or changing the live route. */
        internal fun homeIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )

        private const val HOME_ACTION_HEIGHT_DP = 32
        private const val REQ_PERMS = 1
        private const val REQ_PROJECTION = 42
        private const val REQ_APP_PICKER = 43
        private const val REQ_SETTINGS = 45
        private const val AUTO_DISCOVER_COOLDOWN_MS = 30_000L
        private const val ACTION_ALERT_DURATION_MS = 7_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var store: PrefsTargetAppStore
    private lateinit var deviceStore: PrefsDiscoveredDeviceStore
    private lateinit var settingsStore: PrefsCastSettingsStore
    private lateinit var routeState: CastRouteSelection.State
    private lateinit var palette: UiPalette

    private lateinit var bgArt: ImageView
    private lateinit var headerStatusDot: View
    private lateinit var headerStatusLabel: TextView
    private val btOffer by lazy { com.cozyting.app.link.BluetoothOffer(this) }
    private lateinit var inputMessage: TextView
    private lateinit var latencyPill: LinearLayout
    private lateinit var latencyPillIcon: ImageView
    private lateinit var latencyPillLabel: TextView
    private lateinit var latencyPillChevron: ImageView
    private var latencyPopup: PopupWindow? = null
    private var latencyDetailsDialog: Dialog? = null
    private var updateDialog: Dialog? = null
    private var wirelessPromptDialog: Dialog? = null
    private var scopeHelpDialog: Dialog? = null
    private var volumeConfirmDialog: Dialog? = null
    private var sharedUidConsentDialog: Dialog? = null
    private var settingsUpdateBadge: View? = null
    private var updateBanner: LinearLayout? = null
    private var updateBannerText: TextView? = null
    private lateinit var refreshBtn: FrameLayout
    private lateinit var nowPlayingCard: NowPlayingCardController
    private lateinit var volumeBar: UiComponents.VolumeGuardSeekBar
    private lateinit var volumePctView: TextView
    private val volumeKeyController by lazy {
        HardwareVolumeKeyController(
            shouldIntercept = {
                ::routeState.isInitialized &&
                    ::volumeBar.isInitialized &&
                    (!DeskLink.desktopOnly || DeskLink.btLive) &&
                    (DeskLink.btLive || routeState.selectedSpeakerIds.isNotEmpty() || (CastService.running.get() && !stopRequested)) &&
                    volumeConfirmDialog?.isShowing != true
            },
            currentVolume = { masterVolume },
            onPreview = { next ->
                volumeBar.progress = next
                applyMasterVolumeVisual(next)
                previewGroup(next)
            },
            onCommit = { target -> handleMasterVolumeReleased(target) },
        )
    }
    private lateinit var mainTargetIcon: ImageView
    private lateinit var sourceCard: LinearLayout
    private var desktopShortcut: TextView? = null
    private lateinit var scopeButton: TextView
    private lateinit var sourceHeader: LinearLayout
    private lateinit var moreAppPill: View
    private lateinit var mainTargetTitle: TextView
    private lateinit var mainTargetAutoBadge: TextView
    private lateinit var mainTargetSubtitle: TextView
    private lateinit var quickSwitchScroll: HorizontalScrollView
    private lateinit var quickSwitchRow: LinearLayout
    private var quickChipDragController: LinearDragReorderController? = null
    private val quickChipSelectedFlags = mutableMapOf<View, Boolean>()
    private lateinit var deviceCountView: DeviceCount
    private var restoreLastBtn: TextView? = null
    private lateinit var deviceList: LinearLayout
    private lateinit var statusBanner: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusLine: TextView
    private var pcPlayerCard: PcPlayerDock? = null
    private var qsTileTipBanner: LinearLayout? = null
    private var quickTileDialog: Dialog? = null

    private var cachedLaunchableApps: List<LaunchableApp> = emptyList()
    private var favoriteSources: List<FavoriteAudioSource> = emptyList()
    private var currentSelectionAutoDetected: Boolean = false
    private var manualOverrideBlockedPkg: String? = null
    private var pendingAutoResolvePkg: String? = null
    private var pendingStart: Intent? = null
    private var selectedPackage: String = ""
    private var selectedLabel: String = ""
    private var selectedCert: String = ""
    private var lastGrantSession: String? = null
    private var pendingIps: Set<String>? = null
    private var suppressRoute = false
    private var nowPlaying: NowPlayingInfo = NowPlayingInfo.unavailable("加载中…")
    private var latestSessionSnapshots: List<ActiveMediaSessionSelector.SessionSnapshot> = emptyList()
    private var nowPlayingUpdatedAtMs: Long = 0L
    private var nowPlayingTracker: NowPlayingTracker? = null
    private val castTargetChangeCallback: () -> Unit = {
        main.post {
            syncCastStateFromService(forceSyncRoute = false)
            if (CastService.running.get()) refreshTargetFromStore()
            val stats = runCatching { JSONObject(CastService.lastStats) }.getOrNull()
            updateLatencyAndSubtitleIndicators(stats)
            updateHeaderStatusPill()
        }
    }
    private var masterVolume: Int = 30
    private var masterVolumeConfirmedHigh: Boolean = false
    private val speakerVolume = linkedMapOf<String, Int>()
    private var lastSelectedSpeakerIds: List<String> = emptyList()
    private val latencyIndicators = linkedMapOf<String, LatencyIndicatorViews>()
    private val speakerSubtitles = linkedMapOf<String, TextView>()
    private var retryMenu: PopupWindow? = null
    private data class RetryViews(
        val action: View, val advice: TextView, val badge: ImageView, val idleTint: Int,
        val icon: ImageView, val tint: Int, val menuDescription: String,
        var dotColor: Int? = null,
    )
    private val speakerRetries = linkedMapOf<String, RetryViews>()
    private val speakerVolumeViews = linkedMapOf<String, Pair<UiComponents.VolumeGuardSeekBar, TextView>>()
    private var castRequested: Boolean = false
    private var stopRequested: Boolean = false
    private var wasServiceRunning: Boolean = false
    private var discovering: Boolean = false
    private var lastDiscoverCompletedAtMs: Long = 0L
    private var suppressNextResumeAutoDiscover: Boolean = false
    private var draggingSpeakerVolume: Boolean = false
    private var pendingDeviceListRender: Boolean = false
    private var refreshAnim: ObjectAnimator? = null
    private var lastRenderedDark: Boolean = true
    private var appliedLanguageId: String = ""
    private var lastStatusMessage: String = ""
    private var lastStatusKind: StatusBannerKind = StatusBannerKind.HIDDEN

    private enum class StatusBannerKind {
        HIDDEN,
        TRANSIENT_INFO,
        ACTION_ALERT,
        WARNING_ALERT,
    }

    private val hideTransientStatusRunnable = Runnable {
        if (!isFinishing && !isDestroyed &&
            (lastStatusKind == StatusBannerKind.TRANSIENT_INFO || lastStatusKind == StatusBannerKind.ACTION_ALERT)
        ) {
            clearStatusBanner()
        }
    }

    private data class LatencyIndicatorViews(
        val container: LinearLayout,
        val value: TextView,
        val spinner: ProgressBar,
        val unit: TextView,
    )

    private val updateCheckListener: (UpdateCheckState) -> Unit = {
        if (!isFinishing && !isDestroyed) {
            refreshUpdateUi()
        }
    }
    private val autoUpdateCheckRunnable = Runnable {
        if (!isFinishing && !isDestroyed) {
            AppUpdateManager.maybeAutoCheck(this)
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            syncRemoteKeys()
            syncCastStateFromService(forceSyncRoute = false)
            if (::sourceCard.isInitialized && (sourceCard.visibility == View.GONE) != isGlobalMedia()) {
                refreshTargetFromStore()
            }
            refreshHomeRoutes()
            syncLinkedDelay()
            val stats = runCatching { JSONObject(CastService.lastStats) }.getOrNull()
            updateLatencyAndSubtitleIndicators(stats)
            updateHeaderStatusPill()
            refreshUpdateUi()
            if (!nowPlaying.available && isNotificationListenerEnabled()) {
                nowPlayingTracker?.refresh()
                bindNowPlaying()
            }
            tickNowPlayingProgress()
            main.postDelayed(this, 1000)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        AppLog.init(applicationContext)
        appliedLanguageId = AppLocaleManager.readSelectedLanguage(this).id
        nowPlaying = NowPlayingInfo.unavailable(getString(R.string.common_loading))
        store = PrefsTargetAppStore(this)
        deviceStore = PrefsDiscoveredDeviceStore(this)
        settingsStore = PrefsCastSettingsStore(this)
        AppUpdateManager.hydrateDismissedBanner(this)
        val volPolicy = settingsStore.volumeGuardPolicy()
        VolumeSafetyGuard.syncToNative(volPolicy)
        val defaultMaster = AcceptanceAudioDefaults.speakerPremutePercent(BuildConfig.IS_ACCEPTANCE)
        if (BuildConfig.IS_ACCEPTANCE) {
            masterVolume = defaultMaster
        } else {
            masterVolume = VolumeSafetyGuard.clampForColdStartRestore(
                volPolicy,
                settingsStore.loadMasterVolume(defaultMaster),
            )
            speakerVolume.clear()
            settingsStore.loadSpeakerVolumes().forEach { (id, v) ->
                speakerVolume[id] = VolumeSafetyGuard.clampForColdStartRestore(volPolicy, v)
            }
        }
        lastSelectedSpeakerIds = deviceStore.loadLastSelectedSpeakerIds()
        val cachedDevices = deviceStore.loadDevices()
        val initialDevices = CastRouteSelection.prioritizeDevices(
            listOf(CastRouteSelection.Device("this", getString(R.string.main_this_device_name), Kind.THIS_DEVICE, true)) + cachedDevices,
            lastSelectedSpeakerIds,
        )
        routeState = CastRouteSelection.initial(initialDevices)
        syncCastStateFromService(forceSyncRoute = true)
        buildUi()
        refreshTargetFromStore()
        loadLaunchableAppsAsync()
        val need = NotificationPermissionCompat.runtimePermissionsForColdStart()
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), REQ_PERMS)
        CastService.targetChangeListener = castTargetChangeCallback
        nowPlayingTracker = NowPlayingTracker(
            context = this,
            onUpdate = { info ->
                main.post {
                    nowPlaying = info
                    nowPlayingUpdatedAtMs = System.currentTimeMillis()
                    manualOverrideBlockedPkg = AutoSourceSelectionPolicy.nextManualOverrideBlockedPackage(
                        currentBlockedPackage = manualOverrideBlockedPkg,
                        nowPlayingPackage = info.sourcePackage,
                    )
                    bindNowPlaying()
                    maybeAutoSelectFromNowPlaying()
                }
            },
            onSessionsChanged = { sessions ->
                main.post {
                    latestSessionSnapshots = sessions
                    maybeAutoSelectFromNowPlaying()
                }
            },
        ).also { it.start() }
        main.postDelayed(refreshRunnable, 1000)
        AppUpdateManager.addListener(updateCheckListener)
        if (intent?.getBooleanExtra("ui_preview", false) != true) {
            main.postDelayed(autoUpdateCheckRunnable, 1500)
        }
        handleAutomation(intent)
    }

    override fun onDestroy() {
        retryMenu?.dismiss()
        deviceMenu?.dismiss()
        AppUpdateManager.removeListener(updateCheckListener)
        main.removeCallbacks(autoUpdateCheckRunnable)
        main.removeCallbacks(hideTransientStatusRunnable)
        runCatching { latencyPopup?.dismiss() }
        latencyPopup = null
        runCatching { latencyDetailsDialog?.dismiss() }
        latencyDetailsDialog = null
        runCatching { updateDialog?.dismiss() }
        updateDialog = null
        runCatching { wirelessPromptDialog?.dismiss() }
        wirelessPromptDialog = null
        scopeHelpDialog?.dismiss()
        scopeHelpDialog = null
        runCatching { volumeConfirmDialog?.dismiss() }
        volumeConfirmDialog = null
        runCatching { sharedUidConsentDialog?.dismiss() }
        sharedUidConsentDialog = null
        runCatching { quickTileDialog?.dismiss() }
        quickTileDialog = null
        quickChipDragController?.cancel()
        volumeKeyController.cancel()
        main.removeCallbacks(refreshRunnable)
        stopRefreshSpinner()
        if (CastService.targetChangeListener === castTargetChangeCallback) {
            CastService.targetChangeListener = null
        }
        nowPlayingTracker?.stop()
        super.onDestroy()
    }

    private val homeDiscovery by lazy { PhoneDiscovery(this) { DeskLink.open(this, it) } }
    private var homeForeground = false
    private var checkedMutePrompt = false
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus && homeForeground && !checkedMutePrompt && intent?.getBooleanExtra("ui_preview",false)!=true) {
            checkedMutePrompt=true
            com.cozyting.app.cast.MediaMuteReceipt.promptIfUncertain(this)
        }
    }
    private var discoverable = false

    private fun syncDiscovery() {
        val allowed = homeForeground && intent?.getBooleanExtra("ui_preview", false) != true && !DeskLink.paired(this)
        if (allowed == discoverable) return
        discoverable = allowed
        if (allowed) homeDiscovery.start() else homeDiscovery.stop()
    }

    override fun onPause() {
        homeForeground = false
        syncDiscovery()
        DeskLink.volumeObservers.remove(volumeObserver)
        com.cozyting.app.cast.VolumeKeyAccessibilityService.localControlsVisible(false)
        volumeKeyController.cancel()
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (volumeKeyController.onDispatchKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (quickChipDragController?.onDispatchTouchEvent(ev) == true) return true
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAutomation(intent)
    }

    private var desktopVolumeMode = false
    private val volumeObserver: () -> Unit = { syncRemoteKeys(); updatePcPlayerVisibility() }
    private val desktopOutput get() = DeskLink.desktopOnly || (DeskLink.relay && DeskLink.canControl)
    private fun volumeIds(): Set<String> = if(desktopOutput)
        DeskLink.sharedRooms ?: routeState.selectedSpeakerIds else routeState.selectedSpeakerIds

    private fun roomLevels() = volumeIds().associateWith { speakerVolume[it] ?: masterVolume }

    private fun volumePlan(target: Int): RoomBalance.Plan {
        val origin = if (desktopOutput && !DeskLink.waitingVolume) DeskLink.desktopBalance()
            else settingsStore.roomBalance
        return RoomBalance.plan(masterVolume,roomLevels(),target,origin)
    }

    private fun previewGroup(target: Int) {
        volumePlan(target).levels.forEach { (id,level) ->
            speakerVolumeViews[id]?.first?.progress = level
            applySpeakerVolumeVisual(id,level)
        }
    }

    private var seenRemoteRevision = CastService.remoteVolumeRevision
    private lateinit var speakerToggle: android.widget.ImageButton
    private var mutePending: Pair<String,Boolean>? = null
    private var muteUntil = 0L
    private val pcOwnsSpeakers get() = DeskLink.relay || (DeskLink.pcLive && !CastService.running.get())

    private fun updateSpeakerToggle() {
        if (!::speakerToggle.isInitialized) return
        val pc = pcOwnsSpeakers
        val state = DeskLink.state
        val session = if (pc) state.optString("muteSession") else CastService.speakerGate.id
        val muted = if (pc) state.optBoolean("castMuted") else CastService.speakerGate.muted
        val active = session.isNotEmpty() && (if (pc)
            DeskLink.canControl && DeskLink.pcLive && !state.optBoolean("busy")
            else CastService.running.get())
        val pending = mutePending?.takeIf { active && pc && it.first == session && it.second != muted &&
            android.os.SystemClock.elapsedRealtime() < muteUntil }
        mutePending = pending
        val silent = active && (pending?.second ?: muted)
        speakerToggle.apply {
            isEnabled = active && pending == null
            alpha = if (active) 1f else .48f
            if (tag != silent) {
                tag = silent
                if (android.os.Build.VERSION.SDK_INT >= 30) stateDescription = if (silent) getString(R.string.desk_muted) else null
                setImageResource(if (silent) R.drawable.ic_ui_muted else R.drawable.ic_ui_volume)
                setColorFilter(if (silent) palette.statusWarning else palette.accent)
            }
            val label = getString(when {
                !active -> R.string.desk_mute_idle
                silent -> R.string.desk_unmute
                else -> R.string.desk_mute
            })
            if (contentDescription != label) {
                contentDescription = label
                tooltipText = label
            }
        }
    }

    private fun toggleSpeakerMute() {
        val gate = CastService.speakerGate
        if (pcOwnsSpeakers) {
            val state = DeskLink.state
            val id = state.optString("muteSession")
            val next = !state.optBoolean("castMuted")
            if (id.isNotEmpty() && DeskLink.canControl && DeskLink.pcLive &&
                DeskLink.send(packet("castMute", "muteSession" to id, "on" to next))) {
                mutePending = id to next
                muteUntil = android.os.SystemClock.elapsedRealtime() + 1600
            } else android.widget.Toast.makeText(this,R.string.desk_mute_fail,android.widget.Toast.LENGTH_SHORT).show()
        } else if (CastService.running.get() && !DeskLink.relay) {
            gate.set(gate.id,!gate.muted)
            DeskLink.service?.reportMute()
        }
        updateSpeakerToggle()
    }

    private fun syncRemoteKeys() {
        updateSpeakerToggle()
        val revision = CastService.remoteVolumeRevision
        if (!::volumeBar.isInitialized || volumeBar.isPressed || volumeKeyController.previewing ||
            draggingSpeakerVolume || volumeConfirmDialog?.isShowing == true) return
        val pcOnly = DeskLink.desktopOnly
        val localKeys=pcOnly && !DeskLink.btLive
        val modeChanged = desktopVolumeMode != localKeys
        desktopVolumeMode = localKeys
        if (modeChanged) {
            volumeControlStream = if (localKeys) android.media.AudioManager.STREAM_MUSIC
                else android.media.AudioManager.USE_DEFAULT_STREAM_TYPE
        }
        if (pcOnly || (DeskLink.relay && DeskLink.state.optBoolean("receiving"))) {
            if (DeskLink.waitingVolume) return
            val levels = DeskLink.desktopLevels()
            if (modeChanged || masterVolume!=levels.first || levels.second.any { speakerVolume[it.key]!=it.value }) {
                masterVolume=levels.first
                speakerVolume.putAll(levels.second)
                masterVolumeConfirmedHigh=false
                revertMasterVolumeVisuals()
            }
            return
        }
        if (!modeChanged && revision == seenRemoteRevision) return
        seenRemoteRevision = revision
        masterVolume=settingsStore.loadMasterVolume(masterVolume)
        speakerVolume.putAll(settingsStore.loadSpeakerVolumes())
        masterVolumeConfirmedHigh=false
        revertMasterVolumeVisuals()
    }

    override fun onResume() {
        DeskLink.volumeObservers.add(volumeObserver)
        super.onResume()
        if (intent?.getBooleanExtra("ui_preview", false) != true)
            com.cozyting.app.cast.MediaMuteReceipt.recoverIfIdle(this)
        DeskLink.start(this)
        homeForeground = true
        checkedMutePrompt = false
        syncDiscovery()
        com.cozyting.app.cast.VolumeKeyAccessibilityService.localControlsVisible(true)
        if (!::settingsStore.isInitialized) return
        syncRemoteKeys()
        val currentLangId = AppLocaleManager.readSelectedLanguage(this).id
        if (appliedLanguageId.isNotEmpty() && currentLangId != appliedLanguageId) {
            recreate()
            return
        }
        if (store.hasInitializedFavoriteSources()) {
            favoriteSources = store.loadFavoriteSources()
        }
        val wantDark = settingsStore.isDark(this)
        if (wantDark != lastRenderedDark) {
            buildUi()
        }
        refreshTargetFromStore()
        VolumeSafetyGuard.syncToNative(settingsStore.volumeGuardPolicy())
        syncCastStateFromService(forceSyncRoute = true)
        refreshHomeRoutes()
        updateLatencyCapsuleUi()
        refreshUpdateUi()
        refreshQsTileTipUi()
        renderDevices()
        refreshAllVolumeGuardVisuals()
        nowPlayingTracker?.refresh()
        bindNowPlaying()
        maybeAutoSelectFromNowPlaying()
        maybeAutoDiscoverOnResume()
    }

    private fun maybeAutoDiscoverOnResume() {
        if (intent?.getBooleanExtra("ui_preview", false) == true) return
        if (suppressNextResumeAutoDiscover) {
            suppressNextResumeAutoDiscover = false
            return
        }
        if (discovering) return
        val now = System.currentTimeMillis()
        val castableCount = routeState.devices.count { it.isCastSink && it.castable }
        val cooldownElapsed = lastDiscoverCompletedAtMs <= 0L ||
            (now - lastDiscoverCompletedAtMs) >= AUTO_DISCOVER_COOLDOWN_MS
        if (castableCount == 0 || cooldownElapsed) {
            discover(forceRefreshNames = !CastService.running.get() && !(DeskLink.online && DeskLink.state.optBoolean("active")))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        suppressNextResumeAutoDiscover = true
        if (requestCode != REQ_PERMS) return
        permissions.forEachIndexed { i, p ->
            val ok = grantResults.getOrNull(i) == PackageManager.PERMISSION_GRANTED
            if (p == Manifest.permission.RECORD_AUDIO && !ok) {
                showActionAlert(getString(R.string.main_err_record_audio_denied))
            }
        }
    }

    private fun dp(v: Int) = UiComponents.dp(this, v)
    private fun dpf(v: Float) = UiComponents.dpf(this, v)

    private fun refreshUpdateUi() {
        val showBadge = AppUpdateManager.shouldShowUpdateBadge()
        settingsUpdateBadge?.visibility = if (showBadge) View.VISIBLE else View.GONE

        val bannerDecision = AppUpdateManager.activeBannerDecision(CastService.running.get())
        val banner = updateBanner ?: return
        if (bannerDecision == null) {
            banner.visibility = View.GONE
        } else {
            updateBannerText?.text = if (bannerDecision.versionsBehind > 1) {
                getString(R.string.main_update_banner_multi, bannerDecision.latestTag, bannerDecision.versionsBehind)
            } else {
                getString(R.string.main_update_banner, bannerDecision.latestTag)
            }
            banner.visibility = View.VISIBLE
        }
    }

    private fun buildQsTileTipBanner(): LinearLayout {
        val canDirectAdd = QuickSettingsTileCompat.canRequestAddTile()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiComponents.roundedDrawable(
                fillColor = palette.panelBg,
                radiusPx = dpf(16f),
                strokeColor = palette.panelBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(dp(12), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(10)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { triggerQuickTileFromHome() }
        }
        val iconBox = FrameLayout(this).apply {
            background = UiComponents.roundedDrawable(palette.accentSoftBg, dpf(10f))
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(10) }
            addView(
                ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_stat_miplay)
                    setColorFilter(palette.accentBright)
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                },
            )
        }
        bar.addView(iconBox)

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        textCol.addView(
            TextView(this).apply {
                text = getString(R.string.main_qs_tile_tip_title)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        textCol.addView(
            TextView(this).apply {
                text = getString(R.string.main_qs_tile_tip_sub)
                textSize = 11f
                setTextColor(palette.textSecondary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(1), 0, 0)
            },
        )
        bar.addView(textCol)

        bar.addView(
            TextView(this).apply {
                text = getString(
                    if (canDirectAdd) R.string.settings_qs_tile_add_btn else R.string.settings_qs_tile_guide_btn,
                )
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = UiComponents.rippleSurface(
                    fillColor = palette.accent,
                    radiusPx = dpf(999f),
                    rippleColor = Color.argb(56, 255, 255, 255),
                )
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(4) }
                isClickable = true
                isFocusable = true
                setOnClickListener { triggerQuickTileFromHome() }
            },
        )

        bar.addView(
            FrameLayout(this).apply {
                val size = dp(26)
                layoutParams = LinearLayout.LayoutParams(size, size)
                background = UiComponents.rippleSurface(Color.TRANSPARENT, size / 2f, palette.ripple)
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.main_qs_tile_tip_dismiss_cd)
                setOnClickListener {
                    settingsStore.qsTileTipDismissed = true
                    refreshQsTileTipUi()
                }
                addView(
                    ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_ui_close)
                        setColorFilter(palette.textTertiary)
                        layoutParams = FrameLayout.LayoutParams(dp(13), dp(13), Gravity.CENTER)
                    },
                )
            },
        )
        return bar
    }

    private fun refreshQsTileTipUi() {
        val bar = qsTileTipBanner ?: return
        val shouldShow = !settingsStore.qsTileAdded && !settingsStore.qsTileTipDismissed
        bar.visibility = if (shouldShow) View.VISIBLE else View.GONE
    }

    private fun triggerQuickTileFromHome() {
        if (!QuickSettingsTileCompat.canRequestAddTile()) {
            showQuickTileGuideDialog(
                title = getString(R.string.settings_qs_tile_guide_title),
                message = getString(R.string.settings_qs_tile_guide_msg),
            )
            return
        }
        QuickSettingsTileCompat.requestAddTile(
            context = this,
            label = getString(R.string.qs_tile_label),
            executor = { r -> main.post(r) },
        ) { result ->
            if (isFinishing || isDestroyed) return@requestAddTile
            when (result) {
                QuickSettingsTileCompat.ADD_RESULT_ADDED -> {
                    settingsStore.qsTileAdded = true
                    refreshQsTileTipUi()
                    showQuickTileGuideDialog(
                        title = getString(R.string.settings_qs_tile_title),
                        message = getString(R.string.settings_qs_tile_added),
                    )
                }
                QuickSettingsTileCompat.ADD_RESULT_ALREADY_ADDED -> {
                    settingsStore.qsTileAdded = true
                    refreshQsTileTipUi()
                    showQuickTileGuideDialog(
                        title = getString(R.string.settings_qs_tile_title),
                        message = getString(R.string.settings_qs_tile_already_added),
                    )
                }
                else -> showQuickTileGuideDialog(
                    title = getString(R.string.settings_qs_tile_guide_title),
                    message = getString(R.string.settings_qs_tile_guide_msg),
                )
            }
        }
    }

    private fun showQuickTileGuideDialog(title: String, message: String) {
        if (isFinishing || isDestroyed) return
        runCatching { quickTileDialog?.dismiss() }
        quickTileDialog = UiComponents.showStyleBDialog(
            activity = this,
            palette = palette,
            title = title,
            message = message,
            primaryLabel = getString(R.string.settings_qs_tile_guide_ok),
            onPrimary = {},
            onDismissed = { quickTileDialog = null },
        )
    }

    private fun clearStatusBanner() {
        main.removeCallbacks(hideTransientStatusRunnable)
        lastStatusMessage = ""
        lastStatusKind = StatusBannerKind.HIDDEN
        if (::statusBanner.isInitialized) {
            statusBanner.visibility = View.GONE
        }
    }

    private fun showTransientStatus(msg: String, durationMs: Long = 2500L) {
        if (msg.isBlank()) {
            clearStatusBanner()
            return
        }
        main.removeCallbacks(hideTransientStatusRunnable)
        lastStatusMessage = msg
        lastStatusKind = StatusBannerKind.TRANSIENT_INFO
        applyStatusBannerUi()
        main.postDelayed(hideTransientStatusRunnable, durationMs)
    }

    private fun showActionAlert(msg: String, durationMs: Long = ACTION_ALERT_DURATION_MS) {
        if (msg.isBlank()) {
            clearStatusBanner()
            return
        }
        main.removeCallbacks(hideTransientStatusRunnable)
        lastStatusMessage = msg
        lastStatusKind = StatusBannerKind.ACTION_ALERT
        applyStatusBannerUi()
        main.postDelayed(hideTransientStatusRunnable, durationMs)
    }

    private fun showAlertStatus(msg: String) {
        if (msg.isBlank()) {
            clearStatusBanner()
            return
        }
        main.removeCallbacks(hideTransientStatusRunnable)
        lastStatusMessage = msg
        lastStatusKind = StatusBannerKind.WARNING_ALERT
        applyStatusBannerUi()
    }

    private fun applyStatusBannerUi() {
        if (!::statusBanner.isInitialized) return
        if (lastStatusKind == StatusBannerKind.HIDDEN || lastStatusMessage.isBlank()) {
            statusBanner.visibility = View.GONE
            return
        }
        val isWarning = lastStatusKind == StatusBannerKind.WARNING_ALERT ||
            lastStatusKind == StatusBannerKind.ACTION_ALERT
        val fgColor = if (isWarning) palette.statusWarning else palette.accentBright
        val bgColor = if (isWarning) {
            Color.argb(
                if (palette.isDark) 34 else 24,
                Color.red(palette.statusWarning),
                Color.green(palette.statusWarning),
                Color.blue(palette.statusWarning),
            )
        } else {
            palette.accentSoftBg
        }
        val borderColor = Color.argb(
            if (palette.isDark) 72 else 52,
            Color.red(fgColor),
            Color.green(fgColor),
            Color.blue(fgColor),
        )
        statusBanner.background = UiComponents.roundedDrawable(
            fillColor = bgColor,
            radiusPx = dpf(12f),
            strokeColor = borderColor,
            strokeWidthPx = dp(1).coerceAtLeast(1),
        )
        statusDot.background = UiComponents.roundedDrawable(fgColor, dp(7) / 2f)
        statusLine.setTextColor(fgColor)
        statusLine.text = lastStatusMessage
        statusBanner.visibility = View.VISIBLE
    }

    private fun buildUi() {
        runCatching { latencyPopup?.dismiss() }
        latencyPopup = null
        runCatching { latencyDetailsDialog?.dismiss() }
        latencyDetailsDialog = null
        runCatching { updateDialog?.dismiss() }
        updateDialog = null
        runCatching { wirelessPromptDialog?.dismiss() }
        wirelessPromptDialog = null
        scopeHelpDialog?.dismiss()
        scopeHelpDialog = null
        runCatching { volumeConfirmDialog?.dismiss() }
        volumeConfirmDialog = null
        runCatching { sharedUidConsentDialog?.dismiss() }
        sharedUidConsentDialog = null
        runCatching { quickTileDialog?.dismiss() }
        quickTileDialog = null
        val isDark = settingsStore.isDark(this)
        lastRenderedDark = isDark
        palette = UiPalette.forMode(isDark)
        WindowInsetsApplyCompat.applyEdgeToEdge(this, isDark)

        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(palette.bgCanvas)
        }
        bgArt = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageDrawable(UiComponents.ambientBackdropDrawable(palette))
            BlurCompat.applyBackdrop(this, isDark)
        }
        rootFrame.addView(
            bgArt,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        val pad = dp(16)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(10), pad, dp(24))
        }

        // The live route gets the leading space. Keep latency and settings aligned
        // even when a transport change makes the status label longer.
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPadding(dp(2), 0, dp(2), dp(12))
        }
        val statusSlot = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(8) }
        }
        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiComponents.roundedDrawable(
                fillColor = palette.panelBg,
                radiusPx = dpf(999f),
                strokeColor = palette.panelBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            minimumHeight = dp(HOME_ACTION_HEIGHT_DP)
            setPadding(dp(10), dp(3), dp(10), dp(3))
        }
        val dotSize = dp(7)
        headerStatusDot = View(this).apply {
            background = UiComponents.roundedDrawable(palette.textTertiary, dotSize / 2f)
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply { marginEnd = dp(6) }
        }
        headerStatusLabel = TextView(this).apply {
            text = getString(R.string.main_status_this_device)
            textSize = 12f
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.textPrimary)
            maxLines = 1
        }
        statusPill.addView(headerStatusDot)
        statusPill.addView(headerStatusLabel)
        statusSlot.addView(statusPill, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.START or Gravity.CENTER_VERTICAL,
        ))
        topBar.addView(statusSlot)

        // 延迟模式快捷胶囊（紧贴设置按钮左侧，点击弹出极简 4 档热切下拉框）
        latencyPillIcon = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(4) }
        }
        latencyPillLabel = TextView(this).apply {
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
        }
        latencyPillChevron = ImageView(this).apply {
            setImageResource(R.drawable.ic_ui_chevron_down)
            layoutParams = LinearLayout.LayoutParams(dp(11), dp(11)).apply { marginStart = dp(2) }
        }
        latencyPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.latency_switch_desc)
            setPadding(dp(10), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(HOME_ACTION_HEIGHT_DP),
            ).apply {
                marginEnd = dp(8)
            }
            addView(latencyPillIcon)
            addView(latencyPillLabel)
            addView(latencyPillChevron)
            setOnClickListener { showLatencyModeDropdown(it) }
        }
        updateLatencyCapsuleUi()
        topBar.addView(latencyPill)

        val settingsBtn = UiComponents.iconCircleButton(this, palette, R.drawable.ic_ui_settings, getString(R.string.title_settings)) {
            startActivityForResult(Intent(this, SettingsActivity::class.java), REQ_SETTINGS)
        }
        val settingsBadgeSize = dp(8)
        settingsUpdateBadge = View(this).apply {
            background = UiComponents.roundedDrawable(
                fillColor = palette.accentBright,
                radiusPx = settingsBadgeSize / 2f,
                strokeColor = palette.bgCanvas,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            layoutParams = FrameLayout.LayoutParams(settingsBadgeSize, settingsBadgeSize, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(2)
                marginEnd = dp(2)
            }
            visibility = View.GONE
        }
        val settingsWrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(settingsBtn)
            addView(settingsUpdateBadge)
        }
        topBar.addView(settingsWrap)
        content.addView(topBar)
        inputMessage = TextView(this).apply {
            setOnClickListener { btOffer.refresh(true) }
            setTextColor(palette.textPrimary)
            textSize = 13f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = UiComponents.roundedDrawable(palette.panelBg, dp(12).toFloat())
            visibility = View.GONE
        }
        content.addView(inputMessage,LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin=dp(8) })
        content.addView(buildScopeRow())

        // —— 非阻塞版本更新轻提示条（仅非投送态发现新版本时展示，可一键关闭，绝不抢焦点） ——
        updateBannerText = TextView(this).apply {
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.accentBright)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        }
        val bannerIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_ui_update)
            setColorFilter(palette.accentBright)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
        }
        val bannerAction = TextView(this).apply {
            text = getString(R.string.main_update_banner_view)
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.accentBright)
            background = UiComponents.roundedDrawable(
                fillColor = if (palette.isDark) Color.argb(46, 76, 141, 255) else Color.argb(26, 37, 99, 235),
                radiusPx = dpf(999f),
            )
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        val bannerClose = ImageView(this).apply {
            setImageResource(R.drawable.ic_ui_close)
            setColorFilter(palette.textSecondary)
            contentDescription = getString(R.string.main_update_banner_close_desc)
            setPadding(dp(6), dp(6), dp(2), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(4) }
            setOnClickListener {
                AppUpdateManager.activeBannerDecision(CastService.running.get())?.let { d ->
                    AppUpdateManager.dismissBannerForTag(this@MainActivity, d.latestTag)
                }
            }
        }
        updateBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiComponents.rippleSurface(
                fillColor = palette.accentSoftBg,
                radiusPx = dpf(UiPalette.RADIUS_CARD_DP.toFloat()),
                rippleColor = palette.ripple,
                strokeColor = Color.argb(56, Color.red(palette.accentBright), Color.green(palette.accentBright), Color.blue(palette.accentBright)),
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(dp(12), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            addView(bannerIcon)
            addView(updateBannerText)
            addView(bannerAction)
            addView(bannerClose)
            setOnClickListener {
                val d = AppUpdateManager.activeBannerDecision(CastService.running.get()) ?: return@setOnClickListener
                runCatching { updateDialog?.dismiss() }
                updateDialog = UpdateDialogController.show(this@MainActivity, palette, d) {
                    updateDialog = null
                    refreshUpdateUi()
                }
            }
        }
        content.addView(updateBanner)
        refreshUpdateUi()

        // —— 主面板容器 ——
        val mainCard = UiComponents.panelCard(this, palette, padDp = 16)

        // —— 2. 正在播放区 ——
        nowPlayingCard = NowPlayingCardController(
            context = this,
            palette = palette,
            onOpenMusicApp = { openNowPlayingApp() },
            onSkipPrevious = { nowPlayingTracker?.skipPrevious() },
            onPlayPause = {
                if (nowPlayingTracker?.playPause() != true) {
                    openNowPlayingApp()
                }
            },
            onSkipNext = { nowPlayingTracker?.skipNext() },
            onSeekTo = { posMs -> nowPlayingTracker?.seekTo(posMs) },
            onOpenNotifSettings = {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            onArtworkChanged = { art ->
                if (art != null) {
                    bgArt.setImageBitmap(BlurCompat.softBlurForBackdrop(art))
                    BlurCompat.applyBackdrop(bgArt, palette.isDark)
                } else {
                    bgArt.clearColorFilter()
                    bgArt.setImageDrawable(UiComponents.ambientBackdropDrawable(palette))
                }
            },
        )
        mainCard.addView(nowPlayingCard.rootView)

        // —— 总音量条（带实时百分比与安全上限刻度，拖动时增量更新音箱行不整表重建；跨过安全上限时弹窗二次确认） ——
        val volRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The master icons share a 24dp visible height. The mute control
            // already supplies 12dp of vertical touch padding on each side.
            setPadding(0, 0, 0, dp(2))
        }
        speakerToggle = android.widget.ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(48))
            val typed = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
            background = typed.getDrawable(0)
            typed.recycle()
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10),dp(12),dp(10),dp(12))
            setOnClickListener { toggleSpeakerMute() }
        }
        volRow.addView(speakerToggle)
        updateSpeakerToggle()
        val masterPolicy = settingsStore.volumeGuardPolicy()
        val masterWarning = VolumeSafetyGuard.isInHighVolumeZone(masterPolicy, masterVolume)
        volumePctView = TextView(this).apply {
            text = "$masterVolume%"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (masterWarning) volumeWarningColor(onSelectedRow = false) else palette.textSecondary)
            gravity = Gravity.END
            minWidth = dp(34)
        }
        volumeBar = UiComponents.styledVolumeSeekBar(
            context = this,
            activeColor = palette.accent,
            warningColor = volumeWarningColor(onSelectedRow = false),
            trackColor = palette.trackIdle,
            thumbFillColor = Color.WHITE,
            warning = masterWarning,
        ).apply {
            max = 100
            progress = masterVolume
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    applyMasterVolumeVisual(p)
                    if (fromUser) {
                        previewGroup(p)
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    handleMasterVolumeReleased(progress)
                }
            })
        }
        UiComponents.addVolumeSteps(volRow, volumeBar, palette, getString(R.string.link_volume_master), compact = true) {
            handleMasterVolumeReleased(it)
        }
        volRow.addView(volumePctView)
        mainCard.addView(volRow)

        // —— 3. 投送音源卡 ——
        sourceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiComponents.roundedDrawable(
                fillColor = palette.rowIdleBg,
                radiusPx = dpf(UiPalette.RADIUS_CARD_DP.toFloat()),
                strokeColor = palette.rowIdleBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        sourceHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiComponents.rippleSurface(Color.TRANSPARENT, dpf(10f), palette.ripple)
            isClickable = true
            isFocusable = true
            setOnClickListener { openAppPicker() }
        }
        mainTargetIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_ui_music_note)
            setColorFilter(palette.accentBright)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(10) }
        }
        val sourceMeta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        val sourceTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        mainTargetTitle = TextView(this).apply {
            text = getString(R.string.main_source_unselected)
            setTextColor(palette.textPrimary)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        mainTargetAutoBadge = TextView(this).apply {
            text = getString(R.string.main_source_auto_badge)
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.accentBright)
            background = UiComponents.roundedDrawable(palette.accentSoftBg, dpf(999f))
            setPadding(dp(7), dp(2), dp(7), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(6) }
            visibility = View.GONE
        }
        sourceTitleRow.addView(mainTargetTitle)
        sourceTitleRow.addView(mainTargetAutoBadge)
        mainTargetSubtitle = TextView(this).apply {
            text = getString(R.string.main_source_unselected_sub)
            setTextColor(palette.textSecondary)
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        sourceMeta.addView(sourceTitleRow)
        sourceMeta.addView(mainTargetSubtitle)

        moreAppPill = UiComponents.pillBadge(
            context = this,
            bgColor = palette.accentSoftBg,
            textColor = palette.accentBright,
            label = getString(R.string.main_source_manage),
        ).apply {
            setOnClickListener { openAppPicker() }
        }
        sourceHeader.addView(mainTargetIcon)
        sourceHeader.addView(sourceMeta)
        sourceHeader.addView(moreAppPill)
        sourceCard.addView(sourceHeader)

        quickSwitchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(2))
            clipChildren = false
            clipToPadding = false
            visibility = View.GONE
        }
        quickSwitchScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            addView(quickSwitchRow)
        }
        sourceCard.clipChildren = false
        sourceCard.clipToPadding = false
        sourceCard.addView(quickSwitchScroll)
        mainCard.addView(sourceCard)

        quickChipDragController?.cancel()
        quickChipDragController = LinearDragReorderController(
            context = this,
            axis = LinearDragReorderController.Axis.HORIZONTAL,
            containerProvider = { if (::quickSwitchRow.isInitialized) quickSwitchRow else null },
            scrollViewProvider = { if (::quickSwitchScroll.isInitialized) quickSwitchScroll else null },
            itemKeyProvider = { it.tag as? String },
            isEnabled = { store.hasInitializedFavoriteSources() && favoriteSources.size >= 2 },
            dispatchSyntheticCancel = { super.dispatchTouchEvent(it) },
            onDragVisualStateChanged = { chip, dragging ->
                applyQuickChipBackground(chip, isCurrent = quickChipSelectedFlags[chip] == true, dragging = dragging)
            },
            onItemMoved = { fromPkg, toPkg ->
                favoriteSources = LaunchableAppCatalog.reorderFavoriteSources(favoriteSources, fromPkg, toPkg)
            },
            onDragFinished = { changed ->
                if (changed) {
                    store.saveFavoriteSources(favoriteSources)
                }
            },
        )

        // —— 4. 输出设备区 ——
        val devHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPadding(dp(2), 0, dp(2), dp(8))
        }
        deviceCountView = DeviceCount(this, palette)
        restoreLastBtn = TextView(this).apply {
            text = getString(R.string.main_restore_last_speakers)
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.accentBright)
            background = UiComponents.rippleSurface(
                fillColor = palette.accentSoftBg,
                radiusPx = dpf(999f),
                rippleColor = palette.ripple,
            )
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(8) }
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { restoreLastUsedSpeakers() }
        }
        val refreshSize = dp(28)
        refreshBtn = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(refreshSize, refreshSize).apply {
                marginStart = dp(8)
            }
            background = UiComponents.rippleSurface(
                fillColor = palette.controlSurface,
                radiusPx = refreshSize / 2f,
                rippleColor = palette.ripple,
                strokeColor = palette.panelBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.main_refresh_devices_desc)
            setOnClickListener {
                if(DeskLink.canControl) DeskLink.send(packet("discover"))
                discover(forceRefreshNames = true)
            }
            addView(
                ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_ui_refresh)
                    setColorFilter(palette.textSecondary)
                    layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                },
            )
        }
        devHeader.addView(deviceCountView, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginEnd = dp(4)
        })
        allocationMenu = TextView(this).apply {
            setText(R.string.assign_menu)
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setSingleLine()
            contentDescription = getString(R.string.assign_menu)
            gravity = Gravity.CENTER
            includeFontPadding = false
            val ink = palette.forSpeakerRows().selectedPillText
            setTextColor(ink)
            val down = getDrawable(R.drawable.ic_ui_chevron_down)?.mutate()?.apply {
                setTint(ink)
                setBounds(0, 0, dp(12), dp(12))
            }
            setCompoundDrawablesRelative(null, null, down, null)
            compoundDrawablePadding = dp(3)
            background = android.graphics.drawable.InsetDrawable(
                UiComponents.rippleSurface(palette.accentSoftBg,
                    dpf(UiPalette.RADIUS_DEVICE_CONTROL_DP), palette.ripple),
                0, dp(5), 0, dp(5))
            setPadding(dp(10), 0, dp(8), 0)
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { anchor ->
                if (DeskLink.btLive) {
                    android.widget.Toast.makeText(this@MainActivity,R.string.map_bluetooth,android.widget.Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                deviceMenu?.dismiss()
                deviceMenu = showDeviceMenu(anchor, palette) { choice ->
                    if (DeskLink.btLive || DeskLink.service?.selection?.preset(choice) != true)
                        android.widget.Toast.makeText(this@MainActivity,R.string.map_wait,android.widget.Toast.LENGTH_SHORT).show()
                }.also { it.setOnDismissListener { deviceMenu = null } }
            }
        }
        devHeader.addView(allocationMenu,LinearLayout.LayoutParams(-2,dp(38)))
        devHeader.addView(restoreLastBtn)
        devHeader.addView(refreshBtn)
        mainCard.addView(devHeader)
        homeRoutes = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        mainCard.addView(homeRoutes, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        displayedRoutes = null
        refreshHomeRoutes()

        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mainCard.addView(deviceList)

        val statusDotSize = dp(7)
        statusDot = View(this).apply {
            background = UiComponents.roundedDrawable(palette.accentBright, statusDotSize / 2f)
            layoutParams = LinearLayout.LayoutParams(statusDotSize, statusDotSize).apply {
                marginEnd = dp(8)
            }
        }
        statusLine = TextView(this).apply {
            setTextColor(palette.accentBright)
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            text = lastStatusMessage
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.status_banner_dismiss_cd)
            setOnClickListener { clearStatusBanner() }
            addView(statusDot)
            addView(statusLine)
        }
        mainCard.addView(statusBanner)
        applyStatusBannerUi()

        content.addView(mainCard)
        val player = buildPcPlayer()
        pcPlayerCard = player
        updatePcPlayerVisibility()

        val qsTip = buildQsTileTipBanner()
        qsTileTipBanner = qsTip
        content.addView(qsTip)
        refreshQsTileTipUi()

        // Keep the transport in its own space rather than drawing over the last output.
        val scroll = ScrollView(this).apply { addView(content) }
        val page = if (resources.configuration.screenHeightDp < 280) {
            // Very short split windows keep the controls inside the list, with no fixed edge.
            content.addView(player, content.indexOfChild(mainCard) + 1,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            }
        } else {
            PcPlayerPage(this, scroll, player, palette)
        }
        WindowInsetsApplyCompat.applySystemBarsPadding(page)
        rootFrame.addView(page, FrameLayout.LayoutParams(-1, -1))
        setContentView(rootFrame)

        if (discovering) startRefreshSpinner()
        refreshTargetFromStore()
        renderDevices()
        bindNowPlaying()
        updateHeaderStatusPill()
    }

    private fun startRefreshSpinner() {
        stopRefreshSpinner()
        val icon = refreshBtn.getChildAt(0) ?: return
        refreshAnim = ObjectAnimator.ofFloat(icon, View.ROTATION, 0f, 360f).apply {
            duration = 850
            repeatCount = ObjectAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopRefreshSpinner() {
        refreshAnim?.cancel()
        refreshAnim = null
        if (::refreshBtn.isInitialized) refreshBtn.getChildAt(0)?.rotation = 0f
    }

    private fun updateHeaderStatusPill() {
        if (!::headerStatusLabel.isInitialized) return
        val running = CastService.running.get() && !stopRequested
        val selectedCount = routeState.selectedSpeakerIds.size
        val pcOnly=DeskLink.desktopOnly
        val total=if(running) maxOf(selectedCount,CastService.activeReceiverIps().size) else selectedCount
        val data=if(pcOnly) DeskLink.desktopStats() else CastService.lastStats
        val rs=runCatching { JSONObject(data).optJSONArray("receivers") }.getOrNull()
        val activeCount=(0 until (rs?.length()?:0)).count { rs?.optJSONObject(it)?.optString("phase")=="streaming" }
        val status=if(pcOnly) DeskLink.state.optString("networkStatus") else CastService.networkStatus
        val waiting=CastService.routeLabel(this,status)
        val input = when {
            waiting != null || activeCount == 0 -> ""
            pcOnly -> DeskLink.state.optString("pcInput")
            running -> CastService.audioStatus
            else -> ""
        }
        val inputLabel = CastService.audioLabel(this,input)
        val detail = when (input) {
            "limited" -> R.string.input_limited_detail
            "quiet" -> R.string.input_quiet_detail
            "stalled" -> R.string.input_stalled_detail
            else -> 0
        }
        if (::inputMessage.isInitialized) {
            inputMessage.visibility = if (detail == 0) View.GONE else View.VISIBLE
            inputMessage.isClickable = input=="limited"
            val text = when {
                input=="limited" -> getString(R.string.bt_offer_short,CastService.limitedApp.ifBlank {getString(R.string.bt_player)})
                detail!=0 -> getString(detail)
                else -> ""
            }
            if (inputMessage.text != text) inputMessage.text=text
            btOffer.refresh()
        }
        val failed = CastService.lastFailMessage.isNotBlank() && !running && !castRequested
        val (dotColor, label) = when {
            failed -> palette.statusError to getString(R.string.main_status_failed)
            (running || pcOnly) && activeCount in 1 until total ->
                palette.statusWarning to getString(R.string.net_count,activeCount,total)
            (running || pcOnly) && waiting!=null -> palette.statusWarning to waiting
            inputLabel != null -> (if (detail != 0) palette.statusWarning else palette.textTertiary) to inputLabel
            (running || pcOnly) && activeCount > 0 -> palette.statusSuccess to getString(R.string.main_status_casting_count, activeCount)
            pcOnly -> palette.statusWarning to getString(R.string.main_status_connecting)
            running -> palette.statusWarning to getString(R.string.main_status_connecting)
            castRequested && selectedCount > 0 -> palette.statusWarning to getString(R.string.main_status_connecting)
            settingsStore.sourceMode == "silent" -> palette.textTertiary to getString(R.string.main_status_silent_mode)
            else -> palette.textTertiary to getString(R.string.main_status_this_device)
        }
        val bluetooth=DeskLink.btLive
        val confirming=DeskLink.bt?.transitioning==true || bluetooth && DeskLink.bt?.path!="active"
        val normal=waiting==null && !failed && activeCount>0 && !confirming && activeCount>=total &&
            input !in setOf("quiet","limited","muted","stalled")
        val led=when {
            confirming -> getString(R.string.bt_switching)
            normal -> getString(if(bluetooth)R.string.bt_count_blue else R.string.bt_count_wifi,activeCount)
            else -> label
        }
        val color=when{
            confirming -> palette.statusWarning
            !normal -> dotColor
            bluetooth -> palette.accentBright
            else -> palette.statusSuccess
        }
        headerStatusDot.background=UiComponents.roundedDrawable(color,dp(7)/2f)
        if(headerStatusLabel.text!=led)headerStatusLabel.text=led
        headerStatusLabel.contentDescription=if(normal && inputLabel!=null)"$led · $label" else led
        updateRestoreLastButton()
    }

    private fun latencyWarningSoftColor(): Int = Color.argb(
        if (palette.isDark) 42 else 30,
        Color.red(palette.statusWarning),
        Color.green(palette.statusWarning),
        Color.blue(palette.statusWarning),
    )

    private fun activeLatencyMs(): Int {
        if (!desktopOutput || !DeskLink.pcLive) return settingsStore.delayMs
        val state = DeskLink.state
        return if (state.optBoolean("standard")) 0 else state.optInt("delay", settingsStore.delayMs)
    }

    private val trimLabels = linkedMapOf<String,TextView>()
    private fun selectedTrim(id:String):Int {
        if (desktopOutput) DeskLink.state.rooms().firstOrNull { it.optString("id")==id }?.let {
            return it.optInt("trim")
        }
        return DeskLink.roomTrim(this,id)
    }

    private fun updateTrimLabels() {
        trimLabels.forEach { (id,button) ->
            val label=getString(R.string.link_trim_short,selectedTrim(id))
            if(button.text!=label)button.text=label
        }
    }

    private fun showRoomTrim(d:CastRouteSelection.Device) {
        val remote=desktopOutput
        val group=if(remote)DeskLink.state.optInt("delay",400).coerceIn(50,3000)
            else settingsStore.delayMs.takeIf { it in 50..3000 } ?: CastService.autoDelayMs(this)
        val low=50-group
        val high=5000-group
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(24),dp(8),dp(24),dp(4))
        }
        val input=android.widget.EditText(this).apply {
            inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            gravity=Gravity.CENTER
            setText(selectedTrim(d.id).coerceIn(low,high).toString())
            selectAll()
            contentDescription=getString(R.string.link_trim_input)
        }
        body.addView(input)
        val steps=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        listOf(-10,0,10).forEach { offset ->
            val name=when(offset){ -10 -> "−10"; 0 -> getString(R.string.link_trim_reset); else -> "+10" }
            val key=UiComponents.tonalButton(this,palette,name,false){
                val next=if(offset==0)0 else (input.text.toString().toIntOrNull()?:0).coerceIn(low,high)+offset
                input.setText(next.coerceIn(low,high).toString())
                input.selectAll()
            }
            steps.addView(key,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),dp(4),dp(2),dp(4))})
        }
        body.addView(steps)
        val dialog=android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.link_room_trim,speakerLabel(d)))
            .setMessage(getString(R.string.link_trim_hint,group,low,high))
            .setView(body).setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(android.R.string.ok,null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ms=input.text.toString().toIntOrNull()
                if(ms==null || ms !in low..high){
                    input.error=getString(R.string.link_trim_range,low,high)
                    return@setOnClickListener
                }
                if(remote!=desktopOutput || d.id !in volumeIds()){
                    dialog.dismiss()
                    showActionAlert(getString(R.string.route_failed))
                    return@setOnClickListener
                }
                if(remote){
                    if(!DeskLink.roomTrimCommand(d.id,ms)){
                        showActionAlert(getString(R.string.route_failed))
                        dialog.dismiss()
                        return@setOnClickListener
                    }
                } else {
                    DeskLink.setTrim(this,d.id,ms)
                    if(CastService.running.get() && CastService.handle!=0L && d.id in CastService.activeReceiverIps())
                        NativeBridge.adjustRoom(CastService.handle,d.id,ms)
                }
                trimLabels[d.id]?.text=getString(R.string.link_trim_short,ms)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private var lastLinkedDelay = -1
    private fun syncLinkedDelay() {
        updateTrimLabels()
        val delay = activeLatencyMs()
        if (delay != lastLinkedDelay) {
            lastLinkedDelay = delay
            updateLatencyCapsuleUi()
        }
    }

    private fun latencyPopupSolidBg(): Int =
        if (palette.isDark) Color.parseColor("#181F2B") else Color.WHITE

    private fun updateLatencyCapsuleUi() {
        if (!::latencyPill.isInitialized) return
        val sel = LatencyModePreset.resolve(activeLatencyMs())
        val (fill, stroke, fg) = when (sel.tone) {
            LatencyModeTone.NEUTRAL -> Triple(palette.panelBg, palette.panelBorder, palette.textPrimary)
            LatencyModeTone.ACCENT -> Triple(palette.accentSoftBg, palette.accentBright, palette.accentBright)
            LatencyModeTone.WARNING -> Triple(latencyWarningSoftColor(), palette.statusWarning, palette.statusWarning)
        }
        latencyPill.background = UiComponents.rippleSurface(
            fillColor = fill,
            radiusPx = dpf(999f),
            rippleColor = palette.ripple,
            strokeColor = stroke,
            strokeWidthPx = dp(1).coerceAtLeast(1),
        )
        latencyPillIcon.setImageResource(sel.iconRes)
        latencyPillIcon.setColorFilter(fg)
        latencyPillLabel.text = sel.capsuleLabel(this)
        latencyPillLabel.setTextColor(fg)
        latencyPillChevron.setColorFilter(fg)
    }

    private fun showLatencyModeDropdown(anchor: View) {
        if (latencyPopup?.isShowing == true) {
            latencyPopup?.dismiss()
            return
        }
        val sel = LatencyModePreset.resolve(activeLatencyMs())
        val popupWidth = dp(200)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiComponents.roundedDrawable(
                fillColor = latencyPopupSolidBg(),
                radiusPx = dpf(16f),
                strokeColor = palette.panelBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(dp(6), dp(6), dp(6), dp(6))
            elevation = dpf(12f)
        }

        fun buildMenuRow(
            iconRes: Int,
            title: String,
            trailing: String,
            active: Boolean,
            tone: LatencyModeTone,
            onClick: (() -> Unit)?,
        ): LinearLayout {
            val accentCol = when (tone) {
                LatencyModeTone.WARNING -> palette.statusWarning
                LatencyModeTone.NEUTRAL -> palette.textPrimary
                LatencyModeTone.ACCENT -> palette.accentBright
            }
            val rowFill = when {
                !active -> Color.TRANSPARENT
                tone == LatencyModeTone.WARNING -> latencyWarningSoftColor()
                else -> palette.accentSoftBg
            }
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(10), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(38),
                )
                background = UiComponents.rippleSurface(
                    fillColor = rowFill,
                    radiusPx = dpf(11f),
                    rippleColor = palette.ripple,
                )
                isClickable = onClick != null
                isFocusable = onClick != null
                if (onClick != null) setOnClickListener { onClick() }

                addView(
                    ImageView(this@MainActivity).apply {
                        setImageResource(iconRes)
                        setColorFilter(
                            when {
                                active -> accentCol
                                tone == LatencyModeTone.WARNING -> palette.statusWarning
                                else -> palette.textSecondary
                            },
                        )
                        layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                            marginEnd = dp(8)
                        }
                    },
                )
                addView(
                    TextView(this@MainActivity).apply {
                        text = title
                        textSize = 13f
                        setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                        setTextColor(if (active) accentCol else palette.textPrimary)
                        maxLines = 1
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                addView(
                    TextView(this@MainActivity).apply {
                        text = trailing
                        textSize = 11.5f
                        setTextColor(palette.textSecondary)
                        maxLines = 1
                        setPadding(dp(6), 0, dp(6), 0)
                    },
                )
                addView(
                    ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_ui_check)
                        setColorFilter(accentCol)
                        visibility = if (active) View.VISIBLE else View.INVISIBLE
                        layoutParams = LinearLayout.LayoutParams(dp(14), dp(14))
                    },
                )
            }
        }

        LatencyModePreset.entries.forEach { preset ->
            val active = sel is LatencyModeSelection.Preset && sel.preset == preset
            panel.addView(
                buildMenuRow(
                    iconRes = preset.iconRes,
                    title = preset.name(this),
                    trailing = preset.shortMs(this),
                    active = active,
                    tone = preset.tone,
                ) {
                    latencyPopup?.dismiss()
                    applyLatencyPreset(preset)
                },
            )
        }

        // 仅当用户在设置页填写了非预设毫秒数时动态展示「自定义」行，不伪装成任何预设
        if (sel is LatencyModeSelection.Custom) {
            panel.addView(
                View(this).apply {
                    setBackgroundColor(palette.panelBorder)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                        marginStart = dp(6)
                        marginEnd = dp(6)
                    }
                },
            )
            panel.addView(
                buildMenuRow(
                    iconRes = sel.iconRes,
                    title = getString(R.string.latency_custom),
                    trailing = "${sel.delayMs}ms",
                    active = true,
                    tone = sel.tone,
                    onClick = null,
                ),
            )
        }

        // 底部分割线 + 按需查看「档位说明」入口
        panel.addView(
            View(this).apply {
                setBackgroundColor(palette.panelBorder)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                    topMargin = dp(5)
                    bottomMargin = dp(5)
                    marginStart = dp(6)
                    marginEnd = dp(6)
                }
            },
        )
        panel.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(34),
                )
                background = UiComponents.rippleSurface(
                    fillColor = Color.TRANSPARENT,
                    radiusPx = dpf(10f),
                    rippleColor = palette.ripple,
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    latencyPopup?.dismiss()
                    showLatencyDetailsDialog()
                }
                addView(
                    ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_ui_info)
                        setColorFilter(palette.textSecondary)
                        layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(8) }
                    },
                )
                addView(
                    TextView(this@MainActivity).apply {
                        text = getString(R.string.latency_tiers_info)
                        textSize = 12f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(palette.textSecondary)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                addView(
                    ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_ui_chevron_right)
                        setColorFilter(palette.textTertiary)
                        layoutParams = LinearLayout.LayoutParams(dp(13), dp(13))
                    },
                )
            },
        )

        val popup = PopupWindow(panel, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dpf(12f)
            setOnDismissListener {
                if (::latencyPillChevron.isInitialized) latencyPillChevron.rotation = 0f
            }
        }
        latencyPopup = popup
        latencyPillChevron.rotation = 180f
        popup.showAsDropDown(anchor, anchor.width - popupWidth, dp(6))
    }

    private fun applyLatencyPreset(preset: LatencyModePreset) {
        if (!desktopOutput) settingsStore.delayMs = preset.delayMs
        updateLatencyCapsuleUi()
        val effectiveMs = if (preset.delayMs > 0) preset.delayMs else CastService.autoDelayMs(this)
        if (desktopOutput) {
            if (DeskLink.canControl && DeskLink.send(packet("delay", "v" to effectiveMs,
                    "standard" to (preset == LatencyModePreset.STANDARD)))) {
                showTransientStatus(getString(R.string.latency_switched_live, preset.name(this), preset.shortMs(this)))
            } else showActionAlert(getString(R.string.route_failed))
            return
        }
        val pName = preset.name(this)
        val pShort = preset.shortMs(this)
        if (CastService.running.get()) {
            startService(
                Intent(this, CastService::class.java)
                    .setAction(CastService.ACTION_SET_DELAY)
                    .putExtra(CastService.EXTRA_DELAY, effectiveMs),
            )
            val msg = if (preset == LatencyModePreset.ULTRA && routeState.selectedSpeakerIds.size >= 2) {
                getString(R.string.latency_switched_live_ultra_multi, pName, pShort)
            } else {
                getString(R.string.latency_switched_live, pName, pShort)
            }
            showTransientStatus(msg)
        } else {
            showTransientStatus(getString(R.string.latency_switched_saved, pName, pShort))
        }
    }

    private fun showLatencyDetailsDialog() {
        runCatching { latencyDetailsDialog?.dismiss() }
        val sel = LatencyModePreset.resolve(activeLatencyMs())
        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiComponents.roundedDrawable(
                fillColor = latencyPopupSolidBg(),
                radiusPx = dpf(22f),
                strokeColor = palette.panelBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        // 标题行
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            TextView(this).apply {
                text = getString(R.string.latency_details_title)
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        header.addView(
            FrameLayout(this).apply {
                val sz = dp(30)
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                background = UiComponents.rippleSurface(palette.controlSurface, sz / 2f, palette.ripple)
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.common_close)
                setOnClickListener { dialog.dismiss() }
                addView(
                    ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_ui_close)
                        setColorFilter(palette.textSecondary)
                        layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                    },
                )
            },
        )
        card.addView(header)
        card.addView(
            TextView(this).apply {
                text = getString(R.string.latency_details_subtitle)
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setLineSpacing(dpf(2f), 1f)
                setPadding(0, dp(6), 0, dp(10))
            },
        )

        LatencyModePreset.entries.forEach { preset ->
            val active = sel is LatencyModeSelection.Preset && sel.preset == preset
            val iconCol = when (preset.tone) {
                LatencyModeTone.WARNING -> palette.statusWarning
                LatencyModeTone.NEUTRAL -> palette.textPrimary
                LatencyModeTone.ACCENT -> palette.accentBright
            }
            val itemFill = when {
                !active -> palette.controlSurface
                preset.tone == LatencyModeTone.WARNING -> latencyWarningSoftColor()
                else -> palette.accentSoftBg
            }
            val itemBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiComponents.roundedDrawable(itemFill, dpf(14f))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) }
            }
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(
                ImageView(this).apply {
                    setImageResource(preset.iconRes)
                    setColorFilter(iconCol)
                    layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) }
                },
            )
            titleRow.addView(
                TextView(this).apply {
                    val pName = preset.name(this@MainActivity)
                    text = if (active) getString(R.string.latency_preset_current, pName) else pName
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            titleRow.addView(
                TextView(this).apply {
                    text = preset.fullMs(this@MainActivity)
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(iconCol)
                },
            )
            itemBox.addView(titleRow)
            itemBox.addView(
                TextView(this).apply {
                    text = preset.detail(this@MainActivity)
                    textSize = 11.5f
                    setTextColor(palette.textSecondary)
                    setLineSpacing(dpf(1.5f), 1f)
                    setPadding(dp(23), dp(4), 0, 0)
                },
            )
            itemBox.addView(
                TextView(this).apply {
                    text = getString(R.string.latency_runway_prefix, preset.runwaySummary(this@MainActivity))
                    textSize = 10.5f
                    setTextColor(palette.textTertiary)
                    setPadding(dp(23), dp(2), 0, 0)
                },
            )
            card.addView(itemBox)
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        btnRow.addView(
            UiComponents.tonalButton(this, palette, getString(R.string.latency_go_custom)) {
                dialog.dismiss()
                startActivityForResult(Intent(this, SettingsActivity::class.java), REQ_SETTINGS)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            },
        )
        btnRow.addView(
            UiComponents.tonalButton(this, palette, getString(R.string.common_got_it), primary = true) {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        card.addView(btnRow)

        val scroll = ScrollView(this).apply {
            addView(card)
        }
        dialog.setContentView(scroll)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(dp(380)),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        latencyDetailsDialog = dialog
        dialog.show()
    }

    internal fun openLatencyDetailsDialogForTest(): Dialog {
        showLatencyDetailsDialog()
        return requireNotNull(latencyDetailsDialog)
    }

    private fun isNotificationListenerEnabled(): Boolean {
        if (intent?.getBooleanExtra("ui_preview", false) == true) {
            val r = nowPlaying.placeholderReasonZh
            val missingAccess = r.contains("通知使用权") ||
                r.contains("Notification Access", ignoreCase = true) ||
                r.contains("通知へのアクセス")
            return nowPlaying.available || !missingAccess
        }
        val flat = runCatching {
            Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        }.getOrNull().orEmpty()
        val cn = ComponentName(this, NowPlayingNotificationListener::class.java).flattenToString()
        val shortCn = ComponentName(this, NowPlayingNotificationListener::class.java).flattenToShortString()
        return flat.split(':').any { it.equals(cn, ignoreCase = true) || it.equals(shortCn, ignoreCase = true) }
    }

    private fun bindNowPlaying() {
        if (!::nowPlayingCard.isInitialized) return
        nowPlayingCard.bind(
            info = nowPlaying,
            infoUpdatedAtMs = nowPlayingUpdatedAtMs,
            notifAccessGranted = isNotificationListenerEnabled(),
            selectedPackage = selectedPackage,
            selectedLabel = selectedLabel,
            globalMedia = CaptureScopeUi.current(settingsStore) == CaptureScopeMode.GLOBAL_MEDIA,
        )
    }

    private fun openNowPlayingApp() {
        val pkg = nowPlaying.sourcePackage?.takeIf { it.isNotBlank() }
            ?: selectedPackage.takeIf { it.isNotBlank() && CaptureScopeUi.current(settingsStore) == CaptureScopeMode.SINGLE_APP }
            ?: return
        val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(launch) }
    }

    private fun tickNowPlayingProgress() {
        if (!::nowPlayingCard.isInitialized) return
        nowPlayingCard.tickProgress()
    }

    private var displayedRoomIds: Set<String>? = null
    private var shownAssignment:com.cozyting.app.link.SpeakerAssignment?=null
    private var allocationMenu:TextView?=null
    private var deviceMenu: android.widget.PopupWindow? = null
    private var shownSources=0
    private fun liveSources():Int =
        (if (DeskLink.btLive || DeskLink.relay || CastService.running.get()) 1 else 0) or
        (if (DeskLink.pcLive) 2 else 0)

    private var displayedRoomCasting = false
    private var displayedLabels: Map<String, String> = emptyMap()

    private fun currentSpeakerLabels(): Map<String, String> = SpeakerLabels.labels(
        routeState.devices,
        if (DeskLink.online && DeskLink.canControl && (!CastService.running.get() || DeskLink.relay))
            DeskLink.state.rooms() else emptyList(),
    )

    private fun speakerLabel(d: CastRouteSelection.Device) =
        displayedLabels[d.id]?.takeIf { it.isNotBlank() } ?: SpeakerLabels.display(d.roomName, d.name)

    private fun renderDevices() {
        if (!::deviceList.isInitialized) return
        pendingDeviceListRender = false
        deviceList.removeAllViews()
        latencyIndicators.clear()
        trimLabels.clear()
        speakerSubtitles.clear()
        retryMenu?.dismiss()
        speakerRetries.clear()
        speakerVolumeViews.clear()
        suppressRoute = true
        displayedRoomIds = DeskLink.sharedRooms
        shownAssignment = DeskLink.assignment
        if (shownAssignment == null) deviceMenu?.dismiss()
        allocationMenu?.visibility=if(shownAssignment!=null)View.VISIBLE else View.GONE
        shownSources = liveSources()
        displayedLabels = currentSpeakerLabels()
        displayedRoomCasting = CastService.running.get() || DeskLink.desktopOnly
        val visible = CastRouteSelection.filterVisibleDevices(
            routeState.devices,
            settingsStore.showAllDiscovered,
        )
        val castableSinks = visible.count { it.isCastSink && it.castable }
        deviceCountView.display(castableSinks)
        val sinks = visible.filterNot { it.kind == Kind.THIS_DEVICE }
        sinks.forEachIndexed { idx, d ->
            deviceList.addView(deviceRow(d, isLast = idx == sinks.lastIndex))
        }
        suppressRoute = false
        val stats = runCatching { JSONObject(CastService.lastStats) }.getOrNull()
        updateLatencyAndSubtitleIndicators(stats)
        updateHeaderStatusPill()
        updateRestoreLastButton()
    }

    private fun updateRestoreLastButton() {
        val btn = restoreLastBtn ?: return
        if (DeskLink.sharedRooms != null) { btn.visibility = View.GONE; return }
        val isCasting = (CastService.running.get() && !stopRequested) ||
            castRequested ||
            routeState.selectedSpeakerIds.isNotEmpty()
        if (isCasting) {
            btn.visibility = View.GONE
            return
        }
        val restorable = CastRouteSelection.resolveRestorableSpeakerIds(routeState.devices, lastSelectedSpeakerIds)
        if (restorable.isEmpty()) {
            btn.visibility = View.GONE
            return
        }
        btn.text = if (restorable.size > 1) {
            getString(R.string.main_restore_last_speakers_multi, restorable.size)
        } else {
            getString(R.string.main_restore_last_speakers)
        }
        btn.visibility = View.VISIBLE
    }

    private fun rememberSelectedSpeakers(selectedIds: Set<String>) {
        if (selectedIds.isEmpty()) return
        val ordered = buildList {
            lastSelectedSpeakerIds.forEach { id ->
                if (id in selectedIds && id !in this) add(id)
            }
            routeState.devices.forEach { d ->
                if (d.id in selectedIds && d.id !in this) add(d.id)
            }
            selectedIds.forEach { id ->
                if (id !in this) add(id)
            }
        }
        if (ordered != lastSelectedSpeakerIds) {
            lastSelectedSpeakerIds = ordered
            deviceStore.saveLastSelectedSpeakerIds(ordered)
        }
    }

    private fun restoreLastUsedSpeakers() {
        val restorable = CastRouteSelection.resolveRestorableSpeakerIds(routeState.devices, lastSelectedSpeakerIds)
        if (restorable.isEmpty()) {
            updateRestoreLastButton()
            return
        }
        var next = routeState
        restorable.forEach { id ->
            next = CastRouteSelection.setSpeakerChecked(next, id, true).state
        }
        routeState = next
        rememberSelectedSpeakers(next.selectedSpeakerIds)
        renderDevices()
        if (next.selectedSpeakerIds.isNotEmpty()) {
            startCastTo(next.selectedSpeakerIds, userGesture = true)
        }
    }

    private fun deviceRow(d: CastRouteSelection.Device, isLast: Boolean = false): View {
        val split = shownAssignment?.takeIf { d.isCastSink && d.castable && d.id in it.masks }
        val mask = split?.masks?.get(d.id) ?: 0
        val selected = if (split!=null) mask and shownSources != 0 ||
            (shownSources==0 && mask!=0) else if (d.isCastSink) displayedRoomIds?.contains(d.id) ?: d.selected else d.selected
        val showVolume = d.isCastSink && selected && d.castable && (displayedRoomIds == null || displayedRoomCasting)
        val rowPalette = palette.forSpeakerRows()
        val bgColor = if (selected) rowPalette.rowSelectedBg else rowPalette.rowIdleBg
        val borderColor = if (selected) rowPalette.rowSelectedBorder else rowPalette.rowIdleBorder
        val borderW = if (selected && !rowPalette.isDark) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1)
        val titleColor = if (selected) rowPalette.onSelectedPrimary else rowPalette.textPrimary
        val subColor = if (selected) rowPalette.onSelectedSecondary else rowPalette.textSecondary
        val iconColor = when {
            selected && !rowPalette.isDark -> rowPalette.accent
            selected -> rowPalette.selectedPillText
            else -> rowPalette.textSecondary
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiComponents.rippleSurface(
                fillColor = bgColor,
                radiusPx = dpf(UiPalette.RADIUS_CARD_DP.toFloat()),
                rippleColor = if (selected) rowPalette.rippleOnSelected else rowPalette.ripple,
                strokeColor = borderColor,
                strokeWidthPx = borderW,
            )
            // Measure the visible 24dp controls, not their transparent touch
            // targets. A 32dp header contributes 4dp above and below, and
            // the 40dp step controls contribute 8dp at each edge.
            setPadding(dp(14), dp(8), dp(14), dp(if (showVolume) 4 else 12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = if (isLast) 0 else dp(8) }
            isClickable = true
            isFocusable = true
            if (split==null) setOnClickListener { onDeviceClicked(d) }
            else {isClickable=false;isFocusable=false}
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.minimumHeight = dp(32)
        val icon = ImageView(this).apply {
            setImageResource(
                when (d.kind) {
                    Kind.THIS_DEVICE -> R.drawable.ic_ui_phone
                    Kind.SPEAKER -> R.drawable.ic_ui_speaker
                    Kind.TV -> R.drawable.ic_ui_tv
                },
            )
            setColorFilter(iconColor)
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) }
        }
        // Keep controls whose width changes while casting out of the name row.
        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Reserve exactly the same leading column and timing control
            // height when unselected. Only the third row expands/collapses.
            isBaselineAligned = false
            minimumHeight = dp(4) + dp(24)
            setPadding(0, dp(4), 0, 0)
        }
        val displayName = if (d.kind == Kind.THIS_DEVICE) getString(R.string.main_this_device_name) else speakerLabel(d)
        val name = com.cozyting.app.ui.SpeakerNameView(this).apply {
            text = displayName
            setTextColor(titleColor)
            setTypeface(null, Typeface.BOLD)
            textSize = 13f
            contentDescription = displayName
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val sub = TextView(this).apply {
            text = when {
                d.kind == Kind.THIS_DEVICE -> if (selected) {
                    getString(R.string.main_this_device_active_sub)
                } else {
                    getString(R.string.main_this_device_idle_sub)
                }
                !d.castable && d.detail.isNotBlank() -> d.detail
                else -> d.id
            }
            setTextColor(subColor)
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(1), 0, 0)
        }
        if (d.isCastSink) speakerSubtitles[d.id] = sub
        val protoBadge = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                marginStart = dp(3)
                marginEnd = dp(12)
            }
        }
        ProtocolBadge.bindWithTint(protoBadge, d.protocol, subColor)
        if (d.isCastSink) {
            // Keep the 15dp leading column, including before either source is selected.
            if (protoBadge.visibility == View.GONE) protoBadge.visibility = View.INVISIBLE
            meta.addView(protoBadge)
            val action = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(32)
                addView(icon)
                addView(name)
                setOnClickListener { anchor ->
                    if (!anchor.isClickable || !anchor.isShown) return@setOnClickListener
                    retryMenu?.dismiss()
                    val current = if (DeskLink.relay || DeskLink.desktopOnly)
                        DeskLink.state.optString("muteSession") else CastService.speakerGate.id
                    retryMenu = com.cozyting.app.link.showRetryMenu(anchor,palette,displayName) {
                        val live = if (DeskLink.relay || DeskLink.desktopOnly)
                            DeskLink.state.optString("muteSession") else CastService.speakerGate.id
                        if (anchor.isShown && anchor.isClickable && live==current && current.isNotEmpty())
                            retrySpeaker(d.id,displayName)
                    }.also { popup -> popup.setOnDismissListener { if (retryMenu===popup) retryMenu=null } }
                }
                isClickable = false
                isFocusable = false
                addOnLayoutChangeListener { target, _, _, _, _, _, _, _, _ ->
                    // Extend vertically only. The assignment and timing controls own their full width.
                    val area = android.graphics.Rect(0, 0, target.width, target.height)
                    box.offsetDescendantRectToMyCoords(target, area)
                    val extra = ((dp(48)-area.height())/2).coerceAtLeast(0)
                    area.inset(0,-extra)
                    box.touchDelegate = android.view.TouchDelegate(area,target)
                }
            }
            row.addView(action,LinearLayout.LayoutParams(0,-2,1f))
            val advice = TextView(this).apply {
                setText(R.string.retry_device_restart)
                textSize = 12f
                setTextColor(if (palette.isDark) palette.statusWarning else 0xFF914500.toInt())
                setPadding(0, dp(5), 0, dp(3))
                visibility = View.GONE
            }
            speakerRetries[d.id] = RetryViews(action, advice, protoBadge, subColor, icon, iconColor,
                getString(R.string.retry_device, displayName))
        } else {
            row.addView(icon)
            row.addView(name)
            meta.setPadding(dp(30), dp(3), 0, 0)
        }
        sub.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        sub.minimumHeight = dp(24)
        meta.addView(sub, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            gravity = Gravity.TOP
            marginEnd = dp(5)
        })
        box.tooltipText = if(split!=null)"$displayName · ${d.id}" else displayName

        if (d.isCastSink) {
            val pillTextColor = if (selected) rowPalette.selectedPillText else rowPalette.textSecondary
            val value = TextView(this).apply {
                setTextColor(pillTextColor)
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
            }
            val spinner = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(pillTextColor)
                layoutParams = LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(3) }
            }
            val unit = TextView(this).apply {
                text = "ms"
                setTextColor(pillTextColor)
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
            }
            val indicator = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiComponents.roundedDrawable(rowPalette.selectedPillBg, dpf(999f))
                setPadding(dp(7), dp(2), dp(7), dp(2))
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(6) }
                addView(spinner)
                addView(unit)
                addView(value)
            }
            latencyIndicators[d.id] = LatencyIndicatorViews(indicator, value, spinner, unit)
            if (selected && d.castable) {
                val edit = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    minimumHeight = dp(24)
                    background = UiComponents.rippleSurface(
                        rowPalette.selectedPillBg, dpf(UiPalette.RADIUS_DEVICE_CONTROL_DP),
                        if (rowPalette.isDark) rowPalette.rippleOnSelected else 0x223366FF
                    )
                    setPadding(dp(7), dp(1), dp(7), dp(1))
                    contentDescription=getString(R.string.link_room_trim,displayName)
                    setOnClickListener { showRoomTrim(d) }
                }
                indicator.background = null
                indicator.setPadding(0, 0, 0, 0)
                indicator.addView(View(this).apply {
                    setBackgroundColor(pillTextColor)
                    alpha = 0.32f
                }, LinearLayout.LayoutParams(dp(1), dp(12)).apply {
                    marginStart = dp(6)
                    marginEnd = dp(6)
                })
                edit.addView(indicator, LinearLayout.LayoutParams(-2, -2))
                val text=TextView(this).apply{
                    setTextColor(pillTextColor)
                    textSize=10.5f
                    text=getString(R.string.link_trim_short,selectedTrim(d.id))
                    gravity=Gravity.CENTER
                }
                trimLabels[d.id]=text
                edit.addView(text)
                meta.addView(edit, LinearLayout.LayoutParams(-2, -2))
            } else meta.addView(indicator)
        }

        if (split!=null) {
            // Two 24dp chips replace the old circle. The outer row adds
            // 4dp of touch padding per side, leaving 8dp to the timing chip.
            val chipWidth=51
            for(bit in 1..2) {
                val on=mask and bit!=0
                val label=getString(if(bit==1)R.string.source_phone else R.string.source_pc)
                val choose=android.widget.ToggleButton(this).apply {
                    textOn=label
                    textOff=label
                    isChecked=on
                    text=if(on)textOn else textOff
                    isAllCaps=false
                    textSize=11f
                    setSingleLine()
                    setAutoSizeTextTypeUniformWithConfiguration(10,11,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                    setPadding(dp(3),0,dp(3),0)
                    minWidth=0;minHeight=0;minimumWidth=0;minimumHeight=0
                    contentDescription="$displayName · $label"
                    setTextColor(if(on)Color.WHITE else rowPalette.textSecondary)
                    background=UiComponents.rippleSurface(
                        if(on)rowPalette.accent else rowPalette.rowIdleBg,dpf(UiPalette.RADIUS_DEVICE_CONTROL_DP),
                        if(on)rowPalette.rippleOnSelected else rowPalette.ripple,
                        if(on)rowPalette.accent else rowPalette.rowIdleBorder,dp(1))
                    setOnClickListener {
                        val reason=when {
                            DeskLink.btLive -> R.string.map_bluetooth
                            split.changesLastLive(d.id,bit,!on,liveSources()) -> R.string.map_last
                            DeskLink.assign(d.id,bit,!on) -> 0
                            else -> R.string.map_wait
                        }
                        if(reason!=0){
                            isChecked=on
                            android.widget.Toast.makeText(this@MainActivity,reason,android.widget.Toast.LENGTH_SHORT).show()
                        }else renderDevices()
                    }
                }
                val pad=LinearLayout(this).apply{
                    gravity=Gravity.CENTER
                    addView(choose,LinearLayout.LayoutParams(-1,dp(24)))
                    setOnClickListener{choose.performClick()}
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(pad,LinearLayout.LayoutParams(dp(chipWidth),dp(32)).apply{if(bit==2)marginStart=dp(5)})
            }
        } else if (d.isCastSink) {
            row.addView(UiComponents.checkCircle(this, rowPalette, selected = selected, enabled = d.castable))
        } else if (selected) {
            val dotSz = dp(8)
            row.addView(
                View(this).apply {
                    background = UiComponents.roundedDrawable(rowPalette.accent, dotSz / 2f)
                    layoutParams = LinearLayout.LayoutParams(dotSz, dotSz)
                },
            )
        }
        box.addView(row)
        box.addView(meta)
        speakerRetries[d.id]?.let { box.addView(it.advice) }

        if (showVolume) {
            val initialVol = speakerVolume[d.id] ?: masterVolume
            val policy = settingsStore.volumeGuardPolicy()
            val warning = VolumeSafetyGuard.isInHighVolumeZone(policy, initialVol)
            val volLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val pctView = TextView(this).apply {
                text = "$initialVol%"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (warning) volumeWarningColor(onSelectedRow = true) else subColor)
                gravity = Gravity.END
                minWidth = dp(32)
            }
            val vol = UiComponents.styledVolumeSeekBar(
                context = this,
                activeColor = if (rowPalette.isDark) rowPalette.accentBright else rowPalette.accent,
                warningColor = volumeWarningColor(onSelectedRow = true),
                trackColor = rowPalette.trackOnSelected,
                thumbFillColor = Color.WHITE,
                warning = warning,
            ).apply {
                max = 100
                progress = initialVol
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        applySpeakerVolumeVisual(d.id, p)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {
                        draggingSpeakerVolume = true
                    }
                    override fun onStopTrackingTouch(s: SeekBar?) {
                        draggingSpeakerVolume = false
                        handleSpeakerVolumeReleased(d.id, displayName, progress)
                        if (pendingDeviceListRender) {
                            pendingDeviceListRender = false
                            renderDevices()
                        }
                    }
                })
            }
            speakerVolumeViews[d.id] = vol to pctView
            val roomLabel = displayName
            UiComponents.addVolumeSteps(volLine, vol, rowPalette, roomLabel, selected = true, compact = true) {
                handleSpeakerVolumeReleased(d.id, displayName, it)
            }
            volLine.addView(pctView)
            box.addView(volLine)
        }
        return box
    }

    private fun onDeviceClicked(d: CastRouteSelection.Device) {
        if (suppressRoute) return
        val shared = DeskLink.sharedRooms
        if (d.isCastSink && d.castable && shared != null) {
            if (DeskLink.pickRoom(d.id, d.id !in shared)) renderDevices()
            return
        }
        val transition = when (d.kind) {
            Kind.THIS_DEVICE -> {
                val t = CastRouteSelection.selectThisDevice(routeState)
                // 防御性兜底：若服务仍在运行但本地路由状态失步，点击「本机播放」依然允许强制停投
                if (t.effects.isEmpty() && (CastService.running.get() || castRequested)) {
                    CastRouteSelection.Transition(t.state, listOf(Effect.StopCastToThisDevice))
                } else {
                    t
                }
            }
            Kind.SPEAKER, Kind.TV -> CastRouteSelection.setSpeakerChecked(routeState, d.id, !d.selected)
        }
        routeState = transition.state
        if (transition.state.selectedSpeakerIds.isNotEmpty()) {
            rememberSelectedSpeakers(transition.state.selectedSpeakerIds)
        }
        renderDevices()
        applyEffects(transition.effects, userGesture = true)
    }

    private fun applyEffects(effects: List<Effect>, userGesture: Boolean = false) {
        effects.forEach { e ->
            when (e) {
                is Effect.StopCastToThisDevice -> {
                    castRequested = false
                    stopRequested = true
                    pendingStart = null
                    stopCast(CastService.STOP_SOURCE_MAIN_UI)
                    updateLatencyAndSubtitleIndicators(null)
                    updateHeaderStatusPill()
                    clearStatusBanner()
                }
                is Effect.StartCast -> startCastTo(e.speakerIds, userGesture)
                is Effect.AddSpeaker -> {
                    stopRequested = false
                    if (CastService.running.get() || castRequested) {
                        CastService.primeConnectingReceivers(setOf(e.id))
                        updateLatencyAndSubtitleIndicators(runCatching { JSONObject(CastService.lastStats) }.getOrNull())
                        service(CastService.ACTION_ADD) {
                            putExtra(CastService.EXTRA_IP, e.id)
                            speakerVolume[e.id]?.let { vol ->
                                putExtra(CastService.EXTRA_VOLUME, vol)
                                putExtra(CastService.EXTRA_VOLUME_CONFIRMED, masterVolumeConfirmedHigh)
                            }
                        }
                        clearStatusBanner()
                    } else if (pendingStart != null) {
                        val ips = routeState.selectedSpeakerIds.joinToString(",")
                        pendingStart?.putExtra(CastService.EXTRA_IPS, ips)
                        clearStatusBanner()
                    } else {
                        startCastTo(routeState.selectedSpeakerIds, userGesture)
                    }
                }
                is Effect.RemoveSpeaker -> {
                    if (pendingStart != null && !CastService.running.get() && !castRequested) {
                        val ips = routeState.selectedSpeakerIds.joinToString(",")
                        pendingStart?.putExtra(CastService.EXTRA_IPS, ips)
                    } else {
                        CastService.primeRemovingReceiver(e.id)
                        updateLatencyAndSubtitleIndicators(runCatching { JSONObject(CastService.lastStats) }.getOrNull())
                        service(CastService.ACTION_REMOVE) { putExtra(CastService.EXTRA_IP, e.id) }
                    }
                    clearStatusBanner()
                }
                is Effect.RejectNonCastable -> {
                    showActionAlert(getString(R.string.main_err_cannot_cast, e.reason))
                }
            }
        }
    }

    private fun buildPcPlayer(): PcPlayerDock {
        val header = PcPlayerHeader(this, palette)
        val keys = PlayerKeys(this, palette) { action, token ->
            val sent = DeskLink.canControl && DeskLink.send(packet("media", "key" to action, "mediaSerial" to token))
            if (!sent) {
                updatePcPlayerVisibility()
                showActionAlert(getString(R.string.desk_pc_off))
            }
            sent
        }
        return PcPlayerDock(this, palette, header, keys, settingsStore.pcPlayerExpanded) { expanded ->
            settingsStore.pcPlayerExpanded = expanded
        }
    }

    private fun syncDesktopShortcut() {
        val button = desktopShortcut ?: return
        val online = DeskLink.online
        val label = getString(if (online) R.string.desk_connected else R.string.desk_pc_off)
        if (button.isActivated == online && androidx.core.view.ViewCompat.getStateDescription(button) == label) return
        button.isActivated = online
        androidx.core.view.ViewCompat.setStateDescription(button, label)
    }

    private fun updatePcPlayerVisibility() {
        syncDesktopShortcut()
        val control = DeskLink.canControl
        val dock = pcPlayerCard ?: return
        dock.visibility = if (control) View.VISIBLE else View.GONE
        val peer = DeskLink.state
        dock.header.refresh()
        dock.keys.update(if (control) peer.optString("mediaState") else "idle", peer.optInt("mediaSerial"))
    }

    private lateinit var homeRoutes: LinearLayout
    private var displayedRoutes: Pair<RouteControls, Boolean>? = null
    private var awaitingRoute: OutputChoice? = null
    private var routeDeadline = 0L

    private var labelSnapshot = ""
    private var nextIdleLabels = 0L
    private fun refreshLabels() {
        if (!::deviceStore.isInitialized || intent?.getBooleanExtra("ui_preview", false) == true) return
        val raw = deviceStore.loadRawJson()
        if (raw != labelSnapshot) {
            labelSnapshot = raw
            val byId = deviceStore.loadDevices().associateBy { it.id }
            routeState = routeState.copy(devices = routeState.devices.map { d ->
                val next = byId[d.id] ?: return@map d
                if (SpeakerLabels.conflict(d.deviceKey, next.deviceKey)) d
                else d.copy(name = next.name, roomName = next.roomName, deviceKey = next.deviceKey,
                    nameFromDeviceInfo = next.nameFromDeviceInfo, roomInfoQueried = next.roomInfoQueried)
            })
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (nextIdleLabels == 0L) nextIdleLabels = now + 30000L
        if (!homeForeground || discovering || now < nextIdleLabels || CastService.running.get() ||
            DeskLink.online && DeskLink.state.optBoolean("active")) return
        nextIdleLabels = now + 30000L
        // Only while idle and visible. Never change selection, launch a
        // route or show the manual refresh spinner for a label refresh.
        val before = routeState.devices.filter { it.isCastSink && it.castable }
        if (before.isEmpty()) return
        Thread {
            val found = runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val lock = wm.createMulticastLock("Link-labels")
                try {
                    lock.acquire()
                    val result = NativeBridge.discoverJsonEx(localIp(), 2100, "[]", true)
                    CastRouteSelection.parseDiscoverJsonResult(result)?.rows?.map { it.device }.orEmpty()
                } finally { if (lock.isHeld) lock.release() }
            }.getOrDefault(emptyList())
            main.post {
                if (!homeForeground || discovering || isDestroyed || CastService.running.get() ||
                    DeskLink.online && DeskLink.state.optBoolean("active") || deviceStore.loadRawJson() != raw) return@post
                val verified = found.filter { it.nameFromDeviceInfo && before.any { d -> d.id == it.id } }
                deviceStore.updateLabels(verified.map { d ->
                    JSONObject().put("id",d.id).put("deviceName",d.name).put("roomName",d.roomName).put("deviceKey",d.deviceKey)
                }, localSocket = false)
            }
        }.start()
    }

    private fun refreshHomeRoutes() {
        updatePcPlayerVisibility()
        if (!::homeRoutes.isInitialized) return
        if(displayedRoutes!=null && DeskLink.bt?.transitioning==true && !RouteControls.live().localExitOnly)return
        syncDiscovery()
        refreshLabels()
        if (::deviceList.isInitialized && (displayedRoomIds != DeskLink.sharedRooms ||
                shownAssignment!=DeskLink.assignment || shownSources!=liveSources() ||
                displayedLabels != currentSpeakerLabels() ||
                displayedRoomCasting != (CastService.running.get() || DeskLink.desktopOnly))) {
            if (draggingSpeakerVolume) pendingDeviceListRender = true else renderDevices()
        }
        val controls = RouteControls.live()
        if (controls.localExitOnly || displayedRoutes?.first?.linked != controls.linked) awaitingRoute = null
        if (awaitingRoute == controls.selected) awaitingRoute = null
        if (awaitingRoute != null && android.os.SystemClock.elapsedRealtime() > routeDeadline) {
            awaitingRoute = null
            if (hasWindowFocus()) showActionAlert(getString(R.string.route_failed))
        }
        val waiting = awaitingRoute != null || pendingStart != null || castRequested || stopRequested
        if (displayedRoutes == (controls to waiting)) return
        displayedRoutes = controls to waiting
        homeRoutes.removeAllViews()
        homeRoutes.addOutputChoices(palette, controls, waiting, compact = true, choose = ::chooseHomeRoute)
        homeRoutes.visibility = View.VISIBLE
    }

    private fun chooseHomeRoute(target: OutputChoice) {
        if (!hasWindowFocus() || isFinishing || isDestroyed || stopRequested) return
        val controls = RouteControls.live()
        if (controls.permitsExit(target)) {
            awaitingRoute = null
            RouteControls.choose(this, target)
            return
        }
        if (DeskLink.bt?.transitioning==true || awaitingRoute != null || pendingStart != null || castRequested) return
        if (controls.selected == target) return
        controls.block(target)?.let { showActionAlert(getString(it)); return }
        if (!controls.linked && target == OutputChoice.LOCAL) {
            routeState.devices.firstOrNull { it.kind == Kind.THIS_DEVICE }?.let(::onDeviceClicked)
            return
        }
        val start = controls.startsPhone(target)
        val ids = if (start) InlineCast.destination(routeState.devices, lastSelectedSpeakerIds, controls) else emptySet()
        // Validate every selected room before asking a playing PC to release it.
        if (start && ids.isEmpty()) {
            showActionAlert(getString(R.string.notice_pick_receiver))
            discover()
            return
        }
        val sent = RouteControls.choose(this, target) { mix ->
            if (hasWindowFocus() && !isFinishing && !isDestroyed && controls.linked == DeskLink.canControl &&
                !CastService.running.get() && (!mix || DeskLink.canMix && DeskLink.mode != 2)) {
                var next = CastRouteSelection.selectThisDevice(routeState).state
                ids.forEach { next = CastRouteSelection.setSpeakerChecked(next, it, true).state }
                routeState = next
                rememberSelectedSpeakers(ids)
                renderDevices()
                startCastTo(ids, userGesture = true, linked = mix)
            }
        }
        if (sent && (!start || castRequested || pendingStart != null || controls.selected == OutputChoice.PC)) {
            awaitingRoute = target
            routeDeadline = android.os.SystemClock.elapsedRealtime() + 18000
            refreshHomeRoutes()
        }
    }

    private fun startCastTo(speakerIds: Set<String>, userGesture: Boolean = false, linked: Boolean? = null) {
        val desk = DeskLink
        if(linked==null && desk.pcLive && !CastService.running.get()){
            if(userGesture) desk.offerRoute(this){usePc->
                window.decorView.postDelayed({if(!isFinishing && !isDestroyed && hasWindowFocus())startCastTo(speakerIds,true,usePc)},240)
            }
            return
        }
        if(linked==true && !desk.canMix)return
        if (linked==true && desk.bt?.prefer==true) {
            if(!desk.btLive && desk.bt?.request(OutputChoice.BOTH)!=true)showActionAlert(getString(R.string.bt_pair_guide))
            return
        }
        if (speakerIds.isEmpty()) return
        stopRequested = false
        CastService.lastFailMessage = ""
        val appMode = settingsStore.sourceMode != "silent"
        val requestedEngine = settingsStore.captureEngineMode
        val requestedScope = settingsStore.captureScopeMode
        val validation = if (appMode) {
            CaptureEngineCapabilities.forSdkInt(Build.VERSION.SDK_INT).validate(
                requestedEngine = requestedEngine,
                requestedScope = requestedScope,
                hasPairedCertificate = PairingNotificationGuide.keyStore(this).isPaired(),
                keepLocalOutput = settingsStore.keepLocalOutput,
            )
        } else {
            CaptureEngineCapabilities.ValidationResult.Allowed(
                effectiveEngine = CaptureEngineMode.STANDARD,
                effectiveScope = CaptureScopeMode.SINGLE_APP,
                usesTrueSingleAppMute = false,
            )
        }
        if (validation is CaptureEngineCapabilities.ValidationResult.Rejected) {
            val localizedReason = if (requestedEngine == CaptureEngineMode.WIRELESS_DEBUG &&
                PairingNotificationGuide.keyStore(this).trust.rejected) getString(R.string.adb_pairing_rejected)
                else validation.message(this)
            showActionAlert(localizedReason)
            routeState = CastRouteSelection.selectThisDevice(routeState).state
            renderDevices()
            if (userGesture && hasWindowFocus()) showWirelessPrecheckGuideDialog(speakerIds, localizedReason)
            return
        }
        val allowed = validation as CaptureEngineCapabilities.ValidationResult.Allowed
        val needsTargetApp = appMode && allowed.effectiveScope == CaptureScopeMode.SINGLE_APP

        if (needsTargetApp && selectedPackage.isBlank()) {
            showActionAlert(getString(R.string.main_err_select_app_first))
            routeState = CastRouteSelection.selectThisDevice(routeState).state
            renderDevices()
            openAppPicker()
            return
        }
        if (appMode &&
            allowed.effectiveEngine == CaptureEngineMode.STANDARD &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            showActionAlert(getString(R.string.main_err_record_audio_needed))
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_PERMS)
            routeState = CastRouteSelection.selectThisDevice(routeState).state
            renderDevices()
            return
        }
        val ips = speakerIds.joinToString(",")
        speakerIds.forEach { id ->
            if (id !in speakerVolume) {
                speakerVolume[id] = masterVolume
            }
        }
        val initialPremute = if (speakerIds.size == 1) {
            speakerVolume[speakerIds.first()] ?: masterVolume
        } else {
            masterVolume
        }
        val speakerVolumesJson = JSONObject().apply {
            speakerIds.forEach { id ->
                speakerVolume[id]?.let { put(id, it) }
            }
        }.toString()
        val base = Intent(this, CastService::class.java).setAction(CastService.ACTION_START)
            .putExtra(CastService.EXTRA_DESKTOP_MIX,linked==true && userGesture)
            .putExtra(CastService.EXTRA_IPS, ips)
            .putExtra(CastService.EXTRA_DELAY, settingsStore.delayMs)
            .putExtra(CastService.EXTRA_PREMUTE, initialPremute)
            .putExtra(CastService.EXTRA_SPEAKER_VOLUMES, speakerVolumesJson)
            .putExtra(CastService.EXTRA_VOLUME_CONFIRMED, masterVolumeConfirmedHigh)
            .putExtra(CastService.EXTRA_REF, settingsStore.refFunction)
            .putExtra(CastService.EXTRA_AUTH, AuthModeResolve.coerceMode(settingsStore.authMode))
            .putExtra(
                CastService.EXTRA_LOCAL_MUTE_POLICY,
                if (settingsStore.keepLocalOutput) "keep_local" else "global_mute",
            )
            .putExtra(CastService.EXTRA_CAPTURE_ENGINE, allowed.effectiveEngine.id)
            .putExtra(CastService.EXTRA_CAPTURE_SCOPE, allowed.effectiveScope.id)
        clearStatusBanner()
        if (appMode) com.cozyting.app.cast.VolumeKeyServiceControl.prepareCast(
            this, settingsStore, base, userGesture,
        )
        if (appMode && allowed.effectiveEngine == CaptureEngineMode.WIRELESS_DEBUG) {
            WirelessDebugControl.prepareCast(this, settingsStore, base, userGesture)
            if (!WirelessDebugControl.enabled(this) &&
                !base.getBooleanExtra(CastService.EXTRA_REQUEST_WIRELESS_DEBUG, false)) {
                routeState = CastRouteSelection.selectThisDevice(routeState).state
                renderDevices()
                val message = getString(R.string.cast_debug_retry_detail)
                if (userGesture && hasWindowFocus()) showWirelessSetupForTap(message)
                else showActionAlert(message)
                return
            }
            // 无感模式：零 MediaProjection 弹窗、直接启动 mediaPlayback 前台服务
            castRequested = true
            CastService.primeConnectingReceivers(speakerIds)
            updateLatencyAndSubtitleIndicators(runCatching { JSONObject(CastService.lastStats) }.getOrNull())
            updateHeaderStatusPill()
            val svcIntent = base.putExtra(CastService.EXTRA_SOURCE, "app")
            if (needsTargetApp) {
                svcIntent
                    .putExtra(CastService.EXTRA_TARGET_PACKAGE, selectedPackage)
                    .putExtra(CastService.EXTRA_TARGET_LABEL, selectedLabel)
                    .putExtra(CastService.EXTRA_TARGET_CERT, selectedCert)
                    .putExtra(CastService.EXTRA_TARGET_AUTO_DETECTED, currentSelectionAutoDetected)
                    .putExtra(CastService.EXTRA_MANUAL_OVERRIDE_BLOCKED_PKG, manualOverrideBlockedPkg.orEmpty())
            }
            startForegroundService(svcIntent)
        } else if (appMode) {
            val grantSession = UUID.randomUUID().toString()
            lastGrantSession = grantSession
            pendingStart = base.putExtra(CastService.EXTRA_SOURCE, "app")
                .putExtra(CastService.EXTRA_GRANT_SESSION, grantSession)
            startActivityForResult(
                getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(),
                REQ_PROJECTION,
            )
        } else {
            castRequested = true
            CastService.primeConnectingReceivers(speakerIds)
            updateLatencyAndSubtitleIndicators(runCatching { JSONObject(CastService.lastStats) }.getOrNull())
            updateHeaderStatusPill()
            startForegroundService(base.putExtra(CastService.EXTRA_SOURCE, "silent"))
        }
    }

    private fun showWirelessPrecheckGuideDialog(
        speakerIds: Set<String>,
        reasonZh: String,
        allowInPreview: Boolean = false,
    ) {
        if (isFinishing || isDestroyed) return
        if (!allowInPreview && intent?.getBooleanExtra("ui_preview", false) == true) return
        runCatching { wirelessPromptDialog?.dismiss() }
        val caps = CaptureEngineCapabilities.forSdkInt(Build.VERSION.SDK_INT)
        val savedPairing = PairingNotificationGuide.keyStore(this)
        val paired = savedPairing.isPaired()
        val repair = savedPairing.trust.rejected

        wirelessPromptDialog = when {
            !caps.supportsWirelessDebugEngine -> {
                UiComponents.showStyleBDialog(
                    activity = this,
                    palette = palette,
                    title = getString(R.string.wireless_dialog_unsupported_title),
                    message = reasonZh,
                    primaryLabel = getString(R.string.wireless_dialog_switch_standard_cast),
                    onPrimary = {
                        settingsStore.captureEngineMode = CaptureEngineMode.STANDARD
                        retrySpeakersAfterModeChange(speakerIds)
                    },
                    tertiaryLabel = getString(R.string.common_cancel),
                    onDismissed = { wirelessPromptDialog = null },
                )
            }
            !paired -> {
                UiComponents.showStyleBDialog(
                    activity = this,
                    palette = palette,
                    title = getString(if (repair) R.string.settings_wireless_pair_title
                        else R.string.wireless_dialog_need_pair_title),
                    message = if (repair) getString(R.string.adb_pairing_help) else reasonZh,
                    footnote = if (repair) null else getString(R.string.wireless_dialog_need_pair_footnote),
                    primaryLabel = getString(R.string.wireless_dialog_open_5step_guide),
                    onPrimary = {
                        startActivity(Intent(this, WirelessDebugGuideActivity::class.java))
                    },
                    secondaryLabel = getString(R.string.wireless_dialog_use_standard_first),
                    onSecondary = {
                        settingsStore.captureEngineMode = CaptureEngineMode.STANDARD
                        retrySpeakersAfterModeChange(speakerIds)
                    },
                    tertiaryLabel = getString(R.string.common_cancel),
                    onDismissed = { wirelessPromptDialog = null },
                )
            }
            !caps.supportsShellSingleAppPolicy -> {
                UiComponents.showStyleBDialog(
                    activity = this,
                    palette = palette,
                    title = getString(R.string.wireless_dialog_api30_title),
                    message = reasonZh,
                    primaryLabel = getString(R.string.wireless_dialog_switch_global),
                    onPrimary = {
                        settingsStore.captureScopeMode = CaptureScopeMode.GLOBAL_MEDIA
                        refreshTargetFromStore()
                        retrySpeakersAfterModeChange(speakerIds)
                    },
                    secondaryLabel = getString(R.string.wireless_dialog_use_standard_instead),
                    onSecondary = {
                        settingsStore.captureEngineMode = CaptureEngineMode.STANDARD
                        retrySpeakersAfterModeChange(speakerIds)
                    },
                    tertiaryLabel = getString(R.string.common_cancel),
                    onDismissed = { wirelessPromptDialog = null },
                )
            }
            else -> {
                UiComponents.showStyleBDialog(
                    activity = this,
                    palette = palette,
                    title = getString(R.string.wireless_dialog_not_ready_title),
                    message = reasonZh,
                    primaryLabel = getString(R.string.wireless_dialog_open_guide),
                    onPrimary = {
                        startActivity(
                            Intent(this, WirelessDebugGuideActivity::class.java)
                                .putExtra(WirelessDebugGuideActivity.EXTRA_AUTO_VERIFY, true),
                        )
                    },
                    secondaryLabel = getString(R.string.wireless_dialog_use_standard_first),
                    onSecondary = {
                        settingsStore.captureEngineMode = CaptureEngineMode.STANDARD
                        retrySpeakersAfterModeChange(speakerIds)
                    },
                    tertiaryLabel = getString(R.string.common_cancel),
                    onDismissed = { wirelessPromptDialog = null },
                )
            }
        }
    }

    internal fun openWirelessPrecheckDialogForTest(reasonZh: String): Dialog {
        showWirelessPrecheckGuideDialog(setOf("192.0.2.10"), reasonZh, allowInPreview = true)
        return requireNotNull(wirelessPromptDialog)
    }

    private fun retrySpeakersAfterModeChange(speakerIds: Set<String>) {
        var next = routeState
        speakerIds.forEach { ip ->
            next = CastRouteSelection.setSpeakerChecked(next, ip, true).state
        }
        routeState = next
        rememberSelectedSpeakers(next.selectedSpeakerIds)
        renderDevices()
        startCastTo(speakerIds)
    }

    /** Only called synchronously by the foreground start action. Rendering a
     * notification, resuming this screen or consuming an error cannot open it. */
    private fun showWirelessSetupForTap(message: String) {
        if (isFinishing || isDestroyed || !hasWindowFocus() || intent?.getBooleanExtra("ui_preview", false) == true) return
        runCatching { wirelessPromptDialog?.dismiss() }
        wirelessPromptDialog = UiComponents.showStyleBDialog(
            activity = this,
            palette = palette,
            title = getString(R.string.wireless_dialog_recovery_title),
            message = message,
            footnote = getString(R.string.wireless_dialog_recovery_footnote),
            primaryLabel = getString(R.string.wireless_dialog_open_wireless_debug),
            onPrimary = {
                CastService.lastFailMessage = ""
                runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                    .onFailure { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
            },
            secondaryLabel = getString(R.string.wireless_dialog_open_guide),
            onSecondary = {
                CastService.lastFailMessage = ""
                startActivity(
                    Intent(this, WirelessDebugGuideActivity::class.java)
                        .putExtra(WirelessDebugGuideActivity.EXTRA_AUTO_VERIFY, true),
                )
            },
            tertiaryLabel = getString(R.string.wireless_dialog_switch_standard),
            onTertiary = {
                CastService.lastFailMessage = ""
                settingsStore.captureEngineMode = CaptureEngineMode.STANDARD
                refreshTargetFromStore()
                showTransientStatus(getString(R.string.main_status_switched_standard))
            },
            onDismissed = { wirelessPromptDialog = null },
        )
    }

    // Offset the caption 5 dp toward the start to balance the trailing icon.
    // The tint can change independently without moving the caption.
    private fun centerHomeAction(button: TextView) {
        val icon = button.compoundDrawablesRelative[2] ?: return
        val labelWidth = kotlin.math.ceil(button.paint.measureText(button.text.toString())).toInt()
        val reserve = icon.bounds.width()
        val offset = dp(5)
        val available = if (button.width > 0) {
            (button.width - labelWidth - 2) / 2 - reserve + offset
        } else dp(16)
        val edge = (available - dp(3)).coerceIn(dp(4), dp(10))
        val gap = (available - edge).coerceIn(dp(2), dp(6))
        val leading = edge + reserve + gap - 2 * offset
        if (button.compoundDrawablePadding != gap) button.compoundDrawablePadding = gap
        if (button.paddingStart != leading || button.paddingEnd != edge) {
            button.setPaddingRelative(leading, 0, edge, 0)
        }
    }

    private fun buildScopeRow(): LinearLayout {
        val desktop = UiComponents.desktopLinkButton(this, palette) { DeskLink.open(this) }.apply {
            text = getString(R.string.home_desktop_short)
        }
        desktopShortcut = desktop
        syncDesktopShortcut()
        scopeButton = UiComponents.tonalButton(this, palette, "") { toggleScope() }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(HOME_ACTION_HEIGHT_DP),
            ).apply { bottomMargin = dp(12) }
            for (button in listOf(desktop, scopeButton)) {
                button.apply {
                    minimumHeight = dp(HOME_ACTION_HEIGHT_DP)
                    minHeight = dp(HOME_ACTION_HEIGHT_DP)
                    setPaddingRelative(dp(10), 0, dp(10), 0)
                    textSize = 13f
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    centerHomeAction(this)
                    addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
                        if (r - l != oldR - oldL) centerHomeAction(button)
                    }
                }
                addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (button === desktop) marginEnd = dp(10)
                })
            }
        }
    }

    private fun showScopeHelp(projection: Boolean) {
        if (scopeHelpDialog?.isShowing == true || isFinishing || isDestroyed) return
        val supported = CaptureScopeUi.canIsolate()
        val pending = CaptureScopeUi.live && CastService.activeEngineMode != settingsStore.captureEngineMode
        val selectedWireless = settingsStore.captureEngineMode == CaptureEngineMode.WIRELESS_DEBUG
        val openSettings = projection && supported && !selectedWireless
        scopeHelpDialog = UiComponents.showStyleBDialog(
            activity = this,
            palette = palette,
            title = getString(if (projection) R.string.home_scope_projection_title else R.string.settings_capture_scope_title),
            message = getString(when {
                !projection -> R.string.home_scope_requires_android13
                pending && selectedWireless && supported -> R.string.home_scope_wireless_pending
                else -> R.string.home_scope_requires_wireless
            }),
            footnote = when {
                projection && !supported -> getString(R.string.home_scope_requires_android13)
                projection && pending && !selectedWireless -> getString(R.string.scope_engine_restart)
                else -> null
            },
            primaryLabel = getString(if (openSettings) R.string.home_scope_open_settings else R.string.common_got_it),
            onPrimary = {
                if (openSettings) startActivityForResult(
                    Intent(this, SettingsActivity::class.java)
                        .putExtra(SettingsActivity.EXTRA_SHOW_CAPTURE_ENGINE, true),
                    REQ_SETTINGS,
                )
            },
            secondaryLabel = if (openSettings) getString(R.string.common_cancel) else null,
            onDismissed = { scopeHelpDialog = null },
        )
    }

    private fun toggleScope() {
        // A change of engine takes effect on the next cast. Explain both
        // the live projection session and a pending compatibility selection.
        val projection = isProjectionEngine() || settingsStore.captureEngineMode == CaptureEngineMode.STANDARD
        if (projection || !CaptureScopeUi.canIsolate()) {
            showScopeHelp(projection)
            return
        }
        if (CaptureScopeUi.live && CastService.activeScopeMode != settingsStore.captureScopeMode) {
            showTransientStatus(getString(R.string.home_scope_loading))
            return
        }
        val next = if (isGlobalMedia()) CaptureScopeMode.SINGLE_APP else CaptureScopeMode.GLOBAL_MEDIA
        changeHomeScope(next)
    }

    private fun changeHomeScope(next: CaptureScopeMode) {
        CaptureScopeUi.change(this, settingsStore, next)
        lastGrantSession = null
        currentSelectionAutoDetected = false
        refreshTargetFromStore()
        if (next == CaptureScopeMode.SINGLE_APP && !isGlobalMedia()) maybeAutoSelectFromNowPlaying()
    }

    private fun renderScope(scope: CaptureScopeMode) {
        val global = scope == CaptureScopeMode.GLOBAL_MEDIA
        val fixed = isProjectionEngine() || !CaptureScopeUi.canIsolate()
        val label = getString(if (global) R.string.main_source_global_title else R.string.scope_single_app)
        val other = getString(if (global) R.string.scope_single_app else R.string.main_source_global_title)
        val icon = requireNotNull(getDrawable(if (fixed) R.drawable.ic_ui_chevron_right else R.drawable.ic_scope_swap)).mutate()
        icon.setBounds(0, 0, dp(19), dp(19))
        icon.setTint(palette.accentBright)
        scopeButton.setCompoundDrawablesRelative(null, null, icon, null)
        scopeButton.text = label
        centerHomeAction(scopeButton)
        scopeButton.contentDescription = if (fixed) getString(R.string.home_scope_fixed)
            else getString(R.string.home_scope_toggle, label, other)
        sourceCard.visibility = if (global) View.GONE else View.VISIBLE
    }

    private fun isGlobalMedia() = CaptureScopeUi.current(settingsStore) == CaptureScopeMode.GLOBAL_MEDIA

    private fun isProjectionEngine(): Boolean =
        (if (CastService.running.get() && CastService.source == "app") CastService.activeEngineMode
        else settingsStore.captureEngineMode) == CaptureEngineMode.STANDARD

    private fun refreshTargetFromStore() {
        val sel = store.loadSelection()
        if (sel != null) {
            selectedPackage = sel.packageName
            selectedLabel = sel.label
            selectedCert = sel.signingCertSha256
        }
        if (::mainTargetTitle.isInitialized) {
            val scope = CaptureScopeUi.current(settingsStore)
            renderScope(scope)
            if (scope == CaptureScopeMode.GLOBAL_MEDIA) {
                mainTargetAutoBadge.visibility = View.GONE
            } else if (selectedPackage.isBlank()) {
                mainTargetTitle.text = getString(R.string.main_source_unselected)
                mainTargetSubtitle.text = getString(R.string.main_source_unselected_sub_manage)
                mainTargetIcon.setImageResource(R.drawable.ic_ui_music_note)
                mainTargetIcon.setColorFilter(palette.accentBright)
                if (::mainTargetAutoBadge.isInitialized) mainTargetAutoBadge.visibility = View.GONE
            } else {
                mainTargetTitle.text = getString(R.string.main_source_selected, selectedLabel)
                mainTargetSubtitle.text = selectedPackage
                UiIconCache.bindAppIcon(this, mainTargetIcon, selectedPackage)
                if (::mainTargetAutoBadge.isInitialized) {
                    mainTargetAutoBadge.visibility = if (currentSelectionAutoDetected) View.VISIBLE else View.GONE
                }
            }
            bindNowPlaying()
        }
        renderQuickSwitchRow()
    }

    private fun loadLaunchableAppsAsync() {
        Thread {
            val apps = AndroidLaunchableApps.list(this)
            val favs = store.ensureFavoriteSourcesInitialized(apps, selfPackage = packageName)
            main.post {
                cachedLaunchableApps = apps
                favoriteSources = favs
                renderQuickSwitchRow()
                maybeAutoSelectFromNowPlaying()
            }
        }.start()
    }

    private fun syncCastStateFromService(forceSyncRoute: Boolean = false) {
        if (!::settingsStore.isInitialized || !::store.isInitialized || !::routeState.isInitialized) return
        val serviceRunning = CastService.running.get()
        if (stopRequested) {
            if (!serviceRunning) {
                stopRequested = false
                wasServiceRunning = false
            }
            return
        }
        if (serviceRunning) {
            wasServiceRunning = true
            castRequested = false
            val activeIps = CastService.activeReceiverIps()
            if (activeIps.isNotEmpty() && (forceSyncRoute || routeState.selectedSpeakerIds != activeIps)) {
                val synced = CastRouteSelection.syncActiveSpeakers(routeState, activeIps)
                if (synced != routeState) {
                    routeState = synced
                    if (::deviceList.isInitialized) renderDevices()
                }
            }
            if (CastService.source == "app") {
                val activePkg = CastService.targetPackage
                val activeLabel = CastService.targetLabel
                val activeAuto = CastService.targetAutoDetected
                if (activePkg.isNotBlank() &&
                    (activePkg != selectedPackage || activeAuto != currentSelectionAutoDetected)
                ) {
                    selectedPackage = activePkg
                    selectedLabel = activeLabel.ifBlank { activePkg }
                    currentSelectionAutoDetected = activeAuto
                    refreshTargetFromStore()
                    nowPlayingTracker?.refresh()
                }
            }
            if (lastStatusKind == StatusBannerKind.WARNING_ALERT) {
                clearStatusBanner()
            }
            CastService.consumeHotSwitchFeedback()?.let { feedback ->
                showTransientStatus(feedback, durationMs = 3000L)
            }
        } else {
            val stoppedFromRunning = wasServiceRunning
            wasServiceRunning = false
            val failMsg = CastService.lastFailMessage
            if (failMsg.isNotBlank()) {
                castRequested = false
                showAlertStatus(failMsg)
                if (pendingStart == null && routeState.selectedSpeakerIds.isNotEmpty()) {
                    routeState = CastRouteSelection.selectThisDevice(routeState).state
                    if (::deviceList.isInitialized) renderDevices()
                }
            } else if (!castRequested && pendingStart == null &&
                (stoppedFromRunning || routeState.selectedSpeakerIds.isNotEmpty())
            ) {
                if (routeState.selectedSpeakerIds.isNotEmpty()) {
                    routeState = CastRouteSelection.selectThisDevice(routeState).state
                    if (::deviceList.isInitialized) renderDevices()
                }
                if (stoppedFromRunning) {
                    clearStatusBanner()
                }
            }
            if (failMsg.isBlank() && !castRequested && pendingStart == null && hasWindowFocus()) {
                SessionNotice.shared.takeHomeHint()?.let {
                    showTransientStatus(getString(it.detail), durationMs = 7000L)
                }
            }
        }
    }

    private fun maybeAutoSelectFromNowPlaying() {
        if (!::settingsStore.isInitialized || !::store.isInitialized) return
        if (isGlobalMedia()) return
        // 投送进行中由 CastService 后台统一热切并回写状态，避免前后台双写导致 UI 与实际捕获不一致。
        if (CastService.running.get() || castRequested) return
        val favs = if (favoriteSources.isNotEmpty() || store.hasInitializedFavoriteSources()) {
            favoriteSources
        } else {
            return
        }
        val candidate = ActiveMediaSessionSelector.selectAutoDetectCandidate(
            sessions = latestSessionSnapshots,
            favoriteSources = favs,
            isCasting = false,
            currentSelectedPackage = selectedPackage,
            selfPackage = packageName,
        )
        val candidatePkg = candidate?.packageName ?: nowPlaying.sourcePackage
        val candidatePlaying = candidate?.isPlaying ?: nowPlaying.isPlaying
        val decision = AutoSourceSelectionPolicy.decide(
            AutoSourceSelectionPolicy.Input(
                globalAutoDetectEnabled = settingsStore.autoDetectAudioSource,
                isCasting = false,
                sourceMode = settingsStore.sourceMode,
                currentSelectedPackage = selectedPackage,
                selfPackage = packageName,
                nowPlayingPackage = candidatePkg,
                nowPlayingIsPlaying = candidatePlaying,
                favoriteSources = favs,
                manualOverrideBlockedPackage = manualOverrideBlockedPkg,
            ),
        )
        val targetPkg = (decision as? AutoSourceSelectionPolicy.Decision.AutoSelect)?.packageName ?: return
        if (pendingAutoResolvePkg == targetPkg) return
        pendingAutoResolvePkg = targetPkg

        val labelHint = cachedLaunchableApps.firstOrNull { it.packageName == targetPkg }?.label
            ?: runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(targetPkg, 0)).toString()
            }.getOrDefault(targetPkg)

        Thread {
            val approvedShared = store.loadSharedUidConsent(targetPkg)
            val resolver = CaptureTargetResolver(AndroidPackageIdentityLookup(this))
            val result = resolver.resolveForCapture(targetPkg, approvedSharedUidPackages = approvedShared)
            main.post {
                if (pendingAutoResolvePkg == targetPkg) pendingAutoResolvePkg = null
                if (CastService.running.get() || castRequested || isGlobalMedia() ||
                    !settingsStore.autoDetectAudioSource) return@post
                val stillCandidate = latestSessionSnapshots.any { it.packageName == targetPkg } ||
                    nowPlaying.sourcePackage == targetPkg
                if (!stillCandidate) return@post
                if (result is CaptureTargetResult.Ok) {
                    store.saveSelection(
                        TargetAppSelection(
                            packageName = result.packageName,
                            label = labelHint,
                            signingCertSha256 = result.signingCertSha256,
                        ),
                    )
                    selectedPackage = result.packageName
                    selectedLabel = labelHint
                    selectedCert = result.signingCertSha256
                    currentSelectionAutoDetected = true
                    lastGrantSession = null
                    refreshTargetFromStore()
                }
            }
        }.start()
    }

    private fun applyQuickChipBackground(chip: View, isCurrent: Boolean, dragging: Boolean) {
        val bgColor = if (isCurrent) palette.rowSelectedBg else palette.controlSurface
        val borderColor = when {
            dragging -> palette.accent
            isCurrent -> palette.rowSelectedBorder
            else -> palette.panelBorder
        }
        val strokeW = if (dragging) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1)
        chip.background = UiComponents.rippleSurface(
            fillColor = bgColor,
            radiusPx = dpf(999f),
            rippleColor = if (isCurrent) palette.rippleOnSelected else palette.ripple,
            strokeColor = borderColor,
            strokeWidthPx = strokeW,
        )
    }

    private fun renderQuickSwitchRow() {
        if (!::quickSwitchRow.isInitialized) return
        quickChipDragController?.cancel()
        quickChipSelectedFlags.clear()
        quickSwitchRow.removeAllViews()
        if (isGlobalMedia()) {
            quickSwitchRow.visibility = View.GONE
            return
        }
        val useFavorites = store.hasInitializedFavoriteSources()
        val candidates = if (useFavorites) {
            LaunchableAppCatalog.quickSwitchCandidatesFromFavorites(
                apps = cachedLaunchableApps,
                favoriteSources = favoriteSources,
                currentPackage = selectedPackage.takeIf { it.isNotBlank() },
                limit = favoriteSources.size.coerceAtLeast(4),
                selfPackage = packageName,
            )
        } else {
            LaunchableAppCatalog.quickSwitchCandidates(
                apps = cachedLaunchableApps,
                recentPackages = store.loadRecentSelections().map { it.packageName },
                currentPackage = selectedPackage.takeIf { it.isNotBlank() },
                limit = 4,
                selfPackage = packageName,
            )
        }
        if (candidates.isEmpty()) {
            quickSwitchRow.visibility = View.GONE
            return
        }
        quickSwitchRow.visibility = View.VISIBLE
        val favoritePkgSet = if (useFavorites) favoriteSources.map { it.packageName }.toSet() else emptySet()
        candidates.forEach { app ->
            val isCurrent = app.packageName == selectedPackage
            val txtColor = if (isCurrent) palette.onSelectedPrimary else palette.textPrimary
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9), dp(5), dp(11), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(8) }
                isClickable = true
                isFocusable = true
                if (useFavorites && app.packageName in favoritePkgSet) {
                    tag = app.packageName
                }
                setOnClickListener { quickSelectApp(app) }
            }
            quickChipSelectedFlags[chip] = isCurrent
            applyQuickChipBackground(chip, isCurrent = isCurrent, dragging = false)
            val icon = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) }
                setColorFilter(txtColor)
            }
            UiIconCache.bindAppIcon(this, icon, app.packageName)
            val label = TextView(this).apply {
                text = app.label
                textSize = 12f
                setTypeface(null, if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(txtColor)
            }
            chip.addView(icon)
            chip.addView(label)
            quickSwitchRow.addView(chip)
        }
    }

    private fun quickSelectApp(app: LaunchableApp) {
        if (app.packageName == selectedPackage && settingsStore.sourceMode != "silent") {
            return
        }
        Thread {
            val approvedShared = store.loadSharedUidConsent(app.packageName)
            val resolver = CaptureTargetResolver(AndroidPackageIdentityLookup(this))
            when (val r = resolver.resolveForCapture(app.packageName, approvedSharedUidPackages = approvedShared)) {
                is CaptureTargetResult.Fail -> main.post {
                    if (r.reason == com.cozyting.app.capture.CaptureFailReason.SHARED_UID && r.sharedPackages.size > 1) {
                        runCatching { sharedUidConsentDialog?.dismiss() }
                        sharedUidConsentDialog = com.cozyting.app.ui.SharedUidConsentDialog.show(
                            activity = this,
                            palette = palette,
                            targetLabel = app.label,
                            targetPackage = app.packageName,
                            sharedPackages = r.sharedPackages,
                            onAllow = {
                                store.saveSharedUidConsent(app.packageName, r.sharedPackages)
                                quickSelectApp(app)
                            },
                            onDismissed = { sharedUidConsentDialog = null },
                        )
                    } else {
                        showActionAlert(r.localizedMessage(this))
                    }
                }
                is CaptureTargetResult.Ok -> {
                    val sel = TargetAppSelection(
                        packageName = r.packageName,
                        label = app.label,
                        signingCertSha256 = r.signingCertSha256,
                    )
                    main.post {
                        applyManualTargetSelection(sel)
                    }
                }
            }
        }.start()
    }

    private fun applyManualTargetSelection(selection: TargetAppSelection) {
        if (isGlobalMedia()) return
        val action = ManualSourceSwitchPolicy.decide(
            ManualSourceSwitchPolicy.Input(
                serviceRunning = CastService.running.get(),
                activeServiceSource = CastService.source,
                activeScopeMode = CastService.activeScopeMode,
                activeTargetPackage = CastService.targetPackage,
                pickedPackage = selection.packageName,
            ),
        )
        manualOverrideBlockedPkg = nowPlaying.sourcePackage?.takeIf {
            it.isNotBlank() && it != selection.packageName
        }
        settingsStore.sourceMode = "app"
        when (action) {
            ManualSourceSwitchPolicy.Action.HOT_SWITCH_IN_CAST -> {
                // 单 App 投送中热切源：不提前覆盖 store，待 CastService 热切成功后统一落盘，
                // 避免系统限制热切失败回滚原音源时主界面与实际捕获不一致。
                lastGrantSession = null
                service(CastService.ACTION_SWITCH_SOURCE) {
                    putExtra(CastService.EXTRA_TARGET_PACKAGE, selection.packageName)
                    putExtra(CastService.EXTRA_TARGET_LABEL, selection.label)
                    putExtra(CastService.EXTRA_MANUAL_OVERRIDE_BLOCKED_PKG, manualOverrideBlockedPkg.orEmpty())
                }
                showTransientStatus(getString(R.string.main_status_switching_source, selection.label))
                renderQuickSwitchRow()
            }
            ManualSourceSwitchPolicy.Action.KEEP_ACTIVE_TARGET -> {
                // 点选当前已在投送的同一个 App：不断线、不重复重建采集后端。
                CastService.targetAutoDetected = false
                currentSelectionAutoDetected = false
                selectedPackage = selection.packageName
                selectedLabel = selection.label
                selectedCert = selection.signingCertSha256
                store.saveSelection(selection)
                refreshTargetFromStore()
                if (lastStatusKind == StatusBannerKind.WARNING_ALERT ||
                    lastStatusKind == StatusBannerKind.ACTION_ALERT
                ) {
                    clearStatusBanner()
                }
            }
            ManualSourceSwitchPolicy.Action.PERSIST_SELECTION_ONLY -> {
                selectedPackage = selection.packageName
                selectedLabel = selection.label
                selectedCert = selection.signingCertSha256
                currentSelectionAutoDetected = false
                store.saveSelection(selection)
                lastGrantSession = null
                refreshTargetFromStore()
                if (lastStatusKind == StatusBannerKind.WARNING_ALERT ||
                    lastStatusKind == StatusBannerKind.ACTION_ALERT
                ) {
                    clearStatusBanner()
                }
            }
        }
    }

    private fun openAppPicker() {
        if (isGlobalMedia()) return
        // 进入「常用音源与选择」页仅管理名单或切换目标，不中断当前投送；
        // 若用户选定新音源返回，由 onActivityResult(REQ_APP_PICKER) 走不断线热切换。
        startActivityForResult(Intent(this, AppPickerActivity::class.java), REQ_APP_PICKER)
    }

    private fun localIp(): String {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION") val ip = wm.connectionInfo.ipAddress
        return if (ip == 0) "0.0.0.0" else "${ip and 0xff}.${ip shr 8 and 0xff}.${ip shr 16 and 0xff}.${ip shr 24 and 0xff}"
    }

    private fun discover(forceRefreshNames: Boolean = false) {
        if (discovering) return
        discovering = true
        startRefreshSpinner()
        val cachedJson = deviceStore.loadRawJson()
        Thread {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wm.createMulticastLock("miplay-mdns").apply { setReferenceCounted(false); acquire() }
            val r = try {
                NativeBridge.discoverJsonEx(localIp(), 3000, cachedJson, forceRefreshNames)
            } finally {
                lock.release()
            }
            AppLog.i(CastService.TAG, "discoverJsonEx(force=$forceRefreshNames): " + SpeakerLabels.forLog(r))
            main.post {
                discovering = false
                stopRefreshSpinner()
                val parsed = CastRouteSelection.parseDiscoverJsonResult(r)
                if (parsed == null || parsed.error != null) {
                    if (!CastService.running.get() || stopRequested) {
                        showAlertStatus(getString(R.string.main_err_discover_failed))
                    }
                    return@post
                }
                parsed.rows.forEach { row ->
                    if (row.logLine.isNotBlank()) AppLog.i(CastService.TAG, row.logLine)
                }
                // A metadata reply can arrive while mDNS is waiting. Do not
                // allow that older scan to undo a live rename or lose a key.
                val current = deviceStore.loadDevices().associateBy { it.id }
                val keepLatest = cachedJson != deviceStore.loadRawJson()
                fun merge(d: CastRouteSelection.Device): CastRouteSelection.Device {
                    val old = current[d.id] ?: return d
                    if (SpeakerLabels.conflict(old.deviceKey, d.deviceKey)) return d
                    return if (keepLatest || (!d.nameFromDeviceInfo && old.nameFromDeviceInfo))
                        d.copy(name=old.name,roomName=old.roomName,deviceKey=old.deviceKey,
                            nameFromDeviceInfo=old.nameFromDeviceInfo,roomInfoQueried=old.roomInfoQueried)
                    else d.copy(deviceKey=d.deviceKey.ifEmpty { old.deviceKey })
                }
                val replaced = parsed.merged.filter { d ->
                    SpeakerLabels.conflict(current[d.id]?.deviceKey.orEmpty(), d.deviceKey)
                }.map { it.id }.toSet()
                if (replaced.isNotEmpty()) {
                    settingsStore.saveSpeakerVolumes(settingsStore.loadSpeakerVolumes() - replaced)
                    settingsStore.roomBalance = null
                    replaced.forEach { DeskLink.setTrim(this, it, 0) }
                    lastSelectedSpeakerIds = lastSelectedSpeakerIds.filterNot { it in replaced }
                    deviceStore.saveLastSelectedSpeakerIds(lastSelectedSpeakerIds)
                }
                val mergedDevices = parsed.merged.map(::merge)
                deviceStore.saveDevices(parsed.cacheable.map(::merge))
                val prevVisible = CastRouteSelection.filterVisibleDevices(
                    routeState.devices,
                    settingsStore.showAllDiscovered,
                )
                var next = CastRouteSelection.mergeDiscovered(routeState, mergedDevices)
                next = next.copy(
                    devices = CastRouteSelection.prioritizeDevices(next.devices, lastSelectedSpeakerIds),
                )
                if (CastService.running.get() && !stopRequested) {
                    val activeIps = CastService.activeReceiverIps()
                    if (activeIps.isNotEmpty()) {
                        next = CastRouteSelection.syncActiveSpeakers(next, activeIps)
                    }
                }
                val hadPendingIps = !pendingIps.isNullOrEmpty()
                pendingIps?.forEach { ip ->
                    if (next.devices.any { it.id == ip && it.castable }) {
                        next = CastRouteSelection.setSpeakerChecked(next, ip, true).state
                    }
                }
                pendingIps = null
                lastDiscoverCompletedAtMs = System.currentTimeMillis()
                routeState = next
                val nextVisible = CastRouteSelection.filterVisibleDevices(
                    next.devices,
                    settingsStore.showAllDiscovered,
                )
                val castableSinks = nextVisible.count { it.isCastSink && it.castable }
                if (::deviceCountView.isInitialized) {
                    deviceCountView.display(castableSinks)
                }
                val listChanged = hadPendingIps ||
                    prevVisible != nextVisible ||
                    (::deviceList.isInitialized && deviceList.childCount != nextVisible.size)
                if (listChanged) {
                    if (draggingSpeakerVolume) {
                        pendingDeviceListRender = true
                    } else {
                        renderDevices()
                    }
                } else {
                    val stats = runCatching { JSONObject(CastService.lastStats) }.getOrNull()
                    updateLatencyAndSubtitleIndicators(stats)
                    updateHeaderStatusPill()
                }
                val foundCount = parsed.rows.size
                if (!CastService.running.get() || stopRequested) {
                    if (foundCount == 0 && next.devices.none { it.isCastSink }) {
                        showAlertStatus(getString(R.string.main_err_no_speakers_found))
                    } else if (lastStatusKind == StatusBannerKind.WARNING_ALERT) {
                        clearStatusBanner()
                    }
                }
            }
        }.start()
    }

    private fun handleAutomation(i: Intent?) {
        i ?: return
        i.getStringExtra("ips")?.let {
            pendingIps = it.split(',').map { s -> s.trim() }.filter { s -> s.isNotEmpty() }.toSet()
        }
        when (i.getStringExtra("source")) {
            "app", "system" -> settingsStore.sourceMode = "app"
            "silent" -> settingsStore.sourceMode = "silent"
        }
        i.getStringExtra("target_package")?.let { pkg ->
            selectedPackage = pkg
            selectedLabel = i.getStringExtra("target_label") ?: pkg
            selectedCert = i.getStringExtra("target_cert").orEmpty()
            refreshTargetFromStore()
        }
        AuthModeResolve.fromIntent(i)?.let { settingsStore.authMode = it }
        i.getStringExtra("ref")?.let { r ->
            settingsStore.refFunction = if (r == "自动") "" else r
        }
        if (i.getBooleanExtra("discover", false)) discover()
        if (i.getBooleanExtra("stop", false)) {
            castRequested = false
            stopRequested = true
            pendingStart = null
            stopCast(CastService.STOP_SOURCE_AUTOMATION)
            routeState = CastRouteSelection.selectThisDevice(routeState).state
            renderDevices()
            clearStatusBanner()
        }
        if (i.getBooleanExtra("pause", false)) service(CastService.ACTION_PAUSE)
        if (i.getBooleanExtra("resume", false)) service(CastService.ACTION_RESUME)
        i.getStringExtra("add")?.let { ip ->
            val t = CastRouteSelection.setSpeakerChecked(routeState, ip, true)
            routeState = t.state
            renderDevices()
            applyEffects(t.effects)
        }
        i.getStringExtra("remove")?.let { ip ->
            val t = CastRouteSelection.setSpeakerChecked(routeState, ip, false)
            routeState = t.state
            renderDevices()
            applyEffects(t.effects)
        }
        if (i.hasExtra("set_volume")) setVolume(i.getStringExtra("ip").orEmpty(), i.getIntExtra("set_volume", 0))
        if (i.getBooleanExtra("autostart", false)) {
            val want = pendingIps
            if (!want.isNullOrEmpty()) {
                discover()
                main.postDelayed({
                    var s = routeState
                    want.forEach { ip ->
                        if (s.devices.none { it.id == ip }) {
                            s = CastRouteSelection.mergeDiscovered(
                                s,
                                s.devices.filter { it.kind != Kind.THIS_DEVICE } +
                                    CastRouteSelection.Device(
                                        ip,
                                        ip,
                                        Kind.SPEAKER,
                                        true,
                                        protocol = CastProtocol.MIPLAY,
                                    ),
                            )
                        }
                        val t = CastRouteSelection.setSpeakerChecked(s, ip, true)
                        s = t.state
                        routeState = s
                        renderDevices()
                        applyEffects(t.effects)
                    }
                }, 3500)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        suppressNextResumeAutoDiscover = true
        when (requestCode) {
            REQ_PROJECTION -> {
                val p = pendingStart ?: return
                pendingStart = null
                if (resultCode != RESULT_OK || data == null) {
                    castRequested = false
                    showTransientStatus(getString(R.string.main_status_projection_cancelled))
                    routeState = CastRouteSelection.selectThisDevice(routeState).state
                    renderDevices()
                    lastGrantSession = null
                    return
                }
                val currentIps = routeState.selectedSpeakerIds
                if (currentIps.isEmpty()) {
                    castRequested = false
                    clearStatusBanner()
                    routeState = CastRouteSelection.selectThisDevice(routeState).state
                    renderDevices()
                    lastGrantSession = null
                    return
                }
                p.putExtra(CastService.EXTRA_IPS, currentIps.joinToString(","))
                castRequested = true
                CastService.primeConnectingReceivers(currentIps)
                updateLatencyAndSubtitleIndicators(runCatching { JSONObject(CastService.lastStats) }.getOrNull())
                updateHeaderStatusPill()
                clearStatusBanner()
                startForegroundService(
                    p.putExtra(CastService.EXTRA_PROJ_CODE, resultCode)
                        .putExtra(CastService.EXTRA_PROJ_DATA, data),
                )
            }
            CaptureScopeUi.PICK_FOR_SINGLE -> {
                if (resultCode == RESULT_OK) changeHomeScope(CaptureScopeMode.SINGLE_APP)
            }
            REQ_APP_PICKER -> {
                if (store.hasInitializedFavoriteSources()) {
                    favoriteSources = store.loadFavoriteSources()
                }
                if (resultCode != RESULT_OK || data == null) {
                    renderQuickSwitchRow()
                    maybeAutoSelectFromNowPlaying()
                    return
                }
                val pickedPkg = data.getStringExtra(AppPickerActivity.EXTRA_PACKAGE).orEmpty()
                val pickedLabel = data.getStringExtra(AppPickerActivity.EXTRA_LABEL).orEmpty()
                val pickedCert = data.getStringExtra(AppPickerActivity.EXTRA_CERT).orEmpty()
                if (pickedPkg.isBlank()) {
                    renderQuickSwitchRow()
                    return
                }
                applyManualTargetSelection(
                    TargetAppSelection(
                        packageName = pickedPkg,
                        label = pickedLabel.ifBlank { pickedPkg },
                        signingCertSha256 = pickedCert,
                    ),
                )
            }
            REQ_SETTINGS -> {
                if (data?.getBooleanExtra(SettingsActivity.EXTRA_DEVICES_CHANGED, false) == true) {
                    val saved = deviceStore.loadDevices()
                    val merged = CastRouteSelection.mergeDiscovered(routeState, saved)
                    routeState = merged.copy(
                        devices = CastRouteSelection.prioritizeDevices(merged.devices, lastSelectedSpeakerIds),
                    )
                    renderDevices()
                }
                if (data?.getBooleanExtra(SettingsActivity.EXTRA_TRIGGER_DISCOVER, false) == true) {
                    discover(forceRefreshNames = true)
                }
            }
        }
    }

    private fun service(action: String, extra: Intent.() -> Unit = {}) {
        startService(Intent(this, CastService::class.java).setAction(action).apply(extra))
    }

    private fun stopCast(source: String = CastService.STOP_SOURCE_MAIN_UI) = service(CastService.ACTION_STOP) {
        putExtra(CastService.EXTRA_STOP_SOURCE, source)
    }

    private fun setVolume(ip: String, v: Int, confirmed: Boolean = false) = service(CastService.ACTION_VOLUME) {
        putExtra(CastService.EXTRA_VOLUME, v)
        putExtra(CastService.EXTRA_VOLUME_CONFIRMED, confirmed)
        if (ip.isNotEmpty()) putExtra(CastService.EXTRA_IP, ip)
    }

    private fun volumeWarningColor(onSelectedRow: Boolean): Int =
        if (onSelectedRow && !palette.isDark) Color.rgb(217, 119, 6) else palette.statusWarning

    private fun applyMasterVolumeVisual(value: Int) {
        if (!::volumeBar.isInitialized || !::volumePctView.isInitialized) return
        val policy = settingsStore.volumeGuardPolicy()
        val clamped = value.coerceIn(0, 100)
        val warning = VolumeSafetyGuard.isInHighVolumeZone(policy, clamped)
        volumeBar.updateGuardVisual(warning = warning)
        volumePctView.text = "$clamped%"
        volumePctView.setTextColor(
            if (warning) volumeWarningColor(onSelectedRow = false) else palette.textSecondary,
        )
    }

    private fun applySpeakerVolumeVisual(deviceId: String, value: Int) {
        val views = speakerVolumeViews[deviceId] ?: return
        val policy = settingsStore.volumeGuardPolicy()
        val clamped = value.coerceIn(0, 100)
        val warning = VolumeSafetyGuard.isInHighVolumeZone(policy, clamped)
        views.first.updateGuardVisual(warning = warning)
        views.second.text = "$clamped%"
        views.second.setTextColor(
            if (warning) volumeWarningColor(onSelectedRow = true) else palette.speakerSecondary,
        )
    }

    private fun refreshAllVolumeGuardVisuals() {
        applyMasterVolumeVisual(masterVolume)
        speakerVolumeViews.keys.forEach { id ->
            val v = speakerVolume[id] ?: masterVolume
            applySpeakerVolumeVisual(id, v)
        }
    }

    private fun revertMasterVolumeVisuals() {
        if (::volumeBar.isInitialized) {
            volumeBar.progress = masterVolume
        }
        applyMasterVolumeVisual(masterVolume)
        volumeIds().forEach { id ->
            val prev = speakerVolume[id] ?: masterVolume
            speakerVolumeViews[id]?.first?.progress = prev
            applySpeakerVolumeVisual(id, prev)
        }
    }

    private fun commitMasterVolume(target: Int, confirmed: Boolean) {
        val plan = volumePlan(target)
        val remote = desktopOutput
        if (remote && (plan.levels.isEmpty() || !DeskLink.roomVolume("",plan.volume))) {
            revertMasterVolumeVisuals()
            return
        }
        masterVolume = plan.volume
        speakerVolume.putAll(plan.levels)
        masterVolumeConfirmedHigh = VolumeSafetyGuard.isInHighVolumeZone(settingsStore.volumeGuardPolicy(), masterVolume) &&
            (confirmed || masterVolumeConfirmedHigh)
        if (!BuildConfig.IS_ACCEPTANCE) {
            settingsStore.saveMasterVolume(masterVolume)
            settingsStore.saveSpeakerVolumes(settingsStore.loadSpeakerVolumes()+plan.levels)
            settingsStore.roomBalance = plan.origin
        }
        revertMasterVolumeVisuals()
        if (!remote && (CastService.running.get() || castRequested)) {
            CastService.markVolumePending()
            startService(
                Intent(this, CastService::class.java).setAction(CastService.ACTION_VOLUME)
                    .putExtra(CastService.EXTRA_VOLUME, masterVolume)
                    .putExtra(CastService.EXTRA_SPEAKER_VOLUMES, JSONObject(plan.levels).toString())
                    .putExtra(CastService.EXTRA_VOLUME_CONFIRMED, confirmed),
            )
            QuickSettingsTileCompat.requestListeningState(this)
        }
    }

    private fun revertSpeakerVolumeVisual(deviceId: String) {
        val prev = speakerVolume[deviceId] ?: masterVolume
        speakerVolumeViews[deviceId]?.first?.progress = prev
        applySpeakerVolumeVisual(deviceId, prev)
    }

    private fun commitSpeakerVolume(deviceId: String, target: Int, confirmed: Boolean) {
        val clamped = target.coerceIn(0, 100)
        val remote=desktopOutput
        if (remote && (deviceId !in volumeIds() || !DeskLink.roomVolume(deviceId,clamped))) {
            revertSpeakerVolumeVisual(deviceId)
            return
        }
        speakerVolume[deviceId] = clamped
        if (!BuildConfig.IS_ACCEPTANCE) {
            settingsStore.saveSpeakerVolume(deviceId, clamped)
            settingsStore.roomBalance=null
        }
        speakerVolumeViews[deviceId]?.first?.progress = clamped
        applySpeakerVolumeVisual(deviceId, clamped)
        if (!remote && (CastService.running.get() || castRequested)) {
            CastService.markVolumePending()
            setVolume(deviceId, clamped, confirmed = confirmed)
        }
    }

    private fun handleMasterVolumeReleased(target: Int) {
        val policy = settingsStore.volumeGuardPolicy()
        val levels=roomLevels()
        val plan=volumePlan(target)
        val decision=if(plan.requiresConfirmation(policy,masterVolume,levels))
            VolumeSafetyGuard.Decision.RequireConfirm(masterVolume,plan.volume,policy.normalizedSafeLimit)
            else VolumeSafetyGuard.evaluateGroup(policy, masterVolume, levels.values, target)
        when (decision) {
            is VolumeSafetyGuard.Decision.Allow -> commitMasterVolume(decision.volume, confirmed = false)
            is VolumeSafetyGuard.Decision.RequireConfirm -> {
                revertMasterVolumeVisuals()
                showVolumeConfirmDialog(
                    speakerName = null,
                    currentVolume = decision.currentVolume,
                    targetVolume = decision.targetVolume,
                    safeLimit = decision.safeLimit,
                ) {
                    commitMasterVolume(decision.targetVolume, confirmed = true)
                }
            }
        }
    }

    private fun handleSpeakerVolumeReleased(deviceId: String, deviceName: String, target: Int) {
        val policy = settingsStore.volumeGuardPolicy()
        val current = speakerVolume[deviceId] ?: masterVolume
        when (val decision = VolumeSafetyGuard.evaluateSingle(policy, current, target)) {
            is VolumeSafetyGuard.Decision.Allow -> commitSpeakerVolume(deviceId, decision.volume, confirmed = false)
            is VolumeSafetyGuard.Decision.RequireConfirm -> {
                revertSpeakerVolumeVisual(deviceId)
                showVolumeConfirmDialog(
                    speakerName = deviceName,
                    currentVolume = decision.currentVolume,
                    targetVolume = decision.targetVolume,
                    safeLimit = decision.safeLimit,
                ) {
                    commitSpeakerVolume(deviceId, decision.targetVolume, confirmed = true)
                }
            }
        }
    }

    private fun showVolumeConfirmDialog(
        speakerName: String?,
        currentVolume: Int,
        targetVolume: Int,
        safeLimit: Int,
        onConfirm: () -> Unit,
    ) {
        if (isFinishing || isDestroyed) return
        runCatching { volumeConfirmDialog?.dismiss() }
        val msg = if (speakerName.isNullOrBlank()) {
            getString(R.string.volume_guard_msg_master, currentVolume, targetVolume)
        } else {
            getString(R.string.volume_guard_msg_speaker, speakerName, currentVolume, targetVolume)
        }
        volumeConfirmDialog = UiComponents.showStyleBDialog(
            activity = this,
            palette = palette,
            title = getString(R.string.volume_guard_title, safeLimit),
            message = msg,
            primaryLabel = getString(R.string.volume_guard_keep, currentVolume),
            onPrimary = {},
            secondaryLabel = getString(R.string.volume_guard_confirm, targetVolume),
            onSecondary = onConfirm,
            onDismissed = { volumeConfirmDialog = null },
        )
    }

    internal fun triggerMasterVolumeChangeForTest(target: Int): Dialog? {
        handleMasterVolumeReleased(target)
        return volumeConfirmDialog?.takeIf { it.isShowing }
    }

    internal fun triggerSpeakerVolumeChangeForTest(deviceId: String, deviceName: String, target: Int): Dialog? {
        handleSpeakerVolumeReleased(deviceId, deviceName, target)
        return volumeConfirmDialog?.takeIf { it.isShowing }
    }

    internal fun currentMasterVolumeForTest(): Int = masterVolume

    internal fun currentSpeakerVolumeForTest(deviceId: String): Int? = speakerVolume[deviceId]

    private fun retrySpeaker(ip: String, name: String) {
        val peer = DeskLink.state
        val sent = if (DeskLink.relay || DeskLink.desktopOnly) {
            val id = peer.optString("muteSession")
            DeskLink.canControl && DeskLink.pcLive && !peer.optBoolean("busy") &&
                peer.optInt("retryReceiverV") == 1 && id.isNotEmpty() &&
                DeskLink.send(packet("retryReceiver", "id" to ip, "sessionId" to id))
        } else {
            CastService.retryDirect?.invoke(ip, CastService.speakerGate.id) == true
        }
        val message = if (sent) getString(R.string.retry_device_started, name)
            else getString(R.string.retry_device_busy)
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun updateLatencyAndSubtitleIndicators(localStats: JSONObject?) {
        val remote = DeskLink.pcLive && (DeskLink.relay || DeskLink.desktopOnly)
        val stats = if (remote) JSONObject(DeskLink.desktopStats()) else localStats
        val failed = !remote && CastService.lastFailMessage.isNotBlank()
        val isCasting = remote || (CastService.running.get() && !stopRequested) || castRequested
        val receivers = stats?.optJSONArray("receivers")
        latencyIndicators.forEach { (deviceId, views) ->
            val device = routeState.devices.firstOrNull { it.id == deviceId }
            val selected = device?.selected == true
            val receiverObj = if (receivers != null) {
                (0 until receivers.length())
                    .mapNotNull(receivers::optJSONObject)
                    .firstOrNull { it.optString("ip") == deviceId }
            } else {
                null
            }
            val uiState = receiverObj?.optString("ui_state", "").orEmpty().lowercase()
            val active = isCasting && receiverObj != null
            val stalled = active && receiverObj?.optBoolean("restart_suggested") == true
            val retrying = active && (receiverObj?.optInt("reverse_timeouts") ?: 0) > 0
            val canRetry = active && if (remote) DeskLink.canControl && DeskLink.state.optInt("retryReceiverV") == 1
                else !DeskLink.relay && CastService.running.get() && deviceId in CastService.activeReceiverIps()
            speakerRetries[deviceId]?.let { views ->
                if (views.action.isClickable != canRetry) {
                    views.action.isFocusable = canRetry
                    views.action.contentDescription = if (canRetry) views.menuDescription else null
                    views.action.tooltipText = if (canRetry) getString(R.string.retry_action) else null
                    views.action.background = if (canRetry)
                        UiComponents.rippleSurface(0, dpf(9f), palette.ripple) else null
                    views.action.isClickable = canRetry
                }
                val warning = stalled || uiState == "error" || retrying
                val dot = when {
                    !active -> null
                    warning || uiState == "reconnecting" -> palette.statusWarning
                    uiState == "streaming" -> palette.statusSuccess
                    else -> palette.textTertiary
                }
                if (dot != views.dotColor) {
                    views.dotColor = dot
                    if (dot == null) {
                        ProtocolBadge.bindWithTint(views.badge,device?.protocol,views.idleTint)
                        if (views.badge.visibility == View.GONE) views.badge.visibility = View.INVISIBLE
                    } else {
                        val spot = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            setColor(dot)
                        }
                        views.badge.apply {
                            imageTintList = null
                            contentDescription = null
                            setImageDrawable(android.graphics.drawable.InsetDrawable(spot,dp(4)))
                            visibility = View.VISIBLE
                        }
                    }
                }
                val color = if (warning) palette.statusWarning else views.tint
                views.icon.setColorFilter(color)
                views.advice.visibility = if (stalled) View.VISIBLE else View.GONE
            }
            speakerSubtitles[deviceId]?.let { sub ->
                if (device != null && device.castable) {
                    sub.text = when {
                        stalled -> getString(R.string.retry_device_timeout)
                        retrying -> getString(R.string.retry_device_auto)
                        !isCasting || (!selected && !active) -> device.id
                        uiState == "reconnecting" -> getString(R.string.main_device_reconnecting, device.id)
                        uiState == "error" -> getString(R.string.main_device_error, device.id)
                        uiState == "streaming" -> getString(R.string.main_device_streaming, device.id)
                        else -> getString(R.string.main_device_connecting, device.id)
                    }
                }
            }
            when (
                val indicator = LatencyDisplay.receiverIndicator(
                    stats = stats,
                    deviceId = deviceId,
                    selected = selected,
                    casting = isCasting,
                    failed = failed,
                )
            ) {
                LatencyDisplay.ReceiverIndicator.Hidden -> views.container.visibility = View.GONE
                LatencyDisplay.ReceiverIndicator.Loading -> {
                    views.container.visibility = View.VISIBLE
                    views.spinner.visibility = View.VISIBLE
                    views.unit.visibility = View.VISIBLE
                    views.value.text = ""
                }
                is LatencyDisplay.ReceiverIndicator.Value -> {
                    views.container.visibility = View.VISIBLE
                    views.spinner.visibility = View.GONE
                    views.unit.visibility = View.GONE
                    views.value.text = LatencyDisplay.formatReceiverValue(indicator.milliseconds)
                }
            }
        }
    }

    /** 仅用于 JVM 截图预览单测注入确定性 UI 状态，不触发网络扫描或原生音频捕获。 */
    internal fun applyUiPreviewStateForTest(
        isDark: Boolean,
        previewNowPlaying: NowPlayingInfo,
        previewDevices: List<CastRouteSelection.Device>,
        previewSelectedSpeakerIds: Set<String> = emptySet(),
        previewLaunchableApps: List<com.cozyting.app.capture.LaunchableApp> = emptyList(),
        previewFavoriteSources: List<FavoriteAudioSource>? = null,
        previewSelectedPackage: String = "",
        previewSelectedLabel: String = "",
        previewAutoDetected: Boolean = false,
        previewMasterVolume: Int = 46,
        previewSpeakerVolumes: Map<String, Int> = emptyMap(),
        previewCasting: Boolean = false,
        previewStats: JSONObject? = null,
        previewStatusText: String = "",
    ) {
        main.removeCallbacks(refreshRunnable)
        stopRefreshSpinner()
        nowPlayingTracker?.stop()
        settingsStore.themeMode = if (isDark) ThemeMode.DARK else ThemeMode.LIGHT
        if (previewFavoriteSources != null) {
            store.saveFavoriteSources(previewFavoriteSources)
            favoriteSources = previewFavoriteSources
        } else {
            favoriteSources = emptyList()
        }
        if (previewSelectedPackage.isNotBlank()) {
            store.saveSelection(
                com.cozyting.app.capture.TargetAppSelection(
                    packageName = previewSelectedPackage,
                    label = previewSelectedLabel.ifBlank { previewSelectedPackage },
                    signingCertSha256 = "preview-cert",
                ),
            )
        } else {
            store.clearSelection()
        }
        selectedPackage = previewSelectedPackage
        selectedLabel = previewSelectedLabel
        currentSelectionAutoDetected = previewAutoDetected
        cachedLaunchableApps = previewLaunchableApps
        masterVolume = previewMasterVolume.coerceIn(0, 100)
        speakerVolume.clear()
        speakerVolume.putAll(previewSpeakerVolumes)
        castRequested = previewCasting
        stopRequested = false
        wasServiceRunning = previewCasting
        CastService.running.set(previewCasting)
        CastService.setActiveReceiverIps(if (previewCasting) previewSelectedSpeakerIds else emptySet())
        CastService.lastFailMessage = ""
        CastService.lastStats = previewStats?.toString().orEmpty()
        nowPlaying = previewNowPlaying
        nowPlayingUpdatedAtMs = System.currentTimeMillis()
        var nextRoute = CastRouteSelection.initial(previewDevices)
        previewSelectedSpeakerIds.forEach { speakerId ->
            nextRoute = CastRouteSelection.setSpeakerChecked(nextRoute, speakerId, true).state
        }
        routeState = nextRoute
        lastStatusMessage = ""
        lastStatusKind = StatusBannerKind.HIDDEN
        buildUi()
        updateLatencyAndSubtitleIndicators(previewStats)
        updateHeaderStatusPill()
        if (previewStatusText.contains("异常") || previewStatusText.contains("失败") || previewStatusText.contains("未授予")) {
            showAlertStatus(previewStatusText)
        }
    }
}
