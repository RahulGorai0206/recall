package com.rahulgorai.recall.data

import com.rahulgorai.recall.BuildConfig
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source

@Serializable
data class NewItem(
  val url: String, val mode: String, val content_type: String? = null, val has_thumb: Boolean = false,
  val title: String = "", val caption: String = "", val author: String = "", val duration: Int = 0,
  /** Names a photo or video shared straight from the phone, which has no link. */
  val file_sha256: String? = null,
)
@Serializable data class UploadLink(val url: String, val headers: Map<String, String>)
@Serializable data class Added(val item: Item, val duplicate: Boolean = false, val upload: UploadLink? = null, val thumb_upload: UploadLink? = null)
@Serializable data class ItemBox(val item: Item)
@Serializable data class ItemList(val items: List<Item>)
@Serializable data class Segment(val start: Int, val text: String)
@Serializable data class Scene(val start: Int, val end: Int = start, val description: String)
@Serializable data class Detail(
  val item: Item, val segments: List<Segment> = emptyList(), val on_screen_text: List<String> = emptyList(),
  val description: String = "", val scenes: List<Scene> = emptyList(), val has_speech: Boolean = true,
  val caption: String = "", val media_url: String? = null, val photo_urls: List<String> = emptyList(),
  val subject: String = "", val collections: List<String> = emptyList(),
  val relation: String = "", val related: List<Item> = emptyList(),
)
@Serializable data class Turn(val role: String, val text: String)
@Serializable data class Question(val question: String, val history: List<Turn>, val web: Boolean = false)
@Serializable data class Source(val item: Item, val start: Int = 0)
@Serializable data class WebSource(val title: String = "", val url: String)
/** A live Google Search answer. Shown as given, with Google's suggestions, and never stored. */
@Serializable data class WebAnswer(
  val text: String = "", val suggestions_html: String = "", val sources: List<WebSource> = emptyList(),
  val unavailable: String? = null,
)
@Serializable data class Reply(
  val found: Boolean, val answer: String, val sources: List<Source> = emptyList(), val web: WebAnswer? = null,
  /** The answer with "⟦1,2⟧" where it cites sources 1 and 2, so they can be shown as links. */
  val answer_marked: String? = null,
)
@Serializable data class ReadAll(val count: Int = 0)

class ApiException(val code: Int, message: String) : IOException(message) {
  /** Worth trying again later, as opposed to a request the server will always refuse. */
  val temporary get() = code >= 500 || code == 408 || code == 429
}

class Api(private val auth: Auth) {
  /** Called when our server says this account isn't allowed. */
  var onForbidden: (() -> Unit)? = null

  private val base = BuildConfig.API_URL.trimEnd('/')
  private val baseUrl = base.toHttpUrlOrNull()
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  private val jsonType = "application/json".toMediaType()

  val client: OkHttpClient = OkHttpClient.Builder()
    .addInterceptor { chain ->
      val req = chain.request()
      // The sign-in token goes to our own server only: never to storage links or thumbnails elsewhere.
      val ours = baseUrl != null && req.url.host == baseUrl.host && req.url.port == baseUrl.port &&
        req.url.scheme == baseUrl.scheme
      val token = if (ours) runBlocking { runCatching { auth.token() }.getOrNull() } else null
      chain.proceed(if (token == null) req else req.newBuilder().header("Authorization", "Bearer $token").build())
    }
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .build()

  private suspend inline fun <reified T> call(path: String, method: String = "GET", body: String? = null): T =
    withContext(Dispatchers.IO) { json.decodeFromString<T>(raw(path, method, body).ifEmpty { "{}" }) }

  private fun raw(path: String, method: String, body: String?): String {
    if (baseUrl == null) throw ApiException(0, "This build has no server address")
    val payload = if (method == "POST" || method == "PUT") (body ?: "{}").toRequestBody(jsonType) else null
    client.newCall(Request.Builder().url(base + path).method(method, payload).build()).execute().use { r ->
      val text = r.body.string()
      if (!r.isSuccessful) {
        val detail = runCatching { json.parseToJsonElement(text).jsonObject["detail"]?.jsonPrimitive?.content }.getOrNull()
        if (r.code == 403) onForbidden?.invoke()
        throw ApiException(r.code, detail ?: "The server had a problem (${r.code})")
      }
      return text
    }
  }

  suspend fun add(item: NewItem): Added = call("/v1/items", "POST", json.encodeToString(item))
  suspend fun uploaded(id: String): ItemBox = call("/v1/items/$id/uploaded", "POST")
  suspend fun items(): ItemList = call("/v1/items?limit=100")
  /** Succeeds only if the server accepts this account. */
  suspend fun checkAccess() { call<ItemList>("/v1/items?limit=1") }
  suspend fun detail(id: String): Detail = call("/v1/items/$id")
  suspend fun reread(id: String): ItemBox = call("/v1/items/$id/reread", "POST")
  suspend fun delete(id: String) { withContext(Dispatchers.IO) { raw("/v1/items/$id", "DELETE", null) } }
  suspend fun ask(question: String, history: List<Turn>, web: Boolean): Reply =
    call("/v1/chat", "POST", json.encodeToString(Question(question, history, web)))
  suspend fun rereadAll(): ReadAll = call("/v1/items/reread-all", "POST")

  fun thumb(item: Item): String? = item.thumb_url ?: if (item.has_thumb) "$base/v1/items/${item.id}/thumb" else null

  /** Sends the file straight to private storage using a short-lived link. */
  suspend fun upload(link: UploadLink, file: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
    val type = link.headers["Content-Type"]?.toMediaType()
    val body = object : RequestBody() {
      override fun contentType(): MediaType? = type
      override fun contentLength() = file.length()
      override fun writeTo(sink: BufferedSink) {
        val total = file.length().coerceAtLeast(1)
        var sent = 0L
        file.source().use { src ->
          while (true) {
            val n = src.read(sink.buffer, 64 * 1024L)
            if (n == -1L) break
            sink.emitCompleteSegments()
            sent += n
            onProgress(sent.toFloat() / total)
          }
        }
      }
    }
    val req = Request.Builder().url(link.url).put(body)
    link.headers.filterKeys { it != "Content-Type" }.forEach { (k, v) -> req.header(k, v) }
    client.newCall(req.build()).execute().use {
      if (!it.isSuccessful) throw ApiException(it.code, "Upload failed (${it.code})")
    }
  }
}
