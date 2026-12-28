package io.github.sp3wro.hamradiotoolkit.utils

import io.github.sp3wro.hamradiotoolkit.R

/** Symbole APRS do wyboru w ustawieniach. Kod to tabela ('/' podstawowa, '\\' alternatywna) i znak symbolu. */
object AprsSymbols {
    /** Najczęstsze symbole stacji, z nazwami. */
    val popular: List<Pair<String, Int>> = listOf(
        "/>" to R.string.settings_aprs_icon_car,
        "/<" to R.string.settings_aprs_icon_motorcycle,
        "/v" to R.string.settings_aprs_icon_van,
        "/[" to R.string.settings_aprs_icon_walker,
        "/-" to R.string.settings_aprs_icon_home,
        "/;" to R.string.settings_aprs_icon_tent,
        "/b" to R.string.aprs_sym_bicycle,
        "/j" to R.string.aprs_sym_jeep,
        "/k" to R.string.aprs_sym_pickup,
        "/u" to R.string.aprs_sym_truck,
        "/R" to R.string.aprs_sym_camper,
        "/U" to R.string.aprs_sym_bus,
        "/=" to R.string.aprs_sym_train,
        "/Y" to R.string.aprs_sym_sailboat,
        "/s" to R.string.aprs_sym_motorboat,
        "/C" to R.string.aprs_sym_canoe,
        "/'" to R.string.aprs_sym_plane,
        "/X" to R.string.aprs_sym_helicopter,
        "/O" to R.string.aprs_sym_balloon,
        "/y" to R.string.aprs_sym_yagi,
        "/r" to R.string.aprs_sym_tower,
        "/l" to R.string.aprs_sym_laptop,
        "/e" to R.string.aprs_sym_horse,
        "/p" to R.string.aprs_sym_dog
    )

    // Pominięte: miejsca bez rysunku (krzyżyki w arkuszu), '|' i '~' zarezerwowane dla TNC oraz symbole, po których
    // odbiorcy oczekują dodatkowych danych: '_' (stacja pogodowa) i '/\\' (namierzanie). Nadal można je wpisać ręcznie.
    val primary: List<String> = codes('/', "\"DJ\\_{|}~")
    val secondary: List<String> = codes('\\', "\"%12345678=MYZ\\]_lqx|}~")

    private fun codes(table: Char, skipped: String): List<String> =
        ('!'..'~').filter { it !in skipped }.map { "$table$it" }

    fun nameOf(code: String): Int? = popular.firstOrNull { it.first == code }?.second
}
