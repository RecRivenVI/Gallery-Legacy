package gallery

import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Stable
class GalleryFilters(private val gallery: GalleryState) {
    var terms by mutableStateOf<List<SearchTermWire>>(emptyList())
    var routeTerms by mutableStateOf<List<SearchTermWire>>(emptyList())
    var parsedPlatforms by mutableStateOf<List<String>>(emptyList())
    private var committedPlatforms by mutableStateOf<List<String>>(emptyList())
    private var optionJob: Job? = null
    private var advancedJob: Job? = null
    var readingQuery by mutableStateOf(false)
        private set

    var optionsError by mutableStateOf("")
        private set

    private var optionsRequest: Map<String, String>? = null
    var fields by mutableStateOf<Map<String, String>>(emptyMap())
    var suggestions by mutableStateOf<List<String>>(emptyList())
    var suggestionIndex by mutableIntStateOf(0)
    var options by mutableStateOf(AvailableFiltersWire())
    private var parseJob: Job? = null
    private var pushed = false
    private var requestedText: String? = null
    private var parsed: SearchParseWire? = null
    private var committedQuery: String? = null

    fun commit(text: String) {
        if (committedQuery != text) {
            committedQuery = text
            committedPlatforms = emptyList()
            routeTerms = emptyList()
        }
        if (gallery.route.kind in listOf("files", "pages")) {
            parse("")
            return
        }
        parse(text)
        parsed?.let {
            committedPlatforms = it.platforms
            routeTerms = it.terms
        }
    }

    val count
        get() =
            gallery.route.filters.entries.sumOf { (name, value) ->
                when {
                    name in listOf("platforms", "series", "linkedAuthor") ||
                        value.isEmpty() ||
                        value == "all" -> 0
                    name in listOf("includeTags", "excludeTags", "myTags") -> tagValues(value).size
                    else -> 1
                }
            } + if (gallery.route.tag.isEmpty()) 0 else 1

    val selectedPlatforms
        get() = committedPlatforms.ifEmpty {
            gallery.route.filters["platforms"]
                ?.split(',')
                ?.filter { it in platforms }
                ?.takeIf { it.isNotEmpty() }
                ?: listOf(decode(gallery.route.platform).takeIf { it in platforms } ?: "pixiv")
        }

    val mixed
        get() =
            gallery.route.personalView ||
                selectedPlatforms.size > 1 ||
                gallery.route.filters.containsKey("linkedAuthor")

    fun parse(text: String) {
        if (text == requestedText) return
        requestedText = text
        parseJob?.cancel()
        parsed = null
        suggestions = emptyList()
        if (text.isBlank() || gallery.route.kind in listOf("files", "pages")) {
            terms = emptyList()
            parsedPlatforms = emptyList()
            return
        }
        parseJob =
            gallery.scope.launch {
                try {
                    val value = readApi<SearchParseWire>("search-parse", mapOf("q" to text))
                    ensureActive()
                    parsed = value
                    terms = value.terms
                    parsedPlatforms = value.platforms
                    if (text == gallery.route.query) {
                        committedPlatforms = value.platforms
                        routeTerms = value.terms
                        if (gallery.panel in listOf("sort", "filters")) loadOptions()
                    }
                    val tail = text.substringAfterLast(' ')
                    val prefix = tail.substringBefore(':').substringBefore('：')
                    val needle = tail.substringAfter(':', tail.substringAfter('：', ""))
                    suggestions =
                        when (prefix) {
                            "tag",
                            "标签" ->
                                readApi<PageWire<TagWire>>(
                                        "tags",
                                        mapOf(
                                            "platform" to decode(gallery.route.platform),
                                            "q" to needle,
                                            "pageSize" to 8,
                                        ),
                                    )
                                    .items
                                    .map { it.label }
                            "platform",
                            "平台" ->
                                platforms
                                    .filter {
                                        it.contains(needle, true) ||
                                            platformBadges[it]?.contains(needle, true) == true
                                    }
                                    .take(8)
                            else -> emptyList()
                        }
                    suggestionIndex = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    suggestions = emptyList()
                    requestedText = null
                    // The results request reports errors. A failed suggestion must not hide the
                    // grid.
                }
            }
    }

    fun complete(index: Int = suggestionIndex) {
        val value = suggestions.getOrNull(index) ?: return
        val text = gallery.search.text
        val start = text.lastIndexOf(' ') + 1
        val tail = text.substring(start)
        val prefix = tail.substringBefore(':').substringBefore('：')
        gallery.search.edit(text.substring(0, start) + prefix + ":" + searchValue(value) + " ")
        suggestions = emptyList()
    }

    fun remove(term: SearchTermWire) {
        val route = gallery.route
        val next = route.copy(query = removeSearchTerm(route.query, term), page = 1)
        gallery.navigate(next.withSearchScope(routeTerms - term))
    }

