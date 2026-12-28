// Aktywacje POTA/WWFF, potwierdzenia z pliku i symbole APRS – te same zasady co w NewFeaturesTest.kt aplikacji
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { Adif, LogStatistics, keepConfirmations, makeQso } from "../public/js/core/logbook.js";
import { Activations, ParkRefs } from "../public/js/core/parks.js";
import { matchQsl, parseQslFile } from "../public/js/core/qsl.js";
import { POPULAR_SYMBOLS, PRIMARY_SYMBOLS, SECONDARY_SYMBOLS, symbolNameKey } from "../public/js/core/aprs-symbols.js";
import { isValidSymbolCode } from "../public/js/core/aprs.js";
import { repeatermapReportUrl } from "../public/js/core/repeaters.js";
import { repeaters } from "../server/repeaters.mjs";

const qso = (call, at, o = {}) => makeQso({ callsign: call, datetimeUtc: at, frequency: "14074", band: "20m", mode: "SSB", ...o });

test("numery obiektów", () => {
  assert.equal(ParkRefs.program("SP-0012"), "POTA"); assert.equal(ParkRefs.program("SPFF-0001"), "WWFF"); assert.equal(ParkRefs.program("SP/BZ-001"), null);
  assert.equal(ParkRefs.normalize(" sp-0012; spff-0001 sp-0012"), "SP-0012,SPFF-0001");
  assert.ok(!ParkRefs.isValidList("")); assert.ok(!ParkRefs.isValidList("SP-0012, abc"));
});

test("aktywacja: licznik, powtórki, doba UTC i park–park", () => {
  const my = { myRef: "SP-0012,SPFF-0001" };
  const logs = [...Array.from({ length: 10 }, (_, i) => qso(`SP3A${String.fromCharCode(65 + i)}`, "2026-12-27 10:00", my)),
    qso("SP3AA", "2026-12-27 11:00", my), qso("SP3AA", "2026-12-28 00:10", { ...my, huntedRef: "SP-0099" }), qso("DL1ABC", "2026-12-28 00:20")];
  const all = Activations.fromLog(logs);
  assert.deepEqual(all.map((a) => `${a.ref} ${a.date} ${a.validQso} ${a.progress} ${a.completed}`),
    ["SP-0012 2026-12-28 1 1 false", "SPFF-0001 2026-12-28 1 11 false", "SP-0012 2026-12-27 10 10 true", "SPFF-0001 2026-12-27 10 10 false"]);
  assert.equal(all[0].parkToPark, 1);
  const next = Activations.current(logs, "SP-0012,SPFF-0001", "2026-12-29");
  assert.deepEqual(next.map((a) => a.progress), [0, 11]);
  assert.ok(Activations.isDupe([logs[0]], "SP-0012", "2026-12-27", "20M", "ssb"));
  assert.ok(!Activations.isDupe([logs[0]], "SP-0012", "2026-12-28", "20m", "SSB"));
  assert.ok(!Activations.isDupe([logs[0]], "SP-0013", "2026-12-27", "20m", "SSB"));
});

test("ADIF aktywacji i kopia dziennika z własnym obiektem", () => {
  const q = qso("DL1ABC", "2026-12-27 10:00", { myRef: "SP-0012,SPFF-0001", huntedRef: "DE-0001", lotwConfirmed: true });
  const [wwff, pota] = Activations.fromLog([q]).sort((a, b) => (a.program < b.program ? 1 : -1));
  const p = Adif.generateActivation(pota, "SP3WRO/P");
  for (const s of ["<MY_POTA_REF:7>SP-0012 ", "<MY_SIG:4>POTA <MY_SIG_INFO:7>SP-0012 ", "<POTA_REF:7>DE-0001 ", "<STATION_CALLSIGN:8>SP3WRO/P "]) assert.ok(p.includes(s), s);
  assert.ok(!p.includes("LOTW_QSL_RCVD"));
  const w = Adif.generateActivation(wwff, "SP3WRO/P");
  assert.ok(w.includes("<MY_WWFF_REF:9>SPFF-0001 ")); assert.ok(!w.includes("DE-0001"));
  assert.equal(Activations.fileName("SP3WRO/P", pota), "SP3WRO_P@SP-0012-20261227.adi");
  const back = Adif.parse(Adif.generate([q])).entries[0];
  assert.equal(back.myRef, "SP-0012,SPFF-0001"); assert.equal(back.lotwConfirmed, true); assert.equal(back.eqslConfirmed, false);
  assert.equal(Adif.parse("<CALL:4>K1AB<QSO_DATE:8>20260101<TIME_ON:4>1000<BAND:3>20m<MODE:2>CW<MY_POTA_REF:13>US-1234@US-CA<EOR>").entries[0].myRef, "US-1234");
});

