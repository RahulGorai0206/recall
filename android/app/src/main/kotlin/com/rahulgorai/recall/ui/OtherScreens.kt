package com.rahulgorai.recall.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rahulgorai.recall.data.ApiException
import com.rahulgorai.recall.recall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---- Sign-in ------------------------------------------------------------------

@Composable
fun SignInScreen() {
  val core = LocalContext.current.recall
  val denied by core.auth.denied.collectAsStateWithLifecycle()
  // A refused account gets its own page instead of the app.
  AnimatedContent(denied, label = "access", transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) }) { who ->
    if (who != null) NoPermission(who) { core.auth.clearDenied() } else Welcome()
  }
}

@Composable
private fun Welcome() {
  val core = LocalContext.current.recall
  val activity = LocalActivity.current
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }

  Column(
    Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp)
  ) {
    Spacer(Modifier.height(36.dp))
    Rise(0) { Logo(Modifier.size(84.dp)) }
    Spacer(Modifier.height(28.dp))
    Rise(1) { Text("Everything you save,\nready when you ask.", style = MaterialTheme.typography.displaySmall) }
    Spacer(Modifier.height(12.dp))
    Rise(2) {
      Text(
        "Your private memory for reels and videos.", style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Spacer(Modifier.height(36.dp))
    Rise(3) { Feature(Icons.Share, "Share from any app", "Instagram, YouTube or Facebook: tap Share, then Recall") }
    Rise(4) { Feature(Icons.Lines, "Read for you", "Every video is transcribed and summarised") }
    Rise(5) { Feature(Icons.Ask, "Ask in your own words", "Answers come only from what you saved, with sources") }
    Spacer(Modifier.weight(1f).height(32.dp))

    error?.let { Text(it, Modifier.padding(bottom = 12.dp), color = MaterialTheme.colorScheme.error) }
    Rise(6) {
      val touch = remember { MutableInteractionSource() }
      Surface(
        onClick = {
          scope.launch {
            busy = true
            error = null
            try {
              core.signIn(checkNotNull(activity))
            } catch (_: GetCredentialCancellationException) {
            } catch (e: CancellationException) {
              throw e
            } catch (e: ApiException) {
              if (e.code != 403) error = "Couldn't check your access: ${e.message}"
            } catch (e: Exception) {
              error = "Couldn't sign in: ${e.message}"
            }
            busy = false
          }
        },
        enabled = !busy && core.auth.configured, interactionSource = touch,
        modifier = Modifier.pressScale(touch).fillMaxWidth().height(60.dp), shape = CircleShape,
        color = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface,
      ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
          AnimatedContent(busy, label = "busy") { working ->
            if (working) Row(verticalAlignment = Alignment.CenterVertically) {
              CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.surface, strokeWidth = 2.5.dp)
              Text("Checking your account…", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
            } else Text(if (core.auth.devMode) "Continue in dev mode" else "Continue with Google", style = MaterialTheme.typography.titleMedium)
          }
        }
      }
    }
    Text(
      if (core.auth.configured) "Only approved accounts can use this app." else "This build has no sign-in settings yet. Add them to recall.properties.",
      Modifier.fillMaxWidth().padding(top = 14.dp), textAlign = TextAlign.Center,
      style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun NoPermission(email: String, onTryAnother: () -> Unit) {
  Column(
    Modifier.fillMaxSize().systemBarsPadding().padding(28.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
  ) {
    Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.errorContainer, CircleShape), Alignment.Center) {
      Icon(Icons.Lock, null, Modifier.size(38.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
    }
    Spacer(Modifier.height(24.dp))
    Text("No permission", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.height(10.dp))
    Text(
      "$email isn't allowed to use this app.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(6.dp))
    Text(
      "You've been signed out. Ask the owner to add this account, or use a different one.",
      style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(32.dp))
    OutlinedButton(onTryAnother, Modifier.height(52.dp)) { Text("Use a different account", style = MaterialTheme.typography.titleSmall) }
  }
}

/** The app mark: a ring that draws itself around a play button. */
@Composable
private fun Logo(modifier: Modifier) {
  val sweep = remember { Animatable(0f) }
  LaunchedEffect(Unit) { sweep.animateTo(1f, tween(900, 150, FastOutSlowInEasing)) }
  val ember = MaterialTheme.colorScheme.primary
  val tile = MaterialTheme.colorScheme.onSurface
  Canvas(modifier) {
    drawRoundRect(tile, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width * 0.28f))
    val r = size.width * 0.27f
    val stroke = size.width * 0.075f
    drawArc(
      ember, startAngle = 120f, sweepAngle = 300f * sweep.value, useCenter = false,
      topLeft = Offset(center.x - r, center.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
      style = Stroke(stroke, cap = StrokeCap.Round),
    )
    val s = size.width * 0.16f * sweep.value
    drawPath(Path().apply {
      moveTo(center.x - s * 0.55f, center.y - s); lineTo(center.x + s * 0.95f, center.y); lineTo(center.x - s * 0.55f, center.y + s); close()
    }, ember)
  }
}

@Composable
private fun Feature(icon: ImageVector, title: String, text: String) {
  Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(46.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), Alignment.Center) {
      Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
    Column(Modifier.padding(start = 16.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** Fades in and rises a little, one after another. Drawn in the graphics layer, so nothing else moves. */
@Composable
private fun Rise(order: Int, content: @Composable () -> Unit) {
  val t = remember { Animatable(0f) }
  LaunchedEffect(Unit) { delay(70L * order); t.animateTo(1f, tween(420, easing = FastOutSlowInEasing)) }
  Box(Modifier.graphicsLayer { alpha = t.value; translationY = (1f - t.value) * 18.dp.toPx() }) { content() }
}

// ---- Settings -----------------------------------------------------------------

@Composable
fun SettingsScreen() {
  val core = LocalContext.current.recall
  val scope = rememberCoroutineScope()
  val wifi by core.prefs.wifiOnly.collectAsStateWithLifecycle(false)
  val theme by core.themeMode.collectAsStateWithLifecycle()
  var update by remember { mutableStateOf("Do this if downloads start failing") }
  var confirm by remember { mutableStateOf(false) }

  Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 120.dp)) {
    Text("Settings", Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp), style = MaterialTheme.typography.displaySmall)

    // Account, with a sign-out button that's easy to find.
    Column(
      Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large)
        .padding(18.dp)
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        val email = core.auth.email
        val name = core.auth.name.ifEmpty { email }
        // The Google profile photo, over the first letter of the name until it loads (or if there isn't one).
        Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), Alignment.Center) {
          Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimary)
          core.auth.photo?.let { coil3.compose.AsyncImage(it, "Profile photo", Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
        }
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
          Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
          if (name != email) Text(email, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
          Text(
            if (core.auth.devMode) "Dev mode: local test server" else "Signed in with Google",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      Spacer(Modifier.height(16.dp))
      OutlinedButton(
        { confirm = true }, Modifier.fillMaxWidth().height(50.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.error),
      ) {
        Icon(Icons.SignOut, null, Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text("Sign out", style = MaterialTheme.typography.titleSmall)
      }
    }

    Section("Appearance")
    SingleChoiceSegmentedButtonRow(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
      val choices = listOf("system" to "System", "light" to "Light", "dark" to "Dark")
      choices.forEachIndexed { i, (value, label) ->
        SegmentedButton(
          selected = (theme ?: "system") == value, onClick = { scope.launch { core.prefs.setThemeMode(value) } },
          shape = SegmentedButtonDefaults.itemShape(i, choices.size),
        ) { Text(label) }
      }
    }

    SavesSettings()

    Section("Downloads")
    Line("Download on Wi-Fi only", "Each reel uses data twice: once down, once up", { scope.launch { core.prefs.setWifiOnly(!wifi) } }) {
      Switch(wifi, { scope.launch { core.prefs.setWifiOnly(it) } })
    }
    Line("Update the downloader", update, {
      scope.launch {
        update = "Updating…"
        update = if (core.downloader.update()) "Up to date" else "Couldn't update. Check your connection."
      }
    })
  }

  if (confirm) AlertDialog(
    onDismissRequest = { confirm = false },
    icon = { Icon(Icons.SignOut, null) },
    title = { Text("Sign out?") },
    text = { Text("Your saved items stay safe on the server. Anything still waiting to upload on this phone is cancelled.") },
    confirmButton = {
      TextButton({ confirm = false; core.scope.launch { core.signOut() } }) {
        Text("Sign out", color = MaterialTheme.colorScheme.error)
      }
    },
    dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
  )
}

/** Google Search in chat, and reading everything again. */
@Composable
private fun SavesSettings() {
  val core = LocalContext.current.recall
  val scope = rememberCoroutineScope()
  val web by core.prefs.webSearch.collectAsStateWithLifecycle(true)
  var askAll by remember { mutableStateOf(false) }
  var allNote by remember { mutableStateOf("Groups older saves into collections and links similar ones") }

  Section("Your saves")
  Line("Search Google in chat", "Adds a live web answer when it helps. Needs a paid Gemini key; nothing from it is saved.",
    { scope.launch { core.prefs.setWebSearch(!web) } }) {
    Switch(web, { scope.launch { core.prefs.setWebSearch(it) } })
  }
  Line("Re-read all saved items", allNote, { askAll = true })

  if (askAll) AlertDialog(
    onDismissRequest = { askAll = false },
    title = { Text("Re-read everything?") },
    text = { Text("Gemini reads every saved item again in the background, to add what each was saved for, its places, its collections and links to similar saves. Each item uses Gemini once.") },
    confirmButton = {
      TextButton({
        askAll = false
        scope.launch {
          allNote = "Starting…"
          allNote = try {
            "Reading ${core.api.rereadAll().count} items again in the background"
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            "Couldn't start: ${e.message}"
          }
        }
      }) { Text("Re-read all") }
    },
    dismissButton = { TextButton({ askAll = false }) { Text("Cancel") } },
  )
}

@Composable
private fun Section(title: String) = Text(
  title, Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 10.dp),
  style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary,
)

@Composable
private fun Line(title: String, text: String, onClick: (() -> Unit)?, end: @Composable () -> Unit = {}) {
  Row(
    Modifier.fillMaxWidth().clickable(enabled = onClick != null) { onClick?.invoke() }.padding(horizontal = 20.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f).padding(end = 16.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      AnimatedContent(text, label = "detail") {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    end()
  }
}
