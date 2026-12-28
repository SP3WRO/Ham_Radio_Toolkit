// @ts-check
// Numery obiektów POTA i WWFF oraz aktywacje z dziennika – port utils/ParkRefs.kt

/** @typedef {import("./logbook.js").QsoEntry} QsoEntry */
/** @typedef {"POTA" | "WWFF"} ParkProgram */
/**
 * Łączności z jednego obiektu w jednej dobie UTC. validQso – bez powtórek (znak + pasmo + emisja);
 * progress – ile liczy się do zaliczenia: POTA z tej doby, WWFF ze wszystkich aktywacji do tego dnia.
 * @typedef {{ref: string, program: ParkProgram, date: string, qsos: QsoEntry[], validQso: number, progress: number,
 *   parkToPark: number, required: number, completed: boolean}} ParkActivation
 */

/** Ile QSO trzeba: POTA 10 w jednej dobie UTC, WWFF 44, które można zebrać w kilku aktywacjach. */
export const REQUIRED_QSO = { POTA: 10, WWFF: 44 };

const WWFF_REF = /^[A-Z0-9]{1,4}FF-\d{4}$/;
const POTA_REF = /^[A-Z0-9]{1,4}-\d{4,5}$/;

export const ParkRefs = {
  // Wzorzec POTA (XX-1234) pasuje też do WWFF (XXFF-1234), więc WWFF sprawdzamy najpierw
  /** @param {string} ref @returns {ParkProgram | null} */
  program: (ref) => (WWFF_REF.test(ref) ? "WWFF" : POTA_REF.test(ref) ? "POTA" : null),
  /** Obiekty z tekstu – kilka naraz po przecinku albo spacji. @param {string} text @returns {string[]} */
  split: (text) => [...new Set(String(text ?? "").toUpperCase().split(/[,;\s]+/).filter(Boolean))],
  /** @param {string} text */
  isValidList(text) { const refs = this.split(text); return refs.length > 0 && refs.every((r) => this.program(r) != null); },
  /** @param {string} text */
  normalize(text) { return this.split(text).join(","); },
};

const slot = (/** @type {QsoEntry} */ q) => `${q.callsign.toUpperCase()}|${q.band.toLowerCase()}|${q.mode.toUpperCase()}`;
const countSlots = (/** @type {QsoEntry[]} */ list) => new Set(list.map(slot)).size;

/** @param {Omit<ParkActivation, "required" | "completed">} a @returns {ParkActivation} */
const finish = (a) => ({ ...a, required: REQUIRED_QSO[a.program], completed: a.progress >= REQUIRED_QSO[a.program] });

export const Activations = {
  /** Aktywacje z dziennika, najnowsze najpierw. @param {QsoEntry[]} logs @returns {ParkActivation[]} */
  fromLog(logs) {
    /** @type {Map<string, Map<string, QsoEntry[]>>} */
    const byRef = new Map();
    for (const q of logs) {
      if (!q.myRef) continue;
      const date = q.datetimeUtc.slice(0, 10);
      for (const ref of ParkRefs.split(q.myRef)) {
        const days = byRef.get(ref) ?? new Map();
        byRef.set(ref, days);
        days.set(date, [...(days.get(date) ?? []), q]);
      }
    }
    /** @type {ParkActivation[]} */
    const out = [];
    for (const [ref, days] of byRef) {
      const program = ParkRefs.program(ref);
      if (!program) continue;
      let total = 0;
      for (const date of [...days.keys()].sort()) {
        const day = /** @type {QsoEntry[]} */ (days.get(date));
        const validQso = countSlots(day);
        total += validQso;
        out.push(finish({ ref, program, date, qsos: [...day].sort((a, b) => (a.datetimeUtc < b.datetimeUtc ? -1 : 1)), validQso,
          progress: program === "WWFF" ? total : validQso, parkToPark: countSlots(day.filter((q) => q.huntedRef.trim())) }));
      }
    }
    return out.sort((a, b) => (a.date !== b.date ? (a.date < b.date ? 1 : -1) : a.ref < b.ref ? -1 : 1));
  },

  /** Stan trwającej aktywacji: dzisiejszy wpis albo zero łączności. @param {QsoEntry[]} logs @param {string} refs @param {string} todayUtc */
  current(logs, refs, todayUtc) {
    const all = this.fromLog(logs);
    return ParkRefs.split(refs).flatMap((ref) => {
      const program = ParkRefs.program(ref);
      if (!program) return [];
      return [all.find((a) => a.ref === ref && a.date === todayUtc) ?? finish({ ref, program, date: todayUtc, qsos: [], validQso: 0,
        progress: program === "WWFF" ? all.find((a) => a.ref === ref)?.progress ?? 0 : 0, parkToPark: 0 })];
    });
  },

  /**
   * Powtórka w aktywacji: to samo pasmo i emisja, ten sam obiekt i ta sama doba UTC.
   * @param {QsoEntry[]} previous @param {string} myRef @param {string} date @param {string} band @param {string} mode
   */
  isDupe(previous, myRef, date, band, mode) {
    const refs = ParkRefs.split(myRef);
    return previous.some((q) => q.datetimeUtc.startsWith(date) && q.band.toLowerCase() === band.toLowerCase() &&
      q.mode.toLowerCase() === mode.toLowerCase() && ParkRefs.split(q.myRef).some((r) => refs.includes(r)));
  },

  /** Nazwa pliku jak w zaleceniach POTA: ZNAK@OBIEKT-RRRRMMDD.adi. @param {string} call @param {ParkActivation} a */
  fileName: (call, a) => `${(call.trim() || "LOG").replace(/\//g, "_")}@${a.ref}-${a.date.replace(/-/g, "")}.adi`,
};
