@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator

@Composable
internal fun UpdatePage(state: ManagerState) {
    val p = LocalPalette.current
    val c = state.config.value
    val scan = state.scan
    val progress = scan
    val running = progress.running
    Section {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Label("●", color = if (state.active) p.ok else p.faint)
            Label(if (state.active) "服务运行中" else "服务已停止", bold = true)
            if (state.active) {
                Label(c.listenAddress + ":" + c.port, color = p.muted)
                Action("复制") {
                    state.action("service", "复制地址") {
                        copyText(c.publicUrl.ifEmpty { "http://127.0.0.1:" + c.port })
                            .await<kotlin.js.JsBoolean>()
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (state.active)
                Action("重启", enabled = !state.busy) {
                    state.action("service", "重启") {
                        host("restart")
                        state.refreshStatus()
                    }
                }
            Action(
                if (state.active) "停止" else "启动",
                primary = !state.active,
                enabled = !state.busy,
            ) {
                state.action("service", if (state.active) "停止" else "启动") {
                    host(if (state.active) "stop" else "start")
                    state.refreshStatus()
                }
            }
        }
        ManagerError(state, "service") { state.refreshStatus() }
    }
    if (state.active) MetadataRefreshProgress(state)
    if (c.sources.values.all { it.isEmpty() }) {
        Section("先设置平台目录") { Action("去设置", primary = true) { state.go("settings") } }
        return
    }
    Section(
        if (running)
            when (progress.phase) {
                "VALIDATING",
                "PUBLISHING",
                "CATALOG_FINALIZE",
                "SEARCH_FINALIZE" -> "保存结果"
                else -> "读取作品"
            }
        else "扫描范围"
    ) {
        Label(
            if (running) "已用时 " + duration((now() - progress.startedAtMs).toLong())
            else if (progress.finishedAtMs > 0)
                "上次更新 " +
                    clock(progress.finishedAtMs.toDouble()) +
                    " · 用时 " +
                    duration(scan.elapsedMs)
            else "还没有更新过",
            color = p.muted,
        )
        if (running) {
            val checked =
                scan.observedWorks.takeIf { it > 0 }
                    ?: scan.works.takeIf { it > 0 }
                    ?: (scan.indexedWorks + scan.reusedWorks)
            val total = scan.preflight.totalWorks.takeIf { it > 0 } ?: scan.totalWorks
            Label("已检查 " + grouped(checked) + if (total > 0) " / " + grouped(total) else "")
            if (total > 0)
                LinearProgressIndicator(
                    Modifier.fillMaxWidth(),
                    progress = (checked.toFloat() / total).coerceIn(0f, 1f),
                )
            else Skeleton(Modifier.fillMaxWidth().height(4.dp))
        } else
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(
                    "已选 ${state.selected.size} / ${platforms.size} 个平台",
                    Modifier.weight(1f),
                    color = p.muted,
                )
                Action("全选") { state.select(platforms) }
                Action("清空") { state.select(emptyList()) }
            }
        val counts = state.status.platforms.associate { it.id to it.works }
        platforms.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { id ->
                    Row(
                        Modifier.weight(1f)
                            .height(48.dp)
                            .then(
                                semanticControl(
                                    "button",
                                    enabled = !running && state.active,
                                    pressed = id in state.selected,
                                )
                            )
                            .clip(GalleryShape(12.dp))
                            .background(if (id in state.selected) p.selected else p.tint)
                            .keyboardFocus()
                            .clickable(enabled = !running && state.active) {
                                state.select(
                                    if (id in state.selected) state.selected - id
                                    else state.selected + id
                                )
                            }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(
                            state =
                                if (id in state.selected) ToggleableState.On
                                else ToggleableState.Off,
                            onClick = null,
                            enabled = !running && state.active,
                            modifier = Modifier.size(20.dp).clearAndSetSemantics {},
                        )
                        Label(id, Modifier.weight(1f), bold = id in state.selected, maxLines = 1)
                        Label(
                            if (running) {
                                val completed =
                                    (scan.platformResults + scan.progress.platformResults).find {
                                        it.platformId == id &&
                                            it.status in listOf("COMPLETE", "INCREMENTAL_COMPLETE")
                                    }
                                if (completed != null) "已完成"
                                else if (id in scan.activePlatforms) "进行中"
                                else if (id in state.selected) "等待" else "未选择"
                            } else grouped(counts[id] ?: 0),
                            color = p.faint,
                            size = 11,
                        )
                    }
                }
            }
        }
        if (!running && state.selected.isNotEmpty())
            Label(
                "本次范围  " + platforms.filter { it in state.selected }.joinToString("、"),
                color = p.muted,
            )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running)
                Action("停止", enabled = !state.busy) {
                    state.action("scan", "停止更新") {
                        admin("scan.cancel")
                        state.refreshStatus()
                    }
                }
            else {
                Action(
                    if (state.selected.isEmpty()) "先选择平台"
                    else if (state.selected.size == platforms.size) "增量更新全部平台"
                    else "增量更新所选的 ${state.selected.size} 个平台",
                    primary = true,
                    enabled = state.active && !state.busy && state.selected.isNotEmpty(),
                ) {
                    state.update()
                }
                Action(
                    "全量扫描所选平台…",
                    enabled = state.active && !state.busy && state.selected.isNotEmpty(),
                ) {
                    state.update(true)
                }
            }
        }
        if (state.scan.failure?.code == "FILE_TABLE_CONFIRMATION_REQUIRED")
            Action("遍历目录并继续") { state.update(full = state.scan.mode == "full", native = true) }
        ManagerError(state, "scan") { state.refreshStatus() }
    }
    ScanDetails(state)
    ThumbnailProgress(state)
    Section("上次结果") {
        val change = scan.changes
        Label(
            "新增 ${grouped(change.worksAdded)} · 更新 ${grouped(change.worksUpdated)} · 移除 ${grouped(change.worksDeleted)} · 作品总数 ${grouped(state.status.counts.works)}"
        )
        if (scan.state in listOf("FAILED", "CANCELLED"))
            Label(
                if (scan.state == "FAILED") "更新没有完成" else "更新已停止",
                color = if (scan.state == "FAILED") p.error else p.muted,
            )
        val issues = scan.diagnosticCount
        if (issues > 0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("有 ${grouped(issues)} 个问题需要检查", Modifier.weight(1f), p.warn)
                Action("查看 ›") { state.go("diagnose") }
            }
    }
}

