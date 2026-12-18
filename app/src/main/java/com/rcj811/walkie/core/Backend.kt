package com.rcj811.walkie.core

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase

/** Firebase 初始化。設定檔放在 app/src/main/assets/google-services.json。 */
object Backend {
    var setup: FirebaseSetup? = null
        private set
    var problem: String? = null
        private set

    val ready: Boolean get() = setup != null

    fun init(ctx: Context) {
        val text = runCatching {
            ctx.assets.open("google-services.json").bufferedReader().use { it.readText() }
        }.getOrNull()
        if (text == null) {
            problem = "尚未放入 Firebase 設定檔（google-services.json）"
            return
        }
        val s = runCatching { ConfigParser.parse(text, ctx.packageName) }.getOrNull()
        if (s == null) {
            problem = "Firebase 設定檔格式不正確"
            return
        }
        try {
            if (FirebaseApp.getApps(ctx).isEmpty()) {
                val opts = FirebaseOptions.Builder()
                    .setApiKey(s.apiKey)
                    .setApplicationId(s.appId)
                    .setProjectId(s.projectId)
                    .setDatabaseUrl(s.databaseUrl)
                    .build()
                FirebaseApp.initializeApp(ctx, opts)
            }
            setup = s
        } catch (e: Exception) {
            Log.e("Backend", "init", e)
            problem = "Firebase 初始化失敗：${e.message}"
        }
    }

    val auth: FirebaseAuth get() = FirebaseAuth.getInstance()
    val db: FirebaseDatabase get() = FirebaseDatabase.getInstance()
}

/** 目前登入者 */
data class Me(val uid: String, val name: String, val photo: String?) {
    companion object {
        fun current(): Me? {
            if (!Backend.ready) return null
            val u = Backend.auth.currentUser ?: return null
            return Me(u.uid, u.displayName?.takeIf { it.isNotBlank() } ?: u.email ?: "使用者", u.photoUrl?.toString())
        }
    }
}

data class ChannelInfo(
    val id: String,
    val name: String,
    val type: String, // "fixed" 固定 / "temp" 臨時
    val code: String?,
    val memberCount: Int,
    val createdBy: String?,
) {
    val isTemp get() = type == "temp"
}

data class UserInfo(val uid: String, val name: String, val email: String, val photo: String?)

data class PresenceMember(val uid: String, val name: String, val photo: String?, val join: String, val call: Boolean = false)

data class FloorInfo(val uid: String, val name: String, val photo: String?, val since: Long)

/** 把 Firebase 英文錯誤翻成看得懂的話 */
fun friendlyError(e: Throwable): String {
    val m = e.message ?: e.javaClass.simpleName
    return when {
        m.contains("Permission denied", true) -> "權限不足（請確認資料庫規則已貼上，或你沒有這個權限）"
        m.contains("network", true) || m.contains("offline", true) -> "網路連不上，請檢查網路"
        else -> m
    }
}
