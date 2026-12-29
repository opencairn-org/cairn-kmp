package org.opencairn.cairn.feature.activities

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.Activity
import org.opencairn.cairn.core.domain.model.Meters
import org.opencairn.cairn.core.domain.model.MultisportLeg
import org.opencairn.cairn.ui.design.components.SportIcon
import org.opencairn.cairn.ui.design.components.label
import org.opencairn.cairn.ui.design.format.DateFormatters
import org.opencairn.cairn.ui.design.format.Formatters
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.multisport_badge
import org.opencairn.cairn.ui.design.resources.multisport_leg_of
import org.opencairn.cairn.ui.design.resources.multisport_total
import kotlin.time.Duration

/**
 * The legs of the multisport event an activity belongs to, in order, the transitions included.
 * The leg on screen is marked; the others open with a tap. Until the legs are loaded only the
 * position is shown.
 */
@Composable
internal fun MultisportLegs(
    current: Activity,
    legs: List<Activity>,
    formatters: Formatters,
    onOpen: (String) -> Unit,
) {
    val position = current.multisport ?: return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(Res.string.multisport_badge) + " · " +
                stringResource(Res.string.multisport_leg_of, position.index, position.count),
            style = MaterialTheme.typography.titleSmall,
        )
        if (legs.size > 1) {
            Text(
                stringResource(Res.string.multisport_total, eventTotals(legs, formatters)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            legs.forEach { leg ->
                FilterChip(
                    selected = leg.id == current.id,
                    onClick = { if (leg.id != current.id) onOpen(leg.id) },
                    label = { Text(leg.type.label() + " · " + formatters.clock(leg.elapsed)) },
                    leadingIcon = { SportIcon(leg.type, modifier = Modifier.size(18.dp)) },
                )
            }
        }
    }
}

/** Marks a list row as one leg of a multisport event. */
@Composable
internal fun MultisportBadge(leg: MultisportLeg) {
    Text(
        stringResource(Res.string.multisport_badge) + " " + leg.index + "/" + leg.count,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** A row of the activity list: an activity by itself, or the legs of one multisport event together. */
sealed interface ActivityEntry {
    val key: String

    data class Single(
        val activity: Activity,
    ) : ActivityEntry {
        override val key: String get() = activity.id
    }

    /** [legs] in the order they were done; the list leaves the transitions out. */
    data class Event(
        val group: String,
        val legs: List<Activity>,
    ) : ActivityEntry {
        // An event can come apart into several entries; the first leg tells them apart.
        override val key: String get() = "event:$group:${legs.firstOrNull()?.id}"
    }
}

/**
 * Puts the legs of a multisport event that follow each other in [activities] into one entry.
 * A leg that stands alone (the others filtered out, or not loaded yet) stays a row of its own.
 */
fun groupMultisport(activities: List<Activity>): List<ActivityEntry> {
    val entries = ArrayList<ActivityEntry>()
    var run = ArrayList<Activity>()

    fun close() {
        when {
            run.size > 1 -> {
                entries +=
                    ActivityEntry.Event(run.first().multisport!!.group, run.sortedBy { it.multisport?.index })
            }

            else -> {
                run.forEach { entries += ActivityEntry.Single(it) }
            }
        }
        run = ArrayList()
    }
    for (activity in activities) {
        val group = activity.multisport?.group
        if (group == null || group != run.lastOrNull()?.multisport?.group) close()
        if (group == null) entries += ActivityEntry.Single(activity) else run += activity
    }
    close()
    return entries
}

/** "42.2 km · 3:10:05": what the legs add up to. With all legs given, the time includes the transitions. */
internal fun eventTotals(
    legs: List<Activity>,
    formatters: Formatters,
): String {
    val metres = legs.sumOf { it.summary.distance?.value ?: 0.0 }
    val time = legs.fold(Duration.ZERO) { sum, leg -> sum + leg.elapsed }
    return formatters.distance(Meters(metres)) + " · " + formatters.duration(time)
}

/** The legs of one multisport event as one block of the list: what it adds up to, then each leg. */
@Composable
fun MultisportEntry(
    event: ActivityEntry.Event,
    formatters: Formatters,
    dates: DateFormatters,
    onOpen: (String) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(Res.string.multisport_badge),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            event.legs.forEach { SportIcon(it.type, modifier = Modifier.size(16.dp)) }
            Text(
                eventTotals(event.legs, formatters),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        event.legs.forEach { leg -> ActivityRow(leg, formatters, dates, onClick = { onOpen(leg.id) }) }
    }
}
