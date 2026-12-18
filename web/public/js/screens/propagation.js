// @ts-check
// Propagacja – parametry słoneczne i warunki KF z hamqsl.com, ostrzeżenia NOAA o burzach, mapy troposferyczne Tropocast (PropagationScreen.kt)
import { h, replace, iconButton, icon } from "../ui.js";
import { t, uiLocale } from "../i18n.js";
import { stormAlerts, isExpired, SWPC_ALERTS_PAGE } from "../core/spaceweather.js";
import { settings } from "../store.js";
import { proxied, apiUrl } from "../services.js";
import { parseSolarXml } from "../core/world.js";
import { layout } from "./common.js";

const SOLAR_CACHE = "hrt.solar.v1";
const NOAA_CACHE = "hrt.noaa.v1";
const KIND_KEYS = { WATCH: "prop_noaa_kind_watch", WARNING: "prop_noaa_kind_warning", EXTENDED_WARNING: "prop_noaa_kind_extended",
  ALERT: "prop_noaa_kind_alert", CONTINUED_ALERT: "prop_noaa_kind_continued", SUMMARY: "prop_noaa_kind_summary" };
const TOPIC_KEYS = { GEOMAGNETIC: "prop_noaa_topic_geomagnetic", RADIO_BLACKOUT: "prop_noaa_topic_blackout", RADIATION: "prop_noaa_topic_radiation" };

/** Co komunikat oznacza dla KF/UKF. @param {import("../core/spaceweather.js").NoaaStormAlert} a */
function impactKey(a) {
  if (a.topic === "RADIO_BLACKOUT") return "prop_noaa_hint_blackout";
  if (a.topic === "RADIATION") return "prop_noaa_hint_radiation";
  return a.severity >= 3 ? "sw_kp7" : a.severity === 2 ? "sw_kp6" : a.severity === 1 ? "sw_kp5" : "sw_elevated";
}
let selectedTab = 0;
let tropoOffset = 0;

