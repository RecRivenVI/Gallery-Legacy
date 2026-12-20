package gallery

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

@Composable
internal fun rememberCardMedia(state: GalleryState, url: String?): CardMediaVisibility {
    val claimed by
        remember(state, url) {
            derivedStateOf {
                url != null &&
                    state.viewer?.let {
                        it.hasMedia(url) && (!it.isOpeningCover(url) || it.flightStarted)
                    } == true
            }
        }
    val flyingCover by
        remember(state, url) {
            derivedStateOf {
                val viewer = state.viewer
                url != null &&
                    viewer?.coverInFlight(url) == true &&
                    url == viewer.flightCoverUrl &&
                    (viewer.flightProgress?.value ?: 0f) < .995f
            }
        }
    val direct by
        remember(state, url) {
            derivedStateOf { url != null && state.viewer?.isOpeningCover(url) == true }
        }
    val returningCover by
        remember(state, url) {
            derivedStateOf {
                val viewer = state.viewer ?: return@derivedStateOf false
                viewer.closing &&
                    url != null &&
                    viewer.coverInFlight(url) &&
                    url == viewer.flightCoverUrl &&
                    viewer.closeRect() != null
            }
        }
    val opacity =
        animateFloatAsState(
            if (claimed && !returningCover) 0f else 1f,
            if (state.reduceMotion || returningCover || flyingCover || direct) snap()
            else tween(if (claimed) 110 else 180),
        )
    return CardMediaVisibility(opacity, state, flyingCover, returningCover)
}

internal class CardMediaVisibility(
    private val opacity: State<Float>,
    private val state: GalleryState,
    private val flyingCover: Boolean,
    private val returningCover: Boolean,
) {
    fun image(): Modifier = Modifier.graphicsLayer {
        // The flight owns the image up to its last frame. The card is already ready to show.
        alpha = if (returningCover) 0f else opacity.value
    }

    fun badges(): Modifier = Modifier.graphicsLayer {
        alpha =
            if (flyingCover)
                (1f - (state.viewer?.flightProgress?.value ?: 1f) * 4f).coerceIn(0f, 1f)
            else opacity.value
    }
}
