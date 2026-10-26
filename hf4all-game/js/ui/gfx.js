/*
 * Original game graphics (assets/gfx, extracted from the official Vassal module by
 * tools/extract_cards.py - not in git). Probed once at startup: when they are
 * missing, or the "Original game graphics" setting is off, every helper returns
 * null and the UI keeps its drawn fallbacks.
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const esc = HF.escape;
  const DIR = 'assets/gfx/';
  const LOGO = {
    'NASA Astronauts': 'NASA', 'ISRO Glavcosmonauts': 'ISRO', 'United Nations Cosmonauts': 'UN', 'B612 Foundation': 'B612',
    Taikonauts: 'CNSA', ROSCOSMOS: 'ROSCOSMOS', 'ESA Space Unionists': 'ESA', 'Anonymous P2P': 'P2P',
    'Shimizu Corp Entrepreneurs': 'Shimizu', 'NASRDA Astronauts': 'NASRDA', SpaceX: 'SpaceX', 'Norse Astronauts': 'NORSE'
  };
  const PIECE = { rocket: 'rocket-', claim: 'claim-', factory: 'factory-', colony: 'colony-', outpost1: 'outpost1_', outpost2: 'outpost2_', out1: 'outpost1_', out2: 'outpost2_', dry: 'Dry_',
    kalpana: 'bernal1-', stanford: 'bernal2-', freighter: 'freighter-' };

  const Gfx = {
    ok: false,

    /** Graphics present and switched on. */
    on() { return Gfx.ok && !(HF.app && HF.app.settings && HF.app.settings.cardArt === false); },

    probe(after) {
      const img = new Image();
      img.onload = () => { Gfx.ok = true; Gfx.apply(); if (after) after(); };
      img.onerror = () => { Gfx.ok = false; Gfx.apply(); };
      img.src = DIR + 'aqua-bead.png';
    },

    apply() { document.body.classList.toggle('gfx', Gfx.on()); },

    src(name) { return Gfx.on() ? DIR + name : null; },

    /** Vassal colour name of a player ('gray' is 'grey' there). */
    vcol(p) { return p.color === 'gray' ? 'grey' : p.color; },

    /** rocket | outpost1 (out1) | outpost2 (out2) | claim | factory | colony | dry, in the player's colour. */
    piece(kind, p) { return PIECE[kind] ? Gfx.src(PIECE[kind] + Gfx.vcol(p) + '.png') : null; },

    /** A piece in the player colour given as its hex value (the drawn figures take a colour, not a player); null when unknown. */
    pieceByHex(kind, hex) {
      const pc = (window.HF_RULES && HF_RULES.playerColors) || {};
      const name = Object.keys(pc).find(k => pc[k] === hex);
      return name ? Gfx.piece(kind, { color: name }) : null;
    },

    /** Wet Mass chit by fuel grade (blue water, black dirt, gold isotope). */
    wet(grade) { return Gfx.src({ dirt: 'Wet_black.png', isotope: 'Wet_gold.png' }[grade] || 'Wet_blue.png'); },

    logo(faction) { return LOGO[faction] ? Gfx.src('logo-' + LOGO[faction] + '.png') : null; },
    /** Logo path before the probe has finished (screens drawn at startup); pair it with onerror. */
    logoTry(faction) { return LOGO[faction] && HF.app.settings.cardArt !== false ? DIR + 'logo-' + LOGO[faction] + '.png' : null; },
    die(v) { return Gfx.src('die' + v + '.png'); },
    /** Glory chit, zone face (on the map / carried) or VP face (scored in LEO). */
    glory(zoneId) { return Gfx.src('Glory-' + HF.zone(zoneId).name + '.png'); },
    gloryVp(vp) { return Gfx.src('Glory-' + Math.max(2, Math.min(6, vp)) + 'VP.png'); },

    /** Faction logo <img> in the player's colour ring, or the colour dot. */
    logoHtml(p, size) {
      const s = Gfx.logo(p.faction);
      size = size || 18;
      if (!s) return UI.dot(p, size);
      return '<img class="flogo" src="' + s + '" width="' + size + '" height="' + size + '" alt="" style="--pc:' + HF.state.color(p) + '" title="' + esc(p.faction) + '">';
    },

    /** Inline icon <img> (aqua bead, VP star, first player...) or the fallback text. */
    icon(name, fallback, cls) {
      const s = Gfx.src(name);
      return s ? '<img class="gico ' + (cls || '') + '" src="' + s + '" alt="">' : fallback;
    }
  };

  /**
   * The Freighter Figure (Module 1, 1B2): the player's big wooden cube (12 mm, larger than the Factory
   * cubes) as an isometric drawing in the player's colour, centred on the origin, 52 x 56 units.
   */
  UI.bigCubeInner = function (col) {
    const src = Gfx.pieceByHex('freighter', col);
    if (src) return '<image class="big-cube" href="' + src + '" x="-27" y="-29" width="54" height="62"/>';
    const top = '0,-26 26,-13 0,0 -26,-13', left = '-26,-13 0,0 0,30 -26,17', right = '0,0 26,-13 26,17 0,30';
    return '<g class="big-cube" stroke="#111" stroke-width="3" stroke-linejoin="round">' +
      '<polygon points="' + left + '" fill="' + col + '"/><polygon points="' + right + '" fill="' + col + '"/><polygon points="' + top + '" fill="' + col + '"/>' +
      '<polygon points="' + left + '" fill="#000" opacity=".12" stroke="none"/><polygon points="' + right + '" fill="#000" opacity=".34" stroke="none"/>' +
      '<polygon points="' + top + '" fill="#fff" opacity=".3" stroke="none"/></g>';
  };

  /** The big cube as a small inline <svg> of the given pixel height. */
  UI.bigCube = function (col, px) {
    return '<svg class="big-cube-svg" viewBox="-30 -30 60 64" height="' + (px || 32) + '" width="' + Math.round((px || 32) * 60 / 64) + '" aria-hidden="true">' + UI.bigCubeInner(col) + '</svg>';
  };

  /** A small cube (a Factory cube / Mobile Factory, Module 1) of the given colour, as markup for use inside an <svg> (about 36 units high). */
  UI.smallCubeInner = function (col) {
    const src = Gfx.pieceByHex('factory', col);
    if (src) return '<image class="small-cube" href="' + src + '" x="-16" y="-16" width="32" height="36"/>';
    const top = '0,-15 15,-7.5 0,0 -15,-7.5', left = '-15,-7.5 0,0 0,17 -15,9.5', right = '0,0 15,-7.5 15,9.5 0,17';
    return '<g class="small-cube" stroke="#111" stroke-width="2.5" stroke-linejoin="round">' +
      '<polygon points="' + left + '" fill="' + col + '"/><polygon points="' + right + '" fill="' + col + '"/><polygon points="' + top + '" fill="' + col + '"/>' +
      '<polygon points="' + left + '" fill="#000" opacity=".12" stroke="none"/><polygon points="' + right + '" fill="#000" opacity=".34" stroke="none"/>' +
      '<polygon points="' + top + '" fill="#fff" opacity=".3" stroke="none"/></g>';
  };

  /** A small cube as a small inline <svg> of the given pixel height. */
  UI.smallCube = function (col, px) {
    return '<svg class="small-cube-svg" viewBox="-18 -18 36 38" height="' + (px || 20) + '" width="' + Math.round((px || 20) * 36 / 38) + '" aria-hidden="true">' + UI.smallCubeInner(col) + '</svg>';
  };

  /**
   * The Bernal Figures (Module 2, 2B) in the player's colour - the original figure images, or (without them) Kalpana drawn as a finned sphere and Stanford as a torus; markup for use inside an
   * <svg>, centred on the origin, about 60 x 60 units. `key` is the stack key ('kalpana' / 'stanford').
   */
  UI.bernalInner = function (key, col) {
    const src = Gfx.pieceByHex(key === 'stanford' ? 'stanford' : 'kalpana', col);
    if (src) {
      return key === 'stanford' ? '<image class="bernal stanford" href="' + src + '" x="-26" y="-33" width="52" height="66"/>'
        : '<image class="bernal kalpana" href="' + src + '" x="-11" y="-34" width="22" height="69"/>';
    }
    if (key === 'stanford') {
      return '<g class="bernal stanford" stroke="#111" stroke-width="3" stroke-linejoin="round">' +
        '<ellipse cx="0" cy="0" rx="30" ry="30" fill="' + col + '"/>' +
        '<ellipse cx="0" cy="0" rx="14" ry="14" fill="#0b1020"/>' +
        '<path d="M-30,0 A30,30 0 0 1 30,0 L14,0 A14,14 0 0 0 -14,0 Z" fill="#fff" opacity=".28" stroke="none"/>' +
        '<path d="M-30,0 A30,30 0 0 0 30,0 L14,0 A14,14 0 0 1 -14,0 Z" fill="#000" opacity=".28" stroke="none"/>' +
        '<line x1="-14" y1="0" x2="14" y2="0" stroke="' + col + '" stroke-width="4"/><line x1="0" y1="-14" x2="0" y2="14" stroke="' + col + '" stroke-width="4"/></g>';
    }
    return '<g class="bernal kalpana" stroke="#111" stroke-width="3" stroke-linejoin="round">' +
      '<polygon points="-6,-22 6,-22 14,-32 -14,-32" fill="' + col + '"/><polygon points="-22,-6 -32,-14 -32,14 -22,6" fill="' + col + '"/>' +
      '<polygon points="22,-6 32,-14 32,14 22,6" fill="' + col + '"/><polygon points="-6,22 6,22 14,32 -14,32" fill="' + col + '"/>' +
      '<circle cx="0" cy="0" r="24" fill="' + col + '"/>' +
      '<circle cx="0" cy="0" r="24" fill="#000" opacity=".22" stroke="none"/><circle cx="-6" cy="-7" r="15" fill="#fff" opacity=".28" stroke="none"/>' +
      '<ellipse cx="0" cy="0" rx="24" ry="6" fill="none" stroke="#111" stroke-width="2.5"/></g>';
  };

  /** The Colony dome on an Anchored Bernal (Module 2, 2A5): a translucent half sphere on top of the figure; a Home Bernal's is gold-rimmed. */
  UI.domeInner = function (home, col) {
    const src = col && Gfx.pieceByHex('colony', col);
    if (src) {
      // the player's Colony dome at the figure's upper left (the badge and the glitch dot take the other corners); a Home Bernal's carries a gold star
      return '<g class="bernal-dome gfx' + (home ? ' home' : '') + '"><image href="' + src + '" x="-38" y="-36" width="28" height="23"/>' +
        (home && Gfx.src('star-gold.png') ? '<image href="' + Gfx.src('star-gold.png') + '" x="-31" y="-33" width="14" height="14"/>' : '') + '</g>';
    }
    return '<g class="bernal-dome' + (home ? ' home' : '') + '"><path d="M-34,2 A34,34 0 0 1 34,2 Z" /><path class="hl" d="M-24,-8 A26,26 0 0 1 -6,-26" fill="none"/></g>';
  };

  /** Module 2 (2B4): the ability line of the Bernal in stack `key` of the current player - the printed text, active or not (and why not). */
  UI.bernalAbilityLine = function (key) {
    const l = ((HF.ops && HF.ops.bernalAbilities && HF.ops.bernalAbilities()) || []).find(x => x.bernal === key);
    if (!l) return '';
    const mod0 = /Module 0/.test(l.why || '');
    return '<div class="ab-line ' + (l.active ? 'on' : mod0 ? 'mod0' : 'off') + '" data-tip="' + HF.escape(l.active ? 'Ability active' : 'Inactive: ' + (l.why || '')) + '">' +
      (l.active ? '✔' : '○') + ' <b>' + HF.escape(l.name) + '</b>: ' + HF.escape(l.text || '') + (l.active ? '' : ' <span class="muted">(' + HF.escape(l.why || '') + ')</span>') + '</div>';
  };

  /** Module 2 (2A3c): the Lab badge of a Promoted Anchored Bernal (a valid promotion place for Colonist, Freighter and GW cards). */
  UI.labBadge = function (st) {
    if (!st || st.anchored == null) return '';
    const b = st.cards.find(c => !c.crew && HF.cards.deckOf(c.id) === 'bernal');
    return b && b.side === 'p' ? ' <b class="lab-badge" data-tip="Promoted and Anchored: a Lab - Colonist (and, with Module 1, Freighter and GW) cards promote here wherever their dome points (2A3c)">LAB</b>' : '';
  };

  /** The dome as a small inline <svg>. */
  UI.domeSvg = function (home, col) {
    const img = !!(col && Gfx.pieceByHex('colony', col));
    return '<svg class="bernal-svg" viewBox="' + (img ? '-38 -36 28 23' : '-38 -38 76 44') + '" height="16" width="' + (img ? 20 : 28) + '" aria-hidden="true">' + UI.domeInner(home, col) + '</svg>';
  };

  /** Module 2 (2C1): the profession badge of a Colonist card - M / P / I / E, a cogwheel for a Robot, a star when promoted; '' for any other card. */
  UI.colonistBadge = function (inst) {
    if (!inst || inst.crew || !HF.cards.isColonistDeck(HF.cards.deckOf(inst.id))) return '';
    const s = HF.cards.stats(inst);
    const L = { miner: 'M', prospector: 'P', industrialist: 'I', engineer: 'E' }[s.profession] || '?';
    const tip = { miner: 'Miner: one extra refuel per Colocated miner in a site refuel (2C1a)', prospector: 'Prospector: one prospect or promotion per Turn as a free action (2C1b)',
      industrialist: 'Industrialist: one industrialization or anchoring per Turn as a free action (2C1c)', engineer: 'Engineer: one extra ET-produced card of the same type (2C1d)' }[s.profession] || '';
    const robot = !!s.robot;
    return '<i class="prof-badge prof-' + s.profession + (robot ? ' robot' : '') + (inst.side === 'p' ? ' promoted' : '') + '" data-tip="' + HF.escape((robot ? 'Robot ' : 'Human ') + s.profession + ' Colonist. ' + tip) + '">' +
      L + (robot ? '⚙' : '') + (inst.side === 'p' ? '★' : '') + '</i>';
  };

  /** A Bernal Figure as a small inline <svg> of the given pixel height. */
  UI.bernal = function (key, col, px) {
    return '<svg class="bernal-svg" viewBox="-34 -34 68 68" height="' + (px || 28) + '" width="' + (px || 28) + '" aria-hidden="true">' + UI.bernalInner(key, col) + '</svg>';
  };

  UI.gfx = Gfx;
})(window.HF = window.HF || {});
