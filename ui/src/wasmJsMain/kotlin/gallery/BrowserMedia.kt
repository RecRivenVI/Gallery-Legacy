@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package gallery

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.*

@Composable
internal fun BrowserMedia(
    media: MediaSummaryWire,
    state: ViewerState,
    scale: Float,
    pan: Offset,
    rect: Rect,
    opacity: Float,
    active: Boolean,
    playback: VideoPlayback?,
    loaded: (Int, Int) -> Unit,
    failed: (String) -> Unit,
) {
    var fallback by remember(media.ugoiraUrl, state.retry) { mutableStateOf(false) }
    val animation = media.ugoiraUrl.isNotEmpty() && !fallback
    val video = media.type == "video"
    val source = if (fallback) media.fallbackUrl else media.url
    val density = LocalDensity.current.density
    var element by remember { mutableStateOf<kotlin.js.JsAny?>(null) }
    var tracks by remember(media) { mutableStateOf(media.subtitles) }
    val loadedNow by rememberUpdatedState(loaded)
    val failedNow by rememberUpdatedState(failed)
    val activeNow by rememberUpdatedState(active)
    LaunchedEffect(media) {
        if (video && tracks.isEmpty()) {
            val url =
                media.url
                    .replace("/media/", "/subtitles/")
                    .replace("/file-media?", "/file-subtitles?")
            if (url != media.url) {
                val found = mutableListOf<SubtitleWire>()
                for ((lang, label) in listOf("zh-CN" to "中文", "en-US" to "English")) {
                    val target = url + (if (url.contains('?')) "&" else "?") + "lang=" + lang
                    try {
                        if (mediaExists(target).await<kotlin.js.JsBoolean>().toBoolean())
                            found += SubtitleWire(url = target, language = lang, label = label)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        /* Optional subtitle lookup does not stop playback. */
                    }
                }
                tracks = found
            }
        }
    }
    DisposableEffect(source, state.retry) {
        var fallbackCompatibility = false
        var compatibilityRunning = false
        fun tryFallbackCompatibility(): Boolean {
            val current = element ?: return false
            if (fallbackCompatibility) return compatibilityRunning
            fallbackCompatibility = true
            compatibilityRunning = true
            loadCompatibleVideo(
                current,
                source,
                {
                    compatibilityRunning = false
                    activateUgoira(current, activeNow, true)
                },
                {
                    compatibilityRunning = false
                    failedNow("动图无法播放")
                },
            )
            return true
        }
        val loadedMedia: (Int, Int) -> Unit = { w, h ->
            loadedNow(media.width.takeIf { it > 0 } ?: w, media.height.takeIf { it > 0 } ?: h)
        }
        val node =
            createMedia(
                source,
                video || fallback,
                animation,
                fallback || playback?.preloadShortClip == true,
                title(state.work),
                loadedMedia,
                { code ->
                    val recovering =
                        (fallback && tryFallbackCompatibility()) ||
                            playback?.compatibilityLoading == true ||
                            ((code == 3 || code == 4) && playback?.tryCompatibility() == true)
                    if (!recovering) {
                        failedNow(
                            if (fallback) "动图无法播放"
                            else if (!video) "文件无法读取"
                            else if (playback?.usingCompatibleSource == true) "浏览器无法解码兼容视频"
                            else if (code == 3) "浏览器无法解码视频" else "视频无法播放"
                        )
                    }
                },
            )
        element = node
        if (animation)
            startUgoira(node, media.ugoiraUrl, loadedMedia) {
                if (media.fallbackUrl.isNotEmpty()) fallback = true else failedNow("动图无法播放")
            }
        if (fallback) activateUgoira(node, active, true)
        playback?.attach(node) { failedNow(it) }
        val compatibility =
            if (fallback || playback?.canTryCompatibility == true)
                watchVideoCompatibility(node) {
                    if (fallback) tryFallbackCompatibility()
                    else playback?.tryCompatibility(resume = true)
                }
            else null
        val observation = playback?.let {
            observeVideo(node, it::update, it::ended)
        }
        onDispose {
            if (compatibility != null) unobserveVideo(compatibility)
            if (observation != null) unobserveVideo(observation)
            playback?.detach()
            releaseMedia(node)
            element = null
        }
    }
    val masks = LocalGlassMasks.current?.values?.toList().orEmpty()
    SideEffect {
        playback?.activate(active)
        val w = rect.width / density
        val h = rect.height / density
        val holes =
            masks
                .filter { it.rect.overlaps(rect) }
                .map { mask ->
                    val r = mask.rect
                    listOf(
                        (r.left - rect.left) / density,
                        (r.top - rect.top) / density,
                        r.width / density,
                        r.height / density,
                        mask.radius / density,
                    )
                }
        element?.let {
            activateUgoira(it, active, fallback)
            placeMedia(
                it,
                rect.left / density,
                rect.top / density,
                w,
                h,
                scale,
                pan.x / density,
                pan.y / density,
                gallery.element(holes).toString(),
                opacity,
                active,
            )
        }
    }
    LaunchedEffect(playback, element, tracks) { playback?.setTracks(tracks) }
}
