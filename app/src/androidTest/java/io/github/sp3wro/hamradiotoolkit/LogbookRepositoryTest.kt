package io.github.sp3wro.hamradiotoolkit

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sp3wro.hamradiotoolkit.data.model.QsoEntry
import io.github.sp3wro.hamradiotoolkit.data.repository.LogbookRepository
import io.github.sp3wro.hamradiotoolkit.data.repository.QslService
import io.github.sp3wro.hamradiotoolkit.data.repository.UploadService
import io.github.sp3wro.hamradiotoolkit.utils.QslRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Zapis dziennika w SQLite – na osobnej bazie, prawdziwy dziennik w telefonie pozostaje nietknięty. */
@RunWith(AndroidJUnit4::class)
class LogbookRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var repository: LogbookRepository

    private val qso = QsoEntry(
        id = "1", callsign = "SP3ABC", datetimeUtc = "2026-10-20 18:45", frequency = "14195",
        band = "20m", mode = "SSB", rstSent = "59", rstRcvd = "59"
    )

    @Before
    fun setUp() {
        context.deleteDatabase(TEST_DB)
        repository = LogbookRepository(context, TEST_DB)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun addUpdateDelete() {
        repository.addQso(qso)
        assertEquals(qso, repository.getLogs().single())
        repository.updateQso(qso.copy(comment = "test"))
        assertEquals("test", repository.getLogs().single().comment)
        repository.deleteQso("1")
        assertTrue(repository.getLogs().isEmpty())
    }

    @Test
    fun importSkipsDuplicates() {
        repository.addQso(qso)
        assertEquals(1, repository.importAll(listOf(qso.copy(id = "2"), qso.copy(id = "3", band = "40m"))))
    }

    @Test
    fun uploadStates() {
        repository.addQso(qso.copy(qrzModified = true))
        assertTrue(repository.getLogs().single().qrzModified)
        repository.markUploaded(listOf("1"), UploadService.QRZ)
        val sent = repository.getLogs().single()
        assertTrue(sent.qrzUploaded)
        assertFalse(sent.qrzModified)
    }

    @Test
    fun repairsOnlyClearlyWrongBands() {
        repository.addQso(qso)
        repository.addQso(qso.copy(id = "2", frequency = "2400100", qrzUploaded = true, eqslUploaded = true))
        repository.addQso(qso.copy(id = "3", frequency = "14.195"))
        assertEquals(1, repository.repairBands())
        val logs = repository.getLogs().associateBy { it.id }
        assertEquals("20m", logs.getValue("1").band)
        assertEquals("13cm", logs.getValue("2").band)
        assertTrue(logs.getValue("2").qrzModified)
        assertFalse(logs.getValue("2").eqslUploaded)
        assertEquals("20m", logs.getValue("3").band)
    }

    @Test
    fun confirmationsAreStoredAndApplied() {
        repository.addQso(qso)
        val record = QslRecord("SP3ABC", "2026-10-20 18:50", "20m", "SSB", "PHONE")
        repository.saveConfirmations(QslService.LOTW, "sp3xyz", listOf(record, record), "2026-10-24 09:01:02")
        assertEquals(1, repository.applyConfirmations()[QslService.LOTW])
        assertTrue(repository.getLogs().single().lotwConfirmed)
        assertEquals(0, repository.applyConfirmations()[QslService.LOTW])
        assertEquals("2026-10-24 09:01:02", repository.qslSince(QslService.LOTW, "SP3XYZ"))
        assertEquals(null, repository.qslSince(QslService.EQSL, "SP3XYZ"))
        // QSO dopisane po pobraniu też dostaje potwierdzenie
        repository.deleteQso("1")
        repository.addQso(qso.copy(id = "2"))
        repository.applyConfirmations()
        assertTrue(repository.getLogs().single().lotwConfirmed)
    }

    /** Dziennik z wersji 26.12.2 (schemat 1) przechodzi na nowy schemat bez utraty danych. */
    @Test
    fun upgradeKeepsOldLog() {
        context.deleteDatabase(TEST_DB)
        context.openOrCreateDatabase(TEST_DB, Context.MODE_PRIVATE, null).use { old ->
            old.execSQL("CREATE TABLE qso (id TEXT PRIMARY KEY, callsign TEXT NOT NULL, datetime_utc TEXT NOT NULL, " +
                "frequency TEXT NOT NULL DEFAULT '', band TEXT NOT NULL DEFAULT '', mode TEXT NOT NULL DEFAULT '', " +
                "rst_sent TEXT NOT NULL DEFAULT '', rst_rcvd TEXT NOT NULL DEFAULT '', comment TEXT NOT NULL DEFAULT '', " +
                "name TEXT NOT NULL DEFAULT '', qth TEXT NOT NULL DEFAULT '', gridsquare TEXT NOT NULL DEFAULT '', dxcc INTEGER, " +
                "country TEXT NOT NULL DEFAULT '', hunted_ref TEXT NOT NULL DEFAULT '', qrz_uploaded INTEGER NOT NULL DEFAULT 0, " +
                "eqsl_uploaded INTEGER NOT NULL DEFAULT 0)")
            old.execSQL("INSERT INTO qso (id, callsign, datetime_utc, frequency, band, mode, rst_sent, rst_rcvd, hunted_ref, qrz_uploaded) " +
                "VALUES ('1', 'SP3ABC', '2026-10-20 18:45', '14195', '20m', 'SSB', '59', '59', 'SP-0012', 1)")
            old.version = 1
        }
        val upgraded = LogbookRepository(context, TEST_DB)
        assertEquals(qso.copy(huntedRef = "SP-0012", qrzUploaded = true), upgraded.getLogs().single())
        upgraded.updateQso(qso.copy(myRef = "SP-0001"))
        assertEquals("SP-0001", upgraded.getLogs().single().myRef)
    }

    private companion object {
        const val TEST_DB = "logbook_test.db"
    }
}
