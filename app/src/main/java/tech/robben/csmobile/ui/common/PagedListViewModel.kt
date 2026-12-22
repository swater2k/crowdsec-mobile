package tech.robben.csmobile.ui.common

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The LAPI has no offset. The last loaded item is the cursor for the next page. */
abstract class PagedListViewModel<T> : ViewModel() {

    var items by mutableStateOf<List<T>>(emptyList())
        private set
    var initialLoading by mutableStateOf(true)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var hasMore by mutableStateOf(false)
        private set

    private var job: Job? = null

    protected abstract val pageSize: Int

    protected abstract suspend fun fetch(after: T?): List<T>

    abstract fun keyOf(item: T): String

    fun reload(pullToRefresh: Boolean = false) {
        job?.cancel()
        if (pullToRefresh) refreshing = true else initialLoading = true
        error = null
        job = viewModelScope.launch {
            try {
                val page = fetch(null)
                items = page.distinctBy(::keyOf)
                hasMore = page.size >= pageSize
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                initialLoading = false
                refreshing = false
            }
        }
    }

    fun loadMore() {
        if (job?.isActive == true || !hasMore) return
        job = viewModelScope.launch {
            try {
                val page = fetch(items.lastOrNull())
                val merged = (items + page).distinctBy(::keyOf)
                // Stop if a page has no new items, for example if many alerts have the same time.
                hasMore = page.size >= pageSize && merged.size > items.size
                items = merged
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
                hasMore = false
            }
        }
    }
}
