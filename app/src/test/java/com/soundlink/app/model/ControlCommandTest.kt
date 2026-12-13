package com.soundlink.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControlCommandTest {

    @Test
    fun shareStateRoundTripsWithDetail() {
        val original = ControlCommand.ShareState(
            sharing = true,
            source = AudioSourceType.SYSTEM_AUDIO,
            detail = "YouTube、Spotify"
        )
        val parsed = ControlCommand.parse(original.toJson())
        assertEquals(original, parsed)
    }

    @Test
    fun listenStateRoundTrips() {
        val original = ControlCommand.ListenState(listening = false)
        assertEquals(original, ControlCommand.parse(original.toJson()))
    }

    @Test
    fun pingAndPongRoundTripTimestamps() {
        val ping = ControlCommand.Ping(sentAtMs = 123_456_789L)
        val pong = ControlCommand.Pong(sentAtMs = 987_654_321L)
        assertEquals(ping, ControlCommand.parse(ping.toJson()))
        assertEquals(pong, ControlCommand.parse(pong.toJson()))
    }

    @Test
    fun unknownOrMalformedJsonReturnsNull() {
        assertNull(ControlCommand.parse("""{"cmd":"UNKNOWN"}"""))
        assertNull(ControlCommand.parse("not-json"))
        assertNull(ControlCommand.parse(""))
    }
}
