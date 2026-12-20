package gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

@Composable
fun AuthorHeader(state: GalleryState) {
    val data = state.authorPage ?: return
    val a = data.author
    val p = LocalPalette.current
    Column(
        Modifier.fillMaxWidth().background(p.glass, GalleryShape(19.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!state.hideAvatars) AuthorMark(a.name, 50)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Label(a.name, size = 19, bold = true, maxLines = 2)
                val profile =
                    listOf(a.platformId, a.handle.orEmpty().takeUnless { it == a.name }.orEmpty())
                Label(
                    profile.filter { it.isNotBlank() }.joinToString("  ·  "),
                    color = p.muted,
                    maxLines = 1,
                )
            }
            if (!a.sourceUrl.isNullOrEmpty()) Action("来源", icon = "link") { openLink(a.sourceUrl) }
        }
        val dates =
            listOfNotNull(
                    data.firstAt?.let { isoDate(it.toDouble()).take(7) },
                    data.lastAt?.let { isoDate(it.toDouble()).take(7) },
                )
                .distinct()
                .joinToString(" 至 ")
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Label("${grouped(a.workCount)} 件作品", bold = true, maxLines = 1)
            Label("${grouped(data.pages)} 页", color = p.fg2, maxLines = 1)
            data.types
                .filterKeys { it.isNotEmpty() }
                .forEach { (type, n) ->
                    Label(
                        "${workTypeNames[type]?:type} ${grouped(n)}",
                        color = p.muted,
                        maxLines = 1,
                    )
                }
            if (dates.isNotEmpty()) Label(dates, color = p.faint, maxLines = 1)
        }
        if (data.bio.isNotEmpty()) {
            var full by remember(a.id) { mutableStateOf(false) }
            val long = data.bio.length > 120 || data.bio.count { it == '\n' } >= 3
            Label(data.bio, color = p.fg2, maxLines = if (full || !long) Int.MAX_VALUE else 3)
            if (long) Action(if (full) "收起简介" else "展开简介") { full = !full }
        }
        if (data.tags.isNotEmpty()) {
            val tagsScroll = rememberScrollState()
            val choices = state.route.tagChoices(state.filters.routeTerms)
            Row(
                Modifier.fillMaxWidth().edgeFade(tagsScroll).horizontalScroll(tagsScroll),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                data.tags.forEach { tag ->
                    val chosen = choices.choiceFor(tag.label) == TagChoice.Include
                    Action(
                        "#${tag.label}  ${grouped(tag.workCount)}",
                        selected = chosen,
                        modifier = Modifier.background(p.tint, GalleryShape(10.dp)),
                    ) {
                        state.filters.chooseTag(
                            tag.label,
                            if (chosen) TagChoice.None else TagChoice.Include,
                        )
                    }
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            data.linked.forEach { other ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SourceMark(other.platformId)
                    Action("${other.platformId}  ${other.name}  ${grouped(other.workCount)}") {
                        state.navigate(Route(other.stableId, pageSize = state.route.pageSize))
                    }
                    IconAction("close", "取消关联 ${other.platformId} · ${other.name}") {
                        state.people.link(a.stableId, other.stableId, "unlink")
                    }
                }
            }
            AnchoredAction(state, "＋ 关联其他作者") { state.panel = "author-link" }
        }
        if (data.linked.isNotEmpty()) {
            val all = state.route.filters["linkedAuthor"] != null
            Segment(
                listOf(
                    "本平台 ${grouped(a.workCount)}",
                    "全部平台 ${grouped(a.workCount+data.linked.sumOf {it.workCount})}",
                ),
                if (all) 1 else 0,
            ) {
                state.filters.set("linkedAuthor", if (it == 1) data.key else "")
            }
        }
    }
}

@Composable
fun AuthorLinkPanel(state: GalleryState) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AuthorSummaryWire>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(false) }
    val existing = state.authorPage?.linked.orEmpty().map { it.id }.toSet()
    LaunchedEffect(query) {
        results = emptyList()
        error = ""
        pending = query.isNotBlank()
        if (!pending) return@LaunchedEffect
        delay(250)
        try {
            val found =
                readApi<PageWire<AuthorSummaryWire>>(
                        "authors",
                        mapOf("q" to query, "pageSize" to 20),
                    )
                    .items
            ensureActive()
            results = found.filter { it.id != state.authorPage?.author?.id && it.id !in existing }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = humanError(e.message.orEmpty())
        } finally {
            if (isActive) pending = false
        }
    }
    Field(query, { query = it }, "搜索名称、账号", Modifier.fillMaxWidth(), autoFocus = true)
    if (pending) Label("正在查找作者…", color = LocalPalette.current.muted)
    else if (error.isEmpty() && query.isNotBlank() && results.isEmpty())
        Label("没有找到可关联的作者", color = LocalPalette.current.muted)
    results.forEach { other ->
        Action(
            "${other.platformId} · ${other.name} · ${grouped(other.workCount)}",
            modifier = Modifier.fillMaxWidth(),
        ) {
            state.authorPage?.author?.let {
                state.people.link(it.stableId, other.stableId, "link")
            }
        }
    }
    if (error.isNotEmpty()) Label(error, color = LocalPalette.current.error)
}
