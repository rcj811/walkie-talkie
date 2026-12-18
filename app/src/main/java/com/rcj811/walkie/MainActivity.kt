package com.rcj811.walkie

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.rcj811.walkie.core.Backend
import com.rcj811.walkie.core.ChannelInfo
import com.rcj811.walkie.core.Me
import com.rcj811.walkie.core.Repo
import com.rcj811.walkie.core.friendlyError
import com.rcj811.walkie.rtc.SessionManager
import com.rcj811.walkie.ui.AdminChannelScreen
import com.rcj811.walkie.ui.AdminScreen
import com.rcj811.walkie.ui.C
import com.rcj811.walkie.ui.HomeScreen
import com.rcj811.walkie.ui.LoginScreen
import com.rcj811.walkie.ui.RoomScreen
import com.rcj811.walkie.ui.SetupScreen
import com.rcj811.walkie.ui.UpdatePrompt
import com.rcj811.walkie.ui.WalkieTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data class Room(val id: String, val name: String) : Screen
    data object Admin : Screen
    data class AdminChannel(val id: String) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WalkieTheme {
                Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
                    AppRoot(this@MainActivity)
                    if (Backend.ready) UpdatePrompt(this@MainActivity)
                }
            }
        }
    }

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}

@Composable
private fun AppRoot(act: MainActivity) {
    if (!Backend.ready) {
        SetupScreen(Backend.problem ?: "尚未設定")
        return
    }

    var uid by remember { mutableStateOf(Backend.auth.currentUser?.uid) }
    DisposableEffect(Unit) {
        val l = FirebaseAuth.AuthStateListener { uid = it.currentUser?.uid }
        Backend.auth.addAuthStateListener(l)
        onDispose { Backend.auth.removeAuthStateListener(l) }
    }
    val scope = rememberCoroutineScope()
    val myUid = uid
    if (myUid == null) {
        LoginScreen(act)
        return
    }
    val me = Me.current() ?: return

    LaunchedEffect(myUid) { runCatching { Repo.saveProfile(me, Backend.auth.currentUser?.email) } }

    var dbError by remember { mutableStateOf<String?>(null) }
    val admins by remember(myUid) {
        Repo.admins().catch { dbError = friendlyError(it); emit(emptySet()) }
    }.collectAsState(initial = null)
    val allChannelsOrNull by remember(myUid) {
        Repo.allChannels().catch { dbError = friendlyError(it) }
    }.collectAsState(initial = null)
    val allChannels = allChannelsOrNull ?: emptyList()
    val myIdsOrNull by remember(myUid) {
        Repo.myChannelIds(myUid).catch { dbError = friendlyError(it) }
    }.collectAsState(initial = null)
    val myIds = myIdsOrNull ?: emptySet()
    val session by SessionManager.current.collectAsState()

    var screen by remember {
        mutableStateOf<Screen>(SessionManager.current.value?.let { Screen.Room(it.channelId, it.ui.value.channelName) } ?: Screen.Home)
    }
    val isAdmin = admins?.contains(myUid) == true
    val myChannels = allChannels.filter { it.id in myIds }

    // 進頻道前先要麥克風（和通知）權限
    var pending by remember { mutableStateOf<ChannelInfo?>(null) }
    fun enterNow(ch: ChannelInfo) {
        if (SessionManager.enter(act, ch)) screen = Screen.Room(ch.id, ch.name)
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val ch = pending
        pending = null
        if (ch != null) {
            if (res[Manifest.permission.RECORD_AUDIO] == true ||
                ContextCompat.checkSelfPermission(act, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ) enterNow(ch) else act.toast("需要麥克風權限才能對講")
        }
    }
    fun enter(ch: ChannelInfo) {
        val need = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(act, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(act, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isEmpty()) enterNow(ch) else { pending = ch; permLauncher.launch(need.toTypedArray()) }
    }

    // 已經不存在的頻道（例如臨時頻道關閉了），從自己的清單清掉
    LaunchedEffect(allChannelsOrNull, myIdsOrNull) {
        val all = allChannelsOrNull ?: return@LaunchedEffect
        val ids = myIdsOrNull ?: return@LaunchedEffect
        val exist = all.map { it.id }.toSet()
        for (cid in ids - exist) runCatching { Repo.removeMyStaleIndex(myUid, cid) }
    }

    // 頻道被刪除或被移出時，自動離開
    val latestIds = rememberUpdatedState(myIdsOrNull)
    LaunchedEffect(myIdsOrNull, session) {
        val s = session ?: return@LaunchedEffect
        if (myIdsOrNull?.contains(s.channelId) != false) return@LaunchedEffect
        delay(2500) // 剛建立的頻道，索引可能還沒同步回來，等一下再確認
        if (latestIds.value?.contains(s.channelId) == false && SessionManager.current.value === s) {
            SessionManager.leave(act)
            if (screen is Screen.Room) screen = Screen.Home
            act.toast("你已不在這個頻道")
        }
    }

    when (val sc = screen) {
        Screen.Home -> HomeScreen(
            act = act,
            me = me,
            isAdmin = isAdmin,
            noAdminYet = admins?.isEmpty() == true,
            channels = myChannels,
            activeChannelId = session?.channelId,
            dbError = dbError,
            onEnter = { enter(it) },
            onAdmin = { screen = Screen.Admin },
            onClaimAdmin = {
                scope.launch {
                    runCatching { Repo.claimFirstAdmin(myUid) }
                        .onSuccess { act.toast("你現在是管理員") }
                        .onFailure { act.toast(friendlyError(it)) }
                }
            },
        )
        is Screen.Room -> {
            val s = session
            if (s == null || s.channelId != sc.id) {
                LaunchedEffect(Unit) { screen = Screen.Home }
            } else {
                BackHandler { act.moveTaskToBack(true) } // 返回鍵：退到背景繼續收聽
                RoomScreen(
                    act = act,
                    session = s,
                    me = me,
                    channel = allChannels.firstOrNull { it.id == sc.id },
                    onLeave = { SessionManager.leave(act); screen = Screen.Home },
                )
            }
        }
        Screen.Admin -> {
            BackHandler { screen = Screen.Home }
            AdminScreen(
                act = act,
                me = me,
                admins = admins ?: emptySet(),
                channels = allChannels,
                onBack = { screen = Screen.Home },
                onOpenChannel = { screen = Screen.AdminChannel(it) },
            )
        }
        is Screen.AdminChannel -> {
            BackHandler { screen = Screen.Admin }
            val ch = allChannels.firstOrNull { it.id == sc.id }
            if (ch == null) LaunchedEffect(Unit) { screen = Screen.Admin }
            else AdminChannelScreen(act = act, channel = ch, onBack = { screen = Screen.Admin })
        }
    }
}
