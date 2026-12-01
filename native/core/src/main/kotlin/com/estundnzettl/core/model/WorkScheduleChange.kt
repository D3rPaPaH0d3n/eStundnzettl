package com.estundnzettl.core.model

import java.time.LocalDate

/** ISO date, Sunday first; one immutable snapshot per change. */
data class WorkScheduleChange(val abDatum: String, val days: List<Int>, val modelId: String? = null) {
    init {
        require(abDatum.length == 10 && LocalDate.parse(abDatum).toString() == abDatum)
        require(days.size == 7 && days.all { it in 0..1440 })
    }
}
