package gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*

internal val Route.supportsTags: Boolean
    get() = kind in listOf("works", "author", "favorites", "collection", "history", "continue")

@Composable
fun GalleryHeader(state: GalleryState, narrow: Boolean, width: Int, canDock: Boolean) {
    val p = LocalPalette.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val route = state.route
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 760.dp
        val phone = maxWidth < 570.dp
        val padding = if (phone) 12.dp else 22.dp
        val searching = phone && state.search.expanded
        val searchable = route.kind != "collections"
        val hasMedia = route.kind !in listOf("authors", "collections")
        val hasSort = route.kind !in listOf("pages", "collections")
        val showRatio = maxWidth >= 1000.dp
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .height(if (phone) 54.dp else Metrics.header.dp)
                    .padding(horizontal = padding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (phone) 2.dp else 8.dp),
            ) {
                if (searching)
                    IconAction("left", "收起搜索") {
                        state.search.submit()
                        focus.clearFocus()
                        state.search.expanded = false
                    }
                else {
                    if (narrow) IconAction("menu", "展开侧边栏") { state.drawer = true }
                    if (route.parent != null)
                        IconAction("left", "返回上一级", onClick = state.history::up)
                    ScopeTitle(state, Modifier.weight(1f), phone)
                }
                if (searchable) {
                    if (!phone || searching) {
                        GallerySearchField(
                            state,
                            phone,
                            if (phone) Modifier.weight(1f)
                            else
                                Modifier.width(
                                    (this@BoxWithConstraints.maxWidth * .5f).coerceIn(
                                        256.dp,
                                        540.dp,
                                    )
                                ),
                        )
                    } else IconAction("search", "搜索") { state.search.focus() }
                }
                if (!searching) {
                    if (width >= 1280 && !coarsePointer() && !compact)
                        IconAction("panel", "分栏", selected = state.splitEnabled) {
                            state.splitEnabled = !state.splitEnabled
                        }
                    if (route.kind != "collections")
                        AnchoredAction(state, "", "gallery", "显示选项") { state.panel = "display" }
                    IconAction("settings", "设置") { state.panel = "settings" }
                }
            }
            Row(
                Modifier.fillMaxWidth().height(Metrics.toolbar.dp).padding(horizontal = padding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (phone) 2.dp else 9.dp),
            ) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (phone) 12.dp else 22.dp),
                ) {
                    when {
                        route.personalView -> PersonalNavigation(state)
                        route.kind in listOf("works", "authors") -> BrowseTabs(state, phone)
                        route.kind == "pages" ->
                            Label("共 " + resultNumber(state, state.total) + " 页", color = p.muted)
                        route.kind == "author" ->
                            Label("作品 " + resultNumber(state, state.total), bold = true, size = 15)
                        route.kind == "files" ->
                            Label("文件 " + resultNumber(state, state.total), color = p.muted)
                    }
                    if (!compact && hasMedia) MediaKinds(state)
                }
                if (route.supportsTags) {
                    AnchoredAction(state, "标签", selected = canDock && state.tagRail) {
                        if (canDock) {
                            state.tagRail = !state.tagRail
                            saveStored("gallery_tag_rail", if (state.tagRail) "1" else "0")
                        } else {
                            state.filters.beginSession()
                            state.panel = "tag-tools"
                        }
                    }
                    AnchoredAction(
                        state,
                        "筛选" + if (state.filters.count > 0) " " + state.filters.count else "",
                        icon = if (phone) null else "filter",
                        selected = state.filters.count > 0,
                    ) {
                        state.filters.open()
                    }
                }
                if (hasSort && (!compact || !hasMedia)) SortMenuButton(state)
                if (
                    showRatio && state.size != 0 && route.kind !in listOf("authors", "collections")
                ) {
                    Box(Modifier.height(18.dp).width(1.dp).background(p.divider))
                    AnchoredAction(state, state.ratio + " ▾") { state.panel = "ratio" }
                }
            }
            if (compact && hasMedia) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = padding, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MediaKinds(state)
                    if (hasSort) SortMenuButton(state)
                }
            }
        }
    }
}

@Composable
private fun ScopeTitle(state: GalleryState, modifier: Modifier, phone: Boolean) {
    val route = state.route
    if (route.kind == "files") {
        val parts = route.path.split('/').drop(2)
        Row(
            modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            parts.forEachIndexed { index, part ->
                val name =
                    if (index == 0) state.roots.find { it.id == part }?.name ?: part
                    else decode(part)
                if (index == parts.lastIndex)
                    Label(name, size = if (phone) 16 else 19, bold = true, maxLines = 1)
                else if (!phone) {
                    Action(name) {
                        state.navigate(
                            Route(
                                "/f/" + parts.take(index + 1).joinToString("/"),
                                pageSize = route.pageSize,
                            )
                        )
                    }
                    Fluent("right", color = LocalPalette.current.faint, size = 12)
                }
            }
        }
        return
    }
    val text =
        when {
            route.kind == "author" -> decode(route.platform) + "  /  作者"
            state.heading != null -> title(state.heading!!)
            route.personalView -> personalTitle(route.kind, state)
            state.filters.selectedPlatforms.size > 1 -> "跨平台搜索"
            route.filters.containsKey("series") -> "系列作品"
            else -> state.filters.selectedPlatforms.firstOrNull() ?: decode(route.platform)
        }
    Label(text, modifier, size = if (phone) 18 else 23, bold = true, maxLines = 1)
}

