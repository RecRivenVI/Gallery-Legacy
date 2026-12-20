package gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*

@Composable
internal fun TagRail(state: GalleryState) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxHeight().width(1.dp).background(p.edge))
    Column(
        Modifier.width(258.dp).fillMaxHeight().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TagTools(state, docked = true)
    }
}

private enum class TagTab(val title: String) {
    Page("本页标签"),
    All("所有标签"),
    Search("查找标签"),
}

@Composable
internal fun ColumnScope.TagTools(state: GalleryState, docked: Boolean) {
    val p = LocalPalette.current
    var tab by remember(state.route.path) { mutableStateOf(TagTab.Page) }
    val catalog = tab == TagTab.Search
    val targets = state.filters.selectedPlatforms
    LaunchedEffect(catalog, targets, state.route.personalView) {
        if (catalog) state.loadTags()
    }
    if (docked)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("标签", Modifier.weight(1f), size = 17, bold = true)
            IconAction("close", "收起标签") {
                state.tagRail = false
                saveStored("gallery_tag_rail", "0")
            }
        }
    Segment(TagTab.entries.map { it.title }, tab.ordinal) { tab = TagTab.entries[it] }
    val listModifier =
        Modifier.fillMaxWidth()
            .then(if (docked) Modifier.weight(1f) else Modifier.heightIn(max = 332.dp))
    if (tab == TagTab.All) {
        val scope = if (state.route.personalView) emptyList() else targets
        key(scope) { AllTags(state, scope, listModifier) }
        return
    }
    if (catalog)
        Field(
            state.tagQuery,
            {
                state.tagQuery = it
                state.loadTags()
            },
            "搜索标签",
            Modifier.fillMaxWidth(),
        )
    Label(
        if (catalog) "数字为所选平台的作品数" else "数字为本页作品数",
        color = p.faint,
        size = 12,
    )
    TagLegend()
    val tags =
        when {
            catalog -> state.tags
            state.loadedRoute != state.route -> emptyList()
            else -> remember(state.items) { pageTags(state.items) }
        }
    TagResults(
        state,
        tags,
        listModifier,
        catalog,
    )
}

@Composable
internal fun TagLegend(ranked: Boolean = false) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Label("＋ 包含", color = p.info, size = 12, bold = true)
        Label("− 排除", color = p.error, size = 12, bold = true)
        if (ranked) {
            Spacer(Modifier.weight(1f))
            Label("作品数 ↓", color = p.faint, size = 12)
        }
    }
}

@Composable
internal fun TagResults(
    state: GalleryState,
    tags: List<TagWire>,
    modifier: Modifier,
    catalogue: Boolean,
) {
    val p = LocalPalette.current
    val choices =
        remember(state.route, state.filters.routeTerms) {
            state.route.tagChoices(state.filters.routeTerms)
        }
    val rows =
        remember(catalogue, tags, choices) {
            if (catalogue) tags else choices.pinSelections(tags)
        }
    val list = rememberLazyListState()
    LaunchedEffect(
        catalogue,
        state.tagQuery,
        state.route.path,
        state.route.page,
        if (catalogue) null else choices,
    ) {
        list.scrollToItem(0)
    }
    LazyColumn(modifier, state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(rows, key = { it.label }) { tag ->
            TagRow(state, tag, choices.choiceFor(tag.label), !catalogue && state.loading)
        }
        if (catalogue && state.tagError.isNotEmpty())
            item {
                ErrorNotice(state.tagError) { state.loadTags() }
            }
        else if (catalogue && state.tagsLoading) item { Label("正在查找…", color = p.faint) }
        else if (!catalogue && state.loading && rows.isEmpty())
            item { Label("正在加载…", color = p.faint) }
        else if (rows.isEmpty())
            item {
                Label(if (!catalogue) "本页没有标签" else "没有匹配的标签", color = p.muted)
            }
        else if (catalogue && state.tagCursor.isNotEmpty())
            item {
                Action("更多", modifier = Modifier.fillMaxWidth(), centered = true) {
                    state.loadTags(true)
                }
            }
    }
}

@Composable
internal fun TagRow(
    state: GalleryState,
    tag: TagWire,
    choice: TagChoice,
    waiting: Boolean = false,
) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 34.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TagSign(tag.label, true, choice == TagChoice.Include) {
            state.filters.chooseTag(
                tag.label,
                if (choice == TagChoice.Include) TagChoice.None else TagChoice.Include,
            )
        }
        TagSign(tag.label, false, choice == TagChoice.Exclude) {
            state.filters.chooseTag(
                tag.label,
                if (choice == TagChoice.Exclude) TagChoice.None else TagChoice.Exclude,
            )
        }
        val ink =
            when (choice) {
                TagChoice.Include -> p.info
                TagChoice.Exclude -> p.error
                else -> p.fg2
            }
        Label(
            tag.label,
            Modifier.weight(1f)
                .keyboardFocus()
                .clickable(role = Role.Button) {
                    state.filters.chooseTag(
                        tag.label,
                        if (choice == TagChoice.Include) TagChoice.None else TagChoice.Include,
                    )
                }
                .padding(horizontal = 6.dp, vertical = 7.dp),
            color = ink,
            bold = choice != TagChoice.None,
            maxLines = 2,
        )
        Label(
            if (waiting) "…" else grouped(tag.workCount),
            color = p.faint,
            size = 12,
        )
    }
}

@Composable
private fun TagSign(label: String, include: Boolean, active: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val tone = if (include) p.info else p.error
    val name = (if (active) "移除" else "") + (if (include) "包含 " else "排除 ") + label
    Box(
        Modifier.size(if (coarsePointer()) 44.dp else 29.dp)
            .then(semanticControl("button", name, pressed = active))
            .keyboardFocus()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(2.dp)
            .background(if (active) tone else p.tint, GalleryShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(11.dp)) {
            val color = if (active) (if (p.dark) Color.Black else Color.White) else tone
            val w = 1.6.dp.toPx()
            drawLine(color, center.copy(x = 0f), center.copy(x = size.width), w, StrokeCap.Round)
            if (include)
                drawLine(
                    color,
                    center.copy(y = 0f),
                    center.copy(y = size.height),
                    w,
                    StrokeCap.Round,
                )
        }
    }
}
