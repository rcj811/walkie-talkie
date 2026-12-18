package com.rcj811.walkie.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rcj811.walkie.MainActivity
import com.rcj811.walkie.core.ChannelInfo
import com.rcj811.walkie.core.Logic
import com.rcj811.walkie.core.Me
import com.rcj811.walkie.core.Repo
import com.rcj811.walkie.core.UserInfo
import com.rcj811.walkie.core.friendlyError
import com.rcj811.walkie.rtc.ChannelSession
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

// =====================================================================
// 尚未設定 / 登入
// =====================================================================

@Composable
fun SetupScreen(problem: String) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        LcdBar("尚未設定", "SETUP REQUIRED")
        Spacer(Modifier.height(20.dp))
        Text(problem, color = C.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(
            "請把 Firebase 的 google-services.json 交給開發者放進 App 後重新安裝。",
            color = C.muted, fontSize = 14.sp,
        )
    }
}

@Composable
fun LoginScreen(act: MainActivity) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(120.dp).clip(CircleShape).background(C.lcd).border(2.dp, C.amberDim, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("CH", color = C.amber, fontFamily = Mono, fontSize = 40.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(24.dp))
        Text("隨身對講", color = C.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("按住就說話，放開就收聽", color = C.muted, fontSize = 15.sp)
        Spacer(Modifier.height(40.dp))
        ActionButton(if (busy) "登入中…" else "用 Google 帳號登入", Modifier.fillMaxWidth(), enabled = !busy) {
            busy = true; err = null
            scope.launch {
                err = GoogleLogin.signIn(act)
                busy = false
            }
        }
        err?.let {
            Spacer(Modifier.height(14.dp))
            Text(it, color = C.red, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}

// =====================================================================
// 首頁：我的頻道
// =====================================================================

@Composable
fun HomeScreen(
    act: MainActivity,
    me: Me,
    isAdmin: Boolean,
    noAdminYet: Boolean,
    channels: List<ChannelInfo>,
    activeChannelId: String?,
    dbError: String?,
    onEnter: (ChannelInfo) -> Unit,
    onAdmin: () -> Unit,
    onClaimAdmin: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var showCreate by remember { mutableStateOf(false) }
    var showJoin by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf<ChannelInfo?>(null) }
    var batteryOk by remember { mutableStateOf(isIgnoringBattery(act)) }
    val fixed = channels.filter { !it.isTemp }
    val temp = channels.filter { it.isTemp }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("隨身對講", color = C.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(me.name, color = C.muted, fontSize = 13.sp)
                }
                Box(Modifier.clickable { showMenu = true }) { Avatar(me.name, me.photo, 40.dp) }
            }
        }
        if (dbError != null) item {
            Spacer(Modifier.height(12.dp))
            Card { Text("讀取資料失敗：$dbError", color = C.red, fontSize = 14.sp) }
        }
        if (noAdminYet) item {
            Spacer(Modifier.height(12.dp))
            Card {
                Column {
                    Text("系統還沒有管理員", color = C.text, fontWeight = FontWeight.Bold)
                    Text("第一位按下的人會成為管理員，之後由管理員指定其他人。", color = C.muted, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    ActionButton("我是管理員", onClick = onClaimAdmin)
                }
            }
        }
        if (!batteryOk) item {
            Spacer(Modifier.height(12.dp))
            Card(onClick = { requestIgnoreBattery(act); batteryOk = true }) {
                Column {
                    Text("允許背景執行（建議）", color = C.amber, fontWeight = FontWeight.Bold)
                    Text("避免手機省電模式把對講關掉、鎖屏後收不到聲音。點這裡設定。", color = C.muted, fontSize = 13.sp)
                }
            }
        }
        if (isAdmin) item {
            Spacer(Modifier.height(12.dp))
            ActionButton("管理後台", Modifier.fillMaxWidth(), primary = false, onClick = onAdmin)
        }

        item { SectionLabel("固定頻道") }
        if (fixed.isEmpty()) item {
            Text("還沒有固定頻道。請管理員在後台把你加入。", color = C.muted, fontSize = 14.sp)
        }
        items(fixed, key = { it.id }) { ch ->
            ChannelRow(ch, ch.id == activeChannelId) { onEnter(ch) }
            Spacer(Modifier.height(8.dp))
        }

        item { SectionLabel("臨時頻道（最多 ${Logic.TEMP_MAX_MEMBERS} 人）") }
        if (temp.isEmpty()) item {
            Text("可以自己開一個，把 6 位數代碼給別人加入。", color = C.muted, fontSize = 14.sp)
        }
        items(temp, key = { it.id }) { ch ->
            ChannelRow(ch, ch.id == activeChannelId, onLongClick = { leaving = ch }) { onEnter(ch) }
            Spacer(Modifier.height(8.dp))
        }
        item {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("開臨時頻道", Modifier.weight(1f)) { showCreate = true }
                ActionButton("輸入代碼加入", Modifier.weight(1f), primary = false) { showJoin = true }
            }
            Spacer(Modifier.height(8.dp))
            if (temp.isNotEmpty()) Text("長按臨時頻道可以離開它。", color = C.muted, fontSize = 12.sp)
            Spacer(Modifier.height(32.dp))
        }
    }

    if (showCreate) TextDialog(
        title = "開臨時頻道",
        label = "頻道名稱（可留空）",
        confirm = "建立",
        onDismiss = { showCreate = false },
    ) { name ->
        showCreate = false
        scope.launch {
            runCatching { Repo.createTemp(me, name) }
                .onSuccess { onEnter(it) }
                .onFailure { act.toast(friendlyError(it)) }
        }
    }
    if (showJoin) TextDialog(
        title = "輸入代碼加入",
        label = "6 位數代碼",
        confirm = "加入",
        numeric = true,
        onDismiss = { showJoin = false },
    ) { code ->
        showJoin = false
        scope.launch {
            runCatching { Repo.joinByCode(me, code.trim()) }
                .onSuccess { act.toast("已加入，點頻道進入") }
                .onFailure { act.toast(friendlyError(it)) }
        }
    }
    leaving?.let { ch ->
        ConfirmDialog("離開「${ch.name}」？", "離開後要再用代碼才能加入。最後一個人離開時頻道會自動關閉。", "離開",
            onDismiss = { leaving = null }) {
            leaving = null
            scope.launch {
                if (activeChannelId == ch.id) com.rcj811.walkie.rtc.SessionManager.leave(act)
                runCatching { Repo.leaveTemp(me, ch) }.onFailure { act.toast(friendlyError(it)) }
            }
        }
    }
    if (showMenu) AlertDialog(
        onDismissRequest = { showMenu = false },
        title = { Text(me.name) },
        text = { Text("要登出嗎？登出會離開目前的頻道。") },
        confirmButton = {
            TextButton(onClick = {
                showMenu = false
                com.rcj811.walkie.rtc.SessionManager.leave(act)
                scope.launch { GoogleLogin.signOut(act) }
            }) { Text("登出", color = C.red) }
        },
        dismissButton = { TextButton(onClick = { showMenu = false }) { Text("取消") } },
        containerColor = C.surface,
    )
}

