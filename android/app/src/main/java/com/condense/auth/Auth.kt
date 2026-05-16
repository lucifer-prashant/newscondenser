package com.condense.auth

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.condense.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

object Auth {
    private val _state = MutableStateFlow(FirebaseAuth.getInstance().currentUser?.uid)
    val uid: StateFlow<String?> = _state.asStateFlow()

    init {
        FirebaseAuth.getInstance().addAuthStateListener { _state.value = it.currentUser?.uid }
    }

    suspend fun signInWithGoogle(ctx: Context) {
        val webClientId = ctx.getString(R.string.default_web_client_id)
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(webClientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(true)
            .build()
        val req = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val cm = CredentialManager.create(ctx)
        val resp = cm.getCredential(ctx, req)
        val cred = resp.credential
        if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val gid = GoogleIdTokenCredential.createFrom(cred.data)
            val firebaseCred = GoogleAuthProvider.getCredential(gid.idToken, null)
            FirebaseAuth.getInstance().signInWithCredential(firebaseCred).await()
        } else {
            error("Unexpected credential type")
        }
    }

    fun signOut() = FirebaseAuth.getInstance().signOut()
}
