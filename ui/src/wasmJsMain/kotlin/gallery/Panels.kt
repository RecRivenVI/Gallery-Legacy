package gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.serialization.json.*

@Composable
fun GalleryPanel(state: GalleryState, width: Int, height: Int) {
    val p = LocalPalette.current
    val phone = width < 700
    val simple = state.panel in listOf("sort", "ratio")
    val fixedTitle =
        when (state.panel) {
            "settings" -> "设置"
            "filters" -> "筛选"
            "advanced" -> "高级搜索"
            "display" -> "显示选项"
            "tag-tools" -> "标签"
            "author-link" -> "关联其他作者"
            "account" ->
                if (state.people.profilePage == "list")
                    (if (state.people.account == null) "登录" else "账号")
                else ""
            else -> ""
        }
    val dismiss: () -> Unit = { state.panel = if (state.panel == "background") "settings" else "" }
    val density = LocalDensity.current
    val panelWidth =
        when (state.panel) {
            "advanced" -> 480
            "sort",
            "ratio" -> 216
            "tag-tools" -> 320
            else -> 360
        }
    val anchor =
        when (state.panel) {
            "advanced" -> state.searchRect
            "filters",
            "tag-tools",
            "display",
            "author-link",
            "sort",
            "ratio" -> state.panelAnchor
            else -> null
        }
    val below = anchor?.let { with(density) { it.bottom.toDp() } + 6.dp } ?: 50.dp
    val dialog =
        state.panel in listOf("account", "collection-edit", "collection-work", "history-work") ||
            state.panel == "author-link" && height.dp - below < 220.dp
    val panelHeight =
        if (!phone && !dialog && anchor != null) (height.dp - below - 8.dp).coerceAtLeast(120.dp)
        else (height - (if (phone) 40 else 66)).coerceAtLeast(120).dp
    key(state.panel, if (state.panel == "account") state.people.profilePage else "") {
        ModalLayer(
            when (state.panel) {
                "settings" -> "设置"
                "background" -> "选择背景"
                "tag-tools" -> "标签"
                "display" -> "显示选项"
                "filters" -> "筛选"
                "advanced" -> "高级搜索"
                "account" -> "账号"
                "collection-work" -> "添加到收藏夹"
                "collection-edit" -> "收藏夹"
                "sort" -> "排序"
                "author-link" -> "关联其他作者"
                "history-work" -> "历史"
                else -> "修改比例"
            },
            dismiss,
        ) {
            val placement =
                if (phone)
                    Modifier.align(Alignment.BottomCenter).padding(8.dp).width((width - 16).dp)
                else if (dialog) Modifier.align(Alignment.Center).width(panelWidth.dp)
                else if (anchor != null)
                    Modifier.align(Alignment.TopStart)
                        .offset(
                            x =
                                with(density) { anchor.left.toDp() }
                                    .coerceIn(8.dp, (width - panelWidth - 8).coerceAtLeast(8).dp),
                            y = below,
                        )
                        .width(panelWidth.dp)
                else
                    Modifier.align(Alignment.TopEnd)
                        .padding(
                            top =
                                (if (state.panel in listOf("settings", "background", "account")) 50
                                    else 92)
                                    .dp,
                            end = 8.dp,
                        )
                        .width(panelWidth.dp)

            Box(
                Modifier.fillMaxSize()
                    .background(
                        if (phone || dialog) Color.Black.copy(alpha = .32f) else Color.Transparent
                    )
                    .focusProperties { canFocus = false }
                    .clickable(
                        interactionSource =
                            remember {
                                androidx.compose.foundation.interaction.MutableInteractionSource()
                            },
                        indication = null,
                    ) {
                        dismiss()
                    }
                    .clearAndSetSemantics {}
            )
            // Large forms are opaque. Don't re-blur an entire results grid
            // for every keystroke or change of selection.
            CompositionLocalProvider(
                LocalBackdrop provides if (simple && !phone) LocalBackdrop.current else null
            ) {
                GlassSurface(
                    placement.heightIn(max = panelHeight),
                    radius = if (phone) 24.dp else 18.dp,
                    color = if (simple && !phone || p.dark) p.glass else p.bg,
                    opacity = if (simple && !phone) Metrics.panelGlassOpacity else 1f,
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        if (fixedTitle.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(
                                        start = 18.dp,
                                        end = 12.dp,
                                        top = 12.dp,
                                        bottom = 4.dp,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Label(fixedTitle, Modifier.weight(1f), size = 18, bold = true)
                                IconAction("close", "收起" + fixedTitle, onClick = dismiss)
                            }
                        }
                        Column(
                            Modifier.weight(1f, fill = false)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(
                                    horizontal = if (simple) 8.dp else 16.dp,
                                    vertical = if (fixedTitle.isEmpty() && !simple) 16.dp else 9.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when (state.panel) {
                                "advanced" -> AdvancedSearchPanel(state)
                                "filters" -> FiltersPanel(state)
                                "account" -> AccountPanel(state)
                                "collection-work" -> CollectionAssignment(state)
                                "collection-edit" -> CollectionEditor(state)
                                "author-link" -> AuthorLinkPanel(state)
                                "history-work" -> {
                                    Label("历史", size = 16, bold = true)
                                    state.people.selectedWork?.let { work ->
                                        Action("从历史中移除") {
                                            state.people.removeHistory(work)
                                            state.panel = ""
                                        }
                                    }
                                }
                                "settings" -> {
                                    Label("主题", color = p.fg2)
                                    Segment(
                                        listOf("跟随系统", "深色", "浅色"),
                                        listOf("system", "dark", "light").indexOf(state.theme),
                                    ) {
                                        state.theme = listOf("system", "dark", "light")[it]
                                        state.preference("theme", state.theme)
                                    }
                                    Rule()
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Label("背景", Modifier.weight(1f))
                                        Segment(
                                            listOf("纯色", "作品图片"),
                                            if (state.background.isEmpty()) 0 else 1,
                                        ) {
                                            if (it == 0) {
                                                state.clearBackground()
                                            } else state.panel = "background"
                                        }
                                    }
                                    if (state.background.isNotEmpty()) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            MediaImage(
                                                state.background,
                                                Modifier.size(48.dp).clip(GalleryShape(6.dp)),
                                            )
                                            Action("更换…") { state.panel = "background" }
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Label("背景淡化")
                                            Range(
                                                state.dim,
                                                .5f,
                                                .9f,
                                                "背景淡化",
                                                Modifier.weight(1f),
                                            ) {
                                                state.dim = it
                                                state.preference("dim", it)
                                            }
                                            Label("${(state.dim*100).toInt()}%", color = p.faint)
                                        }
                                    }
                                    Rule()
                                    Toggle("隐私模糊", state.privacy) {
                                        state.privacy = it
                                        state.preference("privacy", it)
                                    }
                                    Toggle("隐藏没有可看内容的作品", state.hideEmpty) {
                                        state.hideEmpty = it
                                        state.preference("hideEmpty", it)
                                        state.reload()
                                    }
                                    Label("AI 作品（仅 pixiv）", color = p.fg2)
                                    Segment(listOf("展示", "不展示"), if (state.showPixivAI) 0 else 1) {
                                        state.choosePixivAI(it == 0)
                                    }
                                    Toggle("隐藏作者头像", state.hideAvatars) {
                                        state.hideAvatars = it
                                        state.preference("hideAvatars", it)
                                    }
                                    Toggle("自动刷新", state.autoRefresh) {
                                        state.autoRefresh = it
                                        state.preference("autoRefresh", it)
                                    }
                                    Toggle("减少动态效果", state.reduceMotion) {
                                        state.reduceMotion = it
                                        state.preference("reduceMotion", it)
                                    }
                                    Toggle("记录浏览历史", state.recordHistory) {
                                        state.recordHistory = it
                                        state.preference("history", it)
                                    }
                                    Toggle(
                                        "启用漫画模式",
                                        state.mangaEnabled,
                                        onChange = state::enableManga,
                                    )
                                    if (state.mangaEnabled) {
                                        Label("漫画默认阅读方式", color = p.fg2)
                                        val modes = listOf("", "single", "double", "continuous")
                                        Segment(
                                            listOf("自动", "单页", "双页", "连续"),
                                            modes.indexOf(state.mangaDefault),
                                        ) {
                                            state.mangaDefault = modes[it]
                                            state.preference("mangaDefault", state.mangaDefault)
                                        }
                                    }
                                    Rule()
                                    Label("每页数量", color = p.fg2)
                                    val sizes = pageSizes
                                    Segment(
                                        sizes.map { it.toString() },
                                        sizes.indexOf(state.route.pageSize),
                                    ) {
                                        state.preference("pageSize", sizes[it])
                                        state.navigate(
                                            state.route.copy(pageSize = sizes[it], page = 1)
                                        )
                                    }
                                    Label("字体：MiSans", color = p.faint, size = 11)
                                }
                                "tag-tools" -> TagTools(state, docked = false)
                                "display" -> DisplayOptions(state)
                                "sort" ->
                                    availableSorts(state)
                                        .entries
                                        .groupBy({ it.value }, { it.key })
                                        .forEach { (label, keys) ->
                                            val current = state.route.sort
                                            val selected = current in keys
                                            val paired = keys.size == 2
                                            val shown = if (selected) current else keys.first()
                                            Action(
                                                if (paired && selected)
                                                    directionalSortLabel(label, shown)
                                                else label,
                                                selected = selected,
                                                modifier = Modifier.fillMaxWidth(),
                                                description =
                                                    if (!paired || !selected) label
                                                    else
                                                        "$label（${if (shown.endsWith("_asc")) "正序" else "倒序"}）",
                                            ) {
                                                val next =
                                                    if (selected && paired)
                                                        keys.first { it != current }
                                                    else shown
                                                state.navigate(
                                                    state.route.copy(sort = next, page = 1),
                                                    keepPanel = paired,
                                                    replace = true,
                                                )
                                            }
                                        }
                                "ratio" ->
                                    Metrics.ratios.keys.forEach { ratio ->
                                        Action(
                                            ratio,
                                            selected = state.ratio == ratio,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            state.ratio = ratio
                                            state.preference("ratio", ratio)
                                            state.panel = ""
                                        }
                                    }
                                "background" -> BackgroundPicker(state)
                            }
                        }
                        when (state.panel) {
                            "filters",
                            "tag-tools" -> {
                                Rule()
                                Row(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (state.panel == "filters") {
                                        Action("清除筛选", enabled = state.filters.count > 0) {
                                            state.filters.clear()
                                        }
                                    }
                                    val text =
                                        when {
                                            state.loading -> "正在查找…"
                                            state.error.isNotEmpty() -> "关闭"
                                            else -> "查看 ${grouped(state.total)} 个结果"
                                        }
                                    Action(
                                        text,
                                        primary = true,
                                        modifier = Modifier.weight(1f),
                                        onClick = dismiss,
                                    )
                                }
                            }
                            "advanced" ->
                                if (!state.filters.readingQuery) AdvancedSearchActions(state)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackgroundPicker(state: GalleryState) {
    WorkImagePicker(state, "选择背景", state.backgroundWork, "返回设置", { state.panel = "settings" }) {
        work,
        media ->
        state.setBackground(work, media)
        state.panel = "settings"
    }
}
