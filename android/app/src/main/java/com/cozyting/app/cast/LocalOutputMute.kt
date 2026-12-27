package com.cozyting.app.cast

/**
 * 投送到音箱时尝试关闭本机扬声器/耳机的 STREAM_MUSIC 出声，同时尽量保住 AudioPlaybackCapture。
 *
 * ## 选用 API
 * - `AudioManager.adjustStreamVolume(STREAM_MUSIC, ADJUST_MUTE, 0)` / `ADJUST_UNMUTE`
 * - 恢复时若仍静音则 UNMUTE；并按 [restoreVolumeIndex] 决定是否 `setStreamVolume` 回到 mute 前索引
 *
 * ## 为何不用「直接 mute 就宣称成功」
 * AOSP 上 STREAM_MUSIC mute/volume 会进入 AudioFlinger 的 stream 衰减路径；
 * AudioPlaybackCapture 混音是否在衰减之前取流因机型/厂商而异。
 * **没有捕获能量探针证据时，不得声称「本机已静音且捕获仍有音频」。**
 *
 * ## 失败回退 / 未验证
 * mute 后若捕获 RMS/peak 从「有声」跌到「静音阈值以下」并持续 [verifySilentSamples] 次，
 * 立即 UNMUTE 并标记 [Status.UNAVAILABLE_CAPTURE_SILENCED]。
 * 若始终全零且达到 [maxPendingSamplesWithoutEnergy]，标记 [Status.UNVERIFIED_NO_CAPTURE_ENERGY]
 *（明确未验证，不假通过）。
 *
 * 不做：重启音箱、改系统路由权限、提权、MODIFY_AUDIO_ROUTING 私有 API。
 */
