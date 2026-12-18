package com.rcj811.walkie

import com.rcj811.walkie.core.ConfigParser
import com.rcj811.walkie.core.Logic
import com.rcj811.walkie.core.SdpTweaks
import com.rcj811.walkie.core.TurnParser
import com.rcj811.walkie.core.UpdateLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LogicTest {

    @Test fun 發起方只有一個() {
        val a = "Abc123"; val b = "xyz789"
        assertNotEquals(Logic.isInitiator(a, b), Logic.isInitiator(b, a))
    }

    @Test fun 臨時代碼一定是6位數且不以0開頭() {
        val rnd = Random(42)
        repeat(5000) {
            val c = Logic.newTempCode(rnd)
            assertTrue(c, Logic.isValidCode(c))
        }
        assertFalse(Logic.isValidCode("012345"))
        assertFalse(Logic.isValidCode("12345"))
        assertFalse(Logic.isValidCode("12a456"))
    }

    @Test fun 麥克風權規則() {
        val now = 1_000_000L
        assertTrue(Logic.canTakeFloor(null, 0, "me", now))                 // 沒人拿
        assertTrue(Logic.canTakeFloor("me", now - 1000, "me", now))        // 自己拿著
        assertFalse(Logic.canTakeFloor("other", now - 1000, "me", now))    // 別人正在講
        assertTrue(Logic.canTakeFloor("other", now - 70_000, "me", now))   // 別人的已失效
        assertFalse(Logic.canTakeFloor("other", now - 60_000, "me", now))  // 60 秒內仍有效
    }

    @Test fun 發話上限小於失效時間() {
        assertTrue(Logic.TALK_LIMIT_SEC * 1000L < Logic.FLOOR_STALE_MS)
    }

    @Test fun 頻道名稱整理() {
        assertEquals("倉庫 組", Logic.cleanName("  倉庫   組  "))
        assertEquals(30, Logic.cleanName("一".repeat(50)).length)
    }

    @Test fun Opus參數_已有fmtp時合併() {
        val sdp = listOf(
            "v=0",
            "m=audio 9 UDP/TLS/RTP/SAVPF 111 63",
            "a=rtpmap:111 opus/48000/2",
            "a=rtcp-fb:111 transport-cc",
            "a=fmtp:111 minptime=10;useinbandfec=0",
            "a=rtpmap:63 red/48000/2",
            "",
        ).joinToString("\r\n")
        val out = SdpTweaks.tuneOpus(sdp)
        val fmtp = out.split("\r\n").first { it.startsWith("a=fmtp:111 ") }
        assertTrue(fmtp, fmtp.contains("minptime=10"))
        assertTrue(fmtp, fmtp.contains("useinbandfec=1"))
        assertFalse(fmtp, fmtp.contains("useinbandfec=0"))
        assertTrue(fmtp, fmtp.contains("usedtx=0"))
        assertTrue(fmtp, fmtp.contains("maxaveragebitrate=48000"))
        assertTrue(fmtp, fmtp.contains("maxplaybackrate=48000"))
        assertTrue(out.endsWith("\r\n")) // 結尾換行保留
        assertEquals(sdp.split("\r\n").size, out.split("\r\n").size)
    }

    @Test fun Opus參數_沒有fmtp時補上() {
        val sdp = "v=0\nm=audio 9 RTP 111\na=rtpmap:111 opus/48000/2\na=sendrecv\n"
        val lines = SdpTweaks.tuneOpus(sdp).split("\n")
        val i = lines.indexOf("a=rtpmap:111 opus/48000/2")
        assertTrue(lines[i + 1].startsWith("a=fmtp:111 useinbandfec=1"))
    }

    @Test fun 沒有Opus時不動() {
        val sdp = "v=0\nm=audio 9 RTP 0\na=rtpmap:0 PCMU/8000\n"
        assertEquals(sdp, SdpTweaks.tuneOpus(sdp))
    }

    @Test fun TURN設定解析() {
        assertNull(TurnParser.parse("", "a", "b"))
        assertNull(TurnParser.parse("http://x", "a", "b"))
        val t = TurnParser.parse("turn:a.com:3478, turns:a.com:5349\nfoo", " u ", " p ")
        assertNotNull(t)
        assertEquals(listOf("turn:a.com:3478", "turns:a.com:5349"), t!!.urls)
        assertEquals("u", t.username)
        assertEquals("p", t.credential)
    }

    private val sampleJson = """
    {
      "project_info": {
        "project_number": "123",
        "firebase_url": "",
        "project_id": "walkie-demo",
        "storage_bucket": "walkie-demo.appspot.com"
      },
      "client": [
        {
          "client_info": {
            "mobilesdk_app_id": "1:123:android:other",
            "android_client_info": { "package_name": "com.other.app" }
          },
          "oauth_client": [],
          "api_key": [ { "current_key": "KEY_OTHER" } ]
        },
        {
          "client_info": {
            "mobilesdk_app_id": "1:123:android:abc",
            "android_client_info": { "package_name": "com.rcj811.walkie" }
          },
          "oauth_client": [
            { "client_id": "android-client.apps.googleusercontent.com", "client_type": 1 },
            { "client_id": "web-client.apps.googleusercontent.com", "client_type": 3 }
          ],
          "api_key": [ { "current_key": "KEY_MINE" } ]
        }
      ],
      "configuration_version": "1"
    }
    """.trimIndent()

    @Test fun 設定檔解析_選對套件並補資料庫網址() {
        val s = ConfigParser.parse(sampleJson, "com.rcj811.walkie")!!
        assertEquals("walkie-demo", s.projectId)
        assertEquals("1:123:android:abc", s.appId)
        assertEquals("KEY_MINE", s.apiKey)
        assertEquals("web-client.apps.googleusercontent.com", s.webClientId)
        assertEquals("https://walkie-demo-default-rtdb.asia-southeast1.firebasedatabase.app", s.databaseUrl)
    }

    @Test fun 設定檔解析_web_client在appinvite裡() {
        val json = """
        {"project_info":{"project_id":"p","firebase_url":"https://p.firebaseio.com"},
         "client":[{"client_info":{"mobilesdk_app_id":"1:1:android:x","android_client_info":{"package_name":"com.rcj811.walkie"}},
           "oauth_client":[],"api_key":[{"current_key":"K"}],
           "services":{"appinvite_service":{"other_platform_oauth_client":[{"client_id":"web2","client_type":3}]}}}]}
        """.trimIndent()
        val s = ConfigParser.parse(json, "com.rcj811.walkie")!!
        assertEquals("web2", s.webClientId)
        assertEquals("https://p.firebaseio.com", s.databaseUrl)
    }

    @Test fun 更新_依CPU挑APK() {
        val apks = mapOf("arm64-v8a" to "app/a64.apk", "armeabi-v7a" to "app/a32.apk")
        assertEquals("app/a64.apk", UpdateLogic.pickApk(apks, listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("app/a32.apk", UpdateLogic.pickApk(apks, listOf("armeabi-v7a", "armeabi")))
        assertNull(UpdateLogic.pickApk(apks, listOf("x86_64")))
        assertEquals("u.apk", UpdateLogic.pickApk(apks + ("universal" to "u.apk"), listOf("x86_64")))
    }

    @Test fun 更新_版本比較與網址() {
        assertTrue(UpdateLogic.isNewer(8, 7))
        assertFalse(UpdateLogic.isNewer(7, 7))
        assertEquals("https://x.web.app/app/a.apk", UpdateLogic.resolve("https://x.web.app/", "/app/a.apk"))
        assertEquals("https://cdn/a.apk", UpdateLogic.resolve("https://x.web.app", "https://cdn/a.apk"))
    }
}