@Composable
private fun ChannelRow(ch: ChannelInfo, active: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.surface)
            .border(1.dp, if (active) C.green else C.line, RoundedCornerShape(14.dp))
            .pointerInput(ch.id) {
                detectTapGestures(onTap = { onClick() }, onLongPress = { onLongClick?.invoke() })
            }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(C.lcd),
            contentAlignment = Alignment.Center,
        ) { Text(ch.name.take(1), color = C.amber, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(ch.name, color = C.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(
                if (ch.isTemp) "代碼 ${ch.code}．${ch.memberCount}/${Logic.TEMP_MAX_MEMBERS} 人" else "固定頻道",
                color = C.muted, fontSize = 13.sp,
            )
        }
        if (active) Pill("收聽中", C.green, filled = true)
    }
}

// =====================================================================
// 頻道畫面：按住說話
// =====================================================================

@Composable
fun RoomScreen(act: MainActivity, session: ChannelSession, me: Me, channel: ChannelInfo?, onLeave: () -> Unit) {
    val ui by session.ui.collectAsState()
    val haptic = LocalHapticFeedback.current
    val others = ui.online.filter { it.uid != me.uid }
    val connected = others.count { ui.peerStates[it.uid] == "connected" }
    val speaker = ui.speaker
    val otherSpeaking = speaker != null && speaker.uid != me.uid
    val inCall = ui.online.filter { it.call || (it.uid == me.uid && ui.callMode) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "← 離開",
                color = C.muted,
                fontSize = 15.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onLeave).padding(8.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (ui.callMode) "免持通話：開" else "免持通話",
                color = if (ui.callMode) C.bg else C.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (ui.callMode) C.green else Color.Transparent)
                    .border(1.dp, if (ui.callMode) C.green else C.line, RoundedCornerShape(50))
                    .clickable { session.setCallMode(!ui.callMode) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (ui.speakerOn) "喇叭" else "聽筒",
                color = C.text,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .border(1.dp, C.line, RoundedCornerShape(50))
                    .clickable { session.setSpeaker(!ui.speakerOn) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        LcdBar(
            title = ui.channelName,
            sub = if (channel?.isTemp == true) "臨時頻道．代碼" else "固定頻道",
            right = if (channel?.isTemp == true) channel.code else null,
        )
        val tempCh = channel?.takeIf { it.isTemp }
        if (tempCh != null) {
            Text(
                "分享代碼",
                color = C.amber,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 6.dp).clickable { shareCode(act, tempCh) }.padding(4.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (ui.serverConnected) C.green else C.red))
            Spacer(Modifier.width(6.dp))
            Text(
                when {
                    !ui.serverConnected -> "網路中斷，自動重連中…"
                    others.isEmpty() -> "目前只有你在線上"
                    else -> "語音已連線 $connected / ${others.size} 人"
                },
                color = C.muted, fontSize = 13.sp,
            )
        }

        // 發話者
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (speaker != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(speaker.name, speaker.photo, 104.dp, ring = if (speaker.uid == me.uid) C.amber else C.green)
                    Spacer(Modifier.height(12.dp))
                    Text(if (speaker.uid == me.uid) "你" else speaker.name, color = C.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (speaker.uid == me.uid) "說話中．還剩 ${ui.talkSecondsLeft} 秒" else "說話中",
                        color = if (speaker.uid == me.uid) C.amber else C.green, fontSize = 15.sp,
                    )
                }
            } else if (inCall.isNotEmpty()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        inCall.take(4).forEach { Avatar(it.name, it.photo, 72.dp, ring = C.green) }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("通話中", color = C.green, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(inCall.joinToString("、") { if (it.uid == me.uid) "你" else it.name }, color = C.text, fontSize = 15.sp, textAlign = TextAlign.Center)
                }
            } else {
                Text("頻道安靜中", color = C.muted, fontSize = 16.sp)
            }
        }

        // 在線成員
        if (ui.online.isNotEmpty()) {
            Text("在線 ${ui.online.size} 人", color = C.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(ui.online, key = { it.uid }) { m ->
                    val st = if (m.uid == me.uid) "connected" else ui.peerStates[m.uid]
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(60.dp)) {
                        Box {
                            Avatar(m.name, m.photo, 44.dp, ring = if (speaker?.uid == m.uid) C.amber else null)
                            Box(
                                Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape).background(C.bg).padding(2.dp)
                                    .clip(CircleShape).background(
                                        when (st) { "connected" -> C.green; "reconnecting" -> C.red; else -> C.amber }
                                    )
                            )
                        }
                        Text(if (m.uid == me.uid) "我" else m.name, color = C.text, fontSize = 12.sp, maxLines = 1)
                        if (m.call || (m.uid == me.uid && ui.callMode)) Text("通話", color = C.green, fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        // 按住說話 / 免持通話
        val btnColor by animateColorAsState(
            when { ui.callMode -> C.green; ui.talking -> C.amber; otherSpeaking -> C.surfaceHi; else -> C.surface }, label = "ptt",
        )
        val scale by animateFloatAsState(if (ui.talking) 1.06f else 1f, label = "pttScale")
        // 按鈕大小依螢幕：平板（最短邊 ≥ 600dp）維持 190dp；手機縮小為螢幕寬的 42%，最大 150dp
        val cfg = LocalConfiguration.current
        val isTablet = cfg.smallestScreenWidthDp >= 600
        val btnSize = if (isTablet) 190.dp else (cfg.screenWidthDp * 0.42f).coerceIn(120f, 150f).dp
        val btnFont = if (isTablet) 20.sp else 17.sp
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val base = Modifier
                .size(btnSize)
                .scale(scale)
                .clip(CircleShape)
                .background(btnColor)
                .border(4.dp, when { ui.callMode -> C.green; otherSpeaking -> C.line; else -> C.amber }, CircleShape)
            val gesture = if (ui.callMode) {
                base.clickable { session.setCallMode(false) }
            } else {
                base.pointerInput(session) {
                    detectTapGestures(onPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        session.pressTalk()
                        tryAwaitRelease()
                        session.releaseTalk()
                    })
                }
            }
            Box(gesture, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when {
                            ui.callMode -> "通話中"
                            ui.talking -> "放開結束"
                            ui.acquiring -> "連線中…"
                            otherSpeaking -> "${speaker?.name} 說話中"
                            else -> "按住說話"
                        },
                        color = when { ui.callMode || ui.talking -> C.bg; otherSpeaking -> C.muted; else -> C.amber },
                        fontSize = btnFont, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp), maxLines = 2,
                    )
                    if (ui.callMode) Text("點一下結束", color = C.bg, fontSize = 13.sp)
                    if (ui.talking) Text("${ui.talkSecondsLeft}", color = C.bg, fontFamily = Mono, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (ui.callMode) "免持通話時麥克風一直開著；用喇叭時旁人也聽得到，戴耳機效果最好" else "按返回鍵可退到背景繼續收聽",
            color = C.muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        )
    }
}

