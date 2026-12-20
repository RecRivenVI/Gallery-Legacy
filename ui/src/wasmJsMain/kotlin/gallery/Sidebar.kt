package gallery

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*

@Composable
internal fun Brand() {
    val p = LocalPalette.current
    Box(
        Modifier.size(30.dp).background(p.accent, GalleryShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Fluent("gallery", color = Color.White, size = 21)
    }
}

@Composable
internal fun SourceMark(platform: String) {
    val color =
        when (platform) {
            "pixiv" -> 0xff0096f7
            "pixivFANBOX" -> 0xff1473b2
            "Gank" -> 0xff13877d
            "Fantia" -> 0xffec4770
            "Patreon" -> 0xffff6949
            "Pawchive" -> 0xff8065c7
            "X" -> 0xff171921
            "微博" -> 0xffed552d
            "Venera" -> 0xff6952bc
            else -> 0xff65728a
        }
    Box(
        Modifier.size(23.dp).background(Color(color), GalleryShape(7.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Label(
            platformBadges[platform] ?: platform.take(2),
            color = Color.White,
            size = if (platform == "Pawchive") 11 else 13,
            bold = true,
            maxLines = 1,
        )
    }
}

@Composable
private fun NavigationItem(
    name: String,
    active: Boolean,
    labelMotion: Modifier,
    count: Long? = null,
    description: String = name,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val press by interaction.collectIsPressedAsState()
    Row(
        Modifier.fillMaxWidth()
            .height(41.dp)
            .clip(GalleryShape(12.dp))
            .background(
                when {
                    press -> p.pressed
                    active -> p.selected
                    hover -> p.tint
                    else -> Color.Transparent
                }
            )
            .keyboardFocus()
            .hoverable(interaction)
            .clickable(interaction, null, role = Role.Button, onClick = onClick)
            .semantics {
                selected = active
                contentDescription =
                    if (count == null) description else description + " " + grouped(count)
            }
            .padding(start = 9.dp, end = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { leading() }
        Row(labelMotion.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(
                name,
                Modifier.weight(1f),
                color = if (active) p.info else p.fg2,
                size = 14,
                bold = active,
                maxLines = 1,
            )
            if (count != null)
                Label(
                    grouped(count),
                    color = if (active) p.info else p.faint,
                    size = 11,
                    maxLines = 1,
                )
        }
    }
}

@Composable
fun Sidebar(state: GalleryState, modifier: Modifier, expanded: Boolean) {
    val p = LocalPalette.current
    val textAlpha by
        animateFloatAsState(if (expanded) 1f else 0f, tween(if (state.reduceMotion) 0 else 220))
    val textX by
        animateDpAsState(
            if (expanded) 0.dp else (-12).dp,
            tween(if (state.reduceMotion) 0 else 220),
        )
    val motion = Modifier.offset(x = textX).alpha(textAlpha)
    // Keep labels at a stable width as the rail opens. Only its clip changes.
    val row = Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(Metrics.sidebar.dp)
    Column(
        modifier
            .clipToBounds()
            .background(p.glass.copy(alpha = if (LocalImageBackground.current) .9f else 1f))
    ) {
        Row(
            row.height(Metrics.header.dp).padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (expanded) {
                Brand()
                Label("画廊", motion.weight(1f).padding(start = 10.dp), size = 20, bold = true)
                IconAction("menu", "收起侧边栏") {
                    if (browserWidth() < 900) state.drawer = false else state.sidebar(false)
                }
            } else IconAction("menu", "展开侧边栏") { state.sidebar(true) }
        }
        Column(
            Modifier.weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            listOf(
                    Triple("favorites", "我的收藏", "heart"),
                    Triple("history", "最近浏览", "history"),
                    Triple("continue", "继续阅读", "book"),
                )
                .forEach { (key, name, icon) ->
                    val selected =
                        state.route.kind == key ||
                            key == "favorites" &&
                                state.route.kind in listOf("collections", "collection")
                    NavigationItem(
                        name,
                        selected,
                        motion,
                        count = state.people.counts[key]?.takeIf { it > 0 },
                        leading = {
                            Fluent(icon, color = if (selected) p.info else p.muted, size = 19)
                        },
                    ) {
                        val destination =
                            Route(
                                "/@my/" + key,
                                sort = if (key == "favorites") "favorite_desc" else "date_desc",
                                pageSize = state.route.pageSize,
                            )
                        if (state.people.account == null)
                            state.people.openLogin(destination = destination)
                        else state.navigate(destination)
                    }
                }
            NavigationSection("平台", motion, expanded)
            state.sources.forEach { source ->
                val id = source.id
                val selected =
                    !state.route.personalView &&
                        state.route.kind != "files" &&
                        id in state.filters.selectedPlatforms
                NavigationItem(id, selected, motion, source.works, leading = { SourceMark(id) }) {
                    state.navigate(
                        Route(path = "/@all/" + encode(id), pageSize = state.route.pageSize)
                    )
                }
                if (state.scanRunning && expanded)
                    state.scanProgress.platformProgress
                        .find { it.platformId == id }
                        ?.let { s ->
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                                TaskProgress(
                                    "作品",
                                    s.scannedWorks + s.skippedWorks,
                                    s.totalWorks,
                                    s.skippedWorks,
                                )
                                if (id != "Venera")
                                    TaskProgress(
                                        "作者",
                                        s.scannedAuthors + s.skippedAuthors,
                                        s.totalAuthors,
                                        s.skippedAuthors,
                                    )
                            }
                        }
            }
            if (state.roots.isNotEmpty()) {
                NavigationSection("全部文件", motion, expanded)
                state.roots.forEach { root ->
                    NavigationItem(
                        root.name,
                        state.route.kind == "files" && state.route.platform == root.id,
                        motion,
                        leading = { Fluent("folder", color = p.muted, size = 19) },
                    ) {
                        state.navigate(Route("/f/" + root.id, pageSize = state.route.pageSize))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Box(Modifier.padding(horizontal = 16.dp)) { Rule() }
        val account = state.people.account
        Row(
            row.height(68.dp)
                .keyboardFocus()
                .then(semanticControl("button", account?.name ?: "登录"))
                .clickable { state.people.openLogin() }
                .padding(horizontal = 17.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(30.dp)
                    .background(p.tint, androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (account != null) AccountAvatar(account.name, account.avatar, 30)
                else Fluent("author", size = 18, color = p.muted)
                Box(
                    Modifier.align(Alignment.BottomEnd)
                        .size(9.dp)
                        .background(
                            if (state.connected) p.ok else p.error,
                            androidx.compose.foundation.shape.CircleShape,
                        )
                        .border(1.dp, p.glass, androidx.compose.foundation.shape.CircleShape)
                )
            }
            Column(motion.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(account?.name ?: "登录", size = 14, bold = true, maxLines = 1)
                Label(
                    if (state.connected) "已连接 · " + connectionTime(state.updatedAt) else "连接已断开",
                    color = p.faint,
                    size = 11,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun NavigationSection(name: String, motion: Modifier, expanded: Boolean) {
    if (expanded)
        Label(
            name,
            motion.padding(start = 12.dp, top = 17.dp, bottom = 6.dp),
            LocalPalette.current.faint,
            12,
        )
    else Box(Modifier.padding(horizontal = 6.dp, vertical = 10.dp)) { Rule() }
}

fun connectionTime(time: Long): String {
    if (time == 0L) return "还没有更新过"
    val minutes = ((now() - time) / 60000).toLong().coerceAtLeast(0)
    return when {
        minutes < 1 -> "刚刚更新"
        minutes < 60 -> "$minutes 分钟前更新"
        minutes < 1440 -> "${minutes/60} 小时前更新"
        else -> clock(time.toDouble()).substringBefore(' ') + "更新"
    }
}
