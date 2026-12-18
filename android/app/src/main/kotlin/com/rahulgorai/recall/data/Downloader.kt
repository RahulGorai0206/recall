package com.rahulgorai.recall.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Longer than the app keeps. Final: nothing is downloaded, uploaded or handed to the server. */
class TooLong : Exception(MESSAGE) {
  companion object { const val MESSAGE = "Longer than 2:30, not saved" }
}

/** Rounded to the second, so 150.4 s counts as 2:30; an unknown length (0) isn't refused here. */
fun tooLong(seconds: Double): Boolean = Math.round(seconds) > Downloader.MAX_SECONDS

class Download(val file: File, val thumb: File?, val title: String, val caption: String, val author: String, val seconds: Int)

/** Runs yt-dlp on the phone, so requests come from a normal connection instead of a cloud server. */
class Downloader(private val context: Context, private val prefs: Prefs) {
  private val lock = Mutex()
  private var started = false

  private suspend fun start() = lock.withLock {
    if (started) return@withLock
    withContext(Dispatchers.IO) {
      YoutubeDL.getInstance().init(context)
      FFmpeg.getInstance().init(context)
    }
    started = true
  }

  /** Sites change often, so the downloader needs regular updates. */
  suspend fun update(): Boolean {
    start()
    return lock.withLock {
      withContext(Dispatchers.IO) {
        runCatching { YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE) }
          .onFailure { Log.w(TAG, "Downloader update failed", it) }
          .onSuccess { prefs.setDownloaderUpdated(System.currentTimeMillis()) }
          .isSuccess
      }
    }
  }

  suspend fun download(url: String, dir: File, onProgress: (Float) -> Unit): Download {
    start()
    val stale = System.currentTimeMillis() - prefs.downloaderUpdated() > TimeUnit.DAYS.toMillis(7)
    if (stale) update()
    return try {
      run(url, dir, onProgress)
    } catch (e: CancellationException) {
      throw e
    } catch (e: TooLong) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Download failed (updated first: $stale)", e)
      if (stale || !update()) throw e
      run(url, dir, onProgress) // once more with a fresh downloader
    }
  }

  /** The video's length in seconds, without downloading it. Null if the site won't say. */
  suspend fun length(url: String): Int? {
    start()
    return withContext(Dispatchers.IO) {
      val req = YoutubeDLRequest(url).apply {
        addOption("--playlist-items", "1")
        addOption("--socket-timeout", "20")
      }
      runInterruptible { YoutubeDL.getInstance().getInfo(req) }.duration.takeIf { it > 0 }
    }
  }

  private suspend fun run(url: String, dir: File, onProgress: (Float) -> Unit): Download = withContext(Dispatchers.IO) {
    dir.deleteRecursively()
    dir.mkdirs()
    val req = YoutubeDLRequest(url).apply {
      addOption("-f", "b[ext=mp4][height<=1280]/bv*[ext=mp4][height<=1280]+ba[ext=m4a]/b[height<=1280]/b")
      addOption("-o", "${dir.path}/media.%(ext)s")
      addOption("--merge-output-format", "mp4")
      addOption("--max-filesize", "200M")
      addOption("--playlist-items", "1")
      addOption("--socket-timeout", "20")
      addOption("--no-mtime")
      addOption("--write-info-json")
      // yt-dlp skips a video longer than the limit before downloading any of it (unknown lengths pass).
      addOption("--match-filter", "duration <=? $MAX_SECONDS")
    }
    val id = "recall-${dir.name}"
    try {
      val done = runInterruptible { YoutubeDL.getInstance().execute(req, id) { p, _, _ -> if (p >= 0) onProgress(p / 100f) } }
      if ("does not pass filter" in done.out) throw TooLong()
    } finally {
      YoutubeDL.getInstance().destroyProcessById(id)
    }
    val file = dir.listFiles()?.firstOrNull { it.name.startsWith("media.") && it.extension in TYPES }
      ?: error("Nothing was downloaded")
    val info = dir.listFiles()?.firstOrNull { it.name.endsWith(".info.json") }
      ?.let { runCatching { Json.parseToJsonElement(it.readText()).jsonObject }.getOrNull() }
    val seconds = info?.get("duration")?.jsonPrimitive?.doubleOrNull?.toInt()?.takeIf { it > 0 } ?: lengthOf(file)
    // The site may not have said; the file itself does. Checked before anything is uploaded.
    if (tooLong(maxOf(seconds, lengthOf(file)).toDouble())) throw TooLong()
    Download(
      file, thumbnail(file, File(dir, "thumb.jpg"), seconds), info.text("title"), info.text("description"),
      info.text("uploader").ifEmpty { info.text("channel") },
      seconds,
    )
  }

  private fun JsonObject?.text(key: String) = this?.get(key)?.jsonPrimitive?.contentOrNull.orEmpty()

  private fun lengthOf(video: File): Int = runCatching {
    val r = MediaMetadataRetriever()
    try {
      r.setDataSource(video.path)
      r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()?.div(1000)?.toInt()
    } finally {
      r.release()
    }
  }.getOrNull() ?: 0

  private fun thumbnail(video: File, out: File, seconds: Int): File? = runCatching {
    val r = MediaMetadataRetriever()
    try {
      r.setDataSource(video.path)
      val frame = r.getFrameAtTime(seconds.coerceAtMost(60) * 200_000L) // a fifth of the way in: openings are often black
        ?: return null
      val scale = 540f / frame.width.coerceAtLeast(540)
      val small = Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt(), (frame.height * scale).toInt(), true)
      out.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }
      out
    } finally {
      r.release()
    }
  }.getOrNull()

  companion object {
    private const val TAG = "Downloader"
    const val MAX_SECONDS = 150
    val TYPES = mapOf("mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime", "mkv" to "video/x-matroska", "3gp" to "video/3gpp")
  }
}
