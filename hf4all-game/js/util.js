/* Shared helpers and the global HF namespace. Loaded first. */
(function (HF) {
  'use strict';

  HF.version = '0.1.0';

  /** Thrown by rule checks; the UI shows `message` as a toast. */
  class RuleError extends Error {
    constructor(message) { super(message); this.name = 'RuleError'; }
  }
  HF.RuleError = RuleError;
  HF.fail = function (message) { throw new RuleError(message); };
  HF.check = function (cond, message) { if (!cond) throw new RuleError(message); };

  HF.clone = function (v) { return JSON.parse(JSON.stringify(v)); };

  /** Seeded RNG (mulberry32). The state lives in the game so dice are replayable. */
  HF.rng = {
    next(G) {
      let t = (G.rng = (G.rng + 0x6D2B79F5) >>> 0);
      t = Math.imul(t ^ (t >>> 15), t | 1);
      t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    },
    int(G, n) { return Math.floor(HF.rng.next(G) * n); },
    shuffle(G, arr) {
      for (let i = arr.length - 1; i > 0; i--) {
        const j = HF.rng.int(G, i + 1);
        [arr[i], arr[j]] = [arr[j], arr[i]];
      }
      return arr;
    },
    /**
     * Roll 1d6. Every roll is logged and queued in G.rolls for the dice
     * overlay, and locks undo (dice are final).
     */
    d6(G, label, playerIdx) {
      const v = 1 + HF.rng.int(G, 6);
      G.rollSeq = (G.rollSeq || 0) + 1;
      G.rolls.push({ label, value: v, player: playerIdx == null ? null : playerIdx, seq: G.rollSeq });
      G.diceLocked = true;
      HF.log(G, (label || 'Roll') + ': rolled ' + v, { kind: 'dice', player: playerIdx });
      return v;
    }
  };

  /** Append to the game log. */
  HF.log = function (G, text, opts) {
    opts = opts || {};
    G.log.push({ year: G.year, player: opts.player == null ? G.current : opts.player, text, kind: opts.kind || 'info' });
    if (G.log.length > 800) G.log.splice(0, G.log.length - 800);
  };

  /** Format a fuel number: 0.5 -> "½", 0.1 -> "1/10", 1.5 -> "1½". */
  HF.fmtNum = function (x) {
    if (x == null) return '';
    const whole = Math.floor(x + 1e-9);
    const frac = x - whole;
    const table = [[0.5, '½'], [0.25, '¼'], [0.75, '¾'], [1 / 3, '⅓'], [2 / 3, '⅔'], [0.1, '⅒']];
    if (frac < 1e-6) return String(whole);
    for (const [v, s] of table) {
      if (Math.abs(frac - v) < 1e-6) return (whole ? whole : '') + s;
    }
    return x.toFixed(2).replace(/0+$/, '');
  };

  HF.escape = function (s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  };

  HF.sum = function (arr, f) { let s = 0; for (const x of arr) s += f ? f(x) : x; return s; };

  HF.zoneIndex = function (zoneId) { return HF_RULES.zones.findIndex(z => z.id === zoneId); };
  HF.zone = function (zoneId) { return HF_RULES.zones.find(z => z.id === zoneId); };

  HF.seasonAt = function (pos) { return HF_RULES.cycle.spaces[pos].season; };

  HF.cap = function (s) { return s ? s.charAt(0).toUpperCase() + s.slice(1) : s; };

  HF.plural = function (n, one, many) { return n + ' ' + (n === 1 ? one : (many || one + 's')); };
  /**
   * Rulebook references are for the rules lawyers, not for the player: HF.noRefs(text) removes them from a text the server or the client
   * shows. A reference is a code - a section letter A-N, digits (and ".digit") and optional lowercase letters ("H5c", "I2a", "N6", "I6.1"),
   * or a Module number, a letter A-C, digits and optional letters ("1A5", "1B3a", "1C1a"); "1B6-1B8" is one range - in a reference position:
   *  - a whole parenthesis (or bracket) holding nothing but codes ("(H5c)", "(see 1B9)", "(I2a, 1A4)", "(E6 / 1B7)") disappears with the space before it;
   *  - inside a longer parenthesis the code goes with its separator ("(2 x Wet Mass, H6c)" -> "(2 x Wet Mass)", "(1B6: a Freighter)" -> "(a Freighter)");
   *  - ", see H5c" / "per H5c" outside parentheses goes too;
   *  - a Module code (1B7a) is nothing else, so it goes anywhere, with the space before it ("the 1B7a decision" -> "the decision").
   * Words, ids (CT044, M1W156, C3PO), Space names (Earth-Luna L1), "Y9", "11H" and "Wet 32" are never touched. HF.noRefs.deep(obj, skip)
   * cleans every string of a JSON reply in place (keys listed in `skip` are left alone).
   */
  (function () {
    const ONE = '(?:[A-N]\\d+(?:\\.\\d+)?(?!\\d)(?<!L[1-5])[a-z]{0,2}|\\d[A-C]\\d+[a-z]{0,2}|L\\s[a-z](?![a-z]))';
    const CODE = '(?<![\\w.-])' + ONE + '(?:\\s*[-\u2013]\\s*' + ONE + ')?(?!\\w)';
    const LEAD = '(?:(?:see|per|i\\.e\\.|cf\\.)\\s+)?';
    const SEP = '\\s*(?:,|;|/|&|\\band\\b|\\bor\\b)\\s*';
    const ONLY = new RegExp('\\s*[(\\[]\\s*' + LEAD + CODE + '(?:' + SEP + LEAD + CODE + ')*\\s*[)\\]]', 'g');
    const TRAIL = new RegExp('\\s*(?:[,;:]|\\s-)\\s*' + LEAD + CODE + '(?:' + SEP + CODE + ')*(?=\\s*[),;\\]])', 'g');
    const HEAD = new RegExp('[(\\[]\\s*' + LEAD + CODE + '(?:' + SEP + CODE + ')*\\s*[,;:]\\s*', 'g');
    const SEE = new RegExp('(?:\\s*[,;])?\\s+(?:see|per)\\s+' + CODE + '(?:' + SEP + CODE + ')*', 'g');
    // A tooltip or label that starts with a code ("G1c: refuel ...", ">N1 · without restriction").
    const PREFIX = new RegExp('(^|[>"\u2018\u2019])(\\s*)' + CODE + '\\s*(?::|\u00b7)\\s*([a-z]?)', 'g');
    const BARE = /\s*(?<![\w.-])\d[A-C]\d+[a-z]{0,2}(?:\s*[-\u2013]\s*\d[A-C]\d+[a-z]{0,2})?(?!\w)/g;
    HF.noRefs = function (s) {
      if (typeof s !== 'string' || s.length < 3) return s;
      let t = s;
      for (let i = 0; i < 3; i++) {
        const before = t;
        t = t.replace(ONLY, '').replace(HEAD, '(').replace(TRAIL, '').replace(SEE, '').replace(PREFIX, (m, a, b, c) => a + b + c.toUpperCase()).replace(BARE, '');
        if (t === before) break;
      }
      if (t === s) return s;
      return t.replace(/\(\s*\)/g, '').replace(/[ \t]{2,}/g, ' ').replace(/\s+([.,;:!?])/g, '$1').trim();
    };
    HF.noRefs.deep = function (o, skip) {
      if (o == null || typeof o !== 'object') return o;
      for (const k of Object.keys(o)) {
        if (skip && skip.includes(k)) continue;
        const v = o[k];
        if (typeof v === 'string') o[k] = HF.noRefs(v);
        else if (v && typeof v === 'object') HF.noRefs.deep(v, skip);
      }
      return o;
    };
  })();  // The rules tables (data/rules.js: Operation texts, privileges) are shown to the player too.
  if (typeof HF_RULES !== 'undefined') HF.noRefs.deep(HF_RULES);
})(window.HF = window.HF || {});
