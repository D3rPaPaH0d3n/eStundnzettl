package com.estundnzettl.app.data

import org.junit.Assert.*
import org.junit.Test

class NextcloudTransportTest {
    @Test fun preservesHttpsServerWithPortAndSubpath() {
        assertEquals("https://cloud.example:8443/nc", nextcloudHttps("cloud.example:8443/nc", typedServer = true))
        assertEquals("https://cloud.example/poll?t=1", nextcloudHttps("https://cloud.example/poll?t=1"))
    }
    @Test fun blocksHttpForTypedStoredAndReturnedAddresses() {
        for (typed in listOf(true, false)) for (address in listOf("http://cloud.example", "HTTP://cloud.example", "ftp://cloud.example", "https://user@cloud.example", "https:///")) {
            assertTrue(runCatching { nextcloudHttps(address, typed) }.exceptionOrNull() is NextcloudHttpsRequired)
        }
        assertTrue(runCatching { nextcloudHttps("/poll") }.exceptionOrNull() is NextcloudHttpsRequired)
    }
}
