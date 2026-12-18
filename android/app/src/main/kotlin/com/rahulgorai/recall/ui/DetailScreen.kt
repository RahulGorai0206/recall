@file:OptIn(ExperimentalLayoutApi::class)

package com.rahulgorai.recall.ui

import android.content.ClipData
import android.content.Intent
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.rahulgorai.recall.data.Detail
import com.rahulgorai.recall.data.Item
import com.rahulgorai.recall.recall
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(first: Item, sharedKey: String?, start: Int, vm: RecallViewModel, onBack: () -> Unit, onOpen: (Item) -> Unit) {
  val context = LocalContext.current
  val core = context.recall
  val scope = rememberCoroutineScope()
  val clipboard = LocalClipboard.current
  val cached by remember(first.id) { core.dao.item(first.id) }.collectAsStateWithLifecycle(first)
  val item = cached ?: first
  var detail by remember { mutableStateOf<Detail?>(null) }
  var problem by remember { mutableStateOf<String?>(null) }
  var confirm by remember { mutableStateOf(false) }
  var now by remember { mutableIntStateOf(-1) }

  // The saved copy shows at once; a fresh one replaces it when it arrives.
  var linksFresh by remember { mutableStateOf(false) }
  // Loading signs wait a moment: a saved copy usually arrives first, and a flash of "loading" looks broken.
  var slow by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) { delay(300); slow = true }
  LaunchedEffect(first.id) {
    core.savedDetail(first.id)?.let { (saved, fresh) -> if (detail == null) { detail = saved; linksFresh = fresh } }
  }
  LaunchedEffect(first.id, item.status) {
    try {
      detail = core.fetchDetail(first.id)
      linksFresh = true
      problem = null
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (detail == null) problem = e.message // with a saved copy on screen, just keep showing it
    }
  }

  // Nothing is streamed until you press Play.
  val playable = item.isVideo && !item.failed
  var playing by remember { mutableStateOf(false) }
  var from by remember { mutableIntStateOf(start) }
  fun play(at: Int = from) { from = at; playing = true }
  // An old copy's video link may have expired, so Play waits for the fresh one (with the spinner showing).
  val url = detail?.media_url?.takeIf { playing && playable && linksFresh }
  // Keyed on having a link, not the link itself: a refreshed link must not restart playback.
  val player = remember(url != null) {
    url?.let {
      ExoPlayer.Builder(context).build().apply {
        setMediaItem(MediaItem.fromUri(it), from * 1000L)
        prepare()
        playWhenReady = true
      }
    }
  }
  DisposableEffect(player) { onDispose { player?.release() } }
  LifecycleStartEffect(player) { onStopOrDispose { player?.pause() } }
  LaunchedEffect(player) {
    while (player != null) {
      now = if (player.isPlaying || player.currentPosition > 0) (player.currentPosition / 1000).toInt() else -1
      delay(250)
    }
  }

  val heroHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
    LocalWindowInfo.current.containerSize.height.toDp() * if (item.source == "youtube") 0.34f else 0.56f
  }
  // Everything under the picture fades in together, just after the picture starts to move. Nothing slides.
  val reveal = remember { Animatable(0f) }
  LaunchedEffect(Unit) { reveal.animateTo(1f, tween(240, 90)) }
  // While the server reads the item, the text it will replace breathes gently. Read while drawing, so the
  // pulse never rebuilds the page and scrolling stays smooth.
  val working = item.rereading || (!item.ready && !item.failed)
  val weight = animateFloatAsState(if (working) 1f else 0f, tween(500), label = "working")
  // Runs only while reading (and while fading back), so an idle page draws nothing extra.
  val pulse: androidx.compose.runtime.State<Float> =
    if (working || weight.value > 0f) rememberInfiniteTransition(label = "pulse")
      .animateFloat(0.4f, 0.75f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    else remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
  val fade: () -> Float = { reveal.value * (1f - weight.value * (1f - pulse.value)) }
  val segments = detail?.segments.orEmpty()
  val scenes = detail?.scenes.orEmpty()
  val active = if (now < 0) -1 else segments.indexOfLast { it.start <= now }

  Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    LazyColumn(
      Modifier.fillMaxSize(),
      contentPadding = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 32.dp),
    ) {
      item(key = "hero") {
        // The outer box holds the final space, so the text below never moves while the picture animates
        // inside it. Without it, the layout grows with the animation and pushes everything down.
        Box(Modifier.fillMaxWidth().height(heroHeight)) {
        Box(
          Modifier.fillMaxSize().then(if (sharedKey != null) Modifier.sharedMedia(sharedKey) else Modifier)
            .clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)).background(Color.Black)
        ) {
          Artwork(item, Modifier.fillMaxSize())
          if (player != null) Video(player)
          if (playable && player == null) {
            if (playing) Loading(Modifier.align(Alignment.Center)) // waiting for the link
            else PlayButton("Play", Modifier.align(Alignment.Center)) { play() }
          }
          if (item.source == "youtube" && item.ready) {
            PlayButton("Play on YouTube", Modifier.align(Alignment.Center)) {
              context.startActivity(Intent(Intent.ACTION_VIEW, (item.url + if (start > 0) "&t=$start" else "").toUri()))
            }
          }
          if (working && player == null) Shimmer(Modifier.fillMaxSize())
          val loadingDetails = slow && detail == null && problem == null && !item.failed
          Pill(loadingDetails && !working, "Loading details", Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp))
          ReadingBadge(working, item.ready, // An item that already has a summary is being read again, whatever step the server is on.
            if (item.rereading || item.summary.isNotEmpty()) "Reading again" else "Getting it ready", Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp))
        }
        }
      }
      item(key = "about") {
          Column(Modifier.graphicsLayer { alpha = reveal.value }.padding(horizontal = 20.dp).padding(top = 22.dp)) {
            Text(
              listOfNotNull(sourceName(item.source), item.author.ifEmpty { null }).joinToString("  ·  "),
              style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary,
            )
            Spacer(Modifier.height(6.dp))
            Text(item.title.ifEmpty { if (item.failed) "Not saved yet" else "Reading…" }, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(12.dp))
            if (item.failed) {
              Text(item.error ?: "Couldn't save this", color = MaterialTheme.colorScheme.error)
              Button({ vm.save(item.url); onBack() }, Modifier.padding(top = 12.dp)) { Text("Try again") }
            } else {
              Text(item.summary, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
              if (item.ready && item.error != null) Note(item.error, error = true)
              else if (item.ready && detail != null && detail?.description.isNullOrEmpty())
                Note("Saved before detailed descriptions existed. Tap Read again to add one.")
            }
            // The collections it was grouped into, with similar saves.
            detail?.collections?.takeIf { it.isNotEmpty() }?.let { names ->
              FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                names.forEach {
                  Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape).padding(horizontal = 12.dp, vertical = 7.dp))
                }
              }
            }
            FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
              item.topics.forEach {
                Text(
                  it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.background(MaterialTheme.colorScheme.secondaryContainer, CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
                )
              }
            }
            FlowRow(Modifier.padding(top = 20.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) {
              if (item.url.isNotEmpty()) Action(Icons.Open, "Original") { context.startActivity(Intent(Intent.ACTION_VIEW, item.url.toUri())) }
              item.media_uri?.let { uri ->
                var copied by remember { mutableStateOf(false) }
                LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
                Action(if (copied) Icons.Check else Icons.Copy, if (copied) "Copied" else "Storage link") {
                  copied = true
                  scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Storage link", uri))) }
                }
              }
              // Responds on the tap itself: the screen changes first, and the server catches up.
              if (item.ready || item.rereading) Action(
                Icons.Retry, if (item.rereading) "Reading again" else "Read again", busy = item.rereading, enabled = item.ready,
              ) {
                problem = null
                core.reread(item) { problem = "Couldn't start reading it again: $it" }
              }
            }
            problem?.let { Text(it, Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.error) }
          }
      }
      item(key = "details") {
          // While the details are on their way (a sleeping server can take a few seconds), show their shape.
          androidx.compose.animation.AnimatedVisibility(
            slow && detail == null && problem == null && !item.failed,
            enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut(tween(150)),
          ) { DetailsLoading() }
          Column(Modifier.graphicsLayer { alpha = fade() }.padding(horizontal = 20.dp)) {
            detail?.related?.takeIf { it.isNotEmpty() }?.let { others ->
              Heading("Related saves")
              detail?.relation?.takeIf { it.isNotEmpty() }?.let {
                Text(it, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(others, key = { it.id }) { other -> RelatedCard(other) { onOpen(other) } }
              }
            }
            detail?.description?.takeIf { it.isNotEmpty() }?.let {
              Heading("Description")
              Text(it, style = MaterialTheme.typography.bodyLarge)
            }
            detail?.photo_urls?.takeIf { linksFresh && it.isNotEmpty() }?.let { photos ->
              LazyRow(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(photos) { AsyncImage(it, null, Modifier.size(150.dp, 190.dp).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.Crop) }
              }
            }
            detail?.on_screen_text?.takeIf { it.isNotEmpty() }?.let {
              Heading("On screen")
              Text(it.joinToString("\n"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            }
            if (scenes.isNotEmpty()) Heading("What's shown")
          }
      }
      itemsIndexed(scenes, key = { i, _ -> "v$i" }, contentType = { _, _ -> "line" }) { i, s ->
        // Photos number their scenes instead of timing them.
        val label = if (item.isVideo) clock(s.start) else "${s.start + 1}"
        TimedLine(label, s.description, now in s.start..s.end, playable, fade) {
          if (player == null) play(s.start) else { player.seekTo(s.start * 1000L); player.play() }
        }
      }
      item(key = "transcript") {
        Column(Modifier.graphicsLayer { alpha = fade() }.padding(horizontal = 20.dp)) {
          if (segments.isNotEmpty()) Heading("Transcript")
          else if (detail?.has_speech == false) {
            Heading("Transcript")
            Text("No one speaks in this video. Everything it shows is described above.",
              color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
          }
        }
      }
      itemsIndexed(segments, key = { i, _ -> "s$i" }, contentType = { _, _ -> "line" }) { i, s ->
        // Tapping a line plays from there, starting the video if it isn't loaded yet.
        TimedLine(clock(s.start), s.text, i == active, playable, fade) {
          if (player == null) play(s.start) else { player.seekTo(s.start * 1000L); player.play() }
        }
      }
    }
    // Drawn above the expanding picture, so the buttons are there from the first frame.
    Row(Modifier.aboveSharedMedia().statusBarsPadding().padding(8.dp)) {
      val colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.5f), contentColor = Color.White)
      IconButton(onBack, colors = colors) { Icon(Icons.Back, "Back") }
      Spacer(Modifier.weight(1f))
      IconButton({ confirm = true }, colors = colors) { Icon(Icons.Delete, "Delete") }
    }
  }

  if (confirm) AlertDialog(
    onDismissRequest = { confirm = false },
    title = { Text("Delete this item?") },
    text = { Text("This removes the video, its transcript and its search data. It can't be undone.") },
    confirmButton = {
      TextButton({
        confirm = false
        // Leave and remove the card at once; the server is told in the background.
        val gone = item
        val app = context.applicationContext
        onBack()
        core.delete(gone) { why ->
          android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(app, "Couldn't delete \"${gone.title}\": $why", Toast.LENGTH_LONG).show()
          }
        }
      }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    },
    dismissButton = { TextButton({ confirm = false }) { Text("Keep") } },
  )
}

