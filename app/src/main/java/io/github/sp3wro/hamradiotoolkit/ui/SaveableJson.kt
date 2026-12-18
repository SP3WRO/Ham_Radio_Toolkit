package io.github.sp3wro.hamradiotoolkit.ui

import androidx.compose.runtime.saveable.Saver
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

@PublishedApi
internal val saverJson = Json { ignoreUnknownKeys = true }

/**
 * Zapis stanu ekranu (np. otwartego okna logowania QSO) jako JSON – przeżywa obrót ekranu
 * i odtworzenie aktywności. Typ musi być @Serializable; działa też dla typów nullowalnych.
 */
inline fun <reified T> jsonSaver(): Saver<T, String> {
    val serializer = serializer<T>()
    return Saver(
        save = { value -> saverJson.encodeToString(serializer, value) },
        restore = { saved -> runCatching { saverJson.decodeFromString(serializer, saved) }.getOrNull() }
    )
}
