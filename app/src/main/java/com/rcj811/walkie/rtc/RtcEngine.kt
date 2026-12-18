package com.rcj811.walkie.rtc

import android.content.Context
import com.rcj811.walkie.core.TurnConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * WebRTC 引擎：整個 App 共用一個。
 * 麥克風只有一條音軌，平常是關的（不送聲音），拿到麥克風權才打開。
 */
class RtcEngine(ctx: Context) {
    private val adm: JavaAudioDeviceModule
    val factory: PeerConnectionFactory
    private val audioSource: AudioSource
    val localTrack: AudioTrack

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext)
                .createInitializationOptions()
        )
        adm = JavaAudioDeviceModule.builder(ctx.applicationContext)
            // 改用 WebRTC 自己的回音消除與降噪（AEC3），多數手機比內建的效果好
            .setUseHardwareAcousticEchoCanceler(false)
            .setUseHardwareNoiseSuppressor(false)
            .setInputSampleRate(48000)   // 48kHz 高音質
            .setOutputSampleRate(48000)
            .setUseStereoInput(false)
            .setUseStereoOutput(false)
            .createAudioDeviceModule()
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .createPeerConnectionFactory()

        val c = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
        }
        audioSource = factory.createAudioSource(c)
        localTrack = factory.createAudioTrack("mic0", audioSource)
        setMic(false)
    }

    fun setMic(on: Boolean) {
        localTrack.setEnabled(on)
        adm.setMicrophoneMute(!on)
    }

    fun iceServers(turn: TurnConfig?): List<PeerConnection.IceServer> {
        val list = mutableListOf(
            PeerConnection.IceServer.builder(
                listOf("stun:stun.l.google.com:19302", "stun:stun1.l.google.com:19302")
            ).createIceServer()
        )
        if (turn != null) {
            list += PeerConnection.IceServer.builder(turn.urls)
                .setUsername(turn.username)
                .setPassword(turn.credential)
                .createIceServer()
        }
        return list
    }

    fun createPeer(ice: List<PeerConnection.IceServer>, observer: PeerConnection.Observer): PeerConnection? {
        val cfg = PeerConnection.RTCConfiguration(ice).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            iceTransportsType = PeerConnection.IceTransportsType.ALL
        }
        val pc = factory.createPeerConnection(cfg, observer) ?: return null
        pc.addTrack(localTrack, listOf("talk"))
        return pc
    }

    fun audioConstraints() = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
    }
}

// ---- 把 WebRTC 的 callback 包成 suspend 函式 ----

private abstract class SdpAdapter : SdpObserver {
    override fun onCreateSuccess(s: SessionDescription?) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(e: String?) {}
    override fun onSetFailure(e: String?) {}
}

suspend fun PeerConnection.createOfferS(c: MediaConstraints): SessionDescription =
    suspendCancellableCoroutine { cont ->
        createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(s: SessionDescription?) { if (cont.isActive) cont.resume(s!!) }
            override fun onCreateFailure(e: String?) { if (cont.isActive) cont.resumeWithException(IllegalStateException("createOffer: $e")) }
        }, c)
    }

suspend fun PeerConnection.createAnswerS(c: MediaConstraints): SessionDescription =
    suspendCancellableCoroutine { cont ->
        createAnswer(object : SdpAdapter() {
            override fun onCreateSuccess(s: SessionDescription?) { if (cont.isActive) cont.resume(s!!) }
            override fun onCreateFailure(e: String?) { if (cont.isActive) cont.resumeWithException(IllegalStateException("createAnswer: $e")) }
        }, c)
    }

suspend fun PeerConnection.setLocalS(sd: SessionDescription): Unit =
    suspendCancellableCoroutine { cont ->
        setLocalDescription(object : SdpAdapter() {
            override fun onSetSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onSetFailure(e: String?) { if (cont.isActive) cont.resumeWithException(IllegalStateException("setLocal: $e")) }
        }, sd)
    }

suspend fun PeerConnection.setRemoteS(sd: SessionDescription): Unit =
    suspendCancellableCoroutine { cont ->
        setRemoteDescription(object : SdpAdapter() {
            override fun onSetSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onSetFailure(e: String?) { if (cont.isActive) cont.resumeWithException(IllegalStateException("setRemote: $e")) }
        }, sd)
    }
