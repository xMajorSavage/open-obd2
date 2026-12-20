package io.github.xmajorsavage.openobd2.profiles

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A CAN bus used by a vehicle. */
@Serializable
data class BusDefinition(
    val name: String,
    val speedKbps: Int,
    /** OBD-II connector pins, e.g. "6/14". */
    val pins: String? = null,
    val reachableWithBasicElm327: Boolean = true,
    val notes: String? = null,
)

/** A manufacturer-specific parameter read with Mode 21/22 (or another service). */
@Serializable
data class CustomPid(
    val id: String,
    val name: String,
    /** Request bytes as hex, e.g. "22F40C" or "2101". */
    val command: String,
    /** Formula over response data bytes A, B, C..., e.g. "((A * 256) + B) / 4". */
    val formula: String,
    val unit: String = "",
    /** Positive response prefix as hex, e.g. "62F40C". Optional. */
    val responsePrefix: String? = null,
    val notes: String? = null,
    /** True if the PID definition still needs checking against a real vehicle. */
    val experimental: Boolean = true,
)

/** An electronic control unit (module) in the vehicle. */
@Serializable
data class EcuDefinition(
    val id: String,
    val name: String,
    val bus: String? = null,
    /** Diagnostic request CAN ID as hex, e.g. "7E0". */
    val requestId: String? = null,
    /** Diagnostic response CAN ID as hex, e.g. "7E8". */
    val responseId: String? = null,
    val notes: String? = null,
    val pids: List<CustomPid> = emptyList(),
)

/** A community-maintained description of one vehicle model. */
@Serializable
data class VehicleProfile(
    val schemaVersion: Int = 1,
    val id: String,
    val make: String,
    val model: String,
    val generation: String? = null,
    val years: List<Int> = emptyList(),
    val platform: String? = null,
    val engines: List<String> = emptyList(),
    val summary: String? = null,
    val buses: List<BusDefinition> = emptyList(),
    val notes: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val ecus: List<EcuDefinition> = emptyList(),
) {
    val displayName: String
        get() = listOfNotNull(make, model, generation?.let { "($it)" }).joinToString(" ")

    val allPids: List<CustomPid> get() = ecus.flatMap { it.pids }
}

class ProfileFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Loads and validates community vehicle profiles from JSON. */
object VehicleProfileLoader {

    const val SUPPORTED_SCHEMA_VERSION = 1

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        prettyPrint = true
    }

    private val HEX = Regex("^[0-9A-Fa-f]+$")
    private val ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")

    /** Parses a profile. Throws [ProfileFormatException] if the JSON is malformed. */
    fun parse(text: String): VehicleProfile = try {
        json.decodeFromString(VehicleProfile.serializer(), text)
    } catch (e: Exception) {
        throw ProfileFormatException("Invalid profile JSON: " + e.message, e)
    }

    /**
     * Returns a list of problems with [profile]; empty means valid.
     * [formulaCheck] validates a PID formula and returns an error message or null.
     */
    fun validate(
        profile: VehicleProfile,
        formulaCheck: (String) -> String? = { null },
    ): List<String> {
        val problems = mutableListOf<String>()
        if (profile.schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            problems += "schemaVersion " + profile.schemaVersion + " is not supported (expected " + SUPPORTED_SCHEMA_VERSION + ")"
        }
        if (!ID.matches(profile.id)) problems += "id '" + profile.id + "' must be lowercase-kebab-case"
        if (profile.make.isBlank()) problems += "make is empty"
        if (profile.model.isBlank()) problems += "model is empty"
        if (profile.years.isEmpty()) problems += "years is empty"
        profile.years.filter { it < 1996 || it > 2100 }.forEach { problems += "year " + it + " is out of range" }

        val busNames = profile.buses.map { it.name }.toSet()
        profile.buses.forEach { if (it.speedKbps <= 0) problems += "bus " + it.name + " has invalid speed" }

        val ecuIds = mutableSetOf<String>()
        val pidIds = mutableSetOf<String>()
        profile.ecus.forEach { ecu ->
            if (!ecuIds.add(ecu.id)) problems += "duplicate ECU id " + ecu.id
            if (ecu.name.isBlank()) problems += "ECU " + ecu.id + " has no name"
            ecu.bus?.let { if (busNames.isNotEmpty() && it !in busNames) problems += "ECU " + ecu.id + " refers to unknown bus " + it }
            listOfNotNull(ecu.requestId, ecu.responseId).forEach {
                if (!HEX.matches(it) || it.length !in 3..8) problems += "ECU " + ecu.id + " has invalid CAN id " + it
            }
            ecu.pids.forEach { pid ->
                if (!pidIds.add(pid.id)) problems += "duplicate PID id " + pid.id
                if (!HEX.matches(pid.command) || pid.command.length % 2 != 0) problems += "PID " + pid.id + " has invalid command " + pid.command
                pid.responsePrefix?.let { if (!HEX.matches(it) || it.length % 2 != 0) problems += "PID " + pid.id + " has invalid responsePrefix " + it }
                if (pid.formula.isBlank()) problems += "PID " + pid.id + " has empty formula"
                else formulaCheck(pid.formula)?.let { problems += "PID " + pid.id + " formula error: " + it }
            }
        }
        return problems
    }
}
