package org.opencairn.cairn.feature.activities

import org.opencairn.cairn.core.domain.model.MultisportLeg
import kotlin.test.Test
import kotlin.test.assertEquals

class MultisportGroupingTest {
    private fun leg(
        id: String,
        group: String,
        index: Int,
    ) = activity(id).copy(multisport = MultisportLeg(group, index, 5))

    @Test
    fun legsThatFollowEachOtherBecomeOneEntryInTheOrderTheyWereDone() {
        // Newest first, as the list comes: the run was the last leg.
        val list = listOf(activity("a"), leg("run", "g", 5), leg("ride", "g", 3), leg("swim", "g", 1), activity("b"))
        val entries = groupMultisport(list)
        assertEquals(listOf("a", "event:g:swim", "b"), entries.map { it.key })
        val event = entries[1] as ActivityEntry.Event
        assertEquals(listOf("swim", "ride", "run"), event.legs.map { it.id })
    }

    @Test
    fun aLegOnItsOwnStaysARow() {
        // A filter for runs leaves one leg of each event.
        val entries = groupMultisport(listOf(leg("run1", "g1", 5), leg("run2", "g2", 5), activity("c")))
        assertEquals(listOf("run1", "run2", "c"), entries.map { it.key })
    }

    @Test
    fun anEventThatComesApartHasAKeyForEachPart() {
        // Sorted by distance, another activity sits between the runs and the swims of one event.
        val list =
            listOf(leg("run2", "g", 7), leg("run1", "g", 5), activity("x"), leg("swim2", "g", 3), leg("swim1", "g", 1))
        val keys = groupMultisport(list).map { it.key }
        assertEquals(listOf("event:g:run1", "x", "event:g:swim1"), keys)
        assertEquals(keys.size, keys.toSet().size)
    }
}
