package com.rahulgorai.recall.data

import java.net.URI

private val LINK = Regex("""https?://[^\s<>"]+""")

/** Apps share text like "Check this reel https://...". Take the link out of it. */
fun findLink(text: String?): String? =
  text?.let { LINK.find(it)?.value?.trimEnd('.', ',', ')', ']', '!', '?', '\'') }

fun sourceOf(url: String): String {
  if (url.startsWith("file:")) return "device"
  val host = runCatching { URI(url).host }.getOrNull()?.lowercase() ?: return "web"
  fun on(vararg d: String) = d.any { host == it || host.endsWith(".$it") }
  return when {
    on("instagram.com") -> "instagram"
    on("youtube.com", "youtu.be") -> "youtube"
    on("facebook.com", "fb.watch") -> "facebook"
    else -> "web"
  }
}
