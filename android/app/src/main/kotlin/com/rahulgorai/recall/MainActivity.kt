package com.rahulgorai.recall

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rahulgorai.recall.ui.App
import com.rahulgorai.recall.ui.RecallTheme
import com.rahulgorai.recall.ui.SignInScreen

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    // Stay on the splash screen until the colour choice is read, so a dark-mode user never sees a light flash.
    installSplashScreen().setKeepOnScreenCondition { recall.themeMode.value == null }
    super.onCreate(savedInstanceState)
    setContent {
      RecallTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          val signedIn by recall.auth.signedIn.collectAsStateWithLifecycle()
          Crossfade(signedIn, label = "signed in") { if (it) { App(); AskForNotifications() } else SignInScreen() }
        }
      }
    }
  }
}

@Composable
private fun AskForNotifications() {
  if (Build.VERSION.SDK_INT < 33) return
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
  LaunchedEffect(Unit) { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
}
