@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.rahulgorai.recall.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import com.rahulgorai.recall.recall
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

private val Ember = Color(0xFFFF6A45)
private val Ink = Color(0xFF17181D)

private val Light = lightColorScheme(
  primary = Ember, onPrimary = Ink, primaryContainer = Color(0xFFFFDCD1), onPrimaryContainer = Color(0xFF5C1A08),
  secondary = Color(0xFFB23A17), onSecondary = Color.White,
  secondaryContainer = Color(0xFFE9E4D8), onSecondaryContainer = Ink,
  background = Color(0xFFF6F3EC), onBackground = Ink, surface = Color(0xFFF6F3EC), onSurface = Ink,
  onSurfaceVariant = Color(0xFF64625C), surfaceVariant = Color(0xFFE9E4D8),
  surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFCFAF5), surfaceContainer = Color.White,
  surfaceContainerHigh = Color(0xFFEDE8DD), surfaceContainerHighest = Color(0xFFE4DED1),
  outline = Color(0xFF8C897F), outlineVariant = Color(0xFFDAD4C6),
  error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
  primary = Ember, onPrimary = Ink, primaryContainer = Color(0xFF4A2014), onPrimaryContainer = Color(0xFFFFDCD1),
  secondary = Color(0xFFFF9A7F), onSecondary = Ink,
  secondaryContainer = Color(0xFF2A2B31), onSecondaryContainer = Color(0xFFF1EEE7),
  background = Color(0xFF101114), onBackground = Color(0xFFF1EEE7), surface = Color(0xFF101114), onSurface = Color(0xFFF1EEE7),
  onSurfaceVariant = Color(0xFFA9A69E), surfaceVariant = Color(0xFF2A2B31),
  surfaceContainerLowest = Color(0xFF0B0C0E), surfaceContainerLow = Color(0xFF16171B), surfaceContainer = Color(0xFF1B1C21),
  surfaceContainerHigh = Color(0xFF24252B), surfaceContainerHighest = Color(0xFF2F3037),
  outline = Color(0xFF7D7B75), outlineVariant = Color(0xFF33343B),
  error = Color(0xFFFFB4AB),
)

private val Type = Typography().run {
  fun TextStyle.tight(w: FontWeight) = copy(fontWeight = w, letterSpacing = (-0.02).em)
  copy(
    displaySmall = displaySmall.tight(FontWeight.Bold).copy(fontSize = 36.sp, lineHeight = 40.sp),
    headlineMedium = headlineMedium.tight(FontWeight.Bold),
    headlineSmall = headlineSmall.tight(FontWeight.Bold),
    titleLarge = titleLarge.tight(FontWeight.SemiBold),
    titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
    bodyLarge = bodyLarge.copy(lineHeight = 25.sp, letterSpacing = 0.sp),
  )
}

@Composable
fun RecallTheme(content: @Composable () -> Unit) {
  val mode by LocalContext.current.recall.themeMode.collectAsState()
  val dark = when (mode) {
    "dark" -> true
    "light" -> false
    else -> isSystemInDarkTheme()
  }
  // Status and navigation bar icons follow the app's choice, not only the phone's.
  val activity = LocalActivity.current as? ComponentActivity
  DisposableEffect(activity, dark) {
    val style = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
    activity?.enableEdgeToEdge(style, style)
    onDispose {}
  }
  MaterialTheme(
    colorScheme = if (dark) Dark else Light,
    motionScheme = MotionScheme.expressive(),
    typography = Type,
    shapes = Shapes(
      small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp)
    ),
    content = content,
  )
}

/** Cards sink slightly under the finger. Drawn in the graphics layer, so nothing is laid out again. */
fun Modifier.pressScale(source: MutableInteractionSource, to: Float = 0.965f): Modifier = composed {
  val pressed by source.collectIsPressedAsState()
  val scale = animateFloatAsState(
    if (pressed) to else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press"
  )
  graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

fun sourceColor(source: String): Color = when (source) {
  "instagram" -> Color(0xFFC2377A)
  "youtube" -> Color(0xFFD0312D)
  "facebook" -> Color(0xFF2F62C9)
  "device" -> Color(0xFF6A5AC2)
  else -> Color(0xFF2E7D6B)
}

fun sourceName(source: String): String = when (source) {
  "instagram" -> "Instagram"
  "youtube" -> "YouTube"
  "facebook" -> "Facebook"
  "device" -> "Your phone"
  else -> "Web"
}

fun clock(seconds: Int): String =
  if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
  else "%d:%02d".format(seconds / 60, seconds % 60)
