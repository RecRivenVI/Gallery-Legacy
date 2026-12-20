// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

// Gallery schedules local subsets before shaping labels, retaining Compose fallback for unknown
// glyphs.
package webfont

import androidx.compose.runtime.InternalComposeApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.UnresolvedSymbolsRegistry
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.platform.WebUnresolvedSymbolsRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@OptIn(InternalComposeApi::class)
class OnDemandWebFontManager(
    val cssUrl: String,
    private val resolver: FontFamily.Resolver,
    private val scope: CoroutineScope,
    private val onLatinFamilyLoaded: ((FontFamily) -> Unit)? = null,
    private val latinUrl: String = "misans_latin.woff2",
    private val localFontBase: String? = null,
    private val preloadedFiles: Set<String> = emptySet(),
) : UnresolvedSymbolsRegistry.Listener, AutoCloseable {

    private class Subset(val face: FontFaceDecl, installed: Boolean) {
        var requested = installed
        var settled by mutableStateOf(installed)
    }

    // Only labels waiting for this particular subset need to recompose when it arrives.
    private var byChar by mutableStateOf<Array<Subset?>?>(null)
    private var subsets: List<Subset> = emptyList()
    private val pendingCodepoints = mutableSetOf<Int>()
    private val semaphore = Semaphore(permits = 4)

    init {
        scope.launch {
            if (cssUrl.isBlank()) return@launch
            val css = fetchTextOrNull(cssUrl)
            if (css != null) {
                val parsed =
                    parseCssFontFaces(css, baseUrl = cssUrl).map { decl ->
                        if (localFontBase == null) decl
                        else decl.copy(url = localFontBase + decl.url.substringAfterLast('/'))
                    }
                val index = arrayOfNulls<Subset>(Char.MAX_VALUE.code + 1)
                val perUrl = mutableMapOf<String, Subset>()
                subsets = parsed.map { face ->
                    val subset =
                        perUrl.getOrPut(face.url) {
                            Subset(face, face.url.substringAfterLast('/') in preloadedFiles)
                        }
                    for (range in face.ranges) {
                        for (code in
                            range.first.coerceAtLeast(0)..minOf(range.last, index.lastIndex)) {
                            index[code] = subset
                        }
                    }
                    subset
                }
                byChar = index
                preloadLatinSubsets()
                if (pendingCodepoints.isNotEmpty()) {
                    val batch = pendingCodepoints.toSet()
                    pendingCodepoints.clear()
                    handleUnresolved(batch)
                }
            } else {
                byChar = emptyArray()
                pendingCodepoints.clear()
                consoleWarn("[webfont] Failed to fetch font CSS: $cssUrl")
            }
        }
    }

    private fun preloadLatinSubsets() {
        scope.launch {
            if (latinUrl.isBlank()) return@launch
            val bytes = fetchBytesOrNull(latinUrl)
            if (bytes != null) {
                val family =
                    createVariableFontFamily(
                        url = "misans-latin",
                        bytes = bytes,
                        style = androidx.compose.ui.text.font.FontStyle.Normal,
                    )
                if (family != null) {
                    runCatching { resolver.preload(family) }
                    onLatinFamilyLoaded?.invoke(family)
                    WebUnresolvedSymbolsRegistry.onNewFontInstalled()
                }
            }
        }
    }

    override fun onUnresolvedCodepoints(codepoints: Set<Int>) {
        if (byChar == null) {
            pendingCodepoints.addAll(codepoints)
            return
        }
        handleUnresolved(codepoints)
    }

    /** Queue every required BMP subset in a single pass. Never hide text after a failed load. */
    fun prepare(text: String): Boolean {
        val index = byChar ?: return cssUrl.isBlank() || text.all { it.code < 128 }
        var ready = true
        for (ch in text) {
            if (ch.code < 128) continue
            val subset = index.getOrNull(ch.code) ?: continue
            if (!subset.settled) {
                request(subset)
                ready = false
            }
        }
        return ready
    }

    private fun handleUnresolved(codepoints: Set<Int>) {
        val index = byChar ?: return
        for (code in codepoints) {
            if (code in index.indices) index[code]?.let(::request)
            else subsets.firstOrNull { it.face.covers(code) }?.let(::request)
        }
    }

    private fun request(subset: Subset) {
        if (subset.requested) return
        subset.requested = true
        scope.launch {
            try {
                semaphore.withPermit {
                    val decl = subset.face
                    val bytes = fetchBytesOrNull(decl.url) ?: return@withPermit
                    val family = createVariableFontFamily(decl.url, bytes, decl.style)
                    if (family != null) {
                        runCatching { resolver.preload(family) }
                        WebUnresolvedSymbolsRegistry.onNewFontInstalled()
                    } else {
                        consoleWarn("[webfont] Skia rejected font bytes for ${decl.url}")
                    }
                }
            } finally {
                subset.settled = true
            }
        }
    }

    override fun close() {
        WebUnresolvedSymbolsRegistry.removeListener(this)
    }
}

@OptIn(InternalComposeApi::class)
fun installOnDemandWebFonts(
    cssUrl: String,
    resolver: FontFamily.Resolver,
    scope: CoroutineScope,
    onLatinFamilyLoaded: ((FontFamily) -> Unit)? = null,
    latinUrl: String = "misans_latin.woff2",
    localFontBase: String? = null,
    preloadedFiles: Set<String> = emptySet(),
): OnDemandWebFontManager {
    val manager =
        OnDemandWebFontManager(
            cssUrl,
            resolver,
            scope,
            onLatinFamilyLoaded,
            latinUrl,
            localFontBase,
            preloadedFiles,
        )
    WebUnresolvedSymbolsRegistry.addListener(manager)
    return manager
}

private val miSansFullWeights =
    listOf(
        FontWeight.W400 to 330, // MiSans Regular (default regular weight)
        FontWeight.W500 to 430, // MiSans Medium
        FontWeight.W600 to 570, // MiSans Semibold
        FontWeight.W700 to 660, // MiSans Bold
        FontWeight.W800 to 700, // MiSans Heavy
        FontWeight.W900 to 700, // MiSans Heavy
        FontWeight.W300 to 250, // MiSans Light
        FontWeight.W200 to 200, // MiSans ExtraLight
        FontWeight.W100 to 150, // MiSans Thin
    )

internal fun createVariableFontFamily(
    url: String,
    bytes: ByteArray,
    style: androidx.compose.ui.text.font.FontStyle,
    weights: List<Pair<FontWeight, Int>> = miSansFullWeights,
): FontFamily? = runCatching {
    val fonts = weights.map { (fw, wght) ->
        Font(
            identity = "$url-$wght",
            getData = { bytes },
            weight = fw,
            style = style,
            variationSettings = FontVariation.Settings(FontVariation.weight(wght)),
        )
    }
    FontFamily(fonts)
}
    .getOrNull()
