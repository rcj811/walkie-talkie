package com.rcj811.walkie.ui

import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.GoogleAuthProvider
import com.rcj811.walkie.core.Backend
import com.rcj811.walkie.core.Me
import com.rcj811.walkie.core.Repo
import kotlinx.coroutines.tasks.await

object GoogleLogin {
    /** 成功回傳 null，失敗回傳錯誤說明 */
    suspend fun signIn(activity: Activity): String? {
        val clientId = Backend.setup?.webClientId
            ?: return "設定檔裡沒有 Google 登入資料。請到 Firebase 啟用 Google 登入後，重新下載 google-services.json。"
        return try {
            val option = GetSignInWithGoogleOption.Builder(clientId).build()
            val req = GetCredentialRequest.Builder().addCredentialOption(option).build()
            val res = CredentialManager.create(activity).getCredential(activity, req)
            val cred = res.credential
            if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val g = GoogleIdTokenCredential.createFrom(cred.data)
                Backend.auth.signInWithCredential(GoogleAuthProvider.getCredential(g.idToken, null)).await()
                Me.current()?.let { Repo.saveProfile(it, Backend.auth.currentUser?.email) }
                null
            } else {
                "登入方式不支援"
            }
        } catch (e: GetCredentialCancellationException) {
            "已取消登入"
        } catch (e: Exception) {
            "登入失敗：${e.message}"
        }
    }

    suspend fun signOut(activity: Activity) {
        Backend.auth.signOut()
        runCatching {
            CredentialManager.create(activity).clearCredentialState(androidx.credentials.ClearCredentialStateRequest())
        }
    }
}
