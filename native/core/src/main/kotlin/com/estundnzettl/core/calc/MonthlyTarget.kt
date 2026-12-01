package com.estundnzettl.core.calc

const val MAX_MONTHLY_TARGET_MINUTES: Int = 31 * 24 * 60

fun normalizeMonthlyTargetMinutes(value: Int?): Int? =
    value?.takeIf { it in 1..MAX_MONTHLY_TARGET_MINUTES }

fun parseMonthlyTargetInput(value: String): Int? {
    val match = Regex("^(\\d{1,3}):([0-5]\\d)$").matchEntire(value.trim()) ?: return null
    return normalizeMonthlyTargetMinutes(match.groupValues[1].toInt() * 60 + match.groupValues[2].toInt())
}

fun formatMonthlyTargetInput(minutes: Int?): String {
    val value = normalizeMonthlyTargetMinutes(minutes) ?: return ""
    return "${value / 60}:${(value % 60).toString().padStart(2, '0')}"
}
