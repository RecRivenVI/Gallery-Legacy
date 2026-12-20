@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.impl.use

private val imageQueue = Semaphore(6)

// Browser responses arrive in bursts. Give the first two images straight to
// Skia and yield a frame before starting more decodes on the UI thread.
// Cache hits bypass both limits. Cancelled waiters never hold a permit.
private val decodeStarts = Semaphore(2)

// Web Compose materializes a separate Skia bitmap. The encoded Image can be
// released right after decoding. The bitmap belongs to the cache until the
// last composition (including a card in its exit animation) releases it.
private class CachedImage(payload: BrowserImagePayload) {
    val bitmap = SkiaImage.makeFromEncoded(payload.encodedBytes()).use { it.toComposeImageBitmap() }
    val width = payload.width
    val height = payload.height
    val animated = payload.animated
    val durationMs = payload.durationMs.toLong()
    val bytes = bitmap.width.toLong() * bitmap.height * 4
    var references = 0
}

private const val cacheBudget = 96L * 1024 * 1024
private val imageCache = LinkedHashMap<String, CachedImage>()
private var cachedBytes = 0L

private class ImageLoad(val deferred: Deferred<CachedImage>, var waiters: Int = 0)

private val imageLoads = mutableMapOf<String, ImageLoad>()
private val imageScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

private fun trimImages() {
    if (cachedBytes <= cacheBudget) return
    val iterator = imageCache.iterator()
    while (cachedBytes > cacheBudget && iterator.hasNext()) {
        val row = iterator.next()
        if (row.value.references == 0 && row.key !in imageLoads) {
            cachedBytes -= row.value.bytes
            row.value.bitmap.asSkiaBitmap().close()
            iterator.remove()
        }
    }
}

private fun retainIfCached(url: String): CachedImage? {
    val image = imageCache.remove(url) ?: return null
    image.references++
    imageCache[url] = image
    return image
}

private fun CachedImage.release() {
    references--
    trimImages()
}

private suspend fun acquireImage(url: String, nearby: Boolean = false): CachedImage {
    retainIfCached(url)?.let {
        return it
    }
    val load =
        imageLoads.getOrPut(url) {
            ImageLoad(
                imageScope.async(start = CoroutineStart.LAZY) {
                    imageQueue.withPermit {
                        val suffix =
                            if (!nearby) ""
                            else if ('?' in url) "&priority=nearby" else "?priority=nearby"
                        val payload = imagePayload(url + suffix)
                        decodeStarts.acquire()
                        onNextBrowserFrame { decodeStarts.release() }
                        ensureActive()
                        CachedImage(payload).also {
                            imageCache[url] = it
                            cachedBytes += it.bytes
                        }
                    }
                }
            )
        }
    load.waiters++
    try {
        return load.deferred.await().also { it.references++ }
    } finally {
        if (--load.waiters == 0) {
            imageLoads.remove(url)
            if (!load.deferred.isCompleted) load.deferred.cancel()
            trimImages()
        }
    }
}

suspend fun prefetchImage(url: String) {
    if (url.isNotEmpty()) acquireImage(url, true).release()
}

// A remembered lease pins a cache hit even between composition and the
// launch of the effect. Abandoned compositions must drop their pins too.
private class ImageLease(val url: String) : RememberObserver {
    var current by mutableStateOf(retainIfCached(url))
        private set

    private var disposed = false

    suspend fun load(): CachedImage? {
        current?.let {
            return it
        }
        val result = acquireImage(url)
        if (disposed) {
            result.release()
            return null
        }
        current = result
        return result
    }

    override fun onRemembered() = Unit

    override fun onForgotten() {
        if (!disposed) current?.release()
        disposed = true
    }

    override fun onAbandoned() = onForgotten()
}

@Composable
fun Thumbnail(
    media: MediaSummaryWire?,
    modifier: Modifier = Modifier,
    fit: Boolean = false,
    showDuration: Boolean = true,
) {
    if (media == null) return
    Box(modifier) {
        val url = media.thumbnailUrl
        val tone = remember(media.thumbHash) { thumbHashAverage(media.thumbHash) }
        Box(
            Modifier.fillMaxSize()
                .background(
                    tone?.let { Color(it[0], it[1], it[2], it[3]) } ?: LocalPalette.current.tint
                )
        )
        var videoDuration by remember(url) { mutableStateOf(media.durationMs ?: 0L) }
        var coverReady by remember(url) { mutableStateOf(imageCache[url] != null) }
        MediaImage(
            url,
            Modifier.fillMaxSize(),
            fit = fit,
            placeholder = false,
            onLoaded = { coverReady = true },
            onDuration = { if (it > 0 || media.durationMs == null) videoDuration = it },
        )
        if (showDuration && media.type == "video" && coverReady && videoDuration > 0)
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(7.dp)
                    .background(Color.Black.copy(alpha = .6f), GalleryShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Label(
                    "${videoDuration/60000}:${((videoDuration/1000)%60).toString().padStart(2,'0')}",
                    color = Color.White,
                    size = 11,
                )
            }
    }
}

@Composable
fun MediaImage(
    url: String,
    modifier: Modifier = Modifier,
    fit: Boolean = false,
    description: String? = null,
    onLoaded: (() -> Unit)? = null,
    onError: (() -> Unit)? = null,
    placeholder: Boolean = true,
    onSize: ((Int, Int) -> Unit)? = null,
    onInfo: ((Int, Int, Boolean) -> Unit)? = null,
    onDuration: ((Long) -> Unit)? = null,
    draw: (DrawScope.(ImageBitmap) -> Unit)? = null,
) {
    val lease = remember(url) { ImageLease(url) }
    var attempt by remember(url) { mutableIntStateOf(0) }
    var failed by remember(url) { mutableStateOf(false) }
    val loadedCallback by rememberUpdatedState(onLoaded)
    val errorCallback by rememberUpdatedState(onError)
    val sizeCallback by rememberUpdatedState(onSize)
    val infoCallback by rememberUpdatedState(onInfo)
    val durationCallback by rememberUpdatedState(onDuration)
    LaunchedEffect(lease, attempt) {
        if (url.isEmpty()) return@LaunchedEffect
        try {
            val image = lease.load() ?: return@LaunchedEffect
            durationCallback?.invoke(image.durationMs)
            if (image.width > 0) infoCallback?.invoke(image.width, image.height, image.animated)
            sizeCallback?.invoke(image.bitmap.width, image.bitmap.height)
            loadedCallback?.invoke()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
            errorCallback?.invoke()
        }
    }
    val value = lease.current?.bitmap
    if (value != null) {
        if (draw != null) Canvas(modifier) { draw(value) }
        else
            Image(
                value,
                description,
                modifier,
                contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
            )
    } else
        Box(
            modifier.background(if (placeholder) LocalPalette.current.tint else Color.Transparent)
        ) {
            if (failed)
                Box(
                    Modifier.fillMaxSize().clickable {
                        failed = false
                        attempt++
                    },
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                ) {
                    Fluent("gallery", color = LocalPalette.current.faint)
                }
        }
}
