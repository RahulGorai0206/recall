package com.rahulgorai.recall.data

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.rahulgorai.recall.BuildConfig
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await

/** Google sign-in through Firebase. The app only ever holds a short-lived token, never a cloud key. */
class Auth(context: Context) {
  val devMode = BuildConfig.DEV_AUTH
  val configured = devMode || (BuildConfig.FIREBASE_API_KEY.isNotEmpty() && BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotEmpty())

  private val credentials by lazy { CredentialManager.create(context) }
  private val firebase: FirebaseAuth? =
    if (devMode || !configured) null
    else FirebaseAuth.getInstance(
      FirebaseApp.initializeApp(
        context,
        FirebaseOptions.Builder()
          .setApiKey(BuildConfig.FIREBASE_API_KEY)
          .setApplicationId(BuildConfig.FIREBASE_APP_ID)
          .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
          .build(),
      )
    )

  private val _signedIn = MutableStateFlow(devMode || firebase?.currentUser != null)
  val signedIn: StateFlow<Boolean> = _signedIn
  val email: String get() = if (devMode) "Dev mode" else firebase?.currentUser?.email.orEmpty()

  init {
    firebase?.addAuthStateListener { _signedIn.value = it.currentUser != null }
  }

  suspend fun signIn(activity: Activity) {
    val auth = checkNotNull(firebase) { "Sign-in isn't set up in this build" }
    val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
    val result = credentials.getCredential(activity, GetCredentialRequest(listOf(option))).credential
    check(result is CustomCredential && result.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
      "Unexpected sign-in result"
    }
    val google = GoogleIdTokenCredential.createFrom(result.data)
    auth.signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await()
  }

  /** Firebase refreshes the token by itself shortly before it expires. */
  suspend fun token(): String? =
    if (devMode) "dev" else firebase?.currentUser?.getIdToken(false)?.await()?.token

  suspend fun signOut() {
    firebase?.signOut()
    runCatching { credentials.clearCredentialState(ClearCredentialStateRequest()) }
  }
}
