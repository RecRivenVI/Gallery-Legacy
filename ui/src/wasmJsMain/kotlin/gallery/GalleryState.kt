package gallery

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*

@Stable
class GalleryState(val scope: CoroutineScope) {
    internal val videoPreferences = VideoPreferencesStore()
    internal var showPixivAI by mutableStateOf(stored("gallery_pixiv_ai") in listOf("all", "1"))
        private set

    internal fun choosePixivAI(show: Boolean) {
        if (showPixivAI == show) return
        showPixivAI = show
        saveStored("gallery_pixiv_ai", if (show) "all" else "0")
        if (route.kind !in listOf("files", "pages", "authors", "collections")) {
            if (route.page == 1) reload()
            else navigate(route.copy(page = 1), replace = true, keepPanel = true)
        }
    }

    internal var preferences =
        try {
            json.decodeFromString<PreferencesWire>(
                stored("gallery_canvas_preferences").ifEmpty { "{}" }
            )
        } catch (_: IllegalArgumentException) {
            PreferencesWire()
        }
    var route by mutableStateOf(routeFromBrowser())
    internal val history = GalleryHistory(this)
    internal val rows = GalleryRows(this)
    val search = GallerySearch(this)
    val people = GalleryPeople(this)
    val filters = GalleryFilters(this)
    var authorPage by mutableStateOf<AuthorPageWire?>(null)
    var recordHistory by mutableStateOf(preferences.history)
    internal var mangaEnabled by mutableStateOf(stored("gallery_manga_enabled") == "1")
        private set

    internal fun enableManga(enabled: Boolean) {
        mangaEnabled = enabled
        saveStored("gallery_manga_enabled", if (enabled) "1" else "0")
        viewer?.let { it.reading.configureMode(it.work) }
    }

    var mangaDefault by mutableStateOf(preferences.mangaDefault)
    val pageBand = androidx.compose.animation.core.Animatable(0f)
    var pageBandInitialized = false
    var pageDirection by mutableIntStateOf(0)
    var sources by mutableStateOf<List<PlatformSummaryWire>>(emptyList())
    var roots by mutableStateOf<List<FileRootWire>>(emptyList())
    var items by mutableStateOf<List<ContentItem>>(emptyList())
    var heading by mutableStateOf<ContentItem?>(null)
    var total by mutableLongStateOf(0)
    var authorTotal by mutableLongStateOf(0)
    var workTotal by mutableLongStateOf(0)
    var totalPages by mutableIntStateOf(0)
    internal var loadedRoute by mutableStateOf<Route?>(null)
        private set

    internal var retainedCards by mutableStateOf(emptySet<String>())
        private set

    var loading by mutableStateOf(true)
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
        private set

    private var noticeJob: Job? = null

    internal fun notifyProblem(message: String) {
        noticeJob?.cancel()
        notice = message
        noticeJob = scope.launch {
            delay(4500)
            notice = ""
        }
    }

    var incomplete by mutableStateOf(false)
    var connected by mutableStateOf(false)
    var updatedAt by mutableStateOf(0L)
    var scanProgress by mutableStateOf(ScanProgressWire())
    var scanRunning by mutableStateOf(false)
    var autoRefresh by mutableStateOf(preferences.autoRefresh)
    internal var pendingAutomaticRefresh = false
    var newContent by mutableStateOf(false)
    var newCount by mutableLongStateOf(0)
    private val updates = CollectionUpdates()
    var theme by mutableStateOf(stored("gallery_theme").ifEmpty { "system" })
    var expanded by
        mutableStateOf(
            stored("gallery_canvas_sidebar").ifEmpty { if (coarsePointer()) "0" else "1" } != "0" &&
                browserWidth() >= 1100
        )
    var drawer by mutableStateOf(false)
    var panel by mutableStateOf("")
    var size by mutableIntStateOf(preferences.size.coerceIn(0, 5))
    var ratio by
        mutableStateOf(
            mapOf(
                "square" to "1:1",
                "landscape" to "4:3",
                "portrait" to "3:4",
                "wide" to "16:9",
                "tall" to "9:16",
            )[preferences.aspect] ?: "1:1"
        )
    var privacy by mutableStateOf(preferences.privacy)
    var hideEmpty by mutableStateOf(preferences.hideEmpty)
    var hideAvatars by mutableStateOf(preferences.hideAuthorAvatar)
    var reduceMotion by mutableStateOf(preferences.reduced || reducedMotion())
    var background by mutableStateOf("")
    var backgroundWork by mutableStateOf(preferences.background?.work.orEmpty())
    var dim by mutableFloatStateOf(preferences.dim.coerceIn(.5f, .9f))
    var splitEnabled by mutableStateOf(false)
    var viewer by mutableStateOf<ViewerState?>(null)
    val cardBounds = mutableMapOf<String, Rect>()
    var panelAnchor by mutableStateOf<Rect?>(null)
    var searchRect by mutableStateOf(Rect.Zero)
    var showCardTags by mutableStateOf(stored("gallery_card_tags") == "1")
    var tagRail by mutableStateOf(stored("gallery_tag_rail") == "1")
    var tagQuery by mutableStateOf("")
    var tags by mutableStateOf<List<TagWire>>(emptyList())
    var tagCursor by mutableStateOf("")
    var tagError by mutableStateOf("")
    var tagsLoading by mutableStateOf(false)
    private var loadingJob: Job? = null
    private var refreshJob: Job? = null
    private var requestId = 0