/** @param {import("../app.js").ScreenContext} ctx */
export function propagationScreen(ctx) {
  const content = h("div", { class: "screen" });
  /** @type {import("../core/world.js").SolarData | null} */
  let solar = null;
  /** @type {string | null} */
  let error = null;
  let loading = false;
  try {
    const cached = localStorage.getItem(SOLAR_CACHE);
    if (cached) solar = parseSolarXml(cached);
  } catch { /* brak kopii */ }

  /** @type {{run: string, frames: {hour: number, valid_at: string, run?: string, forecast_hour?: number}[]} | null} */
  let tropo = null;
  /** @type {string | null} */
  let tropoError = null;
  const area = settings.get().tropocast_area;

  /** @type {import("../core/spaceweather.js").NoaaStormAlert[] | null} */
  let noaa = null;
  /** @type {string | null} */
  let noaaError = null;
  let showPastNoaa = false;
  /** @type {Set<string>} */
  const expandedNoaa = new Set();
  try {
    const cached = localStorage.getItem(NOAA_CACHE);
    if (cached) noaa = stormAlerts(cached, Date.now());
  } catch { /* brak kopii */ }

  async function fetchNoaa() {
    noaaError = null;
    try {
      const body = await (await proxied("swpc", "alerts.json")).text();
      noaa = stormAlerts(body, Date.now());
      try { localStorage.setItem(NOAA_CACHE, body); } catch { /* pełna pamięć */ }
    } catch (e) {
      noaaError = t("prop_noaa_error", /** @type {Error} */ (e).message);
    }
    render();
  }

  /** Panel ostrzeżeń NOAA SWPC (NoaaAlertsCard.kt). */
  function noaaCard() {
    const now = Date.now();
    const active = (noaa ?? []).filter((a) => !isExpired(a, now));
    const past = (noaa ?? []).filter((a) => isExpired(a, now));
    const strongest = Math.max(-1, ...active.map((a) => a.severity));
    const tone = strongest >= 2 ? "danger" : active.length ? "warn" : "";
    const time = new Intl.DateTimeFormat(uiLocale(), { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false, timeZone: "UTC" });
    const row = (/** @type {import("../core/spaceweather.js").NoaaStormAlert} */ a) => {
      const key = `${a.productId}-${a.issuedMs}`;
      const expired = isExpired(a, now);
      const color = a.severity >= 3 ? "#C62828" : a.severity === 2 ? "#E65100" : a.severity === 1 ? "#F9A825" : "#607D8B";
      return h("div", { class: `noaa-row ${expired ? "expired" : ""}`, onclick: () => { expandedNoaa.has(key) ? expandedNoaa.delete(key) : expandedNoaa.add(key); render(); } },
        h("div", { class: "row", style: { gap: "8px" } },
          a.level ? h("span", { class: "badge s", style: { background: color } }, a.level) : null,
          h("span", { class: "body-m semibold grow" }, `${t(KIND_KEYS[a.kind])} • ${t(TOPIC_KEYS[a.topic])}`)),
        h("div", { class: "body-s muted" }, a.headline),
        a.forecast ? h("div", { class: "body-s code" }, t("prop_noaa_forecast", a.forecast)) : null,
        h("div", { class: "body-s" }, t(impactKey(a))),
        h("div", { class: "label-s muted" }, [t("prop_noaa_issued", time.format(a.issuedMs)),
          a.validToMs != null ? t("prop_noaa_valid_to", time.format(a.validToMs)) : null, expired ? t("prop_noaa_expired") : null].filter(Boolean).join(" • ")),
        expandedNoaa.has(key) ? h("div", { class: "body-s code pre" }, a.message) : null);
    };
    return h("section", { class: `card pad col gap-s noaa ${tone}` },
      h("div", { class: "row", style: { gap: "8px" } }, icon(active.length ? "warning" : "checkCircle"),
        h("span", { class: "title-s bold grow" }, t("prop_noaa_title"))),
      noaa == null && !noaaError ? h("div", { class: "progress" }) : null,
      noaa == null && noaaError ? h("div", { class: "body-s error-text" }, noaaError) : null,
      noaa != null ? [
        active.length ? active.map(row) : h("div", { class: "body-m" }, t("prop_noaa_none")),
        past.length ? h("button", { type: "button", class: "btn btn-text", style: { alignSelf: "flex-start", marginLeft: "-12px" },
          onclick: () => { showPastNoaa = !showPastNoaa; render(); } }, showPastNoaa ? t("prop_noaa_hide_past") : t("prop_noaa_show_past", past.length)) : null,
        showPastNoaa ? past.map(row) : null,
        noaaError ? h("div", { class: "body-s error-text" }, noaaError) : null,
      ] : null,
      h("a", { class: "btn btn-text", href: SWPC_ALERTS_PAGE, target: "_blank", rel: "noopener", style: { alignSelf: "flex-start", marginLeft: "-12px" } },
        icon("openInNew"), t("common_source_value", "NOAA SWPC")));
  }

  async function fetchSolar() {
    loading = true;
    error = null;
    render();
    try {
      const xml = await (await proxied("hamqsl", "solarxml.php")).text();
      solar = parseSolarXml(xml);
      try { localStorage.setItem(SOLAR_CACHE, xml); } catch { /* pełna pamięć */ }
    } catch (e) {
      error = solar ? t("prop_offline_cached") : t("prop_download_error", /** @type {Error} */ (e).message);
    } finally {
      loading = false;
      render();
    }
  }

  async function fetchTropo() {
    tropoError = null;
    try {
      const res = await proxied("tropocast", `metadata?model=full&area=${encodeURIComponent(area)}&source=icon-eu`);
      tropo = await res.json();
    } catch (e) {
      tropoError = t("prop_tropocast_error", /** @type {Error} */ (e).message);
    }
    render();
  }

  function tropoUrl() {
    if (!tropo?.frames?.length) return null;
    const target = Date.now() + tropoOffset * 3600 * 1000;
    let best = tropo.frames[0];
    let min = Infinity;
    for (const f of tropo.frames) {
      const d = Math.abs(Date.parse(f.valid_at) - target);
      if (Number.isFinite(d) && d < min) { min = d; best = f; }
    }
    const a = encodeURIComponent(area);
    if (best.run != null && best.forecast_hour != null) return `archive/frames/${encodeURIComponent(best.run)}/${best.forecast_hour}.png?model=full&area=${a}&source=icon-eu`;
    return `frames/${best.hour}.png?run=${encodeURIComponent(tropo.run || "current")}&model=full&area=${a}&source=icon-eu`;
  }

  /** Mapa przez serwer (ten sam adres); gdy serwer jej nie pobierze – bezpośrednio z tropocast.eu bez nagłówka Referer. @param {string} path */
  function tropoImage(path) {
    const img = /** @type {HTMLImageElement} */ (h("img", { class: "map-img", alt: t("prop_vhf_map_desc"), referrerpolicy: "no-referrer" }));
    img.addEventListener("error", () => {
      const direct = `https://tropocast.eu/api/v1/tropo/${path}`;
      if (img.src !== direct) img.src = direct;
      else img.replaceWith(h("div", { class: "body-m error-text", style: { padding: "32px" } }, t("prop_tropocast_error", "HTTP")));
    });
    img.src = apiUrl(`/proxy/tropocast/${path}`);
    return img;
  }

  function render() {
    // Karta Tropocast działa niezależnie od hamqsl.com – zakładki są zawsze widoczne
    const tabs = h("div", { class: "tabs fixed", role: "tablist" }, [t("prop_tab_hf"), t("prop_tab_vhf")].map((label, i) =>
      h("button", { type: "button", role: "tab", class: `tab ${selectedTab === i ? "active" : ""}`, "aria-selected": String(selectedTab === i),
        onclick: () => { selectedTab = i; render(); if (i === 1 && !tropo && !tropoError) fetchTropo(); } }, label)));
    /** @returns {any} */
    const hfTab = () => {
      if (solar) return hfList(solar, noaaCard());
      if (loading) return h("div", { class: "centered" }, h("div", { class: "spinner l" }));
      return null;
    };
    replace(content,
      error && (solar || selectedTab === 0) ? h("div", { class: `body-s error-text ${solar ? "" : "centered"}`, style: { padding: "4px 16px" } }, error) : null,
      selectedTab === 0 && solar ? h("div", { style: { padding: "8px 16px" } }, solarCard(solar)) : null,
      tabs,
      selectedTab === 0 ? hfTab() : tropoTab());
  }

  function tropoTab() {
    const url = tropoUrl();
    const options = [[-6, "-6h"], [-3, "-3h"], [0, t("prop_now")], [3, "+3h"], [6, "+6h"]];
    return h("div", { class: "scroll", style: { alignItems: "center" } },
      h("div", { class: "body-l bold center" }, t("prop_tropocast_title")),
      h("div", { class: "seg", style: { width: "100%" } }, options.map(([o, label]) =>
        h("button", { type: "button", class: `btn ${tropoOffset === o ? "btn-filled" : "btn-tonal"}`, onclick: () => { tropoOffset = Number(o); render(); } }, label))),
      url ? h("div", { class: "card", style: { overflow: "hidden" } },
        tropoImage(url), legend())
        : tropoError ? h("div", { class: "body-m error-text", style: { padding: "32px" } }, tropoError)
          : h("div", { class: "spinner l", style: { margin: "32px" } }));
  }

  if (selectedTab === 1) fetchTropo();
  fetchSolar();
  fetchNoaa();

  const { el } = layout(ctx, {
    title: t("prop_title"),
    actions: [iconButton("refresh", t("common_refresh"), () => { fetchSolar(); fetchNoaa(); })],
    body: content,
  });
  return { el };
}

