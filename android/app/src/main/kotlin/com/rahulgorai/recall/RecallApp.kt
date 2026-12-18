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
import com.rahulgorai.recall.data.CachedDetail
import com.rahulgorai.recall.data.Detail
import com.rahulgorai.recall.data.ADD_DETAILS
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

private const val LINKS_LAST_MS = 50 * 60 * 1000L // the server's links last 60 minutes; keep a margin

class RecallApp : Application(), SingletonImageLoader.Factory {
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val auth by lazy { Auth(this) }
  val api by lazy { Api(auth) }
  val thumbs by lazy { com.rahulgorai.recall.data.Thumbs(this, api) }
  val prefs by lazy { Prefs(this) }
  val downloader by lazy { Downloader(this, prefs) }
  val dao: RecallDao by lazy { Room.databaseBuilder(this, RecallDb::class.java, "recall.db").addMigrations(ADD_DETAILS, com.rahulgorai.recall.data.ADD_SHARED_FILES).build().dao() }

  /** Saves a link, or tries a failed share again (keeping a shared file's copy). */
  suspend fun save(url: String) {
    dao.put(dao.share(url)?.copy(stage = com.rahulgorai.recall.data.Stage.WAITING, progress = 0f, error = null) ?: Share(url))
    SaveWorker.enqueue(this, url, prefs.wifiOnly.first())
  }

  /** Takes in photos and videos shared from another app. Must finish while the share screen is open. */
  suspend fun receive(uris: List<android.net.Uri>, typeHint: String?) = com.rahulgorai.recall.data.Incoming(this).receive(uris, typeHint)
    .also { got -> got.saved.forEach { share -> if (dao.share(share.url) == null) { dao.put(share); SaveWorker.enqueue(this, share.url, prefs.wifiOnly.first()) } } }

  fun dismiss(share: Share) {
    scope.launch { dao.deleteShare(share.url); share.file?.let { java.io.File(it).delete() } }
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
      dao.deleteDetail(item.id)
      try {
        api.delete(item.id)
        thumbs.delete(item.id)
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

  // ---- Details, kept on the phone so items open instantly ----

  private val detailJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val prefetching = kotlinx.coroutines.sync.Mutex()

  /** The saved copy, if any, and whether its video and photo links are still valid (they last an hour). */
  suspend fun savedDetail(id: String): Pair<Detail, Boolean>? = dao.detail(id)?.let { saved ->
    runCatching { detailJson.decodeFromString<Detail>(saved.json) }.getOrNull()
      ?.let { it to (System.currentTimeMillis() - saved.fetchedAt < LINKS_LAST_MS) }
  }

  /** Fresh from the server, and saved for next time. */
  suspend fun fetchDetail(id: String): Detail = api.detail(id).also {
    dao.put(CachedDetail(id, detailJson.encodeToString(Detail.serializer(), it), System.currentTimeMillis()))
    // The card in the library updates from the same reply, unless a change of yours is still on its way.
    if (id !in removed) dao.put(listOf(shown[id] ?: it.item))
  }

  /** Checks one item on the server (used while it's being read). Gone there means gone here. */
  suspend fun refreshItem(id: String) {
    try {
      fetchDetail(id)
    } catch (e: ApiException) {
      if (e.code == 404) { dao.deleteItem(id); dao.deleteDetail(id); thumbs.delete(id) }
    }
  }

  /**
   * After the library refreshes, quietly fetch details that aren't saved yet or have changed since (for
   * example after a re-read), so even a first open is instant. One at a time, and only one pass at once.
   */
  fun prefetch(items: List<Item>) {
    if (!prefetching.tryLock()) return
    scope.launch {
      try {
        for (item in items.filter { it.ready }) {
          val saved = savedDetail(item.id)?.first?.item
          val stale = saved == null || saved.title != item.title || saved.summary != item.summary || saved.status != item.status
          if (stale) runCatching { fetchDetail(item.id) }.onFailure { if (it is CancellationException) throw it }
        }
      } finally {
        prefetching.unlock()
      }
    }
  }

  suspend fun signOut() {
    auth.signOut() // first, so the screen changes straight away
    WorkManager.getInstance(this).cancelAllWork()
    dao.clearItems()
    dao.clearDetails()
    dao.clearShares()
    thumbs.clear()
    java.io.File(filesDir, "incoming").deleteRecursively()
  }

  override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
    .components { add(OkHttpNetworkFetcherFactory(callFactory = { api.client })) }
    .crossfade(200)
    .build()
}
