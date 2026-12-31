package com.cozyting.app

import android.app.Activity
import android.app.Dialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.cozyting.app.capture.CaptureEngineCapabilities
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.capture.LocalFilterAcceptanceGate
import com.cozyting.app.capture.PrefsTargetAppStore
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.WirelessDebugGuideActivity
import com.cozyting.app.cast.CastProtocol
import com.cozyting.app.cast.CastRouteSelection
import com.cozyting.app.cast.PrefsDiscoveredDeviceStore
import com.cozyting.app.cast.CastVolumeRoute
import com.cozyting.app.cast.VolumeKeyServiceControl
import com.cozyting.app.compat.CaptureSelectionLayers
import com.cozyting.app.compat.LocaleCompat
import com.cozyting.app.compat.QuickSettingsTileCompat
import com.cozyting.app.compat.WindowInsetsApplyCompat
import com.cozyting.app.diag.AppLog
import com.cozyting.app.diag.AppLogStore
import com.cozyting.app.diag.LogViewerActivity
import com.cozyting.app.ui.AppLanguage
import com.cozyting.app.ui.AppLocaleManager
import com.cozyting.app.ui.FeedbackDialogController
import com.cozyting.app.ui.PrefsCastSettingsStore
import com.cozyting.app.ui.ThemeMode
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette
import com.cozyting.app.ui.VolumeSafetyGuard
import com.cozyting.app.update.AppUpdateManager
import com.cozyting.app.update.UpdateChannel
import com.cozyting.app.update.UpdateCheckState
import com.cozyting.app.update.UpdateConfig
import com.cozyting.app.update.UpdateDecisionStatus
import com.cozyting.app.update.UpdateDialogController
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 独立分节设置页：将原堆在主界面底部的配置拆为「外观与发现 / 投送与系统权限 / 连接与调试」三张卡片。
 */
class SettingsActivity : Activity() {
    companion object {
        const val EXTRA_TRIGGER_DISCOVER = "trigger_discover"
        internal const val EXTRA_SHOW_CAPTURE_ENGINE = "show_capture_engine"
        const val EXTRA_DEVICES_CHANGED = "devices_changed"
        private const val REQ_LOCAL_PROBE = 44
        private const val REQ_FEEDBACK_IMAGES = 45
    }

    private lateinit var settingsStore: PrefsCastSettingsStore
    private lateinit var deviceStore: PrefsDiscoveredDeviceStore
    private lateinit var targetStore: PrefsTargetAppStore
    private lateinit var palette: UiPalette

    private val main = Handler(Looper.getMainLooper())
    private val scrollHost by lazy(LazyThreadSafetyMode.NONE) { UiComponents.ScrollContentHost(this) }
    private var debugExpanded = false
    private var pendingLocalProbe: Intent? = null
    private var localProbeStatus: TextView? = null
    private var routeStatus: TextView? = null
    private var debugSwitchHost: LinearLayout? = null
    private var renderedDebugState: WirelessCardState? = null
    private val adbTimeout by lazy { AdbAuthorizationTimeout(this) }
    private var pairedForDebugHint = false
    private var keySwitchHost: LinearLayout? = null
    private var keySwitchRender: KeySwitchRender? = null
    private var keySwitchRequest: Boolean? = null
    private var keySwitchDeadline = 0L
    private var keySwitchFailed = false
    private data class KeySwitchRender(
        val state: VolumeKeyServiceControl.State,
        val pending: Boolean?,
        val failed: Boolean,
        val remoteKeys: Boolean,
        val granting: Boolean,
        val casting: Boolean,
        val temporary: Boolean,
        val localKeys: Boolean,
        val onDemand: Boolean,
    )
    private val checkKeySwitch = Runnable { refreshKeySwitch() }
    private var localProbeBtn: TextView? = null
    private var quickTileDialog: Dialog? = null
    private var feedbackDialog: Dialog? = null
    private var devicesChanged = false
    private var triggerDiscover = false
    private val updateListener: (UpdateCheckState) -> Unit = {
        if (!isFinishing && !isDestroyed) {
            renderUi()
        }
    }

