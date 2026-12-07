package com.estundnzettl.app.data.sync

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.Request

internal fun noAccount(): Nothing = throw SecurityException("Cloud-Konto nicht verbunden oder geändert")

// Tokens are neither stored in the account key nor passed to another origin (including on redirects).
internal fun credentialHttp(inner: SyncHttp, authorization: String, base: HttpUrl, validate: suspend () -> Unit): SyncHttp =
    SyncHttp { req, limit ->
        if (!req.url.isHttps || req.url.host != base.host || req.url.port != base.port ||
            req.url.username.isNotEmpty() || req.url.password.isNotEmpty() || !req.url.encodedPath.startsWith(base.encodedPath)) noAccount()
        validate()
        inner.send(req.newBuilder().header("Authorization", authorization).build(), limit)
    }

internal class BoundEntrySync(val account: String, val transport: EntrySyncTransport)

internal suspend fun bindDrive(http: SyncHttp, selected: String, expected: String?): BoundEntrySync {
    val req = Request.Builder().url("https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,permissionId)").build()
    val user = http.send(req, 32 * 1024).requireStatus(200).obj()["user"]?.jsonObject ?: noAccount()
    val email = user.string("emailAddress")?.takeIf { it.isNotBlank() } ?: noAccount()
    // Reject even during first setup if the actual token differs from the concrete account shown in the UI.
    if (!selected.equals(email, ignoreCase = true)) noAccount()
    val account = user.string("permissionId")?.takeIf { it.isNotBlank() } ?: noAccount()
    if (expected != null && account != expected) noAccount()
    return BoundEntrySync(account, DriveEntryTransport(http))
}

internal suspend fun bindNextcloud(http: SyncHttp, base: HttpUrl, expected: String?): BoundEntrySync {
    val files = checkNotNull(base.resolve("remote.php/dav/files/"))
    if (expected != null && expected.substringBeforeLast('/') + "/" != files.toString()) noAccount()
    val req = Request.Builder().url(checkNotNull(base.resolve("ocs/v1.php/cloud/user?format=json")))
        .header("OCS-APIRequest", "true").header("Accept", "application/json").build()
    // A login name can be an alias/mail. Never guess the DAV uid or trust a cached previous OCS response.
    val ocs = http.send(req, 128 * 1024).requireStatus(200).obj()["ocs"]?.jsonObject ?: noAccount()
    if (ocs["meta"]?.jsonObject?.get("statuscode")?.jsonPrimitive?.content !in setOf("100", "200")) noAccount()
    val uid = ocs["data"]?.jsonObject?.string("id")?.takeIf {
        it.isNotBlank() && it !in setOf(".", "..") && it.none { c -> c == '/' || c == '\\' || c.isISOControl() }
    } ?: noAccount()
    val davRoot = files.newBuilder().addPathSegment(uid).build()
    if (expected != null && davRoot.toString() != expected) noAccount()
    val folder = davRoot.newBuilder().addPathSegment("estundnzettl-entry-sync-v1").addPathSegment("").build()
    return BoundEntrySync(davRoot.toString(), NextcloudEntryTransport(http, folder))
}
