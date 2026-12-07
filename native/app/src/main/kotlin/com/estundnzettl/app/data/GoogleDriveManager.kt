package com.estundnzettl.app.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.estundnzettl.app.data.sync.SYNC_NAME_PREFIX
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google-Drive-Anbindung — Port von GoogleDriveBackupPlugin.java +
 * googleDrive.ts/googleDrivePdfArchive.ts. Auth über den Play-Services
 * AuthorizationClient (Paketname + Signatur müssen dafür als
 * Android-OAuth-Client in der Google Cloud Console registriert sein —
 * für die native App-ID einmalig neu einzurichten).
 *
 * Zwei getrennte Scopes wie im Original:
 *  - Backup:      drive.appdata (unsichtbarer App-Ordner)
 *  - PDF-Archiv:  drive.file (sichtbarer Ordner "eStundnzettl Archiv")
 */
class GoogleDriveManager(
    private val context: Context,
    private val settings: SettingsRepository,
) {

    companion object {
        private const val TAG = "GoogleDrive"
        const val SCOPE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"
        const val SCOPE_FILE = "https://www.googleapis.com/auth/drive.file"
        const val KEY_ACCOUNT_EMAIL = "gdrive_account_email"
        const val KEY_PDF_ACCOUNT_EMAIL = "gdrive_pdf_account_email"
        const val KEY_BACKUP_RECONNECT_REQUIRED = "gdrive_backup_reconnect_required"
        const val KEY_PDF_RECONNECT_REQUIRED = "gdrive_pdf_reconnect_required"
        private const val ARCHIVE_FOLDER_NAME = "eStundnzettl Archiv"

        /** Dateiname vor dem Rebranding — BACKUP_CONFIG.LEGACY_FILENAME. */
        const val LEGACY_BACKUP_FILENAME = "kogler_backup.json"
    }

    class AuthRequiredException(val pendingIntent: PendingIntent?) :
        Exception("Google Drive Anmeldung erforderlich")

    class DriveApiException(
        val operation: String,
        val statusCode: Int,
        /** Grund aus der Fehlerantwort, z. B. "accessNotConfigured". */
        val reason: String? = null,
    ) : Exception(
        "Google Drive $operation fehlgeschlagen (HTTP $statusCode${reason?.let { ", $it" } ?: ""})",
    )

    private fun driveError(operation: String, status: Int, body: String) =
        DriveApiException(operation, status, parseDriveErrorReason(body))

    /** Datei-Metadaten aus dem appDataFolder (Diagnose). */
    data class AppDataFile(
        val id: String,
        val name: String,
        val sizeBytes: Long?,
        /** RFC-3339-Zeitstempel von Drive. */
        val modifiedTime: String?,
    )

    private val json = Json { ignoreUnknownKeys = true }

    // ─── Autorisierung ──────────────────────────────────────────────

    /**
     * Autorisiert den gewünschten Scope. Liefert den Access-Token oder
     * wirft [AuthRequiredException] mit PendingIntent, wenn der Nutzer
     * erst zustimmen muss (Aufrufer startet den Intent-Sender und ruft
     * danach [tokenFromResultIntent] auf).
     */
    suspend fun authorize(scope: String): String {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(scope), Scope("email")))
            .build()
        val result = suspendCancellableCoroutine<AuthorizationResult> { cont ->
            Identity.getAuthorizationClient(context)
                .authorize(request)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { e ->
                    // Ein OAuth-Fehler ist kein Coroutine-Abbruch. Als echte
                    // Exception erreicht er den Aufrufer, wird protokolliert
                    // und kann dem Nutzer verständlich angezeigt werden.
                    if (cont.isActive) cont.resumeWithException(e)
                }
        }
        if (result.hasResolution()) {
            throw AuthRequiredException(result.pendingIntent)
        }
        return result.accessToken ?: throw AuthRequiredException(null)
    }

    /**
     * Token aus dem Ergebnis-Intent der Zustimmung. Wirft die Exception des
     * Dialogs (z. B. ApiException 10), damit der Aufrufer die Ursache zeigt.
     */
    fun tokenFromResultIntent(intent: Intent?): String? =
        Identity.getAuthorizationClient(context)
            .getAuthorizationResultFromIntent(intent)
            .accessToken

    /**
     * Fehler eines nicht erfolgreich beendeten Dialogs. Ein nicht
     * registrierter OAuth-Client (Paketname/SHA-1) endet ebenfalls mit
     * RESULT_CANCELED — erst der Status im Intent unterscheidet ihn vom
     * echten Abbrechen. `null`, wenn der Intent nichts verrät.
     */
    fun failureFromResultIntent(intent: Intent?): Exception? {
        if (intent == null) return null
        return try {
            Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(intent)
            null
        } catch (e: Exception) {
            e
        }
    }

    /** E-Mail des verbundenen Kontos (userinfo mit email-Scope). */
    suspend fun fetchAccountEmail(accessToken: String): String = withContext(Dispatchers.IO) {
        try {
            val res = http("https://www.googleapis.com/oauth2/v3/userinfo", "GET", accessToken)
            if (res.first == 200) {
                json.parseToJsonElement(res.second).jsonObject["email"]?.jsonPrimitive?.content ?: ""
            } else {
                ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    // ─── Drive REST (HttpURLConnection) ─────────────────────────────

    private fun http(
        url: String,
        method: String,
        token: String,
        body: ByteArray? = null,
        contentType: String? = null,
    ): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") connection.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (contentType != null) connection.setRequestProperty("Content-Type", contentType)
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return status to text
        } finally {
            connection.disconnect()
        }
    }

    /**
     * ID der zuletzt geänderten Datei mit diesem Namen.
     *
     * Drive erlaubt mehrere Dateien mit gleichem Namen im selben Ordner.
     * Ohne `orderBy` ist die Trefferreihenfolge undefiniert — Lesen und
     * Schreiben könnten dann dauerhaft auf verschiedene Duplikate zeigen
     * (Upload hält A aktuell, Restore liest den Uraltstand aus B). Deshalb
     * wie findLatestBackupFile der Web-App immer nach `modifiedTime desc`
     * sortieren und genau einen Treffer holen.
     */
    private suspend fun findFileId(token: String, name: String, spaces: String, parentId: String? = null): String? =
        withContext(Dispatchers.IO) {
            // Ohne expliziten Ordner den Space-Wurzelordner einschränken,
            // damit die Suche nicht in andere Ablagen ausgreift.
            val parent = parentId ?: spaces.takeIf { it == "appDataFolder" }
            var query = "name = '$name' and trashed = false"
            if (parent != null) query += " and '$parent' in parents"
            val url = "https://www.googleapis.com/drive/v3/files" +
                "?q=${URLEncoder.encode(query, "UTF-8")}" +
                "&spaces=$spaces" +
                "&orderBy=${URLEncoder.encode("modifiedTime desc", "UTF-8")}" +
                "&pageSize=1&fields=files(id)"
            val (status, bodyText) = http(url, "GET", token)
            if (status != 200) throw driveError("Suche", status, bodyText)
            json.parseToJsonElement(bodyText).jsonObject["files"]?.jsonArray
                ?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
        }

    /**
     * Alle Dateien im appDataFolder (neueste zuerst) — nur für die
     * Diagnose. Bewusst ohne Fehlerzähler/Backoff-Nebenwirkungen: ein
     * Blick in die Diagnose darf den echten Backup-Zustand nicht
     * verändern.
     */
    suspend fun listAppDataFiles(token: String): List<AppDataFile> = withContext(Dispatchers.IO) {
        // The restore picker scans this first page. A long sync history must never hide backups.
        val query = "trashed = false and 'appDataFolder' in parents and not name contains '$SYNC_NAME_PREFIX'"
        val url = "https://www.googleapis.com/drive/v3/files" +
            "?q=${URLEncoder.encode(query, "UTF-8")}" +
            "&spaces=appDataFolder" +
            "&orderBy=${URLEncoder.encode("modifiedTime desc", "UTF-8")}" +
            "&pageSize=100&fields=files(id,name,size,modifiedTime)"
        val (status, bodyText) = http(url, "GET", token)
        if (status != 200) throw driveError("Suche", status, bodyText)
        json.parseToJsonElement(bodyText).jsonObject["files"]?.jsonArray.orEmpty().map { element ->
            val file = element.jsonObject
            AppDataFile(
                id = file["id"]?.jsonPrimitive?.content ?: "",
                name = file["name"]?.jsonPrimitive?.content ?: "",
                sizeBytes = file["size"]?.jsonPrimitive?.content?.toLongOrNull(),
                modifiedTime = file["modifiedTime"]?.jsonPrimitive?.content,
            )
        }
    }

    /**
     * JSON-Backup in den appDataFolder hochladen (Update wenn vorhanden) —
     * Port von uploadOrUpdateFile.
     */
    suspend fun uploadOrUpdateBackup(token: String, fileName: String, content: String): Unit =
        withContext(Dispatchers.IO) {
            val existingId = findFileId(token, fileName, spaces = "appDataFolder")
            if (existingId != null) {
                val (status, bodyText) = http(
                    "https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=media",
                    "PATCH", token, content.toByteArray(), "application/json",
                )
                if (status !in 200..299) throw driveError("Update", status, bodyText)
            } else {
                uploadMultipart(
                    token,
                    metadata = """{"name":${json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(fileName))},"parents":["appDataFolder"]}""",
                    content = content.toByteArray(),
                    contentType = "application/json",
                )
            }
        }

    /**
     * Datei-Inhalt anhand der Drive-ID. Die Restore-Auswahl kennt die IDs
     * bereits aus [listAppDataFiles] und muss nicht erneut suchen.
     */
    suspend fun downloadFileContent(token: String, fileId: String): String = withContext(Dispatchers.IO) {
        val (status, bodyText) = http(
            "https://www.googleapis.com/drive/v3/files/$fileId?alt=media", "GET", token,
        )
        if (status !in 200..299) throw driveError("Download", status, bodyText)
        bodyText
    }

    /**
     * PDF in den sichtbaren Ordner "eStundnzettl Archiv" hochladen —
     * Port von uploadPdfArchiveFile (drive.file-Scope).
     */
    suspend fun uploadPdfArchive(token: String, fileName: String, bytes: ByteArray): Unit =
        withContext(Dispatchers.IO) {
            val folderId = ensureArchiveFolder(token)
            val existingId = findFileId(token, fileName, spaces = "drive", parentId = folderId)
            if (existingId != null) {
                val (status, bodyText) = http(
                    "https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=media",
                    "PATCH", token, bytes, "application/pdf",
                )
                if (status !in 200..299) throw driveError("Update", status, bodyText)
            } else {
                uploadMultipart(
                    token,
                    metadata = """{"name":${json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(fileName))},"parents":["$folderId"]}""",
                    content = bytes,
                    contentType = "application/pdf",
                )
            }
        }

    private suspend fun ensureArchiveFolder(token: String): String = withContext(Dispatchers.IO) {
        val query = "name = '$ARCHIVE_FOLDER_NAME' and mimeType = 'application/vnd.google-apps.folder' and trashed = false"
        val url = "https://www.googleapis.com/drive/v3/files?q=${URLEncoder.encode(query, "UTF-8")}&fields=files(id)"
        val (status, bodyText) = http(url, "GET", token)
        if (status == 200) {
            val id = json.parseToJsonElement(bodyText).jsonObject["files"]?.jsonArray
                ?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
            if (id != null) return@withContext id
        }
        val meta = """{"name":"$ARCHIVE_FOLDER_NAME","mimeType":"application/vnd.google-apps.folder"}"""
        val (createStatus, createBody) = http(
            "https://www.googleapis.com/drive/v3/files?fields=id",
            "POST", token, meta.toByteArray(), "application/json",
        )
        if (createStatus !in 200..299) throw driveError("Archiv-Ordner", createStatus, createBody)
        json.parseToJsonElement(createBody).jsonObject["id"]?.jsonPrimitive?.content
            ?: throw Exception("Archiv-Ordner ohne ID")
    }

    private fun uploadMultipart(token: String, metadata: String, content: ByteArray, contentType: String) {
        val boundary = "estundnzettl_boundary"
        val head = (
            "--$boundary\r\n" +
                "Content-Type: application/json; charset=UTF-8\r\n\r\n" +
                metadata + "\r\n" +
                "--$boundary\r\n" +
                "Content-Type: $contentType\r\n\r\n"
            ).toByteArray()
        val tail = "\r\n--$boundary--".toByteArray()
        val body = head + content + tail
        val (status, bodyText) = http(
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
            "POST", token, body, "multipart/related; boundary=$boundary",
        )
        if (status !in 200..299) {
            Log.w(TAG, "Drive-Upload fehlgeschlagen (HTTP $status): ${bodyText.take(200)}")
            throw driveError("Upload", status, bodyText)
        }
    }
}