    fun openAdvanced() {
        gallery.search.pause()
        gallery.panel = "advanced"
        val current = gallery.search.text
        requestedText = null
        parseJob?.cancel()
        advancedJob?.cancel()
        readingQuery = true
        advancedJob =
            gallery.scope.launch {
                try {
                    val parsed = readApi<SearchParseWire>("search-parse", mapOf("q" to current))
                    ensureActive()
                    if (gallery.panel != "advanced") return@launch
                    terms = parsed.terms
                    fields =
                        terms
                            .filter { it.field != "platform" }
                            .groupBy {
                                if (it.exclude && it.field != "any") "raw"
                                else if (it.exclude) "exclude" else it.field
                            }
                            .mapValues { (key, values) ->
                                values.joinToString(" ") {
                                    if (key == "raw") it.raw else searchValue(it.value)
                                }
                            }
                    parsedPlatforms = parsed.platforms.ifEmpty { selectedPlatforms }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (gallery.panel == "advanced") {
                        gallery.panel = ""
                        gallery.notifyProblem("无法读取搜索条件，" + humanError(e.message.orEmpty()))
                    }
                } finally {
                    if (isActive) readingQuery = false
                }
            }
    }

    fun advanced(field: String, value: String) {
        fields = fields + (field to value)
    }

    fun choosePlatforms(values: List<String>) {
        parsedPlatforms = values
    }

    fun applyAdvanced() {
        if (fields.values.none { it.isNotBlank() } || parsedPlatforms.isEmpty()) return
        gallery.search.draft(advancedQuery(fields, parsedPlatforms))
        gallery.search.submit(force = true)
        gallery.panel = ""
    }

    fun loadOptions(force: Boolean = false) {
        val request =
            if (gallery.route.personalView) emptyMap()
            else
                mapOf(
                    "platform" to selectedPlatforms.first(),
                    "q" to gallery.route.query,
                    "platforms" to selectedPlatforms.joinToString(","),
                )
        if (!force && request == optionsRequest) return
        if (request != optionsRequest) options = AvailableFiltersWire()
        optionsRequest = request
        optionsError = ""
        optionJob?.cancel()
        optionJob =
            gallery.scope.launch {
                try {
                    val result = readApi<AvailableFiltersWire>("filter-options", request)
                    ensureActive()
                    options = result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    optionsRequest = null
                    optionsError = "筛选项加载失败，" + humanError(e.message.orEmpty())
                }
            }
    }

    fun open() {
        beginSession()
        gallery.panel = "filters"
        gallery.loadTags()
        loadOptions(force = true)
    }

    fun beginSession() {
        pushed = false
    }

    private fun apply(next: Route, terms: List<SearchTermWire> = routeTerms) {
        if (next == gallery.route) return
        val panel = gallery.panel in listOf("filters", "tag-tools")
        gallery.navigate(next.withSearchScope(terms), replace = panel && pushed, keepPanel = panel)
        pushed = panel
    }

    fun set(key: String, value: String) {
        val values = gallery.route.filters.toMutableMap()
        if (value.isEmpty() || value == "all") values.remove(key) else values[key] = value
        apply(gallery.route.copy(filters = values, page = 1))
    }

    fun chooseTag(label: String, choice: TagChoice) {
        val filtered = routeTerms.filterNot {
            it.field == "tag" && it.value.trim().equals(label.trim(), true)
        }
        apply(gallery.route.withTag(label, choice, routeTerms), filtered)
    }

    fun includeTag(label: String) {
        if (gallery.route.kind == "pages") {
            gallery.navigate(
                Route(
                    "/@all/" + gallery.route.platform,
                    tag = label,
                    pageSize = gallery.route.pageSize,
                )
            )
        } else if (gallery.route.tagChoices(routeTerms).choiceFor(label) != TagChoice.Include) {
            chooseTag(label, TagChoice.Include)
        }
    }

    fun clear() {
        apply(
            gallery.route.copy(
                filters =
                    gallery.route.filters.filterKeys {
                        it in listOf("platforms", "linkedAuthor", "series")
                    },
                tag = "",
                page = 1,
            )
        )
    }
}

val platformBadges =
    mapOf(
        "pixiv" to "p",
        "pixivFANBOX" to "f",
        "Gank" to "G",
        "Fantia" to "F",
        "Patreon" to "P",
        "Pawchive" to "Pw",
        "X" to "X",
        "微博" to "微",
        "Venera" to "V",
    )

fun availableSorts(state: GalleryState): Map<String, String> =
    when {
        state.route.kind == "authors" -> authorSorts
        state.route.kind == "files" -> workSorts.filterKeys { it.startsWith("name_") }
        else ->
            workSorts.filterKeys { key ->
                when {
                    key in listOf("rating_desc", "favorite_desc") ->
                        state.people.account != null &&
                            state.filters.selectedPlatforms.size < 2 &&
                            (key != "favorite_desc" ||
                                state.route.kind in listOf("favorites", "collection"))
                    key in listOf("bookmarks_desc", "views_desc", "likes_desc") ->
                        !state.filters.mixed &&
                            key.substringBefore('_') in state.filters.options.metrics
                    else -> true
                }
            }
    }
