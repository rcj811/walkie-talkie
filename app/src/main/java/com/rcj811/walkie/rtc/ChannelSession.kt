package com.rcj811.walkie.rtc

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.rcj811.walkie.core.Backend
import com.rcj811.walkie.core.FloorInfo
import com.rcj811.walkie.core.Logic
import com.rcj811.walkie.core.Me
import com.rcj811.walkie.core.PresenceMember
import com.rcj811.walkie.core.Repo
import com.rcj811.walkie.core.Repo.transact
import com.rcj811.walkie.core.SdpTweaks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnection.IceConnectionState
import org.webrtc.RtpReceiver
import org.webrtc.SessionDescription

/** 畫面要顯示的頻道狀態 */
data class SessionUi(
    val channelId: String,
    val channelName: String,
    val online: List<PresenceMember> = emptyList(),
    val speaker: FloorInfo? = null,
    val talking: Boolean = false,
    val acquiring: Boolean = false,
    val talkSecondsLeft: Int = 0,
    val peerStates: Map<String, String> = emptyMap(), // uid -> connecting/connected/reconnecting
    val serverConnected: Boolean = false,
    val speakerOn: Boolean = true,
    val callMode: Boolean = false, // 通話模式：麥克風一直開著
)

/**
 * 一個頻道的對講流程：
 *  1. 在 /presence 登記「我在線上」（斷線時 Firebase 自動移除）
 *  2. 看到其他在線的人 → uid 比較小的一方發起 WebRTC 連線，訊息走 /signal
 *  3. 按住說話 → 用交易搶 /floor（麥克風權）→ 搶到才打開麥克風
 *  4. 網路切換 / 連線失敗 → 自動重連
 * 所有事件排隊一個一個處理，避免同時改動連線造成錯亂。
 */
