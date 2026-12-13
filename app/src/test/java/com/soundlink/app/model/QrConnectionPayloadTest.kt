package com.soundlink.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrConnectionPayloadTest {

    @Test
    fun hybridLanAndHotspotRoundTrip() {
        val original = QrConnectionPayload(
            name = "Timmy Pixel",
            lanIp = "192.168.1.42",
            port = 45678,
            hotspotSsid = "AndroidShare_9912",
            hotspotPass = "pass1234",
            hotspotIp = "192.168.43.1"
        )
        val encoded = original.toQrString()
        val decoded = QrConnectionPayload.parse(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun lanOnlyRoundTripFiltersLoopback() {
        val original = QrConnectionPayload(
            name = "Phone A",
            lanIp = "127.0.0.1",
            port = 45678
        )
        val decoded = QrConnectionPayload.parse(original.toQrString())
        assertEquals("Phone A", decoded?.name)
        assertNull(decoded?.lanIp)
        assertNull(decoded?.hotspotSsid)
    }

    @Test
    fun rejectsNonSoundLinkQrCodes() {
        assertNull(QrConnectionPayload.parse("https://example.com"))
        assertNull(QrConnectionPayload.parse("""{"app":"other","lanIp":"192.168.1.2"}"""))
    }
}
