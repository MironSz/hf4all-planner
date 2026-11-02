/* Rendering of patent and Crew cards (full and mini). */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const esc = HF.escape;
  const GRADE_COLOR = { water: '#2f86e0', dirt: '#8c8c8c', isotope: '#d6a520' };
  const GEN = { electric: ['⚡E', 'Electric generator'], pulsed: ['⚡P', 'Pulsed generator'] };
  const RCT = { stationary: ['☢S', 'Stationary reactor'], burst: ['☢B', 'Burst-plasma reactor'], exotic: ['☢X', 'Exotic reactor'] };

  const SIDE_NAME = { w: 'White-Side', b: 'Black-Side', p: 'Purple-Side', f: 'Blue-Side', r: 'Gold-Side' };

  UI.thrustSvg = function (t, size) {
    if (!t) return '';
    size = size || 64;
    const col = GRADE_COLOR[t.g] || '#888';
    const h = size * 0.86;
    return '<svg class="thrust-tri" width="' + size + '" height="' + (h + 6) + '" viewBox="0 0 100 92" data-tip="' +
      esc('Thrust triangle: base thrust ' + t.t + ', fuel consumption ' + HF.fmtNum(t.f) + ' steps/burn, ' + HF.cards.gradeName(t.g) + ' grade' +
        (t.ab ? (t.abGain ? '. Afterburn: +' + t.abGain + ' thrust for ' + t.ab + ' fuel step' + (t.ab > 1 ? 's' : '') : '. Afterburn: +1 thrust for ' + t.ab + ' fuel steps') : '') + (t.push ? '. Pushable (+1 with a Powersat)' : '') +
        (t.pivots ? '. ' + t.pivots + ' Bonus Pivot' : '')) + '">' +
      '<polygon points="50,4 97,88 3,88" fill="' + col + '" stroke="#111" stroke-width="3"/>' +
      '<text x="30" y="76" class="tt-num">' + t.t + '</text>' +
      '<text x="70" y="76" class="tt-num">' + HF.fmtNum(t.f) + '</text>' +
      (t.ab ? '<circle cx="50" cy="22" r="' + (t.abGain ? 13 : 11) + '" fill="#ff7a1a" stroke="#111" stroke-width="2"/><text x="50" y="27" class="tt-ab' + (t.abGain ? ' gain' : '') + '">' + (t.abGain ? '+' + t.abGain : t.ab) + '</text>' : '') +
      (t.push ? '<text x="50" y="58" class="tt-push">⇉</text>' : '<circle cx="50" cy="56" r="3" fill="#111"/>') +
      (t.pivots ? '<text x="88" y="24" class="tt-piv">✦</text>' : '') +
      '</svg>';
  };

  UI.reqBadges = function (req) {
    if (!req) return '';
    const out = [];
    if (req.gen && req.gen.length) out.push('<span class="badge gen" data-tip="Needs ' + req.gen.map(g => GEN[g][1]).join(' or ') + '">' + req.gen.map(g => GEN[g][0]).join('/') + '</span>');
    if (req.reactor && req.reactor.length) {
      // Module 1: some cards need several reactor supports (req.reactors), each of any listed subtype (1C3a).
      const n = req.reactors || 1;
      out.push('<span class="badge rct" data-tip="Needs ' + (n > 1 ? n + ' reactors, each ' : '') + req.reactor.map(g => RCT[g][1]).join(' or ') + '">' +
        (n > 1 ? n + '× ' : '') + req.reactor.map(g => RCT[g][0]).join('/') + '</span>');
    }
    if (req.therms) out.push('<span class="badge therm" data-tip="Needs ' + req.therms + ' Therm' + (req.therms > 1 ? 's' : '') + ' of cooling">❄' + req.therms + '</span>');
    return out.join('');
  };

  /** Module 1 Freighter: Load-limit (1B3a), Bonus Pivots and "Factory loading only". */
  UI.freighterBadges = function (f) {
    if (!f) return '';
    return '<span class="badge load" data-tip="Load-limit: the Mass of cards, FTs and cubes this Freighter can carry besides itself">Load-limit ' + f.load + '</span>' +
      (f.pivots ? '<span class="badge piv" data-tip="Bonus Pivots">✦ ' + f.pivots + ' Bonus Pivot' + (f.pivots > 1 ? 's' : '') + '</span>' : '') +
      (f.factoryOnly ? '<span class="badge fonly" data-tip="Factory loading only: Cargo can be loaded only at a Factory">Factory loading only</span>' : '');
  };

  /** Black-Side of a Module 1 card: the colony it promotes at. */
  UI.domeLine = function (d) {
    if (!d) return '';
    const what = d.k === 'spectral' ? d.spec + ' colony' : d.k + ' colony';
    return '<div class="card-dome" data-tip="Promotion: this card can be promoted to its Purple-Side with a colony of this kind">⌂ Promotes at: ' + esc(what) + '</div>';
  };

  /** Module 2 Colonists and Bernals: the Human (triangle) / Robot (cogwheel) icon, the profession and the muted Module 0 Ideology chip. */
  UI.colonistBadges = function (s) {
    const out = [];
    if (s.spaceborn) out.push('<span class="badge human" data-tip="Spaceborn: Human, cancer-immune, born in space; it cannot be a parent">▲ Spaceborn</span>');
    if (s.profession) out.push('<span class="badge prof" data-tip="' + esc(HF.cap(s.profession)) + ' Colonist">' + esc(HF.cap(s.profession)) + '</span>');
    if (s.robot) out.push('<span class="badge robot" data-tip="Robot Colonist: it can enter a Hand, be sold on the Free Market and ET produced">⚙ Robot</span>');
    else if (s.human && s.deck === 'colonist') out.push('<span class="badge human" data-tip="Human Colonist: never in a Hand">▲ Human</span>');
    else if (s.human && s.deck === 'bernal') out.push('<span class="badge human" data-tip="Humans on board">▲ Human</span>');
    if (s.ideology) {
      const r = (window.HF_RULES && HF_RULES.ideologies || []).find(i => s.ideology === i.cube + ' cube');
      if (r && HF.app && HF.app.G && HF.state.hasModule(HF.app.G, 'm0')) {
        out.push('<span class="badge ideo on" data-tip="' + esc('Module 0 Ideology: ' + r.name + '. Exomigrating this Colonist, or building a Colony with it, lets its player place a delegate into ' + r.name + ' (Representation).') + '">◼ ' + esc(r.name) + '</span>');
      } else out.push('<span class="badge ideo" data-tip="Module 0 Ideology (' + esc(s.ideology) + '): not used in this game">◼ Module 0</span>');
    }
    return out.join('');
  };

  /** An ability text; a Bernal's "HOME:" label (it works while the Bernal is the player's Home Bernal) is highlighted. */
  UI.abilityText = function (t) {
    return esc(t).replace(/^HOME:/, '<b class="home" data-tip="Home Bernal ability: works while this Bernal is your Home Bernal">HOME:</b>');
  };

  UI.provBadge = function (s) {
    const out = [];
    for (const g of (s.prov && s.prov.gen) || []) out.push('<span class="badge prov gen" data-tip="Provides: ' + GEN[g][1] + '">' + GEN[g][0] + '</span>');
    for (const r of (s.prov && s.prov.reactor) || []) out.push('<span class="badge prov rct" data-tip="Provides: ' + RCT[r][1] + '">' + RCT[r][0] + '</span>');
    if (s.deck === 'radiator') out.push('<span class="badge prov therm" data-tip="Provides cooling Therms">❄' + (s.therms || 0) + '</span>');
    return out.join('');
  };

  UI.modBadge = function (m) {
    if (!m) return '';
    const parts = [];
    if (m.thrust) parts.push((m.thrust > 0 ? '+' : '') + m.thrust + ' thrust');
    if (m.fuelMul && m.fuelMul !== 1) parts.push('×' + HF.fmtNum(m.fuelMul) + ' fuel');
    if (m.solar) parts.push('☀ solar thrust');
    if (!parts.length) return '';
    return '<span class="badge wrench" data-tip="Movement-modifying support: applies when in the activated thruster\'s support chain">🔧 ' + parts.join(', ') + '</span>';
  };

  UI.isruBadge = function (isru) {
    if (!isru) return '';
    const kinds = HF.cards.platforms(isru);
    const ic = kinds.map(k => ({ raygun: '☄', buggy: '⛟', missile: '➶' }[k] || '')).join('');
    return '<span class="badge isru" data-tip="ISRU ' + isru.r + ' (' + kinds.join(' + ') + ' platform' + (kinds.length > 1 ? 's' : '') +
      '): can prospect & refuel on Sites with Hydration ≥ ' + isru.r + '">' + ic + ' ISRU ' + isru.r + '</span>';
  };

  /**
   * Original card art (assets/cards, extracted by tools/extract_cards.py) for a
   * stats object, or null when art is switched off / not applicable. A missing
   * file silently falls back to the drawn card (see cardFull).
   */
  UI.artSrc = function (s) {
    if (HF.app && HF.app.settings && HF.app.settings.cardArt === false) return null;
    if (s.deck === 'crew') return s.crewId ? HF.cards.crewImage(s.crewId, s.face) : null;
    return s.cardId && s.cardId !== 'crew' ? HF.cards.image(s.cardId, s.sideKey) : null;
  };

  /**
   * Stats of the other side of a card: a patent's Black-Side for its White-Side
   * and back (same radiator orientation; a Module 1 card's Purple-Side for its
   * Black-Side and back), a Crew card's other faction. Null for anything without
   * a reverse. Shown while Alt is held (body.flip).
   */
  UI.otherSide = function (s) {
    if (!s) return null;
    if (s.deck === 'crew') return s.crewId != null && s.face != null ? HF.cards.stats({ crew: s.crewId, face: 1 - s.face }) : null;
    if (!s.cardId || s.cardId === 'crew') return null;
    return HF.cards.stats({ id: s.cardId, side: HF.cards.otherKey(s.cardId, s.sideKey), orient: s.orient });
  };

  /** Tooltip HTML showing a card's art (used on mini cards); holding Alt shows the other side. */
  UI.artTip = function (s) {
    const src = UI.artSrc(s);
    if (!src) return '';
    const o = UI.otherSide(s);
    const osrc = o && UI.artSrc(o);
    const img = (x, path, cls) => '<img class="tip-card' + (x.orient === 'heavy' ? ' rot' : '') + (cls || '') + '" src="' + path + '" onerror="this.remove()">';
    return '<div class="tip-cards' + (osrc ? ' has-alt' : '') + '">' + img(s, src, ' front-side') + (osrc ? img(o, osrc, ' alt-side') : '') + '</div>' +
      (osrc ? '<div class="tip-alt">hold <kbd>Alt</kbd> for the other side</div>' : '');
  };

  /**
   * Full card. s = stats object. opts: { status, statusOk, footer, cls, attrs, noArt }
   * With card art available the original card image is shown; the drawn card is
   * the fallback. Radiators in their heavy orientation are shown rotated (the
   * printed upright half is the light orientation).
   */
  UI.cardFull = function (s, opts) {
    opts = opts || {};
    const art = opts.noArt ? null : UI.artSrc(s);
    const o = opts.noAlt ? null : UI.otherSide(s);
    const oart = o && !opts.noArt ? UI.artSrc(o) : null;
    const extra = (opts.status ? '<div class="card-status ' + (opts.statusOk ? 'ok' : 'bad') + '">' + esc(opts.status) + '</div>' : '') + (opts.footer || '');
    return '<div class="cardwrap' + (s.orient === 'heavy' ? ' rot' : '') + (o ? ' has-alt' : '') + ' ' + (opts.cls || '') + '" ' + (opts.attrs || '') + '>' +
      (art ? '<img class="card-art" src="' + art + '" alt="' + esc(s.name) + '" draggable="false" onload="this.parentNode.classList.add(\'art-ok\')" onerror="this.remove()">' : '') +
      UI.drawnCard(s, '') +
      (oart ? '<img class="card-art alt-side" src="' + oart + '" alt="' + esc(o.name) + '" draggable="false" onload="this.parentNode.classList.add(\'alt-art-ok\')" onerror="this.remove()">' : '') +
      (o ? UI.drawnCard(o, ' alt-side') : '') +
      extra + '</div>';
  };

  /** The drawn card (when there is no art, or art is switched off). */
  UI.drawnCard = function (s, cls) {
    const info = HF.cards.DECK_INFO[s.deck];
    const isCrew = s.deck === 'crew';
    const side = isCrew ? 'crew' : (s.sideKey === 'b' || s.sideKey === 'p' || s.sideKey === 'f' || s.sideKey === 'r' ? s.sideKey : 'w');
    const light = s.light ? '<div class="orient" data-tip="Radiator orientations: heavy / light">heavy ' + (s.mass) + 'M ❄' + s.therms +
      ' · light ' + s.light.mass + 'M ❄' + s.light.therms + '</div>' : '';
    return '<div class="card side-' + side + (cls || '') + '" style="--deck:' + info.color + '">' +
      '<div class="card-band"><span>' + (s.kind || info.name.replace(/s$/, '')) + (isCrew ? '' : ' · ' + SIDE_NAME[side]) + '</span>' +
      (s.spec ? '<span class="spec" data-tip="Spectral type ' + s.spec + (s.spec === 'ANY' ? ' (any Factory)' : ' - ET produced at ' + s.spec + ' Factories') + '">' + s.spec + '</span>' : '') + '</div>' +
      '<div class="card-stats"><span class="mass" data-tip="Mass (boost cost, Dry Mass)">' + (s.mass ?? 0) + '</span>' +
      '<span class="rad" data-tip="Rad-hardness">' + (s.rad ?? '-') + '</span>' + UI.provBadge(s) +
      (s.solar ? '<span class="badge solar" data-tip="Solar-Powered: thrust modified by zone, not Operational in Neptune zone">☀</span>' : '') + '</div>' +
      '<div class="card-name">' + esc(s.name) + '</div>' +
      (isCrew ? '<div class="crew-sub">' + esc(s.engine || '') + ' · clout ' + esc(s.clout) + '</div>' : '') +
      '<div class="card-body">' +
      '<div class="card-left">' + UI.colonistBadges(s) + UI.reqBadges(s.req) + UI.isruBadge(s.isru) + UI.modBadge(s.mod) + UI.freighterBadges(s.freighter) + light + '</div>' +
      '<div class="card-right">' + UI.thrustSvg(s.thrust, 58) + (isCrew ? '<div class="humans" data-tip="Humans on board">▲</div>' : '') + '</div>' +
      '</div>' +
      UI.domeLine(s.dome) + (UI.contracts && s.dest ? UI.contracts.body(s) : '') +
      (s.flavor && s.deck === 'exodus' ? '<div class="card-text flavor">' + esc(s.flavor) + '</div>' : '') +
      (s.text ? '<div class="card-text">' + UI.abilityText(s.text) + '</div>' : '') +
      (s.future ? '<div class="card-future" data-tip="Futures (1D) are optional quests; this game does not play them">Future (not used): ' + esc(s.future) + '</div>' : '') +
      (isCrew && s.privilege ? '<div class="card-text priv"><b>' + esc(HF_RULES.privileges[s.privilege].name) + ':</b> ' + esc(HF_RULES.privileges[s.privilege].text) + '</div>' : '') +
      '</div>';
  };

  /** One-line card for stack listings. inst = card instance. */
  UI.cardMini = function (inst, opts) {
    opts = opts || {};
    const s = HF.cards.stats(inst);
    const info = HF.cards.DECK_INFO[s.deck];
    const t = s.thrust ? '<span class="mc-thrust" style="--g:' + (GRADE_COLOR[s.thrust.g] || '#888') + '">' + s.thrust.t + '·' + HF.fmtNum(s.thrust.f) + '</span>' : '';
    const tags = [];
    if (s.isru) tags.push('ISRU ' + s.isru.r);
    if (s.freighter) tags.push('load ' + s.freighter.load);
    if (s.thrust && s.thrust.abGain) tags.push('AB +' + s.thrust.abGain);
    for (const g of (s.prov && s.prov.gen) || []) tags.push(GEN[g][0]);
    for (const r of (s.prov && s.prov.reactor) || []) tags.push(RCT[r][0]);
    if (s.deck === 'radiator') tags.push('❄' + s.therms + (inst.orient === 'light' ? ' light' : ''));
    if (inst.glory) tags.push('★ ' + HF.zone(inst.glory).name + ' glory');
    const o = UI.otherSide(s);
    return '<div class="mcard side-' + (inst.crew ? 'crew' : s.sideKey) + (o ? ' has-alt' : '') + (opts.selected ? ' selected' : '') + (opts.cls ? ' ' + opts.cls : '') +
      '" style="--deck:' + info.color + '" ' + (opts.attrs || '') + '>' +
      (opts.checkbox ? '<input type="checkbox" class="mc-check" ' + (opts.selected ? 'checked' : '') + '>' : '') +
      // Never a name without the card: a small picture, shown large on hover (Alt: the other side).
      '<span class="mc-art" data-tip="' + esc((UI.artSrc(s) ? UI.artTip(s) : '') + '<b>' + esc(s.name) + '</b>') + '">' +
      (UI.artSrc(s) ? '<img class="front-side" src="' + UI.artSrc(s) + '" alt="" draggable="false" onerror="this.remove()">' : '') +
      (o && UI.artSrc(o) ? '<img class="alt-side" src="' + UI.artSrc(o) + '" alt="" draggable="false" onerror="this.remove()">' : '') + '</span>' +
      '<span class="mc-mass front-side" data-tip="Mass">' + (s.mass ?? 0) + '</span>' + (o ? '<span class="mc-mass alt-side" data-tip="Mass (other side)">' + (o.mass ?? 0) + '</span>' : '') +
      '<span class="mc-name front-side"' + (UI.artSrc(s) ? ' data-tip="' + esc(UI.artTip(s)) + '"' : '') + '>' + esc(s.name) + '</span>' +
      (o ? '<span class="mc-name alt-side">' + esc(o.name) + '</span>' : '') + t +
      '<span class="mc-tags">' + tags.join(' · ') + '</span>' +
      (opts.status != null ? '<span class="mc-status ' + (opts.statusOk ? 'ok' : 'bad') + '" data-tip="' + esc(opts.status) + '">' + (opts.statusOk ? '●' : '○') + '</span>' : '') +
      '</div>';
  };

  /** Modal with both sides of a patent card (White and Black; Black and Purple for a Module 1 card). */
  UI.showCard = function (id) {
    const w = HF.cards.front(id), b = HF.cards.back(id);
    const mod = HF.cards.def(id).module;
    const hint = HF.cards.isContract(id) ?
      '<p class="hint">A contract has a blue-side and a gold-side (the decks flip to gold once the first isostandard is established; an Exodus contract has a light purple card on each side). ' +
        'It is won in a contract auction after a Fundraise, boosted into a stack on the side it was won on, and fulfilled by taking it to its destination.</p>' :
    mod === 'm4' ?
      '<p class="hint">A Module 4 Colonist has a front side and a Purple-Side with its Future.</p>' :
    mod === 'm2' ?
      '<p class="hint">' + (HF.cards.deckOf(id) === 'bernal' ? 'A Bernal has a White-Side and a Purple-Side. It is researched like a patent and boosted to LEO; a player may own two Bernals.'
        : 'A Colonist has a ' + (HF.cards.def(id).w ? 'White-Side' : 'Black-Side (a Robot)') + ' and a Purple-Side. Colonists come from the Colonist queue, not from an auction; only Robots can be in a Hand.') + ' Futures are not played in this game.</p>' :
    mod ?
      '<p class="hint">A Module 1 card has a Black-Side and a Purple-Side (no White-Side). Freighter and GW/TW cards are researched like patents but enter the map only via ET production; ' +
        'a player may own one Freighter and one GW/TW card. Futures are not played in this game.</p>' :
      '<p class="hint">White-Side is built on Earth and boosted to LEO; Black-Side is ET-produced at a Factory of spectral type <b>' + b.spec + '</b>.</p>';
    UI.modal({ title: esc(w.name), body: '<div class="card-pair">' + UI.cardFull(w) + UI.cardFull(b) + '</div>' + hint });
  };

  /*
   * Never a card name without the card: a card name anywhere in the page's text (the log, the turn report, events, hints, toasts,
   * dialog texts) shows the card on hover, and a list (select) of cards shows the chosen card beside it. The names are unique per
   * card side; a Crew card is left out (its name is a faction: the player's name).
   */
  let refRe, refBy;
  const refIndex = () => {
    if (refRe !== undefined) return refRe;
    refBy = {};
    for (const id of HF.cards.allIds()) for (const k of ['w', 'b', 'p', 'f', 'r']) { const d = HF.cards.def(id)[k]; if (d && d.name) refBy[d.name] = { id, side: k }; }
    const names = Object.keys(refBy).sort((a, b) => b.length - a.length).map(n => n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    refRe = names.length ? new RegExp('(?<![\\w-])(?:' + names.join('|') + ')(?![\\w-])', 'g') : null;
    return refRe;
  };
  const refTip = r => { const s = HF.cards.stats(r); return (UI.artSrc(s) ? UI.artTip(s) : '') + '<b>' + esc(s.name) + '</b>'; };
  const NO_REFS = { SCRIPT: 1, STYLE: 1, TEXTAREA: 1, INPUT: 1, SELECT: 1, OPTION: 1 };
  // The card is already there (the card, a picture tip, a reference made earlier) or the text is no page text (the map, the hover tip).
  const shown = e => e instanceof SVGElement || NO_REFS[e.tagName] || e.classList.contains('card-ref') || e.classList.contains('cardwrap') ||
    e.classList.contains('tooltip') || (e.hasAttribute('data-tip') && e.getAttribute('data-tip').includes('tip-card'));
  const inShown = e => { for (; e && e !== document.body; e = e.parentElement) if (shown(e)) return true; return false; };

  const wrapRefs = t => {
    const s = t.data, re = refRe, frag = document.createDocumentFragment();
    let m, at = 0;
    re.lastIndex = 0;
    while ((m = re.exec(s))) {
      if (m.index > at) frag.appendChild(document.createTextNode(s.slice(at, m.index)));
      const span = document.createElement('span');
      span.className = 'card-ref';
      span.setAttribute('data-tip', refTip(refBy[m[0]]));
      span.textContent = m[0];
      frag.appendChild(span);
      at = m.index + m[0].length;
    }
    if (!at) return;
    if (at < s.length) frag.appendChild(document.createTextNode(s.slice(at)));
    t.parentNode.replaceChild(frag, t);
  };

  /** The card chosen in a list of cards, as a thumbnail beside the list (nothing for a list without cards). */
  UI.selectArt = function (sel) {
    if (!refIndex()) return;
    const card = o => { refRe.lastIndex = 0; const m = o && refRe.exec(o.text); return m && refBy[m[0]]; };
    if (!Array.from(sel.options).some(card)) return;
    let box = sel.nextElementSibling;
    if (!box || !box.classList.contains('sel-art')) { box = document.createElement('span'); box.className = 'sel-art'; sel.after(box); }
    const r = card(sel.selectedOptions[0]);
    box.innerHTML = r ? UI.cardThumb(r, { cls: 'eb-mini' }) : '';
  };

  /** Make the card names under `root` (an element or a text node) show their cards on hover. */
  UI.cardRefs = function (root) {
    if (!refIndex() || !root) return;
    const el = root.nodeType === 1 ? root : root.parentElement;
    if (!el || el instanceof SVGElement) return;
    const list = el.closest('select');
    if (list) return UI.selectArt(list);
    if (inShown(el)) return;
    if (root.nodeType === 3) { refRe.lastIndex = 0; if (refRe.test(root.data)) wrapRefs(root); return; }
    const w = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT,
      { acceptNode: n => n.nodeType === 3 ? NodeFilter.FILTER_ACCEPT : shown(n) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_SKIP });
    const hits = [];
    for (let n; (n = w.nextNode());) { refRe.lastIndex = 0; if (refRe.test(n.data)) hits.push(n); }
    hits.forEach(wrapRefs);
    root.querySelectorAll('select').forEach(UI.selectArt);
  };

  // Everything the client renders passes here; the references made are not looked at again.
  const refObs = new MutationObserver(recs => {
    for (const r of recs) {
      if (r.type === 'characterData') { if (r.target.isConnected) UI.cardRefs(r.target); }
      else for (const n of r.addedNodes) if (n.isConnected) UI.cardRefs(n);
    }
    refObs.takeRecords();
  });
  refObs.observe(document.body, { childList: true, subtree: true, characterData: true });
  document.addEventListener('change', e => { if (e.target.tagName === 'SELECT') UI.selectArt(e.target); });
})(window.HF = window.HF || {});
