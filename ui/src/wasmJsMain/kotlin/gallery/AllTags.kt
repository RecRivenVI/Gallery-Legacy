package gallery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

private const val pageSize = 80
private const val ahead = 12

/** Only the visible area and nearby pages need labels in browser memory. */
@Composable
internal fun AllTags(state: GalleryState, platforms: List<String>, modifier: Modifier) {
    val p = LocalPalette.current
    val scope =
        when (platforms.size) {
            0 -> "全部平台"
            1 -> platforms.first()
            else -> "${platforms.size} 个平台"
        }
    val choices =
        remember(state.route, state.filters.routeTerms) {
            state.route.tagChoices(state.filters.routeTerms)
        }
    val list = rememberLazyListState()
    val pages = remember { mutableStateMapOf<Int, List<TagWire>>() }
    var total by remember { mutableStateOf<Long?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(retry, state.updatedAt) {
        var revision: Long? = null
        pages.clear()
        error = ""

        suspend fun fetch(visible: IntRange) {
            for (index in visible) {
                if (index in pages) continue
                if (pages.isNotEmpty() && index.toLong() * pageSize >= (total ?: 0L)) break
                val result =
                    readApi<PageWire<TagWire>>(
                        "tags",
                        mapOf(
                            "platforms" to platforms.joinToString(","),
                            "sort" to "posts_desc",
                            "page" to index + 1,
                            "pageSize" to pageSize,
                            "rev" to revision,
                        ),
                    )
                ensureActive()
                revision = result.revision
                total = result.total
                pages[index] = result.items
            }
            pages.keys.toList().forEach {
                if (it !in (visible.first - 1)..(visible.last + 1)) pages.remove(it)
            }
        }

        try {
            snapshotFlow {
                val first = list.firstVisibleItemIndex
                val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: first
                ((first - ahead).coerceAtLeast(0) / pageSize)..((last + ahead) / pageSize)
            }
                .collect { visible ->
                    try {
                        fetch(visible)
                    } catch (e: IllegalStateException) {
                        if (e.message != "CONTENT_CHANGED") throw e
                        // Keep the scroll position, but do not splice two revisions.
                        // Retry once, even if a scan is still committing in batches.
                        pages.clear()
                        revision = null
                        fetch(visible)
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = humanError(e.message.orEmpty())
        }
    }
    Label(
        total?.let { "$scope · 共 ${grouped(it)} 个标签" } ?: scope,
        color = p.faint,
        size = 12,
        maxLines = 1,
    )
    TagLegend(ranked = true)
    when {
        error.isNotEmpty() -> ErrorNotice(error) { retry++ }
        total == null -> Label("正在加载标签…", color = p.faint)
        total == 0L -> Label("暂无标签", color = p.muted)
        else ->
            LazyColumn(modifier, state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(total!!.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) { index ->
                    val tag = pages[index / pageSize]?.getOrNull(index % pageSize)
                    if (tag == null) {
                        Box(Modifier.fillMaxWidth().height(if (coarsePointer()) 44.dp else 34.dp)) {
                            Skeleton(
                                Modifier.padding(start = 68.dp, top = 10.dp)
                                    .width(86.dp)
                                    .height(14.dp)
                            )
                        }
                    } else TagRow(state, tag, choices.choiceFor(tag.label))
                }
            }
    }
}
