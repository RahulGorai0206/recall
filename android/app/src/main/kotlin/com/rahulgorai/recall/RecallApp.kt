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
import com.rahulgorai.recall.data.Item
import kotlinx.coroutines.CancellationException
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

  // Changes shown before the server has confirmed them. A refresh that started earlier mustn't undo them.
  private val shown = java.util.concurrent.ConcurrentHashMap<String, Item>()
  private val removed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

  /** The server's list, with changes still on their way to it kept as shown. */
  fun withPending(fromServer: List<Item>): List<Item> =
    fromServer.filterNot { it.id in removed }.map { shown[it.id] ?: it }

  /** Shows "reading again" at once; puts the item back if the server refuses. */
  fun reread(item: Item, onError: (String) -> Unit) {
    val now = item.copy(status = "rereading", error = null)
    shown[item.id] = now
    scope.launch {
      dao.put(listOf(now))
      try {
        dao.put(listOf(api.reread(item.id).item))
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        dao.put(listOf(item))
        onError(e.message ?: "Can't reach the server")
      } finally {
        shown.remove(item.id)
      }
    }
  }

  /** Removes the card at once; puts it back if the server can't delete it. */
  fun delete(item: Item, onError: (String) -> Unit) {
    removed += item.id
    scope.launch {
      dao.deleteItem(item.id)
      try {
        api.delete(item.id)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        dao.put(listOf(item))
        onError(e.message ?: "Can't reach the server")
      } finally {
        removed -= item.id
      }
    }
  }

  suspend fun signOut() {
    auth.signOut() // first, so the screen changes straight away
    WorkManager.getInstance(this).cancelAllWork()
    dao.clearItems()
    dao.clearShares()
  }

  override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
    .components { add(OkHttpNetworkFetcherFactory(callFactory = { api.client })) }
    .crossfade(200)
    .build()
}