    internal suspend fun awaitResults() {
        snapshotFlow { loading }.first { !it }
    }

    private var tagJob: Job? = null
    private var openJob: Job? = null
    val dark
        get() = theme == "dark" || (theme == "system" && systemDark())

    internal val pagerVisible: Boolean
        get() =
            error.isEmpty() &&
                items.isNotEmpty() &&
                totalPages > 1 &&
                loadedRoute?.copy(page = route.page) == route

    init {
        route = routeAt(currentHash())
    }

    internal fun routeAt(hash: String): Route {
        val parsed = routeFromBrowser(hash)
        if (hash.contains("pageSize=")) return parsed
        return parsed.copy(pageSize = preferences.pageSize.takeIf { it in pageSizes } ?: 48)
    }

    internal fun restoreLocation(hash: String) {
        val next = routeAt(hash)
        panel = ""
        drawer = false
        openJob?.cancel()
        search.sync(next)
        if (next != route) {
            viewer = null
            changeRoute(next)
        }
        restoreViewer(hash)
    }

    fun navigate(
        next: Route,
        replace: Boolean = false,
        closeViewer: Boolean = true,
        keepPanel: Boolean = false,
        fromSearch: Boolean = false,
    ) {
        openJob?.cancel()
        drawer = false
        if (!keepPanel) panel = ""
        if (next == route && error.isEmpty()) {
            if (closeViewer) viewer?.close()
            return
        }
        if (closeViewer) {
            history.enter(next, replace || next == route)
            viewer = null
        }
        search.sync(next, continueSearch = fromSearch)
        changeRoute(next)
        if (!closeViewer) viewer?.updateLink()
    }

    private fun changeRoute(next: Route) {
        pageDirection =
            if (next.copy(page = route.page) == route && next.page != route.page) {
                if (next.page > route.page) 1 else -1
            } else 0
        notice = ""
        if (route.path != next.path) {
            tagJob?.cancel()
            tags = emptyList()
            tagQuery = ""
            tagCursor = ""
            tagError = ""
            tagsLoading = false
        }
        route = next
        load(navigation = true)
    }

    suspend fun refreshSources() {
        val before = route
        val previousEmpty = hideEmpty
        people.refresh(apply = true)
        val preferenceResize = before != route && before.copy(pageSize = route.pageSize) == route
        if (preferenceResize || previousEmpty != hideEmpty) reload()
        val a = scope.async { readApi<PageWire<PlatformSummaryWire>>("platforms") }
        val b = scope.async { readApi<PageWire<FileRootWire>>("file-roots") }
        val c = scope.async { readApi<ServiceStatusWire>("status") }
        sources = a.await().items
        roots = b.await().items
        val status = c.await()
        connected = true
        updatedAt = status.scan?.finishedAtMs ?: 0L
        if (updatedAt == 0L)
            updatedAt =
                status.generations.find { it.id == status.loadedGenerationId }?.createdAtMs ?: 0L
        if (people.account == null) restoreBackground()
    }

    fun reload() {
        rows.invalidate()
        load(navigation = false)
    }

    // In-flight results and speculative pages belong to the previous identity.
    internal fun changingAccount() {
        rows.invalidate()
        requestId++
        loadingJob?.cancel()
        refreshJob?.cancel()
        openJob?.cancel()
        loading = false
        clearResults()
    }

