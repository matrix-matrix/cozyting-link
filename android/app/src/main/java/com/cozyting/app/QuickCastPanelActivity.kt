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
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.cozyting.app.capture.CaptureEngineCapabilities
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.capture.PrefsTargetAppStore
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.WirelessDebugGuideActivity
import com.cozyting.app.cast.CastRouteSelection
import com.cozyting.app.cast.CastStartRequest
import com.cozyting.app.cast.InlineCast
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.OutputChoice
import com.cozyting.app.link.RouteControls
import com.cozyting.app.link.addOutputChoices
import com.cozyting.app.cast.CastRouteSelection.Effect
import com.cozyting.app.cast.CastRouteSelection.Kind
import com.cozyting.app.cast.NowPlayingInfo
import com.cozyting.app.cast.NowPlayingTracker
import com.cozyting.app.cast.PrefsDiscoveredDeviceStore
import com.cozyting.app.cast.ProtocolBadge
import com.cozyting.app.compat.AcceptanceAudioDefaults
import com.cozyting.app.compat.QuickSettingsTileCompat
import com.cozyting.app.diag.AppLog
import com.cozyting.app.ui.AppLocaleManager
import com.cozyting.app.ui.HardwareVolumeKeyController
import com.cozyting.app.ui.NowPlayingCardController
import com.cozyting.app.ui.PrefsCastSettingsStore
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette
import com.cozyting.app.ui.VolumeSafetyGuard
import com.cozyting.app.cast.RoomBalance
import org.json.JSONObject
import java.util.UUID

/**
 * 快捷悬浮控制卡（由控制中心磁贴 [CastTileService] 或投送通知栏直达）：
 * - 独立透明任务栈（`taskAffinity=""` + `excludeFromRecents="true"`），点空白处或返回键即关闭，不打断原 App；
 * - 与 [MainActivity] 1:1 共享 [NowPlayingCardController]、总音量行、输出设备样式 B 列表与 [CastService] 状态。
 */
