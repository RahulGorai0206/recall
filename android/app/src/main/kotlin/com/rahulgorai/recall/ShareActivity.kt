package com.rahulgorai.recall

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.rahulgorai.recall.data.findLink
import com.rahulgorai.recall.data.sourceOf
import com.rahulgorai.recall.ui.RecallTheme
import com.rahulgorai.recall.ui.sourceName
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Saves the shared link, shows a small confirmation, then gets out of the way. */
class ShareActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val signedIn = recall.auth.signedIn.value
    val files = sharedFiles(intent)
    val link = if (files.isEmpty() && intent?.action == Intent.ACTION_SEND) findLink(intent.getStringExtra(Intent.EXTRA_TEXT)) else null
    if (link != null && signedIn && savedInstanceState == null) recall.scope.launch { recall.save(link) }
    // Shared photos and videos are copied in before this screen closes; the card says so meanwhile.
    var message by mutableStateOf(
      when {
        !signedIn -> Triple("Sign in first", "Open Recall and sign in, then share again", false)
        files.isNotEmpty() -> null
        link == null -> Triple("Nothing to save", "Recall saves links, photos and videos", false)
        else -> Triple("Saved to Recall", "Reading this ${sourceName(sourceOf(link))} link in the background", true)
      }
    )
    if (files.isNotEmpty() && signedIn) lifecycleScope.launch {
      val got = recall.receive(files, intent.type)
      val photos = got.saved.count { it.mime!!.startsWith("image/") }
      val videos = got.saved.size - photos
      val what = listOfNotNull(
        photos.takeIf { it > 0 }?.let { if (it == 1) "this photo" else "$it photos" },
        videos.takeIf { it > 0 }?.let { if (it == 1) "this video" else "$it videos" },
      ).joinToString(" and ")
      val skipped = listOfNotNull(
        got.tooLarge.takeIf { it > 0 }?.let { "$it over 200 MB" },
        got.unsupported.takeIf { it > 0 }?.let { "$it not a photo or video" },
        got.unreadable.takeIf { it > 0 }?.let { "$it couldn't be opened" },
      ).joinToString(", ")
      message = when {
        got.saved.isEmpty() -> Triple("Nothing to save", skipped.ifEmpty { "Recall saves photos and videos" }, false)
        else -> Triple("Saved to Recall", "Reading $what in the background" + if (skipped.isNotEmpty()) " (skipped $skipped)" else "", true)
      }
    }
    setContent { RecallTheme { Card(message) { finish(); overridePendingTransition(0, 0) } } }
  }

  @Suppress("DEPRECATION")
  private fun sharedFiles(intent: Intent?): List<android.net.Uri> = when (intent?.action) {
    Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
    Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM).orEmpty()
    else -> emptyList()
  }
}

@Composable
private fun Card(message: Triple<String, String, Boolean>?, onDone: () -> Unit) {
  val (title, text, good) = message ?: Triple("Saving…", "Copying into Recall", true)
  val rise = remember { Animatable(1f) }
  val tick = remember { Animatable(0f) }
  val haptics = LocalHapticFeedback.current
  LaunchedEffect(Unit) { rise.animateTo(0f, spring(0.68f, 360f)) }
  // The tick and the goodbye wait until the shared files are copied in (message is null until then).
  LaunchedEffect(message) {
    if (message == null) return@LaunchedEffect
    delay(160)
    if (good) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    tick.animateTo(1f, tween(320))
    delay(if (good) 900 else 2200)
    rise.animateTo(1f, tween(200))
    onDone()
  }
  Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClick = onDone), Alignment.BottomCenter) {
    Surface(
      Modifier.navigationBarsPadding().padding(16.dp).widthIn(max = 480.dp)
        .graphicsLayer { translationY = rise.value * (size.height + 80.dp.toPx()); alpha = 1f - rise.value * 0.4f },
      shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 16.dp,
    ) {
      Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
        val fill = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest
        val ink = if (good) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        Canvas(Modifier.size(44.dp)) {
          drawCircle(fill)
          val t = tick.value
          val w = Stroke(3.dp.toPx(), cap = StrokeCap.Round).width
          if (good) { // the tick draws itself: short stroke, then long stroke
            val a = Offset(size.width * .30f, size.height * .52f)
            val b = Offset(size.width * .44f, size.height * .66f)
            val c = Offset(size.width * .71f, size.height * .37f)
            val p = (t / .35f).coerceAtMost(1f)
            if (p > 0f) drawLine(ink, a, a + (b - a) * p, w, StrokeCap.Round)
            val q = ((t - .35f) / .65f).coerceIn(0f, 1f)
            if (q > 0f) drawLine(ink, b, b + (c - b) * q, w, StrokeCap.Round)
          } else {
            drawLine(ink, Offset(center.x, size.height * .28f), Offset(center.x, size.height * .56f), w, StrokeCap.Round)
            drawCircle(ink, w * .62f, Offset(center.x, size.height * .72f))
          }
        }
        Column(Modifier.padding(start = 16.dp)) {
          Text(title, style = MaterialTheme.typography.titleMedium)
          Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}