    private fun clearResults() {
        loadedRoute = null
        authorPage = null
        heading = null
        workTotal = 0
        authorTotal = 0
        total = 0
        totalPages = 0
        items = emptyList()
        retainedCards = emptySet()
        incomplete = false
    }

    private fun load(navigation: Boolean) {
        filters.commit(route.query)
        if (panel == "filters") filters.loadOptions()
        val current = ++requestId
        refreshJob?.cancel()
        loadingJob?.cancel()
        loading = true
        error = ""
        newCount = 0
        newContent = false
        pendingAutomaticRefresh = false
        var requested = route
        if (loadedRoute?.path != requested.path || !requested.valid || !requested.validFilter)
            clearResults()
        loadingJob = scope.launch {
            if (!requested.valid || !requested.validFilter) {
                loading = false
                return@launch
            }
            try {
                var data = rows.read(requested, navigation)
                ensureActive()
                if (route != requested) return@launch
                val last = data.totalPages.coerceAtLeast(1)
                if (requested.page > last) {
                    requested = requested.copy(page = last)
                    route = requested
                    search.sync(requested)
                    val suffix =
                        currentHash()
                            .substringAfter('?', "")
                            .split('&')
                            .filter { it.substringBefore('=') in setOf("view", "media", "index") }
                            .joinToString("") { "&" + it }
                    replaceCurrentHash(routeHash(requested) + suffix)
                    data = rows.read(requested, navigation)
                    ensureActive()
                    if (route != requested) return@launch
                }
                val prior = loadedRoute
                retainedCards = items.mapTo(mutableSetOf(), ::itemKey)
                items = data.items
                total = data.total
                totalPages = data.totalPages
                loadedRoute = requested
                heading = data.heading
                authorPage = data.authorInfo
                incomplete = data.incomplete
                if (prior != null && prior != requested) {
                    // Request the position before the grid measures the new data.
                    history.grid?.let { grid ->
                        val (index, offset) = history.position()
                        // Even a request for (0, 0) matters. Otherwise LazyGrid
                        // follows the old first key to its new sorted position.
                        grid.requestScrollToItem(index, offset)
                    }
                }
                val source = sources.find { it.id == decode(requested.platform) }
                workTotal = if (requested.kind != "authors") total else source?.works ?: 0
                if (requested.kind == "authors") authorTotal = total
                else if (prior?.query != requested.query || prior.filters != requested.filters)
                    authorTotal = 0
                connected = true
                loading = false
                if (
                    requested.kind in listOf("works", "authors") &&
                        requested.filters.isEmpty() &&
                        requested.tag.isEmpty() &&
                        requested.mediaType == "all" &&
                        (requested.kind == "works" ||
                            source == null ||
                            requested.query.isNotEmpty())
                ) {
                    val opposite = if (requested.kind == "authors") "works" else "authors"
                    val count =
                        try {
                            rows.oppositeCount(requested, opposite)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            return@launch
                        }
                    ensureActive()
                    if (opposite == "works") workTotal = count else authorTotal = count
                }
                connected = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message.orEmpty()
                connected = false
            } finally {
                if (current == requestId) loading = false
            }
        }
    }

    internal fun cancelPendingOpen() {
        openJob?.cancel()
        openJob = null
    }

