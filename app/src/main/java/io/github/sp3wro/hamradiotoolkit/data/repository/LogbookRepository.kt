package io.github.sp3wro.hamradiotoolkit.data.repository

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import io.github.sp3wro.hamradiotoolkit.data.dxcc.CtyDatabase
import io.github.sp3wro.hamradiotoolkit.data.model.QsoEntry
import io.github.sp3wro.hamradiotoolkit.data.model.bandForKhz
import io.github.sp3wro.hamradiotoolkit.utils.Callsigns.baseCall
import io.github.sp3wro.hamradiotoolkit.utils.QslMatcher
import io.github.sp3wro.hamradiotoolkit.utils.QslRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import java.io.File

enum class UploadService { QRZ, EQSL }

enum class QslService { LOTW, EQSL }

/** Kraj, pasmo i emisja, które są już w dzienniku. */
data class WorkedSlot(val dxcc: Int, val band: String, val mode: String)

private class LogbookOpenHelper(context: Context, name: String) :
    SQLiteOpenHelper(context, name, null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE qso (
                id TEXT PRIMARY KEY,
                callsign TEXT NOT NULL,
                datetime_utc TEXT NOT NULL,
                frequency TEXT NOT NULL DEFAULT '',
                band TEXT NOT NULL DEFAULT '',
                mode TEXT NOT NULL DEFAULT '',
                rst_sent TEXT NOT NULL DEFAULT '',
                rst_rcvd TEXT NOT NULL DEFAULT '',
                comment TEXT NOT NULL DEFAULT '',
                name TEXT NOT NULL DEFAULT '',
                qth TEXT NOT NULL DEFAULT '',
                gridsquare TEXT NOT NULL DEFAULT '',
                dxcc INTEGER,
                country TEXT NOT NULL DEFAULT '',
                hunted_ref TEXT NOT NULL DEFAULT '',
                qrz_uploaded INTEGER NOT NULL DEFAULT 0,
                eqsl_uploaded INTEGER NOT NULL DEFAULT 0,
                my_ref TEXT NOT NULL DEFAULT '',
                lotw_confirmed INTEGER NOT NULL DEFAULT 0,
                eqsl_confirmed INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_qso_callsign ON qso(callsign)")
        db.execSQL("CREATE INDEX idx_qso_datetime ON qso(datetime_utc)")
        db.execSQL("CREATE INDEX idx_qso_dxcc ON qso(dxcc)")
        createQslTables(db)
    }

    /**
     * Pobrane potwierdzenia zostają w bazie: serwisy zwracają potem tylko nowe, a QSO dopisane albo
     * zaimportowane później też trzeba z nimi porównać.
     */
    private fun createQslTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE qsl (
                service TEXT NOT NULL,
                callsign TEXT NOT NULL,
                datetime_utc TEXT NOT NULL,
                band TEXT NOT NULL,
                mode TEXT NOT NULL,
                mode_group TEXT NOT NULL,
                PRIMARY KEY (service, callsign, datetime_utc, band, mode)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE TABLE qsl_sync (service TEXT NOT NULL, login TEXT NOT NULL, since TEXT NOT NULL, PRIMARY KEY (service, login))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Kolejne wersje schematu dodawać jako migracje, nigdy przez kasowanie tabeli z logiem
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE qso ADD COLUMN my_ref TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE qso ADD COLUMN lotw_confirmed INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE qso ADD COLUMN eqsl_confirmed INTEGER NOT NULL DEFAULT 0")
            createQslTables(db)
        }
    }
}

/**
 * Dziennik łączności w SQLite. Operacje są blokujące – wywoływać poza wątkiem UI.
 * Przy pierwszym użyciu przenosi stary dziennik z qso_log.json.
 */
class LogbookRepository internal constructor(context: Context, dbName: String = DB_NAME) {
    private val appContext = context.applicationContext
    private val helper = LogbookOpenHelper(appContext, dbName)
    // Stary plik JSON przejmuje tylko prawdziwy dziennik, nie baza testowa
    @Volatile private var migrated = dbName != DB_NAME