@Composable
private fun TimedLine(time: String, text: String, active: Boolean, enabled: Boolean, fade: () -> Float, onClick: () -> Unit) {
  val glow = animateFloatAsState(if (active) 1f else 0f, label = "line")
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(14.dp))
      .clickable(enabled = enabled, onClick = onClick)
      .graphicsLayer { alpha = fade() * (0.72f + 0.28f * glow.value) }
      .padding(horizontal = 12.dp, vertical = 9.dp)
  ) {
    Text(time, Modifier.width(52.dp), style = MaterialTheme.typography.labelLarge,
      color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    Text(text, style = MaterialTheme.typography.bodyLarge)
  }
}

/**
 * Sits on the picture while the server reads the item: a spinner, what's happening and how long it's taken,
 * so a long read never looks stuck. When it finishes, it turns into a tick and "Updated" for a moment.
 */
@Composable
private fun ReadingBadge(working: Boolean, ready: Boolean, label: String, modifier: Modifier) {
  val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
  var done by remember { mutableStateOf(false) }
  var wasWorking by remember { mutableStateOf(working) }
  LaunchedEffect(working) {
    if (wasWorking && !working && ready) {
      done = true
      haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
      delay(2200)
      done = false
    }
    wasWorking = working
  }
  var seconds by remember { mutableIntStateOf(0) }
  LaunchedEffect(working) {
    seconds = 0
    while (working) { delay(1000); seconds++ }
  }
  androidx.compose.animation.AnimatedVisibility(
    working || done, modifier,
    enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.85f),
    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.85f),
  ) {
    Row(
      Modifier.background(Color.Black.copy(alpha = 0.62f), CircleShape).padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      androidx.compose.animation.AnimatedContent(done, label = "badge") { finished ->
        if (finished) Icon(Icons.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        else CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, trackColor = Color.White.copy(alpha = 0.25f), strokeWidth = 2.dp)
      }
      Spacer(Modifier.width(10.dp))
      androidx.compose.animation.AnimatedContent(if (done) "Updated" else label, label = "badge text") {
        Text(it, color = Color.White, style = MaterialTheme.typography.labelLarge)
      }
      if (!done && seconds > 0) Text(
        "  ·  ${clock(seconds)}", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge,
      )
    }
  }
}

