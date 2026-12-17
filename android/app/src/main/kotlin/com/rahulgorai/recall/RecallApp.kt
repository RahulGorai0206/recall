package com.rahulgorai.recall

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import android.app.Activity
import com.rahulgorai.recall.data.Api
import com.rahulgorai.recall.data.ApiException
import com.rahulgorai.recall.data.Auth
import com.rahulgorai.recall.data.Downloader
import com.rahulgorai.recall.data.Prefs
import com.rahulgorai.recall.data.RecallDao
import com.rahulgorai.recall.data.RecallDb
import com.rahulgorai.recall.data.SaveWorker
import com.rahulgorai.recall.data.Share
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

val Context.recall: RecallApp get() = applicationContext as RecallApp

class RecallApp : Application(), SingletonImageLoader.Factory {
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val auth by lazy { Auth(this) }
  val api by lazy { Api(auth) }
  val prefs by lazy { Prefs(this) }
  val downloader by lazy { Downloader(this, prefs) }
  val dao: RecallDao by lazy { Room.databaseBuilder(this, RecallDb::class.java, "recall.db").build().dao() }

  suspend fun save(url: String) {
    dao.put(Share(url))
    SaveWorker.enqueue(this, url, prefs.wifiOnly.first())
  }

  /** Loaded at start-up, so the first screen already has the right colours. Null until read. */
  val themeMode by lazy { prefs.themeMode.stateIn(scope, SharingStarted.Eagerly, null) }

  override fun onCreate() {
    super.onCreate()
    themeMode
    // Our server refused this account (for example, it was removed from the allowed list): sign out.
    api.onForbidden = { scope.launch { if (auth.signedIn.value) deny() } }
  }

  /** Google sign-in, then the server must accept the account before the app opens. */
  suspend fun signIn(activity: Activity) {
    auth.signIn(activity)
    try {
      api.checkAccess()
    } catch (e: ApiException) {
      if (e.code == 403) deny() else auth.signOut()
      throw e
    } catch (e: Exception) {
      auth.signOut()
      throw e
    }
    auth.markAllowed()
  }

  private suspend fun deny() {
    val who = auth.email
    signOut()
    auth.markDenied(who)
  }

  suspend fun signOut() {
    WorkManager.getInstance(this).cancelAllWork()
    auth.signOut()
    dao.clearItems()
    dao.clearShares()
  }

  override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
    .components { add(OkHttpNetworkFetcherFactory(callFactory = { api.client })) }
    .crossfade(200)
    .build()
}
