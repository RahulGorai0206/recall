package com.rahulgorai.recall.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rahulgorai.recall.data.Source
import kotlinx.coroutines.launch

private val Suggestions = listOf("What recipes have I saved?", "Summarise what I saved this week", "Which places were recommended?")

@Composable
fun AskScreen(vm: RecallViewModel, onOpen: (Source) -> Unit) {
  val list = rememberLazyListState()
  val count = vm.messages.size + if (vm.thinking) 1 else 0
  LaunchedEffect(count) { if (count > 0) list.animateScrollToItem(0) }

  Column(Modifier.fillMaxSize().statusBarsPadding()) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Text("Chat", style = MaterialTheme.typography.displaySmall, modifier = Modifier.weight(1f))
      AnimatedVisibility(vm.messages.isNotEmpty()) { IconButton(vm::clearChat) { Icon(Icons.Retry, "Start a new chat") } }
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
      // The prompts get the space to themselves: anything drawn over them would take their taps.
      if (count == 0) Starter(vm::ask)
      // Newest first and reversed, so it stays pinned to the bottom as the keyboard opens.
      else LazyColumn(
        state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        if (vm.thinking) item(key = "thinking") { Thinking(Modifier.animateItem()) }
        items(vm.messages.asReversed(), key = { it.id }, contentType = { it.mine }) { m ->
          if (m.mine) Mine(m.text, Modifier.animateItem()) else Theirs(m, onOpen, Modifier.animateItem())
        }
      }
    }
    Composer(vm.thinking, vm::ask)
  }
}

@Composable
private fun Starter(onAsk: (String) -> Unit) {
  Column(Modifier.padding(16.dp).padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(
      "Answers come only from what you've saved.", color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(bottom = 10.dp),
    )
    Suggestions.forEachIndexed { i, s ->
      var shown by rememberSaveable { mutableStateOf(false) }
      LaunchedEffect(Unit) { kotlinx.coroutines.delay(60L * i); shown = true }
      AnimatedVisibility(shown, enter = fadeIn() + slideInVertically { it / 2 }) {
        val touch = remember { MutableInteractionSource() }
        Text(
          s, style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.pressScale(touch).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(touch, null) { onAsk(s) }.padding(horizontal = 18.dp, vertical = 13.dp),
        )
      }
    }
  }
}

@Composable
private fun Mine(text: String, modifier: Modifier) = Box(modifier.fillMaxWidth(), Alignment.CenterEnd) {
  Copyable(text, Modifier.padding(start = 56.dp)) {
    Text(
      text, color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.bodyLarge,
      modifier = Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
        .padding(horizontal = 16.dp, vertical = 10.dp),
    )
  }
}

/**
 * The answer with each citation as a small round numbered badge that opens that save, and **bold** shown as bold.
 * The numbers match the source cards under the answer.
 */
@Composable
private fun linkedAnswer(
  text: String, sources: List<Source>, onOpen: (Source) -> Unit,
): Pair<androidx.compose.ui.text.AnnotatedString, Map<String, androidx.compose.foundation.text.InlineTextContent>> {
  val annotated = remember(text, sources) {
    androidx.compose.ui.text.buildAnnotatedString {
      val token = Regex("""⟦([\d,]+)⟧|\*\*(.+?)\*\*""")
      var at = 0
      for (m in token.findAll(text)) {
        append(text.substring(at, m.range.first))
        val numbers = m.groups[1]?.value
        if (numbers != null) {
          numbers.split(",").mapNotNull { it.toIntOrNull() }.filter { it in 1..sources.size }.forEach { n ->
            append("\u2009")
            appendInlineContent("cite-$n", "[$n]")
          }
        } else {
          withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)) { append(m.groups[2]!!.value) }
        }
        at = m.range.last + 1
      }
      append(text.substring(at))
    }
  }
  val badges = sources.indices.associate { i ->
    val n = i + 1
    "cite-$n" to androidx.compose.foundation.text.InlineTextContent(
      androidx.compose.ui.text.Placeholder(
        androidx.compose.ui.unit.TextUnit(if (n < 10) 18f else 24f, androidx.compose.ui.unit.TextUnitType.Sp),
        androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp),
        androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter,
      ),
    ) {
      Box(
        Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colorScheme.primary)
          .clickable(onClickLabel = "Open source $n") { onOpen(sources[i]) },
        Alignment.Center,
      ) {
        Text("$n", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall)
      }
    }
  }
  return annotated to badges
}

/**
 * Press and hold to copy: the message sinks a little, the phone gives a short buzz, and a Copy menu opens.
 * Android 13 and later confirm the copy themselves; older versions get a short note.
 */
@Composable
private fun Copyable(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val clipboard = androidx.compose.ui.platform.LocalClipboard.current
  val haptics = LocalHapticFeedback.current
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  val touch = remember { MutableInteractionSource() }
  var open by remember { mutableStateOf(false) }
  Box(
    modifier.pressScale(touch, 0.97f).combinedClickable(
      interactionSource = touch, indication = null, onClickLabel = null, onLongClickLabel = "Copy",
      onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); open = true },
      onClick = {},
    )
  ) {
    content()
    androidx.compose.material3.DropdownMenu(open, { open = false }, shape = RoundedCornerShape(16.dp)) {
      androidx.compose.material3.DropdownMenuItem(
        text = { Text("Copy") }, leadingIcon = { Icon(Icons.Copy, null) },
        onClick = {
          open = false
          scope.launch {
            clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("Recall", text)))
          }
          if (android.os.Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
        },
      )
    }
  }
}

