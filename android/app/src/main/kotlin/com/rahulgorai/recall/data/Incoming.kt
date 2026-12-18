package com.rahulgorai.recall.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What came of a share: what will be saved, and what couldn't be. */
class Received(val saved: List<Share>, val unsupported: Int, val tooLarge: Int, val unreadable: Int)

/**
 * Copies shared photos and videos into the app's own storage. Android lends an app a shared file only
 * briefly, so this runs before the share screen closes. The copy's fingerprint (SHA-256) names it, so the
 * same file shared twice is saved once.
 */
class Incoming(private val context: Context) {
  private val dir = File(context.filesDir, "incoming").apply { mkdirs() }

  suspend fun receive(uris: List<Uri>, typeHint: String?): Received = withContext(Dispatchers.IO) {
    val saved = mutableListOf<Share>()
    var unsupported = 0
    var tooLarge = 0
    var unreadable = 0
    for (uri in uris.distinct().take(MAX_FILES)) {
      val mime = typeOf(uri, typeHint)
      if (mime == null) { unsupported++; continue }
      val copied = try {
        copy(uri, mime)
      } catch (e: Exception) {
        android.util.Log.w("Incoming", "Couldn't read a shared file", e)
        unreadable++
        continue
      }
      if (copied == null) tooLarge++
      else saved += Share(url = "file:${copied.second}", file = copied.first.path, mime = mime, name = nameOf(uri))
    }
    Received(saved, unsupported, tooLarge, unreadable)
  }

  /** A type the server takes, or null. Some apps send no type, or "image/jpg". */
  private fun typeOf(uri: Uri, hint: String?): String? {
    val raw = context.contentResolver.getType(uri)
      ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(uri.toString()))
      ?: hint?.takeIf { !it.endsWith("/*") }
    return when (val m = raw?.lowercase()) {
      "image/jpg" -> "image/jpeg"
      in TYPES -> m
      else -> null
    }
  }

  private fun nameOf(uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
      if (it.moveToFirst()) it.getString(0) else null
    }
  }.getOrNull()

  /** Streams the file in while fingerprinting it. Over the size limit, nothing is kept. */
  private fun copy(uri: Uri, mime: String): Pair<File, String>? {
    val part = File(dir, "${UUID.randomUUID()}.part")
    val digest = MessageDigest.getInstance("SHA-256")
    var total = 0L
    try {
      context.contentResolver.openInputStream(uri)!!.use { input ->
        part.outputStream().use { out ->
          val buf = ByteArray(256 * 1024)
          while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_BYTES) return null
            digest.update(buf, 0, n)
            out.write(buf, 0, n)
          }
        }
      }
      val sha = digest.digest().joinToString("") { "%02x".format(it) }
      val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
      val done = File(dir, "$sha.$ext")
      if (done.exists()) part.delete() else check(part.renameTo(done))
      return done to sha
    } finally {
      part.delete()
    }
  }

  companion object {
    const val MAX_FILES = 10
    const val MAX_BYTES = 200L * 1024 * 1024 // the server's upload limit
    val TYPES = setOf(
      "image/jpeg", "image/png", "image/webp", "image/heic", "image/heif",
      "video/mp4", "video/webm", "video/quicktime", "video/x-matroska", "video/3gpp",
    )
  }
}
