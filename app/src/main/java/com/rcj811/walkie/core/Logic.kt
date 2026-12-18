package com.rcj811.walkie.core

import kotlin.random.Random

/** 不依賴 Android 的純邏輯，方便單元測試。 */
object Logic {
    /** 臨時頻道人數上限 */
    const val TEMP_MAX_MEMBERS = 6

    /** 一次發話最長秒數 */
    const val TALK_LIMIT_SEC = 60

    /** 麥克風權超過這個時間沒放開就視為失效（比發話上限多 5 秒緩衝） */
    const val FLOOR_STALE_MS = 65_000L

    /** 兩支手機誰負責發起連線：uid 字串比較小的那一方。雙方算出來的結果一定相反，不會撞車。 */
    fun isInitiator(myUid: String, otherUid: String): Boolean = myUid < otherUid

    /** 6 位數臨時頻道代碼（不以 0 開頭，避免被當成數字時少一位） */
    fun newTempCode(rnd: Random = Random.Default): String =
        (100000 + rnd.nextInt(900000)).toString()

    fun isValidCode(code: String): Boolean = code.length == 6 && code.all { it.isDigit() } && code[0] != '0'

    private const val ID_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
    fun randomId(len: Int = 12, rnd: Random = Random.Default): String =
        buildString { repeat(len) { append(ID_CHARS[rnd.nextInt(ID_CHARS.length)]) } }

    /** 麥克風權是否仍有效 */
    fun floorAlive(since: Long, now: Long): Boolean = since >= now - FLOOR_STALE_MS

    /**
     * 能不能搶到麥克風：沒人拿、自己拿著、或對方的已失效。
     */
    fun canTakeFloor(holderUid: String?, holderSince: Long, myUid: String, now: Long): Boolean =
        holderUid == null || holderUid == myUid || !floorAlive(holderSince, now)

    /** 頻道名稱整理：去頭尾空白、最多 30 字 */
    fun cleanName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ").take(30)
}

/** TURN 轉接伺服器設定（存在資料庫 /config/turn，可在管理後台修改） */
data class TurnConfig(val urls: List<String>, val username: String, val credential: String)

object TurnParser {
    /** 輸入可用逗號或換行分隔多個網址；只接受 turn: / turns: / stun: 開頭 */
    fun parse(urlsText: String?, username: String?, credential: String?): TurnConfig? {
        val urls = (urlsText ?: "").split(',', '\n', ' ')
            .map { it.trim() }
            .filter { it.startsWith("turn:") || it.startsWith("turns:") || it.startsWith("stun:") }
        if (urls.isEmpty()) return null
        return TurnConfig(urls, username?.trim().orEmpty(), credential?.trim().orEmpty())
    }
}

/**
 * 調整 SDP 裡的 Opus 語音參數，讓聲音在網路不好時比較穩：
 * - useinbandfec=1：封包掉了可以用下一包的備援資料補回來
 * - usedtx=0：不省略靜音片段，避免講話開頭被吃掉
 * - maxaveragebitrate=48000：48kbps 高清語音
 * - maxplaybackrate / sprop-maxcapturerate=48000：全頻寬，聲音更清楚
 * - stereo=0：對講只要單聲道
 */
object SdpTweaks {
    private val wanted = linkedMapOf(
        "useinbandfec" to "1",
        "usedtx" to "0",
        "maxaveragebitrate" to "48000",
        "maxplaybackrate" to "48000",
        "sprop-maxcapturerate" to "48000",
        "stereo" to "0",
        "sprop-stereo" to "0",
    )

    fun tuneOpus(sdp: String): String {
        val nl = if (sdp.contains("\r\n")) "\r\n" else "\n"
        val lines = sdp.split(nl).toMutableList()
        val pt = lines.firstNotNullOfOrNull { l ->
            Regex("^a=rtpmap:(\\d+) opus/48000", RegexOption.IGNORE_CASE).find(l)?.groupValues?.get(1)
        } ?: return sdp

        val fmtpPrefix = "a=fmtp:$pt "
        val idx = lines.indexOfFirst { it.startsWith(fmtpPrefix) }
        if (idx >= 0) {
            val params = LinkedHashMap<String, String>()
            lines[idx].removePrefix(fmtpPrefix).split(';').forEach { p ->
                val kv = p.trim().split('=', limit = 2)
                if (kv[0].isNotEmpty()) params[kv[0]] = kv.getOrElse(1) { "" }
            }
            params.putAll(wanted)
            lines[idx] = fmtpPrefix + params.entries.joinToString(";") { "${it.key}=${it.value}" }
        } else {
            val rtpIdx = lines.indexOfFirst { it.startsWith("a=rtpmap:$pt ") }
            lines.add(rtpIdx + 1, fmtpPrefix + wanted.entries.joinToString(";") { "${it.key}=${it.value}" })
        }
        return lines.joinToString(nl)
    }
}
