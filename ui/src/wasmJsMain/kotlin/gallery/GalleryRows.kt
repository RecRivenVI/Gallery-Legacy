package gallery

import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.*

// Keep at most one speculative page. Navigation can take over the in-flight
// request. A changed account, mutation or scan immediately discards it.
internal class GalleryRows(private val gallery: GalleryState) {
    private class Next(
        val route: Route,
        val page: Deferred<ContentPage?>,
        val started: TimeMark = TimeSource.Monotonic.markNow(),
    )

    private var ahead: Next? = null
    private var counter: Pair<Route, Long>? = null

    fun invalidate() {
        ahead?.page?.cancel()
        ahead = null
        counter = null
    }

    suspend fun read(route: Route, navigation: Boolean): ContentPage {
        val next = ahead
        ahead = null
        if (next != null) {
            if (
                navigation && next.route == route && next.started.elapsedNow().inWholeSeconds < 15
            ) {
                try {
                    next.page.await()?.let {
                        return it
                    }
                } finally {
                    if (!next.page.isCompleted) next.page.cancel()
                }
            } else next.page.cancel()
        }
        return gallery.readRows(
            route,
            reuseAuthor = navigation && route.path == gallery.loadedRoute?.path,
        )
    }

    suspend fun prefetch() {
        val current = gallery.route
        if (
            current.kind !in listOf("works", "author") ||
                current.page >= gallery.totalPages ||
                gallery.loading ||
                gallery.loadedRoute != current ||
                gallery.scanRunning ||
                gallery.error.isNotEmpty() ||
                gallery.newContent
        )
            return
        val target = current.copy(page = current.page + 1)
        if (ahead?.route == target) return
        ahead?.page?.cancel()
        val next =
            Next(
                target,
                gallery.scope.async {
                    try {
                        gallery.readRows(target, reuseAuthor = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                },
            )
        ahead = next
        val page = next.page.await() ?: return
        if (next !== ahead || gallery.route != current) return
        coroutineScope {
            for (item in page.items.take(6)) {
                val url = item.cover?.thumbnailUrl ?: continue
                launch {
                    try {
                        prefetchImage(url)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Only an on-screen thumbnail can report a load failure.
                    }
                }
            }
        }
    }

    suspend fun oppositeCount(route: Route, opposite: String): Long {
        val lookup =
            route.copy(
                page = 1,
                pageSize = 1,
                sort = if (opposite == "authors") "latest_desc" else "date_desc",
            )
        counter
            ?.takeIf { it.first == lookup }
            ?.let {
                return it.second
            }
        val params = gallery.parameters(lookup, opposite)
        val count =
            if (opposite == "authors") readApi<PageWire<AuthorSummaryWire>>(opposite, params).total
            else readApi<PageWire<WorkSummaryWire>>(opposite, params).total
        currentCoroutineContext().ensureActive()
        if (gallery.route == route) counter = lookup to count
        return count
    }

    private fun GalleryState.parameters(r: Route, kind: String = r.kind): Map<String, Any?> =
        buildMap {
            if (!r.personalView && r.filters["linkedAuthor"].isNullOrEmpty())
                put("platform", decode(r.platform))
            if (kind == "works") {
                putAll(r.filters)
                if (
                    !showPixivAI &&
                        (r.personalView ||
                            r.filters.containsKey("platforms") ||
                            r.filters.containsKey("linkedAuthor") ||
                            decode(r.platform) == "pixiv")
                )
                    put("ai", "0")
            } else r.filters["platforms"]?.let { put("platforms", it) }
            if (r.kind in listOf("favorites", "history", "continue")) put("my", r.kind)
            if (r.kind == "collection") put("collection", r.path.substringAfterLast('/'))
            put("q", r.query)
            put(
                "sort",
                if (kind == "authors" && r.sort !in authorSorts) "latest_desc"
                else if (kind == "works" && r.sort !in workSorts) "date_desc" else r.sort,
            )
            put("page", r.page)
            put("pageSize", r.pageSize)
            if (kind == "works") {
                put("tag", r.tag)
                put("mediaType", r.mediaType)
                put("hideEmpty", if (hideEmpty) 1 else 0)
            }
        }

    private suspend fun GalleryState.readRows(r: Route, reuseAuthor: Boolean = false): ContentPage {
        if (r.kind == "files") {
            val parts = r.path.split('/')
            val dir = parts.drop(3).joinToString("/") { decode(it) }
            val response =
                readApi<PageWire<FileEntryWire>>(
                    if (r.query.isEmpty()) "files" else "file-search",
                    mapOf(
                        "root" to parts[2],
                        "path" to dir,
                        "q" to r.query,
                        "page" to r.page,
                        "pageSize" to r.pageSize,
                        "mediaType" to r.mediaType,
                        "order" to if (r.sort == "name_desc") "desc" else "asc",
                    ),
                )
            val rows =
                response.items.map { f ->
                    val stable =
                        "/f/" +
                            parts[2] +
                            "/" +
                            f.relativePath
                                .ifEmpty { f.name }
                                .split('/')
                                .joinToString("/") { encode(it) }
                    val folder = f.type == "directory"
                    val cover =
                        if (folder) null
                        else
                            MediaSummaryWire(
                                fileName = f.name,
                                relativePath = f.relativePath,
                                type = f.type,
                                size = f.size,
                                url = f.url,
                                thumbnailUrl = f.thumbnailUrl,
                                width = f.width,
                                height = f.height,
                                thumbHash = f.thumbHash,
                                animated = f.animated,
                                defaultVisible = true,
                            )
                    ContentItem(
                        work =
                            WorkSummaryWire(
                                stableId = stable,
                                title = f.name,
                                cover = cover,
                                media = listOfNotNull(cover),
                            ),
                        folder = folder,
                        file = !folder,
                    )
                }
            return ContentPage(
                rows,
                response.total,
                response.totalPages,
                incomplete = response.complete == false || response.truncated,
            )
        }
        if (r.kind == "collections") {
            people.refresh()
            return ContentPage(emptyList(), people.collections.size.toLong(), 1)
        }
        if (r.kind == "pages") {
            val work = resolveWork(r.path)
            val needle = r.query.trim()
            val media =
                visibleMedia(work).withIndex().filter { (_, media) ->
                    (r.mediaType == "all" || media.type == r.mediaType) &&
                        media.fileName.contains(needle, ignoreCase = true)
                }
            return ContentPage(
                media.drop((r.page - 1) * r.pageSize).take(r.pageSize).map { (index, m) ->
                    ContentItem(
                        work.copy(cover = m, title = m.fileName, tags = emptyList()),
                        pageIndex = index,
                        key = work.stableId + m.relativePath,
                    )
                },
                media.size.toLong(),
                (media.size + r.pageSize - 1) / r.pageSize,
                ContentItem(work),
            )
        }
        if (r.kind == "author") {
            val cached = authorPage?.takeIf { reuseAuthor && it.author.stableId == r.path }
            val author = cached?.author ?: resolveAuthor(r.path)
            val info = cached ?: readApi<AuthorPageWire>("author-pages/" + author.id)
            val response =
                readApi<PageWire<WorkSummaryWire>>(
                    "works",
                    parameters(r, "works") +
                        if (r.filters["linkedAuthor"].isNullOrEmpty()) mapOf("author" to author.id)
                        else emptyMap(),
                )
            return ContentPage(
                response.items.map { ContentItem(it) },
                response.total,
                response.totalPages,
                authorItem(author),
                authorInfo = info,
            )
        }
        if (r.kind != "authors") {
            val response = readApi<PageWire<WorkSummaryWire>>("works", parameters(r, "works"))
            return ContentPage(
                response.items.map { ContentItem(it) },
                response.total,
                response.totalPages,
            )
        }
        val response = readApi<PageWire<AuthorSummaryWire>>("authors", parameters(r))
        val rows = response.items.map { authorItem(it, listOfNotNull(it.cover)) }
        return ContentPage(rows, response.total, response.totalPages)
    }
}
