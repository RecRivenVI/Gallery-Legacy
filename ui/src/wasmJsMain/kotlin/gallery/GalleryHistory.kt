@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package gallery

import androidx.compose.foundation.lazy.grid.LazyGridState

// Only an entry pushed by this tab to open a work owns a Back step.
// A pasted link has no parent entry and must close in place.
@JsFun(
    "hash=>history.pushState({galleryFrom:location.hash},'',location.pathname+location.search+hash)"
)
private external fun pushWork(hash: String)

@JsFun("hash=>history.replaceState(history.state,'',location.pathname+location.search+hash)")
internal external fun replaceCurrentHash(hash: String)

@JsFun("()=>history.state?.galleryFrom??null") private external fun openedFrom(): String?

@JsFun(
    "(key,offset)=>history.replaceState({...history.state,galleryKey:key,galleryOffset:offset},'',location.href)"
)
private external fun rememberPosition(key: String, offset: Int)

@JsFun("()=>history.state?.galleryKey??''") private external fun savedKey(): String

@JsFun("()=>history.state?.galleryOffset??0") private external fun savedOffset(): Int

// The Up action skips pagination inside an author, directory or collection.
// Native Back/Forward still walk every distinct history entry.
@JsFun(
    """(hash,replace,sameScope,child)=>{
    const depth = history.state?.galleryDepth || 0;
    const next = sameScope ? (depth && !replace ? depth + 1 : depth) : (child && !replace ? 1 : 0);
    history[replace?'replaceState':'pushState'](next ? {galleryDepth:next} : null,'',location.pathname+location.search+hash)
}"""
)
private external fun writeList(hash: String, replace: Boolean, sameScope: Boolean, child: Boolean)

@JsFun(
    """()=>{
    const n=history.state?.galleryDepth;
    if(!Number.isInteger(n) || n<=0 || n>=history.length) return false;
    history.go(-n);
    return true;
}"""
)
private external fun goUp(): Boolean

internal class GalleryHistory(private val gallery: GalleryState) {
    var grid: LazyGridState? = null
    private var returningTo: String? = null

    fun enter(next: Route, replace: Boolean) {
        if (!replace) savePosition()
        // Going to an ancestor via a breadcrumb does not create a new parent.
        val from = gallery.route.path
        val child = next.parent != null && (next.kind != "files" || next.path.startsWith("$from/"))
        writeList(routeHash(next), replace, from == next.path, child)
    }

    fun up() {
        val fallback = gallery.route.parent ?: return
        if (!goUp()) gallery.navigate(fallback, replace = true)
    }

    fun savePosition() {
        val list = grid ?: return
        if (gallery.loadedRoute != gallery.route || gallery.viewer != null) return
        val first =
            list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
                ?: return
        val key = first.key as? String ?: return
        if (savedKey() != key || savedOffset() != list.firstVisibleItemScrollOffset)
            rememberPosition(key, list.firstVisibleItemScrollOffset)
    }

    fun position(): Pair<Int, Int> {
        val key = savedKey()
        if (key.isEmpty()) return 0 to 0
        val index = gallery.items.indexOfFirst { itemKey(it) == key }
        if (index >= 0) return galleryGridIndex(gallery, index) to savedOffset()
        if (key == "author-heading" && gallery.route.kind == "author") return 0 to savedOffset()
        if (gallery.route.kind == "history" && key.startsWith("history:")) {
            val next =
                gallery.items.indexOfFirst {
                    "history:" + historyGroup(it.work.personal?.readAt ?: 0) == key
                }
            if (next >= 0)
                return (galleryGridIndex(gallery, next) - 1).coerceAtLeast(0) to savedOffset()
        }
        return 0 to 0
    }

    fun show(work: WorkSummaryWire, page: Int, replace: Boolean) {
        val hash = routeHash(gallery.route) + "&view=" + encode(work.stableId) + "&index=" + page
        if (replace) replaceCurrentHash(hash)
        else {
            savePosition()
            pushWork(hash)
        }
    }

    fun close() {
        val base = openedFrom()
        if (base == null) writeHash(routeHash(gallery.route), true)
        else {
            returningTo = base
            browserBack()
        }
    }

    // If the reader crossed a page boundary, return the just-viewed card to
    // the current list. A browser-initiated Back follows the original link.
    fun visit(hash: String) {
        val parent = returningTo
        returningTo = null
        if (parent == hash && gallery.viewer?.closing == true) {
            if (gallery.route != gallery.routeAt(hash))
                writeList(routeHash(gallery.route), replace = true, sameScope = true, child = false)
            return
        }
        gallery.restoreLocation(hash)
    }
}
