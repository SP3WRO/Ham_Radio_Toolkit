// @ts-check
// Roje meteorów z listy roboczej IMO (MeteorShowers.kt). Maksimum podane jako długość ekliptyczna Słońca (λ☉, J2000) –
// z niej liczona jest data maksimum w danym roku; początek i koniec aktywności to daty kalendarzowe z listy IMO.

const DAY_MS = 86_400_000;

/**
 * [zhr] = null – aktywność zmienna; [daytime] – rój dzienny (radiant blisko Słońca, słyszalny tylko w meteor scatter).
 * @typedef {{id: string, nameKey: string, start: [number, number], end: [number, number], peakLongitude: number,
 *   zhr: number | null, velocity: number, ra: number, dec: number, daytime: boolean, parent: string | null}} MeteorShower
 * @typedef {{shower: MeteorShower, startMs: number, peakMs: number, endMs: number}} ShowerOccurrence
 */

/** @param {string} id @param {[number, number]} start @param {[number, number]} end @param {number} peak @param {number | null} zhr @param {number} v @param {number} ra @param {number} dec @param {{daytime?: boolean, parent?: string}} [o] @returns {MeteorShower} */
const s = (id, start, end, peak, zhr, v, ra, dec, o = {}) => ({
  id, nameKey: `met_${id.toLowerCase()}`, start, end, peakLongitude: peak, zhr, velocity: v, ra, dec,
  daytime: o.daytime ?? false, parent: o.parent ?? null,
});

/** @type {MeteorShower[]} */
export const METEOR_SHOWERS = [
  s("QUA", [12, 28], [1, 12], 283.15, 80, 41, 230, 49, { parent: "2003 EH1" }),
  s("LYR", [4, 14], [4, 30], 32.32, 18, 49, 271, 34, { parent: "C/1861 G1 (Thatcher)" }),
  s("ETA", [4, 19], [5, 28], 45.5, 50, 66, 338, -1, { parent: "1P/Halley" }),
  s("ARI", [5, 14], [6, 24], 76.6, 30, 38, 44, 24, { daytime: true }),
  s("ZPE", [5, 20], [7, 5], 78.6, 20, 29, 62, 23, { daytime: true }),
  s("JBO", [6, 22], [7, 2], 95.7, null, 18, 224, 48, { parent: "7P/Pons-Winnecke" }),
  s("BTA", [6, 5], [7, 17], 96.7, 10, 29, 86, 19, { daytime: true, parent: "2P/Encke" }),
  s("CAP", [7, 3], [8, 15], 127.0, 5, 23, 307, -10, { parent: "169P/NEAT" }),
  s("SDA", [7, 12], [8, 23], 127.0, 25, 41, 340, -16, { parent: "96P/Machholz" }),
  s("PER", [7, 17], [8, 24], 140.0, 100, 59, 48, 58, { parent: "109P/Swift-Tuttle" }),
  s("AUR", [8, 28], [9, 5], 158.6, 6, 66, 91, 39, { parent: "C/1911 N1 (Kiess)" }),
  s("SPE", [9, 5], [9, 21], 166.7, 5, 64, 48, 40),
  s("DSX", [9, 9], [10, 9], 184.3, 5, 32, 152, 0, { daytime: true }),
  s("DRA", [10, 6], [10, 10], 195.4, null, 20, 262, 54, { parent: "21P/Giacobini-Zinner" }),
  s("STA", [9, 10], [11, 20], 197.0, 5, 27, 32, 9, { parent: "2P/Encke" }),
  s("ORI", [10, 2], [11, 7], 208.0, 20, 66, 95, 16, { parent: "1P/Halley" }),
  s("NTA", [10, 20], [12, 10], 230.0, 5, 29, 58, 22, { parent: "2P/Encke" }),
  s("LEO", [11, 6], [11, 30], 235.27, 15, 71, 152, 22, { parent: "55P/Tempel-Tuttle" }),
  s("HYD", [12, 3], [12, 20], 256.3, 7, 58, 125, 2),
  s("GEM", [12, 4], [12, 20], 262.2, 150, 35, 112, 33, { parent: "3200 Phaethon" }),
  s("URS", [12, 17], [12, 26], 270.7, 10, 33, 217, 76, { parent: "8P/Tuttle" }),
];

/** Duże roje – najlepsze do meteor scatter. @param {MeteorShower} sh */
export const isMajor = (sh) => (sh.zhr ?? 0) >= 50;

/** @param {string} id */
export const showerById = (id) => METEOR_SHOWERS.find((x) => x.id === id.toUpperCase()) ?? null;

/** @param {number} deg */
const normalize = (deg) => deg - 360 * Math.floor(deg / 360);

/**
 * Długość ekliptyczna Słońca (stopnie, równonoc J2000 – jak w kalendarzu IMO). Algorytm niskiej dokładności
 * z Astronomical Almanac (błąd ~0,01°, kilkanaście minut). @param {number} timeMs
 */