class ChannelSession(
    private val ctx: Context,
    private val engine: RtcEngine,
    val channelId: String,
    channelName: String,
    private val me: Me,
) {
    private val tag = "Session"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val root: DatabaseReference = Backend.db.reference
    private val myJoin = Logic.randomId()
    private val presenceRef = root.child("presence").child(channelId)
    private val myPresence = presenceRef.child(me.uid)
    private val floorRef = root.child("floor").child(channelId)
    private val inbox = root.child("signal").child(channelId).child(me.uid)

    private class Peer(
        val uid: String,
        val remoteJoin: String,
        val pc: PeerConnection,
        val initiator: Boolean,
    ) {
        var remoteSet = false
        val pending = mutableListOf<IceCandidate>()
        var state: IceConnectionState = IceConnectionState.NEW
        var failures = 0
    }

    private sealed interface Ev {
        data class Presence(val map: Map<String, PresenceMember>) : Ev
        data class Msg(val data: Map<*, *>) : Ev
        data class Ice(val uid: String, val pc: PeerConnection, val state: IceConnectionState) : Ev
        data class Recheck(val uid: String, val pc: PeerConnection) : Ev
        data class Retry(val uid: String) : Ev
        data object NetworkChanged : Ev
    }

    private val peers = HashMap<String, Peer>()
    private var presence: Map<String, PresenceMember> = emptyMap()
    private val events = Channel<Ev>(Channel.UNLIMITED)
    private var ice = engine.iceServers(null)
    private var serverOffset = 0L
    private var wantTalk = false
    private var talkJob: Job? = null
    private var stopped = false
    private var callMode = false

    private val valueListeners = mutableListOf<Pair<DatabaseReference, ValueEventListener>>()
    private var inboxListener: ChildEventListener? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    private val _ui = MutableStateFlow(SessionUi(channelId, channelName))
    val ui: StateFlow<SessionUi> = _ui
    private inline fun update(f: SessionUi.() -> SessionUi) { _ui.value = _ui.value.f() }

    private fun now() = System.currentTimeMillis() + serverOffset

    // ================= 啟動 / 結束 =================

    fun start() {
        scope.launch {
            for (e in events) {
                try {
                    handle(e)
                } catch (t: Throwable) {
                    Log.w(tag, "event $e", t)
                }
            }
        }
        scope.launch {
            runCatching { inbox.removeValue().await() }
            runCatching { Repo.loadTurn() }.getOrNull()?.let { ice = engine.iceServers(it) }
            if (stopped) return@launch

            listen(Backend.db.getReference(".info/serverTimeOffset")) { s ->
                serverOffset = (s.value as? Number)?.toLong() ?: 0L
            }
            listen(Backend.db.getReference(".info/connected")) { s ->
                val c = s.getValue(Boolean::class.java) == true
                update { copy(serverConnected = c) }
                if (c) announce()
            }
            listen(presenceRef) { s -> events.trySend(Ev.Presence(parsePresence(s))) }
            listen(floorRef) { s -> onFloor(parseFloor(s)) }

            val il = object : ChildEventListener {
                override fun onChildAdded(s: DataSnapshot, prev: String?) {
                    (s.value as? Map<*, *>)?.let { events.trySend(Ev.Msg(it)) }
                    s.ref.removeValue()
                }
                override fun onChildChanged(s: DataSnapshot, prev: String?) {}
                override fun onChildRemoved(s: DataSnapshot) {}
                override fun onChildMoved(s: DataSnapshot, prev: String?) {}
                override fun onCancelled(e: DatabaseError) { Log.w(tag, "inbox: ${e.message}") }
            }
            inbox.addChildEventListener(il)
            inboxListener = il
            watchNetwork()
        }
    }

    fun stop() {
        if (stopped) return
        stopped = true
        talkJob?.cancel()
        engine.setMic(false)
        if (_ui.value.talking || wantTalk || _ui.value.speaker?.uid == me.uid) {
            floorRef.onDisconnect().cancel()
            // 規則只允許移除自己的麥克風權，所以不會誤刪別人的
            floorRef.removeValue()
        }
        myPresence.onDisconnect().cancel()
        myPresence.removeValue()
        valueListeners.forEach { (r, l) -> r.removeEventListener(l) }
        valueListeners.clear()
        inboxListener?.let { inbox.removeEventListener(it) }
        netCallback?.let {
            runCatching { (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) }
        }
        peers.values.forEach { closePc(it.pc) }
        peers.clear()
        events.close()
        scope.cancel()
    }

    private suspend fun DatabaseReference.transactQuiet(block: (MutableData) -> Boolean) {
        runCatching { transact(block) }
    }

    private fun listen(ref: DatabaseReference, onData: (DataSnapshot) -> Unit) {
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { if (!stopped) onData(s) }
            override fun onCancelled(e: DatabaseError) { Log.w(tag, "${ref.key}: ${e.message}") }
        }
        ref.addValueEventListener(l)
        valueListeners += ref to l
    }

    /** 登記在線（每次和 Firebase 重新連上都要再登記一次） */
    private fun announce() {
        myPresence.onDisconnect().removeValue()
        myPresence.setValue(
            mapOf("name" to me.name, "photo" to me.photo, "join" to myJoin, "call" to callMode, "t" to ServerValue.TIMESTAMP)
        )
        if (_ui.value.talking) floorRef.onDisconnect().removeValue()
    }

    private fun watchNetwork() {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val cb = object : ConnectivityManager.NetworkCallback() {
            private var last: Network? = null
            override fun onAvailable(network: Network) {
                val prev = last
                last = network
                if (prev != null && prev != network) events.trySend(Ev.NetworkChanged)
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }.onSuccess { netCallback = cb }
    }

    // ================= 解析資料 =================

    private fun parsePresence(s: DataSnapshot): Map<String, PresenceMember> =
        s.children.mapNotNull { c ->
            val uid = c.key ?: return@mapNotNull null
            val join = c.child("join").getValue(String::class.java) ?: return@mapNotNull null
            uid to PresenceMember(
                uid,
                c.child("name").getValue(String::class.java) ?: "成員",
                c.child("photo").getValue(String::class.java),
                join,
                c.child("call").getValue(Boolean::class.java) == true,
            )
        }.toMap()

    private fun parseFloor(s: DataSnapshot): FloorInfo? {
        val uid = s.child("uid").getValue(String::class.java) ?: return null
        return FloorInfo(
            uid,
            s.child("name").getValue(String::class.java) ?: "成員",
            s.child("photo").getValue(String::class.java),
            (s.child("since").value as? Number)?.toLong() ?: 0L,
        )
    }

    private fun parseFloorData(d: MutableData): FloorInfo? {
        val m = d.value as? Map<*, *> ?: return null
        val uid = m["uid"] as? String ?: return null
        return FloorInfo(uid, m["name"] as? String ?: "", m["photo"] as? String, (m["since"] as? Number)?.toLong() ?: 0L)
    }

    // ================= 事件處理（依序） =================

    private suspend fun handle(e: Ev) {
        if (stopped) return
        when (e) {
            is Ev.Presence -> onPresence(e.map)
            is Ev.Msg -> onMessage(e.data)
            is Ev.Ice -> onIceState(e)
            is Ev.Recheck -> {
                val p = peers[e.uid]
                if (p != null && p.pc === e.pc && p.state == IceConnectionState.DISCONNECTED) recover(p)
            }
            is Ev.Retry -> {
                val p = presence[e.uid] ?: return
                val cur = peers[e.uid]
                if (cur == null || !cur.isUp()) connect(e.uid, p.join, keepFailures = cur?.failures ?: 0)
            }
            Ev.NetworkChanged -> {
                Log.i(tag, "網路切換，重新連線")
                for ((uid, p) in presence) {
                    if (uid == me.uid) continue
                    if (Logic.isInitiator(me.uid, uid)) connect(uid, p.join)
                    else send(uid, p.join, mapOf("t" to "renego"))
                }
            }
        }
        publish()
    }

    private fun Peer.isUp() = state == IceConnectionState.CONNECTED || state == IceConnectionState.COMPLETED

    private suspend fun onPresence(map: Map<String, PresenceMember>) {
        presence = map
        // 離開或重新進來（join 變了）的人，舊連線關掉
        for ((uid, peer) in peers.toMap()) {
            val p = map[uid]
            if (p == null || p.join != peer.remoteJoin) {
                peers.remove(uid)
                closePc(peer.pc)
            }
        }
        // 由我負責發起的，還沒連線就連
        for ((uid, p) in map) {
            if (uid == me.uid) continue
            if (Logic.isInitiator(me.uid, uid) && peers[uid] == null) connect(uid, p.join)
        }
    }

    private fun newPeer(uid: String, remoteJoin: String, initiator: Boolean): Peer? {
        val holder = arrayOfNulls<PeerConnection>(1)
        val obs = object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                scope.launch {
                    send(uid, remoteJoin, mapOf("t" to "ice", "c" to c.sdp, "mid" to c.sdpMid, "i" to c.sdpMLineIndex))
                }
            }
            override fun onIceConnectionChange(s: IceConnectionState) {
                holder[0]?.let { events.trySend(Ev.Ice(uid, it, s)) }
            }
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onDataChannel(d: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) {}
        }
        val pc = engine.createPeer(ice, obs) ?: return null
        holder[0] = pc
        val peer = Peer(uid, remoteJoin, pc, initiator)
        peers[uid] = peer
        return peer
    }

    private suspend fun connect(uid: String, join: String, keepFailures: Int = 0) {
        peers.remove(uid)?.let { closePc(it.pc) }
        val peer = newPeer(uid, join, initiator = true) ?: return
        peer.failures = keepFailures
        try {
            withTimeout(10_000) {
                val offer = peer.pc.createOfferS(engine.audioConstraints())
                val sdp = SdpTweaks.tuneOpus(offer.description)
                peer.pc.setLocalS(SessionDescription(SessionDescription.Type.OFFER, sdp))
                send(uid, join, mapOf("t" to "offer", "sdp" to sdp))
            }
        } catch (t: Throwable) {
            Log.w(tag, "offer to $uid failed", t)
            scheduleRetry(peer)
        }
    }

    private suspend fun onMessage(m: Map<*, *>) {
        val from = m["from"] as? String ?: return
        val fj = m["fj"] as? String ?: return
        if (m["tj"] != myJoin) return // 給上一次進頻道的我，丟掉
        when (m["t"]) {
            "offer" -> {
                if (Logic.isInitiator(me.uid, from)) return // 應該由我發起，不接受反向
                val sdp = m["sdp"] as? String ?: return
                peers.remove(from)?.let { closePc(it.pc) }
                val peer = newPeer(from, fj, initiator = false) ?: return
                withTimeout(10_000) {
                    peer.pc.setRemoteS(SessionDescription(SessionDescription.Type.OFFER, sdp))
                    peer.remoteSet = true
                    flushIce(peer)
                    val ans = peer.pc.createAnswerS(engine.audioConstraints())
                    val tuned = SdpTweaks.tuneOpus(ans.description)
                    peer.pc.setLocalS(SessionDescription(SessionDescription.Type.ANSWER, tuned))
                    send(from, fj, mapOf("t" to "answer", "sdp" to tuned))
                }
            }
            "answer" -> {
                val peer = peers[from] ?: return
                if (!peer.initiator || peer.remoteJoin != fj || peer.remoteSet) return
                val sdp = m["sdp"] as? String ?: return
                withTimeout(10_000) {
                    peer.pc.setRemoteS(SessionDescription(SessionDescription.Type.ANSWER, sdp))
                }
                peer.remoteSet = true
                flushIce(peer)
            }
            "ice" -> {
                val peer = peers[from] ?: return
                if (peer.remoteJoin != fj) return
                val c = IceCandidate(m["mid"] as? String, (m["i"] as? Number)?.toInt() ?: 0, m["c"] as? String ?: return)
                if (peer.remoteSet) peer.pc.addIceCandidate(c) else peer.pending += c
            }
            "renego" -> {
                // 對方網路換了，請我（發起方）重新連
                if (!Logic.isInitiator(me.uid, from)) return
                val p = presence[from] ?: return
                if (p.join == fj) connect(from, p.join)
            }
        }
    }

    private fun flushIce(peer: Peer) {
        peer.pending.forEach { peer.pc.addIceCandidate(it) }
        peer.pending.clear()
    }

    private suspend fun onIceState(e: Ev.Ice) {
        val peer = peers[e.uid] ?: return
        if (peer.pc !== e.pc) return
        peer.state = e.state
        when (e.state) {
            IceConnectionState.CONNECTED, IceConnectionState.COMPLETED -> peer.failures = 0
            IceConnectionState.FAILED -> recover(peer)
            IceConnectionState.DISCONNECTED -> {
                // 短暫斷線常會自己恢復，等 4 秒再判斷
                val pc = peer.pc
                scope.launch { delay(4_000); events.trySend(Ev.Recheck(peer.uid, pc)) }
            }
            else -> {}
        }
    }

    private suspend fun recover(peer: Peer) {
        val p = presence[peer.uid] ?: return
        if (peer.initiator) {
            peer.failures++
            if (peer.failures <= 2) connect(peer.uid, p.join, keepFailures = peer.failures)
            else scheduleRetry(peer)
        } else {
            send(peer.uid, p.join, mapOf("t" to "renego"))
        }
    }

    /** 連續失敗時拉長間隔再試：2、4、8… 最多 15 秒 */
    private fun scheduleRetry(peer: Peer) {
        val wait = (1000L shl peer.failures.coerceIn(1, 4)).coerceAtMost(15_000)
        scope.launch { delay(wait); events.trySend(Ev.Retry(peer.uid)) }
    }

    private fun send(to: String, toJoin: String, body: Map<String, Any?>) {
        val msg = HashMap<String, Any?>(body)
        msg["from"] = me.uid
        msg["fj"] = myJoin
        msg["tj"] = toJoin
        root.child("signal").child(channelId).child(to).push().setValue(msg)
    }

    private fun closePc(pc: PeerConnection) {
        runCatching { pc.close() }
        runCatching { pc.dispose() }
    }

    private fun publish() {
        val states = peers.mapValues { (_, p) ->
            when (p.state) {
                IceConnectionState.CONNECTED, IceConnectionState.COMPLETED -> "connected"
                IceConnectionState.DISCONNECTED, IceConnectionState.FAILED -> "reconnecting"
                else -> "connecting"
            }
        }
        val online = presence.values.sortedWith(compareBy({ it.uid != me.uid }, { it.name }))
        update { copy(online = online, peerStates = states) }
    }

    // ================= 麥克風權（按住說話） =================

    fun pressTalk() {
        scope.launch {
            if (stopped || callMode || _ui.value.talking || _ui.value.acquiring) return@launch
            val sp = _ui.value.speaker
            if (sp != null && sp.uid != me.uid) { Tones.busy(); return@launch }
            wantTalk = true
            update { copy(acquiring = true) }
            val ok = runCatching { takeFloor() }.onFailure { Log.w(tag, "floor", it) }.getOrDefault(false)
            update { copy(acquiring = false) }
            if (!ok) { wantTalk = false; Tones.busy(); return@launch }
            if (!wantTalk) { releaseFloorRemote(); return@launch } // 按太快已經放開了
            startTalking()
        }
    }

    fun releaseTalk() {
        wantTalk = false
        if (_ui.value.talking) stopTalking()
    }

    private suspend fun takeFloor(): Boolean {
        val t = now()
        val r = floorRef.transact { d ->
            val cur = parseFloorData(d)
            if (Logic.canTakeFloor(cur?.uid, cur?.since ?: 0L, me.uid, t)) {
                d.value = mapOf("uid" to me.uid, "name" to me.name, "photo" to me.photo, "since" to t)
                true
            } else false
        }
        val got = r.committed && r.snapshot?.child("uid")?.getValue(String::class.java) == me.uid
        if (got) floorRef.onDisconnect().removeValue()
        return got
    }

    private fun startTalking() {
        update { copy(talking = true, talkSecondsLeft = Logic.TALK_LIMIT_SEC) }
        Tones.start()
        talkJob = scope.launch {
            delay(150) // 提示音播完再開麥克風，不然嗶聲會被傳出去
            if (_ui.value.talking) engine.setMic(true)
            for (s in Logic.TALK_LIMIT_SEC downTo 1) {
                update { copy(talkSecondsLeft = s) }
                delay(1000)
            }
            stopTalking() // 超過 60 秒自動放開
        }
    }

    private fun stopTalking() {
        val job = talkJob
        talkJob = null
        engine.setMic(callMode)
        update { copy(talking = false, talkSecondsLeft = 0) }
        Tones.end()
        scope.launch { releaseFloorRemote() }
        job?.cancel()
    }

    private suspend fun releaseFloorRemote() {
        floorRef.onDisconnect().cancel()
        floorRef.transactQuiet { d ->
            val cur = parseFloorData(d)
            when {
                cur == null -> true
                cur.uid == me.uid -> { d.value = null; true }
                else -> false
            }
        }
    }

    private fun onFloor(f: FloorInfo?) {
        val valid = f?.takeIf { Logic.floorAlive(it.since, now()) }
        val prev = _ui.value.speaker
        update { copy(speaker = valid) }
        if (valid?.uid != prev?.uid) {
            if (prev != null && prev.uid != me.uid) Tones.end()
            if (valid != null && valid.uid != me.uid) Tones.incoming()
        }
        // 我以為自己在講，但麥克風權已經不是我的（例如斷線被移除）→ 停止送聲音
        if (_ui.value.talking && valid?.uid != me.uid) {
            talkJob?.cancel(); talkJob = null
            engine.setMic(callMode)
            update { copy(talking = false, talkSecondsLeft = 0) }
        }
    }

    /** 免持通話（callMode）：開啟後麥克風一直開著，不用按按鈕，大家可同時說話（像打電話） */
    fun setCallMode(on: Boolean) {
        if (stopped || on == callMode) return
        if (on && _ui.value.talking) stopTalking()
        wantTalk = false
        callMode = on
        if (on) {
            Tones.start()
            scope.launch { delay(150); if (callMode) engine.setMic(true) }
        } else {
            engine.setMic(false)
            Tones.end()
        }
        update { copy(callMode = on) }
        myPresence.child("call").setValue(on)
    }

    fun setSpeaker(on: Boolean) {
        AudioRoute.setSpeaker(on)
        update { copy(speakerOn = on) }
    }
}
