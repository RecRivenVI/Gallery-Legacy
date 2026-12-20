package gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*

private val authorColors =
    listOf(0xff4276b6, 0xff207e77, 0xffa26438, 0xffab526e, 0xff765db6, 0xff527455)

@Composable
internal fun AuthorMark(name: String, size: Int = 18) {
    val color = Color(authorColors[(name.hashCode() and Int.MAX_VALUE) % authorColors.size])
    Box(
        Modifier.size(size.dp).background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Label(
            initial(name),
            Modifier.clearAndSetSemantics {},
            color = Color.White,
            size = (size * .54f).toInt(),
            bold = true,
            maxLines = 1,
        )
    }
}

@Composable
fun CardFavorite(state: GalleryState, work: WorkSummaryWire) {
    val favorite = work.personal?.favorite == true
    val label = (if (favorite) "取消收藏 " else "收藏 ") + title(work)
    Box(
        Modifier.size(26.dp)
            .keyboardFocus(CircleShape)
            .onWebPointerEvent(PointerEventType.Press) { e ->
                if (e.buttons.isSecondaryPressed) {
                    state.people.collectionPanel(work)
                    e.changes.forEach { it.consume() }
                }
            }
            .combinedClickable(
                role = Role.Button,
                onLongClick = { state.people.collectionPanel(work) },
                onClick = { state.people.favorite(work) },
            )
            .semantics {
                contentDescription = label
                selected = favorite
            },
        contentAlignment = Alignment.Center,
    ) {
        Fluent(
            if (favorite) "heart-filled" else "heart",
            color = if (favorite) Color(0xffee4768) else LocalPalette.current.faint,
            size = 17,
        )
    }
}

@Composable
fun FavoriteButton(state: GalleryState, work: WorkSummaryWire, modifier: Modifier = Modifier) {
    val favorite = work.personal?.favorite == true
    Action(
        icon = if (favorite) "heart-filled" else "heart",
        description = if (favorite) "取消收藏" else "收藏",
        selected = favorite,
        modifier =
            modifier.onWebPointerEvent(PointerEventType.Press) { e ->
                if (e.buttons.isSecondaryPressed) {
                    state.people.collectionPanel(work)
                    e.changes.forEach { it.consume() }
                }
            },
        onLongClick = { state.people.collectionPanel(work) },
    ) {
        state.people.favorite(work)
    }
}
