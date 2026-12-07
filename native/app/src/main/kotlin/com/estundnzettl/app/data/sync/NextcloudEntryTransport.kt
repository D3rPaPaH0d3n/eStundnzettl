package com.estundnzettl.app.data.sync

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

internal class NextcloudEntryTransport(private val http: SyncHttp, private val folder: HttpUrl) : EntrySyncTransport {
    private var created = false
    override suspend fun listIds(): Set<String> {
        // RFC 4918 Depth: 1 lists the collection's direct children in ONE multistatus response.
        val req = Request.Builder().url(folder).header("Depth", "1").method("PROPFIND",
            """<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
                .toRequestBody("application/xml; charset=utf-8".toMediaType())).build()
        val result = http.send(req, 12 * 1024 * 1024)
        if (result.status == 404) return emptySet()
        return davIds(folder, result.requireStatus(207).text())
    }

    private fun file(id: String) = checkNotNull(folder.resolve(batchName(id)))
    private suspend fun bytes(id: String) = http.send(Request.Builder().url(file(id)).build(), MAX_BATCH_BYTES)
        .requireStatus(200).bytes
    override suspend fun read(id: String) = bytes(id).decodeToString(throwOnInvalidSequence = true)

    override suspend fun publish(id: String, payload: String) {
        val url = file(id)
        val bytes = payloadBytes(payload)
        if (!created) {
            // Single directory under the user's DAV root; a concurrent MKCOL yields 405 (exists).
            http.send(Request.Builder().url(folder).method("MKCOL", null).build(), 8192).requireStatus(201, 405)
            created = true
        }
        val req = Request.Builder().url(url).header("If-None-Match", "*")
            .put(bytes.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        val reply = http.send(req, 8192)
        when (reply.status) {
            201 -> Unit // created, not replaced
            412 -> requireSame(bytes, bytes(id)) // concurrent create, or retry after an interrupted response
            else -> reply.requireStatus(201)
        }
    }
}

/** No entity expansion or external resources. Only known direct children become IDs, never URLs to fetch. */
internal fun davIds(folder: HttpUrl, xml: String): Set<String> {
    fun invalid(): Nothing = throw IOException("Ungültige oder unvollständige WebDAV-Liste")
    // Strict UTF-8 has already been decoded; the parser receives chars, NOT bytes subject to XML re-decoding.
    if ("<!DOCTYPE" in xml) invalid()
    val ids = linkedSetOf<String>()
    var self = false
    var root = false
    var inResponse = false
    var depth = 0
    var propstat = false
    var href: String? = null
    var ok = false
    var text: StringBuilder? = null
    val handler = object : DefaultHandler() {
        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("Externe XML-Referenz")
        override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
            if (++depth > 32) invalid()
            if (depth == 1) { if (uri != "DAV:" || localName != "multistatus") invalid(); root = true }
            if (uri != "DAV:") return
            if (depth == 2 && localName == "response") { inResponse = true; href = null; ok = false }
            if (!inResponse) return
            if (depth == 3 && localName == "propstat") propstat = true
            if ((depth == 3 && localName in setOf("href", "status")) || (depth == 4 && propstat && localName == "status")) {
                text = StringBuilder()
            }
        }
        override fun characters(ch: CharArray, start: Int, length: Int) {
            val buf = text ?: return
            if (length > 8192 - buf.length) invalid()
            buf.append(ch, start, length)
        }
        override fun endElement(uri: String, localName: String, qName: String) {
            if (uri == "DAV:" && inResponse) {
                when {
                    depth == 3 && localName == "href" -> {
                        if (href != null) invalid()
                        href = text?.toString()?.trim(); text = null
                    }
                    localName == "status" && (depth == 3 || (propstat && depth == 4)) -> {
                        // Includes per-resource 507 for a truncated multistatus, even if HTTP itself was 207.
                        if (!davSuccess.matches(text.toString().trim())) invalid()
                        ok = true; text = null
                    }
                    depth == 3 && localName == "propstat" -> propstat = false
                    depth == 2 && localName == "response" -> {
                        if (!ok) invalid()
                        val child = folder.resolve(href?.takeIf { it.isNotBlank() } ?: invalid()) ?: invalid()
                        if (child.scheme != folder.scheme || child.host != folder.host || child.port != folder.port ||
                            child.username.isNotEmpty() || child.password.isNotEmpty() || child.query != null || child.fragment != null) invalid()
                        val parentSegments = folder.pathSegments.dropLastWhile { it.isEmpty() }
                        val segments = child.pathSegments.dropLastWhile { it.isEmpty() }
                        if (segments == parentSegments) self = true
                        else if (segments.dropLast(1) == parentSegments) batchId(segments.last())?.let { ids.add(it) }
                        else invalid()
                        if (ids.size > MAX_BATCH_IDS) invalid()
                        inResponse = false
                    }
                }
            }
            depth--
        }
    }
    SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
        .parse(InputSource(StringReader(xml)), handler)
    if (!root || !self) invalid()
    return ids
}

private val davSuccess = Regex("HTTP/[0-9.]+\\s+2[0-9][0-9](?:\\s+.*)?", RegexOption.IGNORE_CASE)
