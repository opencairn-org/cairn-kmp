package org.opencairn.cairn.feature.activities

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.opencairn.cairn.core.domain.model.Activity
import org.opencairn.cairn.core.domain.model.MultisportLeg
import org.opencairn.cairn.ui.design.components.SportIcon
import org.opencairn.cairn.ui.design.components.label
import org.opencairn.cairn.ui.design.format.Formatters
import org.opencairn.cairn.ui.design.resources.Res
import org.opencairn.cairn.ui.design.resources.multisport_badge
import org.opencairn.cairn.ui.design.resources.multisport_leg_of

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
