// Port MeteorAndNoaaTest.kt: roje meteorów (λ☉ → data maksimum) i komunikaty NOAA SWPC o burzach
import { test } from "node:test";
import assert from "node:assert/strict";
import { METEOR_SHOWERS, showerById, occurrence, solarLongitude, timeOfSolarLongitude, upcomingShowers, isActive, showerIcs } from "../public/js/core/meteors.js";
import { stormAlerts, isExpired } from "../public/js/core/spaceweather.js";
import { bandmapQsoMode, bandCenterKhz } from "../public/js/core/awards.js";

const utc = (s) => Date.parse(`${s.replace(" ", "T")}:00Z`);
const HOUR = 3_600_000;

test("maksima zgodne z kalendarzem IMO", () => {
  // Perseidy 2025 – 12.08 ok. 20 UT, Kwadrantydy 2026 – 3.01 ok. 21 UT
  const per = occurrence(showerById("PER"), 2025);
  assert.ok(Math.abs(per.peakMs - utc("2025-08-12 20:00")) < 3 * HOUR);
  const qua = occurrence(showerById("QUA"), 2026);
  assert.ok(Math.abs(qua.peakMs - utc("2026-01-03 21:00")) < 3 * HOUR);
  assert.equal(qua.startMs, utc("2025-12-28 00:00"));
  assert.equal(qua.endMs, utc("2026-01-13 00:00"));
});

test("długość Słońca – w obie strony, kolejność etapów", () => {
  for (const sh of METEOR_SHOWERS) {
    const peak = timeOfSolarLongitude(sh.peakLongitude, 2027);
    const diff = Math.abs(solarLongitude(peak) - sh.peakLongitude);
    assert.ok(diff < 0.001 || Math.abs(diff - 360) < 0.001, `${sh.id}: ${diff}`);
    const o = occurrence(sh, 2027);
    assert.ok(o.startMs <= o.peakMs && o.peakMs < o.endMs, sh.id);
  }
});

test("nadchodzące roje w grudniu", () => {
  const now = utc("2026-12-18 12:00");
  const list = upcomingShowers(now);
  const ids = list.map((o) => o.shower.id);
  for (const id of ["GEM", "URS", "QUA", "PER"]) assert.ok(ids.includes(id), id);
  assert.equal(new Set(ids).size, ids.length);
  assert.ok(isActive(list.find((o) => o.shower.id === "GEM"), now));
  assert.ok(Math.abs(list.find((o) => o.shower.id === "QUA").peakMs - utc("2027-01-04 03:00")) < 6 * HOUR);
  assert.deepEqual([...list].sort((a, b) => a.startMs - b.startMs), list);
});

test("plik .ics z przypomnieniami", () => {
  const ics = showerIcs(occurrence(showerById("URS"), 2026), { name: "Ursydy", activity: "Ursydy – aktywność", peak: "Ursydy – maksimum", description: "IMO" });
  assert.match(ics, /DTSTART;VALUE=DATE:20261217/);
  assert.match(ics, /DTEND;VALUE=DATE:20261227/);
  assert.match(ics, /TRIGGER:-P2D/);
  assert.match(ics, /TRIGGER:-P1D/);
  assert.equal(ics.match(/BEGIN:VEVENT/g).length, 2);
});

const ALERTS = JSON.stringify([
  { product_id: "A20F", issue_datetime: "2026-12-18 14:57:31.720", message: "Space Weather Message Code: WATA20\r\nSerial Number: 1145\r\nIssue Time: 2026 Dec 18 1457 UTC\r\n\r\nWATCH: Geomagnetic Storm Category G1 Predicted \r\nHighest Storm Level Predicted by Day:\r\nDec 19:  None (Below G1)   Dec 20:  G1 (Minor)   Dec 21:  G1 (Minor)   \r\nTHIS SUPERSEDES ANY/ALL PRIOR WATCHES IN EFFECT\r\nComment: Added G1 watch for 21 Dec.\r\n\r\nNOAA Space Weather Scale descriptions can be found at\r\nwww.swpc.noaa.gov/noaa-scales-explanation" },
  { product_id: "A20F", issue_datetime: "2026-12-18 14:57:25.647", message: "CANCEL WATCH: Geomagnetic Storm Category G1 Predicted \r\nCancel Serial Number: 1143" },
  { product_id: "K05W", issue_datetime: "2026-12-17 19:25:00.000", message: "WARNING: Geomagnetic K-index of 5 expected \r\nValid From: 2026 Dec 17 1925 UTC\r\nValid To: 2026 Dec 18 0300 UTC\r\nWarning Condition: Onset\r\nNOAA Scale: G1 - Minor" },
  { product_id: "EF3A", issue_datetime: "2026-12-17 17:33:00.000", message: "ALERT: Electron 2MeV Integral Flux exceeded 1,000pfu" },
  { product_id: "XM5S", issue_datetime: "2026-12-16 10:00:00.000", message: "SUMMARY: X-ray Event exceeded M5\r\nNOAA Scale: R2 - Moderate" },
  { product_id: "K04A", issue_datetime: "2026-12-10 12:00:00.000", message: "ALERT: Geomagnetic K-index of 4" },
]);

test("NOAA: najnowsze wydanie produktu, tematy i poziomy", () => {
  const now = utc("2026-12-18 16:00");
  const alerts = stormAlerts(ALERTS, now);
  assert.deepEqual(alerts.map((a) => a.productId), ["A20F", "K05W", "XM5S"]);
  const [watch, warning, flare] = alerts;
  assert.equal(watch.kind, "WATCH");
  assert.equal(watch.level, "G1");
  assert.ok(watch.forecast.includes("Dec 20:  G1"));
  assert.equal(watch.comment, "Added G1 watch for 21 Dec.");
  assert.ok(!isExpired(watch, now));
  assert.equal(warning.level, "G1");
  assert.equal(warning.validToMs, utc("2026-12-18 03:00"));
  assert.ok(isExpired(warning, now));
  assert.equal(flare.topic, "RADIO_BLACKOUT");
  assert.equal(flare.level, "R2");
  assert.equal(flare.severity, 2);
});

test("NOAA: odwołany produkt znika", () => {
  const body = JSON.stringify([
    { product_id: "A20F", issue_datetime: "2026-12-18 14:57:25.647", message: "CANCEL WATCH: Geomagnetic Storm Category G1 Predicted" },
    { product_id: "A20F", issue_datetime: "2026-12-17 08:37:23.853", message: "WATCH: Geomagnetic Storm Category G1 Predicted" },
  ]);
  assert.deepEqual(stormAlerts(body, utc("2026-12-18 16:00")), []);
});

test("Dyplomy: emisja i częstotliwość do okna QSO", () => {
  const spot = (band, mode) => ({ callsign: "SP3X", band, mode, frequencyKhz: null, timeUtc: "", minutesAgo: 0, events: [] });
  assert.equal(bandmapQsoMode(spot("40m", "cw")), "CW");
  assert.equal(bandmapQsoMode(spot("20m", "USB")), "SSB");
  assert.equal(bandmapQsoMode(spot("20m", "DIGI")), "FT8");
  assert.equal(bandmapQsoMode(spot("2m", "")), "FM");
  assert.equal(bandCenterKhz("40m"), "7100");
  assert.equal(bandCenterKhz("13cm"), null);
});