private fun resultNumber(state: GalleryState, count: Long) =
    if (state.loading && state.loadedRoute?.copy(page = state.route.page) != state.route) "…"
    else grouped(count)

@Composable
private fun BrowseTabs(state: GalleryState, phone: Boolean) {
    val route = state.route
    val authors = route.kind == "authors"
    val terms = state.filters.routeTerms
    val searchable = setOf("any", "author", "user", "uid")
    val byAuthor = terms.any { it.field in searchable }
    val showAuthorCount =
        route.tag.isEmpty() &&
            route.mediaType == "all" &&
            state.filters.count == 0 &&
            terms.all { it.field in searchable || it.field == "platform" }
    ScopeTab("作品", if (phone) null else resultNumber(state, state.workTotal), !authors) {
        if (authors)
            state.navigate(
                route.copy(path = "/@all/" + route.platform, sort = "date_desc", page = 1)
            )
    }
    ScopeTab(
        "作者",
        if (phone || !showAuthorCount) null else resultNumber(state, state.authorTotal),
        authors,
    ) {
        if (!authors)
            state.navigate(
                Route(
                    path =
                        "/@authors/" +
                            if (byAuthor) route.platform
                            else encode(state.filters.selectedPlatforms.first()),
                    query =
                        terms
                            .filter { it.field in searchable || it.field == "platform" && byAuthor }
                            .joinToString(" ") { it.raw },
                    pageSize = route.pageSize,
                    filters =
                        if (byAuthor) route.filters.filterKeys { it == "platforms" }
                        else emptyMap(),
                )
            )
    }
}

@Composable
private fun ScopeTab(name: String, count: String?, active: Boolean, click: () -> Unit) {
    val p = LocalPalette.current
    val label = if (count == null) name else name + " " + count
    Box(
        Modifier.height(Metrics.toolbar.dp)
            .widthIn(min = 40.dp)
            .keyboardFocus()
            .clickable(role = Role.Button, onClick = click)
            .semantics {
                contentDescription = label
                selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Label(
                name,
                size = 16,
                bold = active,
                color = if (active) p.fg else p.muted,
                maxLines = 1,
            )
            if (count != null)
                Label(count, color = if (active) p.info else p.faint, size = 12, maxLines = 1)
        }
        if (active)
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .height(3.dp)
                    .width(24.dp)
                    .background(p.accent, GalleryShape(2.dp))
            )
    }
}

@Composable
private fun MediaKinds(state: GalleryState) {
    Segment(listOf("全部", "图片", "动图", "视频"), protocolMediaFilters.indexOf(state.route.mediaType)) {
        if (state.route.mediaType != protocolMediaFilters[it])
            state.navigate(
                state.route
                    .copy(mediaType = protocolMediaFilters[it], page = 1)
                    .withSearchScope(state.filters.routeTerms)
            )
    }
}

@Composable
private fun SortMenuButton(state: GalleryState) {
    val sorts = if (state.route.kind == "authors") authorSorts else workSorts
    val label = sorts[state.route.sort].orEmpty()
    val text =
        if (sorts.values.count { it == label } == 2) directionalSortLabel(label, state.route.sort)
        else label + " ▾"
    AnchoredAction(state, text) {
        state.panel = "sort"
        if (!state.filters.mixed && state.route.kind !in listOf("authors", "files"))
            state.filters.loadOptions()
    }
}

internal fun directionalSortLabel(label: String, sort: String) =
    label + if (sort.endsWith("_asc")) " ▴" else " ▾"

@Composable
internal fun AnchoredAction(
    state: GalleryState,
    text: String,
    icon: String? = null,
    description: String = text,
    selected: Boolean? = null,
    onClick: () -> Unit,
) {
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val anchor = Modifier.onGloballyPositioned { bounds = it.boundsInWindow() }
    val click = {
        state.panelAnchor = bounds
        onClick()
    }
    if (text.isEmpty() && icon != null)
        IconAction(icon, description, anchor, selected = selected, onClick = click)
    else
        Action(
            text,
            icon = icon,
            modifier = anchor,
            description = description,
            selected = selected,
            onClick = click,
        )
}