private fun shareCode(ctx: Context, ch: ChannelInfo) {
    val text = "加入我的對講頻道「${ch.name}」\n打開「隨身對講」→ 輸入代碼加入：${ch.code}"
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "分享代碼"))
}

// =====================================================================
// 管理後台
// =====================================================================

@Composable
fun AdminScreen(
    act: MainActivity,
    me: Me,
    admins: Set<String>,
    channels: List<ChannelInfo>,
    onBack: () -> Unit,
    onOpenChannel: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val users by remember { Repo.users().catch { emit(emptyList()) } }.collectAsState(initial = emptyList())
    val turn by remember { Repo.turnConfig().catch { } }.collectAsState(initial = null)
    var showCreate by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ChannelInfo?>(null) }
    var turnUrls by remember { mutableStateOf("") }
    var turnUser by remember { mutableStateOf("") }
    var turnCred by remember { mutableStateOf("") }
    LaunchedEffect(turn) {
        turn?.let { turnUrls = it.first; turnUser = it.second; turnCred = it.third }
    }
    val fixed = channels.filter { !it.isTemp }
    val temp = channels.filter { it.isTemp }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item { BackHeader("管理後台", onBack) }

        item { SectionLabel("固定頻道") }
        item {
            ActionButton("＋ 新增固定頻道", Modifier.fillMaxWidth()) { showCreate = true }
            Spacer(Modifier.height(10.dp))
        }
        items(fixed, key = { it.id }) { ch ->
            Card(onClick = { onOpenChannel(ch.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.name, color = C.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("管理成員 ›", color = C.amber, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        item { SectionLabel("臨時頻道") }
        if (temp.isEmpty()) item { Text("目前沒有臨時頻道", color = C.muted, fontSize = 14.sp) }
        items(temp, key = { it.id }) { ch ->
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(ch.name, color = C.text, fontWeight = FontWeight.Bold)
                        Text("代碼 ${ch.code}．${ch.memberCount} 人", color = C.muted, fontSize = 13.sp)
                    }
                    Text("刪除", color = C.red, fontSize = 14.sp, modifier = Modifier.clickable { deleting = ch }.padding(6.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        item {
            SectionLabel("人員與管理員")
            Text("員工要先用 Google 登入 App 一次，才會出現在這裡。", color = C.muted, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
        }
        items(users, key = { it.uid }) { u ->
            val isAdm = u.uid in admins
            UserRow(u) {
                Text(
                    if (isAdm) "管理員" else "設為管理員",
                    color = if (isAdm) C.bg else C.muted,
                    fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isAdm) C.amber else Color.Transparent)
                        .border(1.dp, if (isAdm) C.amber else C.line, RoundedCornerShape(50))
                        .clickable {
                            if (isAdm && admins.size <= 1) { act.toast("至少要保留一位管理員"); return@clickable }
                            if (isAdm && u.uid == me.uid) { act.toast("不能取消自己的管理員，請由其他管理員處理"); return@clickable }
                            scope.launch { runCatching { Repo.setAdmin(u.uid, !isAdm) }.onFailure { act.toast(friendlyError(it)) } }
                        }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
        }

        item {
            SectionLabel("連線設定（進階，可留空）")
            Text(
                "少數網路（公司防火牆、部分行動網路）手機之間直連不上，需要 TURN 轉接伺服器。沒有就留空。",
                color = C.muted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(8.dp))
            Field("TURN 網址（例：turn:example.com:3478）", turnUrls) { turnUrls = it }
            Field("帳號", turnUser) { turnUser = it }
            Field("密碼", turnCred) { turnCred = it }
            Spacer(Modifier.height(8.dp))
            ActionButton("儲存連線設定", Modifier.fillMaxWidth(), primary = false) {
                scope.launch {
                    runCatching { Repo.saveTurn(turnUrls, turnUser, turnCred) }
                        .onSuccess { act.toast("已儲存，下次進頻道生效") }
                        .onFailure { act.toast(friendlyError(it)) }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }

    if (showCreate) TextDialog("新增固定頻道", "頻道名稱（例：倉庫組）", "建立", onDismiss = { showCreate = false }) { name ->
        showCreate = false
        scope.launch {
            runCatching { Repo.createFixed(me, name) }
                .onSuccess { onOpenChannel(it) }
                .onFailure { act.toast(friendlyError(it)) }
        }
    }
    deleting?.let { ch ->
        ConfirmDialog("刪除「${ch.name}」？", "頻道裡的人會被移出，無法復原。", "刪除", onDismiss = { deleting = null }) {
            deleting = null
            scope.launch { runCatching { Repo.deleteChannel(ch) }.onFailure { act.toast(friendlyError(it)) } }
        }
    }
}

@Composable
fun AdminChannelScreen(act: MainActivity, channel: ChannelInfo, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val users by remember { Repo.users().catch { emit(emptyList()) } }.collectAsState(initial = emptyList())
    val members by remember(channel.id) { Repo.channelMembers(channel.id).catch { emit(emptySet()) } }.collectAsState(initial = emptySet())
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            BackHeader(channel.name, onBack)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("改名稱", primary = false) { renaming = true }
                ActionButton("刪除頻道", danger = true) { deleting = true }
            }
            SectionLabel("成員（已加入 ${members.size} 人）")
            Text("勾選就加入，取消勾選就移出。", color = C.muted, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
        }
        items(users, key = { it.uid }) { u ->
            val on = u.uid in members
            UserRow(u, onClick = {
                scope.launch { runCatching { Repo.setMember(channel.id, u.uid, !on) }.onFailure { act.toast(friendlyError(it)) } }
            }) {
                Checkbox(
                    checked = on,
                    onCheckedChange = { v ->
                        scope.launch { runCatching { Repo.setMember(channel.id, u.uid, v) }.onFailure { act.toast(friendlyError(it)) } }
                    },
                    colors = CheckboxDefaults.colors(checkedColor = C.amber, checkmarkColor = C.bg, uncheckedColor = C.muted),
                )
            }
            Spacer(Modifier.height(6.dp))
        }
        item { Spacer(Modifier.height(40.dp)) }
    }

    if (renaming) TextDialog("改頻道名稱", "新名稱", "儲存", initial = channel.name, onDismiss = { renaming = false }) { name ->
        renaming = false
        scope.launch { runCatching { Repo.renameChannel(channel.id, name) }.onFailure { act.toast(friendlyError(it)) } }
    }
    if (deleting) ConfirmDialog("刪除「${channel.name}」？", "所有成員會被移出，無法復原。", "刪除", onDismiss = { deleting = false }) {
        deleting = false
        scope.launch {
            runCatching { Repo.deleteChannel(channel) }
                .onSuccess { onBack() }
                .onFailure { act.toast(friendlyError(it)) }
        }
    }
}

// =====================================================================
// 共用小元件
// =====================================================================

@Composable
private fun BackHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "←", color = C.text, fontSize = 22.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onBack).padding(8.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(title, color = C.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun UserRow(u: UserInfo, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.surface)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(u.name, u.photo, 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(u.name, color = C.text, fontSize = 15.sp, maxLines = 1)
            Text(u.email, color = C.muted, fontSize = 12.sp, maxLines = 1)
        }
        trailing()
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

@Composable
private fun TextDialog(
    title: String,
    label: String,
    confirm: String,
    initial: String = "",
    numeric: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { v -> text = if (numeric) v.filter { it.isDigit() }.take(6) else v.take(30) },
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text(confirm, color = C.amber) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.muted) } },
        containerColor = C.surface,
    )
}

@Composable
private fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = C.red) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = C.muted) } },
        containerColor = C.surface,
    )
}

