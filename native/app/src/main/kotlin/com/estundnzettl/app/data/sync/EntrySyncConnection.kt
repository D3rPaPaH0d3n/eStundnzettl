package com.estundnzettl.app.data.sync

import android.content.Context
import com.estundnzettl.app.data.GoogleDriveManager
import com.estundnzettl.app.data.NextcloudManager
import com.estundnzettl.app.data.SecretStore
import com.estundnzettl.app.data.SettingsRepository
import com.estundnzettl.app.data.db.AppDatabase
import com.estundnzettl.app.data.nextcloudHttps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

internal const val ENTRY_SYNC_DRIVE_EMAIL = "entry_sync_drive_email"

internal suspend fun SettingsRepository.syncDriveLabel(): String? {
    val backup = getString(GoogleDriveManager.KEY_ACCOUNT_EMAIL)?.trim().orEmpty()
    return if (backup.isNotEmpty()) backup.takeUnless { getBoolean(GoogleDriveManager.KEY_BACKUP_RECONNECT_REQUIRED) }
    else getString(ENTRY_SYNC_DRIVE_EMAIL)?.trim()?.takeIf(String::isNotBlank)
}

/** Resolve the already-connected account without consent dialogs or touching backup flags. */
suspend fun syncAccount(context: Context, provider: String): String = openConnection(context, provider, null).account

/** Every new worker/run re-verifies the identity of the *actual* credentials before any journal I/O. */
suspend fun entrySyncTransport(context: Context, provider: String, expectedAccount: String): EntrySyncTransport {
    if (expectedAccount.isBlank()) noAccount()
    return openConnection(context, provider, expectedAccount).transport
}

private suspend fun openConnection(context: Context, provider: String, expected: String?): BoundEntrySync = withContext(Dispatchers.IO) {
    val ctx = context.applicationContext
    val settings = SettingsRepository(AppDatabase.get(ctx).settingsDao())
    when (provider) {
        "drive" -> {
            suspend fun label() = settings.syncDriveLabel() ?: noAccount()
            val selected = label()
            val manager = GoogleDriveManager(ctx, settings)
            val token = try { withTimeoutOrNull(30_000) { manager.authorize(GoogleDriveManager.SCOPE_APPDATA) } }
                catch (_: GoogleDriveManager.AuthRequiredException) { noAccount() }
                ?: throw IOException("Zeitüberschreitung bei der Drive-Anmeldung")
            // Fixed token: even if Play Services later chooses another user, no HTTP call silently follows it.
            val http = credentialHttp(EntrySyncHttp, "Bearer $token", "https://www.googleapis.com/".toHttpUrl()) {
                if (label() != selected) noAccount()
            }
            bindDrive(http, selected, expected)
        }
        "nextcloud" -> {
            val manager = NextcloudManager(settings, SecretStore(ctx))
            val c = manager.getCredentials() ?: noAccount()
            val base = (nextcloudHttps(c.url).trimEnd('/') + "/").toHttpUrl()
            if (base.query != null || ':' in c.user || c.user.isBlank() || c.appPassword.isBlank()) noAccount()
            val auth = Credentials.basic(c.user, c.appPassword, Charsets.UTF_8)
            val http = credentialHttp(EntrySyncHttp, auth, base) { if (manager.getCredentials() != c) noAccount() }
            bindNextcloud(http, base, expected)
        }
        else -> throw IllegalArgumentException("Unbekanntes Sync-Ziel")
    }
}
