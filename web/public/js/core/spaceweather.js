// @ts-check
// Komunikaty NOAA SWPC o burzach (SpaceWeather.stormAlerts w aplikacji): burze geomagnetyczne (G), zaniki łączności
// po rozbłyskach (R) i burze radiacyjne (S) z services.swpc.noaa.gov/products/alerts.json. Czasy w UTC.

export const SWPC_ALERTS_PAGE = "https://www.swpc.noaa.gov/products/alerts-watches-and-warnings";

/**
 * @typedef {"WATCH" | "WARNING" | "EXTENDED_WARNING" | "ALERT" | "CONTINUED_ALERT" | "SUMMARY"} NoaaAlertKind
 * @typedef {"GEOMAGNETIC" | "RADIO_BLACKOUT" | "RADIATION"} NoaaStormTopic
 * @typedef {{productId: string, issuedMs: number, kind: NoaaAlertKind, topic: NoaaStormTopic, headline: string,
 *   level: string | null, severity: number, validToMs: number | null, forecast: string | null, comment: string | null, message: string}} NoaaStormAlert
 */

const HEADLINE = /^(CANCEL WATCH|CANCEL WARNING|CANCEL ALERT|CANCEL SUMMARY|EXTENDED WARNING|CONTINUED ALERT|WATCH|WARNING|ALERT|SUMMARY):\s*(.+)$/;
const SCALE = /NOAA Scale:\s*([GRS][1-5])/;
const CATEGORY = /Category\s+([GRS][1-5])/;
const K_INDEX = /K-index of (\d)/;
const MONTHS = { Jan: 0, Feb: 1, Mar: 2, Apr: 3, May: 4, Jun: 5, Jul: 6, Aug: 7, Sep: 8, Oct: 9, Nov: 10, Dec: 11 };

/** "2026-12-18 14:57:31.720" → ms UTC. @param {string} s */
function parseIssue(s) {
  const m = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2}):(\d{2})/.exec(s);
  return m ? Date.UTC(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +m[6]) : null;
}

/** "2026 Dec 18 0300" → ms UTC. @param {string} s */
function parseValid(s) {
  const m = /^(\d{4})\s+([A-Z][a-z]{2})\s+(\d{1,2})\s+(\d{2})(\d{2})/.exec(s);
  const month = m ? MONTHS[/** @type {keyof typeof MONTHS} */ (m[2])] : undefined;
  return m && month != null ? Date.UTC(+m[1], month, +m[3], +m[4], +m[5]) : null;
}

/**
 * Komunikaty o burzach z ostatnich [windowHours] godzin – po jednym, najnowszym na produkt (kolejne wydania
 * zastępują poprzednie, odwołane znikają). Od najnowszych.
 * @param {string} body @param {number} nowMs @param {number} [windowHours] @returns {NoaaStormAlert[]}
 */
export function stormAlerts(body, nowMs, windowHours = 72) {
  const since = nowMs - windowHours * 3_600_000;
  /** @type {Map<string, {issuedMs: number, alert: NoaaStormAlert | null}>} */
  const latest = new Map();
  const list = JSON.parse(body);
  for (const obj of Array.isArray(list) ? list : []) {
    const message = typeof obj?.message === "string" ? obj.message : null;
    const issued = typeof obj?.issue_datetime === "string" ? obj.issue_datetime : null;
    if (!message || !issued) continue;
    const issuedMs = parseIssue(issued);
    if (issuedMs == null || issuedMs < since) continue;
    const productId = typeof obj.product_id === "string" ? obj.product_id : "";
    const lines = message.split(/\r?\n/).map((l) => l.trim());
    let match = null;
    for (const l of lines) { match = HEADLINE.exec(l); if (match) break; }
    if (!match) continue;
    const prefix = match[1], headline = match[2].trim();
    /** @type {NoaaStormTopic} */
    let topic;
    if (/Geomagnetic/i.test(headline)) topic = "GEOMAGNETIC";
    else if (/X-ray/i.test(headline)) topic = "RADIO_BLACKOUT";
    else if (/Proton/i.test(headline)) topic = "RADIATION";
    else continue;

    /** @type {NoaaStormAlert | null} */
    let alert = null;
    if (!prefix.startsWith("CANCEL")) {
      /** @type {NoaaAlertKind} */
      const kind = prefix === "WATCH" ? "WATCH" : prefix === "WARNING" ? "WARNING" : prefix === "EXTENDED WARNING" ? "EXTENDED_WARNING"
        : prefix === "CONTINUED ALERT" ? "CONTINUED_ALERT" : prefix === "SUMMARY" ? "SUMMARY" : "ALERT";
      const scale = SCALE.exec(message)?.[1] ?? CATEGORY.exec(headline)?.[1] ?? null;
      const k = K_INDEX.exec(headline)?.[1];
      const kIndex = k != null ? Number(k) : null;
      const level = scale ?? (kIndex != null ? (kIndex >= 5 ? `G${kIndex - 4}` : `K${kIndex}`) : null);
      const severity = level && !level.startsWith("K") ? Number(level.slice(1)) || 0 : 0;
      const validLine = lines.find((l) => l.startsWith("Valid To:"));
      const validToMs = validLine ? parseValid(validLine.slice(9).trim().replace(/\s*UTC$/, "")) : null;
      const fi = lines.findIndex((l) => l.startsWith("Highest Storm Level Predicted by Day"));
      const forecast = fi >= 0 && lines[fi + 1] ? lines[fi + 1].replace(/\s{2,}/g, "  ") : null;
      const commentLine = lines.find((l) => l.startsWith("Comment:"));
      const comment = commentLine ? commentLine.slice(8).trim() || null : null;
      const text = message.split("NOAA Space Weather Scale descriptions")[0].trim();
      alert = { productId, issuedMs, kind, topic, headline, level, severity, validToMs, forecast, comment, message: text };
    }
    const key = productId || headline;
    const prev = latest.get(key);
    if (!prev || issuedMs > prev.issuedMs) latest.set(key, { issuedMs, alert });
  }
  return [...latest.values()].map((v) => v.alert).filter((a) => a != null)
    .map((a) => /** @type {NoaaStormAlert} */ (a)).sort((a, b) => b.issuedMs - a.issuedMs);
}

/** Ostrzeżenie już nieaktualne: minął czas ważności albo alert sprzed ponad doby. @param {NoaaStormAlert} a @param {number} nowMs */
export function isExpired(a, nowMs) {
  if (a.validToMs != null) return a.validToMs < nowMs;
  if (a.kind === "WATCH") return nowMs - a.issuedMs > 3 * 24 * 3_600_000;
  return nowMs - a.issuedMs > 24 * 3_600_000;
}
