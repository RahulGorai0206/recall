package com.rahulgorai.recall.ui

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rahulgorai.recall.recall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SignInScreen() {
  val core = LocalContext.current.recall
  val activity: Activity? = LocalActivity.current
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  Column(Modifier.fillMaxSize().systemBarsPadding().padding(28.dp)) {
    Spacer(Modifier.weight(1f))
    Text("Everything you save,\nready when you ask.", style = MaterialTheme.typography.displaySmall)
    Spacer(Modifier.height(14.dp))
    Text("Share reels and videos here. Find them again by asking a question.",
      style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.weight(1f))
    error?.let { Text(it, Modifier.padding(bottom = 12.dp), color = MaterialTheme.colorScheme.error) }
    Button(
      {
        scope.launch {
          busy = true
          error = null
          try {
            core.auth.signIn(checkNotNull(activity))
          } catch (_: GetCredentialCancellationException) {
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            error = "Couldn't sign in: ${e.message}"
          }
          busy = false
        }
      }, Modifier.fillMaxWidth().height(58.dp), enabled = !busy && core.auth.configured,
    ) { AnimatedContent(busy, label = "sign in") { Text(if (it) "Signing in…" else "Sign in with Google", style = MaterialTheme.typography.titleMedium) } }
    if (!core.auth.configured) Text("This build has no sign-in settings yet. Add them to recall.properties.",
      Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
  val core = LocalContext.current.recall
  val scope = rememberCoroutineScope()
  val wifi by core.prefs.wifiOnly.collectAsStateWithLifecycle(true)
  var update by remember { mutableStateOf("Do this if downloads start failing") }
  Column(Modifier.fillMaxSize().systemBarsPadding()) {
    Row(Modifier.padding(4.dp)) { IconButton(onBack) { Icon(Icons.Back, "Back") } }
    Text("Settings", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.displaySmall)
    Line("Download on Wi-Fi only", "Each reel uses data twice: once down, once up", { scope.launch { core.prefs.setWifiOnly(!wifi) } }) {
      Switch(wifi, { scope.launch { core.prefs.setWifiOnly(it) } })
    }
    Line("Update the downloader", update, {
      scope.launch {
        update = "Updating…"
        update = if (core.downloader.update()) "Up to date" else "Couldn't update. Check your connection."
      }
    })
    if (!core.auth.devMode) Line("Sign out", core.auth.email, { core.scope.launch { core.signOut() } })
    else Line("Dev mode", "Using the local test server, without sign-in", null)
  }
}

@Composable
private fun Line(title: String, text: String, onClick: (() -> Unit)?, end: @Composable () -> Unit = {}) {
  Row(
    Modifier.fillMaxWidth().clickable(enabled = onClick != null) { onClick?.invoke() }.padding(horizontal = 20.dp, vertical = 16.dp),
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
