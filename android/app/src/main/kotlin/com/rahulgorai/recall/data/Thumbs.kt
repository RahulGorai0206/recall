package com.rahulgorai.recall.data

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Thumbnails kept on the phone for good, one small JPEG per item. The phone's own thumbnail is stored the
 * moment a video is downloaded; any other (YouTube, the backup downloader, another phone) is fetched once.
 * After that the library never asks the server for it again.
 */
class Thumbs(context: Context, private val api: Api) {
  private val dir = File(context.filesDir, "thumbs").apply { mkdirs() }
  private val locks = ConcurrentHashMap<String, Mutex>()

  private fun file(id: String) = File(dir, "$id.jpg")

  /** The kept thumbnail, if there is one. Only a file check, so it's fine to call while drawing. */
  fun local(id: String): File? = file(id).takeIf { it.length() > 0 }

  /** Keeps a copy of a thumbnail the phone made itself. */
  suspend fun keep(id: String, source: File) = withContext(Dispatchers.IO) {
    write(id) { out -> source.inputStream().use { it.copyTo(out) } }
  }

  /** Downloads the thumbnail once and keeps it. Null if the item has none or it can't be reached now. */
  suspend fun fetch(item: Item): File? {
    local(item.id)?.let { return it }
    val url = api.thumb(item) ?: return null
    return locks.getOrPut(item.id) { Mutex() }.withLock {
      local(item.id) ?: withContext(Dispatchers.IO) {
        runCatching {
          api.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return@runCatching null
            write(item.id) { out -> r.body.byteStream().use { it.copyTo(out) } }
          }
        }.getOrNull()
      }
    }
  }

  fun delete(id: String) { file(id).delete() }
  fun clear() { dir.listFiles()?.forEach { it.delete() } }

  /** Written beside the final name, then renamed, so a half-written thumbnail is never shown. */
  private fun write(id: String, fill: (java.io.OutputStream) -> Unit): File {
    val part = File(dir, "$id.part")
    part.outputStream().use(fill)
    val done = file(id)
    if (!part.renameTo(done)) { part.delete(); error("Couldn't store the thumbnail") }
    return done
  }
}
