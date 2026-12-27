package com.example.fangbianjizhang.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.dao.SearchOption
import com.example.fangbianjizhang.data.local.db.dao.SearchRow
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.util.AmountFormatter
import com.example.fangbianjizhang.util.DateUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

private const val PAGE = 50
private val amountPattern = Regex("[0-9]{1,12}(?:\\.[0-9]{1,2})?")

/** 搜索不四舍五入，不把科学计数法、部分小数或过大的金额当成相近的一笔。 */
internal fun exactAmount(input: String): Long? = input.trim().takeIf(amountPattern::matches)?.let(AmountFormatter::parse)

internal data class SearchFilters(
    val from: LocalDate? = null,
    val until: LocalDate? = null,
    val type: TransactionType? = null,
    val account: SearchOption? = null,
    val category: SearchOption? = null,
    val amount: String = ""
) {
    val datesValid get() = from == null || until == null || from <= until
    val amountValid get() = amount.isBlank() || exactAmount(amount) != null
    val count get() = listOf(from, until, type, account, category, amount.takeIf { it.isNotBlank() }).count { it != null }

    fun bounds(zone: ZoneId): Pair<Long, Long> {
        require(datesValid)
        val start = from?.let { DateUtils.dateRange(it, it, zone).first } ?: Long.MIN_VALUE
        val end = until?.let { DateUtils.dateRange(it, it, zone).second } ?: Long.MAX_VALUE
        return start to end
    }
}

internal data class SearchRequest(
    val input: String = "",
    val filters: SearchFilters = SearchFilters(),
    val limit: Int = PAGE,
    val hidden: Boolean = false,
    val zone: ZoneId = ZoneId.systemDefault()
) {
    fun edit(text: String = input, options: SearchFilters = filters) = copy(input = text, filters = options, limit = PAGE)
    fun privacy(hide: Boolean) = if (hide && !hidden) {
        edit("", filters.copy(amount = "")).copy(hidden = true)
    } else copy(hidden = hide)
}

internal data class SearchResults(val request: SearchRequest, val rows: List<SearchRow>, val hasMore: Boolean)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel @Inject constructor(db: AppDatabase) : ViewModel() {
    private val dao = db.searchDao()
    private val query = MutableStateFlow(SearchRequest())
    internal val request = query.asStateFlow()
    internal val accounts = dao.accounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())
    internal val categories = dao.categories().stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())
    internal val results = query.flatMapLatest { request ->
        flow {
            if (request.input.isNotBlank()) delay(220)
            val options = request.filters
            val (start, end) = options.bounds(request.zone)
            val text = request.input.trim()
            val rows = dao.search(text, if (request.hidden) null else exactAmount(text),
                if (request.hidden) null else exactAmount(options.amount), options.type?.name,
                options.account?.id, options.category?.id, start, end, request.limit + 1)
            emitAll(rows.map { SearchResults(request, it.take(request.limit), it.size > request.limit) })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    internal fun setInput(text: String) = query.update { it.edit(text) }
    internal fun setFilters(options: SearchFilters) = query.update { it.edit(options = options) }
    internal fun more() = query.update { it.copy(limit = it.limit + PAGE) }
    internal fun privacy(hidden: Boolean) = query.update { it.privacy(hidden) }
    internal fun zone(zone: ZoneId) = query.update { it.copy(zone = zone) }
    internal fun clear() { query.value = SearchRequest(hidden = query.value.hidden) }
}