class LocalOutputMute(
    private val volume: StreamMusicVolume,
    private val verifySilentSamples: Int = 4,
    private val energyFloor: Double = 80.0,
    private val maxPendingSamplesWithoutEnergy: Int = 24,
    private val restoreVolumeIndex: Boolean = true,
    /**
     * 初始验证窗所需有声采样数：达到后锁定探针通过（`probeLocked=true`），
     * 后续切歌间隙或暂停造成的静音不再误触发回退 UNMUTE（修复 #3）。
     */
    private val verifyAudibleSamples: Int = 6,
    private val journal: Journal? = null,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    /** A receipt exists only for a positive, previously audible media stream
     * muted by this app. It is independent of pairing and mixer settings. */
    interface Journal {
        fun pending(): Int?
        fun remember(index: Int)
        fun confirmed()
        fun refresh()
        fun clear()
    }
    enum class Policy {
        /** 静音本机全局 STREAM_MUSIC（会影响同流其它视频 App，公开 API 限制）。 */
        GLOBAL_STREAM_MUTE,
        /** 保留本机 STREAM_MUSIC 出声（其它视频 App 有声，但所选音乐 App 本机也会出声）。 */
        KEEP_LOCAL_OUTPUT,
    }

    enum class Status {
        IDLE,
        /** 已 mute，等待捕获探针确认。 */
        PENDING_VERIFY,
        /** 探针确认：本机 mute 后捕获仍有能量。 */
        ACTIVE_VERIFIED,
        /** 初始探针窗口内 mute 导致捕获变静，已回退。 */
        UNAVAILABLE_CAPTURE_SILENCED,
        /** 投送期间系统或按键解除了 STREAM_MUSIC 静音（禁止循环强制重静音）。 */
        EXTERNAL_UNMUTED,
        /** 捕获持续近零，未能验证本机静音与捕获是否解耦（非假通过）。 */
        UNVERIFIED_NO_CAPTURE_ENERGY,
        /** 已恢复本机音量（停止投送）。 */
        RESTORED,
        PRESERVED_MUTE,
        RESTORE_PENDING,
        /** 静音测试源等场景跳过。 */
        SKIPPED,
    }

    data class Snapshot(
        val status: Status,
        val api: String,
        val savedIndex: Int?,
        val messageZh: String,
        val streamMuted: Boolean = false,
        val probeLocked: Boolean = false,
        val policy: Policy = Policy.GLOBAL_STREAM_MUTE,
    )

    interface StreamMusicVolume {
        fun getIndex(): Int
        fun getMaxIndex(): Int
        fun isMuted(): Boolean
        fun mute()
        fun unmute()
        fun setIndex(index: Int)
        fun outputKey(): String? = null
    }

    private var status: Status = Status.IDLE
    private var savedIndex: Int? = null
    private var ownsMute = false
    private var hadEnergyBeforeOrDuring: Boolean = false
    private var audibleCount: Int = 0
    private var probeLocked: Boolean = false
    private var activePolicy: Policy = Policy.GLOBAL_STREAM_MUTE
    private var silentStreak: Int = 0
    private var pendingZeroStreak: Int = 0

    // An external unmute still releases ownership immediately. Retain only a
    // short-lived candidate in memory in case a VoIP app unmuted media just
    // before Android announced communication mode. Never persist this intent.
    private class CallCandidate(val index: Int, val outputs: String) {
        var unmutedAt: Long? = null
        var inCall = false
        var returnedAt: Long? = null
    }
    private var call: CallCandidate? = null

    /** Only reapply a verified Link-owned mute once, after returning to NORMAL.
     * In particular a volume key, a media pause or a focus gain cannot arm it. */
    @Synchronized internal fun communicationMode(communicating: Boolean): Snapshot? {
        val c = call ?: return null
        val now = elapsedMs()
        if (activePolicy != Policy.GLOBAL_STREAM_MUTE) { call = null; return null }
        if (communicating) {
            if (!c.inCall && c.unmutedAt?.let { now - it !in 0..1500L } == true) {
                call = null
                return null
            }
            c.inCall = true
            c.returnedAt = null
            return null
        }
        if (c.inCall) {
            c.inCall = false
            c.returnedAt = now
        }
        val ended = c.returnedAt
        if (ended == null) {
            if (c.unmutedAt?.let { now - it > 1500L } == true) call = null
            return null
        }
        // Some dialers explicitly unmute STREAM_MUSIC after posting MODE_NORMAL.
        val delay = now - ended
        if (delay > 1600L) {
            c.returnedAt = null
            if (!ownsMute) call = null
            return null
        }
        if (delay < 70L || runCatching { volume.isMuted() }.getOrDefault(true)) return null
        call = null
        val unchanged = runCatching {
            volume.getIndex() == c.index && volume.outputKey() == c.outputs && !volume.isMuted()
        }.getOrDefault(false)
        if (!unchanged) return null
        return beginMuteForCast()
    }

    @Synchronized fun snapshot(): Snapshot {
        val mutedNow = runCatching { volume.isMuted() }.getOrDefault(false)
        return Snapshot(
            status = status,
            api = "AudioManager.adjustStreamVolume(STREAM_MUSIC, ADJUST_MUTE|UNMUTE, 0)",
            savedIndex = savedIndex,
            messageZh = when (status) {
                Status.IDLE -> "本机出声（未尝试静音）"
                Status.PENDING_VERIFY -> "已请求全局 STREAM_MUSIC mute，等待捕获探针…"
                Status.ACTIVE_VERIFIED ->
                    if (probeLocked) {
                        "本机全局 STREAM_MUSIC 已静音（探针已锁定，切歌保持静音；同流视频 App 也会静音）"
                    } else {
                        "本机 STREAM_MUSIC 已 mute；捕获探针仍有能量（估计）"
                    }
                Status.UNAVAILABLE_CAPTURE_SILENCED -> "本机静音会连带静音捕获，已回退；本机仍出声"
                Status.EXTERNAL_UNMUTED -> "系统或按键已解除 STREAM_MUSIC 静音（不做循环强行重静音）；本机与音箱可能同时出声"
                Status.UNVERIFIED_NO_CAPTURE_ENERGY -> "捕获持续近零，本机静音未能验证（未假通过）"
                Status.RESTORED -> "已恢复本机 STREAM_MUSIC"
                Status.PRESERVED_MUTE -> "保留原有媒体静音"
                Status.RESTORE_PENDING -> "媒体静音尚未解除"
                Status.SKIPPED ->
                    if (activePolicy == Policy.KEEP_LOCAL_OUTPUT) {
                        "已按设置保留本机 STREAM_MUSIC 出声（Android 普通权限无单 App 本机静音公开 API）"
                    } else {
                        "已跳过本机静音（非 App 捕获源）"
                    }
            },
            streamMuted = mutedNow,
            probeLocked = probeLocked,
            policy = activePolicy,
        )
    }

    @Synchronized fun skip(reason: String = "non-app source"): Snapshot {
        call = null
        if (ownsMute) restoreInternal(false)
        activePolicy = Policy.GLOBAL_STREAM_MUTE
        probeLocked = false
        audibleCount = 0
        status = Status.SKIPPED
        return snapshot().copy(messageZh = "已跳过本机静音：$reason")
    }

    /** 开始投送后调用：mute 并进入探针窗口。 */
    @Synchronized fun beginMuteForCast(policy: Policy = Policy.GLOBAL_STREAM_MUTE): Snapshot {
        activePolicy = policy
        if (policy == Policy.KEEP_LOCAL_OUTPUT) {
            call = null
            if (ownsMute) restoreInternal(false)
            probeLocked = false
            audibleCount = 0
            silentStreak = 0
            pendingZeroStreak = 0
            status = Status.SKIPPED
            return snapshot()
        }
        val alreadyMuted = runCatching { volume.isMuted() }.getOrElse {
            status = Status.SKIPPED
            return snapshot()
        }
        if (alreadyMuted && (status == Status.ACTIVE_VERIFIED || status == Status.PENDING_VERIFY ||
                status == Status.UNVERIFIED_NO_CAPTURE_ENERGY)) return snapshot()
        call = null
        val pending = if (alreadyMuted) journal?.pending() else null
        savedIndex = if (alreadyMuted) pending else runCatching { volume.getIndex() }.getOrNull()
        ownsMute = pending != null
        hadEnergyBeforeOrDuring = false
        audibleCount = 0
        probeLocked = false
        silentStreak = 0
        pendingZeroStreak = 0
        runCatching {
            if (!alreadyMuted && savedIndex != 0) {
                journal?.clear()
                savedIndex?.takeIf { it > 0 }?.let { journal?.remember(it) }
                volume.mute()
                ownsMute = true
                if (runCatching { volume.isMuted() }.getOrDefault(false)) journal?.confirmed()
            }
            status = Status.PENDING_VERIFY
            val prior = savedIndex
            if (ownsMute && prior != null && prior > 0 && runCatching { volume.isMuted() }.getOrDefault(false)) {
                runCatching { volume.outputKey() }.getOrNull()?.let { call = CallCandidate(prior, it) }
            }
        }.onFailure {
            status = Status.UNAVAILABLE_CAPTURE_SILENCED
            if (!ownsMute) journal?.clear()
            savedIndex = null
        }
        return snapshot()
    }

    /**
     * @param captureEnergy 捕获侧 RMS 或 peak（同一尺度即可）；null = 本拍无样本，忽略。
     */
    @Synchronized fun onCaptureEnergy(captureEnergy: Double?): Snapshot {
        if (status != Status.PENDING_VERIFY &&
            status != Status.ACTIVE_VERIFIED &&
            status != Status.EXTERNAL_UNMUTED &&
            status != Status.UNVERIFIED_NO_CAPTURE_ENERGY
        ) {
            return snapshot()
        }
        if (captureEnergy == null) return snapshot()
        val mutedNow = runCatching { volume.isMuted() }.getOrElse { return snapshot() }
        if (!mutedNow) {
            status = Status.EXTERNAL_UNMUTED
            if (ownsMute) {
                call?.unmutedAt = elapsedMs()
                journal?.clear()
            }
            ownsMute = false
            savedIndex = null
            return snapshot()
        }
        if (ownsMute) journal?.refresh()
        if (status == Status.EXTERNAL_UNMUTED) {
            status = if (probeLocked) Status.ACTIVE_VERIFIED else Status.PENDING_VERIFY
        }
        if (captureEnergy >= energyFloor) {
            hadEnergyBeforeOrDuring = true
            audibleCount++
            if (audibleCount >= verifyAudibleSamples) {
                probeLocked = true
            }
            silentStreak = 0
            pendingZeroStreak = 0
            status = Status.ACTIVE_VERIFIED
            return snapshot()
        }
        // 能量过低
        if (!hadEnergyBeforeOrDuring) {
            // 尚无「有声」基线：不误判为「静音杀掉捕获」；超时则明确未验证
            if (status == Status.PENDING_VERIFY) {
                pendingZeroStreak++
                if (pendingZeroStreak >= maxPendingSamplesWithoutEnergy) {
                    status = Status.UNVERIFIED_NO_CAPTURE_ENERGY
                }
            }
            return snapshot()
        }
        silentStreak++
        if (probeLocked) {
            // 初始验证已通过并锁定：切歌间隙/暂停静音保持 STREAM_MUSIC 静音，不误触发 UNMUTE
            return snapshot()
        }
        if (silentStreak >= verifySilentSamples) {
            restoreInternal(fromFailure = true)
        }
        return snapshot()
    }

    @Synchronized fun restore(): Snapshot {
        restoreInternal(fromFailure = false)
        return snapshot()
    }

    /** Called only when no capture is running. A pre-existing user mute
     * has no receipt, so reopening Link must not change the user's volume. */
    @Synchronized fun recoverPending(): Snapshot {
        if (ownsMute) return snapshot()
        val prior=journal?.pending() ?: return snapshot()
        if (prior<=0) { journal.clear(); return snapshot() }
        savedIndex=prior
        ownsMute=true
        restoreInternal(false)
        return snapshot()
    }

    /** On a network loss, Android may have switched from headphones to the
     * speaker. Release only our mute on the current route. Never copy the
     * previous route's saved volume or select a device ourselves. */
    @Synchronized fun restoreCurrentOutput(): Snapshot {
        restoreInternal(fromFailure = false, allowIndexRestore = false)
        return snapshot()
    }

    private fun restoreInternal(fromFailure: Boolean, allowIndexRestore: Boolean = true) {
        call = null
        val responsible=ownsMute
        runCatching {
            // Don't raise the volume if the user started muted or changed it
            // themselves while casting. Only undo a mute this session owns.
            if (!ownsMute || !volume.isMuted()) return@runCatching
            volume.unmute()
            if (allowIndexRestore && restoreVolumeIndex && volume.getIndex()==0 && !volume.isMuted()) {
                val idx = savedIndex
                if (idx != null) {
                    val max = volume.getMaxIndex().coerceAtLeast(0)
                    volume.setIndex(idx.coerceIn(0, max))
                }
            }
        }
        val muted = runCatching { volume.isMuted() }.getOrDefault(true)
        // Never discard ownership on a failed unmute, and never claim that
        // an already-muted stream was made audible.
        if (!muted || !responsible) {
            if (responsible) journal?.clear()
            ownsMute = false
            savedIndex = null
        }
        status = when {
            muted && responsible -> Status.RESTORE_PENDING
            muted -> Status.PRESERVED_MUTE
            fromFailure -> Status.UNAVAILABLE_CAPTURE_SILENCED
            else -> Status.RESTORED
        }
        audibleCount = 0
        probeLocked = false
        silentStreak = 0
        pendingZeroStreak = 0
    }
}
