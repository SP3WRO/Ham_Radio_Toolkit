// @ts-check
// Potwierdzenia QSO z pliku ADIF z LoTW albo eQSL – port utils/QslMatcher.kt. Wersja WWW czyta plik pobrany przez
// użytkownika, więc hasła do LoTW i eQSL nie przechodzą przez serwer aplikacji.
import { Adif, LogStatistics } from "./logbook.js";

/** @typedef {import("./logbook.js").QsoEntry} QsoEntry */
/** @typedef {{callsign: string, datetimeUtc: string, band: string, mode: string, modeGroup: string}} QslRecord */

const WINDOW_MIN = 30;
const minutes = (/** @type {string} */ text) => {
  const ms = Date.parse(`${text.replace(" ", "T")}:00Z`);
  return Number.isNaN(ms) ? null : ms / 60000;
};

/**
 * Rekordy potwierdzeń i serwis, z którego pochodzi plik (null – inny plik ADIF).
 * @param {string} adif @returns {{service: "LoTW" | "eQSL" | null, records: QslRecord[]}}
 */
export function parseQslFile(adif) {
  const raw = Adif.parseRecords(adif);
  const eoh = adif.search(/<eoh>/i);
  const header = eoh >= 0 ? adif.slice(0, eoh) : "";
  const service = /logbook of the world|lotw/i.test(header) || raw.some((f) => Object.keys(f).some((k) => k.startsWith("APP_LOTW_"))) ? "LoTW"
    : /eqsl/i.test(header) ? "eQSL" : null;
  if (!service) return { service, records: [] };
  const records = raw.flatMap((f) => {
    const g = (/** @type {string} */ k) => (f[k] ?? "").trim().toUpperCase();
    const date = g("QSO_DATE"), time = g("TIME_ON"), callsign = g("CALL"), band = g("BAND").toLowerCase();
    const mode = g("SUBMODE") || g("MODE") || g("APP_LOTW_MODE");
    if (!callsign || !band || date.length !== 8 || time.length < 4 || g("APP_EQSL_SWL") === "Y") return [];
    // Pełny raport LoTW zawiera też łączności, których druga strona jeszcze nie potwierdziła
    if (service === "LoTW" && g("QSL_RCVD") !== "Y") return [];
    const group = { CW: "CW", PHONE: "PHONE", DATA: "DIGI" }[g("APP_LOTW_MODEGROUP")] ?? LogStatistics.modeGroup(mode);
    return [{ callsign, datetimeUtc: `${date.slice(0, 4)}-${date.slice(4, 6)}-${date.slice(6, 8)} ${time.slice(0, 2)}:${time.slice(2, 4)}`, band, mode, modeGroup: group }];
  });
  return { service, records };
}

/**
 * Identyfikatory potwierdzonych QSO: znak, pasmo, czas ±30 min (jak w LoTW). strictMode – emisja musi się zgadzać co do
 * grupy (eQSL niczego nie sprawdza); w LoTW emisja rozstrzyga tylko, gdy pasuje kilka łączności.
 * @param {QsoEntry[]} logs @param {QslRecord[]} records @param {boolean} strictMode @returns {Set<string>}
 */
export function matchQsl(logs, records, strictMode) {
  /** @type {Map<string, {q: QsoEntry, at: number}[]>} */
  const index = new Map();
  for (const q of logs) {
    const at = minutes(q.datetimeUtc);
    if (at == null) continue;
    const key = `${q.callsign.toUpperCase()}|${q.band.toLowerCase()}`;
    const list = index.get(key);
    if (list) list.push({ q, at }); else index.set(key, [{ q, at }]);
  }
  /** @type {Set<string>} */
  const confirmed = new Set();
  for (const r of records) {
    const at = minutes(r.datetimeUtc);
    if (at == null) continue;
    let found = (index.get(`${r.callsign}|${r.band}`) ?? []).filter((c) => Math.abs(c.at - at) <= WINDOW_MIN);
    const sameGroup = (/** @type {{q: QsoEntry}} */ c) => LogStatistics.modeGroup(c.q.mode) === r.modeGroup;
    if (strictMode) found = found.filter(sameGroup);
    if (found.length > 1) {
      const exact = found.filter((c) => c.q.mode.toUpperCase() === r.mode);
      const group = found.filter(sameGroup);
      found = exact.length ? exact : group.length ? group : found;
    }
    if (found.length) confirmed.add(found.reduce((a, b) => (Math.abs(b.at - at) < Math.abs(a.at - at) ? b : a)).q.id);
  }
  return confirmed;
}
