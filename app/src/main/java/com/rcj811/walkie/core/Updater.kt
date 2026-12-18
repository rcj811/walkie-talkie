package com.rcj811.walkie.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.rcj811.walkie.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** 新版資訊（來自網站上的 app/version.json） */
data class UpdateInfo(val versionCode: Int, val versionName: String, val notes: String, val apkUrl: String)

/** 不依賴 Android 的判斷邏輯（可單元測試） */
object UpdateLogic {
    /** 依手機支援的 CPU 順序，挑網站上有的 APK */
    fun pickApk(apks: Map<String, String>, supportedAbis: List<String>): String? =
        supportedAbis.firstNotNullOfOrNull { apks[it] } ?: apks["universal"]

    fun isNewer(remote: Int, local: Int) = remote > local

    /** 相對路徑接上網站網址 */
    fun resolve(base: String, path: String): String =
        if (path.startsWith("http")) path else base.trimEnd('/') + "/" + path.trimStart('/')
}

object Updater {
    fun siteUrl(): String? = Backend.setup?.projectId?.let { "https://$it.web.app" }

    /** 檢查有沒有新版；沒有或失敗回傳 null */
    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val base = siteUrl() ?: return@withContext null
        runCatching {
            val c = URL("$base/app/version.json?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.useCaches = false
            val text = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val j = JSONObject(text)
            val code = j.getInt("versionCode")
            if (!UpdateLogic.isNewer(code, BuildConfig.VERSION_CODE)) return@runCatching null
            val apksJson = j.getJSONObject("apks")
            val apks = apksJson.keys().asSequence().associateWith { apksJson.getString(it) }
            val path = UpdateLogic.pickApk(apks, Build.SUPPORTED_ABIS.toList()) ?: return@runCatching null
            UpdateInfo(code, j.optString("versionName"), j.optString("notes"), UpdateLogic.resolve(base, path))
        }.getOrNull()
    }

    /** 下載 APK，progress 0..100 */
    suspend fun download(ctx: Context, info: UpdateInfo, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // 清掉舊的
        val out = File(dir, "walkie-talkie-${info.versionCode}.apk")
        val c = URL(info.apkUrl).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 20000
        val total = c.contentLengthLong
        c.inputStream.use { input ->
            out.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var last = -1
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val p = (done * 100 / total).toInt()
                        if (p != last) { last = p; withContext(Dispatchers.Main) { progress(p) } }
                    }
                }
            }
        }
        c.disconnect()
        out
    }

    /** Android 8 以上要先允許「安裝不明來源的 App」 */
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