@Composable
private fun MetadataRefreshProgress(state: ManagerState) {
    val value = state.metadataRefresh
    if (
        value.state.isEmpty() ||
            value.state == "IDLE" ||
            value.state == "COMPLETE" && value.total == 0L
    )
        return
    val label =
        when (value.state) {
            "PREPARING" -> "正在准备"
            "RUNNING" -> "正在更新"
            "WAITING_FOR_SCAN" -> "等待扫描完成"
            "PAUSED" -> "已暂停"
            "CANCELLED" -> "已停止"
            "FAILED" -> "有作品未能更新"
            else -> "已完成"
        }
    Section("作品信息升级") {
        Label("$label · 已更新 ${grouped(value.completed)} / ${grouped(value.total)}")
        if (value.skipped > 0) Label("已跳过 ${grouped(value.skipped)} 件")
        if (value.failed > 0) Label("${grouped(value.failed)} 件读取失败")
        if (value.failure.isNotEmpty()) ErrorNotice(humanError(value.failure))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val active = value.state in listOf("PREPARING", "RUNNING", "WAITING_FOR_SCAN")
            if (active) {
                Action("暂停升级", enabled = !state.busy) {
                    state.changeMetadataRefresh("pause", "暂停升级")
                }
            }
            if (value.state in listOf("PAUSED", "CANCELLED", "FAILED")) {
                Action("继续升级", enabled = !state.busy) {
                    state.changeMetadataRefresh("resume", "继续升级")
                }
            }
            if (active || value.state == "PAUSED") {
                Action("停止升级", enabled = !state.busy) {
                    state.changeMetadataRefresh("cancel", "停止升级")
                }
            }
        }
        ManagerError(state, "metadata") { state.refreshStatus() }
    }
}

private fun ManagerState.changeMetadataRefresh(command: String, label: String) {
    action("metadata", label) {
        metadataRefresh =
            readAdmin<MetadataRefreshWire>("metadata.refresh", document("action" to command))
    }
}

@Composable
internal fun ThumbnailProgress(state: ManagerState) {
    val value = state.thumbnails
    if (value.total == 0L && value.failure.isEmpty()) return
    Section("封面预生成") {
        Label(
            "${grouped(value.completed)} / ${grouped(value.total)}",
            color = LocalPalette.current.muted,
        )
        if (value.total > 0)
            LinearProgressIndicator(
                Modifier.fillMaxWidth(),
                progress = (value.completed.toFloat() / value.total).coerceIn(0f, 1f),
            )
        if (value.failed > 0)
            Label("${grouped(value.failed)} 个封面未能生成", color = LocalPalette.current.warn)
        if (value.failure.isNotEmpty()) ErrorNotice(humanError(value.failure))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Label(
                if (value.waitingForScan) "扫描中，已暂停"
                else if (value.waitingForMetadata) "等待作品信息升级"
                else if (value.paused) "已暂停" else if (value.running) "正在生成" else "已完成",
                Modifier.weight(1f),
            )
            if (value.completed + value.failed < value.total)
                Action(if (value.paused) "继续" else "暂停", enabled = !state.busy) {
                    state.action("thumbnails", "更改封面预生成") {
                        state.thumbnails =
                            readAdmin<ThumbnailProgressWire>(
                                "thumbnails.pause",
                                document("paused" to !value.paused),
                            )
                    }
                }
        }
    }
}