/** A button that reacts on touch: it sinks, buzzes, and can show a spinner while work goes on. */
@Composable
private fun Action(
  icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, busy: Boolean = false, enabled: Boolean = true,
  onClick: () -> Unit,
) {
  val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
  val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
  FilledTonalButton(
    { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ContextClick); onClick() },
    Modifier.pressScale(touch, 0.94f), enabled = enabled || busy, interactionSource = touch,
  ) {
    androidx.compose.animation.AnimatedContent(busy to icon, label = "icon") { (spinning, glyph) ->
      if (spinning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
      else Icon(glyph, null, Modifier.size(18.dp))
    }
    Spacer(Modifier.width(8.dp))
    androidx.compose.animation.AnimatedContent(label, label = "label") { Text(it) }
  }
}

/** A small spinner and label on the picture, in the same style as the reading badge. */
@Composable
private fun Pill(visible: Boolean, label: String, modifier: Modifier) =
  androidx.compose.animation.AnimatedVisibility(
    visible, modifier,
    enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.85f),
    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.85f),
  ) {
    Row(
      Modifier.background(Color.Black.copy(alpha = 0.62f), CircleShape).padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, trackColor = Color.White.copy(alpha = 0.25f), strokeWidth = 2.dp)
      Spacer(Modifier.width(10.dp))
      Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
  }

