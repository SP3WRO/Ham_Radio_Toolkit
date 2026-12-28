// @ts-check
// Ustawienia (SettingsScreen.kt) – te same sekcje; powiadomienia i konta dojdą z funkcjami online
import { h, settingsSection, settingsChoice, settingsText, settingsSwitch, settingsSlider, settingsItem, divider, replace, dialog, button, textField } from "../ui.js";
import { t, LANGUAGES } from "../i18n.js";
import { settings, credentials } from "../store.js";
import { serverStatus, cty, ctyInfo } from "../services.js";
import { APP_VERSION } from "../core/logbook.js";
import { Callsigns } from "../core/radio.js";
import { Maidenhead } from "../core/geo.js";
import { isValidSymbolCode } from "../core/aprs.js";
import { POPULAR_SYMBOLS, PRIMARY_SYMBOLS, SECONDARY_SYMBOLS, symbolNameKey } from "../core/aprs-symbols.js";
import { aprsSymbolPreview } from "./aprs.js";
import { layout } from "./common.js";

const APRS_SSID = /^-?(\d|1[0-5])$/;

/** Ikona na jasnym tle – część symboli jest czarna i ginęłaby w ciemnym motywie. @param {string} code @param {number} [size] */
const symbolTile = (code, size = 32) => h("span", { class: "sym-tile" }, aprsSymbolPreview(code, size));

/**
 * Okno wyboru ikony APRS (AprsSymbolPicker.kt). Siatka i pole na własny kod to jeden wybór: dotknięcie ikony wpisuje
 * jej kod, a wpisany kod zaznacza ikonę. @param {string} current @param {(code: string) => void} onsave
 */
function aprsSymbolDialog(current, onsave) {
  /** @type {[string, string[]][]} */
  const groups = [["aprs_sym_popular", POPULAR_SYMBOLS.map(([c]) => c)], ["aprs_sym_primary", PRIMARY_SYMBOLS], ["aprs_sym_secondary", SECONDARY_SYMBOLS]];
  let code = current;
  let group = Math.max(0, groups.findIndex(([, list]) => list.includes(current)));
  const preview = h("div", { class: "sym-preview" });
  const tabs = h("div", { class: "tabs fixed", role: "tablist", style: { background: "transparent" } });
  const grid = h("div", { class: "sym-grid", role: "radiogroup" });
  /** @type {HTMLButtonElement} */
  let save;
  const field = textField({ label: t("settings_aprs_icon_custom"), value: code, maxlength: 2, oninput: (v) => { code = v; update(); } });
  const update = () => {
    const valid = isValidSymbolCode(code);
    field.setError(!valid);
    field.setSupport(t(valid ? "settings_aprs_icon_custom_desc" : "settings_aprs_icon_custom_invalid"));
    replace(preview, valid ? symbolTile(code, 40) : null);
    if (save) save.disabled = !valid;
    grid.querySelectorAll("button").forEach((b) => {
      b.setAttribute("aria-checked", String(b.dataset.code === code));
      b.classList.toggle("selected", b.dataset.code === code);
    });
  };
  const renderGroup = () => {
    replace(tabs, groups.map(([key], i) => h("button", { type: "button", role: "tab", class: `tab ${i === group ? "active" : ""}`, "aria-selected": String(i === group),
      onclick: () => { group = i; renderGroup(); } }, t(key))));
    grid.classList.toggle("named", group === 0);
    replace(grid, groups[group][1].map((c) => {
      const name = group === 0 ? t(String(symbolNameKey(c))) : c;
      const b = h("button", { type: "button", role: "radio", class: "sym-cell", "aria-label": name, onclick: () => { code = c; field.input.value = c; update(); } },
        symbolTile(c), h("span", null, name));
      b.dataset.code = c;
      return b;
    }));
    grid.scrollTop = 0;
    update();
  };
  dialog({
    title: t("settings_aprs_icon"),
    body: h("div", { class: "sym-picker" }, h("div", { class: "row top", style: { gap: "12px" } }, h("div", { class: "grow" }, field), preview), tabs, grid),
    actions: (close) => [button(t("common_cancel"), close, "text"),
      (save = /** @type {HTMLButtonElement} */ (button(t("common_save"), () => { onsave(code); close(); }, "text")))],
  });
  renderGroup();
}

