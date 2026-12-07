package com.estundnzettl.app.data.sync

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class SyncReply(val status: Int, val bytes: ByteArray = byteArrayOf()) {
    fun requireStatus(vararg accepted: Int): SyncReply {
        if (status == 401) throw SecurityException("Cloud-Anmeldung erforderlich")
        if (status !in accepted) throw IOException("Sync-Anfrage fehlgeschlagen (HTTP $status)")
        return this
    }

    fun text(): String = bytes.decodeToString(throwOnInvalidSequence = true)
}

internal fun interface SyncHttp {
    suspend fun send(request: Request, limit: Int): SyncReply
}

internal object EntrySyncHttp : SyncHttp {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS)
        .build()

    // No credential-bearing redirects, no payload/error logging and no automatic write retries.
    // Bound the *decoded* stream as Content-Length may be unknown (gzip/chunked responses).
    override suspend fun send(request: Request, limit: Int): SyncReply = suspendCancellableCoroutine { cont ->
        require(request.url.isHttps)
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        if (!it.isSuccessful) return@use SyncReply(it.code)
                        if (it.body.contentLength() > limit) throw IOException("Sync-Antwort zu groß")
                        val input = it.body.byteStream()
                        val output = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            if (n > limit - output.size()) throw IOException("Sync-Antwort zu groß")
                            output.write(buf, 0, n)
                        }
                        SyncReply(it.code, output.toByteArray())
                    }
                    cont.resume(result)
                } catch (e: Exception) { cont.resumeWithException(e) }
            }
        })
    }
}
