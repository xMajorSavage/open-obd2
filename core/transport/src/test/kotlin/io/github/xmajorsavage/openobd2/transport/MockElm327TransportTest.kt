package io.github.xmajorsavage.openobd2.transport

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MockElm327TransportTest {

    private fun connected() = MockElm327Transport(responseDelayMs = 0).also { runBlocking { it.connect() } }

    @Test
    fun connectChangesState() = runBlocking {
        val t = MockElm327Transport(responseDelayMs = 0)
        assertEquals(ConnectionState.DISCONNECTED, t.connectionState.value)
        t.connect()
        assertEquals(ConnectionState.CONNECTED, t.connectionState.first())
        t.disconnect()
        assertEquals(ConnectionState.DISCONNECTED, t.connectionState.value)
    }

    @Test(expected = TransportException::class)
    fun sendingWhileDisconnectedFails() = runBlocking {
        MockElm327Transport(responseDelayMs = 0).sendCommand("ATZ")
        Unit
    }

    @Test
    fun resetAndEchoSettings() = runBlocking {
        val t = connected()
        assertTrue(t.sendCommand("ATZ").contains("ELM327 v1.5"))
        assertEquals("OK", t.sendCommand("ATE0").trim())
        val r = t.sendCommand("010C")
        assertFalse("echo should be off", r.contains("010C"))
        assertTrue(r.replace(" ", "").contains("410C"))
    }

    @Test
    fun spacesCanBeTurnedOff() = runBlocking {
        val t = connected()
        t.sendCommand("ATE0"); t.sendCommand("ATS0")
        val r = t.sendCommand("010D").trim()
        assertFalse(r.contains(" "))
        assertTrue(r.startsWith("410D"))
    }

    @Test
    fun voltageIsReported() = runBlocking {
        val t = connected()
        t.sendCommand("ATE0")
        assertTrue(t.sendCommand("ATRV").trim().matches(Regex("\\d+\\.\\dV")))
    }

    @Test
    fun readsStoredAndPendingDtcsAndClearsThem() = runBlocking {
        val t = connected()
        t.sendCommand("ATE0"); t.sendCommand("ATS0")
        assertEquals("430203000420", t.sendCommand("03").trim())
        assertEquals("47010171", t.sendCommand("07").trim())
        assertEquals("44", t.sendCommand("04").trim())
        assertEquals("4300", t.sendCommand("03").trim())
        assertEquals("4700", t.sendCommand("07").trim())
    }

    @Test
    fun vinIsMultiFrame() = runBlocking {
        val t = connected()
        t.sendCommand("ATE0")
        val r = t.sendCommand("0902")
        assertTrue(r.contains("0:"))
        assertTrue(r.contains("49 02 01"))
    }

    @Test
    fun unknownCommandReturnsQuestionMark() = runBlocking {
        val t = connected()
        assertTrue(t.sendCommand("ZZ").trim().endsWith("?"))
        assertEquals("NO DATA", t.sendCommand("0155").trim().let { if (it.startsWith("0155")) it.substringAfter("\r").trim() else it })
    }

    @Test
    fun dtcEncoding() {
        assertEquals(listOf(0x03, 0x00), MockElm327Transport.encodeDtc("P0300"))
        assertEquals(listOf(0x04, 0x20), MockElm327Transport.encodeDtc("P0420"))
        assertEquals(listOf(0xC1, 0x23), MockElm327Transport.encodeDtc("U0123"))
    }
}
