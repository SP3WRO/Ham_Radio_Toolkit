package io.github.sp3wro.hamradiotoolkit.utils

import io.github.sp3wro.hamradiotoolkit.data.model.QsoEntry

data class EntityStats(val dxcc: Int, val name: String, val qsoCount: Int, val bands: Set<String>, val modes: Set<String>,
    val lotwBands: Set<String> = emptySet(), val eqslBands: Set<String> = emptySet())

data class LogStats(
    val totalQso: Int,
    val uniqueCalls: Int,
    val dxccCount: Int,
    val entities: List<EntityStats>,
    val bandModeCounts: Map<String, Map<String, Int>>, // pasmo -> (grupa emisji -> liczba QSO)
    val dxccPerBand: Map<String, Int>,
    val potaRefs: Set<String>,
    val wwffRefs: Set<String>,
    val withoutDxcc: Int,
    val lotwQso: Int = 0,
    val eqslQso: Int = 0,
    val dxccLotw: Int = 0,
    val dxccEqsl: Int = 0,
    val dxccLotwPerBand: Map<String, Int> = emptyMap()
)

object LogStatistics {
    val BAND_ORDER = listOf("2190m", "630m", "160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "4m", "2m", "1.25m", "70cm", "33cm", "23cm",
        "13cm", "9cm", "6cm", "3cm", "1.25cm", "6mm", "4mm")
    val MODE_GROUPS = listOf("CW", "PHONE", "DIGI")

    // Grupy emisji jak w dyplomach DXCC: CW / fonia / emisje cyfrowe
    fun modeGroup(mode: String): String = when (mode.uppercase()) {
        "CW" -> "CW"
        "SSB", "USB", "LSB", "AM", "FM", "DMR", "C4FM", "DSTAR", "D-STAR" -> "PHONE"
        else -> "DIGI"
    }

    fun compute(logs: List<QsoEntry>): LogStats {
        val withDxcc = logs.filter { it.dxcc != null }
        val entities = withDxcc.groupBy { it.dxcc!! }.map { (dxcc, qsos) ->
            EntityStats(
                dxcc = dxcc,
                name = qsos.firstOrNull { it.country.isNotBlank() }?.country ?: "DXCC $dxcc",
                qsoCount = qsos.size,
                bands = qsos.map { it.band.lowercase() }.toSet(),
                modes = qsos.map { modeGroup(it.mode) }.toSet(),
                lotwBands = qsos.filter { it.lotwConfirmed }.map { it.band.lowercase() }.toSet(),
                eqslBands = qsos.filter { it.eqslConfirmed }.map { it.band.lowercase() }.toSet()
            )
        }.sortedBy { it.name }

        val bandMode = logs.groupBy { it.band.lowercase() }.mapValues { (_, qsos) ->
            qsos.groupingBy { modeGroup(it.mode) }.eachCount()
        }
        val dxccPerBand = withDxcc.groupBy { it.band.lowercase() }.mapValues { (_, qsos) -> qsos.map { it.dxcc }.toSet().size }

        val refs = logs.map { it.huntedRef.uppercase() }.filter { it.isNotBlank() }
        return LogStats(
            totalQso = logs.size,
            uniqueCalls = logs.map { Callsigns.baseCall(it.callsign) }.toSet().size,
            dxccCount = entities.size,
            entities = entities,
            bandModeCounts = bandMode,
            dxccPerBand = dxccPerBand,
            potaRefs = refs.filter { ParkRefs.program(it) == ParkProgram.POTA }.toSet(),
            wwffRefs = refs.filter { ParkRefs.program(it) == ParkProgram.WWFF }.toSet(),
            withoutDxcc = logs.size - withDxcc.size,
            lotwQso = logs.count { it.lotwConfirmed },
            eqslQso = logs.count { it.eqslConfirmed },
            dxccLotw = entities.count { it.lotwBands.isNotEmpty() },
            dxccEqsl = entities.count { it.eqslBands.isNotEmpty() },
            dxccLotwPerBand = entities.flatMap { it.lotwBands }.groupingBy { it }.eachCount()
        )
    }
}
