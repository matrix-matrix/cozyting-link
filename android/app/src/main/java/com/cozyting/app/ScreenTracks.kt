package com.cozyting.app

/** A physical skip must address at most one live session. No song, chapter or
 * Android session token is sent to the desktop. */
internal object ScreenTracks {
    private val readers = setOf(
        "com.dragon.read", "com.dragon.read.oversea.gp", "com.xs.fm", "com.xs.fm.lite",
        "com.qidian.QDReader", "com.qq.reader", "com.chaozh.iReaderFree",
        "com.ting.mp3.android", "com.audible.application", "com.audible.application.kindle",
        "ak.alizandro.smartaudiobookplayer", "com.netease.snailread", "com.duokan.reader"
    )
    private val musicPlayers = setOf(
        "com.maxmpz.audioplayer", "com.tencent.qqmusic", "com.netease.cloudmusic",
        "com.kugou.android", "com.luna.music", "com.spotify.music", "com.apple.android.music"
    )
    fun kind(pkg: String, speech: Boolean, music: Boolean, book: Boolean): String = when {
        speech || book || pkg in readers -> "speech"
        music || pkg in musicPlayers -> "music"
        else -> "other"
    }

    fun index(kinds: List<String>): Int? {
        if (kinds.size == 1) return 0
        return kinds.indices.singleOrNull { kinds[it] == "music" }
    }

    fun allowed(kind: String, skipBooks: Boolean): Boolean =
        kind == "music" || kind == "other" || kind == "speech" && !skipBooks
}
