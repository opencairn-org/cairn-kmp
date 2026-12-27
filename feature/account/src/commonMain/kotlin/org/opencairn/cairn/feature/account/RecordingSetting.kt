package org.opencairn.cairn.feature.account

/** The recorder's switch in the settings; absent on devices that cannot record. */
data class RecordingSetting(
    val keepCpuAwake: Boolean,
    val onChange: (Boolean) -> Unit,
)
