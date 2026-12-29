package org.opencairn.cairn.feature.account

import org.opencairn.cairn.core.domain.model.RecordingSettings

/** The recorder's switches in the settings; absent on devices that cannot record. */
data class RecordingSetting(
    val settings: RecordingSettings,
    val onChange: ((RecordingSettings) -> RecordingSettings) -> Unit,
)
