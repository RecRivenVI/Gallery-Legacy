package gallery

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent

// Compose Web has no stable wheel/hover event modifier in this version.
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.onWebPointerEvent(
    type: PointerEventType,
    action: AwaitPointerEventScope.(PointerEvent) -> Unit,
): Modifier = onPointerEvent(type, onEvent = action)

// Web may deliver the mouse hover and a new touch together. awaitFirstDown
// waits for *all* pointers to go down, swallowing the first swipe in that case.
internal suspend fun AwaitPointerEventScope.awaitWebPress(
    requireUnconsumed: Boolean = true
): PointerInputChange {
    while (true) {
        val event = awaitPointerEvent()
        event.changes
            .firstOrNull {
                it.changedToDownIgnoreConsumed() &&
                    (!requireUnconsumed || !it.isConsumed) &&
                    (it.type != PointerType.Mouse || event.buttons.isPrimaryPressed)
            }
            ?.let {
                return it
            }
    }
}