    fun open(item: ContentItem) {
        if (loading && loadedRoute != route) return
        if (item.isFolder || item.isAuthor) {
            navigate(Route(item.stableId, pageSize = route.pageSize))
            return
        }
        val selectedRoute = route
        val origin = cardBounds[itemKey(item)]
        openJob?.cancel()
        openJob = scope.launch {
            try {
                val work =
                    if (item.isFile) item.work.copy(media = listOfNotNull(item.cover))
                    else resolveWork(item.stableId)
                ensureActive()
                if (route != selectedRoute) return@launch
                val index =
                    if (route.kind in listOf("history", "continue"))
                        ((work.personal?.page ?: 1) - 1).coerceAtLeast(0)
                    else item.pageIndex
                val existing = viewer
                if (existing != null && existing.split && !existing.closing) {
                    existing.changeWork(work, index)
                    existing.closing = false
                    existing.updateLink()
                    return@launch
                }
                history.show(work, index, replace = existing != null && !existing.closing)
                viewer =
                    ViewerState(
                        this@GalleryState,
                        work,
                        index,
                        splitEnabled && browserWidth() >= 1280 && !coarsePointer(),
                        origin,
                        item.cover,
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notifyProblem("无法打开作品，" + humanError(e.message.orEmpty()))
            }
        }
    }

    fun loadTags(append: Boolean = false) {
        if (append && tagsLoading) return
        tagJob?.cancel()
        tagsLoading = true
        tagError = ""
        if (!append) {
            tags = emptyList()
            tagCursor = ""
        }
        tagJob = scope.launch {
            try {
                if (tagQuery.isNotBlank() && !append) delay(160)
                val result =
                    readApi<PageWire<TagWire>>(
                        "tags",
                        mapOf(
                            "platforms" to
                                if (route.personalView) null
                                else filters.selectedPlatforms.joinToString(","),
                            "q" to tagQuery,
                            "pageSize" to 40,
                            "cursor" to if (append) tagCursor else null,
                        ),
                    )
                ensureActive()
                tags = ((if (append) tags else emptyList()) + result.items).distinctBy { it.label }
                tagCursor = result.cursor.orEmpty()
                tagError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tagError = "标签加载失败：" + humanError(e.message.orEmpty())
            } finally {
                if (isActive) tagsLoading = false
            }
        }
    }

    fun changedStatus(raw: String) {
        val data = json.decodeFromString<ApiEnvelopeWire<ServiceStatusWire>>(raw).data ?: return
        scanProgress = data.scan?.progress ?: ScanProgressWire()
        scanRunning = data.scan?.running == true
        val counters = data.platforms.associateBy { it.id }
        sources = sources.map { source ->
            counters[source.id]?.let { source.copy(works = it.works) } ?: source
        }
        val finish = data.scan?.finishedAtMs ?: 0L
        if (finish > 0) updatedAt = finish
        val (changed, added) = updates.receive(data, decode(route.platform))
        if (changed) {
            rows.invalidate()
            newContent = true
            newCount += added
            pendingAutomaticRefresh = true
        }
        connected = true
    }

    fun restoreViewer(hash: String = currentHash()) {
        val values =
            json.decodeFromString<Map<String, String>>(
                parseParameters(hash.substringAfter('?', ""))
            )
        val selectedMedia = values["media"].orEmpty()
        val path =
            values["view"].orEmpty().ifEmpty {
                if (selectedMedia.isNotEmpty() && route.kind in listOf("pages", "files")) route.path
                else ""
            }
        if (path.isEmpty()) {
            openJob?.cancel()
            viewer?.beginClose(fromBrowser = true)
            return
        }
        if (viewer?.work?.stableId == path) {
            viewer?.closing = false
            viewer?.selectPage(
                requestedMediaPage(viewer!!.work, values)
                    .coerceIn(
                        0,
                        (viewer!!.media.size - 1).coerceAtLeast(0),
                    )
            )
            return
        }
        viewer = null
        openJob?.cancel()
        openJob = scope.launch {
            try {
                awaitResults()
                if (loadedRoute != route || error.isNotEmpty()) return@launch
                val selectedPath =
                    if (route.kind == "files" && selectedMedia.isNotEmpty())
                        path.trimEnd('/') +
                            "/" +
                            selectedMedia.split('/').joinToString("/") { encode(it) }
                    else path
                val file = items.find { it.isFile && it.stableId == selectedPath }
                val work =
                    (if (file != null) file.work.copy(media = listOfNotNull(file.cover))
                    else resolveWork(path))
                ensureActive()
                viewer =
                    ViewerState(
                        this@GalleryState,
                        work,
                        requestedMediaPage(work, values),
                        false,
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notifyProblem("无法打开作品，" + humanError(e.message.orEmpty()))
                history.close()
            }
        }
    }

    fun refreshVisible() {
        val requested = route
        if (loading || refreshJob?.isActive == true) {
            pendingAutomaticRefresh = true
            return
        }
        rows.invalidate()
        refreshJob = scope.launch {
            try {
                val data = rows.read(requested, navigation = false)
                ensureActive()
                if (route == requested) {
                    items = data.items
                    total = data.total
                    totalPages = data.totalPages
                    heading = data.heading
                    authorPage = data.authorInfo
                    incomplete = data.incomplete
                    if (requested.kind == "authors") authorTotal = total else workTotal = total
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pendingAutomaticRefresh = true
                connected = false
            }
        }
    }
}