export function solarLongitude(timeMs) {
  const n = timeMs / DAY_MS + 2440587.5 - 2451545.0;
  const g = (357.528 + 0.9856003 * n) * Math.PI / 180;
  const ofDate = 280.460 + 0.9856474 * n + 1.915 * Math.sin(g) + 0.020 * Math.sin(2 * g);
  return normalize(ofDate - 1.397 * (n / 36525));
}

/** Chwila (ms UTC) w roku [year], w której Słońce osiąga długość [longitude]. @param {number} longitude @param {number} year */
export function timeOfSolarLongitude(longitude, year) {
  const yearStart = Date.UTC(year, 0, 1);
  let t = yearStart + normalize(longitude - solarLongitude(yearStart)) / 0.98565 * DAY_MS;
  for (let i = 0; i < 4; i++) t += (normalize(longitude - solarLongitude(t) + 180) - 180) / 0.98565 * DAY_MS;
  return Math.round(t);
}

/** Aktywność roju z maksimum w roku [year]. @param {MeteorShower} sh @param {number} year @returns {ShowerOccurrence} */
export function occurrence(sh, year) {
  const peakMs = timeOfSolarLongitude(sh.peakLongitude, year);
  let startMs = Date.UTC(year, sh.start[0] - 1, sh.start[1]);
  if (startMs > peakMs) startMs = Date.UTC(year - 1, sh.start[0] - 1, sh.start[1]);
  let endMs = Date.UTC(year, sh.end[0] - 1, sh.end[1]) + DAY_MS;
  if (endMs < peakMs) endMs = Date.UTC(year + 1, sh.end[0] - 1, sh.end[1]) + DAY_MS;
  return { shower: sh, startMs, peakMs, endMs };
}

/** @param {ShowerOccurrence} o @param {number} now */
export const isActive = (o, now) => now >= o.startMs && now < o.endMs;

/**
 * Najbliższa aktywność każdego roju (trwająca albo następna), posortowana po początku aktywności.
 * @param {number} nowMs @param {number} [horizonDays] @returns {ShowerOccurrence[]}
 */
export function upcomingShowers(nowMs, horizonDays = 366) {
  const year = new Date(nowMs).getUTCFullYear();
  /** @type {ShowerOccurrence[]} */
  const out = [];
  for (const sh of METEOR_SHOWERS) {
    const next = [year - 1, year, year + 1].map((y) => occurrence(sh, y)).filter((o) => o.endMs > nowMs)
      .sort((a, b) => a.startMs - b.startMs)[0];
    if (next && next.startMs < nowMs + horizonDays * DAY_MS) out.push(next);
  }
  return out.sort((a, b) => a.startMs - b.startMs);
}

/**
 * Plik .ics z aktywnością roju (cały okres) i maksimum – z przypomnieniami 2 dni przed początkiem i dobę przed
 * maksimum. Zastępuje powiadomienia z aplikacji na Androida (przeglądarka nie działa w tle).
 * @param {ShowerOccurrence} o @param {{name: string, activity: string, peak: string, description: string}} text
 */
export function showerIcs(o, text) {
  const stamp = (/** @type {number} */ ms) => new Date(ms).toISOString().replace(/[-:]/g, "").replace(/\.\d{3}/, "");
  const day = (/** @type {number} */ ms) => new Date(ms).toISOString().slice(0, 10).replace(/-/g, "");
  const esc = (/** @type {string} */ v) => v.replace(/\\/g, "\\\\").replace(/[,;]/g, (m) => `\\${m}`).replace(/\n/g, "\\n");
  const year = new Date(o.peakMs).getUTCFullYear();
  const alarm = (/** @type {string} */ trigger, /** @type {string} */ desc) =>
    ["BEGIN:VALARM", "ACTION:DISPLAY", `TRIGGER:${trigger}`, `DESCRIPTION:${esc(desc)}`, "END:VALARM"];
  return ["BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Ham Radio Toolkit//PL",
    "BEGIN:VEVENT", `UID:meteor-${o.shower.id}-${year}-activity@hamradiotoolkit`, `DTSTAMP:${stamp(Date.now())}`,
    `DTSTART;VALUE=DATE:${day(o.startMs)}`, `DTEND;VALUE=DATE:${day(o.endMs)}`, "TRANSP:TRANSPARENT",
    `SUMMARY:${esc(text.activity)}`, `DESCRIPTION:${esc(text.description)}`, ...alarm("-P2D", text.activity), "END:VEVENT",
    "BEGIN:VEVENT", `UID:meteor-${o.shower.id}-${year}-peak@hamradiotoolkit`, `DTSTAMP:${stamp(Date.now())}`,
    `DTSTART:${stamp(o.peakMs)}`, `DTEND:${stamp(o.peakMs + 3_600_000)}`,
    `SUMMARY:${esc(text.peak)}`, `DESCRIPTION:${esc(text.description)}`, ...alarm("-P1D", text.peak), "END:VEVENT",
    "END:VCALENDAR", ""].join("\r\n");
}
