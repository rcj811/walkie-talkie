package com.rcj811.walkie.rtc

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.util.Log

/** 聲音輸出：預設走喇叭（像對講機），可切換成聽筒 */
object AudioRoute {
    private var am: AudioManager? = null

    fun enter(ctx: Context, speaker: Boolean = true) {
        val a = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am = a
        a.mode = AudioManager.MODE_IN_COMMUNICATION
        setSpeaker(speaker)
    }

    @Suppress("DEPRECATION")
    fun setSpeaker(on: Boolean) {
        val a = am ?: return
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val type = if (on) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                val dev = a.availableCommunicationDevices.firstOrNull { it.type == type }
                if (dev != null) a.setCommunicationDevice(dev) else a.clearCommunicationDevice()
            } else {
                a.isSpeakerphoneOn = on
            }
        } catch (e: Exception) {
            Log.w("AudioRoute", "speaker", e)
        }
    }

    @Suppress("DEPRECATION")
    fun exit() {
        val a = am ?: return
        try {
            if (Build.VERSION.SDK_INT >= 31) a.clearCommunicationDevice() else a.isSpeakerphoneOn = false
            a.mode = AudioManager.MODE_NORMAL
        } catch (e: Exception) {
            Log.w("AudioRoute", "exit", e)
        }
        am = null
    }
}

/** 對講機提示音 */
object Tones {
    private var tg: ToneGenerator? = null

    private fun gen(): ToneGenerator? {
        if (tg == null) tg = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 85) }.getOrNull()
        return tg
    }

    /** 我開始講：短嗶 */
    fun start() { gen()?.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }

    /** 一句話講完（我或別人）：雙音收尾 */
    fun end() { gen()?.startTone(ToneGenerator.TONE_PROP_ACK, 150) }

    /** 別人開始講 */
    fun incoming() { gen()?.startTone(ToneGenerator.TONE_PROP_PROMPT, 80) }

    /** 搶不到麥克風 */
    fun busy() { gen()?.startTone(ToneGenerator.TONE_PROP_NACK, 200) }

    fun release() { tg?.release(); tg = null }
}
