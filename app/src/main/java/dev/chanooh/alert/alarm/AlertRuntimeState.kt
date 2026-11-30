package dev.chanooh.alert.alarm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class RingingState(
    val criticalActive: Boolean = false,
    val criticalTitle: String = "",
    val urgentActive: Boolean = false,
    val urgentTitle: String = ""
) {
    val anyRinging: Boolean get() = criticalActive || urgentActive
}

object AlertRuntimeState {
    private val state = MutableStateFlow(RingingState())
    val ringing: StateFlow<RingingState> = state.asStateFlow()

    fun setCritical(active: Boolean, title: String = "") {
        state.update {
            it.copy(
                criticalActive = active,
                criticalTitle = if (active) title else ""
            )
        }
    }

    fun setUrgent(active: Boolean, title: String = "") {
        state.update {
            it.copy(
                urgentActive = active,
                urgentTitle = if (active) title else ""
            )
        }
    }
}
