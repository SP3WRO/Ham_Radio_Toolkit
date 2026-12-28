// @ts-check
// Aktywacja POTA/WWFF: własny obiekt w każdym nowym QSO, licznik i plik ADIF – port ActivationScreen.kt
import { h, replace, iconButton, icon, textField, button, toast, saveTextFile } from "../ui.js";
import { t } from "../i18n.js";
import { settings } from "../store.js";
import { logbook } from "../db.js";
import { Adif } from "../core/logbook.js";
import { Activations, ParkRefs } from "../core/parks.js";
import { Callsigns } from "../core/radio.js";
import { qsoDialog } from "./logger.js";
import { layout } from "./common.js";

/** @typedef {import("../core/parks.js").ParkActivation} ParkActivation */

export const todayUtc = () => new Date().toISOString().slice(0, 10);
const programBadge = (/** @type {string} */ p) => h("span", { class: "badge s", style: { background: p === "POTA" ? "#2e7d32" : "#1565c0" } }, p);

/** Stan trwającej aktywacji (pusta lista, gdy żadna nie trwa). */
export const currentActivation = () => Activations.current(logbook.all(), settings.get().activation_refs, todayUtc());

/** @param {import("../app.js").ScreenContext} ctx */
export function activationScreen(ctx) {
  const host = h("div", { class: "scroll", style: { paddingBottom: "96px" } });
  const fab = h("div", { style: { display: "contents" } });
  const stationCall = () => { const c = settings.get().callsign; return c === "NOCALL" ? "" : c; };
  const activationCall = () => settings.get().activation_callsign || stationCall();
  const form = { refs: (ctx.params[0] ?? "").toUpperCase(), call: activationCall() };

  async function exportAdif(/** @type {ParkActivation} */ a) {
    const call = activationCall();
    try {
      await saveTextFile(Activations.fileName(call, a), Adif.generateActivation(a, call), "application/octet-stream");
      toast(t("log_exported", a.qsos.length));
    } catch (e) {
      toast(t("log_file_write_error", /** @type {Error} */ (e).message));
    }
  }

  function startCard() {
    const refsOk = () => ParkRefs.isValidList(form.refs);
    const callOk = () => Callsigns.isValidAmateur(form.call.trim());
    const check = () => {
      refs.setError(!!form.refs.trim() && !refsOk());
      call.setError(!!form.call.trim() && !callOk());
      start.disabled = !refsOk() || !callOk();
    };
    const refs = textField({ label: t("actv_refs"), value: form.refs, uppercase: true, placeholder: "SP-0012, SPFF-0001", support: t("actv_refs_hint"),
      oninput: (v) => { form.refs = v; check(); } });
    const call = textField({ label: t("actv_call"), value: form.call, uppercase: true, oninput: (v) => { form.call = v; check(); } });
    const start = /** @type {HTMLButtonElement} */ (button(t("actv_start"), () =>
      settings.set({ activation_refs: ParkRefs.normalize(form.refs), activation_callsign: form.call.trim().toUpperCase() })));
    check();
    return h("section", { class: "card pad col gap-l" }, h("div", { class: "body-m" }, t("actv_intro")), refs, call, start,
      button(t("actv_find"), () => ctx.navigate("activations"), "text"));
  }

  /** @param {ParkActivation} a */
  function currentCard(a) {
    return h("section", { class: `card pad col gap-s ${a.completed ? "running" : ""}` },
      h("div", { class: "row" }, programBadge(a.program), h("span", { class: "title-m bold grow" }, a.ref),
        h("span", { class: "headline-s bold" }, `${a.progress} / ${a.required}`)),
      h("div", { class: "meter", role: "progressbar", "aria-valuenow": a.progress, "aria-valuemin": 0, "aria-valuemax": a.required, "aria-label": a.ref },
        h("span", { style: { width: `${Math.min(100, (a.progress / a.required) * 100)}%` } })),
      h("div", { class: "body-m semibold" }, a.completed ? t("actv_done") : t("actv_missing", a.required - a.progress)),
      h("div", { class: "body-s" }, t("actv_today", a.validQso, a.parkToPark)),
      h("div", { class: "body-s muted" }, t(a.program === "POTA" ? "actv_rule_pota" : "actv_rule_wwff")));
  }

  /** @param {ParkActivation} a */
  const historyCard = (a) => h("section", { class: "card pad-s row between" },
    h("div", { class: "col grow" }, h("span", { class: "semibold" }, `${a.ref}  •  ${a.date}`),
      h("span", { class: "body-s muted" }, `${t("actv_today", a.validQso, a.parkToPark)}  •  ${a.progress}/${a.required}${a.completed ? " ✓" : ""}`)),
    iconButton("download", t("actv_export"), () => exportAdif(a)));

  function addQso() {
    const last = logbook.all()[0];
    qsoDialog({
      defaults: { frequency: last?.frequency ?? "14195", mode: last?.mode ?? "SSB", rstSent: last?.rstSent ?? "59", rstRcvd: last?.rstRcvd ?? "59" },
      onsave: async (entry) => { await logbook.put(entry); toast(t("dx_qso_logged", entry.callsign)); },
    });
  }

  function render() {
    const active = !!settings.get().activation_refs;
    const history = Activations.fromLog(logbook.all());
    replace(host,
      active ? [h("div", { class: "body-m" }, t("actv_running", activationCall() || "—")), currentActivation().map(currentCard),
        button(t("actv_end"), () => { form.refs = ""; settings.set({ activation_refs: "", activation_callsign: "" }); }, "outlined")] : startCard(),
      h("div", { class: "section-title" }, t("actv_history")),
      history.length ? history.map(historyCard) : h("div", { class: "body-m muted" }, t("actv_history_empty")));
    replace(fab, active ? h("button", { type: "button", class: "fab extended", onclick: addQso }, icon("add"), t("log_add_qso")) : null);
  }

  render();
  const subs = [settings.subscribe(render), logbook.subscribe(render)];
  // O północy UTC zaczyna się nowa aktywacja POTA
  let day = todayUtc();
  const timer = setInterval(() => { if (day !== todayUtc()) { day = todayUtc(); render(); } }, 30_000);
  const { el } = layout(ctx, { title: t("actv_title"), body: h("div", { class: "screen", style: { position: "relative" } }, host, fab) });
  return { el, destroy: () => { subs.forEach((u) => u()); clearInterval(timer); } };
}
