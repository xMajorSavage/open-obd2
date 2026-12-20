package io.github.xmajorsavage.openobd2.protocol

import io.github.xmajorsavage.openobd2.transport.MockElm327Transport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2ProtocolTest {

    @Test
    fun mode01CatalogHasOver50UniquePids() {
        assertTrue("Expected 50+ PIDs, got " + Mode01Pid.entries.size, Mode01Pid.entries.size >= 55)
        val pidNumbers = Mode01Pid.entries.map { it.pid }
        assertEquals("Duplicate PID numbers found", pidNumbers.size, pidNumbers.toSet().size)
    }

    @Test
    fun decodesExtendedMode01Pids() {
        // STFT B1: 128 -> 0%, 192 -> +50%, 64 -> -50%
        assertEquals(0.0, Mode01Decoder.decode(Mode01Pid.STFT_BANK1, listOf("41 06 80"))!!, 0.01)
        assertEquals(50.0, Mode01Decoder.decode(Mode01Pid.STFT_BANK1, listOf("41 06 C0"))!!, 0.01)
        assertEquals(-50.0, Mode01Decoder.decode(Mode01Pid.LTFT_BANK1, listOf("41 07 40"))!!, 0.01)

        // Timing advance: (152 / 2) - 64 = +12.0 deg
        assertEquals(12.0, Mode01Decoder.decode(Mode01Pid.TIMING_ADVANCE, listOf("41 0E 98"))!!, 0.01)

        // MAF: 0x01 0x40 = 320 -> 3.20 g/s
        assertEquals(3.20, Mode01Decoder.decode(Mode01Pid.MAF_RATE, listOf("41 10 01 40"))!!, 0.01)

        // Fuel rail gauge pressure: 0x0E 0x10 = 3600 -> 36000 kPa
        assertEquals(36000.0, Mode01Decoder.decode(Mode01Pid.FUEL_RAIL_GAUGE, listOf("41 23 0E 10"))!!, 0.1)

        // Catalyst temp B1S1: (0x11 0xF8 = 4600) / 10 - 40 = 420.0 C
        assertEquals(420.0, Mode01Decoder.decode(Mode01Pid.CATALYST_TEMP_B1S1, listOf("41 3C 11 F8"))!!, 0.1)

        // Engine oil temp: 132 - 40 = 92 C
        assertEquals(92.0, Mode01Decoder.decode(Mode01Pid.ENGINE_OIL_TEMP, listOf("41 5C 84"))!!, 0.01)

        // Engine fuel rate: 0x00 0x14 = 20 -> 1.0 L/h
        assertEquals(1.0, Mode01Decoder.decode(Mode01Pid.ENGINE_FUEL_RATE, listOf("41 5E 00 14"))!!, 0.01)

        // Signed EVAP vapor pressure: 0xFF 0xF0 = -16 -> -4.0 Pa
        assertEquals(-4.0, Mode01Decoder.decode(Mode01Pid.EVAP_VAPOR_PRESSURE, listOf("41 32 FF F0"))!!, 0.01)

        // Commanded equivalence ratio: 0x80 0x00 = 32768 -> 1.0 lambda
        assertEquals(1.0, Mode01Decoder.decode(Mode01Pid.COMMANDED_EQUIV_RATIO, listOf("41 44 80 00"))!!, 0.001)
    }

    @Test
    fun decodesRealMazda3BitmaskAndDiscoversMultiRange() = runBlocking {
        // Real response from Chris's 2015 Mazda 3: 41 00 FE 3F A8 13
        val mazda = Mode01Decoder.decodeSupportedPids(0x00, listOf("41 00 FE 3F A8 13"))!!
        assertTrue(0x01 in mazda)
        assertTrue(0x04 in mazda)
        assertTrue(0x05 in mazda)
        assertTrue(0x0C in mazda)
        assertTrue(0x0D in mazda)
        assertTrue(0x20 in mazda) // continuation bit set

        // Full auto-discovery on MockElm327Transport stops after 0140 because 0x60 bit is clear
        val mock = MockElm327Transport(responseDelayMs = 0)
        mock.connect()
        val session = Elm327Session(mock)
        val init = session.initialize()
        // Protocol should be detected (not just "AUTO") because initialize() sends 0100 before ATDP
        assertEquals("ISO 15765-4 (CAN 11/500)", init.protocol)

        val discovery = Mode01Decoder.discoverSupportedPids(session)
        assertEquals(listOf(0x00, 0x20, 0x40), discovery.queriedBases)
        assertTrue("Expected 25+ discovered sensors, got " + discovery.supportedSensors.size, discovery.supportedSensors.size >= 25)
        assertTrue(Mode01Pid.RPM in discovery.supportedSensors)
        assertTrue(Mode01Pid.ENGINE_OIL_TEMP in discovery.supportedSensors)
        assertTrue(Mode01Pid.ENGINE_FUEL_RATE in discovery.supportedSensors)
    }

    @Test
    fun decodesPetrolAndDieselReadinessMonitors() {
        // Petrol: MIL ON, 2 DTCs (0x82); Misfire/Fuel/Comp supported & complete (0x07);
        // Catalyst+EVAP+O2+O2Heater+EGR supported (0xE5); Catalyst incomplete (0x01)
        val petrol = ReadinessDecoder.decode(listOf("41 01 82 07 E5 01"))!!
        assertTrue(petrol.milOn)
        assertEquals(2, petrol.dtcCount)
        assertFalse(petrol.isDiesel)
        assertEquals(8, petrol.supportedCount)
        assertEquals(7, petrol.completeCount)
        assertEquals(1, petrol.incompleteCount)
        val cat = petrol.monitors.first { it.name == "Catalyst" }
        assertTrue(cat.supported)
        assertFalse(cat.complete)

        // Diesel: MIL OFF, 0 DTCs (0x00); diesel bit set (0x08 | 0x07 = 0x0F);
        // DPF (bit 6) + EGR (bit 7) supported (0xC0), all complete (0x00)
        val diesel = ReadinessDecoder.decode(listOf("41 01 00 0F C0 00"))!!
        assertFalse(diesel.milOn)
        assertEquals(0, diesel.dtcCount)
        assertTrue(diesel.isDiesel)
        val dpf = diesel.monitors.first { it.name.contains("DPF") }
        assertTrue(dpf.supported)
        assertTrue(dpf.complete)
    }

    @Test
    fun decodesFreezeFrameWithAndWithoutFrameByte() = runBlocking {
        // With frame byte 00
        assertEquals("P0300", FreezeFrameDecoder.decodeTriggerDtc(listOf("42 02 00 03 00")))
        // Without frame byte
        assertEquals("P0420", FreezeFrameDecoder.decodeTriggerDtc(listOf("42 02 04 20")))
        // RPM freeze frame: 2850 * 4 = 11400 = 0x2C88
        assertEquals(2850.0, FreezeFrameDecoder.decodePid(Mode01Pid.RPM, listOf("42 0C 00 2C 88"))!!, 0.01)
        assertEquals(72.0, FreezeFrameDecoder.decodePid(Mode01Pid.SPEED, listOf("42 0D 00 48"))!!, 0.01)

        // End-to-end against MockElm327Transport
        val mock = MockElm327Transport(responseDelayMs = 0)
        mock.connect()
        val session = Elm327Session(mock)
        session.initialize()
        val snap = FreezeFrameDecoder.readFreezeFrame(session)
        assertEquals("P0300", snap.triggeringDtc)
        assertTrue("Expected multiple freeze frame items", snap.items.size >= 6)
        assertEquals(2850.0, snap.items.first { it.pid == Mode01Pid.RPM }.value, 0.1)
    }

    @Test
    fun expandedDtcDatabaseCoversGenericMazdaAndRenaultDacia() {
        assertTrue("Expected 300+ DTCs, got " + DtcDatabase.size, DtcDatabase.size >= 300)
        val p0300 = DtcDatabase.lookup("P0300")
        assertTrue(p0300.generic)
        assertEquals(DtcSeverity.HIGH, p0300.severity)

        val dacia = DtcDatabase.lookup("P1525", makeHint = "Dacia")
        assertFalse(dacia.generic)
        assertEquals("Renault/Dacia", dacia.make)
        assertTrue(dacia.description.contains("Cruise Control"))

        val mazda = DtcDatabase.lookup("P1260", makeHint = "Mazda")
        assertFalse(mazda.generic)
        assertEquals("Mazda", mazda.make)
        assertTrue(mazda.description.contains("Immobilizer"))

        // Permanent DTCs on MockElm327Transport
        runBlocking {
            val mock = MockElm327Transport(responseDelayMs = 0)
            mock.connect()
            val session = Elm327Session(mock)
            session.initialize()
            val perm = DtcParser.parse((session.send("0A") as ObdResponse.Ok).lines, DtcKind.PERMANENT)
            assertEquals(listOf("P0420"), perm)
        }
    }

    @Test
    fun udsParsesMultiFrameDtcsDetectsSgwAndReadsMode22() = runBlocking {
        // Direct multi-frame 59 02 parse
        val multi = listOf("00B", "0: 59 02 FF 03 00 00", "1: 09 04 20 00 89")
        val parsed = UdsClient.parseService19Dtcs(multi)!!
        assertEquals(2, parsed.size)
        assertEquals("P0300", parsed[0].code)
        assertEquals(0x00, parsed[0].failureTypeByte)
        assertTrue(parsed[0].status.confirmed)
        assertTrue(parsed[0].status.testFailed)
        assertEquals("P0420", parsed[1].code)
        assertTrue(parsed[1].status.warningIndicator)

        // Negative response 7F 14 33 (SGW) and 7F 14 22 (Conditions Not Correct)
        assertEquals(0x33, UdsClient.parseNegativeResponse(listOf("7F 14 33"), 0x14))
        assertEquals(UdsNrc.SECURITY_ACCESS_DENIED, UdsNrc.fromCode(0x33))
        assertEquals(0x22, UdsClient.parseNegativeResponse(listOf("7F 14 22"), 0x14))

        // End-to-end UdsClient against MockElm327Transport
        val mock = MockElm327Transport(responseDelayMs = 0)
        mock.connect()
        val session = Elm327Session(mock)
        session.initialize()
        val uds = UdsClient(session)

        // 1. Engine ECU (7E0/7E8) -> 2 DTCs
        val ecm = EcuTarget("ECM", "Engine", "7E0", "7E8")
        val ecmScan = uds.readDtcs(ecm) as UdsDtcScanResult.Ok
        assertEquals(listOf("P0300", "P0420"), ecmScan.dtcs.map { it.code })

        // 2. Dacia UCH (745/765) -> 1 DTC, Clear blocked by SGW (NRC 0x33)!
        val uch = EcuTarget("UCH", "Body Control Unit", "745", "765")
        val uchScan = uds.readDtcs(uch) as UdsDtcScanResult.Ok
        assertEquals(listOf("U0140"), uchScan.dtcs.map { it.code })
        val uchClear = uds.clearDtcs(uch)
        assertTrue("Expected BlockedBySgw, got " + uchClear, uchClear is UdsClearResult.BlockedBySgw)

        // 3. Mazda MS-CAN module (726/72E) -> NoResponse with MS-CAN hint
        val bcm = EcuTarget("BCM", "Body Control Module", "726", "72E", bus = "MS-CAN", reachableWithBasicElm327 = false)
        val bcmScan = uds.readDtcs(bcm) as UdsDtcScanResult.NoResponse
        assertTrue(bcmScan.reason.contains("MS-CAN"))

        // 4. Custom Mode 22 PID with JSON formula
        val pidResult = uds.readCustomPid(ecm, "22F405", "62F405", "A - 40") as UdsPidResult.Value
        assertEquals(89.0, pidResult.value, 0.1)

        // 5. Clearing ECM works and standard OBD-II still works afterwards (addressing reset!)
        assertTrue(uds.clearDtcs(ecm) is UdsClearResult.Cleared)
        val rpm = Mode01Decoder.decode(Mode01Pid.RPM, session.send("010C"))
        assertNotNull("Standard OBD-II should still work after UDS scan", rpm)
    }
}