@Composable
private fun Theirs(m: Message, onOpen: (Source) -> Unit, modifier: Modifier) {
  // The answer is wiped in from top to bottom, once. It survives scrolling away and back.
  var done by rememberSaveable(m.id) { mutableStateOf(false) }
  val reveal = remember { Animatable(if (done) 1f else 0f) }
  LaunchedEffect(m.id) { if (!done) { reveal.animateTo(1f, tween(650, easing = LinearEasing)); done = true } }
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val (linked, badges) = linkedAnswer(m.marked ?: m.text, m.sources, onOpen)
    Copyable(m.text) {
    Text(
      linked, style = MaterialTheme.typography.bodyLarge, inlineContent = badges,
      color = if (m.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.padding(end = 24.dp)
        .graphicsLayer { compositingStrategy = if (reveal.value < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
        .drawWithContent {
          drawContent()
          if (reveal.value < 1f) {
            val edge = reveal.value * 1.4f
            drawRect(
              Brush.verticalGradient((edge - 0.4f).coerceIn(0f, 1f) to Color.Black, edge.coerceIn(0.001f, 1f) to Color.Transparent),
              blendMode = BlendMode.DstIn,
            )
          }
        },
    )
    }
    if (m.sources.isNotEmpty()) {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(m.sources, key = { _, s -> s.item.id }) { i, s -> SourceCard(s, i + 1) { onOpen(s) } }
      }
    }
    m.web?.let { WebBlock(it) }
  }
}

/**
 * A live Google Search answer, kept apart from the answer from your saves. Google's terms ask for its text to be
 * shown as given, together with its search suggestions, so both appear here unchanged.
 */
@Composable
private fun WebBlock(web: com.rahulgorai.recall.data.WebAnswer) {
  val context = androidx.compose.ui.platform.LocalContext.current
  if (web.unavailable != null) {
    Text("Google Search isn't available with the server's Gemini key: it needs billing turned on.",
      style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    return
  }
  Column(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(20.dp)).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Text("From Google Search", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
    Copyable(web.text) { Text(web.text, style = MaterialTheme.typography.bodyMedium) }
    web.sources.forEach { s ->
      Text(
        s.title.ifEmpty { s.url }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clickable { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(s.url))) },
      )
    }
    // Google's search suggestions, as Google provides them; a tap opens the search in the browser.
    androidx.compose.ui.viewinterop.AndroidView(
      factory = { ctx ->
        android.webkit.WebView(ctx).apply {
          settings.javaScriptEnabled = false
          setBackgroundColor(android.graphics.Color.TRANSPARENT)
          webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean {
              ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, request.url))
              return true
            }
          }
          loadDataWithBaseURL(null, web.suggestions_html, "text/html", "utf-8", null)
        }
      },
      modifier = Modifier.fillMaxWidth().height(64.dp),
    )
  }
}

@Composable
private fun SourceCard(s: Source, number: Int, onClick: () -> Unit) {
  val touch = remember { MutableInteractionSource() }
  Row(
    Modifier.pressScale(touch).width(268.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer)
      .clickable(touch, null, onClick = onClick).padding(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(56.dp, 68.dp).clip(RoundedCornerShape(14.dp))) {
      Artwork(s.item, Modifier.fillMaxSize())
      // The same number the answer uses where it cites this save.
      Text(
        "$number", Modifier.padding(4.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 7.dp, vertical = 1.dp),
        color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium,
      )
    }
    Column(Modifier.padding(horizontal = 12.dp)) {
      Text(s.item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(
        sourceName(s.item.source) + if (s.start > 0) "  ·  ${clock(s.start)}" else "",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun Thinking(modifier: Modifier) {
  val t = rememberInfiniteTransition(label = "dots")
  Row(modifier.padding(vertical = 10.dp), Arrangement.spacedBy(6.dp)) {
    repeat(3) { i ->
      val y = t.animateFloat(0f, 1f, infiniteRepeatable(tween(420), RepeatMode.Reverse, StartOffset(i * 130)), label = "dot")
      Box(Modifier.graphicsLayer { translationY = -y.value * 6.dp.toPx(); alpha = 0.4f + 0.6f * y.value }
        .size(9.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
    }
  }
}

@Composable
private fun Composer(busy: Boolean, onSend: (String) -> Unit) {
  var text by rememberSaveable { mutableStateOf("") }
  val haptics = LocalHapticFeedback.current
  val ready = text.isNotBlank() && !busy
  fun send() {
    if (!ready) return
    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
    onSend(text)
    text = ""
  }
  // Sits above the floating bar, or directly on the keyboard when that is open.
  Box(Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars.add(BarSpace))).padding(horizontal = 16.dp, vertical = 8.dp)) {
    Row(
      Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(28.dp)).padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
      verticalAlignment = Alignment.Bottom,
    ) {
      BasicTextField(
        text, { text = it.take(2000) }, Modifier.weight(1f).align(Alignment.CenterVertically).padding(vertical = 8.dp)
          .onPreviewKeyEvent { e ->
            // Physical keyboards: Enter sends, Shift+Enter starts a new line.
            val enter = e.key == Key.Enter && !e.isShiftPressed
            if (enter && e.type == KeyEventType.KeyDown) send()
            enter
          },
        maxLines = 5,
        textStyle = LocalTextStyle.current.merge(MaterialTheme.typography.bodyLarge).copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
        decorationBox = { field ->
          if (text.isEmpty()) Text("Ask about anything you saved", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
          field()
        },
      )
      val scale = androidx.compose.animation.core.animateFloatAsState(if (ready) 1f else 0.82f, androidx.compose.animation.core.spring(0.5f, 500f), label = "send")
      IconButton(
        ::send, enabled = ready,
        modifier = Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value; alpha = if (ready) 1f else 0.5f }
          .background(MaterialTheme.colorScheme.primary, CircleShape),
      ) { Icon(Icons.Send, "Send", tint = MaterialTheme.colorScheme.onPrimary) }
    }
  }
}