class QuickCastPanelActivity : Activity() {
    companion object {
        private const val REQ_PERMS = 51
        private const val REQ_PROJECTION = 52
        private const val REQ_APP_PICKER = 53
        private const val ALERT_DURATION_MS = 5_000L

        fun createLaunchIntent(context: Context): Intent =
            Intent(context, QuickCastPanelActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
    }

    private data class LatencyIndicatorViews(
        val container: LinearLayout,
        val value: TextView,
        val spinner: ProgressBar,
        val unit: TextView,
    )

    private val main = Handler(Looper.getMainLooper())
    private lateinit var targetStore: PrefsTargetAppStore
    private lateinit var deviceStore: PrefsDiscoveredDeviceStore
    private lateinit var settingsStore: PrefsCastSettingsStore
    private lateinit var routeState: CastRouteSelection.State
    private lateinit var palette: UiPalette

    private lateinit var scrimView: FrameLayout
    private lateinit var cardView: LinearLayout
    private lateinit var nowPlayingCard: NowPlayingCardController
    private lateinit var volumeBar: UiComponents.VolumeGuardSeekBar
    private lateinit var volumePctView: TextView
    private lateinit var deviceCountView: TextView
    private lateinit var refreshBtn: FrameLayout
    private var restoreLastBtn: TextView? = null
    private lateinit var deviceList: LinearLayout
    private lateinit var alertBanner: LinearLayout
    private lateinit var alertText: TextView
    private var dismissing = false
    private val volumeKeyController by lazy {
        HardwareVolumeKeyController(
            shouldIntercept = {
                !dismissing &&
                    ::routeState.isInitialized &&
                    ::volumeBar.isInitialized &&
                    !DeskLink.desktopOnly &&
                    (routeState.selectedSpeakerIds.isNotEmpty() || (CastService.running.get() && !stopRequested)) &&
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

    private var nowPlaying: NowPlayingInfo = NowPlayingInfo.unavailable("")
    private var nowPlayingUpdatedAtMs: Long = 0L
    private var nowPlayingTracker: NowPlayingTracker? = null
    private var selectedPackage: String = ""
    private var selectedLabel: String = ""
    private var selectedCert: String = ""
    private var lastSelectedSpeakerIds: List<String> = emptyList()
    private var masterVolume: Int = 35
    private val speakerVolume = mutableMapOf<String, Int>()
    private val speakerVolumeViews = mutableMapOf<String, Pair<UiComponents.VolumeGuardSeekBar, TextView>>()
    private val speakerSubtitles = mutableMapOf<String, TextView>()
    private val latencyIndicators = mutableMapOf<String, LatencyIndicatorViews>()

    private var masterVolumeConfirmedHigh = false
    private var suppressRoute = false
    private var castRequested = false
    private var stopRequested = false
    private var draggingSpeakerVolume = false
    private var pendingDeviceListRender = false
    private var pendingStart: Intent? = null
    private lateinit var choices: LinearLayout
    private lateinit var transfer: TextView
    private var displayed: Pair<RouteControls, Boolean>? = null
    private var awaiting: OutputChoice? = null
    private var expires = 0L
    private var discoverInFlight = false
    private var refreshSpinnerAnim: ObjectAnimator? = null
    private var volumeConfirmDialog: Dialog? = null

    private val clearAlertRunnable = Runnable {
        if (::alertBanner.isInitialized) alertBanner.visibility = View.GONE
    }

    private val poll = object : Runnable {
        override fun run() {
            syncRemoteKeys()
            updateChoices()
            if (CastService.running.get()) {
                castRequested = false
                stopRequested = false
            }
            if (!CastService.running.get() && !castRequested && CastService.lastFailMessage.isNotBlank()) {
                awaiting = null
                showAlert(CastService.lastFailMessage)
                CastService.lastFailMessage = ""
                if (routeState.selectedSpeakerIds.isNotEmpty()) {
                    routeState = CastRouteSelection.selectThisDevice(routeState).state
                    renderDevices()
                }
            } else if (!CastService.running.get() && !castRequested && routeState.selectedSpeakerIds.isNotEmpty()) {
                routeState = CastRouteSelection.selectThisDevice(routeState).state
                renderDevices()
            } else if (CastService.running.get()) {
                val activeIps = CastService.activeReceiverIps()
                if (activeIps.isNotEmpty() && activeIps != routeState.selectedSpeakerIds) {
                    routeState = CastRouteSelection.syncActiveSpeakers(routeState, activeIps)
                    if (!draggingSpeakerVolume) {
                        renderDevices()
                    } else {
                        pendingDeviceListRender = true
                    }
                }
            }
            val stats = runCatching { JSONObject(CastService.lastStats) }.getOrNull()
            updateLatencyAndSubtitleIndicators(stats)
            if (::nowPlayingCard.isInitialized) {
                nowPlayingCard.tickProgress()
            }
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
        targetStore = PrefsTargetAppStore(this)
        deviceStore = PrefsDiscoveredDeviceStore(this)
        settingsStore = PrefsCastSettingsStore(this)
        palette = UiPalette.forMode(settingsStore.isDark(this))

        QuickSettingsTileCompat.disableActivityTransition(this)
        QuickSettingsTileCompat.applyWindowBlurBehind(window, dp(22))

        loadPersistedState()
        buildUi()
        bindNowPlaying()
        renderDevices()
        if (!isUiPreviewMode()) {
            scheduleEnterAnimation()
        }

        if (!isUiPreviewMode()) {
            nowPlayingTracker = NowPlayingTracker(
                context = this,
                onUpdate = { info ->
                    main.post {
                        nowPlaying = info
                        nowPlayingUpdatedAtMs = System.currentTimeMillis()
                        bindNowPlaying()
                    }
                },
            ).also { it.start() }
            if (routeState.devices.count { it.isCastSink && it.castable } == 0) {
                discover(forceRefreshNames = false)
            }
            main.post(poll)
        }
    }

    private var desktopVolumeMode = false
    private val volumeObserver: () -> Unit = { syncRemoteKeys() }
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
    private fun syncRemoteKeys() {
        val revision = CastService.remoteVolumeRevision
        if (!::volumeBar.isInitialized || volumeBar.isPressed || volumeKeyController.previewing ||
            draggingSpeakerVolume || volumeConfirmDialog?.isShowing == true) return
        val pcOnly = DeskLink.desktopOnly
        val modeChanged = desktopVolumeMode != pcOnly
        desktopVolumeMode = pcOnly
        if (modeChanged) {
            volumeControlStream = if (pcOnly) android.media.AudioManager.STREAM_MUSIC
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
        com.cozyting.app.cast.VolumeKeyAccessibilityService.localControlsVisible(true)
        if (!::settingsStore.isInitialized) return
        syncRemoteKeys()
        val wantDark = settingsStore.isDark(this)
        if (wantDark != palette.isDark) {
            recreate()
            return
        }
        loadTargetSelection()
        if (CastService.running.get()) {
            val activeIps = CastService.activeReceiverIps()
            if (activeIps.isNotEmpty()) {
                routeState = CastRouteSelection.syncActiveSpeakers(routeState, activeIps)
            }
        }
        nowPlayingTracker?.refresh()
        bindNowPlaying()
        renderDevices()
        updateChoices()
    }

    override fun onPause() {
        DeskLink.volumeObservers.remove(volumeObserver)
        com.cozyting.app.cast.VolumeKeyAccessibilityService.localControlsVisible(false)
        volumeKeyController.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        volumeKeyController.cancel()
        main.removeCallbacks(poll)
        main.removeCallbacks(clearAlertRunnable)
        if (::scrimView.isInitialized) scrimView.animate().cancel()
        if (::cardView.isInitialized) cardView.animate().cancel()
        stopRefreshSpinner()
        nowPlayingTracker?.stop()
        runCatching { volumeConfirmDialog?.dismiss() }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (volumeKeyController.onDispatchKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        dismissAnimated()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PROJECTION) {
            val startIntent = pendingStart
            pendingStart = null
            if (resultCode == RESULT_OK && data != null && startIntent != null) {
                val currentIps = routeState.selectedSpeakerIds
                if (currentIps.isEmpty()) {
                    castRequested = false
                    routeState = CastRouteSelection.selectThisDevice(routeState).state
                    renderDevices()
                    return
                }
                startIntent.putExtra(CastService.EXTRA_IPS, currentIps.joinToString(","))
                castRequested = true
                CastService.primeConnectingReceivers(currentIps)
                startIntent
                    .putExtra(CastService.EXTRA_PROJ_CODE, resultCode)
                    .putExtra(CastService.EXTRA_PROJ_DATA, data)
                startForegroundService(startIntent)
                renderDevices()
            } else {
                castRequested = false
                routeState = CastRouteSelection.selectThisDevice(routeState).state
                renderDevices()
                awaiting = null
                updateChoices()
                showAlert(getString(R.string.main_status_projection_cancelled))
            }
        } else if (requestCode == REQ_APP_PICKER) {
            loadTargetSelection()
            bindNowPlaying()
        }
    }

    private fun isUiPreviewMode(): Boolean = intent?.getBooleanExtra("ui_preview", false) == true

    private fun loadTargetSelection() {
        val saved = targetStore.loadSelection()
        if (saved != null) {
            selectedPackage = saved.packageName
            selectedLabel = saved.label
            selectedCert = saved.signingCertSha256
        }
    }

    private fun loadPersistedState() {
        loadTargetSelection()
        val policy = settingsStore.volumeGuardPolicy()
        val defaultMaster = AcceptanceAudioDefaults.speakerPremutePercent(BuildConfig.IS_ACCEPTANCE)
        masterVolume = VolumeSafetyGuard.clampForColdStartRestore(
            policy,
            settingsStore.loadMasterVolume(defaultMaster),
        )
        speakerVolume.clear()
        settingsStore.loadSpeakerVolumes().forEach { (id, v) ->
            speakerVolume[id] = VolumeSafetyGuard.clampForColdStartRestore(policy, v)
        }
        lastSelectedSpeakerIds = deviceStore.loadLastSelectedSpeakerIds()
        val cached = deviceStore.loadDevices()
        val prioritized = CastRouteSelection.prioritizeDevices(
            listOf(CastRouteSelection.Device("this", getString(R.string.main_this_device_name), Kind.THIS_DEVICE, true)) + cached,
            lastSelectedSpeakerIds,
        )
        routeState = CastRouteSelection.initial(prioritized)
        if (CastService.running.get()) {
            val activeIps = CastService.activeReceiverIps()
            if (activeIps.isNotEmpty()) {
                routeState = CastRouteSelection.syncActiveSpeakers(routeState, activeIps)
            }
        }
    }

    private fun buildUi() {
        val supportsBlur = QuickSettingsTileCompat.supportsWindowBlurBehind()
        val scrimColor = when {
            palette.isDark && supportsBlur -> Color.argb(34, 6, 10, 18)
            palette.isDark -> Color.argb(88, 6, 10, 18)
            supportsBlur -> Color.argb(38, 226, 234, 246)
            else -> Color.argb(72, 15, 23, 42)
        }
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(scrimColor)
            isClickable = true
            setOnClickListener { dismissAnimated() }
        }
        scrimView = scrim

        val cardMaxW = dp(360)
        val screenW = resources.displayMetrics.widthPixels
        val cardW = (screenW - dp(48)).coerceAtMost(cardMaxW).coerceAtLeast(dp(280))

        val cardFill = when {
            palette.isDark && supportsBlur -> Color.argb(148, 18, 24, 36)
            palette.isDark -> Color.argb(218, 18, 24, 36)
            supportsBlur -> Color.argb(176, 250, 252, 255)
            else -> Color.argb(234, 250, 252, 255)
        }
        val cardStroke = if (palette.isDark) Color.argb(56, 255, 255, 255) else Color.argb(198, 255, 255, 255)
        val cardPad = dp(14)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiComponents.roundedDrawable(
                fillColor = cardFill,
                radiusPx = dpf(22f),
                strokeColor = cardStroke,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(cardPad, cardPad, cardPad, cardPad)
            isClickable = true
            elevation = dpf(14f)
            layoutParams = FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        cardView = card

        // 1. 正在播放区（与 MainActivity 100% 共享同一组件，悬浮卡启用紧凑模式）+ 卡片右上角窝爱听主界面圆钮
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
                runCatching {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
            compact = true,
        )
        val openAppBtn = UiComponents.iconCircleButton(
            context = this,
            palette = palette,
            iconRes = R.drawable.ic_stat_miplay,
            contentDesc = getString(R.string.quick_panel_open_app),
            sizeDp = 28,
            iconDp = 16,
        ) {
            openFullApp()
        }.apply {
            layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END)
        }
        val topSection = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(
                nowPlayingCard.rootView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(openAppBtn)
        }
        card.addView(topSection)

        // 2. 总音量条（与 MainActivity volRow 布局一致，收紧垂直留白）
        val volRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        volRow.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_ui_volume)
                setColorFilter(palette.textSecondary)
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) }
            },
        )
        val masterPolicy = settingsStore.volumeGuardPolicy()
        val masterWarning = VolumeSafetyGuard.isInHighVolumeZone(masterPolicy, masterVolume)
        volumePctView = TextView(this).apply {
            text = "$masterVolume%"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (masterWarning) volumeWarningColor(onSelectedRow = false) else palette.textSecondary)
            gravity = Gravity.END
            minWidth = dp(32)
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
        UiComponents.addVolumeSteps(volRow, volumeBar, palette, getString(R.string.link_volume_master)) {
            handleMasterVolumeReleased(it)
        }
        volRow.addView(volumePctView)
        card.addView(volRow)

        choices = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        card.addView(choices)

        // 3. 输出设备标题栏（样式 B：左标题 + 右计数/恢复上次/刷新按钮）
        val deviceHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        deviceHeader.addView(
            TextView(this).apply {
                text = getString(R.string.main_output_devices)
                setTextColor(palette.textSecondary)
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        deviceCountView = TextView(this).apply {
            setTextColor(palette.textTertiary)
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(6) }
        }
        deviceHeader.addView(deviceCountView)
        transfer = TextView(this).apply {
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.accentBright)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            isFocusable = true
            setOnClickListener {
                if (CastService.running.get()) {
                    if (DeskLink.relay && DeskLink.suspended && !CastService.paused) {
                        DeskLink.castAction?.invoke("suspend")
                    } else {
                        val action = if (CastService.paused) CastService.ACTION_RESUME else CastService.ACTION_PAUSE
                        startService(Intent(this@QuickCastPanelActivity, CastService::class.java).setAction(action))
                    }
                }
            }
        }
        deviceHeader.addView(transfer)

        restoreLastBtn = TextView(this).apply {
            text = getString(R.string.main_restore_last_speakers)
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.accentBright)
            background = UiComponents.rippleSurface(
                fillColor = palette.accentSoftBg,
                radiusPx = dpf(999f),
                rippleColor = palette.ripple,
            )
            setPadding(dp(8), dp(3), dp(8), dp(3))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(6) }
            setOnClickListener { restoreLastUsedSpeakers() }
        }
        deviceHeader.addView(restoreLastBtn)

        refreshBtn = UiComponents.iconCircleButton(
            context = this,
            palette = palette,
            iconRes = R.drawable.ic_ui_refresh,
            contentDesc = getString(R.string.main_refresh_devices_desc),
            sizeDp = 28,
            iconDp = 15,
        ) {
            discover(forceRefreshNames = true)
        }
        deviceHeader.addView(refreshBtn)
        card.addView(deviceHeader)
        card.addView(UiComponents.desktopLinkButton(this, palette) {
            com.cozyting.app.link.DeskLink.open(this)
        })

        // 4. 可滚动输出设备列表（限高防溢出，底部直接以最后一张设备卡干净收口）
        deviceList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        card.addView(deviceList)

        // 按需轻量提示条
        alertBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiComponents.roundedDrawable(
                fillColor = palette.rowIdleBg,
                radiusPx = dpf(UiPalette.RADIUS_CONTROL_DP.toFloat()),
                strokeColor = palette.rowIdleBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
            visibility = View.GONE
            isClickable = true
            setOnClickListener { visibility = View.GONE }
        }
        alertText = TextView(this).apply {
            textSize = 11.5f
            setTextColor(palette.statusWarning)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        alertBanner.addView(alertText)
        card.addView(alertBanner)

        // Scroll the entire card on a small display instead of clipping the new rows.
        val viewport = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                setMargins(0, dp(20), 0, dp(20))
            }
            addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        }
        scrim.addView(viewport)
        setContentView(scrim)
        updateChoices()
    }

    private fun updateChoices() {
        if (!::choices.isInitialized) return
        if (::deviceList.isInitialized && (displayedRoomIds != DeskLink.sharedRooms ||
                displayedRoomCasting != (CastService.running.get() || DeskLink.desktopOnly))) {
            if (draggingSpeakerVolume) pendingDeviceListRender = true else renderDevices()
        }
        val controls = RouteControls.live()
        if (awaiting != null && (awaiting == controls.selected || android.os.SystemClock.elapsedRealtime() > expires)) {
            if (awaiting != controls.selected) showAlert(getString(R.string.route_failed))
            awaiting = null
        }
        transfer.visibility = if (CastService.running.get()) View.VISIBLE else View.GONE
        transfer.setText(if (CastService.paused || DeskLink.suspended) R.string.cast_action_resume else R.string.cast_action_pause)
        val waiting = awaiting != null || pendingStart != null || castRequested
        if (displayed == (controls to waiting)) return
        displayed = controls to waiting
        choices.removeAllViews()
        choices.addOutputChoices(palette, controls, waiting, compact = true) { chooseRoute(it) }
    }

    private fun chooseRoute(target: OutputChoice) {
        if (dismissing || !hasWindowFocus() || awaiting != null || castRequested || pendingStart != null) return
        val controls = RouteControls.live()
        if (controls.selected == target) return
        controls.block(target)?.let { showAlert(getString(it)); return }
        val needStart = controls.startsPhone(target)
        val speakers = InlineCast.destination(routeState.devices, lastSelectedSpeakerIds, controls)
        // Never release a playing PC and silently cast to a different room.
        if (needStart && speakers.isEmpty()) {
            showAlert(getString(R.string.notice_pick_receiver))
            if (!discoverInFlight) discover(forceRefreshNames = false)
            return
        }
        val started = RouteControls.choose(this, target, keepShortcut = true) { mix ->
            if (!dismissing && !isFinishing && !isDestroyed && hasWindowFocus() &&
                    !CastService.running.get() && controls.linked == DeskLink.canControl &&
                    (!mix || DeskLink.canMix && DeskLink.mode != 2)) {
                var next = CastRouteSelection.selectThisDevice(routeState).state
                speakers.forEach { id -> next = CastRouteSelection.setSpeakerChecked(next, id, true).state }
                routeState = next
                rememberSelectedSpeakers(speakers)
                renderDevices()
                startCastTo(speakers, mix)
            }
        }
        if (started && (!needStart || castRequested || pendingStart != null || controls.selected == OutputChoice.PC)) {
            awaiting = target
            expires = android.os.SystemClock.elapsedRealtime() + 18000
            updateChoices()
        }
    }

    private fun scheduleEnterAnimation() {
        scrimView.alpha = 0f
        cardView.alpha = 0f
        cardView.scaleX = 0.92f
        cardView.scaleY = 0.92f
        cardView.translationY = dpf(18f)

        val observer = cardView.viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (cardView.viewTreeObserver.isAlive) {
                    cardView.viewTreeObserver.removeOnPreDrawListener(this)
                }
                val emphasizedOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)
                val fadeOut = DecelerateInterpolator(1.5f)
                scrimView.animate()
                    .alpha(1f)
                    .setDuration(220L)
                    .setInterpolator(fadeOut)
                    .start()
                cardView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(280L)
                    .setInterpolator(emphasizedOut)
                    .start()
                ObjectAnimator.ofFloat(cardView, View.ALPHA, 0f, 1f).apply {
                    duration = 200L
                    interpolator = fadeOut
                    start()
                }
                return true
            }
        })
    }

    private fun dismissAnimated() {
        if (dismissing) return
        dismissing = true
        if (isUiPreviewMode() || !::cardView.isInitialized || !::scrimView.isInitialized) {
            finishWithoutTransition()
            return
        }
        val emphasizedIn = PathInterpolator(0.4f, 0f, 1f, 1f)
        scrimView.animate().cancel()
        cardView.animate().cancel()
        scrimView.animate()
            .alpha(0f)
            .setDuration(180L)
            .setInterpolator(emphasizedIn)
            .start()
        cardView.animate()
            .alpha(0f)
            .scaleX(0.94f)
            .scaleY(0.94f)
            .translationY(dpf(14f))
            .setDuration(180L)
            .setInterpolator(emphasizedIn)
            .withEndAction { finishWithoutTransition() }
            .start()
    }

    private fun finishWithoutTransition() {
        finish()
        QuickSettingsTileCompat.disableActivityTransition(this)
    }

    private fun openFullApp() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
        )
        finishWithoutTransition()
    }

    private fun isNotificationListenerEnabled(): Boolean {
        if (isUiPreviewMode()) return true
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
        runCatching {
            startActivity(launch)
            finishWithoutTransition()
        }
    }

    private var displayedRoomIds: Set<String>? = null
    private var displayedRoomCasting = false

    private fun renderDevices() {
        if (!::deviceList.isInitialized) return
        pendingDeviceListRender = false
        deviceList.removeAllViews()
        latencyIndicators.clear()
        speakerSubtitles.clear()
        speakerVolumeViews.clear()
        suppressRoute = true
        displayedRoomIds = DeskLink.sharedRooms
        displayedRoomCasting = CastService.running.get() || DeskLink.desktopOnly
        val visible = CastRouteSelection.filterVisibleDevices(
            routeState.devices,
            settingsStore.showAllDiscovered,
        )
        val castableSinks = visible.count { it.isCastSink && it.castable }
        deviceCountView.text = if (castableSinks > 0) {
            getString(R.string.main_found_castable_count, castableSinks)
        } else {
            getString(R.string.main_multiroom_support)
        }
        val speakers = visible.filter { it.kind != Kind.THIS_DEVICE }
        speakers.forEachIndexed { idx, d ->
            deviceList.addView(deviceRow(d, isLast = idx == speakers.lastIndex))
        }
        suppressRoute = false
        val stats = runCatching { JSONObject(CastService.lastStats) }.getOrNull()
        updateLatencyAndSubtitleIndicators(stats)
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
            startCastTo(next.selectedSpeakerIds)
        }
    }

    private fun deviceRow(d: CastRouteSelection.Device, isLast: Boolean): View {
        val selected = if (d.isCastSink) displayedRoomIds?.contains(d.id) ?: d.selected else d.selected
        val bgColor = when {
            selected && palette.isDark -> Color.argb(228, 238, 244, 251)
            selected -> Color.argb(235, 235, 243, 255)
            palette.isDark -> Color.argb(34, 255, 255, 255)
            else -> Color.argb(156, 255, 255, 255)
        }
        val borderColor = when {
            selected && palette.isDark -> Color.argb(240, 255, 255, 255)
            selected -> palette.accent
            palette.isDark -> Color.argb(40, 255, 255, 255)
            else -> Color.argb(26, 15, 23, 42)
        }
        val borderW = if (selected && !palette.isDark) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1)
        val titleColor = if (selected) palette.onSelectedPrimary else palette.textPrimary
        val subColor = if (selected) palette.onSelectedSecondary else palette.textSecondary
        val iconColor = when {
            selected && !palette.isDark -> palette.accent
            selected -> palette.onSelectedPrimary
            else -> palette.textSecondary
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiComponents.rippleSurface(
                fillColor = bgColor,
                radiusPx = dpf(14f),
                rippleColor = if (selected) palette.rippleOnSelected else palette.ripple,
                strokeColor = borderColor,
                strokeWidthPx = borderW,
            )
            setPadding(dp(11), dp(7), dp(11), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = if (isLast) 0 else dp(6) }
            isClickable = true
            isFocusable = true
            setOnClickListener { onDeviceClicked(d) }
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            ImageView(this).apply {
                setImageResource(
                    when (d.kind) {
                        Kind.THIS_DEVICE -> R.drawable.ic_ui_phone
                        Kind.SPEAKER -> R.drawable.ic_ui_speaker
                        Kind.TV -> R.drawable.ic_ui_tv
                    },
                )
                setColorFilter(iconColor)
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) }
            },
        )
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        val displayName = if (d.kind == Kind.THIS_DEVICE) getString(R.string.main_this_device_name) else d.name
        val displayRoom = if (d.kind == Kind.THIS_DEVICE) "" else d.roomName.trim()
        textCol.addView(
            TextView(this).apply {
                text = formatDeviceTitle(displayName, displayRoom, subColor)
                setTextColor(titleColor)
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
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
        textCol.addView(sub)
        row.addView(textCol)

        if (d.isCastSink) {
            val pillTextColor = if (selected) palette.selectedPillText else palette.textSecondary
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
                background = UiComponents.roundedDrawable(palette.selectedPillBg, dpf(999f))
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
            row.addView(indicator)
        }

        val protoBadge = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) }
        }
        ProtocolBadge.bindWithTint(protoBadge, d.protocol, subColor)
        row.addView(protoBadge)

        if (d.isCastSink) {
            row.addView(UiComponents.checkCircle(this, palette, selected = selected, enabled = d.castable))
        } else if (selected) {
            val dotSz = dp(8)
            row.addView(
                View(this).apply {
                    background = UiComponents.roundedDrawable(palette.accent, dotSz / 2f)
                    layoutParams = LinearLayout.LayoutParams(dotSz, dotSz)
                },
            )
        }
        box.addView(row)

        if (d.isCastSink && selected && d.castable && (displayedRoomIds == null || displayedRoomCasting)) {
            val initialVol = speakerVolume[d.id] ?: masterVolume
            val policy = settingsStore.volumeGuardPolicy()
            val warning = VolumeSafetyGuard.isInHighVolumeZone(policy, initialVol)
            val volLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, 0)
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
                activeColor = palette.accent,
                warningColor = volumeWarningColor(onSelectedRow = true),
                trackColor = palette.trackOnSelected,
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
                        handleSpeakerVolumeReleased(d.id, d.name, progress)
                        if (pendingDeviceListRender) {
                            pendingDeviceListRender = false
                            renderDevices()
                        }
                    }
                })
            }
            speakerVolumeViews[d.id] = vol to pctView
            val roomLabel = d.roomName.ifBlank { d.name }
            UiComponents.addVolumeSteps(volLine, vol, palette, roomLabel, selected = true) {
                handleSpeakerVolumeReleased(d.id, d.name, it)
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
        applyEffects(transition.effects)
    }

    private fun applyEffects(effects: List<Effect>) {
        effects.forEach { e ->
            when (e) {
                is Effect.StopCastToThisDevice -> stopCast()
                is Effect.StartCast -> startCastTo(e.speakerIds)
                is Effect.AddSpeaker -> {
                    stopRequested = false
                    if (CastService.running.get() || castRequested) {
                        val targetVol = speakerVolume[e.id] ?: masterVolume
                        val needsConfirm = VolumeSafetyGuard.isInHighVolumeZone(settingsStore.volumeGuardPolicy(), targetVol)
                        CastService.primeConnectingReceivers(setOf(e.id))
                        startService(
                            Intent(this, CastService::class.java).setAction(CastService.ACTION_ADD)
                                .putExtra(CastService.EXTRA_IP, e.id)
                                .putExtra(CastService.EXTRA_VOLUME, targetVol)
                                .putExtra(CastService.EXTRA_VOLUME_CONFIRMED, needsConfirm),
                        )
                    } else if (pendingStart != null) {
                        pendingStart?.putExtra(CastService.EXTRA_IPS, routeState.selectedSpeakerIds.joinToString(","))
                    } else {
                        startCastTo(routeState.selectedSpeakerIds)
                    }
                }
                is Effect.RemoveSpeaker -> {
                    if (pendingStart != null && !CastService.running.get() && !castRequested) {
                        pendingStart?.putExtra(CastService.EXTRA_IPS, routeState.selectedSpeakerIds.joinToString(","))
                    } else {
                        CastService.primeRemovingReceiver(e.id)
                        startService(
                            Intent(this, CastService::class.java).setAction(CastService.ACTION_REMOVE)
                                .putExtra(CastService.EXTRA_IP, e.id),
                        )
                    }
                }
                is Effect.RejectNonCastable -> showAlert(getString(R.string.main_err_cannot_cast, e.reason))
            }
        }
    }

    private fun startCastTo(speakerIds: Set<String>, linked:Boolean?=null) {
        val desk=com.cozyting.app.link.DeskLink
        if(linked==null && desk.pcLive && !CastService.running.get()){
            desk.offerRoute(this){usePc->
                window.decorView.postDelayed({if(!isFinishing && !isDestroyed && hasWindowFocus())startCastTo(speakerIds,usePc)},240)
            }
            return
        }
        if(linked==true && !desk.canMix)return
        if (speakerIds.isEmpty()) return
        stopRequested = false
        CastService.lastFailMessage = ""
        val appMode = settingsStore.sourceMode != "silent"
        val validation = if (appMode) {
            CaptureEngineCapabilities.forSdkInt(Build.VERSION.SDK_INT).validate(
                requestedEngine = settingsStore.captureEngineMode,
                requestedScope = settingsStore.captureScopeMode,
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
            val localizedReason = validation.message(this)
            showAlert(localizedReason)
            routeState = CastRouteSelection.selectThisDevice(routeState).state
            renderDevices()
            startActivity(Intent(this, WirelessDebugGuideActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val allowed = validation as CaptureEngineCapabilities.ValidationResult.Allowed
        val needsTargetApp = appMode && allowed.effectiveScope == CaptureScopeMode.SINGLE_APP
        if (needsTargetApp && selectedPackage.isBlank()) {
            showAlert(getString(R.string.main_err_select_app_first))
            routeState = CastRouteSelection.selectThisDevice(routeState).state
            renderDevices()
            startActivityForResult(Intent(this, AppPickerActivity::class.java), REQ_APP_PICKER)
            return
        }
        if (appMode &&
            allowed.effectiveEngine == CaptureEngineMode.STANDARD &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            showAlert(getString(R.string.main_err_record_audio_needed))
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_PERMS)
            routeState = CastRouteSelection.selectThisDevice(routeState).state
            renderDevices()
            return
        }

        speakerIds.forEach { id ->
            if (id !in speakerVolume) speakerVolume[id] = masterVolume
        }
        val base = CastStartRequest.create(
            this, settingsStore, speakerIds, allowed.effectiveEngine, allowed.effectiveScope, linked == true,
            masterVolume, speakerVolume, masterVolumeConfirmedHigh,
        )

        if (appMode) com.cozyting.app.cast.VolumeKeyServiceControl.prepareCast(
            this, settingsStore, base, userGesture = true,
        )
        if (appMode && allowed.effectiveEngine == CaptureEngineMode.WIRELESS_DEBUG) {
            WirelessDebugControl.prepareCast(this, settingsStore, base, userGesture = true)
            castRequested = true
            CastService.primeConnectingReceivers(speakerIds)
            val svcIntent = base.putExtra(CastService.EXTRA_SOURCE, "app")
            if (needsTargetApp) {
                svcIntent
                    .putExtra(CastService.EXTRA_TARGET_PACKAGE, selectedPackage)
                    .putExtra(CastService.EXTRA_TARGET_LABEL, selectedLabel)
                    .putExtra(CastService.EXTRA_TARGET_CERT, selectedCert)
            }
            startForegroundService(svcIntent)
            renderDevices()
        } else if (appMode) {
            val grantSession = UUID.randomUUID().toString()
            pendingStart = base.putExtra(CastService.EXTRA_SOURCE, "app")
                .putExtra(CastService.EXTRA_GRANT_SESSION, grantSession)
            startActivityForResult(
                getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(),
                REQ_PROJECTION,
            )
        } else {
            castRequested = true
            CastService.primeConnectingReceivers(speakerIds)
            startForegroundService(base.putExtra(CastService.EXTRA_SOURCE, "silent"))
            renderDevices()
        }
    }

    private fun stopCast() {
        castRequested = false
        stopRequested = true
        pendingStart = null
        startService(
            Intent(this, CastService::class.java)
                .setAction(CastService.ACTION_STOP)
                .putExtra(CastService.EXTRA_STOP_SOURCE, CastService.STOP_SOURCE_QUICK_PANEL),
        )
        QuickSettingsTileCompat.requestListeningState(this)
    }

    private fun rememberSelectedSpeakers(selectedIds: Set<String>) {
        if (selectedIds.isEmpty()) return
        val ordered = buildList {
            lastSelectedSpeakerIds.forEach { id -> if (id in selectedIds && id !in this) add(id) }
            routeState.devices.forEach { d -> if (d.id in selectedIds && d.id !in this) add(d.id) }
            selectedIds.forEach { id -> if (id !in this) add(id) }
        }
        if (ordered != lastSelectedSpeakerIds) {
            lastSelectedSpeakerIds = ordered
            deviceStore.saveLastSelectedSpeakerIds(ordered)
        }
    }

    private fun localIp(): String {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION") val ip = wm.connectionInfo.ipAddress
        return if (ip == 0) "0.0.0.0" else "${ip and 0xff}.${ip shr 8 and 0xff}.${ip shr 16 and 0xff}.${ip shr 24 and 0xff}"
    }

    private fun discover(forceRefreshNames: Boolean) {
        if (discoverInFlight) return
        discoverInFlight = true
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
            main.post {
                discoverInFlight = false
                stopRefreshSpinner()
                if (isFinishing || isDestroyed) return@post
                val parsed = CastRouteSelection.parseDiscoverJsonResult(r)
                if (parsed == null || parsed.error != null) {
                    if (!CastService.running.get() || stopRequested) {
                        showAlert(getString(R.string.main_err_discover_failed))
                    }
                    return@post
                }
                deviceStore.saveDevices(parsed.cacheable)
                var next = CastRouteSelection.mergeDiscovered(routeState, parsed.merged)
                next = next.copy(
                    devices = CastRouteSelection.prioritizeDevices(next.devices, lastSelectedSpeakerIds),
                )
                if (CastService.running.get() && !stopRequested) {
                    val activeIps = CastService.activeReceiverIps()
                    if (activeIps.isNotEmpty()) {
                        next = CastRouteSelection.syncActiveSpeakers(next, activeIps)
                    }
                }
                routeState = next
                renderDevices()
            }
        }.start()
    }

    private fun startRefreshSpinner() {
        stopRefreshSpinner()
        refreshSpinnerAnim = ObjectAnimator.ofFloat(refreshBtn, View.ROTATION, 0f, 360f).apply {
            duration = 800L
            repeatCount = ObjectAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopRefreshSpinner() {
        refreshSpinnerAnim?.cancel()
        refreshSpinnerAnim = null
        if (::refreshBtn.isInitialized) refreshBtn.rotation = 0f
    }

    private fun volumeWarningColor(onSelectedRow: Boolean): Int =
        if (onSelectedRow) Color.rgb(217, 119, 6) else palette.statusWarning

    private fun applyMasterVolumeVisual(level: Int) {
        val v = level.coerceIn(0, 100)
        val policy = settingsStore.volumeGuardPolicy()
        val warning = VolumeSafetyGuard.isInHighVolumeZone(policy, v)
        volumePctView.text = "$v%"
        volumePctView.setTextColor(if (warning) volumeWarningColor(onSelectedRow = false) else palette.textSecondary)
        volumeBar.updateGuardVisual(warning = warning)
    }

    private fun applySpeakerVolumeVisual(deviceId: String, level: Int) {
        val v = level.coerceIn(0, 100)
        val pair = speakerVolumeViews[deviceId] ?: return
        val policy = settingsStore.volumeGuardPolicy()
        val warning = VolumeSafetyGuard.isInHighVolumeZone(policy, v)
        pair.second.text = "$v%"
        pair.second.setTextColor(if (warning) volumeWarningColor(onSelectedRow = true) else palette.onSelectedSecondary)
        pair.first.updateGuardVisual(warning = warning)
    }

    private fun revertMasterVolumeVisuals() {
        volumeBar.progress = masterVolume
        applyMasterVolumeVisual(masterVolume)
        volumeIds().forEach { id ->
            val prev = speakerVolume[id] ?: masterVolume
            speakerVolumeViews[id]?.first?.progress = prev
            applySpeakerVolumeVisual(id, prev)
        }
    }

    private fun revertSpeakerVolumeVisual(deviceId: String) {
        val prev = speakerVolume[deviceId] ?: masterVolume
        speakerVolumeViews[deviceId]?.first?.progress = prev
        applySpeakerVolumeVisual(deviceId, prev)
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
            startService(
                Intent(this, CastService::class.java).setAction(CastService.ACTION_VOLUME)
                    .putExtra(CastService.EXTRA_IP, deviceId)
                    .putExtra(CastService.EXTRA_VOLUME, clamped)
                    .putExtra(CastService.EXTRA_VOLUME_CONFIRMED, confirmed),
            )
            QuickSettingsTileCompat.requestListeningState(this)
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

    private fun updateLatencyAndSubtitleIndicators(stats: JSONObject?) {
        val failed = CastService.lastFailMessage.isNotBlank()
        val isCasting = (CastService.running.get() && !stopRequested) || castRequested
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
            speakerSubtitles[deviceId]?.let { sub ->
                if (device != null && device.castable) {
                    sub.text = when {
                        !selected || !isCasting -> device.id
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

    private fun showAlert(msg: String) {
        if (!::alertBanner.isInitialized || msg.isBlank()) return
        alertText.text = msg
        alertBanner.visibility = View.VISIBLE
        main.removeCallbacks(clearAlertRunnable)
        main.postDelayed(clearAlertRunnable, ALERT_DURATION_MS)
    }

    private fun formatDeviceTitle(name: String, room: String, roomColor: Int): CharSequence {
        val sb = SpannableStringBuilder(name)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (room.isNotBlank()) {
            val sepStart = sb.length
            sb.append(" · ").append(room)
            sb.setSpan(ForegroundColorSpan(roomColor), sepStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(RelativeSizeSpan(11.5f / 13f), sepStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    internal fun applyUiPreviewStateForTest(
        isDark: Boolean,
        previewNowPlaying: NowPlayingInfo,
        previewDevices: List<CastRouteSelection.Device>,
        previewSelectedSpeakerIds: Set<String>,
        previewSelectedPackage: String,
        previewSelectedLabel: String,
        previewMasterVolume: Int,
        previewSpeakerVolumes: Map<String, Int>,
        previewCasting: Boolean,
        previewStats: JSONObject?,
    ) {
        palette = UiPalette.forMode(isDark)
        nowPlaying = previewNowPlaying
        nowPlayingUpdatedAtMs = System.currentTimeMillis()
        selectedPackage = previewSelectedPackage
        selectedLabel = previewSelectedLabel
        masterVolume = previewMasterVolume.coerceIn(0, 100)
        speakerVolume.clear()
        speakerVolume.putAll(previewSpeakerVolumes)
        castRequested = false
        stopRequested = false
        routeState = CastRouteSelection.syncActiveSpeakers(
            CastRouteSelection.initial(previewDevices),
            previewSelectedSpeakerIds,
        )
        CastService.running.set(previewCasting)
        CastService.lastFailMessage = ""
        CastService.lastStats = previewStats?.toString().orEmpty()
        buildUi()
        volumeBar.progress = masterVolume
        applyMasterVolumeVisual(masterVolume)
        bindNowPlaying()
        renderDevices()
        updateLatencyAndSubtitleIndicators(previewStats)
    }
}
