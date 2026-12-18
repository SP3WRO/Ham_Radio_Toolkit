// @ts-check
// Roje meteorów (MeteorShowersScreen.kt): kalendarz IMO dla meteor scatter. Zamiast powiadomień z Androida (przeglądarka
// nie działa w tle) – „Do kalendarza”: plik .ics z aktywnością i maksimum oraz przypomnieniami.
import { h, replace, chip, icon } from "../ui.js";
import { t, plural, uiLocale } from "../i18n.js";
import { upcomingShowers, isActive, isMajor, showerIcs } from "../core/meteors.js";
import { layout } from "./common.js";

/** @typedef {import("../core/meteors.js").ShowerOccurrence} ShowerOccurrence */

const HOUR_MS = 3_600_000;
const DAY_MS = 24 * HOUR_MS;
let filter = "all";

/** "5 godz." poniżej doby, wyżej pełne dni. @param {number} ms */
function durationShort(ms) {
  if (ms < DAY_MS) return t("dur_hours", Math.max(1, Math.ceil(ms / HOUR_MS)));
  const days = Math.round(ms / DAY_MS);
  return plural("dur_days", days, days);
}
/** @param {number} delta */
const relative = (delta) => (delta >= 0 ? t("met_in", durationShort(delta)) : t("met_ago", durationShort(-delta)));