/** Grey lines shaped like the description and scenes, with a light sweep across them. */
@Composable
private fun DetailsLoading() {
  val bar = MaterialTheme.colorScheme.surfaceContainerHighest
  Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 28.dp)) {
    Box {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        @Composable fun line(width: Float, height: Int = 14) =
          Box(Modifier.fillMaxWidth(width).height(height.dp).clip(RoundedCornerShape(7.dp)).background(bar))
        line(0.42f, 20)
        listOf(1f, 0.96f, 1f, 0.7f).forEach { line(it) }
        Spacer(Modifier.height(14.dp))
        line(0.36f, 20)
        listOf(0.92f, 0.8f, 0.88f).forEach { line(it) }
      }
      Shimmer(Modifier.matchParentSize().clip(RoundedCornerShape(7.dp)))
    }
  }
}

@Composable
private fun RelatedCard(item: Item, onClick: () -> Unit) {
  val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
  Row(
    Modifier.pressScale(touch).width(250.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer)
      .clickable(touch, null, onClick = onClick).padding(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(52.dp, 64.dp).clip(RoundedCornerShape(12.dp))) { Artwork(item, Modifier.fillMaxSize()) }
    Column(Modifier.padding(horizontal = 12.dp)) {
      Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
      Text(sourceName(item.source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun Note(text: String, error: Boolean = false) = Text(
  text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium,
  color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
)

@Composable
private fun Heading(text: String) =
  Text(text, Modifier.padding(top = 28.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)

@Composable
private fun PlayButton(label: String, modifier: Modifier, onClick: () -> Unit) {
  val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
  IconButton(
    onClick, modifier.pressScale(touch, 0.9f).size(72.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
    interactionSource = touch,
  ) { Icon(Icons.Play, label, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(32.dp)) }
}

@Composable
private fun Loading(modifier: Modifier) = CircularProgressIndicator(
  modifier.size(48.dp), color = Color.White, trackColor = Color.White.copy(alpha = 0.25f), strokeWidth = 4.dp,
)

@OptIn(UnstableApi::class)
@Composable
private fun Video(player: ExoPlayer) {
  // The picture stays up until the first frame is ready, so there's no black flash.
  var ready by remember(player) { mutableStateOf(false) }
  DisposableEffect(player) {
    val l = object : Player.Listener { override fun onRenderedFirstFrame() { ready = true } }
    player.addListener(l)
    onDispose { player.removeListener(l) }
  }
  val alpha = animateFloatAsState(if (ready) 1f else 0f, label = "video")
  if (!ready) Box(Modifier.fillMaxSize(), Alignment.Center) { Loading(Modifier) }
  AndroidView(
    factory = {
      // A TextureView moves and clips with the animation; the default surface would not.
      (android.view.LayoutInflater.from(it).inflate(com.rahulgorai.recall.R.layout.player, null) as PlayerView).apply {
        setShowNextButton(false); setShowPreviousButton(false)
        hideController()
      }
    },
    update = { it.player = player }, onRelease = { it.player = null },
    modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value },
  )
}
