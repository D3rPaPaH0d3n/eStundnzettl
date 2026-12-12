package com.estundnzettl.core.backup

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Durable preferences only. A null template uses the locale default; "" is intentional. */
data class PdfDeliverySettings(
    val preferredComponent: String? = null,
    val usePreferredTarget: Boolean = false,
    val emailRecipient: String = "",
    val customSubjectTemplate: String? = null,
    val customMessageTemplate: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("preferredComponent", preferredComponent?.let(::JsonPrimitive) ?: JsonNull)
        put("usePreferredTarget", usePreferredTarget)
        put("emailRecipient", emailRecipient)
        put("customSubjectTemplate", customSubjectTemplate?.let(::JsonPrimitive) ?: JsonNull)
        put("customMessageTemplate", customMessageTemplate?.let(::JsonPrimitive) ?: JsonNull)
    }

    companion object {
        // Android ComponentName.flattenToString(), including a relative activity name.
        fun validComponent(value: String): Boolean = componentPattern.matches(value)
        private val componentPattern = Regex("""[^\s/]+/[^\s/]+""")

        /** Reject an incomplete record as a unit: missing fields must never reset local values. */
        fun fromJson(value: JsonElement?): PdfDeliverySettings? {
            val obj = value as? JsonObject ?: return null
            fun string(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val target = string("preferredComponent")
            val subject = string("customSubjectTemplate")
            val message = string("customMessageTemplate")
            if (target == null && obj["preferredComponent"] != JsonNull) return null
            if (subject == null && obj["customSubjectTemplate"] != JsonNull) return null
            if (message == null && obj["customMessageTemplate"] != JsonNull) return null
            val direct = (obj["usePreferredTarget"] as? JsonPrimitive)
                ?.takeUnless { it.isString }?.booleanOrNull ?: return null
            if (target?.let(::validComponent) == false || (direct && target == null)) return null
            return PdfDeliverySettings(target, direct, string("emailRecipient") ?: return null, subject, message)
        }
    }
}
