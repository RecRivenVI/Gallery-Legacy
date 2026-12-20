package gallery

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*

@Composable
internal fun DisplayOptions(state: GalleryState) {
    val p = LocalPalette.current
    Label("卡片大小", color = p.muted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Metrics.sizes.forEachIndexed { index, label ->
            Action(label, selected = state.size == index) {
                state.size = index
                state.preference("size", index)
            }
        }
    }
    Range(state.size.toFloat(), 0f, 5f, "大小", Modifier.fillMaxWidth(), steps = 4) {
        val size = it.toInt().coerceIn(Metrics.sizes.indices)
        if (state.size != size) {
            state.size = size
            state.preference("size", size)
        }
    }
    if (state.size != 0 && state.route.kind != "authors") {
        Label("封面比例", color = p.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Metrics.ratios.keys.forEach { ratio ->
                Action(ratio, selected = state.ratio == ratio) {
                    state.ratio = ratio
                    state.preference("ratio", ratio)
                }
            }
        }
    }
    Rule()
    if (state.route.supportsTags)
        Toggle("显示卡片标签", state.showCardTags) {
            state.showCardTags = it
            saveStored("gallery_card_tags", if (it) "1" else "0")
        }
    Toggle("显示作者头像", !state.hideAvatars) {
        state.hideAvatars = !it
        state.preference("hideAvatars", !it)
    }
    Toggle("隐私模糊", state.privacy) {
        state.privacy = it
        state.preference("privacy", it)
    }
}