/** @param {import("../app.js").ScreenContext} ctx */
export function meteorsScreen(ctx) {
  const host = h("div", { class: "scroll" });
  const highlight = (ctx.params?.[0] ?? "").toUpperCase();
  const date = new Intl.DateTimeFormat(uiLocale(), { day: "2-digit", month: "2-digit", timeZone: "UTC" });
  const dateTime = new Intl.DateTimeFormat(uiLocale(), { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false, timeZone: "UTC" });

  function render() {
    const now = Date.now();
    const all = upcomingShowers(now);
    const visible = filter === "active" ? all.filter((o) => isActive(o, now)) : all;
    const active = visible.filter((o) => isActive(o, now)).sort((a, b) => a.peakMs - b.peakMs);
    const upcoming = visible.filter((o) => o.startMs > now);
    replace(host,
      h("div", { class: "col gap-s" },
        h("div", { class: "body-s muted" }, t("web_met_intro")),
        h("div", { class: "chips" }, [["all", "common_all"], ["active", "met_filter_active"]]
          .map(([f, key]) => chip(t(key), filter === f, () => { filter = f; render(); })))),
      active.length ? [h("div", { class: "section-title" }, t("met_active_header", active.length)), active.map((o) => card(o, now))] : null,
      upcoming.length ? [h("div", { class: "section-title" }, t("met_upcoming_header", upcoming.length)), upcoming.map((o) => card(o, now))] : null,
      !visible.length ? h("div", { class: "body-m muted" }, t("met_none")) : null,
      h("div", { class: "body-s muted", style: { paddingTop: "8px" } }, t("met_footer")));
  }

  /** @param {ShowerOccurrence} o @param {number} now */
  function status(o, now) {
    if (Math.abs(o.peakMs - now) < 12 * HOUR_MS) return t("met_status_peak_now");
    if (now < o.startMs) return t("met_status_starts", durationShort(o.startMs - now));
    if (now < o.peakMs) return t("met_status_active_peak", durationShort(o.peakMs - now));
    return t("met_status_after_peak", durationShort(o.endMs - now));
  }

  /** @param {string} label @param {string} value @param {number} ms @param {number} now @param {boolean} [main] */
  const stage = (label, value, ms, now, main = false) => h("div", { class: `met-stage ${main ? "main" : ""}` },
    h("div", { class: "label-s muted" }, label),
    h("div", { class: `body-s ${main ? "bold" : "semibold"}` }, value),
    h("div", { class: "label-s primary" }, relative(ms - now)));

  /** @param {string} text @param {string} color */
  const tag = (text, color) => h("span", { class: "badge s", style: { background: color } }, text);

  /** @param {ShowerOccurrence} o @param {number} now */
  function card(o, now) {
    const sh = o.shower;
    const activeNow = isActive(o, now);
    const nearPeak = Math.abs(o.peakMs - now) < 12 * HOUR_MS;
    const span = o.endMs - o.startMs;
    const el = h("div", { class: `card pad col gap-s ${activeNow ? "running" : ""} ${sh.id === highlight ? "highlight" : ""}`, id: `met-${sh.id}` },
      h("div", { class: "row" },
        h("div", { class: "col grow", style: { gap: "4px" } },
          h("span", { class: "title-m bold" }, t(sh.nameKey)),
          h("div", { class: "row wrap", style: { gap: "6px" } },
            tag(t("met_zhr", sh.zhr != null ? String(sh.zhr) : t("met_zhr_variable")), isMajor(sh) ? "#2E7D32" : "#607D8B"),
            tag(t("met_velocity", sh.velocity), "#455A64"),
            sh.daytime ? tag(t("met_daytime"), "#EF6C00") : null))),
      h("div", { class: `body-l semibold ${nearPeak ? "error-text" : activeNow ? "" : "primary"}` }, status(o, now)),
      h("div", { class: "met-stages" },
        stage(t("met_start"), date.format(o.startMs), o.startMs, now),
        stage(t("met_peak"), `${dateTime.format(o.peakMs)} UTC`, o.peakMs, now, true),
        stage(t("met_end"), date.format(o.endMs - 1), o.endMs, now)),
      activeNow ? h("div", { class: "met-bar" },
        h("div", { class: "met-bar-fill", style: { width: `${Math.min(100, Math.max(0, (now - o.startMs) / span * 100))}%` } }),
        h("div", { class: "met-bar-peak", style: { left: `${Math.min(100, Math.max(0, (o.peakMs - o.startMs) / span * 100))}%` } })) : null,
      h("div", { class: "body-s muted" }, [t("met_radiant", sh.ra, `${sh.dec >= 0 ? "+" : ""}${sh.dec}`), sh.parent ? t("met_parent", sh.parent) : null]
        .filter(Boolean).join(" • ")),
      sh.daytime ? h("div", { class: "body-s muted" }, t("met_daytime_hint")) : null,
      h("button", { type: "button", class: "btn btn-text", style: { alignSelf: "flex-start", marginLeft: "-12px" }, onclick: () => addToCalendar(o) },
        icon("eventAvailable"), t("common_add_to_calendar")));
    return el;
  }

  /** @param {ShowerOccurrence} o */
  function addToCalendar(o) {
    const name = t(o.shower.nameKey);
    const zhr = o.shower.zhr != null ? String(o.shower.zhr) : t("met_zhr_variable");
    const description = [t("ntf_meteor_start_text", date.format(o.startMs), `${dateTime.format(o.peakMs)}`, date.format(o.endMs - 1)),
      t("ntf_meteor_peak_text", dateTime.format(o.peakMs), zhr), "IMO – International Meteor Organization"].join("\n");
    const ics = showerIcs(o, { name, activity: t("web_met_ics_activity", name), peak: t("web_met_ics_peak", name), description });
    const url = URL.createObjectURL(new Blob([ics], { type: "text/calendar" }));
    const ios = /iP(hone|ad|od)/.test(navigator.userAgent) || (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
    const a = h("a", { href: url, download: ios ? null : `meteor_${o.shower.id}.ics` });
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 30000);
  }

  render();
  if (highlight) requestAnimationFrame(() => document.getElementById(`met-${highlight}`)?.scrollIntoView({ block: "center" }));
  const timer = setInterval(render, 60_000);
  const { el } = layout(ctx, { title: t("tool_meteors"), body: host });
  return { el, destroy: () => clearInterval(timer) };
}
