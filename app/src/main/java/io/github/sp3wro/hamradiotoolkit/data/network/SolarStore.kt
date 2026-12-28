package io.github.sp3wro.hamradiotoolkit.data.network

import android.content.Context
import io.github.sp3wro.hamradiotoolkit.data.model.SolarData
import java.io.File

/** Ostatnie dane z hamqsl.com, wspólne dla ekranu Propagacja i widżetu. Operacje blokujące – poza wątkiem UI. */
object SolarStore {
    class Stored(val data: SolarData, val savedAtMs: Long)

    private fun file(context: Context) = File(context.applicationContext.filesDir, "solar_cache.xml")

    fun load(context: Context): Stored? {
        val file = file(context)
        if (!file.exists()) return null
        val data = runCatching { SolarXmlParser.parse(file.readText()) }.getOrNull() ?: return null
        return if (isUsable(data)) Stored(data, file.lastModified()) else null
    }

    /** Zapisuje tylko odpowiedź z prawdziwymi danymi – strona błędu serwera nie skasuje dobrej kopii. */
    fun save(context: Context, rawXml: String, data: SolarData) {
        if (isUsable(data)) runCatching { file(context).writeText(rawXml) }
    }

    fun isUsable(data: SolarData): Boolean = data.solarFlux.isNotBlank() && data.hfConditions.isNotEmpty()
}
