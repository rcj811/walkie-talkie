package com.rcj811.walkie.core

import org.json.JSONObject

/** 從 google-services.json 取出連線 Firebase 需要的資料 */
data class FirebaseSetup(
    val apiKey: String,
    val appId: String,
    val projectId: String,
    val databaseUrl: String,
    val webClientId: String?,
)

object ConfigParser {
    fun parse(json: String, packageName: String): FirebaseSetup? {
        val root = JSONObject(json)
        val info = root.getJSONObject("project_info")
        val projectId = info.getString("project_id")
        val clients = root.optJSONArray("client") ?: return null
        if (clients.length() == 0) return null

        var chosen: JSONObject? = null
        for (i in 0 until clients.length()) {
            val c = clients.getJSONObject(i)
            val pkg = c.optJSONObject("client_info")
                ?.optJSONObject("android_client_info")
                ?.optString("package_name")
            if (pkg == packageName) chosen = c
        }
        val client = chosen ?: clients.getJSONObject(0)

        val appId = client.getJSONObject("client_info").getString("mobilesdk_app_id")
        val apiKey = client.getJSONArray("api_key").getJSONObject(0).getString("current_key")

        var webClient: String? = null
        client.optJSONArray("oauth_client")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optInt("client_type") == 3) webClient = o.optString("client_id")
            }
        }
        if (webClient.isNullOrEmpty()) {
            client.optJSONObject("services")
                ?.optJSONObject("appinvite_service")
                ?.optJSONArray("other_platform_oauth_client")
                ?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (o.optInt("client_type") == 3) webClient = o.optString("client_id")
                    }
                }
        }

        // 下載設定檔時若資料庫還沒建立，firebase_url 會是空的；照我們指定的新加坡機房網址補上
        val dbUrl = info.optString("firebase_url").ifEmpty {
            "https://$projectId-default-rtdb.asia-southeast1.firebasedatabase.app"
        }
        return FirebaseSetup(apiKey, appId, projectId, dbUrl, webClient?.ifEmpty { null })
    }
}
