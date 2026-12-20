package io.github.xmajorsavage.openobd2.protocol

import io.github.xmajorsavage.openobd2.transport.ConnectionState
import io.github.xmajorsavage.openobd2.transport.MockElm327Transport
import io.github.xmajorsavage.openobd2.transport.ObdTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Transport that replays canned responses. */
class FakeTransport(private val responses: Map<String, String>) : ObdTransport {
    override val name = "fake"
    private val state = MutableStateFlow(ConnectionState.CONNECTED)
    override val connectionState: StateFlow<ConnectionState> = state
    val sent = mutableListOf<String>()
    override suspend fun connect() {}
    override suspend fun disconnect() {}
    override suspend fun sendCommand(cmd: String): String {
        sent += cmd
        return responses[cmd.uppercase()] ?: "?\r\r"
    }
}

class Elm327SessionTest {

    @Test
    fun initializeRunsSequenceAndReadsVoltage() = runBlocking {
        val mock = MockElm327Transport(responseDelayMs = 0)
        mock.connect()
        val session = Elm327Session(mock)
        val init = session.initialize()
        assertTrue(init.log.joinToString(), init.success)
        assertEquals("ELM327 v1.5", init.adapterId)
        assertNotNull(init.voltage)
        assertTrue(init.voltage!! in 12.0..13.0)
        Elm327Session.INIT_COMMANDS.forEach { cmd -> assertTrue(init.log.any { it.startsWith(cmd) }) }
    }

    @Test
    fun cleansEchoPromptAndBlankLines() {
        val lines = Elm327Session.cleanResponse("010C\r41 0C 1A F8\r\r>", "010C")
        assertEquals(listOf("41 0C 1A F8"), lines)
    }

    @Test
    fun detectsAdapterErrors() {
        assertEquals(ObdError.NO_DATA, Elm327Session.detectError(listOf("NO DATA")))
        assertEquals(ObdError.UNABLE_TO_CONNECT, Elm327Session.detectError(listOf("UNABLE TO CONNECT")))
        assertEquals(ObdError.BUS_INIT_ERROR, Elm327Session.detectError(listOf("BUS INIT: ERROR")))
        assertEquals(ObdError.UNKNOWN_COMMAND, Elm327Session.detectError(listOf("?")))
        assertEquals(null, Elm327Session.detectError(listOf("BUS INIT: OK", "41 00 BE 1F A8 13")))
        assertEquals(null, Elm327Session.detectError(listOf("OK")))
    }

    @Test
    fun errorResponsesAreReported() = runBlocking {
        val session = Elm327Session(FakeTransport(mapOf("0155" to "NO DATA\r\r>", "XX" to "?\r\r>")))
        val r = session.send("0155")
        assertTrue(r is ObdResponse.Error && r.error == ObdError.NO_DATA)
        val q = session.send("XX")
        assertTrue(q is ObdResponse.Error && q.error == ObdError.UNKNOWN_COMMAND)
    }

    @Test
    fun parsesVoltage() {
        assertEquals(12.4, Elm327Session.parseVoltage("12.4V")!!, 0.001)
        assertEquals(13.8, Elm327Session.parseVoltage("13.8 V")!!, 0.001)
        assertEquals(null, Elm327Session.parseVoltage("OK"))
    }

    @Test
    fun extractsBytesFromDifferentFormats() {
        assertEquals(listOf(0x1A, 0xF8), Elm327Session.extractDataBytes(listOf("41 0C 1A F8"), listOf(0x41, 0x0C)))
        assertEquals(listOf(0x1A, 0xF8), Elm327Session.extractDataBytes(listOf("410C1AF8"), listOf(0x41, 0x0C)))
        assertEquals(listOf(0x1A, 0xF8), Elm327Session.extractDataBytes(listOf("7E8 04 41 0C 1A F8"), listOf(0x41, 0x0C)))
        assertEquals(listOf(0x1A, 0xF8), Elm327Session.extractDataBytes(listOf("7E804410C1AF8"), listOf(0x41, 0x0C)))
        assertEquals(listOf(0x1A, 0xF8), Elm327Session.extractDataBytes(listOf("SEARCHING...", "41 0C 1A F8"), listOf(0x41, 0x0C)))
        assertEquals(null, Elm327Session.extractDataBytes(listOf("41 0D 00"), listOf(0x41, 0x0C)))
    }
}
