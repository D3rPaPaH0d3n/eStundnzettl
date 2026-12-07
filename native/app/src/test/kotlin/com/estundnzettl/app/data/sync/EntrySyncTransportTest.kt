package com.estundnzettl.app.data.sync

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okio.Buffer
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntrySyncTransportTest {
    private val a = "12345678-0000-0000-0000-000000000001"
    private val b = "12345678-0000-0000-0000-000000000002"
    private val folder = "https://example.test/cloud/remote.php/dav/files/test/estundnzettl-entry-sync-v1/".toHttpUrl()
    private fun reply(text: String, code: Int = 200) = SyncReply(code, text.encodeToByteArray())
    private fun file(id: String, name: String) = """{"id":"$id","name":"$name"}"""

    @Test fun driveListsAllPagesAndValidatesIdenticalCopiesEvenForKnownBatches(): Unit = runBlocking {
        val http = SyncHttp { req, _ ->
            val url = req.url
            if (url.queryParameter("alt") == "media") reply("ä")
            else {
                assertEquals("appDataFolder", url.queryParameter("spaces"))
                assertTrue(url.queryParameter("q")!!.contains("'$SYNC_NAME_PREFIX'"))
                if (url.queryParameter("pageToken") == null) {
                    reply("""{"files":[${file("1", batchName(a))},${file("backup", "estundnzettl_backup.json")}],"nextPageToken":"a+/="}""")
                } else {
                    assertEquals("a+/=", url.queryParameter("pageToken"))
                    reply("""{"files":[${file("2", batchName(a))},${file("3", batchName(b))}]}""")
                }
            }
        }
        val drive = DriveEntryTransport(http)
        assertEquals(setOf(a, b), drive.listIds())
        assertEquals("ä", drive.read(a))
        val conflict = DriveEntryTransport(SyncHttp { req, limit ->
            if (req.url.encodedPath.endsWith("/2")) reply("a") else http.send(req, limit)
        })
        assertFailsWith<IOException> { conflict.listIds() }
    }

    @Test fun driveAfterLostCreateResponseNeverOverwritesOrCreatesAgain() = runBlocking {
        var created = false
        var posts = 0
        val payload = "{\"x\":\"ö\"}"
        val drive = DriveEntryTransport(SyncHttp { req, _ ->
            when {
                req.method == "POST" -> {
                    ++posts
                    assertEquals("/upload/drive/v3/files", req.url.encodedPath)
                    val body = Buffer().also { req.body!!.writeTo(it) }.readUtf8()
                    assertTrue(payload in body && batchName(a) in body && "appDataFolder" in body)
                    created = true; throw IOException("response lost")
                }
                req.url.queryParameter("alt") == "media" -> reply(payload)
                else -> {
                    assertEquals("GET", req.method)
                    assertTrue("name = '${batchName(a)}'" in req.url.queryParameter("q")!!)
                    reply(if (created) """{"files":[${file("1", batchName(a))}]}""" else """{"files":[]}""")
                }
            }
        })
        assertFailsWith<IOException> { drive.publish(a, payload) }
        drive.publish(a, payload)
        assertFailsWith<IOException> { drive.publish(a, "different") }
        assertEquals(1, posts)
    }

    @Test fun incompleteOrLoopingDriveListingIsNotAnEmptyOrPartialRemote() = runBlocking {
        for (page in listOf("""{"files":[],"incompleteSearch":true}""", """{"files":[],"nextPageToken":"repeat"}""")) {
            assertFailsWith<IOException> { DriveEntryTransport(SyncHttp { _, _ -> reply(page) }).listIds() }
        }
    }

    @Test fun driveChecksConcurrentCreatesAfterPublishingWithoutDownloadingItsOwnNewCopy() = runBlocking {
        for (racingContent in listOf("same", "changed")) {
            var posted = false
            val drive = DriveEntryTransport(SyncHttp { req, _ ->
                when {
                    req.method == "POST" -> { posted = true; reply("""{"id":"own"}""") }
                    req.url.queryParameter("alt") != null -> {
                        assertEquals("/drive/v3/files/racing", req.url.encodedPath)
                        reply(racingContent)
                    }
                    !posted -> reply("""{"files":[]}""")
                    else -> reply("""{"files":[${file("own", batchName(a))},${file("racing", batchName(a))}]}""")
                }
            })
            if (racingContent == "same") drive.publish(a, "same")
            else assertFailsWith<IOException> { drive.publish(a, "same") }
        }
    }

    @Test fun nextcloudConcurrentCreatesAndRetriesOnlyAcceptIdenticalBytes() = runBlocking {
        val store = mutableMapOf<String, ByteArray>()
        val http = SyncHttp { req, _ ->
            assertTrue(req.url.encodedPath.startsWith(folder.encodedPath))
            val key = req.url.pathSegments.last()
            when (req.method) {
                "MKCOL" -> SyncReply(405)
                "PUT" -> {
                    assertEquals("*", req.header("If-None-Match"))
                    val bytes = Buffer().also { req.body!!.writeTo(it) }.readByteArray()
                    if (store.putIfAbsent(key, bytes) != null) SyncReply(412) else SyncReply(201)
                }
                "GET" -> SyncReply(200, checkNotNull(store[key]))
                else -> error("unexpected request")
            }
        }
        val first = NextcloudEntryTransport(http, folder)
        val second = NextcloudEntryTransport(http, folder)
        first.publish(a, "first"); second.publish(b, "second"); second.publish(a, "first")
        assertFailsWith<IOException> { second.publish(a, "other") }
        assertEquals("first", second.read(a)); assertEquals("second", first.read(b))
        assertEquals(setOf(batchName(a), batchName(b)), store.keys)
    }

    @Test fun davListingRequiresSuccessfulCompleteDirectChildrenInItsOwnCollection() {
        fun response(href: String, status: Int = 200) = """<d:response><d:href>$href</d:href><d:propstat><d:prop/><d:status>HTTP/1.1 $status Status</d:status></d:propstat></d:response>"""
        fun listing(vararg entries: String) = """<d:multistatus xmlns:d="DAV:">${entries.joinToString("")}</d:multistatus>"""
        val self = response(folder.encodedPath)
        assertEquals(setOf(a), davIds(folder, listing(self, response(batchName(a)), response("estundnzettl_backup.json"))))
        assertFailsWith<IOException> { davIds(folder, listing(self, response("https://other.example/" + batchName(b)))) }
        assertFailsWith<IOException> { davIds(folder, listing(self, response(batchName(b), 507))) }
        assertFailsWith<IOException> { davIds(folder, "<!DOCTYPE multistatus SYSTEM 'file:///hidden'>" + listing(self)) }
        assertFailsWith<IOException> { davIds(folder, listing(response(batchName(b)))) }
    }

    @Test fun changedAccountsOrServersFailBeforeReadingOrWritingJournal() = runBlocking {
        val about = SyncHttp { req, _ ->
            assertEquals("/drive/v3/about", req.url.encodedPath)
            reply("""{"user":{"permissionId":"id-A","emailAddress":"test@example.test"}}""")
        }
        assertEquals("id-A", bindDrive(about, "test@example.test", null).account)
        assertFailsWith<SecurityException> { bindDrive(about, "previous@example.test", null) }
        assertFailsWith<SecurityException> { bindDrive(about, "test@example.test", "id-B") }
        val base = "https://example.test/cloud/".toHttpUrl()
        var calls = 0
        val ocs = SyncHttp { req, _ ->
            calls++; assertEquals("/cloud/ocs/v1.php/cloud/user", req.url.encodedPath)
            reply("""{"ocs":{"meta":{"statuscode":100},"data":{"id":"Actual UID"}}}""")
        }
        val account = bindNextcloud(ocs, base, null).account
        assertTrue(account.endsWith("/Actual%20UID"))
        assertFailsWith<SecurityException> { bindNextcloud(ocs, base, account.replace("Actual%20UID", "Changed")) }
        assertFailsWith<SecurityException> { bindNextcloud(ocs, base, account.replace("example.test", "different.test")) }
        assertEquals(2, calls) // changed server is refused even before sending an OCS credential
    }

    @Test fun unsafeIdsAndUnboundCredentialsNeverSendARequest() = runBlocking {
        val never = SyncHttp { _, _ -> error("unexpected network") }
        val bound = credentialHttp(never, "secret", folder) { throw SecurityException() }
        for (url in listOf(folder.toString(), "http://example.test/", "https://other.example.test/", "https://example.test/other/")) {
            assertFailsWith<SecurityException> { bound.send(Request.Builder().url(url).build(), 8192) }
        }
        for (id in listOf("../estundnzettl_backup.json", "123", "", "x/$a")) {
            assertFailsWith<IllegalArgumentException> { NextcloudEntryTransport(never, folder).read(id) }
            assertFailsWith<IllegalArgumentException> { DriveEntryTransport(never).publish(id, "{}") }
        }
        assertFailsWith<IllegalArgumentException> { DriveEntryTransport(never).publish(a, "ä".repeat(MAX_BATCH_BYTES / 2 + 1)) }
        assertFalse(batchName(a).endsWith(".json")); assertNull(batchId("estundnzettl_backup.json"))
    }
}
