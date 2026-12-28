// @ts-check
// Symbole APRS do wyboru w ustawieniach – port utils/AprsSymbols.kt. Kod to tabela ('/' albo '\') i znak symbolu.

/** Najczęstsze symbole stacji z kluczami nazw. @type {[string, string][]} */
export const POPULAR_SYMBOLS = [
  ["/>", "settings_aprs_icon_car"], ["/<", "settings_aprs_icon_motorcycle"], ["/v", "settings_aprs_icon_van"], ["/[", "settings_aprs_icon_walker"],
  ["/-", "settings_aprs_icon_home"], ["/;", "settings_aprs_icon_tent"], ["/b", "aprs_sym_bicycle"], ["/j", "aprs_sym_jeep"], ["/k", "aprs_sym_pickup"],
  ["/u", "aprs_sym_truck"], ["/R", "aprs_sym_camper"], ["/U", "aprs_sym_bus"], ["/=", "aprs_sym_train"], ["/Y", "aprs_sym_sailboat"],
  ["/s", "aprs_sym_motorboat"], ["/C", "aprs_sym_canoe"], ["/'", "aprs_sym_plane"], ["/X", "aprs_sym_helicopter"], ["/O", "aprs_sym_balloon"],
  ["/y", "aprs_sym_yagi"], ["/r", "aprs_sym_tower"], ["/l", "aprs_sym_laptop"], ["/e", "aprs_sym_horse"], ["/p", "aprs_sym_dog"],
];

const codes = (/** @type {string} */ table, /** @type {string} */ skipped) =>
  Array.from({ length: 94 }, (_, i) => String.fromCharCode(33 + i)).filter((c) => !skipped.includes(c)).map((c) => table + c);

// Pominięte: miejsca bez rysunku, '|' i '~' zarezerwowane dla TNC oraz symbole, po których odbiorcy oczekują
// dodatkowych danych: '_' (stacja pogodowa) i '/\' (namierzanie). Nadal można je wpisać ręcznie.
export const PRIMARY_SYMBOLS = codes("/", "\"DJ\\_{|}~");
export const SECONDARY_SYMBOLS = codes("\\", "\"%12345678=MYZ\\]_lqx|}~");

/** Klucz nazwy symbolu albo null. @param {string} code */
export const symbolNameKey = (code) => POPULAR_SYMBOLS.find(([c]) => c === code)?.[1] ?? null;
