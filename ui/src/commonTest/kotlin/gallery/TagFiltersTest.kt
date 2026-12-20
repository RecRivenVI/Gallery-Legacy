package gallery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TagFiltersTest {
    @Test
    fun selectedTagsRemainActionableOnEmptyPages() {
        val choices =
            Route(tag = "夜景", filters = mapOf("excludeTags" to tagValue(listOf("A,b"))))
                .tagChoices()
        val night = TagWire(label = "夜景", workCount = 5)
        val sea = TagWire(label = "海边", workCount = 7)
        val hidden = TagWire(label = "A,b")
        assertEquals(listOf(night, hidden, sea), choices.pinSelections(listOf(sea, night)))
        assertEquals(listOf(TagWire(label = "夜景"), hidden), choices.pinSelections(emptyList()))
        assertEquals(TagChoice.Exclude, choices.choiceFor("a,b"))
    }

    @Test
    fun countsEachTagOnlyOncePerWork() {
        fun work(vararg labels: String) =
            ContentItem(WorkSummaryWire(tags = labels.map { TagWire(label = it, workCount = 999) }))
        val tags = pageTags(listOf(work(" A ", "A", "a", "空 白", ""), work("a", "a,b")))
        assertEquals(listOf(2L, 1L, 1L), tags.map { it.workCount })
        assertEquals(setOf("a,b", "空 白"), tags.drop(1).map { it.label }.toSet())
    }

    @Test
    fun replacingAPolarityPreservesOtherFieldsAndOpaqueTagValues() {
        val title = SearchTermWire("title", "花 海", raw = "title:\"花 海\"")
        val term = SearchTermWire("tag", "A,b", raw = "tag:A,b")
        val route =
            Route(
                query = title.raw + " " + term.raw,
                tag = "a,B",
                page = 9,
                pageSize = 72,
                filters = mapOf("includeTags" to tagValue(listOf("a,b", "风景")), "pages" to "multi"),
            )
        val next = route.withTag("A,b", TagChoice.Exclude, listOf(title, term))
        assertEquals(title.raw, next.query)
        assertEquals("", next.tag)
        assertEquals(listOf("风景"), tagValues(next.filters["includeTags"]))
        assertEquals(listOf("A,b"), tagValues(next.filters["excludeTags"]))
        assertEquals("multi", next.filters["pages"])
        assertEquals(1, next.page)
        assertEquals(72, next.pageSize)
        assertEquals(TagChoice.Exclude, next.tagChoices().choiceFor("a,B"))
        assertEquals(next, next.withTag("A,b", TagChoice.Exclude))
        assertNull(next.withTag("a,B", TagChoice.None).filters["excludeTags"])
    }

    @Test
    fun removingTheLastConstraintCannotExposeAnUnfilteredMixedFeed() {
        val mixed = SearchTermWire("platform", "pixiv,X", raw = "platform:pixiv,X")
        val base = Route(query = mixed.raw)
        assertEquals(Route(), base.withSearchScope(listOf(mixed)))
        val split = listOf(SearchTermWire("platform", "pixiv"), SearchTermWire("platform", "X"))
        val compound =
            Route(query = "platform:pixiv platform:X", filters = mapOf("includeTags" to "[]"))
        assertEquals(compound.copy(query = ""), compound.withSearchScope(split))
        val personal = base.copy(path = "/@my/favorites")
        assertEquals(personal, personal.withSearchScope(listOf(mixed)))
        val images = base.copy(mediaType = "image")
        assertEquals(images, images.withSearchScope(listOf(mixed)))
        val q = Route(query = "海边", filters = mapOf("platforms" to "pixiv,X"))
        assertEquals(q, q.withSearchScope(emptyList()))
        assertEquals(Route(), q.copy(query = "").withSearchScope(emptyList()))
    }

    @Test
    fun directEntryHasAnExplicitParentWithoutLeakingSearchConditions() {
        val work = Route("/p/pixiv/700/abc", query = "q", page = 3, pageSize = 24)
        assertEquals(Route("/p/pixiv/700", pageSize = 24), work.parent)
        assertEquals(Route(pageSize = 24), work.parent?.parent)
        assertEquals(Route("/f/1"), Route("/f/1/dir").parent)
        assertNull(Route("/f/1").parent)
        assertNull(Route().parent)
        assertEquals("/@my/collections", Route("/@collection/42").parent?.path)
    }
}