private fun isIgnoringBattery(ctx: Context): Boolean {
    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    return pm.isIgnoringBatteryOptimizations(ctx.packageName)
}

@SuppressLint("BatteryLife")
private fun requestIgnoreBattery(ctx: Context) {
    runCatching {
        ctx.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:${ctx.packageName}"))
        )
    }.onFailure {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

// =====================================================================
// 自動更新提示
// =====================================================================

@Composable
fun UpdatePrompt(act: MainActivity) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<com.rcj811.walkie.core.UpdateInfo?>(null) }
    var progress by remember { mutableStateOf(-1) } // -1 未開始；0..100 下載中；101 已下載
    var file by remember { mutableStateOf<java.io.File?>(null) }
    var needPermission by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { info = com.rcj811.walkie.core.Updater.check() }
    val u = info ?: return
    if (dismissed) return

    fun tryInstall() {
        val f = file ?: return
        if (com.rcj811.walkie.core.Updater.canInstall(act)) {
            needPermission = false
            com.rcj811.walkie.core.Updater.install(act, f)
        } else needPermission = true
    }

    AlertDialog(
        onDismissRequest = { if (progress < 0) dismissed = true },
        title = { Text("有新版本 v${u.versionName}") },
        text = {
            Column {
                when {
                    needPermission -> Text("第一次更新需要允許「安裝不明來源的應用程式」。按「去設定」打開開關，回來後按「繼續安裝」。")
                    progress in 0..100 -> {
                        Text("下載中… $progress%")
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.surfaceHi)) {
                            Box(Modifier.fillMaxWidth(progress / 100f).height(6.dp).background(C.amber))
                        }
                    }
                    progress == 101 -> Text("下載完成，按「安裝」更新。")
                    else -> Text(u.notes.ifBlank { "修正與改善" }.take(600), fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            when {
                needPermission -> Row {
                    TextButton(onClick = { com.rcj811.walkie.core.Updater.openInstallPermission(act) }) { Text("去設定", color = C.muted) }
                    TextButton(onClick = { tryInstall() }) { Text("繼續安裝", color = C.amber) }
                }
                progress in 0..100 -> {}
                progress == 101 -> TextButton(onClick = { tryInstall() }) { Text("安裝", color = C.amber) }
                else -> TextButton(onClick = {
                    progress = 0
                    scope.launch {
                        runCatching { com.rcj811.walkie.core.Updater.download(act, u) { progress = it } }
                            .onSuccess { file = it; progress = 101; tryInstall() }
                            .onFailure { progress = -1; act.toast("下載失敗：${it.message}") }
                    }
                }) { Text("立即更新", color = C.amber) }
            }
        },
        dismissButton = {
            if (progress < 0 && !needPermission) TextButton(onClick = { dismissed = true }) { Text("稍後", color = C.muted) }
        },
        containerColor = C.surface,
    )
}
