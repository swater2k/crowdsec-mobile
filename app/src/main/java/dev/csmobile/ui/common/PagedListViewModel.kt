package dev.csmobile.ui.common

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.csmobile.data.Paginated
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Page-by-page loading with a structured search query, shared by Alerts and Decisions. */
abstract class PagedListViewModel<T> : ViewModel() {

    var items by mutableStateOf<List<T>>(emptyList())
        private set
    var total by mutableStateOf(0)
        private set
    var query by mutableStateOf("")
    var initialLoading by mutableStateOf(true)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var page = 0
    private var totalPages = 1
    private var job: Job? = null

    val hasMore: Boolean get() = page < totalPages

    protected abstract suspend fun fetch(page: Int, query: String?): Paginated<T>

    /** Stable key; also used to drop rows that shift between pages while new data arrives. */
    abstract fun keyOf(item: T): String

    fun reload(pullToRefresh: Boolean = false) {
        job?.cancel()
        page = 0
        totalPages = 1
        if (pullToRefresh) refreshing = true else initialLoading = true
        error = null
        job = viewModelScope.launch {
            try {
                val result = fetch(1, query)
                items = result.data.distinctBy(::keyOf)
                applyPagination(result)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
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
                val result = fetch(page + 1, query)
                items = (items + result.data).distinctBy(::keyOf)
                applyPagination(result)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error = e.message ?: e.javaClass.simpleName
            }
        }
    }

    protected fun removeWhere(predicate: (T) -> Boolean) {
        val before = items.size
        items = items.filterNot(predicate)
        total -= before - items.size
    }

    private fun applyPagination(result: Paginated<T>) {
        page = result.pagination.page
        totalPages = result.pagination.totalPages
        total = result.pagination.total
    }
}
