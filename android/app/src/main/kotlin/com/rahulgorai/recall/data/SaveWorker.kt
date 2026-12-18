package com.rahulgorai.recall.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.rahulgorai.recall.MainActivity
import com.rahulgorai.recall.R
import com.rahulgorai.recall.recall
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Share → download on the phone → upload to private storage → hand over to the server. */
class SaveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  private val app = context.recall
  private val dao = app.dao
  private val url = inputData.getString(URL).orEmpty()

  override suspend fun doWork(): Result {
    if (dao.share(url) == null) return Result.success()
    val dir = File(applicationContext.cacheDir, "save-${url.hashCode()}")
    val saved = try {
      save(dir)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Saving failed, attempt $runAttemptCount", e)
      val temporary = if (e is ApiException) e.temporary else e is IOException
      if (temporary && runAttemptCount < 5) {
        dao.stage(url, Stage.WAITING)
        return Result.retry()
      }
      dao.stage(url, Stage.FAILED, error = if (temporary) "Couldn't reach the server" else e.message)
      return Result.success()
    } finally {
      dir.deleteRecursively()
    }
    dao.put(listOf(saved))
    dao.deleteShare(url)
    awaitResult(saved)
    return Result.success()
  }

  private suspend fun save(dir: File): Item {
    // Gemini reads public YouTube videos directly, so there's nothing to download.
    // Its length is checked here first, so a long one is never sent. If YouTube won't say, the server
    // measures it before indexing anything.
    if (sourceOf(url) == "youtube") {
      dao.stage(url, Stage.DOWNLOADING)
      val seconds = try {
        app.downloader.length(url)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Couldn't check the video's length; the server will", e)
        null
      }
      if (seconds != null && tooLong(seconds.toDouble())) throw TooLong()
      return app.api.add(NewItem(url, "link", duration = seconds ?: 0)).item
    }

    dao.stage(url, Stage.DOWNLOADING)
    val got = try {
      withProgress(Stage.DOWNLOADING) { app.downloader.download(url, dir, it) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: TooLong) {
      throw e // not handed to the server either
    } catch (e: Exception) {
      Log.w(TAG, "Phone download failed, handing the link to the server", e)
      null
    } ?: return app.api.add(NewItem(url, "link")).item

    val added = app.api.add(
      NewItem(
        url, "upload", Downloader.TYPES.getValue(got.file.extension), got.thumb != null,
        got.title.take(500), got.caption.take(20_000), got.author.take(200), got.seconds,
      )
    )
    // Kept on the phone first, so the card shows it at once and never has to fetch it.
    got.thumb?.let { runCatching { app.thumbs.keep(added.item.id, it) } }
    val link = added.upload ?: return added.item // already saved earlier
    dao.stage(url, Stage.UPLOADING)
    if (got.thumb != null && added.thumb_upload != null) app.api.upload(added.thumb_upload, got.thumb) {}
    withProgress(Stage.UPLOADING) { app.api.upload(link, got.file, it) }
    return app.api.uploaded(added.item.id).item
  }

  /** Progress arrives far faster than the screen needs, so only the latest value is written. */
  private suspend fun <T> withProgress(stage: Stage, block: suspend ((Float) -> Unit) -> T): T = coroutineScope {
    val latest = Channel<Float>(Channel.CONFLATED)
    val writer = launch {
      for (p in latest) {
        dao.stage(url, stage, p.coerceIn(0f, 1f))
        delay(120)
      }
    }
    try {
      block { latest.trySend(it) }
    } finally {
      writer.cancel()
    }
  }

  private suspend fun awaitResult(first: Item) {
    var item = first
    repeat(40) {
      if (item.ready || item.failed) return@repeat
      delay(3_000)
      item = runCatching { app.api.detail(first.id).item }.getOrNull() ?: return@repeat
      dao.put(listOf(item))
    }
    if (item.ready) notify(applicationContext, item.id.hashCode(), "Saved", item.title)
    if (item.failed) notify(applicationContext, item.id.hashCode(), "Couldn't save this", item.error.orEmpty())
  }

  override suspend fun getForegroundInfo(): ForegroundInfo {
    val n = builder(applicationContext, "Saving…", sourceOf(url)).setOngoing(true).build()
    return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(1, n)
  }

  companion object {
    private const val TAG = "SaveWorker"
    private const val URL = "url"
    private const val CHANNEL = "saves"

    fun enqueue(context: Context, url: String, wifiOnly: Boolean) {
      // YouTube only sends a link, so it doesn't need to wait for Wi-Fi.
      val network = if (wifiOnly && sourceOf(url) != "youtube") NetworkType.UNMETERED else NetworkType.CONNECTED
      val work = OneTimeWorkRequestBuilder<SaveWorker>()
        .setInputData(workDataOf(URL to url))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
        .build()
      WorkManager.getInstance(context).enqueueUniqueWork("save:$url", ExistingWorkPolicy.REPLACE, work)
    }

    private fun builder(context: Context, title: String, text: String): NotificationCompat.Builder {
      context.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CHANNEL, "Saved items", NotificationManager.IMPORTANCE_LOW))
      val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
      )
      return NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notify)
        .setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(true)
    }

    private fun notify(context: Context, id: Int, title: String, text: String) {
      val allowed = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
      if (allowed) NotificationManagerCompat.from(context).notify(id, builder(context, title, text).build())
    }
  }
}