    private val automation by lazy { AutomationAccess(this) { renderUi() } }
    private val probeTicker = object : Runnable {
        override fun run() {
            automation.refreshIfChanged()
            refreshDebugButton()
            refreshKeySwitch()
            routeStatus?.let {
                val status = getString(R.string.settings_current_status,CastService.localizedLocalMuteStatus(this@SettingsActivity))
                if (it.text != status) it.text=status
            }
            if (BuildConfig.IS_ACCEPTANCE && LocalFilterProbeService.running.get()) {
                localProbeStatus?.text = LocalFilterProbeService.lastProbe.ifBlank {
                    LocalFilterProbeService.lastEvent
                }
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
        settingsStore = PrefsCastSettingsStore(this)
        deviceStore = PrefsDiscoveredDeviceStore(this)
        targetStore = PrefsTargetAppStore(this)
        AppUpdateManager.addListener(updateListener)
        renderUi()
    }

    override fun onResume() {
        super.onResume()
        if (::settingsStore.isInitialized) renderUi()
        main.post(probeTicker)
    }

    override fun onPause() {
        automation.close()
        main.removeCallbacks(probeTicker)
        main.removeCallbacks(checkKeySwitch)
        super.onPause()
    }

    override fun onDestroy() {
        AppUpdateManager.removeListener(updateListener)
        main.removeCallbacks(probeTicker)
        runCatching { quickTileDialog?.dismiss() }
        runCatching { feedbackDialog?.dismiss() }
        feedbackDialog = null
        super.onDestroy()
    }

    override fun finish() {
        setResult(
            RESULT_OK,
            Intent()
                .putExtra(EXTRA_TRIGGER_DISCOVER, triggerDiscover)
                .putExtra(EXTRA_DEVICES_CHANGED, devicesChanged),
        )
        super.finish()
    }

    private fun applyCaptureSettings() {
        if (CastService.running.get() && CastService.activeEngineMode == settingsStore.captureEngineMode) {
            startService(Intent(this, CastService::class.java).setAction(CastService.ACTION_APPLY_AUDIO_SETTINGS))
        }
    }

    private fun renderUi() {
        val isDark = settingsStore.isDark(this)
        palette = UiPalette.forMode(isDark)
        WindowInsetsApplyCompat.applyEdgeToEdge(this, isDark)

        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(10), pad, dp(24))
        }

        // —— 顶栏 ——
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        topBar.addView(
            UiComponents.iconCircleButton(this, palette, R.drawable.ic_ui_back, getString(R.string.common_back)) {
                finish()
            },
        )
        topBar.addView(
            TextView(this).apply {
                text = getString(R.string.title_settings)
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
                setPadding(dp(12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        root.addView(topBar)

        // —— 顶部：问题反馈（最优先可达） ——
        val feedbackCard = UiComponents.panelCard(this, palette, padDp = 4)
        feedbackCard.addView(buildFeedbackEntryRow())
        root.addView(feedbackCard)
        root.addView(spacer(12))

        // —— 关于与更新 ——
        root.addView(UiComponents.sectionTitle(this, palette, getString(R.string.settings_section_about)))
        val updateCard = UiComponents.panelCard(this, palette, padDp = 14)
        buildAboutAndUpdateCard(updateCard)
        root.addView(updateCard)
        root.addView(spacer(12))

        // —— 卡片：外观与发现 ——
        root.addView(UiComponents.sectionTitle(this, palette, getString(R.string.settings_section_appearance)))
        val appearanceCard = UiComponents.panelCard(this, palette, padDp = 14)
        appearanceCard.addView(
            TextView(this).apply {
                text = getString(R.string.settings_theme_title)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
                setPadding(dp(2), 0, 0, dp(8))
            },
        )
        val modes = listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK)
        val modeIdx = modes.indexOf(settingsStore.themeMode).coerceAtLeast(0)
        appearanceCard.addView(
            UiComponents.segmentedControl(
                context = this,
                palette = palette,
                labels = modes.map { it.label(this) },
                initialIndex = modeIdx,
            ) { idx ->
                settingsStore.themeMode = modes[idx]
                renderUi()
            },
        )
        appearanceCard.addView(spacer(10))
        appearanceCard.addView(
            TextView(this).apply {
                text = getString(R.string.settings_language_title)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
                setPadding(dp(2), 0, 0, dp(8))
            },
        )
        val languages = listOf(AppLanguage.SYSTEM, AppLanguage.ZH_CN, AppLanguage.EN, AppLanguage.JA)
        val currentLang = AppLocaleManager.readSelectedLanguage(this)
        val langIdx = languages.indexOf(currentLang).coerceAtLeast(0)
        appearanceCard.addView(
            UiComponents.segmentedControl(
                context = this,
                palette = palette,
                labels = languages.map { it.displayLabel(this) },
                initialIndex = langIdx,
            ) { idx ->
                val chosen = languages[idx]
                if (chosen != AppLocaleManager.readSelectedLanguage(this)) {
                    AppLocaleManager.saveSelectedLanguage(this, chosen)
                    LocaleCompat.syncSystemAppLocales(this, chosen)
                    recreate()
                }
            },
        )
        appearanceCard.addView(spacer(10))
        appearanceCard.addView(
            UiComponents.switchRow(
                context = this,
                palette = palette,
                title = getString(R.string.settings_show_all_title),
                subtitle = getString(R.string.settings_show_all_sub),
                initialChecked = settingsStore.showAllDiscovered,
            ) { checked ->
                settingsStore.showAllDiscovered = checked
                devicesChanged = true
            },
        )
        appearanceCard.addView(spacer(10))
        appearanceCard.addView(
            UiComponents.tonalButton(this, palette, getString(R.string.settings_rediscover_btn)) {
                triggerDiscover = true
                finish()
            },
        )
        root.addView(appearanceCard)

        // —— 卡片 2：投送与系统权限 ——
        root.addView(UiComponents.sectionTitle(this, palette, getString(R.string.settings_section_cast)))
        val castCard = UiComponents.panelCard(this, palette, padDp = 14)
        buildCaptureEngineSection(castCard)
        debugSwitchHost = null
        renderedDebugState = null
        if (settingsStore.captureEngineMode == CaptureEngineMode.WIRELESS_DEBUG &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            castCard.addView(spacer(8))
            val host = controlGroup("wireless_card")
            debugSwitchHost = host
            castCard.addView(host)
            refreshDebugButton()
        }
        automation.addTo(castCard, palette)
        castCard.addView(spacer(6))
        castCard.addView(volumeKeyGroup())
        castCard.addView(spacer(10))

        val caps = CaptureEngineCapabilities.forSdkInt(Build.VERSION.SDK_INT)
        val trueSingleAppMuteActive = settingsStore.captureEngineMode == CaptureEngineMode.WIRELESS_DEBUG &&
            settingsStore.captureScopeMode == CaptureScopeMode.SINGLE_APP &&
            caps.supportsTrueSingleAppLocalMute
        castCard.addView(
            UiComponents.switchRow(
                context = this,
                palette = palette,
                title = getString(R.string.settings_local_mute_title),
                subtitle = if (trueSingleAppMuteActive) {
                    getString(R.string.settings_local_mute_sub_single)
                } else {
                    getString(R.string.settings_local_mute_sub_standard)
                },
                initialChecked = !settingsStore.keepLocalOutput,
            ) { checked ->
                settingsStore.keepLocalOutput = !checked
                applyCaptureSettings()
            },
        )
        val target = targetStore.loadSelection()
        if (trueSingleAppMuteActive && target != null) {
            val modes = com.cozyting.app.capture.FanqieRoute.Mode.entries
            castCard.addView(TextView(this).apply {
                text=getString(R.string.smart_strategy,target.label.ifBlank { target.packageName })
                textSize=14f
                setTextColor(palette.textPrimary)
                setPadding(dp(4),dp(12),dp(4),dp(6))
            })
            castCard.addView(UiComponents.segmentedControl(
                context=this,palette=palette,
                labels=listOf(R.string.smart_mode,R.string.smart_native,R.string.smart_compat).map { getString(it) },
                initialIndex=modes.indexOf(settingsStore.muteMode(target.packageName))
            ) { i ->
                settingsStore.saveMuteMode(target.packageName, modes[i])
                applyCaptureSettings()
            })
            castCard.addView(TextView(this).apply {
                text=getString(R.string.smart_mode_help)
                textSize=11.5f
                setTextColor(palette.textSecondary)
                setPadding(dp(4),dp(6),dp(4),dp(3))
            })
        }
        castCard.addView(
            TextView(this).apply {
                routeStatus=this
                text = getString(R.string.settings_current_status, CastService.localizedLocalMuteStatus(this@SettingsActivity))
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(dp(4), dp(6), dp(4), dp(10))
            },
        )

        castCard.addView(spacer(8))
        buildVolumeGuardSection(castCard)
        castCard.addView(spacer(10))

        val notifGranted = isNotificationListenerEnabled()
        val singleApp = settingsStore.captureEngineMode == CaptureEngineMode.WIRELESS_DEBUG &&
            settingsStore.captureScopeMode == CaptureScopeMode.SINGLE_APP
        if (singleApp) {
            castCard.addView(
                UiComponents.switchRow(
                    context = this,
                    palette = palette,
                    title = getString(R.string.settings_auto_detect_title),
                    subtitle = getString(R.string.settings_auto_detect_sub),
                    initialChecked = settingsStore.autoDetectAudioSource,
                ) { checked ->
                    settingsStore.autoDetectAudioSource = checked
                },
            )
            castCard.addView(spacer(8))
        }

        castCard.addView(
            permissionRow(
                title = getString(if (singleApp) R.string.settings_notif_access_title else R.string.projection_notifications),
                subtitle = getString(if (singleApp) R.string.settings_notif_access_sub else R.string.projection_notifications_help),
                granted = notifGranted,
                grantedLabel = getString(R.string.settings_status_enabled),
                missingLabel = getString(R.string.settings_status_disabled),
            ) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
        )
        castCard.addView(spacer(8))

        val batteryExempt = isBatteryOptimizationIgnored()
        castCard.addView(
            permissionRow(
                title = getString(R.string.settings_battery_title),
                subtitle = getString(R.string.settings_battery_sub),
                granted = batteryExempt,
                grantedLabel = getString(R.string.settings_battery_exempt),
                missingLabel = getString(R.string.settings_battery_not_exempt),
            ) {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName"),
                        ),
                    )
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            },
        )
        castCard.addView(spacer(8))
        castCard.addView(buildQuickTileRow())
        root.addView(castCard)

        // —— 卡片 3：连接与调试（运行日志直达 + 高级调试默认折叠） ——
        root.addView(UiComponents.sectionTitle(this, palette, getString(R.string.settings_section_debug)))
        val debugCard = UiComponents.panelCard(this, palette, padDp = 14)

        val logSizeLabel = AppLogStore.formatSize(AppLog.totalSizeBytes(this))
        val logRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startActivity(Intent(this@SettingsActivity, LogViewerActivity::class.java))
            }
        }
        val logMeta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        logMeta.addView(
            TextView(this).apply {
                text = getString(R.string.settings_logs_title)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
            },
        )
        logMeta.addView(
            TextView(this).apply {
                text = getString(R.string.settings_logs_sub_fmt, logSizeLabel)
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(2), 0, 0)
            },
        )
        logRow.addView(logMeta)
        logRow.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_ui_chevron_right)
                setColorFilter(palette.textSecondary)
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
            },
        )
        debugCard.addView(logRow)
        debugCard.addView(
            View(this).apply {
                setBackgroundColor(palette.panelBorder)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(1).coerceAtLeast(1),
                ).apply { bottomMargin = dp(10) }
            },
        )

        val debugBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (debugExpanded) View.VISIBLE else View.GONE
            setPadding(0, dp(10), 0, 0)
        }
        val chevron = ImageView(this).apply {
            setImageResource(if (debugExpanded) R.drawable.ic_ui_chevron_down else R.drawable.ic_ui_chevron_right)
            setColorFilter(palette.textSecondary)
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
        }
        val debugHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener {
                debugExpanded = !debugExpanded
                debugBody.visibility = if (debugExpanded) View.VISIBLE else View.GONE
                chevron.setImageResource(
                    if (debugExpanded) R.drawable.ic_ui_chevron_down else R.drawable.ic_ui_chevron_right,
                )
            }
        }
        val debugMeta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        debugMeta.addView(
            TextView(this).apply {
                text = getString(R.string.settings_debug_header)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
            },
        )
        debugMeta.addView(
            TextView(this).apply {
                text = getString(R.string.settings_debug_sub)
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(2), 0, 0)
            },
        )
        debugHeader.addView(debugMeta)
        debugHeader.addView(chevron)
        debugCard.addView(debugHeader)

        buildDebugBody(debugBody)
        debugCard.addView(debugBody)
        root.addView(debugCard)

        scrollHost.setContent(root, palette.bgCanvas)
        if (intent.getBooleanExtra(EXTRA_SHOW_CAPTURE_ENGINE, false)) {
            // The initial render can be replaced by onResume before layout.
            // Consume the request only on the attached page, once.
            root.post {
                if (root.isAttachedToWindow && intent.getBooleanExtra(EXTRA_SHOW_CAPTURE_ENGINE, false)) {
                    intent.removeExtra(EXTRA_SHOW_CAPTURE_ENGINE)
                    scrollHost.scrollView?.scrollTo(0, (castCard.top - dp(40)).coerceAtLeast(0))
                }
            }
        }
    }

    private fun buildDebugBody(body: LinearLayout) {
        // 手动添加音箱 IP
        body.addView(fieldLabel(getString(R.string.settings_manual_ip_label)))
        val manualRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val manualFeedback = TextView(this).apply {
            textSize = 11.5f
            setTextColor(palette.textSecondary)
            setPadding(dp(2), dp(4), 0, dp(8))
            visibility = View.GONE
        }
        val manualIps = UiComponents.styledEditText(this, palette, getString(R.string.settings_manual_ip_hint)).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        manualRow.addView(manualIps)
        manualRow.addView(
            UiComponents.tonalButton(this, palette, getString(R.string.settings_manual_ip_add), primary = true) {
                val ips = manualIps.text.toString().split(',')
                    .map { it.trim() }
                    .filter { it.matches(Regex("""\d+\.\d+\.\d+\.\d+""")) }
                if (ips.isEmpty()) {
                    manualFeedback.text = getString(R.string.settings_manual_ip_invalid)
                    manualFeedback.setTextColor(palette.statusWarning)
                    manualFeedback.visibility = View.VISIBLE
                    return@tonalButton
                }
                val existing = deviceStore.loadDevices()
                val extra = ips.map { ip ->
                    CastRouteSelection.Device(
                        id = ip,
                        name = getString(R.string.settings_manual_ip_prefix, ip),
                        kind = CastRouteSelection.Kind.SPEAKER,
                        castable = true,
                        protocol = CastProtocol.MIPLAY,
                    )
                }
                val merged = (existing + extra).distinctBy { it.id }
                deviceStore.saveDevices(merged)
                devicesChanged = true
                manualIps.setText("")
                manualFeedback.text = getString(R.string.settings_manual_ip_added, ips.joinToString(", "))
                manualFeedback.setTextColor(palette.statusSuccess)
                manualFeedback.visibility = View.VISIBLE
            },
        )
        body.addView(manualRow)
        body.addView(manualFeedback)

        // 音源模式
        body.addView(fieldLabel(getString(R.string.settings_source_mode_label)))
        body.addView(
            UiComponents.segmentedControl(
                context = this,
                palette = palette,
                labels = listOf(
                    getString(R.string.settings_source_mode_app),
                    getString(R.string.settings_source_mode_silent),
                ),
                initialIndex = if (settingsStore.sourceMode == "silent") 1 else 0,
            ) { idx ->
                settingsStore.sourceMode = if (idx == 1) "silent" else "app"
            },
        )
        body.addView(spacer(10))

        // 播放缓冲延迟（输入框 + 生效按钮：投送中直接热重锚 TIME_OFFSET 生效，待机时保存并下次连接生效）
        val autoMs = CastService.autoDelayMs(this)
        body.addView(fieldLabel(getString(R.string.settings_delay_label, autoMs)))
        val delayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val delayFeedback = TextView(this).apply {
            textSize = 11.5f
            setTextColor(palette.textTertiary)
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        val delayEdit = UiComponents.styledEditText(
            context = this,
            palette = palette,
            hintText = getString(R.string.settings_delay_hint, autoMs),
            inputTypeFlags = InputType.TYPE_CLASS_NUMBER,
        ).apply {
            imeOptions = EditorInfo.IME_ACTION_DONE
            if (settingsStore.delayMs > 0) setText(settingsStore.delayMs.toString())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        val applyDelayAction = {
            val raw = delayEdit.text.toString().trim()
            val parsed = if (raw.isEmpty()) 0 else raw.toIntOrNull()
            if (parsed == null || (parsed != 0 && parsed !in 50..5000)) {
                delayFeedback.text = getString(R.string.settings_delay_invalid, autoMs)
                delayFeedback.setTextColor(palette.statusWarning)
                delayFeedback.visibility = View.VISIBLE
            } else {
                settingsStore.delayMs = parsed
                val effectiveMs = if (parsed > 0) parsed else autoMs
                val autoSuffix = if (parsed == 0) getString(R.string.settings_delay_auto_suffix) else ""
                val lowHint = if (effectiveMs < 250) getString(R.string.settings_delay_low_hint) else ""
                runCatching {
                    getSystemService(InputMethodManager::class.java)
                        ?.hideSoftInputFromWindow(delayEdit.windowToken, 0)
                }
                delayEdit.clearFocus()
                if (CastService.running.get()) {
                    startService(
                        Intent(this, CastService::class.java)
                            .setAction(CastService.ACTION_SET_DELAY)
                            .putExtra(CastService.EXTRA_DELAY, effectiveMs),
                    )
                    delayFeedback.text = getString(R.string.settings_delay_applied_live, effectiveMs, autoSuffix, lowHint)
                    delayFeedback.setTextColor(if (effectiveMs < 250) palette.statusWarning else palette.statusSuccess)
                } else {
                    delayFeedback.text = getString(R.string.settings_delay_saved, effectiveMs, autoSuffix, lowHint)
                    delayFeedback.setTextColor(if (effectiveMs < 250) palette.statusWarning else palette.statusSuccess)
                }
                delayFeedback.visibility = View.VISIBLE
            }
        }
        delayEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyDelayAction()
                true
            } else {
                false
            }
        }
        delayRow.addView(delayEdit)
        delayRow.addView(
            UiComponents.tonalButton(this, palette, getString(R.string.settings_delay_apply), primary = true) {
                applyDelayAction()
            },
        )
        body.addView(delayRow)
        body.addView(delayFeedback)
        body.addView(spacer(10))

        // 房间参考模式
        body.addView(fieldLabel(getString(R.string.settings_ref_label)))
        val refValues = listOf("", "single_room", "multi_room", "stereo")
        val refLabels = listOf(
            getString(R.string.settings_ref_auto),
            getString(R.string.settings_ref_single),
            getString(R.string.settings_ref_multi),
            getString(R.string.settings_ref_stereo),
        )
        body.addView(
            UiComponents.segmentedControl(
                context = this,
                palette = palette,
                labels = refLabels,
                initialIndex = refValues.indexOf(settingsStore.refFunction).coerceAtLeast(0),
            ) { idx ->
                settingsStore.refFunction = refValues[idx]
            },
        )
        body.addView(spacer(10))

        // 认证模式
        body.addView(fieldLabel(getString(R.string.settings_auth_label)))
        body.addView(
            UiComponents.segmentedControl(
                context = this,
                palette = palette,
                labels = listOf(
                    getString(R.string.settings_auth_auto),
                    getString(R.string.settings_auth_legacy),
                    getString(R.string.settings_auth_safety),
                ),
                initialIndex = settingsStore.authMode,
            ) { idx ->
                settingsStore.authMode = idx
            },
        )
        body.addView(
            TextView(this).apply {
                text = CaptureSelectionLayers.settingsHint(this@SettingsActivity)
                textSize = 11f
                setTextColor(palette.textTertiary)
                setPadding(dp(2), dp(10), dp(2), 0)
            },
        )

        if (BuildConfig.IS_ACCEPTANCE) {
            body.addView(
                TextView(this).apply {
                    text = getString(R.string.settings_acceptance_hint)
                    textSize = 11f
                    setTextColor(palette.statusWarning)
                    setPadding(dp(2), dp(8), dp(2), 0)
                },
            )
        }
        if (LocalFilterAcceptanceGate.exposeLocalProbeEntry(BuildConfig.IS_ACCEPTANCE)) {
            body.addView(spacer(10))
            localProbeStatus = TextView(this).apply {
                text = if (LocalFilterProbeService.running.get()) {
                    LocalFilterProbeService.lastProbe.ifBlank { LocalFilterProbeService.lastEvent }
                } else {
                    getString(R.string.settings_local_probe_idle)
                }
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(dp(2), 0, dp(2), dp(6))
            }
            body.addView(localProbeStatus)
            localProbeBtn = UiComponents.tonalButton(
                context = this,
                palette = palette,
                label = if (LocalFilterProbeService.running.get()) {
                    getString(R.string.settings_local_probe_stop)
                } else {
                    getString(R.string.settings_local_probe_start)
                },
            ) {
                if (LocalFilterProbeService.running.get()) stopLocalProbe() else startLocalFilterAcceptance()
            }
            body.addView(localProbeBtn)
        }
    }

    private fun permissionRow(
        title: String,
        subtitle: String,
        granted: Boolean,
        grantedLabel: String,
        missingLabel: String,
        onClick: () -> Unit,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = UiComponents.rippleSurface(
            fillColor = palette.rowIdleBg,
            radiusPx = UiComponents.dpf(this@SettingsActivity, UiPalette.RADIUS_CONTROL_DP.toFloat()),
            rippleColor = palette.ripple,
            strokeColor = palette.rowIdleBorder,
            strokeWidthPx = dp(1).coerceAtLeast(1),
        )
        setPadding(dp(12), dp(11), dp(12), dp(11))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }

        val meta = LinearLayout(this@SettingsActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        meta.addView(
            TextView(this@SettingsActivity).apply {
                text = title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
            },
        )
        meta.addView(
            TextView(this@SettingsActivity).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(2), 0, 0)
            },
        )
        addView(meta)
        addView(
            UiComponents.pillBadge(
                context = this@SettingsActivity,
                bgColor = if (granted) palette.accentSoftBg else palette.controlSurface,
                textColor = if (granted) palette.statusSuccess else palette.textSecondary,
                label = if (granted) grantedLabel else missingLabel,
                dotColor = if (granted) palette.statusSuccess else palette.textTertiary,
            ),
        )
        addView(
            ImageView(this@SettingsActivity).apply {
                setImageResource(R.drawable.ic_ui_chevron_right)
                setColorFilter(palette.textTertiary)
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(4) }
            },
        )
    }

    private fun buildQuickTileRow(): View {
        val canDirectAdd = QuickSettingsTileCompat.canRequestAddTile()
        val added = settingsStore.qsTileAdded
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiComponents.rippleSurface(
                fillColor = palette.rowIdleBg,
                radiusPx = UiComponents.dpf(this@SettingsActivity, 14f),
                rippleColor = palette.ripple,
                strokeColor = palette.rowIdleBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(dp(12), dp(11), dp(12), dp(11))
            isClickable = true
            isFocusable = true
            setOnClickListener { triggerQuickTileAction() }
        }
        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        meta.addView(
            TextView(this).apply {
                text = getString(R.string.settings_qs_tile_title)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
            },
        )
        meta.addView(
            TextView(this).apply {
                text = getString(R.string.settings_qs_tile_sub)
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(2), 0, 0)
            },
        )
        row.addView(meta)
        row.addView(
            UiComponents.pillBadge(
                context = this,
                bgColor = if (added) {
                    if (palette.isDark) Color.argb(38, 52, 211, 153) else Color.argb(28, 16, 185, 129)
                } else {
                    palette.accentSoftBg
                },
                textColor = if (added) palette.statusSuccess else palette.accentBright,
                label = getString(
                    when {
                        added -> R.string.settings_qs_tile_added_badge
                        canDirectAdd -> R.string.settings_qs_tile_add_btn
                        else -> R.string.settings_qs_tile_guide_btn
                    },
                ),
            ),
        )
        return row
    }

    private fun triggerQuickTileAction() {
        if (settingsStore.qsTileAdded) {
            showQuickTileGuideDialog(
                title = getString(R.string.settings_qs_tile_title),
                message = getString(R.string.settings_qs_tile_already_added),
            )
            return
        }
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
                    renderUi()
                    showQuickTileGuideDialog(
                        title = getString(R.string.settings_qs_tile_title),
                        message = getString(R.string.settings_qs_tile_added),
                    )
                }
                QuickSettingsTileCompat.ADD_RESULT_ALREADY_ADDED -> {
                    settingsStore.qsTileAdded = true
                    renderUi()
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

    private fun isNotificationListenerEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val cn = ComponentName(this, NowPlayingNotificationListener::class.java).flattenToString()
        val shortCn = ComponentName(this, NowPlayingNotificationListener::class.java).flattenToShortString()
        return flat.split(':').any { it.equals(cn, ignoreCase = true) || it.equals(shortCn, ignoreCase = true) }
    }

    private fun isBatteryOptimizationIgnored(): Boolean =
        runCatching {
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        }.getOrDefault(false)

    private fun startLocalFilterAcceptance() {
        if (!LocalFilterAcceptanceGate.exposeLocalProbeEntry(BuildConfig.IS_ACCEPTANCE)) return
        val sel = targetStore.loadSelection()
        val pkg = sel?.packageName.orEmpty()
        val cert = sel?.signingCertSha256.orEmpty()
        val gate = LocalFilterAcceptanceGate.validateStart(
            LocalFilterAcceptanceGate.Mode.LOCAL_PCM_PROBE,
            pkg.isNotBlank(),
            0,
        )
        if (gate is LocalFilterAcceptanceGate.StartDecision.Block) {
            localProbeStatus?.text = gate.messageZh
            return
        }
        if (CastService.running.get()) {
            localProbeStatus?.text = getString(R.string.settings_local_probe_stop_cast_first)
            return
        }
        pendingLocalProbe = Intent(this, LocalFilterProbeService::class.java)
            .setAction(LocalFilterProbeService.ACTION_START)
            .putExtra(LocalFilterProbeService.EXTRA_TARGET_PACKAGE, pkg)
            .putExtra(LocalFilterProbeService.EXTRA_TARGET_CERT, cert)
            .putExtra(LocalFilterProbeService.EXTRA_GRANT_SESSION, UUID.randomUUID().toString())
        startActivityForResult(
            getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(),
            REQ_LOCAL_PROBE,
        )
        localProbeStatus?.text = getString(R.string.settings_local_probe_waiting)
    }

    private fun stopLocalProbe() {
        startService(Intent(this, LocalFilterProbeService::class.java).setAction(LocalFilterProbeService.ACTION_STOP))
        localProbeBtn?.text = getString(R.string.settings_local_probe_start)
        localProbeStatus?.text = getString(R.string.settings_local_probe_stopped)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == AutomationAccess.REQUEST_SETUP) {
            automation.setupReturned(resultCode == RESULT_OK)
            return
        }
        if (requestCode == CaptureScopeUi.PICK_FOR_SINGLE) {
            if (resultCode == RESULT_OK) CaptureScopeUi.change(this, settingsStore, CaptureScopeMode.SINGLE_APP)
            return
        }
        if (requestCode == REQ_FEEDBACK_IMAGES) {
            if (resultCode == RESULT_OK && data != null) {
                FeedbackDialogController.deliverPickedImages(collectImageUris(data))
            }
            return
        }
        if (requestCode != REQ_LOCAL_PROBE) return
        val p = pendingLocalProbe ?: return
        pendingLocalProbe = null
        if (resultCode != RESULT_OK || data == null) {
            localProbeStatus?.text = getString(R.string.settings_local_probe_denied)
            return
        }
        startForegroundService(
            p.putExtra(LocalFilterProbeService.EXTRA_PROJ_CODE, resultCode)
                .putExtra(LocalFilterProbeService.EXTRA_PROJ_DATA, data),
        )
        localProbeBtn?.text = getString(R.string.settings_local_probe_stop)
        localProbeStatus?.text = getString(R.string.settings_local_probe_started)
    }

    private fun collectImageUris(data: Intent): List<Uri> {
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) {
            return buildList {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { add(it) }
                }
            }
        }
        return listOfNotNull(data.data)
    }

    private fun buildVolumeGuardSection(card: LinearLayout) {
        val enabled = settingsStore.volumeGuardEnabled
        card.addView(
            UiComponents.switchRow(
                context = this,
                palette = palette,
                title = getString(R.string.settings_volume_guard_title),
                subtitle = getString(R.string.settings_volume_guard_sub),
                initialChecked = enabled,
            ) { checked ->
                settingsStore.volumeGuardEnabled = checked
                VolumeSafetyGuard.syncToNative(settingsStore.volumeGuardPolicy())
                renderUi()
            },
        )
        if (!enabled) return

        val initialLimit = VolumeSafetyGuard.snapSafeLimit(settingsStore.volumeGuardSafeLimit)
        val stepCount = (VolumeSafetyGuard.MAX_SAFE_LIMIT - VolumeSafetyGuard.MIN_SAFE_LIMIT) / VolumeSafetyGuard.STEP
        val limitBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiComponents.roundedDrawable(
                fillColor = palette.rowIdleBg,
                radiusPx = UiComponents.dpf(this@SettingsActivity, UiPalette.RADIUS_CONTROL_DP.toFloat()),
                strokeColor = palette.rowIdleBorder,
                strokeWidthPx = dp(1).coerceAtLeast(1),
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val limitValueView = TextView(this).apply {
            text = "$initialLimit%"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.accentBright)
        }
        header.addView(
            TextView(this).apply {
                text = getString(R.string.settings_volume_limit_title)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        header.addView(limitValueView)
        limitBox.addView(header)

        val hintView = TextView(this).apply {
            text = getString(R.string.settings_volume_limit_hint, initialLimit)
            textSize = 11.5f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(4), 0, dp(4))
        }
        val limitSeek = UiComponents.styledSeekBar(
            context = this,
            activeColor = palette.accent,
            trackColor = palette.trackIdle,
            thumbFillColor = Color.WHITE,
            thumbStrokeColor = palette.accent,
        ).apply {
            max = stepCount
            progress = ((initialLimit - VolumeSafetyGuard.MIN_SAFE_LIMIT) / VolumeSafetyGuard.STEP)
                .coerceIn(0, stepCount)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = (VolumeSafetyGuard.MIN_SAFE_LIMIT + p * VolumeSafetyGuard.STEP)
                        .coerceIn(VolumeSafetyGuard.MIN_SAFE_LIMIT, VolumeSafetyGuard.MAX_SAFE_LIMIT)
                    limitValueView.text = "$v%"
                    hintView.text = getString(R.string.settings_volume_limit_hint, v)
                    if (fromUser) {
                        settingsStore.volumeGuardSafeLimit = v
                        VolumeSafetyGuard.syncToNative(settingsStore.volumeGuardPolicy())
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    val v = (VolumeSafetyGuard.MIN_SAFE_LIMIT + progress * VolumeSafetyGuard.STEP)
                        .coerceIn(VolumeSafetyGuard.MIN_SAFE_LIMIT, VolumeSafetyGuard.MAX_SAFE_LIMIT)
                    settingsStore.volumeGuardSafeLimit = v
                    VolumeSafetyGuard.syncToNative(settingsStore.volumeGuardPolicy())
                }
            })
        }
        limitBox.addView(limitSeek)
        limitBox.addView(hintView)
        card.addView(limitBox)
    }

    private fun controlGroup(name: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(11), dp(12), dp(10))
        background = UiComponents.roundedDrawable(
            fillColor = palette.rowIdleBg,
            radiusPx = UiComponents.dpf(this@SettingsActivity, UiPalette.RADIUS_CONTROL_DP.toFloat()),
            strokeColor = palette.rowIdleBorder,
            strokeWidthPx = dp(1).coerceAtLeast(1),
        )
        tag = name
    }

    private fun volumeKeyGroup(): LinearLayout {
        val group = controlGroup("volume_keys_card")
        group.addView(TextView(this).apply {
            setText(R.string.cast_keys_group)
            setTextColor(palette.textPrimary)
            setTypeface(null, Typeface.BOLD)
            textSize = 15f
        })
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        group.addView(rows)
        keySwitchHost = rows
        keySwitchRender = null
        refreshKeySwitch()
        return group
    }

    private fun addOnDemandKeys(group: LinearLayout, model: KeySwitchRender) {
        val allowTemporaryKeys = model.state.canWrite
        val demandTitle = getString(R.string.cast_keys_on_demand)
        val demandHelp = getString(if (allowTemporaryKeys) R.string.cast_keys_on_demand_help
            else R.string.cast_keys_on_demand_grant)
        group.addView(UiComponents.switchRow(
            context = this, palette = palette, title = demandTitle, subtitle = demandHelp, flat = true,
            initialChecked = model.onDemand,
        ) { checked ->
            if (hasWindowFocus() && !isFinishing && !isDestroyed) {
                if (WirelessDebugControl.canWrite(this)) {
                    settingsStore.volumeKeysOnDemand = checked
                    refreshKeySwitch()
                } else {
                    renderUi()
                    if (checked) automation.offer(OnDemandFeature.VOLUME_KEYS)
                }
            }
        }.apply {
            filterTouchesWhenObscured = true
            tag = R.string.cast_keys_on_demand
            isEnabled = !model.granting
            if (!isEnabled) alpha = 0.7f
            if (!allowTemporaryKeys) {
                // Replace the switch's optimistic toggle. An ungranted option stays off.
                setOnClickListener { automation.offer(OnDemandFeature.VOLUME_KEYS) }
            }
            contentDescription = "$demandTitle\n$demandHelp"
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View, info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Switch::class.java.name
                    info.isCheckable = true
                    info.isChecked = model.onDemand
                }
            }
        })
    }

    private fun switchHeader(label: Int, enabled: Boolean?): LinearLayout {
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            setText(label)
            setTextColor(palette.textPrimary)
            setTypeface(null, Typeface.BOLD)
            textSize = 15f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(UiComponents.pillBadge(
            context = this,
            bgColor = if (enabled == true) palette.accentSoftBg else palette.controlSurface,
            textColor = if (enabled == true) palette.statusSuccess else palette.textSecondary,
            label = getString(when (enabled) {
                true -> R.string.settings_status_enabled
                false -> R.string.settings_status_disabled
                null -> R.string.cast_keys_unknown
            }),
            dotColor = if (enabled == true) palette.statusSuccess else palette.textTertiary,
        ))
        return header
    }

    private fun refreshKeySwitch() {
        val host = keySwitchHost ?: return
        val state = VolumeKeyServiceControl.state(this)
        keySwitchRequest?.let { wanted ->
            // A late binding after the activity was paused is no longer evidence
            // that the user is still completing this in-app request.
            if (SystemClock.elapsedRealtime() >= keySwitchDeadline) {
                keySwitchRequest = null
                keySwitchFailed = true
            } else if (state.settled(wanted)) {
                if (wanted && !settingsStore.remoteKeys) settingsStore.remoteKeys = true
                keySwitchRequest = null
                keySwitchFailed = false
            }
        }
        val pending = keySwitchRequest
        val model = KeySwitchRender(state, pending, keySwitchFailed, settingsStore.remoteKeys,
            automation.grantingVolumeKeys,
            CastService.running.get(), CastService.keysTemporarilyEnabled,
            CastVolumeRoute.current() == CastVolumeRoute.SPEAKER_ROW,
            state.canWrite && settingsStore.volumeKeysOnDemand)
        if (keySwitchRender == model) return
        keySwitchRender = model
        // Rebuild the linked rows together while keeping the card and scroll position.
        host.removeAllViews()
        host.addView(UiComponents.switchRow(
            context = this, palette = palette, title = getString(R.string.cast_remote_title),
            subtitle = getString(R.string.cast_remote_help), flat = true, initialChecked = model.remoteKeys,
        ) { on ->
            settingsStore.remoteKeys = on
            refreshKeySwitch()
        }.apply {
            tag = R.string.cast_remote_title
            filterTouchesWhenObscured = true
            // A delayed service connection must not undo a newer manual opt-out.
            isEnabled = pending != true && !model.granting
            if (!isEnabled) alpha = 0.7f
        })
        val enabled = state.enabled ?: state.connected
        val checked = enabled && !model.temporary
        val direct = state.enabled != null && (state.canWrite || (enabled && state.connected))
        val locked = model.casting || model.temporary
        val message = when {
            pending == true -> R.string.cast_keys_starting
            pending == false -> R.string.cast_keys_stopping
            state.enabled == null -> R.string.cast_keys_unreadable
            model.temporary && !model.remoteKeys -> R.string.cast_keys_temporary_idle
            model.temporary && state.connected -> R.string.cast_keys_temporary
            model.localKeys -> R.string.cast_keys_local
            locked && !enabled -> R.string.cast_keys_locked
            !enabled && model.onDemand && model.remoteKeys -> R.string.cast_keys_ready
            !enabled -> R.string.cast_key_service_help
            !state.connected -> R.string.cast_keys_not_bound
            !model.remoteKeys -> R.string.cast_keys_need_remote
            else -> R.string.cast_keys_on
        }
        host.addView(switchHeader(R.string.cast_key_service_title, state.enabled))
        host.addView(TextView(this).apply {
            setText(R.string.cast_keys_example)
            setTextColor(palette.textSecondary)
            textSize = 12.5f
            setPadding(0, dp(5), 0, 0)
        })
        val title = getString(R.string.cast_keys_usual)
        val subtitle = getString(message)
        val row = UiComponents.switchRow(
            context = this, palette = palette, title = title, subtitle = subtitle, flat = true,
            initialChecked = checked,
        ) { enable ->
            if (keySwitchRequest == null && direct && !locked && !CastService.running.get() && keySwitchHost === host &&
                hasWindowFocus() && !isFinishing && !isDestroyed) {
                keySwitchFailed = !VolumeKeyServiceControl.request(this, enable)
                if (!keySwitchFailed) {
                    keySwitchRequest = enable
                    keySwitchDeadline = SystemClock.elapsedRealtime() + 4500
                    main.removeCallbacks(checkKeySwitch)
                    main.postDelayed(checkKeySwitch, 180)
                }
            }
            keySwitchRender = null
            refreshKeySwitch()
        }.apply {
            filterTouchesWhenObscured = true
            tag = R.string.cast_keys_usual
            isEnabled = direct && !locked && pending == null
            alpha = if (isEnabled) 1f else 0.7f
            contentDescription = "$title。$subtitle"
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View, info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Switch::class.java.name
                    info.isCheckable = true
                    info.isChecked = checked
                }
            }
        }
        host.addView(row)
        if (!locked && pending == null && (!direct || keySwitchFailed || enabled != state.connected)) {
            host.addView(spacer(6))
            host.addView(permissionRow(
                title = getString(R.string.cast_keys_system),
                subtitle = getString(if (!state.canWrite && !checked) R.string.cast_keys_missing_grant
                    else R.string.cast_keys_check_system),
                granted = state.connected,
                grantedLabel = getString(R.string.settings_status_enabled),
                missingLabel = getString(R.string.settings_status_disabled),
            ) {
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            })
        }
        addOnDemandKeys(host, model)
    }

    private fun refreshDebugButton() {
        val host = debugSwitchHost ?: return
        if (settingsStore.captureEngineMode != CaptureEngineMode.WIRELESS_DEBUG) return
        val state = WirelessCardState(
            enabled = WirelessDebugControl.enabled(this),
            granted = WirelessDebugControl.canWrite(this),
            mode = settingsStore.wirelessDebugMode,
            paired = pairedForDebugHint,
            developerReady = runCatching {
                Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
            }.getOrDefault(false),
            casting = CastService.running.get(),
            temporary = CastService.wirelessTemporarilyEnabled,
            busy = automation.wirelessGrantPending,
            timeoutMs = adbTimeout.current,
        )
        if (renderedDebugState == state) return
        renderedDebugState = state
        host.removeAllViews()
        host.addView(switchHeader(R.string.wifi_debug_title, state.enabled))
        host.addView(UiComponents.switchRow(this, palette, getString(R.string.wifi_debug_usual),
            initialChecked = state.usual, flat = true) { target ->
            if (state.manualAllowed && hasWindowFocus() && !isFinishing && !isDestroyed &&
                !CastService.running.get() && !CastService.wirelessTemporarilyEnabled &&
                settingsStore.captureEngineMode == CaptureEngineMode.WIRELESS_DEBUG &&
                WirelessDebugControl.canWrite(this)) {
                when (WirelessDebugControl.request(this, target)) {
                    WirelessDebugControl.Result.USE_SETTINGS ->
                        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                    WirelessDebugControl.Result.NEED_WIFI ->
                        android.widget.Toast.makeText(this, R.string.wifi_debug_need_wifi, android.widget.Toast.LENGTH_SHORT).show()
                    WirelessDebugControl.Result.SUBMITTED -> Unit
                }
            }
            renderedDebugState = null
            refreshDebugButton()
        }.apply {
            tag = R.string.wifi_debug_usual
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View, info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Switch::class.java.name
                    info.isCheckable = true
                    info.isChecked = state.usual
                }
            }
            filterTouchesWhenObscured = true
            isEnabled = state.manualAllowed
            minimumHeight = dp(48)
            if (!isEnabled) alpha = .6f
        })
        host.addView(TextView(this).apply {
            setText(R.string.debug_mode_title)
            setTextColor(palette.textPrimary)
            textSize = 14f
            setPadding(dp(2), dp(3), dp(2), dp(7))
        })
        host.addView(wirelessModeSelector(state))
        host.addView(TextView(this).apply {
            text = listOfNotNull(state.mode.description, state.hint).joinToString("\n") { getString(it) }
            setTextColor(palette.textSecondary)
            textSize = 12f
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(2), dp(8), dp(2), dp(2))
        })
        if (Build.VERSION.SDK_INT >= 30) addTimeoutSwitch(host, state)
        if (!state.granted && !state.casting) host.addView(UiComponents.tonalButton(this, palette,
            getString(R.string.wifi_debug_open_settings)) {
            if (hasWindowFocus()) runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
        }.apply { filterTouchesWhenObscured = true })
    }

    private fun addTimeoutSwitch(host: LinearLayout, state: WirelessCardState) {
        val disabled = state.timeoutMs == 0L
        val available = !state.busy && state.timeoutMs != null && (state.paired || disabled)
        val row = UiComponents.switchRow(this, palette, getString(R.string.adb_timeout_title),
            initialChecked = disabled, flat = true) { next ->
            if (available && hasWindowFocus() && !isFinishing && !isDestroyed &&
                adbTimeout.current == state.timeoutMs && next != disabled) {
                if (WirelessDebugControl.canWrite(this)) {
                    val result = adbTimeout.setDisabled(next, state.timeoutMs)
                    val message = when {
                        result != AdbAuthorizationTimeout.Result.APPLIED -> R.string.adb_timeout_failed
                        next -> R.string.adb_timeout_done
                        else -> R.string.adb_timeout_restored
                    }
                    android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
                } else {
                    automation.offer(if (next) OnDemandFeature.DISABLE_AUTH_TIMEOUT
                        else OnDemandFeature.RESTORE_AUTH_TIMEOUT)
                }
            }
            // The switch reflects the OS, including external changes and failed writes.
            renderedDebugState = null
            refreshDebugButton()
        }.apply {
            tag = R.string.adb_timeout_title
            isEnabled = available
            filterTouchesWhenObscured = true
            minimumHeight = dp(48)
            if (!available) alpha = .6f
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View, info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Switch::class.java.name
                    info.isCheckable = true
                    info.isChecked = disabled
                }
            }
        }
        host.addView(row)
        val summary = when (val timeout = state.timeoutMs) {
            null -> getString(R.string.adb_timeout_unknown)
            0L -> getString(R.string.adb_timeout_on, adbTimeout.duration(adbTimeout.restoreValue))
            else -> getString(R.string.adb_timeout_off, adbTimeout.duration(timeout))
        }
        host.addView(TextView(this).apply {
            text = summary + "\n" + getString(R.string.adb_timeout_scope)
            setTextColor(palette.textSecondary)
            textSize = 12f
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(2), 0, dp(2), dp(2))
        })
    }

    private fun wirelessModeSelector(state: WirelessCardState): LinearLayout {
        val modes = WirelessDebugMode.entries
        fun pick(mode: WirelessDebugMode) {
            // Render the verified preference again before launching a permission guide.
            // A cancelled request must never leave the tapped option highlighted.
            var request: OnDemandFeature? = null
            if (!automation.wirelessGrantPending && hasWindowFocus() && !isFinishing && !isDestroyed &&
                settingsStore.captureEngineMode == CaptureEngineMode.WIRELESS_DEBUG) {
                if (!mode.automatic || WirelessDebugControl.canWrite(this)) {
                    settingsStore.wirelessDebugMode = mode
                } else {
                    request = if (mode == WirelessDebugMode.KEEP_ON)
                        OnDemandFeature.WIRELESS_KEEP else OnDemandFeature.WIRELESS_SMART
                }
            }
            renderedDebugState = null
            refreshDebugButton()
            request?.let { automation.offer(it) }
        }
        val strip = UiComponents.segmentedControl(this, palette, modes.map { getString(it.label) },
            modes.indexOf(state.mode)) { pick(modes[it]) }
        strip.tag = "wireless_modes"
        modes.forEachIndexed { i, mode ->
            (strip.getChildAt(i) as TextView).apply {
                tag = mode.label
                isSelected = mode == state.mode
                isEnabled = !state.busy
                filterTouchesWhenObscured = true
                minimumHeight = dp(42)
                setPadding(dp(2), dp(6), dp(2), dp(6))
                setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.RadioButton::class.java.name
                        info.isCheckable = true
                        info.isChecked = host.isSelected
                    }
                }
                if (isSelected && mode.automatic && !state.granted) setOnClickListener { pick(mode) }
            }
        }
        return strip
    }

    private fun buildCaptureEngineSection(card: LinearLayout) {
        val caps = CaptureEngineCapabilities.forSdkInt(Build.VERSION.SDK_INT)
        card.addView(
            TextView(this).apply {
                text = getString(R.string.settings_capture_engine_title)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
                setPadding(dp(2), 0, 0, dp(8))
            },
        )
        // 推荐的无感模式放左侧，兼容旧机投屏放右侧，引导优先使用无感
        val engines = listOf(CaptureEngineMode.WIRELESS_DEBUG, CaptureEngineMode.STANDARD)
        val engineIdx = engines.indexOf(settingsStore.captureEngineMode).coerceAtLeast(0)
        card.addView(
            UiComponents.segmentedControl(
                context = this,
                palette = palette,
                labels = engines.map { it.label(this) },
                initialIndex = engineIdx,
            ) { idx ->
                settingsStore.captureEngineMode = engines[idx]
                renderUi()
            },
        )
        val wireless = settingsStore.captureEngineMode == CaptureEngineMode.WIRELESS_DEBUG
        val pendingEngine = CastService.running.get() && CastService.activeEngineMode != settingsStore.captureEngineMode
        card.addView(
            TextView(this).apply {
                text = getString(when {
                    pendingEngine -> R.string.scope_engine_restart
                    wireless -> R.string.settings_capture_engine_sub
                    else -> R.string.projection_scope_help
                })
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(dp(4), dp(6), dp(4), 0)
            },
        )
        if (!wireless) return
        card.addView(
            TextView(this).apply {
                text = caps.tierSummary(this@SettingsActivity)
                textSize = 11.5f
                setTextColor(palette.textTertiary)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            },
        )

        if (!caps.supportsWirelessDebugEngine) {
            card.addView(
                TextView(this).apply {
                    text = getString(R.string.settings_wireless_unsupported_hint)
                    textSize = 11.5f
                    setTextColor(palette.statusWarning)
                    setPadding(dp(4), dp(2), dp(4), dp(4))
                },
            )
            return
        }

        card.addView(spacer(6))
        card.addView(fieldLabel(getString(R.string.settings_capture_scope_title)))
        val scopes = CaptureScopeUi.choices
        val scopeIdx = scopes.indexOf(settingsStore.captureScopeMode).coerceAtLeast(0)
        card.addView(
            UiComponents.segmentedControl(
                context = this,
                palette = palette,
                labels = scopes.map { it.label(this) },
                initialIndex = scopeIdx,
            ) { idx ->
                CaptureScopeUi.change(this, settingsStore, scopes[idx])
                renderUi()
            },
        )
        if (settingsStore.captureScopeMode == CaptureScopeMode.SINGLE_APP && !caps.supportsShellSingleAppPolicy) {
            card.addView(
                TextView(this).apply {
                    text = getString(R.string.settings_scope_api30_hint)
                    textSize = 11.5f
                    setTextColor(palette.statusWarning)
                    setPadding(dp(4), dp(6), dp(4), dp(2))
                },
            )
        }

        val pairing = PairingNotificationGuide.keyStore(this)
        val paired = pairing.isPaired()
        val repair = pairing.trust.rejected
        pairedForDebugHint = paired
        card.addView(spacer(8))
        card.addView(
            permissionRow(
                title = getString(R.string.settings_wireless_pair_title),
                subtitle = if (repair) {
                    getString(R.string.adb_pairing_help)
                } else if (paired) {
                    getString(R.string.settings_wireless_pair_sub_done)
                } else {
                    getString(R.string.settings_wireless_pair_sub_todo)
                },
                granted = paired,
                grantedLabel = getString(R.string.settings_wireless_paired),
                missingLabel = getString(if (repair) R.string.adb_recheck else R.string.settings_wireless_unpaired),
            ) {
                openWirelessDebugGuide(autoVerify = paired)
            },
        )
    }

    private fun openWirelessDebugGuide(autoVerify: Boolean) {
        startActivity(
            Intent(this, WirelessDebugGuideActivity::class.java)
                .putExtra(WirelessDebugGuideActivity.EXTRA_AUTO_VERIFY, autoVerify),
        )
    }

    private fun buildFeedbackEntryRow(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiComponents.rippleSurface(
                fillColor = Color.TRANSPARENT,
                radiusPx = UiComponents.dpf(this@SettingsActivity, 10f),
                rippleColor = palette.ripple,
            )
            setPadding(dp(10), dp(12), dp(10), dp(12))
            isClickable = true
            isFocusable = true
            // Open the public chooser without pre-filling logs or device identifiers.
            setOnClickListener {
                val support = com.cozyting.app.update.UpdateConfig.SUPPORT_URL
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(support)))
                }.onFailure {
                    android.widget.Toast.makeText(context, support, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        row.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_ui_info)
                setColorFilter(palette.accent)
                background = UiComponents.roundedDrawable(palette.accentSoftBg, UiComponents.dpf(this@SettingsActivity, 999f))
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                    marginEnd = dp(10)
                }
            },
        )
        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        meta.addView(
            TextView(this).apply {
                text = getString(R.string.about_feedback_title)
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
            },
        )
        meta.addView(
            TextView(this).apply {
                text = getString(R.string.about_feedback_sub)
                textSize = 11.5f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(2), 0, 0)
            },
        )
        row.addView(meta)
        row.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_ui_chevron_right)
                setColorFilter(palette.textTertiary)
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
            },
        )
        return row
    }

    private fun showFeedbackDialog() {
        runCatching { feedbackDialog?.dismiss() }
        feedbackDialog = FeedbackDialogController.show(
            activity = this,
            palette = palette,
            onRequestPickImages = { maxRemaining ->
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    type = "image/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, maxRemaining > 1)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivityForResult(
                    Intent.createChooser(intent, getString(R.string.feedback_screenshots_add)),
                    REQ_FEEDBACK_IMAGES,
                )
            },
        ) {
            feedbackDialog = null
        }
    }

    private fun buildAboutAndUpdateCard(card: LinearLayout) {
        val state = AppUpdateManager.state
        val displayVer = AppUpdateManager.currentDisplayVersion()
        val readyDecision = (state as? UpdateCheckState.Ready)?.decision
        val hasNew = readyDecision?.hasNewerVersion == true
        val isChecking = state is UpdateCheckState.Checking

        card.setPadding(dp(14), dp(4), dp(14), dp(4))
        val aboutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiComponents.rippleSurface(
                fillColor = Color.TRANSPARENT,
                radiusPx = UiComponents.dpf(this@SettingsActivity, 10f),
                rippleColor = palette.ripple,
            )
            setPadding(dp(2), dp(12), dp(2), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startActivity(Intent(this@SettingsActivity, AboutActivity::class.java))
            }
        }
        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        meta.addView(
            TextView(this).apply {
                text = getString(R.string.title_about)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.textPrimary)
            },
        )
        meta.addView(
            TextView(this).apply {
                text = AboutActivity.formatUpdateSubtitle(this@SettingsActivity, settingsStore, state)
                textSize = 11.5f
                setTextColor(
                    when {
                        state is UpdateCheckState.Failed -> palette.statusWarning
                        hasNew -> palette.accentBright
                        else -> palette.textSecondary
                    },
                )
                setPadding(0, dp(2), 0, 0)
            },
        )
        aboutRow.addView(meta)

        when {
            isChecking -> {
                aboutRow.addView(
                    UiComponents.pillBadge(
                        this,
                        palette.accentSoftBg,
                        palette.accentBright,
                        getString(R.string.settings_update_pill_checking),
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginEnd = dp(4) }
                    },
                )
            }
            hasNew -> {
                val dotSize = dp(7)
                aboutRow.addView(
                    View(this).apply {
                        background = UiComponents.roundedDrawable(palette.accentBright, dotSize / 2f)
                        layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                            marginEnd = dp(6)
                        }
                    },
                )
                aboutRow.addView(
                    UiComponents.pillBadge(
                        this,
                        palette.accent,
                        Color.WHITE,
                        readyDecision!!.latestTag.ifBlank { "v${readyDecision.latestVersion}" },
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginEnd = dp(4) }
                    },
                )
            }
            else -> {
                aboutRow.addView(
                    TextView(this).apply {
                        text = "v$displayVer"
                        textSize = 12f
                        setTextColor(palette.textSecondary)
                        setPadding(0, 0, dp(4), 0)
                    },
                )
            }
        }
        aboutRow.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_ui_chevron_right)
                setColorFilter(palette.textTertiary)
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
            },
        )
        card.addView(aboutRow)
    }

    private fun fieldLabel(textStr: String): TextView = TextView(this).apply {
        text = textStr
        textSize = 12f
        setTypeface(null, Typeface.BOLD)
        setTextColor(palette.textSecondary)
        setPadding(dp(2), dp(2), 0, dp(6))
    }

    private fun spacer(heightDp: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp))
    }

    private fun dp(v: Int) = UiComponents.dp(this, v)
}

internal data class WirelessCardState(
    val enabled: Boolean, val granted: Boolean, val mode: WirelessDebugMode,
    val paired: Boolean, val developerReady: Boolean, val casting: Boolean,
    val temporary: Boolean, val busy: Boolean = false,
    val timeoutMs: Long? = null,
) {
    // The badge is live. An automatic off-to-on change never moves the usual switch.
    val usual get() = enabled && !temporary
    val manualAllowed get() = granted && !casting && !temporary && !busy
    val hint: Int? get() = when {
        busy -> R.string.access_busy
        mode.automatic && !granted -> R.string.wifi_debug_no_permission
        casting || temporary -> R.string.wifi_debug_during_cast
        !paired -> R.string.wifi_debug_pair_first
        mode.automatic && !developerReady -> R.string.wifi_debug_dev_first
        !granted -> R.string.debug_mode_suggest
        else -> null
    }
}
