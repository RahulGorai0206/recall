package com.rahulgorai.recall.ui

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rahulgorai.recall.data.Item
import com.rahulgorai.recall.data.Share
import com.rahulgorai.recall.data.Source
import com.rahulgorai.recall.data.Turn
import com.rahulgorai.recall.recall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class Message(
  val id: Int, val mine: Boolean, val text: String, val sources: List<Source> = emptyList(), val failed: Boolean = false,
  val web: com.rahulgorai.recall.data.WebAnswer? = null, // kept only in this chat, never saved
  val marked: String? = null, // the answer with citation markers, shown as links
)

@Immutable
data class Library(
  val items: List<Item> = emptyList(), val shares: List<Share> = emptyList(),
  val sources: List<String> = emptyList(), val filter: String? = null, val loaded: Boolean = false,
)

class RecallViewModel(app: Application) : AndroidViewModel(app) {
  private val core = app.recall
  private val filter = MutableStateFlow<String?>(null)

  val library = combine(core.dao.items(), core.dao.shares(), filter) { items, shares, f ->
    Library(
      items = if (f == null) items else items.filter { it.source == f },
      shares = shares, sources = items.map { it.source }.distinct().sorted(), filter = f, loaded = true,
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Library())

  var refreshing by mutableStateOf(false)
    private set
  var offline by mutableStateOf<String?>(null)
    private set

  val messages = mutableStateListOf<Message>()
  var thinking by mutableStateOf(false)
    private set
  private var nextId = 0

  init {
    // A conversation belongs to whoever was signed in. Forget it as soon as they sign out.
    viewModelScope.launch { core.auth.signedIn.collect { if (!it) messages.clear() } }
  }

  fun setFilter(source: String?) { filter.value = if (filter.value == source) null else source }

  suspend fun sync() {
    try {
      val items = core.withPending(core.api.items().items)
      core.dao.replaceAll(items)
      core.prefetch(items)
      offline = null
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      offline = e.message ?: "Can't reach the server"
    }
  }

  fun refresh() {
    if (refreshing) return
    viewModelScope.launch {
      refreshing = true
      sync()
      refreshing = false
    }
  }

  /**
   * The library comes from the phone. The whole list is fetched only on a fresh start (nothing saved here
   * yet) or when you pull to refresh. While something is being read, only that item is checked, every few
   * seconds, until it's done. Opening a card refreshes that card.
   */
  suspend fun keepFresh() {
    if (core.dao.items().first().isEmpty()) sync()
    while (true) {
      delay(4_000)
      // Reads the saved items directly: the library list isn't watched while an item is open.
      core.dao.items().first().filter { !it.ready && !it.failed }.forEach { core.refreshItem(it.id) }
    }
  }

  fun save(url: String) { core.scope.launch { core.save(url) } }
  fun dismiss(share: Share) = core.dismiss(share)

  fun ask(question: String) {
    val q = question.trim()
    if (q.isEmpty() || thinking) return
    val history = messages.filter { !it.failed }.takeLast(6).map { Turn(if (it.mine) "user" else "assistant", it.text.take(8000)) }
    messages += Message(nextId++, true, q)
    thinking = true
    viewModelScope.launch {
      val reply = try {
        val r = core.api.ask(q, history, core.prefs.webSearch.first())
        Message(nextId++, false, r.answer, r.sources, web = r.web, marked = r.answer_marked)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Message(nextId++, false, e.message ?: "Can't reach the server", failed = true)
      }
      thinking = false
      messages += reply
    }
  }

  fun clearChat() { messages.clear() }
}
