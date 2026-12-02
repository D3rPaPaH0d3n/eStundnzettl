package com.estundnzettl.app.data

import java.net.URI

internal class NextcloudHttpsRequired : IllegalArgumentException("Nextcloud benötigt eine gültige HTTPS-Adresse. Bitte mit HTTPS neu verbinden.")

/** Only typed server addresses may omit the scheme. Returned endpoints must be absolute. */
internal fun nextcloudHttps(value: String, typedServer: Boolean = false): String {
    val input = value.trim()
    val address = if (typedServer && "://" !in input) "https://$input" else input
    val uri = runCatching { URI(address) }.getOrNull()
    if (uri == null || !uri.scheme.equals("https", true) || uri.host.isNullOrEmpty() ||
        uri.rawUserInfo != null || uri.rawFragment != null || (typedServer && uri.rawQuery != null)) {
        throw NextcloudHttpsRequired()
    }
    return address
}
