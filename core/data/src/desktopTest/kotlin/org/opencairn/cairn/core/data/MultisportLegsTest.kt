package org.opencairn.cairn.core.data

import cairn.v1.Activity
import cairn.v1.ListMultisportLegsResponse
import cairn.v1.MultisportRef
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.opencairn.cairn.core.domain.model.ActivityType
import org.opencairn.cairn.core.domain.model.MultisportLeg
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import cairn.v1.ActivityType as ProtoType

class MultisportLegsTest {
    private fun leg(
        id: String,
        type: ProtoType,
        index: Int,
    ) = Activity(id = id, type = type, multisport = MultisportRef("upload:abc", index, 3))

    @Test
    fun theLegsOfAnEventAreCachedInOrder() =
        runTest {
            val core = FakeCore().signIn()
            core.on("ActivityService/ListMultisportLegs") {
                Reply.Ok(
                    ListMultisportLegsResponse(
                        listOf(
                            leg("a1", ProtoType.ACTIVITY_TYPE_SWIM, 1),
                            leg("a2", ProtoType.ACTIVITY_TYPE_TRANSITION, 2),
                            leg("a3", ProtoType.ACTIVITY_TYPE_RIDE, 3),
                        ),
                    ),
                )
            }
            val repo = ActivityRepositoryImpl(core.db, core.scope, core.dispatchers)
            assertNull(repo.observeMultisportLegs("a1").first().value)
            repo.refreshMultisportLegs("a1").getOrThrow()
            val legs =
                repo
                    .observeMultisportLegs("a1")
                    .first()
                    .value
                    .orEmpty()
            assertEquals(listOf("a1", "a2", "a3"), legs.map { it.id })
            assertEquals(
                listOf(ActivityType.SWIM, ActivityType.TRANSITION, ActivityType.RIDE),
                legs.map { it.type },
            )
            assertEquals(MultisportLeg("upload:abc", 2, 3), legs[1].multisport)
            // Kept for the next visit without the server.
            core.online = false
            assertEquals(
                3,
                repo
                    .observeMultisportLegs("a1")
                    .first()
                    .value
                    ?.size,
            )
        }

    @Test
    fun anOrdinaryActivityIsNoLeg() {
        assertNull(Activity(id = "a9", type = ProtoType.ACTIVITY_TYPE_RUN).toDomain().multisport)
    }
}
