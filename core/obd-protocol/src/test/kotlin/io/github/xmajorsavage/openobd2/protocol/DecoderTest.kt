package io.github.xmajorsavage.openobd2.protocol

import io.github.xmajorsavage.openobd2.transport.MockElm327Transport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderTest {

    @Test
    fun decodesMode01Values() {
        assertEquals(1726.0, Mode01Decoder.decode(Mode01Pid.RPM, listOf("41 0C 1A F8"))!!, 0.001)
        assertEquals(60.0, Mode01Decoder.decode(Mode01Pid.SPEED, listOf("410D3C"))!!, 0.001)
        assertEquals(50.0, Mode01Decoder.decode(Mode01Pid.COOLANT_TEMP, listOf("41 05 5A"))!!, 0.001)
        assertEquals(-40.0, Mode01Decoder.decode(Mode01Pid.INTAKE_AIR_TEMP, listOf("41 0F 00"))!!, 0.001)
        assertEquals(100.0, Mode01Decoder.decode(Mode01Pid.ENGINE_LOAD, listOf("41 04 FF"))!!, 0.001)
        assertEquals(20.0, Mode01Decoder.decode(Mode01Pid.THROTTLE, listOf("41 11 33"))!!, 0.01)
        assertEquals(12.5, Mode01Decoder.decode(Mode01Pid.CONTROL_MODULE_VOLTAGE, listOf("41 42 30 D4"))!!, 0.001)
        assertNull(Mode01Decoder.decode(Mode01Pid.RPM, listOf("NO DATA")))
    }

    @Test
    fun decodesSupportedPids() {
        val supported = Mode01Decoder.decodeSupportedPids(0x00, listOf("41 00 BE 1F A8 13"))!!
        
        assertTrue(0x0C in supported)
        assertTrue(0x0D in supported)
        assertTrue(0x05 in supported)
        assertFalse(0x02 in supported)
        assertTrue(0x20 in supported)
    }

    @Test
    fun decodesDtcPairs() {
        assertEquals("P0300", DtcParser.decodePair(0x03, 0x00))
        assertEquals("P0420", DtcParser.decodePair(0x04, 0x20))
        assertEquals("C0035", DtcParser.decodePair(0x40, 0x35))
        assertEquals("B0001", DtcParser.decodePair(0x80, 0x01))
        assertEquals("U0100", DtcParser.decodePair(0xC1, 0x00))
        assertEquals("P1A2B", DtcParser.decodePair(0x1A, 0x2B))
        assertNull(DtcParser.decodePair(0x00, 0x00))
        for (code in listOf("P0300", "P0420", "C0035", "B0001", "U0100", "P1A2B")) {
            val (a, b) = DtcParser.encode(code)
            assertEquals(code, DtcParser.decodePair(a, b))
        }
    }

    @Test
    fun parsesCanAndLegacyDtcFrames() {
        assertEquals(listOf("P0300", "P0420"), DtcParser.parse(listOf("43 02 03 00 04 20")))
        assertEquals(listOf("P0300", "P0420"), DtcParser.parse(listOf("430203000420")))
        assertEquals(listOf("P0171"), DtcParser.parse(listOf("47 01 01 71"), DtcKind.PENDING))
        assertEquals(emptyList<String>(), DtcParser.parse(listOf("43 00")))
        // Legacy ISO 9141 / KWP: no count byte, padded with zeros
        assertEquals(listOf("P0300", "P0420"), DtcParser.parse(listOf("43 03 00 04 20 00 00")))
        // With CAN headers
        assertEquals(listOf("P0300", "P0420"), DtcParser.parse(listOf("7E8 06 43 02 03 00 04 20")))
        // Multi-line legacy, two ECUs
        assertEquals(listOf("P0171", "P0420"), DtcParser.parse(listOf("43 01 71 00 00 00 00", "43 04 20 00 00 00 00")))
    }

    @Test
    fun dtcDatabaseHasDescriptions() {
        assertEquals("Random/Multiple Cylinder Misfire Detected", DtcDatabase.lookup("P0300").description)
        assertTrue(DtcDatabase.lookup("p0420").description.contains("Catalyst"))
        assertTrue(DtcDatabase.lookup("P1234").description.contains("manufacturer specific"))
        assertTrue(DtcDatabase.lookup("U0999").description.contains("Network"))
        assertTrue(DtcDatabase.size > 50)
    }

    @Test
    fun decodesVin() {
        val multi = listOf("014", "0: 49 02 01 31 48 47", "1: 43 4D 38 32 36 33", "2: 33 41 30 30 34 33", "3: 35 32")
        assertEquals("1HGCM82633A004352", VinDecoder.decode(multi))
        val compact = listOf("014", "0:490201314847", "1:434D38323633", "2:334130303433", "3:3532")
        assertEquals("1HGCM82633A004352", VinDecoder.decode(compact))
        val withHeaders = listOf(
            "7E8 10 14 49 02 01 31 48 47",
            "7E8 21 43 4D 38 32 36 33",
            "7E8 22 33 41 30 30 34 33",
            "7E8 23 35 32 00 00 00",
        )
        assertEquals("1HGCM82633A004352", VinDecoder.decode(withHeaders))
        assertTrue(VinDecoder.isValid("1HGCM82633A004352"))
        assertFalse(VinDecoder.isValid("1HGCM82633A00435"))
    }

    @Test
    fun mockVehicleWorksEndToEnd() = runBlocking {
        val mock = MockElm327Transport(responseDelayMs = 0)
        mock.connect()
        val session = Elm327Session(mock)
        session.initialize()

        val rpm = Mode01Decoder.decode(Mode01Pid.RPM, session.send(Mode01Pid.RPM.command))!!
        assertTrue("rpm=$rpm", rpm in 700.0..900.0)
        val coolant = Mode01Decoder.decode(Mode01Pid.COOLANT_TEMP, session.send("0105"))!!
        assertTrue("coolant=$coolant", coolant in 85.0..93.0)
        assertEquals(0.0, Mode01Decoder.decode(Mode01Pid.SPEED, session.send("010D"))!!, 0.0)
        val volts = Mode01Decoder.decode(Mode01Pid.CONTROL_MODULE_VOLTAGE, session.send("0142"))!!
        assertTrue("volts=$volts", volts in 12.0..12.8)

        assertEquals(listOf("P0300", "P0420"), DtcParser.parse((session.send("03") as ObdResponse.Ok).lines))
        assertEquals(listOf("P0171"), DtcParser.parse((session.send("07") as ObdResponse.Ok).lines, DtcKind.PENDING))

        assertEquals(MockElm327Transport.DEFAULT_VIN, VinDecoder.decode(session.send("0902")))

        session.send("04")
        assertEquals(emptyList<String>(), DtcParser.parse((session.send("03") as ObdResponse.Ok).lines))
    }
}
