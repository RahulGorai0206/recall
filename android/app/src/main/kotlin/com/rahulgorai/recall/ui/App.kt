@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.rahulgorai.recall.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import com.rahulgorai.recall.data.Item
import com.rahulgorai.recall.data.findLink
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable data object Home : NavKey
@Serializable data class Open(val item: Item, val sharedKey: String? = null, val start: Int = 0) : NavKey

/** Room the floating bar takes up above the system navigation bar. */
val BarSpace = WindowInsets(bottom = 80.dp)

private val LocalShared = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** The same picture in two places: it flies between them when the screen changes. */
fun Modifier.sharedMedia(key: String): Modifier = composed {
  val shared = LocalShared.current ?: return@composed this
  val screen = LocalNavAnimatedContentScope.current
  with(shared) {
    sharedBounds(
      rememberSharedContentState(key), screen, enter = fadeIn(tween(160)), exit = fadeOut(tween(160)),
      boundsTransform = { _, _ -> spring(0.84f, 340f) }, 
      // Scales the finished picture instead of laying it out again on every frame.
      resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Crop, Alignment.Center),
      clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(26.dp)),
    )
  }
}

/** Draws above the picture that flies between screens, and fades with the screen it belongs to. */
fun Modifier.aboveSharedMedia(): Modifier = composed {
  val shared = LocalShared.current ?: return@composed this
  val screen = LocalNavAnimatedContentScope.current
  with(shared) {
    with(screen) {
      renderInSharedTransitionScopeOverlay(zIndexInOverlay = 1f)
        .animateEnterExit(enter = fadeIn(tween(200)), exit = fadeOut(tween(120)))
    }
  }
}

@Composable
fun App() {
  val vm: RecallViewModel = viewModel()
  val stack = rememberNavBackStack(Home)
  val owner = LocalLifecycleOwner.current
  androidx.compose.runtime.LaunchedEffect(Unit) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.keepFresh() } }
  fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }

  SharedTransitionLayout {
    CompositionLocalProvider(LocalShared provides this) {
      NavDisplay(
        backStack = stack, onBack = ::back, sharedTransitionScope = this,
        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) },
        popTransitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
        predictivePopTransitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
        entryProvider = entryProvider {
          entry<Home> { HomeScreen(vm, { stack.add(it) }) }
          entry<Open> { DetailScreen(it.item, it.sharedKey, it.start, vm, ::back) { other -> stack.add(Open(other)) } }
        },
      )
    }
  }
}

@Composable
private fun HomeScreen(vm: RecallViewModel, go: (NavKey) -> Unit) {
  val pager = rememberPagerState { Tabs.size }
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current
  val ime = WindowInsets.ime
  val typing by remember(density) { derivedStateOf { ime.getBottom(density) > 0 } }
  var adding by remember { mutableStateOf(false) }
  // Back from Library or Settings returns to Chat before leaving the app.
  BackHandler(pager.currentPage != 0) { scope.launch { pager.animateScrollToPage(0) } }

  Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
      when (page) {
        0 -> AskScreen(vm) { go(Open(it.item, null, it.start)) }
        1 -> LibraryScreen(vm, { go(Open(it, "lib-${it.id}")) }, { adding = true })
        else -> SettingsScreen()
      }
    }
    AnimatedVisibility(
      !typing, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
    ) { FloatingBar(pager) }
  }
  if (adding) PasteDialog({ adding = false }) { vm.save(it); adding = false; scope.launch { pager.animateScrollToPage(1) } }
}

@Composable
private fun FloatingBar(pager: PagerState) {
  val scope = rememberCoroutineScope()
  val haptics = LocalHapticFeedback.current
  val keyboard = LocalSoftwareKeyboardController.current
  val tab = 104.dp
  Box(Modifier.navigationBarsPadding().padding(bottom = 14.dp)) {
    Box(
      Modifier.shadow(18.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f))
        .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape).padding(5.dp)
    ) {
      // Follows the finger: it reads the pager's live position while drawing.
      Box(Modifier.graphicsLayer { translationX = (pager.currentPage + pager.currentPageOffsetFraction) * tab.toPx() }
        .size(tab, 50.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
      Row {
        Tabs.forEachIndexed { i, (name, icon) ->
          val on by remember { derivedStateOf { pager.targetPage == i } }
          val color by androidx.compose.animation.animateColorAsState(
            if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, label = name)
          Row(
            Modifier.size(tab, 50.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, null) {
              haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
              keyboard?.hide()
              scope.launch { pager.animateScrollToPage(i, animationSpec = spring(0.86f, 420f)) }
            }, Arrangement.Center, Alignment.CenterVertically,
          ) {
            Icon(icon, null, Modifier.size(21.dp), tint = color)
            Text(name, Modifier.padding(start = 8.dp), color = color, style = MaterialTheme.typography.titleSmall)
          }
        }
      }
    }
  }
}

private val Tabs = listOf("Chat" to Icons.Ask, "Library" to Icons.Library, "Settings" to Icons.Settings)

@Composable
private fun PasteDialog(onClose: () -> Unit, onSave: (String) -> Unit) {
  var text by remember { mutableStateOf("") }
  val link = findLink(text)
  AlertDialog(
    onDismissRequest = onClose, title = { Text("Add a link") },
    text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text("Paste a link") }, singleLine = true, shape = MaterialTheme.shapes.medium) },
    confirmButton = { TextButton({ link?.let(onSave) }, enabled = link != null) { Text("Save") } },
    dismissButton = { TextButton(onClose) { Text("Cancel") } },
  )
}