    // Numer wersji dziennika, zwiększany po każdym zapisie. Ekrany (Logger, DX Cluster, POTA, statystyki)
    // mają osobne ViewModele – dzięki temu każdy wie, że inny dopisał QSO i trzeba odświeżyć listę
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private fun changed() = _revision.update { it + 1 }

    private val db: SQLiteDatabase
        get() {
            val database = helper.writableDatabase
            if (!migrated) migrateFromJson(database)
            return database
        }

    fun getLogs(): List<QsoEntry> =
        db.query("qso", null, null, null, null, null, "datetime_utc DESC, rowid DESC").use { it.toEntries() }

    fun addQso(entry: QsoEntry) {
        db.insertWithOnConflict("qso", null, entry.toValues(), SQLiteDatabase.CONFLICT_REPLACE)
        changed()
    }

    fun updateQso(entry: QsoEntry) {
        db.update("qso", entry.toValues(), "id = ?", arrayOf(entry.id))
        changed()
    }

    fun deleteQso(id: String) {
        db.delete("qso", "id = ?", arrayOf(id))
        changed()
    }

    /** Import wielu QSO w jednej transakcji; pomija duble (ten sam znak, czas, pasmo i emisja). */
    fun importAll(entries: List<QsoEntry>): Int {
        val database = db
        var added = 0
        database.beginTransaction()
        try {
            for (entry in entries) {
                if (isDuplicate(database, entry)) continue
                database.insert("qso", null, entry.toValues())
                added++
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        if (added > 0) changed()
        return added
    }

    /** Wcześniejsze łączności z tym znakiem (bez dopisków /P, /M), najnowsze najpierw. */
    fun previousContacts(callsign: String): List<QsoEntry> {
        val base = baseCall(callsign)
        if (base.isEmpty()) return emptyList()
        return db.query(
            "qso", null, "callsign = ? OR callsign LIKE ? OR callsign LIKE ?",
            arrayOf(base, "$base/%", "%/$base"), null, null, "datetime_utc DESC"
        ).use { it.toEntries() }.filter { baseCall(it.callsign) == base }
    }

    fun workedDxcc(): Set<Int> =
        db.rawQuery("SELECT DISTINCT dxcc FROM qso WHERE dxcc IS NOT NULL", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getInt(0)) }
        }

    /** Zrobione kraje z pasmami i emisjami – dla alertów o nowym paśmie lub emisji. */
    fun workedSlots(): Set<WorkedSlot> =
        db.rawQuery("SELECT DISTINCT dxcc, band, mode FROM qso WHERE dxcc IS NOT NULL", null).use { c ->
            buildSet { while (c.moveToNext()) add(WorkedSlot(c.getInt(0), c.getString(1), c.getString(2))) }
        }