/** Konta w serwisach (AccountsSettings) – na razie te, z których korzysta wyszukiwarka znaków. */
/** @param {() => void} rerender */
function accountRows(rerender) {
  const c = credentials.get();
  /** @param {string} title @param {keyof typeof c} key @param {{secret?: boolean, desc?: string, uppercase?: boolean}} [o] */
  const item = (title, key, o = {}) => settingsText({ title, value: c[key], secret: o.secret, uppercase: o.uppercase, emptySummary: o.desc,
    onsave: (v) => { credentials.set({ [key]: v }); rerender(); } });
  return [
    divider(), item(t("settings_login", "HamQTH"), "hamQthUser", { desc: t("settings_hamqth_desc") }),
    divider(), item(t("settings_password", "HamQTH"), "hamQthPassword", { secret: true }),
    divider(), item(t("settings_login", "QRZCQ"), "qrzcqUser", { desc: t("settings_qrzcq_desc") }),
    divider(), item(t("settings_password", "QRZCQ"), "qrzcqPassword", { secret: true }),
  ];
}

/** @param {import("../app.js").ScreenContext} ctx */
export function settingsScreen(ctx) {
  const host = h("div", { class: "scroll settings" });
  const serverRow = h("div");
  let serverOk = /** @type {boolean | null} */ (null);

  const render = () => {
    const s = settings.get();
    const km = (v) => t("common_km", String(v));
    replace(host,
      settingsSection(t("settings_language"), "language",
        settingsChoice(t("settings_language"), LANGUAGES.map((l) => [l.tag, l.tag ? l.nativeName : t("settings_language_system")]), s.language,
          (v) => settings.set({ language: v }))),
      settingsSection(t("settings_section_appearance"), "palette",
        settingsChoice(t("settings_theme"), [["system", t("settings_theme_system")], ["light", t("settings_theme_light")], ["dark", t("settings_theme_dark")]],
          s.app_theme, (v) => settings.set({ app_theme: v }))),
      settingsSection(t("settings_section_station"), "person",
        settingsText({ title: t("settings_callsign"), value: s.callsign === "NOCALL" ? "" : s.callsign, emptySummary: t("settings_callsign_empty"),
          placeholder: t("settings_callsign_placeholder"), uppercase: true,
          // Puste pole jest dozwolone: bez znaku aplikacja tylko odbiera
          validate: (v) => (!v.trim() || Callsigns.isValidAmateur(v) ? null : t("settings_callsign_invalid")),
          onsave: (v) => settings.set({ callsign: v.trim().toUpperCase() || "NOCALL" }) }),
        divider(),
        settingsText({ title: t("settings_locator"), value: s.user_locator, emptySummary: t("settings_locator_empty"), placeholder: t("settings_locator_placeholder"),
          uppercase: true, validate: (v) => (!v || Maidenhead.isValid(v) ? null : t("settings_locator_invalid")), onsave: (v) => settings.set({ user_locator: v }) })),
      settingsSection(t("settings_section_dx"), "public",
        settingsChoice(t("settings_dx_refresh"), [[0, t("settings_dx_refresh_manual")], [1, t("settings_dx_refresh_1")], [5, t("settings_dx_refresh_5")]],
          s.refresh_interval, (v) => settings.set({ refresh_interval: v })),
        divider(),
        settingsChoice(t("settings_tropocast_area"), [["europe", "settings_area_europe"], ["poland", "settings_area_poland"], ["united-kingdom", "settings_area_uk"],
          ["germany", "settings_area_germany"], ["france", "settings_area_france"], ["spain", "settings_area_spain"], ["italy", "settings_area_italy"],
          ["czechia", "settings_area_czechia"], ["croatia", "settings_area_croatia"]].map(([v, k]) => [v, t(k)]), s.tropocast_area,
          (v) => settings.set({ tropocast_area: v }))),
      settingsSection(t("settings_section_repeaters"), "cellTower",
        settingsChoice(t("settings_repeater_source"), [
          ["przemienniki_net", t("settings_source_poland", "przemienniki.net")], ["przemienniki_eu", t("settings_source_poland", "przemienniki.eu")],
          ["international", t("settings_source_world", "HearHam + repeatermap.de")], ["hearham", t("settings_source_world", "HearHam")],
          ["repeatermap", t("settings_source_europe", "repeatermap.de")],
        ], s.repeater_data_source, (v) => settings.set({ repeater_data_source: v })),
        h("div", { class: "settings-note" }, t("settings_repeater_note")),
        divider(),
        settingsSlider({ title: t("settings_search_radius"), value: s.repeater_radius_km, min: 10, max: 200, step: 10, format: km,
          onsave: (v) => settings.set({ repeater_radius_km: v }) })),
      settingsSection("APRS-IS", "radar",
        settingsText({ title: "SSID", value: s.aprs_ssid, placeholder: t("settings_aprs_ssid_placeholder"), inputmode: "numeric",
          validate: (v) => (!v || APRS_SSID.test(v) ? null : t("settings_aprs_ssid_invalid")),
          onsave: (v) => settings.set({ aprs_ssid: !v || v.startsWith("-") ? v : `-${v}` }) }),
        divider(),
        settingsItem(t("settings_aprs_icon"), symbolNameKey(s.aprs_icon) ? t(String(symbolNameKey(s.aprs_icon))) : t("aprs_icon_desc", s.aprs_icon),
          () => aprsSymbolDialog(s.aprs_icon, (code) => settings.set({ aprs_icon: code })), isValidSymbolCode(s.aprs_icon) ? symbolTile(s.aprs_icon) : null),
        divider(),
        settingsText({ title: t("settings_aprs_comment"), value: s.aprs_comment, emptySummary: t("settings_none"), onsave: (v) => settings.set({ aprs_comment: v }) }),
        divider(),
        settingsSlider({ title: t("settings_aprs_radius"), value: s.aprs_radius_km, min: 10, max: 200, step: 10, format: km, onsave: (v) => settings.set({ aprs_radius_km: v }) })),
      settingsSection(t("settings_section_programs"), "hiking",
        [["POTA", "Parks on the Air"], ["SOTA", "Summits on the Air"], ["WWFF", t("settings_wwff_desc")]].map(([p, desc], i) => [
          i > 0 ? divider() : null,
          settingsSwitch(p, desc, s.active_programs.includes(p), (on) => settings.set({
            active_programs: on ? [...new Set([...s.active_programs, p])] : s.active_programs.filter((x) => x !== p) })),
        ])),
      settingsSection(t("settings_section_accounts"), "key",
        h("div", { class: "settings-note" }, t("web_accounts_note")),
        ...accountRows(render)),
      settingsSection(t("web_section_web"), "info",
        settingsItem(t("web_version"), APP_VERSION),
        divider(),
        serverRow,
        divider(),
        settingsItem("GitHub", "SP3WRO/Ham_Radio_Toolkit", () => window.open("https://github.com/SP3WRO/Ham_Radio_Toolkit", "_blank", "noopener"))));
    renderServer();
  };

  const renderServer = () => {
    const status = serverOk == null ? "…" : serverOk ? t("web_server_ok") : t("web_server_none");
    const source = ctyInfo();
    replace(serverRow, settingsItem(t("web_server"), `${status}\n${t("web_cty_status", source === "bundled" ? t("web_cty_bundled") : source)}`));
    serverRow.querySelector(".settings-item-summary")?.classList.add("pre");
  };

  serverStatus().then((ok) => { serverOk = ok; renderServer(); });
  cty().then(renderServer).catch(() => {});
  render();
  const unsubscribe = settings.subscribe(render);
  const { el } = layout(ctx, { title: t("common_settings"), settings: false, body: host });
  return { el, destroy: unsubscribe };
}
