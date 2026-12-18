package com.rahulgorai.recall.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings")

class Prefs(private val context: Context) {
  private val wifi = booleanPreferencesKey("wifi_only")
  private val updated = longPreferencesKey("downloader_updated")

  private val theme = stringPreferencesKey("theme")

  /** "system", "light" or "dark". */
  val themeMode: Flow<String> = context.store.data.map { it[theme] ?: "system" }
  suspend fun setThemeMode(v: String) { context.store.edit { it[theme] = v } }

  private val web = booleanPreferencesKey("web_search")
  /** Whether chat may add live Google Search answers (needs a paid Gemini key on the server). */
  val webSearch: Flow<Boolean> = context.store.data.map { it[web] ?: true }
  suspend fun setWebSearch(v: Boolean) { context.store.edit { it[web] = v } }

  val wifiOnly: Flow<Boolean> = context.store.data.map { it[wifi] ?: false }
  suspend fun setWifiOnly(v: Boolean) { context.store.edit { it[wifi] = v } }
  suspend fun downloaderUpdated(): Long = context.store.data.first()[updated] ?: 0L
  suspend fun setDownloaderUpdated(v: Long) { context.store.edit { it[updated] = v } }
}