    /** Od kiedy pobierać potwierdzenia dla tego konta; null = jeszcze nie pobierano. */
    fun qslSince(service: QslService, login: String): String? =
        db.query("qsl_sync", arrayOf("since"), "service = ? AND login = ?", arrayOf(service.name, login.uppercase()), null, null, null)
            .use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /** Zapisuje potwierdzenia razem z datą kolejnego pobrania – jedno bez drugiego zgubiłoby część z nich. */
    fun saveConfirmations(service: QslService, login: String, records: List<QslRecord>, since: String?) {
        val database = db
        database.beginTransaction()
        try {
            for (r in records) {
                database.insertWithOnConflict("qsl", null, ContentValues().apply {
                    put("service", service.name)
                    put("callsign", r.callsign)
                    put("datetime_utc", r.datetimeUtc)
                    put("band", r.band)
                    put("mode", r.mode)
                    put("mode_group", r.modeGroup)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            if (since != null) {
                database.insertWithOnConflict("qsl_sync", null, ContentValues().apply {
                    put("service", service.name)
                    put("login", login.uppercase())
                    put("since", since)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    /** Oznacza QSO potwierdzone w LoTW i eQSL na podstawie zapisanych potwierdzeń; zwraca liczbę nowych. */
    fun applyConfirmations(): Map<QslService, Int> {
        val database = db
        val result = LinkedHashMap<QslService, Int>()
        database.beginTransaction()
        try {
            for (service in QslService.values()) {
                val records = database.query("qsl", null, "service = ?", arrayOf(service.name), null, null, null).use { c ->
                    buildList {
                        while (c.moveToNext()) add(QslRecord(c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5)))
                    }
                }
                if (records.isEmpty()) continue
                val lotw = service == QslService.LOTW
                val logs = database.query("qso", null, null, null, null, null, null).use { it.toEntries() }
                val already = logs.filter { if (lotw) it.lotwConfirmed else it.eqslConfirmed }.map { it.id }.toSet()
                val fresh = QslMatcher.match(logs, records, strictMode = !lotw) - already
                val values = ContentValues().apply { put(if (lotw) "lotw_confirmed" else "eqsl_confirmed", 1) }
                for (id in fresh) database.update("qso", values, "id = ?", arrayOf(id))
                result[service] = fresh.size
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        if (result.values.any { it > 0 }) changed()
        return result
    }

    fun markUploaded(ids: Collection<String>, service: UploadService) {
        if (ids.isEmpty()) return
        val column = if (service == UploadService.QRZ) "qrz_uploaded" else "eqsl_uploaded"
        val database = db
        database.beginTransaction()
        try {
            val values = ContentValues().apply { put(column, 1) }
            for (id in ids) database.update("qso", values, "id = ?", arrayOf(id))
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        changed()
    }

    /** Uzupełnia kraj DXCC w QSO, które go nie mają (np. stare wpisy sprzed bazy cty). */
    fun backfillDxcc(cty: CtyDatabase): Int {
        val database = db
        val missing = database.query("qso", arrayOf("id", "callsign"), "dxcc IS NULL", null, null, null, null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) }
        }
        var updated = 0
        database.beginTransaction()
        try {
            // Nazwę kraju wpisujemy tylko tam, gdzie jej brak – nie nadpisujemy danych z importu
            val statement = database.compileStatement(
                "UPDATE qso SET dxcc = ?, country = CASE WHEN country = '' THEN ? ELSE country END WHERE id = ?"
            )
            for ((id, call) in missing) {
                val entity = cty.resolve(call) ?: continue
                statement.clearBindings()
                statement.bindLong(1, entity.dxcc.toLong())
                statement.bindString(2, entity.name)
                statement.bindString(3, id)
                updated += statement.executeUpdateDelete()
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        if (updated > 0) changed()
        return updated
    }

    /**
     * Do wersji 26.12.2 częstotliwość spoza znanych pasm (np. 13 cm, QO-100) dostawała pasmo "20m".
     * Poprawiamy tylko wpisy, których częstotliwość jednoznacznie wskazuje inne pasmo.
     */
    fun repairBands(): Int {
        val database = db
        val wrong = database.query("qso", arrayOf("id", "frequency"), "band = '20m' AND frequency <> ''", null, null, null, null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val band = c.getString(1).replace(',', '.').toDoubleOrNull()?.let { bandForKhz(it) }
                    if (band != null && band != "20m") add(c.getString(0) to band)
                }
            }
        }
        if (wrong.isEmpty()) return 0
        database.beginTransaction()
        try {
            // Wysłane z błędnym pasmem wracają do kolejki (użytkownik sam uruchamia wysyłkę)
            val statement = database.compileStatement(
                "UPDATE qso SET band = ?, eqsl_uploaded = 0, qrz_uploaded = CASE WHEN qrz_uploaded = 1 THEN 2 ELSE qrz_uploaded END WHERE id = ?"
            )
            for ((id, band) in wrong) {
                statement.clearBindings()
                statement.bindString(1, band)
                statement.bindString(2, id)
                statement.executeUpdateDelete()
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        changed()
        return wrong.size
    }

    private fun isDuplicate(database: SQLiteDatabase, entry: QsoEntry): Boolean =
        database.query(
            "qso", arrayOf("id"), "callsign = ? AND datetime_utc = ? AND band = ? AND mode = ?",
            arrayOf(entry.callsign, entry.datetimeUtc, entry.band, entry.mode), null, null, null, "1"
        ).use { it.moveToFirst() }

    @Synchronized
    private fun migrateFromJson(database: SQLiteDatabase) {
        if (migrated) return
        val json = File(appContext.filesDir, "qso_log.json")
        if (json.exists()) {
            try {
                val entries = Json { ignoreUnknownKeys = true }.decodeFromString<List<QsoEntry>>(json.readText())
                database.beginTransaction()
                try {
                    for (entry in entries) database.insertWithOnConflict("qso", null, entry.toValues(), SQLiteDatabase.CONFLICT_IGNORE)
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
                // Stary plik zostaje jako kopia – nic nie jest kasowane
                json.renameTo(File(appContext.filesDir, "qso_log.migrated.json"))
                changed()
                Log.i(TAG, "Przeniesiono ${entries.size} QSO z qso_log.json do bazy")
            } catch (e: Exception) {
                Log.e(TAG, "Nie udało się przenieść qso_log.json – plik zostaje bez zmian", e)
            }
        }
        migrated = true
    }

    private fun QsoEntry.toValues() = ContentValues().apply {
        put("id", id)
        put("callsign", callsign)
        put("datetime_utc", datetimeUtc)
        put("frequency", frequency)
        put("band", band)
        put("mode", mode)
        put("rst_sent", rstSent)
        put("rst_rcvd", rstRcvd)
        put("comment", comment)
        put("name", name)
        put("qth", qth)
        put("gridsquare", gridSquare)
        if (dxcc != null) put("dxcc", dxcc) else putNull("dxcc")
        put("country", country)
        put("hunted_ref", huntedRef)
        // 0 – niewysłane, 1 – wysłane, 2 – wysłane i potem poprawione (do zastąpienia w QRZ)
        put("qrz_uploaded", if (qrzUploaded) 1 else if (qrzModified) 2 else 0)
        put("eqsl_uploaded", if (eqslUploaded) 1 else 0)
        put("my_ref", myRef)
        put("lotw_confirmed", if (lotwConfirmed) 1 else 0)
        put("eqsl_confirmed", if (eqslConfirmed) 1 else 0)
    }

    private fun Cursor.toEntries(): List<QsoEntry> {
        val list = ArrayList<QsoEntry>(count)
        fun str(name: String) = getString(getColumnIndexOrThrow(name)).orEmpty()
        val dxccIndex = getColumnIndexOrThrow("dxcc")
        while (moveToNext()) {
            list.add(
                QsoEntry(
                    id = str("id"),
                    callsign = str("callsign"),
                    datetimeUtc = str("datetime_utc"),
                    frequency = str("frequency"),
                    band = str("band"),
                    mode = str("mode"),
                    rstSent = str("rst_sent"),
                    rstRcvd = str("rst_rcvd"),
                    comment = str("comment"),
                    name = str("name"),
                    qth = str("qth"),
                    gridSquare = str("gridsquare"),
                    dxcc = if (isNull(dxccIndex)) null else getInt(dxccIndex),
                    country = str("country"),
                    huntedRef = str("hunted_ref"),
                    qrzUploaded = getInt(getColumnIndexOrThrow("qrz_uploaded")) == 1,
                    qrzModified = getInt(getColumnIndexOrThrow("qrz_uploaded")) == 2,
                    eqslUploaded = getInt(getColumnIndexOrThrow("eqsl_uploaded")) != 0,
                    myRef = str("my_ref"),
                    lotwConfirmed = getInt(getColumnIndexOrThrow("lotw_confirmed")) != 0,
                    eqslConfirmed = getInt(getColumnIndexOrThrow("eqsl_confirmed")) != 0
                )
            )
        }
        return list
    }

    companion object {
        private const val TAG = "LogbookRepository"
        private const val DB_NAME = "logbook.db"
        @Volatile private var instance: LogbookRepository? = null

        fun get(context: Context): LogbookRepository =
            instance ?: synchronized(this) {
                instance ?: LogbookRepository(context).also { instance = it }
            }
    }
}
