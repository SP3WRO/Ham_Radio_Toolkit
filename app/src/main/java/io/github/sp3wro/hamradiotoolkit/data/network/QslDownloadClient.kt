package io.github.sp3wro.hamradiotoolkit.data.network

import io.github.sp3wro.hamradiotoolkit.AppStrings
import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.utils.AdifParser
import io.github.sp3wro.hamradiotoolkit.utils.QslMatcher
import io.github.sp3wro.hamradiotoolkit.utils.QslRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** Pobrane potwierdzenia; [since] – data do następnego pobrania (null = zostaje poprzednia). */
class QslDownload(val records: List<QslRecord>, val since: String?)

/**
 * Pobieranie potwierdzeń z LoTW i eQSL. Oba serwisy opisują wyłącznie zapytania GET z loginem i hasłem
 * w adresie (HTTPS), dlatego adresu nie wolno zapisywać w logach ani pokazywać w komunikatach błędów.
 */
class QslDownloadClient(
    // Pierwsze pobranie dużego logu LoTW przygotowuje nawet kilka minut
    private val client: OkHttpClient = HttpClients.default.newBuilder().readTimeout(4, TimeUnit.MINUTES).build()
) {
    // https://lotw.arrl.org/lotw-help/developer-query-qsos-qsls/
    suspend fun fromLotw(login: String, password: String, since: String?): QslDownload {
        val url = "https://lotw.arrl.org/lotwuser/lotwreport.adi".toHttpUrl().newBuilder()
            .addQueryParameter("login", login)
            .addQueryParameter("password", password)
            .addQueryParameter("qso_query", "1")
            .addQueryParameter("qso_qsl", "yes")
            // Bez tej daty LoTW zwraca tylko nowe od ostatniego pobrania, także przez inny program
            .addQueryParameter("qso_qslsince", since ?: "1900-01-01")
            .build()
        return parseLotw(get(url, "LoTW"))
    }

    // https://www.eqsl.cc/qslcard/DownloadInBox.txt – strona z odnośnikiem do gotowego pliku
    suspend fun fromEqsl(login: String, password: String, since: String?): QslDownload {
        val startedAt = System.currentTimeMillis()
        val url = "https://www.eqsl.cc/qslcard/DownloadInBox.cfm".toHttpUrl().newBuilder()
            .addQueryParameter("UserName", login)
            .addQueryParameter("Password", password)
            .addQueryParameter("HamOnly", "1")
            .apply { if (since != null) addQueryParameter("RcvdSince", since) }
            .build()
        val link = eqslFileLink(get(url, "eQSL"))
        // Doba zapasu na strefę czasową serwera; powtórzone karty i tak zapisują się raz
        val next = SimpleDateFormat("yyyyMMddHHmm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(startedAt - 24 * 3600_000L))
        if (link == null) return QslDownload(emptyList(), next)
        val file = url.resolve(link)?.newBuilder()?.scheme("https")?.build()
        if (file == null || (file.host != "eqsl.cc" && !file.host.endsWith(".eqsl.cc"))) throw IOException(unexpected("eQSL"))
        val adif = get(file, "eQSL")
        if (!adif.contains("<EOH>", ignoreCase = true)) throw IOException(unexpected("eQSL"))
        return QslDownload(QslMatcher.parse(adif), next)
    }

    private suspend fun get(url: HttpUrl, service: String): String = withContext(Dispatchers.IO) {
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException(AppStrings.get(R.string.err_http_from, response.code, service))
                AdifParser.decode(response.body?.bytes() ?: ByteArray(0))
            }
        } catch (e: IOException) {
            throw IOException((e.message ?: e.javaClass.simpleName).replace(url.toString(), url.host))
        }
    }

    companion object {
        private fun unexpected(service: String) = AppStrings.get(R.string.qsl_unexpected, service)

        internal fun parseLotw(body: String): QslDownload {
            // Przy błędzie LoTW odsyła stronę HTML zamiast pliku, więc nie ma w niej końca nagłówka
            if (!body.contains("<EOH>", ignoreCase = true)) {
                val badLogin = body.contains("password incorrect", ignoreCase = true) || body.contains("name=\"password\"", ignoreCase = true)
                throw IOException(if (badLogin) AppStrings.get(R.string.qsl_bad_login, "LoTW") else unexpected("LoTW"))
            }
            val since = Regex("<APP_LoTW_LASTQSL:(\\d+)[^>]*>([0-9: -]+)", RegexOption.IGNORE_CASE).find(body)
                ?.let { it.groupValues[2].take(it.groupValues[1].toInt()).trim() }?.takeIf { it.length >= 10 }
            return QslDownload(QslMatcher.parse(body), since)
        }

        /** Adres pliku .adi ze strony wynikowej; null = skrzynka nie ma nowych kart. */
        internal fun eqslFileLink(html: String): String? {
            Regex("href\\s*=\\s*[\"']?([^\"'\\s>]+\\.adi)", RegexOption.IGNORE_CASE).find(html)?.let { return it.groupValues[1] }
            val text = html.replace(Regex("<[^>]+>"), " ")
            if (text.contains("no log entries", ignoreCase = true)) return null
            val error = Regex("Error:\\s*([^\\n]+)", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.trim()
            throw IOException(if (error.isNullOrEmpty()) unexpected("eQSL") else "eQSL: ${error.take(120)}")
        }
    }
}
