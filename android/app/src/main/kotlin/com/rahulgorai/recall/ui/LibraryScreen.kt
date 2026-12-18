@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)

package com.rahulgorai.recall.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.rahulgorai.recall.data.Item
import com.rahulgorai.recall.data.Share
import com.rahulgorai.recall.data.Stage
import com.rahulgorai.recall.data.sourceOf
import com.rahulgorai.recall.recall

@Composable
fun LibraryScreen(vm: RecallViewModel, onOpen: (Item) -> Unit, onAdd: () -> Unit) {
  val lib by vm.library.collectAsStateWithLifecycle()
  val bars = WindowInsets.systemBars.asPaddingValues()
  PullToRefreshBox(vm.refreshing, vm::refresh, Modifier.fillMaxSize()) {
    LazyVerticalStaggeredGrid(
      columns = StaggeredGridCells.Adaptive(164.dp),
      state = rememberLazyStaggeredGridState(),
      contentPadding = PaddingValues(
        start = 16.dp, end = 16.dp, top = bars.calculateTopPadding() + 12.dp, bottom = bars.calculateBottomPadding() + 112.dp
      ),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalItemSpacing = 12.dp,
      modifier = Modifier.fillMaxSize(),
    ) {
      item(key = "header", contentType = "header", span = StaggeredGridItemSpan.FullLine) {
        Column {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Library", style = MaterialTheme.typography.displaySmall, modifier = Modifier.weight(1f))
            IconButton(onAdd) { Icon(Icons.Plus, "Add a link") }
          }
          AnimatedVisibility(vm.offline != null) {
            Text(
              "Showing saved copies. ${vm.offline.orEmpty()}", style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
            )
          }
          if (lib.sources.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
              lib.sources.forEach { s ->
                FilterChip(lib.filter == s, { vm.setFilter(s) }, { Text(sourceName(s)) }, shape = CircleShape)
              }
            }
          }
        }
      }
      items(lib.shares, key = { "share:${it.url}" }, contentType = { "share" }, span = { StaggeredGridItemSpan.FullLine }) {
        ShareRow(it, { vm.save(it.url) }, { vm.dismiss(it) }, Modifier.animateItem())
      }
      items(lib.items, key = { it.id }, contentType = { "item" }) {
        ItemCard(it, "lib-${it.id}", { onOpen(it) }, Modifier.animateItem(placementSpec = spring(0.8f, 380f)))
      }
      if (lib.loaded && lib.items.isEmpty() && lib.shares.isEmpty()) {
        item(key = "empty", span = StaggeredGridItemSpan.FullLine) { Empty() }
      }
    }
  }
}

@Composable
private fun Empty() {
  Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Text("Save your first reel", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Spacer(Modifier.height(8.dp))
    Text(
      "In Instagram, YouTube or Facebook, tap Share and choose “Save to Recall”. Or paste a link with the + above.",
      color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
    )
  }
}

@Composable
fun ItemCard(item: Item, sharedKey: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val touch = remember { MutableInteractionSource() }
  Box(
    modifier
      .pressScale(touch)
      .fillMaxWidth()
      .aspectRatio(if (item.source == "youtube") 1.15f else 0.68f)
      .sharedMedia(sharedKey)
      .clip(RoundedCornerShape(24.dp))
      .clickable(touch, null, onClick = onClick)
  ) {
    Artwork(item, Modifier.fillMaxSize())
    // Keeps the white text readable on any picture.
    Box(Modifier.fillMaxSize().drawWithCache {
      val shade = Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.82f))
      onDrawBehind { drawRect(shade) }
    })
    if (!item.ready && !item.failed) Shimmer(Modifier.fillMaxSize())
    Text(
      sourceName(item.source), color = Color.White, style = MaterialTheme.typography.labelSmall,
      modifier = Modifier.padding(10.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
    )
    Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
      Text(
        when {
          item.failed -> item.error ?: "Couldn't save this"
          !item.ready && item.title.isEmpty() -> "Reading…"
          item.rereading -> item.title
          else -> item.title
        },
        color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
      )
      val meta = when {
        item.failed -> "Tap for options"
        !item.ready -> "Getting it ready to search"
        else -> listOfNotNull(item.author.ifEmpty { null }, item.duration.takeIf { it > 0 }?.let(::clock)).joinToString("  ·  ")
      }
      if (meta.isNotEmpty()) {
        Text(meta, color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
  }
}

@Composable
fun Artwork(item: Item, modifier: Modifier = Modifier) {
  val base = sourceColor(item.source)
  val context = LocalContext.current
  val thumbs = context.recall.thumbs
  // The copy kept on the phone; fetched once if it isn't there yet (it never is fetched again).
  val hasOne = item.has_thumb || item.thumb_url != null
  var file by remember(item.id, hasOne) { mutableStateOf(thumbs.local(item.id)) }
  LaunchedEffect(item.id, hasOne) { if (file == null && hasOne) file = thumbs.fetch(item) }
  // One full-size copy in memory, shared by the card and the enlarged picture, so opening never reloads it.
  val request = remember(file) {
    file?.let { coil3.request.ImageRequest.Builder(context).data(it).size(coil3.size.Size.ORIGINAL).build() }
  }
  Box(modifier.background(Brush.linearGradient(listOf(lerp(base, Color.White, 0.12f), lerp(base, Color.Black, 0.55f))))) {
    if (request != null) AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
  }
}

@Composable
internal fun Shimmer(modifier: Modifier) {
  val x = rememberInfiniteTransition(label = "shimmer")
    .animateFloat(-1f, 2f, infiniteRepeatable(tween(1500), RepeatMode.Restart), label = "x")
  Box(modifier.drawBehind {
    // Read while drawing, so the animation never causes recomposition.
    val at = x.value * size.width
    drawRect(Brush.linearGradient(
      listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent),
      start = androidx.compose.ui.geometry.Offset(at, 0f), end = androidx.compose.ui.geometry.Offset(at + size.width * 0.7f, size.height * 0.4f),
    ))
  })
}

@Composable
private fun ShareRow(share: Share, onRetry: () -> Unit, onDismiss: () -> Unit, modifier: Modifier) {
  val failed = share.stage == Stage.FAILED
  // Download and upload each fill half of the bar.
  val target = when (share.stage) {
    Stage.WAITING, Stage.FAILED -> 0f
    Stage.DOWNLOADING -> share.progress * 0.5f
    Stage.UPLOADING -> 0.5f + share.progress * 0.5f
  }
  val fill = animateFloatAsState(target, spring(stiffness = 120f), label = "progress")
  val tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
  Row(
    modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer)
      .drawBehind { drawRect(tint, size = Size(size.width * fill.value, size.height)) }
      .padding(start = 16.dp, end = 6.dp).height(64.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(10.dp).background(sourceColor(sourceOf(share.url)), CircleShape))
    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
      Text(
        when (share.stage) {
          Stage.WAITING -> "Waiting for a connection"
          Stage.DOWNLOADING -> "Downloading"
          Stage.UPLOADING -> "Uploading"
          Stage.FAILED -> share.error ?: "Couldn't save this"
        }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
      Text(
        share.name ?: share.url.removePrefix("https://").removePrefix("www."), style = MaterialTheme.typography.bodySmall, maxLines = 1,
        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (failed) {
      // Trying again can't make a video shorter, so a too-long one only offers to remove it.
      if (share.error != com.rahulgorai.recall.data.TooLong.MESSAGE) IconButton(onRetry) { Icon(Icons.Retry, "Try again", Modifier) }
      IconButton(onDismiss) { Icon(Icons.Close, "Remove") }
    }
  }
}
