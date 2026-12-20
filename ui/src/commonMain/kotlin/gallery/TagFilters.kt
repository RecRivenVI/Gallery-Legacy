package gallery

enum class TagChoice {
    None,
    Include,
    Exclude,
}

private fun tagKey(label: String) = label.trim().lowercase()

/** The counts here describe only the current result page, once per work. */
fun pageTags(items: List<ContentItem>): List<TagWire> {
    val counts = mutableMapOf<String, TagWire>()
    items.forEach { item ->
        val seen = mutableSetOf<String>()
        item.tags.forEach { tag ->
            val key = tagKey(tag.label)
            if (key.isNotBlank() && seen.add(key)) {
                val previous = counts[key]
                counts[key] = (previous ?: tag).copy(workCount = (previous?.workCount ?: 0) + 1)
            }
        }
    }
    return counts.values.sortedWith(
        compareByDescending<TagWire> { it.workCount }.thenBy { it.label }
    )
}

data class ActiveTag(val label: String, val choice: TagChoice)

fun Route.tagChoices(terms: List<SearchTermWire> = emptyList()): Map<String, ActiveTag> = buildMap {
    fun select(label: String, choice: TagChoice) {
        if (label.isNotBlank()) put(tagKey(label), ActiveTag(label, choice))
    }
    select(tag, TagChoice.Include)
    for (label in tagValues(filters["includeTags"])) select(label, TagChoice.Include)
    for (label in tagValues(filters["excludeTags"])) select(label, TagChoice.Exclude)
    for (term in terms) if (term.field == "tag")
        select(term.value, if (term.exclude) TagChoice.Exclude else TagChoice.Include)
}

fun Map<String, ActiveTag>.choiceFor(label: String) = get(tagKey(label))?.choice ?: TagChoice.None

// An excluded tag disappears from the result set. Keep the original spelling
// and both actions available, including when the query returns no works.
fun Map<String, ActiveTag>.pinSelections(page: List<TagWire>): List<TagWire> {
    if (isEmpty()) return page
    val remaining = page.associateByTo(linkedMapOf()) { tagKey(it.label) }
    return map { (key, tag) -> remaining.remove(key) ?: TagWire(label = tag.label) } +
        remaining.values
}

// A tag can come from a historic link, the search language or a filter.
// Changing its sign replaces just that condition. Offsets are UTF-8 bytes.
fun Route.withTag(
    label: String,
    choice: TagChoice,
    terms: List<SearchTermWire> = emptyList(),
): Route {
    val key = tagKey(label)
    if (key.isEmpty()) return this
    val values = filters.toMutableMap()
    for ((name, mode) in
        listOf("includeTags" to TagChoice.Include, "excludeTags" to TagChoice.Exclude)) {
        val list = tagValues(filters[name]).filterNot { tagKey(it) == key }.toMutableList()
        if (mode == choice) list.add(label)
        if (list.isEmpty()) values.remove(name) else values[name] = tagValue(list)
    }
    val removed = terms.filter { it.field == "tag" && tagKey(it.value) == key }
    val nextQuery =
        if (removed.isEmpty()) query
        else terms.filterNot { it in removed }.joinToString(" ") { it.raw }
    return copy(
        query = nextQuery,
        tag = tag.takeUnless { tagKey(it) == key }.orEmpty(),
        page = 1,
        filters = values,
    )
}

fun Route.withSearchScope(terms: List<SearchTermWire>): Route {
    if (mediaType != "all" || tag.isNotEmpty() || kind == "author" || personalView) return this
    if (
        filters.any { (name, value) ->
            when (name) {
                "platforms" -> false
                "includeTags",
                "excludeTags",
                "myTags" -> tagValues(value).isNotEmpty()
                "favorite",
                "minRating",
                "hideRead" -> value.isNotBlank() && value != "0"
                else -> value.isNotBlank() && value != "all"
            }
        }
    )
        return this
    if (query.isNotBlank() && (terms.isEmpty() || terms.any { it.field != "platform" })) return this
    // A scope may use one platform list or several platform: terms.
    // Do not turn the removal of the last condition into an all-platform feed.
    val selected =
        terms
            .filter { it.field == "platform" && !it.exclude }
            .flatMap { it.value.split(',') }
            .ifEmpty { filters["platforms"].orEmpty().split(',') }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
    return if (selected.size > 1) copy(query = "", filters = filters - "platforms") else this
}
