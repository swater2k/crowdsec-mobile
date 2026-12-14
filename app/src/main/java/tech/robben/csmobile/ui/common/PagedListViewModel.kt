package tech.robben.csmobile.ui.common

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Cursor-based paging: the LAPI has no offset, so the next page is requested relative
 * to the last item already loaded.
 */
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

    /** @param after last item of the previous page, or null for the first page */
    protected abstract suspend fun fetch(after: T?): List<T>

    /** Stable key; also used to drop rows repeated at page boundaries. */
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
                // Stop when a page brings nothing new (e.g. many alerts in the same second).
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