/** @param {import("../core/world.js").SolarData} d */
function solarCard(d) {
  const item = (label, value) => h("div", { class: "col", style: { alignItems: "center" } },
    h("span", { class: "body-m secondary" }, label), h("span", { class: "title-l bold" }, value));
  return h("section", { class: "card pad" },
    h("div", { class: "label-l primary" }, t("prop_solar_params")),
    h("div", { class: "body-s muted" }, t("prop_updated", d.updated)),
    h("div", { class: "row between", style: { marginTop: "12px" } },
      item("SFI", d.solarFlux), item(t("prop_sunspots"), d.sunspots), item(t("prop_a_index"), d.aIndex), item(t("prop_k_index"), d.kIndex)));
}

/** @param {import("../core/world.js").SolarData} d @param {HTMLElement} [header] */
function hfList(d, header) {
  /** @type {Map<string, {day?: string, night?: string}>} */
  const bands = new Map();
  for (const c of d.hfConditions) {
    const e = bands.get(c.name) ?? {};
    if (c.time.toLowerCase() === "day") e.day = c.condition;
    if (c.time.toLowerCase() === "night") e.night = c.condition;
    bands.set(c.name, e);
  }
  const cell = (c) => h("div", null, c ? conditionBadge(c) : h("span", { class: "muted" }, "-"));
  return h("div", { class: "scroll no-pad" }, h("div", { style: { padding: "16px" } },
    header ?? null,
    h("div", { class: "list-row body-m bold muted" }, h("span"), h("span", null, t("prop_day")), h("span", null, t("prop_night"))),
    [...bands].map(([name, e]) => h("div", { class: "list-row" }, h("span", { class: "body-l bold" }, name), cell(e.day), cell(e.night))),
    h("a", { class: "btn btn-text", href: "https://www.hamqsl.com", target: "_blank", rel: "noopener", style: { marginTop: "8px", marginLeft: "-12px" } },
      icon("openInNew"), t("common_source_value", "HamQSL – Paul N0NBH"))));
}

/** @param {string} condition */
function conditionBadge(condition) {
  const c = condition.toLowerCase();
  const color = { good: "#4CAF50", fair: "#FF9800", poor: "#F44336", "band closed": "#444444" }[c] ?? "#888888";
  const label = { good: "prop_cond_good", fair: "prop_cond_fair", poor: "prop_cond_poor", "band closed": "prop_cond_closed" }[c];
  return h("span", { class: "badge", style: { background: color } }, label ? t(label) : condition);
}

function legend() {
  const items = [["#191C20", "prop_legend_background"], ["#8822CC", "prop_legend_marginal"], ["#4488EE", "prop_legend_weak"],
    ["#22BBEE", "prop_legend_moderate"], ["#33CC44", "prop_legend_good"], ["#EEDD22", "prop_legend_very_good"],
    ["#FF9922", "prop_legend_high"], ["#EE4444", "prop_legend_strong"], ["#FFBBCC", "prop_legend_very_strong"]];
  return h("div", { class: "legend" }, items.map(([color, key]) =>
    h("div", { class: "row" }, h("span", { class: "sw", style: { background: color } }), h("span", null, t(key)))));
}