test("ADIF: długość w bajtach, Windows-1250 i nieistniejąca data", () => {
  const rec = (name) => `<CALL:6>SP3ABC<QSO_DATE:8>20260101<TIME_ON:4>1000<BAND:3>20m<MODE:2>CW${name}<QTH:4>Pila<EOR>`;
  for (const n of [8, 4]) { const e = Adif.parse(rec(`<NAME:${n}>Łóść`)).entries[0]; assert.equal(e.name, "Łóść"); assert.equal(e.qth, "Pila"); }
  assert.equal(Adif.decode(new Uint8Array([0xa3, 0xf3, 0x64, 0x9f])), "Łódź");
  assert.equal(Adif.decode(new TextEncoder().encode("\ufeffŁódź")), "Łódź");
  assert.equal(Adif.parse(rec("").replace("20260101", "20260230")).skipped, 1);
});

test("potwierdzenia z plików LoTW i eQSL", () => {
  const logs = [qso("DL1ABC", "2026-12-01 10:00", { id: "a", dxcc: 230, country: "Germany" }), qso("DL1ABC", "2026-12-01 10:20", { id: "b", mode: "CW" }),
    qso("K1XX", "2026-12-01 12:00", { id: "c", mode: "FT8" }), qso("K1XX", "2026-12-02 12:00", { id: "d", mode: "FT8" })];
  const r = (call, time, mode, extra = "") => `<CALL:${call.length}>${call}<BAND:3>20M<MODE:${mode.length}>${mode}<QSO_DATE:8>20261201<TIME_ON:6>${time}00${extra}<EOR>\n`;
  const lotw = parseQslFile(`ARRL Logbook of the World Status Report\n<PROGRAMID:4>LoTW\n<eoh>\n${r("DL1ABC", "1015", "SSB", "<APP_LoTW_MODEGROUP:5>PHONE<QSL_RCVD:1>Y")}${r("K1XX", "1200", "FT8", "<QSL_RCVD:1>N")}`);
  assert.equal(lotw.service, "LoTW");
  assert.deepEqual([...matchQsl(logs, lotw.records, false)], ["a"]);
  const eqsl = parseQslFile(`eQSL.cc DownloadInBox\n<PROGRAMID:21>eQSL.cc DownloadInBox\n<EOH>\n${r("K1XX", "1229", "FT8")}${r("DL1ABC", "1020", "RTTY")}${r("K1XX", "1231", "FT8")}`);
  assert.equal(eqsl.service, "eQSL");
  assert.deepEqual([...matchQsl(logs, eqsl.records, true)], ["c"]);
  assert.equal(parseQslFile(Adif.generate(logs)).service, null);
  const s = LogStatistics.compute([{ ...logs[0], lotwConfirmed: true }]);
  assert.equal(s.dxccLotw, 1); assert.equal(s.dxccEqsl, 0); assert.equal(s.dxccLotwPerBand["20m"], 1); assert.equal(s.lotwQso, 1);
  const before = { ...logs[0], lotwConfirmed: true };
  assert.equal(keepConfirmations({ ...before, comment: "x" }, before).lotwConfirmed, true);
  assert.equal(keepConfirmations({ ...before, band: "40m" }, before).lotwConfirmed, false);
});

test("symbole APRS do wyboru", () => {
  const en = JSON.parse(readFileSync(new URL("../public/data/i18n/en.json", import.meta.url), "utf8"));
  assert.equal(POPULAR_SYMBOLS.length, 24);
  for (const [code, key] of POPULAR_SYMBOLS) { assert.ok(PRIMARY_SYMBOLS.includes(code), code); assert.ok(en[key], key); }
  for (const c of [...PRIMARY_SYMBOLS, ...SECONDARY_SYMBOLS]) assert.ok(isValidSymbolCode(c), c);
  assert.ok(!PRIMARY_SYMBOLS.includes("/_")); assert.equal(symbolNameKey("/b"), "aprs_sym_bicycle"); assert.equal(symbolNameKey("S#"), null);
});

test("repeatermap.de: stała siatka, kopia i odpowiedź bez listy", async () => {
  assert.equal(repeatermapReportUrl(" sr3dmr", "pl"), "https://www.repeatermap.de/new_repeater.php?callsign=SR3DMR&lang=en");
  const realFetch = globalThis.fetch;
  const urls = [];
  let body = "{}";
  globalThis.fetch = async (u) => { urls.push(String(u)); return new Response(body); };
  try {
    await assert.rejects(repeaters("repeatermap", 52.4, 16.9, "test"));
    body = '{"locations":[]}';
    const failed = urls.length;
    await repeaters("repeatermap", 52.4, 16.9, "test");
    const loaded = urls.length;
    assert.equal(loaded, failed * 2);
    await repeaters("repeatermap", 52.41, 16.92, "test");
    assert.equal(urls.length, loaded);
  } finally { globalThis.fetch = realFetch; }
});

test("każdy tekst użyty na ekranach istnieje w tłumaczeniach", async () => {
  const { readdirSync } = await import("node:fs");
  const en = JSON.parse(readFileSync(new URL("../public/data/i18n/en.json", import.meta.url), "utf8"));
  const dir = new URL("../public/js/screens/", import.meta.url);
  for (const f of readdirSync(dir)) for (const m of readFileSync(new URL(f, dir), "utf8").matchAll(/\bt\("([a-z][a-z0-9_]+)"/g)) assert.ok(m[1] in en, `${f}: ${m[1]}`);
});
