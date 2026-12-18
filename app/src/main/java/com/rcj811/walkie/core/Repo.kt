package com.rcj811.walkie.core

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.MutableData
import com.google.firebase.database.Query
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/*
 * 資料庫結構（Realtime Database）
 *  /admins/{uid}                 = true        管理員
 *  /users/{uid}                  = {name,email,photo,lastSeen}
 *  /channels/{cid}               = {name,type,code?,memberCount?,createdBy,createdAt}
 *  /channelMembers/{cid}/{uid}   = true        誰屬於這個頻道
 *  /userChannels/{uid}/{cid}     = true        反向索引（我有哪些頻道）
 *  /tempCodes/{code}             = cid         臨時頻道代碼
 *  /presence/{cid}/{uid}         = {name,photo,join,t}   目前在頻道裡的人
 *  /floor/{cid}                  = {uid,name,photo,since} 誰拿著麥克風
 *  /signal/{cid}/{toUid}/{msgId} = WebRTC 連線訊息
 *  /config/turn                  = {urls,username,credential}
 */
object Repo {
    private val root: DatabaseReference get() = Backend.db.reference

    // ---------- 共用工具 ----------

    fun observe(q: Query): Flow<DataSnapshot> = callbackFlow {
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { trySend(s) }
            override fun onCancelled(e: DatabaseError) { close(e.toException()) }
        }
        q.addValueEventListener(l)
        awaitClose { q.removeEventListener(l) }
    }

    class TxResult(val committed: Boolean, val snapshot: DataSnapshot?)

    /** 交易：block 回傳 true 表示要寫入（d 內容就是新值），false 表示放棄 */
    suspend fun DatabaseReference.transact(block: (MutableData) -> Boolean): TxResult =
        suspendCancellableCoroutine { cont ->
            runTransaction(object : Transaction.Handler {
                override fun doTransaction(d: MutableData): Transaction.Result =
                    if (block(d)) Transaction.success(d) else Transaction.abort()

                override fun onComplete(e: DatabaseError?, committed: Boolean, s: DataSnapshot?) {
                    if (!cont.isActive) return
                    if (e != null) cont.resumeWithException(e.toException()) else cont.resume(TxResult(committed, s))
                }
            })
        }

    fun parseChannel(s: DataSnapshot): ChannelInfo? {
        val id = s.key ?: return null
        val name = s.child("name").getValue(String::class.java) ?: return null
        return ChannelInfo(
            id = id,
            name = name,
            type = s.child("type").getValue(String::class.java) ?: "fixed",
            code = s.child("code").getValue(String::class.java),
            memberCount = (s.child("memberCount").value as? Number)?.toInt() ?: 0,
            createdBy = s.child("createdBy").getValue(String::class.java),
        )
    }

    fun parseUser(s: DataSnapshot): UserInfo? {
        val uid = s.key ?: return null
        return UserInfo(
            uid,
            s.child("name").getValue(String::class.java) ?: "（未命名）",
            s.child("email").getValue(String::class.java) ?: "",
            s.child("photo").getValue(String::class.java),
        )
    }

    private fun keys(s: DataSnapshot): Set<String> = s.children.mapNotNull { it.key }.toSet()

    // ---------- 使用者 / 管理員 ----------

    suspend fun saveProfile(me: Me, email: String?) {
        root.child("users").child(me.uid).setValue(
            mapOf("name" to me.name, "email" to (email ?: ""), "photo" to me.photo, "lastSeen" to ServerValue.TIMESTAMP)
        ).await()
    }

    fun admins(): Flow<Set<String>> = observe(root.child("admins")).map { keys(it) }

    /** 系統還沒有任何管理員時，第一個按下的人成為管理員（資料庫規則也只允許這種情況） */
    suspend fun claimFirstAdmin(uid: String) {
        root.child("admins").child(uid).setValue(true).await()
    }

    suspend fun setAdmin(uid: String, on: Boolean) {
        val ref = root.child("admins").child(uid)
        if (on) ref.setValue(true).await() else ref.removeValue().await()
    }

    fun users(): Flow<List<UserInfo>> =
        observe(root.child("users")).map { s -> s.children.mapNotNull(::parseUser).sortedBy { it.name } }

    // ---------- 頻道 ----------

    fun allChannels(): Flow<List<ChannelInfo>> =
        observe(root.child("channels")).map { s -> s.children.mapNotNull(::parseChannel).sortedBy { it.name } }

    fun myChannelIds(uid: String): Flow<Set<String>> = observe(root.child("userChannels").child(uid)).map { keys(it) }

    fun channelMembers(cid: String): Flow<Set<String>> = observe(root.child("channelMembers").child(cid)).map { keys(it) }

    /** 開臨時頻道，回傳頻道資料（含 6 位數代碼） */
    suspend fun createTemp(me: Me, rawName: String): ChannelInfo {
        val name = Logic.cleanName(rawName).ifEmpty { "${me.name} 的頻道" }
        val cid = root.child("channels").push().key ?: error("無法建立頻道")
        var code: String? = null
        for (i in 0 until 8) {
            val c = Logic.newTempCode()
            val r = root.child("tempCodes").child(c).transact { d ->
                if (d.value == null) { d.value = cid; true } else false
            }
            if (r.committed && r.snapshot?.getValue(String::class.java) == cid) { code = c; break }
        }
        if (code == null) error("代碼產生失敗，請再試一次")
        root.child("channels").child(cid).setValue(
            mapOf(
                "name" to name, "type" to "temp", "code" to code, "memberCount" to 1,
                "createdBy" to me.uid, "createdAt" to ServerValue.TIMESTAMP,
            )
        ).await()
        root.child("channelMembers").child(cid).child(me.uid).setValue(true).await()
        root.child("userChannels").child(me.uid).child(cid).setValue(true).await()
        return ChannelInfo(cid, name, "temp", code, 1, me.uid)
    }

    /** 用代碼加入臨時頻道，回傳頻道 id */
    suspend fun joinByCode(me: Me, code: String): String {
        if (!Logic.isValidCode(code)) error("代碼是 6 位數字")
        val cid = root.child("tempCodes").child(code).get().await().getValue(String::class.java)
            ?: error("找不到這個代碼，可能頻道已關閉")
        val chSnap = root.child("channels").child(cid).get().await()
        val ch = parseChannel(chSnap) ?: error("頻道已不存在")
        if (!ch.isTemp) error("這不是臨時頻道")
        val already = root.child("channelMembers").child(cid).child(me.uid).get().await().exists()
        if (already) return cid

        var full = false
        val r = root.child("channels").child(cid).child("memberCount").transact { d ->
            val n = (d.value as? Number)?.toInt()
            when {
                n == null -> true // 本機還沒有資料，先送出讓伺服器帶回真正的值
                n >= Logic.TEMP_MAX_MEMBERS -> { full = true; false }
                else -> { d.value = n + 1; true }
            }
        }
        if (full) error("頻道已滿（最多 ${Logic.TEMP_MAX_MEMBERS} 人）")
        if (!r.committed || (r.snapshot?.value as? Number) == null) error("加入失敗，請再試一次")
        root.child("channelMembers").child(cid).child(me.uid).setValue(true).await()
        root.child("userChannels").child(me.uid).child(cid).setValue(true).await()
        return cid
    }

    /** 離開臨時頻道；最後一個人離開時自動關閉頻道 */
    suspend fun leaveTemp(me: Me, ch: ChannelInfo) {
        root.child("userChannels").child(me.uid).child(ch.id).removeValue().await()
        root.child("channelMembers").child(ch.id).child(me.uid).removeValue().await()
        val r = root.child("channels").child(ch.id).child("memberCount").transact { d ->
            val n = (d.value as? Number)?.toInt()
            if (n == null) true else { d.value = maxOf(0, n - 1); true }
        }
        val left = (r.snapshot?.value as? Number)?.toInt() ?: 0
        if (left <= 0) {
            ch.code?.let { runCatching { root.child("tempCodes").child(it).removeValue().await() } }
            runCatching { root.child("channels").child(ch.id).removeValue().await() }
        }
    }

    /**
     * 離開臨時頻道的房間時呼叫：如果房間裡已經沒有人在線，整個臨時頻道就關閉
     * （規則只允許「成員」在「沒人在線」時這樣做）
     */
    suspend fun closeTempIfEmpty(ch: ChannelInfo) {
        if (!ch.isTemp) return
        val online = root.child("presence").child(ch.id).get().await()
        if (online.exists()) return
        root.child("channels").child(ch.id).removeValue().await()
        ch.code?.let { runCatching { root.child("tempCodes").child(it).removeValue().await() } }
        runCatching { root.child("channelMembers").child(ch.id).removeValue().await() }
        runCatching { root.child("floor").child(ch.id).removeValue().await() }
        runCatching { root.child("signal").child(ch.id).removeValue().await() }
        Backend.auth.currentUser?.uid?.let { uid ->
            runCatching { root.child("userChannels").child(uid).child(ch.id).removeValue().await() }
        }
    }

    /** 清掉自己清單裡已經不存在的頻道 */
    suspend fun removeMyStaleIndex(uid: String, cid: String) {
        root.child("userChannels").child(uid).child(cid).removeValue().await()
    }

    suspend fun createFixed(me: Me, rawName: String): String {
        val name = Logic.cleanName(rawName)
        if (name.isEmpty()) error("請輸入頻道名稱")
        val ref = root.child("channels").push()
        ref.setValue(
            mapOf("name" to name, "type" to "fixed", "createdBy" to me.uid, "createdAt" to ServerValue.TIMESTAMP)
        ).await()
        return ref.key!!
    }

    suspend fun renameChannel(cid: String, rawName: String) {
        val name = Logic.cleanName(rawName)
        if (name.isEmpty()) error("請輸入頻道名稱")
        root.child("channels").child(cid).child("name").setValue(name).await()
    }

    /** 管理員把人加入 / 移出固定頻道 */
    suspend fun setMember(cid: String, uid: String, add: Boolean) {
        if (add) {
            root.child("channelMembers").child(cid).child(uid).setValue(true).await()
            root.child("userChannels").child(uid).child(cid).setValue(true).await()
        } else {
            root.child("userChannels").child(uid).child(cid).removeValue().await()
            root.child("channelMembers").child(cid).child(uid).removeValue().await()
        }
    }

    /** 管理員刪除頻道（固定或臨時），連同索引一起清掉 */
    suspend fun deleteChannel(ch: ChannelInfo) {
        val members = keys(root.child("channelMembers").child(ch.id).get().await())
        for (uid in members) root.child("userChannels").child(uid).child(ch.id).removeValue().await()
        root.child("channelMembers").child(ch.id).removeValue().await()
        root.child("presence").child(ch.id).removeValue().await()
        root.child("floor").child(ch.id).removeValue().await()
        root.child("signal").child(ch.id).removeValue().await()
        ch.code?.let { root.child("tempCodes").child(it).removeValue().await() }
        root.child("channels").child(ch.id).removeValue().await()
    }

    // ---------- 連線設定 ----------

    fun turnConfig(): Flow<Triple<String, String, String>> = observe(root.child("config").child("turn")).map { s ->
        Triple(
            s.child("urls").getValue(String::class.java) ?: "",
            s.child("username").getValue(String::class.java) ?: "",
            s.child("credential").getValue(String::class.java) ?: "",
        )
    }

    suspend fun saveTurn(urls: String, user: String, cred: String) {
        val ref = root.child("config").child("turn")
        if (urls.isBlank()) ref.removeValue().await()
        else ref.setValue(mapOf("urls" to urls.trim(), "username" to user.trim(), "credential" to cred.trim())).await()
    }

    suspend fun loadTurn(): TurnConfig? {
        val s = root.child("config").child("turn").get().await()
        return TurnParser.parse(
            s.child("urls").getValue(String::class.java),
            s.child("username").getValue(String::class.java),
            s.child("credential").getValue(String::class.java),
        )
    }
}
