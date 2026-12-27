package org.opencairn.cairn.app.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Typed navigation keys; features reference these, never each other. */
sealed interface Route : NavKey {
    @Serializable data object Overview : Route

    @Serializable data object Activities : Route

    /** Record an activity with this device; only in the bottom bar where the device can. */
    @Serializable data object Record : Route

    /** Training load, with statistics and the heatmap behind it. */
    @Serializable data object Analysis : Route

    @Serializable data object Stats : Route

    @Serializable data object Heatmap : Route

    /** The account landing page behind the avatar in the bottom bar. */
    @Serializable data object Account : Route

    @Serializable data object AthleteProfile : Route

    @Serializable data class MetricHistory(
        val key: String,
    ) : Route

    @Serializable data object Gear : Route

    @Serializable data class GearDetail(
        val id: String,
    ) : Route

    /** Null id creates a new item. */
    @Serializable data class GearEdit(
        val id: String?,
    ) : Route

    @Serializable data object Records : Route

    @Serializable data class RecordHistory(
        val activityType: String,
        val metric: String,
        val windowKind: String,
        val windowValue: Int,
    ) : Route

    @Serializable data object Notifications : Route

    /** The connected services and their sync state. */
    @Serializable data object Connections : Route

    @Serializable data class ConnectionDetail(
        val id: String,
    ) : Route

    @Serializable data object Settings : Route

    @Serializable data object About : Route

    /** Approve another device's sign-in code (reached from Settings). */
    @Serializable data object ApproveDevice : Route

    @Serializable data class ActivityDetail(
        val id: String,
    ) : Route

    @Serializable data class ActivityMap(
        val id: String,
    ) : Route

    @Serializable data class ActivityStreams(
        val id: String,
    ) : Route
}

/** The bottom-bar destinations, in order; [recording] puts the record tab in the middle. */
fun topLevelRoutes(recording: Boolean): List<Route> =
    listOfNotNull(
        Route.Overview,
        Route.Activities,
        Route.Record.takeIf { recording },
        Route.Analysis,
        Route.Account,
    )
