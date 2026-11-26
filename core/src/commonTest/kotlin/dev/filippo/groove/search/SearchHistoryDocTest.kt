package dev.filippo.groove.search

import kotlin.test.Test
import kotlin.test.assertEquals

class SearchHistoryDocTest {
    private fun item(id: String, at: Long) = RecentSearch(RecentKind.ARTIST, id, id, at = at)

    @Test
    fun keepsTheNewestOpeningOfEachItem() {
        val a = SearchHistoryDoc(listOf(item("x", 10), item("y", 5)))
        val b = SearchHistoryDoc(listOf(item("x", 3), item("z", 20)))
        assertEquals(listOf("z", "x", "y"), a.merge(b).items.map { it.id })
        assertEquals(10, a.merge(b).items.first { it.id == "x" }.at)
    }

    @Test
    fun removalOnOneDeviceSticksUnlessOpenedAgainLater() {
        val phone = SearchHistoryDoc(listOf(item("x", 10), item("y", 12)))
        val mac = SearchHistoryDoc(removed = mapOf("ARTIST:x" to 15, "ARTIST:y" to 11))
        assertEquals(listOf("y"), phone.merge(mac).items.map { it.id })
    }

    @Test
    fun clearDropsOlderItemsEverywhere() {
        val phone = SearchHistoryDoc(listOf(item("x", 10), item("y", 30)))
        val mac = SearchHistoryDoc(clearedAt = 20, removed = mapOf("ARTIST:z" to 5))
        val merged = phone.merge(mac)
        assertEquals(listOf("y"), merged.items.map { it.id })
        assertEquals(emptyMap(), merged.removed)
    }

    @Test
    fun capsTheList() {
        val doc = SearchHistoryDoc((1..30).map { item("$it", it.toLong()) })
        assertEquals(SearchHistoryDoc.MAX_ITEMS, doc.merge(SearchHistoryDoc()).items.size)
    }
}
