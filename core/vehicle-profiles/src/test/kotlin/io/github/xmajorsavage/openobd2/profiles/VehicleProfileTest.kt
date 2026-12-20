package io.github.xmajorsavage.openobd2.profiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class VehicleProfileTest {

    private fun profilesDir(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "profiles")
            if (candidate.isDirectory && File(dir, "settings.gradle.kts").isFile) return candidate
            dir = dir.parentFile
        }
        error("Could not find repo-root profiles/ directory")
    }

    /** Lightweight syntax check for formulas (full evaluation is tested in :core:obd-protocol). */
    private fun formulaSyntax(formula: String): String? {
        if (!formula.matches(Regex("[A-Za-z0-9_+\\-*/%^&|(),.\\s]+"))) return "contains unsupported characters"
        var depth = 0
        for (ch in formula) {
            if (ch == '(') depth++
            if (ch == ')') depth--
            if (depth < 0) return "unbalanced parentheses"
        }
        return if (depth == 0) null else "unbalanced parentheses"
    }

    @Test
    fun everyProfileParsesAndValidates() {
        val files = profilesDir().listFiles { f -> f.extension == "json" }!!.sortedBy { it.name }
        assertTrue("expected at least one profile", files.isNotEmpty())
        val ids = mutableSetOf<String>()
        for (file in files) {
            val profile = VehicleProfileLoader.parse(file.readText())
            val problems = VehicleProfileLoader.validate(profile, ::formulaSyntax)
            assertTrue(file.name + ": " + problems.joinToString(), problems.isEmpty())
            assertEquals("file name should match profile id", profile.id + ".json", file.name)
            assertTrue("duplicate profile id " + profile.id, ids.add(profile.id))
        }
    }

    @Test
    fun starterProfilesArePresent() {
        val mazda = VehicleProfileLoader.parse(File(profilesDir(), "mazda-3-bm-2015.json").readText())
        assertEquals("Mazda", mazda.make)
        assertTrue(mazda.buses.any { it.name == "MS-CAN" && !it.reachableWithBasicElm327 })
        assertTrue(mazda.ecus.map { it.id }.containsAll(listOf("PCM", "ABS", "IC", "BCM", "RCM")))

        val dacia = VehicleProfileLoader.parse(File(profilesDir(), "dacia-sandero-stepway-mk3-2021.json").readText())
        assertEquals("Dacia", dacia.make)
        assertTrue(dacia.warnings.any { it.contains("Security Gateway") })
        assertTrue(dacia.ecus.map { it.id }.containsAll(listOf("ECM", "ABS", "UCH")))
    }

    @Test
    fun invalidProfilesAreRejected() {
        try {
            VehicleProfileLoader.parse("{ not json")
            fail("expected ProfileFormatException")
        } catch (e: ProfileFormatException) {
            // expected
        }
        val bad = VehicleProfileLoader.parse("""{"id":"Bad Id","make":"","model":"X","ecus":[{"id":"E","name":"E","requestId":"ZZZ","pids":[{"id":"p","name":"p","command":"22G1","formula":"(A"}]}]}""")
        val problems = VehicleProfileLoader.validate(bad, ::formulaSyntax)
        assertTrue(problems.size >= 5)
    }
}
