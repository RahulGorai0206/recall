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
import com.rahulgorai.recall.data.Api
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
import kotlinx.coroutines.flow.first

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
