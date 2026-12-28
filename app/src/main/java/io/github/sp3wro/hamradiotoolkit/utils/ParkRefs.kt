package io.github.sp3wro.hamradiotoolkit.utils

import io.github.sp3wro.hamradiotoolkit.data.model.QsoEntry
import java.util.Locale

enum class ParkProgram(val requiredQso: Int) {
    /** 10 QSO w jednej dobie UTC. */
    POTA(10),
    /** 44 QSO, które można zebrać w kilku aktywacjach. */
    WWFF(44)
}

/** Numery obiektów POTA ("SP-0012") i WWFF ("SPFF-0001"). */
object ParkRefs {
    private val WWFF_REF = Regex("^[A-Z0-9]{1,4}FF-\\d{4}$")
    private val POTA_REF = Regex("^[A-Z0-9]{1,4}-\\d{4,5}$")

    // Wzorzec POTA (XX-1234) pasuje też do WWFF (XXFF-1234), więc WWFF sprawdzamy najpierw
    fun program(ref: String): ParkProgram? = when {
        WWFF_REF.matches(ref) -> ParkProgram.WWFF
        POTA_REF.matches(ref) -> ParkProgram.POTA
        else -> null
    }

    /** Obiekty z tekstu – kilka naraz (np. park POTA i WWFF) po przecinku albo spacji. */
    fun split(text: String): List<String> =
        text.uppercase(Locale.US).split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun isValidList(text: String): Boolean = split(text).let { refs -> refs.isNotEmpty() && refs.all { program(it) != null } }

    fun normalize(text: String): String = split(text).joinToString(",")
}

/** Łączności z jednego obiektu w jednej dobie UTC. */
data class ParkActivation(
    val ref: String,
    val program: ParkProgram,
    val date: String,
    val qsos: List<QsoEntry>,
    /** Różne łączności (znak + pasmo + emisja) – powtórki się nie liczą. */
    val validQso: Int,
    /** Tyle, ile liczy się do zaliczenia: POTA z tej doby, WWFF ze wszystkich aktywacji do tego dnia. */
    val progress: Int,
    val parkToPark: Int
) {
    val completed: Boolean get() = progress >= program.requiredQso
}

object Activations {
    private fun slot(qso: QsoEntry) = Triple(qso.callsign.uppercase(Locale.US), qso.band.lowercase(Locale.US), qso.mode.uppercase(Locale.US))

    /** Aktywacje z dziennika, najnowsze najpierw. */
    fun fromLog(logs: List<QsoEntry>): List<ParkActivation> {
        val byRef = HashMap<String, MutableList<QsoEntry>>()
        for (qso in logs) {
            if (qso.myRef.isBlank()) continue
            for (ref in ParkRefs.split(qso.myRef)) byRef.getOrPut(ref) { ArrayList() }.add(qso)
        }
        return byRef.flatMap { (ref, qsos) ->
            val program = ParkRefs.program(ref) ?: return@flatMap emptyList()
            var total = 0
            qsos.groupBy { it.datetimeUtc.take(10) }.toSortedMap().map { (date, day) ->
                val valid = day.distinctBy { slot(it) }.size
                total += valid
                ParkActivation(
                    ref, program, date, day.sortedBy { it.datetimeUtc }, valid,
                    progress = if (program == ParkProgram.WWFF) total else valid,
                    parkToPark = day.filter { it.huntedRef.isNotBlank() }.distinctBy { slot(it) }.size
                )
            }
        }.sortedWith(compareByDescending<ParkActivation> { it.date }.thenBy { it.ref })
    }

    /** Stan trwającej aktywacji: dzisiejszy wpis z dziennika albo zero łączności. */
    fun current(logs: List<QsoEntry>, refs: String, todayUtc: String): List<ParkActivation> {
        val all = fromLog(logs)
        return ParkRefs.split(refs).mapNotNull { ref ->
            val program = ParkRefs.program(ref) ?: return@mapNotNull null
            all.firstOrNull { it.ref == ref && it.date == todayUtc } ?: ParkActivation(
                ref, program, todayUtc, emptyList(), 0,
                progress = if (program == ParkProgram.WWFF) all.firstOrNull { it.ref == ref }?.progress ?: 0 else 0,
                parkToPark = 0
            )
        }
    }

    /** Powtórka w aktywacji: ten sam znak, pasmo i emisja, ten sam obiekt i ta sama doba UTC. */
    fun isDupe(previous: List<QsoEntry>, myRef: String, date: String, band: String, mode: String): Boolean {
        val refs = ParkRefs.split(myRef)
        return previous.any { q ->
            q.datetimeUtc.startsWith(date) && q.band.equals(band, true) && q.mode.equals(mode, true) &&
                ParkRefs.split(q.myRef).any { it in refs }
        }
    }

    /** Nazwa pliku jak w zaleceniach POTA: ZNAK@OBIEKT-RRRRMMDD.adi. */
    fun fileName(stationCallsign: String, activation: ParkActivation): String =
        "${stationCallsign.ifBlank { "LOG" }.replace('/', '_')}@${activation.ref}-${activation.date.replace("-", "")}.adi"
}
