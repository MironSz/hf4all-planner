/*
 * The ship dock: a strip along the bottom of the board that always shows the
 * active player's Rocket (location, weight class, fuel, best thrust, cards as
 * card-art thumbnails), the stacks Colocated with it, the Hand and quick
 * actions. Cards and FTs are moved by drag and drop (shared with the playmat).
 * During a movement it stays available, collapsed by default and read-only.
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const MAP = HF.map;
  const FS = HF.FS;
  const esc = HF.escape;

  /** Card-art thumbnail of a stack card; draggable when it belongs to the active player. */
  UI.cardThumb = function (inst, opts) {
    opts = opts || {};
    const s = HF.cards.stats(inst);
    const art = UI.artSrc(s);
    const info = HF.cards.DECK_INFO[s.deck];
    const t = s.thrust ? s.thrust.t + '·' + HF.fmtNum(s.thrust.f) : '';
    const o = UI.otherSide(s);
    const oart = o && UI.artSrc(o);
    return '<div class="thumb' + (opts.drag ? ' dnd-card' : '') + (s.orient === 'heavy' ? ' rot' : '') + (o ? ' has-alt' : '') + (opts.cls ? ' ' + opts.cls : '') + '"' +
      (opts.drag ? ' draggable="true"' : '') + ' style="--deck:' + info.color + '" ' + (opts.attrs || '') +
      ' data-tip="' + esc((art ? UI.artTip(s) : '') + '<b>' + esc(s.name) + '</b>' + (opts.status ? '<br>' + esc(opts.status) : '')) + '">' +
      (art ? '<img class="front-side" src="' + art + '" alt="" draggable="false" onerror="this.remove()">' : '') +
      '<div class="thumb-fb front-side"><b>' + esc(s.name) + '</b><span>' + (s.mass ?? 0) + 'M ' + t + '</span></div>' +
      (oart ? '<img class="alt-side" src="' + oart + '" alt="" draggable="false" onerror="this.remove()">' : '') +
      (o ? '<div class="thumb-fb alt-side"><b>' + esc(o.name) + '</b><span>' + (o.mass ?? 0) + 'M</span></div>' : '') +
      (opts.status != null ? '<i class="thumb-dot ' + (opts.statusOk ? 'ok' : 'bad') + '"></i>' : '') +
      (inst.glory ? '<i class="thumb-glory" title="Carries a glory chit">★</i>' : '') + UI.colonistBadge(inst) + (UI.augBadges ? UI.augBadges(inst) : '') +
      '</div>';
  };

  /** A gold isotope bead (Module 1, F4): the original graphic, or a drawn dot. */
  UI.goldBead = function () {
    const src = UI.gfx && UI.gfx.src('isotope-bead.png');
    return src ? '<img class="gico iso-img" src="' + src + '" alt="" draggable="false">' : '<i class="iso"></i>';
  };

  /**
   * Draggable FT chip ("3 FT" / "5 Aquas"); grade 'isotope' = gold FTs (Module 1, 1C1), which
   * move, load as isotope Fuel and jettison like the blue ones but cannot be kept in LEO.
   */
  UI.ftChip = function (pi, key, n, drag, grade) {
    if (!n) return '';
    const gold = grade === 'isotope';
    return '<div class="ft-chip' + (gold ? ' gold' : '') + (drag ? ' dnd-ft' : '') + '"' + (drag ? ' draggable="true"' : '') + ' data-p="' + pi + '" data-key="' + key + '" data-n="' + n + '"' + (gold ? ' data-g="isotope"' : '') +
      ' data-tip="' + esc((gold ? '<b>Isotope FTs</b> (gold beads, Mass 1 each)<br>' : '') + (drag ? 'Drag onto another stack to move FTs, or onto the Fuel Strip to load them as ' + (gold ? 'isotope ' : '') + 'fuel' : '')) + '">' +
      (gold ? UI.goldBead() : '<i class="aqua"></i>') + ' ' + n + (key === 'leo' ? ' Aquas' : (gold ? ' isotope FT' : ' FT')) + '</div>';
  };

  const Dock = {
    collapsed: false,
    /** Collapsed state while moving: every movement starts with the dock collapsed. */
    moveCollapsed: true,
    wasMoving: false,

    isCollapsed(G) { return G && G.move ? Dock.moveCollapsed : Dock.collapsed; },

    /** The player hid the Fuel Strip of this stack (rocket, bernal1, bernal2): saved in the settings, per stack. */
    stripHidden(k) { return !!(HF.app.settings.stripHidden || {})[k]; },
    stripToggle(k, hid) {
      return '<button class="strip-tog" data-d="strip" data-key="' + k + '" data-tip="' + (hid ? 'Show' : 'Hide') + ' the Fuel Strip">' + (hid ? '▸' : '◂') + '<span>Fuel</span></button>';
    },

    /** Show / hide the dock body (D); while moving this does not change the saved preference. */
    toggle() {
      const App = HF.app;
      if (App.G && App.G.move) Dock.moveCollapsed = !Dock.moveCollapsed;
      else { Dock.collapsed = !Dock.collapsed; App.settings.dockCollapsed = Dock.collapsed; App.saveSettings(); }
      App.render();
    },

    render(G) {
      const el = document.getElementById('dock');
      if (!el) return;
      if (G.gameOver) { el.className = 'dock hidden'; el.innerHTML = ''; return; }
      const moving = !!G.move;
      if (moving && !Dock.wasMoving) Dock.moveCollapsed = true;
      Dock.wasMoving = moving;
      const collapsed = Dock.isCollapsed(G);
      const act = !moving && !G.pending && !HF.app.othersTurn(); // another player's Turn: their stacks are only shown
      const p = G.players[G.current];
      const frMove = !!G.move && (G.move.craft === 'freighter' || /^mf:/.test(G.move.craft || ''));    // the Freighter Stack or a Mobile Factory is the Spacecraft moving (Module 1, 1B4, 1B6)
      const rocketMoving = moving && !frMove;
      el.className = 'dock' + (collapsed ? ' collapsed' : '');
      el.style.setProperty('--pc', S.color(p));
      const r = p.stacks.rocket;
      const node = r ? r.node : MAP.LEO;
      const head = '<div class="dock-head"><button class="icon-btn dock-toggle" data-d="toggle" data-tip="' + (collapsed ? 'Show' : 'Hide') + ' the ship dock (D)">' + (collapsed ? '▴' : '▾') + '</button>' +
        UI.gfx.logoHtml(p, 20) + '<b>' + esc(p.name) + '</b><span class="muted">' + esc(p.faction) + '</span>' +
        '<span class="dock-pill" data-tip="' + (S.homeKey(p) ? 'Your Aquas are stored in the Home Bernal (the Bank, 2B3a)' : 'Aquas') + '"><i class="aqua"></i> ' + p.aquas + (S.homeKey(p) ? ' <span class="bank-note">Bank: Home Bernal</span>' : '') + '</span><span class="dock-pill" data-tip="Victory points">★ ' + HF.events.score(G, p.idx).total + '</span>' +
        (S.hasModule(G, 'm2') ? '<span class="dock-pill" data-tip="Colonists in play / allowed by your Anchored Bernals (1 each, 2 when promoted). Exomigration fills the gap by itself.">👥 ' + S.colonistInfo(G, p).count + ' / ' + S.colonistInfo(G, p).limit + '</span>' + UI.colonists.pill(G, p) : '') +
        (r ? '<span class="dock-loc">Rocket at <a data-d="goto" data-fk="' + p.idx + ':rocket" data-node="' + r.node + '">' + esc(MAP.name(r.node)) + '</a></span>' : '<span class="dock-loc muted">no Rocket yet</span>') + '</div>';
      if (collapsed) { el.innerHTML = head; return; }

      let h = head + '<div class="dock-body">';
      // Rocket summary
      if (r) {
        const fuel = r.fuel || FS.create(Math.max(1, S.cargoMass(p, 'rocket')));
        const wc = FS.weightClass(fuel.wet);
        const best = Dock.bestThrust(G);
        const m = G.move;
        const unbuilt = r.cards.some(c => HF.movement.needsSupports(HF.cards.stats(c))) && !Dock.engines(G).some(e => !e.simple);
        const hid = Dock.stripHidden('rocket');
        h += '<section class="dock-sum' + (act ? ' dnd-zone' : '') + '" data-key="rocket" data-fuel="1">' + Dock.stripToggle('rocket', hid) +
          // The original Fuel Strip, large: drop FTs / Aquas on it to load them as fuel. The Rocket's
          // numbers, engines and buttons fill the empty corner under the strip's curve (alone when the strip is hidden).
          '<div class="ds-gauge ds-strip' + (hid ? ' off' : '') + '" data-tip="' + (act ? 'Fuel Strip: drop FTs or Aquas here to load them as fuel' : 'Fuel Strip') + '">' +
          (hid ? '' : UI.fuelStrip(fuel, { color: S.color(p), pending: rocketMoving ? m.spent : 0, jet: act })) +
          '<div class="ds-over">' +
          '<div class="ds-row"><b class="wc wc-' + wc.name.toLowerCase() + '">' + wc.name + ' ' + (wc.mod > 0 ? '+' : '') + wc.mod + '</b>' +
          '<span class="ds-k">Dry</span><b>' + fuel.dry + '</b><span class="ds-k">Wet</span><b>' + FS.label(fuel.wet) + '</b>' +
          '<span class="ds-fuel"><b>' + FS.fuelSteps(fuel) + '</b> steps' + (fuel.grade ? ' ' + HF.cards.gradeName(fuel.grade) : '') + '</span></div>' +
          (rocketMoving ? '<div class="ds-move">Moving with <b>' + esc(m.name) + '</b> · net <b>' + m.net + '</b> · burns <b>' + m.burnsUsed + '</b>/' + m.burnLimit +
              ' · fuel to burn <b>' + HF.fmtNum(m.spent) + '</b></div>' : frMove ? '' :
            '<div class="ds-thr">' + Dock.thrusters(G).map(o => '<button class="thr-chip" data-d="move" data-tip="' + esc('<b>' + esc(o.engineName || o.name) + '</b><br>net thrust ' + o.net + ' (= burn limit) · ' +
              HF.fmtNum(o.fuelCons) + ' fuel steps per burn') + '"><span class="tc-n">' + esc(o.name) + '</span>' +
              '<b>' + o.net + '</b><span class="tc-b">' + (o.fuelCons > 0 ? Math.floor(o.fuelAvail / o.fuelCons) + '×' : '∞') + '</span></button>').join('') +
              (unbuilt ? '<button class="thr-chip build" data-d="engines" data-tip="Your thrusters that need supports move only as engines you build">🔧 Build an engine</button>'
                : best ? '' : '<span class="muted small">no engine can fire</span>') + '</div>') +
          '<div class="ds-btns">' +
          (moving ? '' : (!G.turn.moved ? '<button class="btn primary xs" data-d="move" data-tip="Choose an engine and move (M)">Move ▸</button>' : '<span class="state done">✓ moved</span>') +
            '<button class="btn xs" data-d="load" data-tip="Load FTs / Aquas as fuel">Load fuel</button>' +
            (fuel.grade !== 'dirt' && fuel.dry < FS.MAX_MASS && fuel.wet >= FS.massToStep(fuel.dry + 1) ? '<button class="btn xs" data-d="unload" data-tip="Unload fuel: pump Fuel back into FT beads carried as Cargo (G2b) - nothing is jettisoned">Unload</button>' : '') +
            (FS.fuelSteps(fuel) ? '<button class="btn xs" data-d="jettison" data-tip="Jettison Fuel to space (free action, G1f), e.g. to reach a lighter weight class - or drag the Wet Mass chit left">Jettison</button>' : '') +
            '<button class="btn xs" data-d="engines" data-tip="Engine builder: a thrust triangle with the supports you choose">🔧</button>') +
          '<button class="btn xs" data-d="mat" data-tip="Your playmat as on the table (P)">Playmat ▸</button></div></div></div></section>';
      } else {
        h += '<section class="dock-sum empty dnd-zone" data-key="rocket" data-new="1"><div class="dock-cta"><b>No Rocket</b><span>Drag cards here from a stack to build one.</span>' +
          '<span class="muted small">It starts with empty tanks: then drop Aquas on its fuel gauge.</span></div></section>';
      }
      // Module 1: the Freighter Stack's own move (1B4), wherever it is: net thrust, no Fuel Strip.
      const fr = p.stacks.freighter;
      if (fr) {
        const fp = HF.movement.freighterPlan(G);
        const fmoved = (G.turn.movedCraft || []).includes('freighter');
        h += '<section class="dock-fr"><div class="dk-h">' + UI.bigCube(S.color(p), 18) + ' Freighter Stack <span class="muted">at <a data-d="goto" data-fk="' + p.idx + ':freighter" data-node="' + fr.node + '">' + esc(MAP.name(fr.node)) + '</a> · no Fuel</span></div>' +
          '<div class="ds-btns">' + (frMove ? '<div class="ds-move">Moving: net <b>' + G.move.net + '</b> · burns <b>' + G.move.burnsUsed + '</b>/' + G.move.burnLimit + (G.move.bonusPivots ? ' · ' + G.move.bonusPivots + '✦ left' : '') + '</div>'
            : moving ? ''
            : fmoved ? '<span class="state done">✓ moved</span>'
            : fp && fp.ok ? '<button class="thr-chip" data-d="move-freighter" data-tip="' + esc('<b>' + esc(fp.name) + '</b><br>net thrust ' + fp.net + ' (= burn limit)' + (fp.pivots ? ' · ' + fp.pivots + ' Bonus Pivot' + (fp.pivots === 1 ? '' : 's') : '') + ' · no Fuel') +
              '"><span class="tc-n">' + esc(fp.name) + '</span><b>' + fp.net + '</b><span class="tc-b">∞</span></button>' +
              '<button class="btn primary xs" data-d="move-freighter" data-tip="Move the Freighter Stack">Move Freighter ▸</button>'
            : '<span class="muted small">' + esc(fp ? fp.reason : 'cannot move') + '</span>') + '</div></section>';
      }
      // Module 1 (1B6, 1B8, 1B9): the Mobile Factories (every cube moves like the promoted Freighter) and the free actions around them.
      const cubes = HF.movement.mobileCubes();
      if (cubes.length) {
        h += '<section class="dock-fr"><div class="dk-h">' + UI.smallCube(S.color(p), 16) + ' Mobile Factories <span class="muted">· each moves once per Turn, no Fuel</span></div><div class="ds-btns">' +
          cubes.map(c => '<span class="cube-chip">' + (c.onClaim ? 'Factory' : 'Mobile') + ' at <a data-d="goto"' + (c.onClaim ? '' : ' data-fk="' + p.idx + ':' + c.key + '"') + ' data-node="' + c.node + '">' + esc(MAP.name(c.node)) + '</a> ' +
            (moving ? '' : c.moved ? '<span class="state done">✓</span>' : !c.ok ? '<span class="muted small" data-tip="' + esc(c.why || '') + '">fixed</span>'
              : '<button class="btn primary xs" data-d="move-cube" data-key="' + c.key + '" data-tip="Move this cube">Move ▸</button>') + '</span>').join('') +
          (act && ((HF.app.V || {}).free || {}).swapBigCube && HF.app.V.free.swapBigCube.ok ? '<button class="btn xs" data-d="swap-big-cube" data-tip="Swap the big cube with a small cube (free action)">⇄ Swap big cube</button>' : '') +
          '</div></section>';
      }
      // Rocket cards
      if (r) {
        const sv = HF.cards.stackViewAt(p.idx, 'rocket');
        h += '<section class="dock-stack dnd-zone" data-key="rocket"><div class="dk-h">Rocket <span class="muted">mass ' + S.cargoMass(p, 'rocket') + ' · ❄' + sv.therms + '</span>' +
          (r.glitch ? ' <span class="glitch">GLITCH</span>' : '') + '</div><div class="thumbs">' +
          r.cards.map((c, i) => { const st = HF.cards.statusAt(p.idx, 'rocket', i); return UI.cardThumb(c, { drag: act, status: st, statusOk: st === 'Operational', attrs: 'data-d="card" data-p="' + p.idx + '" data-key="rocket" data-i="' + i + '"' }); }).join('') +
          UI.ftChip(p.idx, 'rocket', r.fts, act) + UI.ftChip(p.idx, 'rocket', r.isoFts, act, 'isotope') + '</div></section>';
      }
      // Module 2 (2B2): each Bernal Stack is a Rocket of its own, with its own Fuel Strip (dirt Fuel), its engines and one move per Turn - only one Bernal per Turn.
      for (const k of S.BERNALS) {
        const b = p.stacks[k];
        if (!b) continue;
        if (S.isAnchored(b)) { h += Dock.anchoredSection(G, p, k, act, moving); continue; }
        const fuel = b.fuel || FS.create(Math.max(1, S.cargoMass(p, k)));
        const wc = FS.weightClass(fuel.wet);
        const sv = HF.cards.stackViewAt(p.idx, k);
        const thr = Dock.thrusters(G, k);
        const thisMoving = moving && G.move.craft === k;
        const used = G.turn.bernal && G.turn.bernal !== k;      // 2B2d: the other Bernal Stack is this Turn's
        const bmoved = (G.turn.movedCraft || []).includes(k);
        const hid = Dock.stripHidden(k);
        const row = '<div class="ds-row"><b class="wc wc-' + wc.name.toLowerCase() + '">' + wc.name + ' ' + (wc.mod > 0 ? '+' : '') + wc.mod + '</b><span class="ds-fuel"><b>' + FS.fuelSteps(fuel) + '</b> steps ' + (FS.fuelSteps(fuel) ? 'dirt' : '') + '</span></div>';
        h += '<section class="dock-bernal dnd-zone" data-key="' + k + '"' + (act ? ' data-fuel="1"' : '') + '><div class="dk-h">' + UI.bernal(k, S.color(p), 20) + ' ' + S.STACK_NAME[k] +
          ' <span class="muted">at <a data-d="goto" data-fk="' + p.idx + ':' + k + '" data-node="' + b.node + '">' + esc(MAP.name(b.node)) + '</a> · mass ' + S.cargoMass(p, k) + ' · ❄' + sv.therms + '</span>' +
          (b.glitch ? ' <span class="glitch">GLITCH</span>' : '') + '</div>' +
          // A hidden strip leaves its numbers, still a place to drop FTs on as fuel.
          '<div class="ds-fold">' + Dock.stripToggle(k, hid) + '<div class="ds-gauge' + (hid ? ' off' : '') + '" data-tip="' + (act ? 'Bernal Fuel Strip (dirt Fuel only): drop FTs or Aquas here to load them' : 'Fuel Strip') + '">' +
          (hid ? row : UI.fuelStrip(fuel, { color: S.color(p), pending: thisMoving ? G.move.spent : 0, jet: act })) + '</div></div>' + (hid ? '' : row) +
          '<div class="thumbs">' + b.cards.map((c, i) => { const st = HF.cards.statusAt(p.idx, k, i); return UI.cardThumb(c, { drag: act, status: st, statusOk: st === 'Operational', attrs: 'data-d="card" data-p="' + p.idx + '" data-key="' + k + '" data-i="' + i + '"' }); }).join('') +
          UI.ftChip(p.idx, k, b.fts, act) + '</div>' +
          UI.bernalAbilityLine(k) +
          '<div class="ds-btns">' + (moving ? (thisMoving ? '<div class="ds-move">Moving: net <b>' + G.move.net + '</b> · burns <b>' + G.move.burnsUsed + '</b>/' + G.move.burnLimit + '</div>' : '')
            : bmoved ? '<span class="state done">✓ moved</span>'
            : used ? '<span class="muted small" data-tip="Only one Bernal Stack may be used per Turn (2B2d)">other Bernal used</span>'
            : (thr.length ? thr.map(o => '<button class="thr-chip" data-d="move-bernal" data-key="' + k + '" data-tip="' + esc('<b>' + esc(o.engineName || o.name) + '</b><br>net thrust ' + o.net + ' (= burn limit) · ' + HF.fmtNum(o.fuelCons) + ' fuel steps per burn') + '"><span class="tc-n">' + esc(o.name) + '</span><b>' + o.net + '</b><span class="tc-b">' + (o.fuelCons > 0 ? Math.floor(o.fuelAvail / o.fuelCons) + '×' : '∞') + '</span></button>').join('') +
                '<button class="btn primary xs" data-d="move-bernal" data-key="' + k + '" data-tip="Move this Bernal Stack (only one Bernal Stack per Turn)">Move Bernal ▸</button>'
                : '<span class="muted small">no engine can fire</span>')) +
          (moving ? '' : '<button class="btn xs" data-d="load-bernal" data-key="' + k + '" data-tip="Load FTs / Aquas as dirt fuel; it stays while this is your flying Bernal (moving another Bernal forfeits it, house rule)">Load fuel</button>' +
            (FS.fuelSteps(fuel) ? '<button class="btn xs" data-d="jettison-bernal" data-key="' + k + '" data-tip="Jettison Fuel to space (free action, G1f) - or drag the Wet Mass chit left">Jettison</button>' : '') +
            '<button class="btn xs" data-d="engines-bernal" data-key="' + k + '" data-tip="Engine builder for this Bernal">🔧</button>') + '</div></section>';
      }
      // The player's other stacks, wherever they are: those on the Rocket's Space take cargo, the others say where they are.
      // LEO with a Home Bernal holds only cards (the Aquas are in the Bank there, 2B3a): shown when it has some.
      for (const k of ['leo', 'out1', 'out2', 'freighter']) {
        const s = p.stacks[k];
        if (!s || (k === 'leo' && S.homeKey(p) && !s.cards.length && !S.stackIsoFts(p, k))) continue;
        const sn = S.stackNode(p, k);
        const fl = k === 'freighter' ? S.freighterLoad(p) : null; // Module 1: Load used / limit, no Fuel Strip (1B3)
        h += '<section class="dock-stack dnd-zone" data-key="' + k + '"><div class="dk-h">' + (fl ? UI.bigCube(S.color(p), 18) + ' Freighter Stack' : S.STACK_NAME[k]) +
          ' <span class="muted">' + (sn === node ? 'here' : 'at <a data-d="goto"' + (k === 'leo' ? '' : ' data-fk="' + p.idx + ':' + k + '"') + ' data-node="' + sn + '">' + esc(MAP.name(sn)) + '</a>') +
          (fl ? ' · <b data-tip="Load-limit: the Mass carried besides the Freighter card, FTs included">Load ' + fl.used + '/' + fl.limit + '</b>' +
            (fl.factoryOnly ? ' · <span data-tip="Cards can be added only at a Factory; taking them out is allowed anywhere">Factory loading only</span>' : '') : '') + '</span></div><div class="thumbs">' +
          s.cards.map((c, i) => { const st = HF.cards.statusAt(p.idx, k, i); return UI.cardThumb(c, { drag: act, status: st, statusOk: st === 'Operational', attrs: 'data-d="card" data-p="' + p.idx + '" data-key="' + k + '" data-i="' + i + '"' }); }).join('') +
          UI.ftChip(p.idx, k, k === 'leo' && S.homeKey(p) ? 0 : S.stackFts(p, k), act) + UI.ftChip(p.idx, k, S.stackIsoFts(p, k), act, 'isotope') +
          (s.cards.length || S.stackFts(p, k) || S.stackIsoFts(p, k) ? '' : '<span class="muted small">empty</span>') + '</div></section>';
      }
      // Free Outpost slots as drop targets (new Outpost on this Space)
      const free = ['out1', 'out2'].filter(k => !p.stacks[k]);
      // Module 1: a free Freighter slot is a drop target for the Freighter card, when one of your stacks here holds it (1Ba)
      if (act && S.hasModule(G, 'm1') && !p.stacks.freighter && S.freighterCardAt(p, node)) h += '<section class="dock-new dnd-zone" data-key="freighter" data-new="1" data-tip="Drop your Freighter card here to create a Freighter Stack on this Space (1Ba): the big cube, no Fuel Strip, Load-limit from the card"><span>' + UI.bigCube(S.color(p), 26) + '</span>New Freighter Stack</section>';
      // Module 2 (2B1): a free Bernal Figure is a drop target for a Bernal card of a stack here: it makes a Bernal Stack on this Space
      if (act && S.hasModule(G, 'm2')) {
        const fb = S.BERNALS.find(k => !p.stacks[k]);
        if (fb && S.ownStackKeysAt(p, node).some(sk => p.stacks[sk].cards.some(c => !c.crew && HF.cards.deckOf(c.id) === 'bernal'))) {
          h += '<section class="dock-new dnd-zone" data-key="' + fb + '" data-new="1" data-tip="Drop your Bernal card here to create a ' + S.STACK_NAME[fb] + ' Stack on this Space (2B1): a Rocket of its own with a dirt Fuel Strip"><span>' + UI.bernal(fb, S.color(p), 28) + '</span>New Bernal Stack</section>';
        }
      }
      if (free.length && act) h += '<section class="dock-new dnd-zone" data-key="' + free[0] + '" data-new="1" data-tip="Drop cards or FTs here to leave them in a new ' + S.STACK_NAME[free[0]] + ' on this Space"><span>＋</span>New outpost</section>';
      // Hand
      h += '<section class="dock-hand" data-d="hand" data-tip="Hand cards (open information). Click to open the Hand tab.">' +
        '<div class="dk-h">Hand <span class="muted">' + p.hand.length + (p.hand.length >= 4 && !S.academiaExempt(G, p) ? ' · auction-locked' : '') + '</span></div><div class="fan">' +
        p.hand.slice(0, 8).map((id, i) => {
          const s = HF.cards.front(id);
          const art = UI.artSrc(s);
          const b = HF.cards.back(id);
          const bart = UI.artSrc(b);
          return '<div class="fan-card has-alt" style="--i:' + i + ';--n:' + Math.min(8, p.hand.length) + '" data-tip="' + esc(UI.artTip(s) + '<b>' + esc(s.name) + '</b>') + '">' +
            (art ? '<img class="front-side" src="' + art + '" alt="" draggable="false" onerror="this.remove()">' : '<span class="front-side">' + esc(s.name) + '</span>') +
            (bart ? '<img class="alt-side" src="' + bart + '" alt="" draggable="false" onerror="this.remove()">' : '<span class="alt-side">' + esc(b.name) + '</span>') + '</div>';
        }).join('') + (p.hand.length ? '' : '<span class="muted small">empty</span>') + '</div></section>';
      h += '</div>';
      el.innerHTML = h;
      Dock.pack(el.querySelector('.dock-body'));
      // The packing depends on the dock's width (the window, the side panel): another width lays it out again.
      if (Dock.watched !== el && window.ResizeObserver) {
        Dock.watched = el;
        let w = el.clientWidth, later = null;
        new ResizeObserver(() => { if (el.clientWidth === w) return; w = el.clientWidth; clearTimeout(later); later = setTimeout(() => { if (HF.app.G) HF.app.render(); }, 100); }).observe(el);
      }
    },

    /**
     * Lay the dock's sections out with as little empty space as possible, in any order: each order is laid bottom-left on a
     * skyline (every section at the lowest place it fits, leftmost on a tie); the given order and the tallest / widest / largest
     * first are tried, then two sections swap places while that makes the dock lower (or, as low, the sections higher). The
     * sections keep their natural sizes, measured in the plain wrapping layout first.
     */
    pack(body) {
      if (!body) return;
      const secs = Array.from(body.children);
      body.classList.remove('packed');
      body.style.height = '';
      secs.forEach(s => { s.style.left = s.style.top = s.style.width = ''; });
      const cs = getComputedStyle(body);
      const gap = parseFloat(cs.columnGap) || 0, padL = parseFloat(cs.paddingLeft), padT = parseFloat(cs.paddingTop);
      const items = secs.map(s => { const r = s.getBoundingClientRect(); return { s, w: r.width + gap, h: r.height + gap }; });
      const W = Math.max(body.clientWidth - padL - parseFloat(cs.paddingRight) + gap, ...items.map(it => it.w));
      const place = order => {
        let sky = [{ x: 0, y: 0, w: W }], H = 0, sumY = 0;
        const at = [];
        for (const it of order) {
          let bx = 0, by = Infinity;
          for (let i = 0; i < sky.length && sky[i].x + it.w <= W + .01; i++) {
            let y = 0;
            for (let j = i; j < sky.length && sky[j].x < sky[i].x + it.w - .01; j++) y = Math.max(y, sky[j].y);
            if (y < by) { by = y; bx = sky[i].x; }
          }
          at.push({ it, x: bx, y: by });
          H = Math.max(H, by + it.h);
          sumY += by;
          const x2 = bx + it.w, next = [{ x: bx, y: by + it.h, w: it.w }];
          for (const s of sky) {
            if (s.x + s.w <= bx + .01 || s.x >= x2 - .01) { next.push(s); continue; }
            if (s.x < bx) next.push({ x: s.x, y: s.y, w: bx - s.x });
            if (s.x + s.w > x2) next.push({ x: x2, y: s.y, w: s.x + s.w - x2 });
          }
          next.sort((a, b) => a.x - b.x);
          sky = next.reduce((out, s) => { const l = out[out.length - 1]; if (l && l.y === s.y) l.w += s.w; else out.push(s); return out; }, []);
        }
        return { H, sumY, at };
      };
      const better = (a, b) => a.H < b.H - .5 || (a.H < b.H + .5 && a.sumY < b.sumY - .5);
      const first = f => items.slice().sort((a, b) => f(b) - f(a));
      let order = items, best = place(items);
      for (const o of [first(it => it.h), first(it => it.w), first(it => it.w * it.h)]) { const r = place(o); if (better(r, best)) { best = r; order = o; } }
      for (let more = true, round = 0; more && round < 20; round++) {
        more = false;
        for (let i = 0; i < order.length; i++) for (let j = i + 1; j < order.length; j++) {
          const o = order.slice();
          [o[i], o[j]] = [o[j], o[i]];
          const r = place(o);
          if (better(r, best)) { best = r; order = o; more = true; }
        }
      }
      body.classList.add('packed');
      best.at.forEach(a => { a.it.s.style.left = padL + a.x + 'px'; a.it.s.style.top = padT + a.y + 'px'; a.it.s.style.width = a.it.w - gap + 'px'; });
      body.style.height = padT + Math.max(0, best.H - gap) + parseFloat(cs.paddingBottom) + 'px';
    },

    /**
     * An Anchored Bernal (Module 2, 2A5): a colony with a dome - no Fuel Strip, no move. Shows whether it is the Home Bernal (the Bank) or
     * its Dirtside Factories, its cards (drop zone: cargo may be moved into it), and the Unanchor / Construct actions.
     */
    anchoredSection(G, p, k, act, moving) {
      const b = p.stacks[k];
      const home = S.homeKey(p) === k;
      const sv = HF.cards.stackViewAt(p.idx, k);
      const ds = HF.ops.dirtsides().filter(d => d.pi === p.idx && d.key === k);
      const V = HF.app.V || {};
      const build = ((V.free || {}).buildBernal || {});
      return '<section class="dock-bernal anch dnd-zone" data-key="' + k + '"><div class="dk-h">' + UI.bernal(k, S.color(p), 20) + ' ' + S.STACK_NAME[k] + ' <b class="good">⚓ Anchored</b>' + UI.labBadge(b) + ' ' +
        '<span class="muted">at <a data-d="goto" data-fk="' + p.idx + ':' + k + '" data-node="' + b.node + '">' + esc(MAP.name(b.node)) + '</a> · mass ' + S.cargoMass(p, k) + '</span>' +
        (b.glitch ? ' <span class="glitch">GLITCH</span>' : '') + '</div>' +
        '<div class="small">' + (home ? '<b class="bank-note">Home Bernal = your Bank</b>: Aquas and Crew are stored here, +1 Aqua each Turn, privilege unlocked' :
          'Dirtsides: ' + (ds.length ? ds.map(d => '<a data-d="goto" data-node="' + d.site + '">' + esc(MAP.name(d.site)) + '</a> (💧' + MAP.node(d.site).water + ')').join(', ') : '<span class="bad">none</span>')) + '</div>' +
        '<div class="thumbs">' + b.cards.map((c, i) => { const st = HF.cards.statusAt(p.idx, k, i); return UI.cardThumb(c, { drag: act, status: st, statusOk: st === 'Operational', attrs: 'data-d="card" data-p="' + p.idx + '" data-key="' + k + '" data-i="' + i + '"' }); }).join('') +
        UI.ftChip(p.idx, k, b.fts, act) + UI.ftChip(p.idx, k, b.isoFts, act, 'isotope') + (home ? UI.ftChip(p.idx, 'leo', p.aquas, act) + (HF.app.G.isobank ? UI.ftChip(p.idx, 'leo', p.stacks.leo.isoFts || 0, act, 'isotope') : '') : '') + '</div>' +
        UI.bernalAbilityLine(k) +
        '<div class="ds-btns">' + (moving ? '' : '<button class="btn xs" data-d="unanchor" data-key="' + k + '" data-tip="Free action: take the dome off so this Bernal can move again (a Home Bernal loses the Bank and all Home benefits)">Unanchor…</button>' +
          (home && build.ok ? '<button class="btn xs" data-d="build-bernal" data-tip="Move a Bernal card from your Hand into a new Bernal Stack here for 10 Aquas">🛠 Construct Bernal (10)</button>' : '')) + '</div></section>';
    },

    /** Operational thrust triangles, strongest first (max 3). */
    /** The current player's engines (built ones and supportless cards). */
    engines(G, craft) { return HF.movement.engines(G, craft); },

    /** Engines that can fire now, strongest first (max 3), as their activation previews. */
    thrusters(G, craft) {
      return Dock.engines(G, craft).filter(e => e.plan.ok).map(e => Object.assign({}, e.plan, { engineName: e.name, engineId: e.id }))
        .sort((a, b) => b.net - a.net).slice(0, 3);
    },

    bestThrust(G) { return Dock.thrusters(G)[0] || null; },

    onClick(e) {
      const b = e.target.closest('[data-d]');
      if (!b) return;
      const d = b.dataset.d;
      const App = HF.app;
      if (!['toggle', 'strip', 'goto', 'mat', 'hand'].includes(d) && App.refuseOthers()) return; // another player's Turn: only looking
      if (d === 'toggle') Dock.toggle();
      if (d === 'strip') { const sh = App.settings.stripHidden = App.settings.stripHidden || {}; sh[b.dataset.key] = !sh[b.dataset.key]; App.saveSettings(); App.render(); }
      if (d === 'goto') UI.board.focus(b.dataset.node, b.dataset.fk);
      if (d === 'move') UI.dialogs.movePrep();
      if (d === 'move-freighter') UI.dialogs.moveFreighter();
      if (d === 'move-bernal') UI.dialogs.movePrep(b.dataset.key);
      if (d === 'unanchor') UI.dialogs.unanchor(b.dataset.key);
      if (d === 'build-bernal') UI.dialogs.buildBernal();
      if (d === 'load-bernal') UI.dialogs.loadFuel(b.dataset.key);
      if (d === 'engines-bernal') UI.dialogs.engineBuilder(false, b.dataset.key);
      if (d === 'move-cube') UI.dialogs.moveFreighter(b.dataset.key);
      if (d === 'swap-big-cube') UI.dialogs.swapBigCube();
      if (d === 'load') UI.dialogs.loadFuel();
      if (d === 'jettison') UI.dialogs.jettisonFuel();
      if (d === 'unload') UI.dialogs.fuelToFt();
      if (d === 'jettison-bernal') UI.dialogs.jettisonFuel(b.dataset.key);
      if (d === 'engines') UI.dialogs.engineBuilder(false);
      if (d === 'mat') UI.playmat.open();
      if (d === 'hand') { App.ui.tab = 'hand'; App.render(); }
      if (d === 'card') UI.dialogs.cardActions(+b.dataset.p, b.dataset.key, +b.dataset.i);
    }
  };

  /* ------------------------------------------------------------------
   * Drag and drop of stack cards and FT chips (dock + playmat).
   * ------------------------------------------------------------------ */
  const DnD = {
    src: null,

    bind(root) {
      // Jettison Fuel (G1f) by hand: drag the Wet Mass chit left along the black line; the jettison dialog opens with the steps chosen.
      root.addEventListener('pointerdown', e => {
        const chit = e.target.closest('.fs-chit.jet');
        if (!chit || e.button !== 0) return;
        const svg = chit.closest('svg.fs-orig'), zone = chit.closest('[data-key]');
        const G = HF.app.G;
        const st = zone && G.players[G.current].stacks[zone.dataset.key];
        if (!svg || !st || !st.fuel || G.move || G.pending || G.gameOver || HF.app.othersTurn()) return;
        e.preventDefault();
        UI.tip(null);
        const min = FS.massToStep(st.fuel.dry), wet = st.fuel.wet;
        const [x0, y0] = UI.fuelStepXY(wet);
        const label = document.createElementNS('http://www.w3.org/2000/svg', 'text');
        label.setAttribute('class', 'fs-jet-txt');
        svg.appendChild(label);
        chit.classList.add('dragging');
        let to = wet;
        const move = ev => {
          to = UI.fuelStepAt(svg, ev.clientX, ev.clientY, min, wet);
          const [x, y] = UI.fuelStepXY(to);
          chit.setAttribute('transform', 'translate(' + (x - x0).toFixed(1) + ' ' + (y - y0).toFixed(1) + ')');
          label.setAttribute('x', x.toFixed(1));
          label.setAttribute('y', (y - 34).toFixed(1));
          label.textContent = to < wet ? '−' + (wet - to) : '';
        };
        const up = () => {
          window.removeEventListener('pointermove', move);
          window.removeEventListener('pointerup', up);
          window.removeEventListener('pointercancel', up);
          chit.classList.remove('dragging');
          chit.removeAttribute('transform');
          label.remove();
          if (to < wet) UI.dialogs.jettisonFuel(zone.dataset.key, wet - to);
        };
        window.addEventListener('pointermove', move);
        window.addEventListener('pointerup', up);
        window.addEventListener('pointercancel', up);
      });
      root.addEventListener('dragstart', e => {
        const c = e.target.closest('.dnd-card, .dnd-ft, .dnd-hand');
        if (!c) return;
        const G = HF.app.G;
        if (+c.dataset.p !== G.current || G.move || G.pending || G.gameOver || HF.app.othersTurn()) { e.preventDefault(); return; }
        DnD.src = c.classList.contains('dnd-hand') ? { hand: true, i: +c.dataset.hi }
          : { key: c.dataset.key, i: c.dataset.i != null ? +c.dataset.i : null, n: c.dataset.n != null ? +c.dataset.n : 0, ft: c.classList.contains('dnd-ft'), grade: c.dataset.g || 'water' };
        e.dataTransfer.effectAllowed = 'move';
        try { e.dataTransfer.setData('text/plain', 'hf4a'); } catch (err) { /* IE */ }
        c.classList.add('dragging');
        DnD.mark(true);
        UI.tip(null);
      });
      root.addEventListener('dragend', e => {
        const c = e.target.closest('.dnd-card, .dnd-ft, .dnd-hand');
        if (c) c.classList.remove('dragging');
        DnD.mark(false);
        DnD.src = null;
      });
      root.addEventListener('dragover', e => {
        const z = e.target.closest('.dnd-zone');
        if (!z || !DnD.src || z.classList.contains('drop-no')) return;
        e.preventDefault();
        e.dataTransfer.dropEffect = 'move';
        root.querySelectorAll('.drop-hover').forEach(x => x.classList.remove('drop-hover'));
        z.classList.add('drop-hover');
      });
      root.addEventListener('dragleave', e => {
        const z = e.target.closest('.dnd-zone');
        if (z && !z.contains(e.relatedTarget)) z.classList.remove('drop-hover');
      });
      root.addEventListener('drop', e => {
        const z = e.target.closest('.dnd-zone');
        if (!z || !DnD.src) return;
        e.preventDefault();
        const src = DnD.src;
        DnD.mark(false);
        DnD.src = null;
        DnD.drop(src, z.dataset.key, !!z.dataset.fuel && !!e.target.closest('.ds-gauge'));
      });
    },

    /** Can the dragged source go into drop zone z? */
    zoneOk(z) {
      const G = HF.app.G;
      const p = G.players[G.current];
      const src = DnD.src;
      const k = z.dataset.key;
      const av = UI.panels.opAvailability(G);
      if (src.hand) {
        if (k === 'leo') return av.boost.ok;
        if (k === 'sell') return av.freeMarket.ok;
        return k === 'discard';
      }
      if (k === 'discard' || k === 'sell') return false;
      const from = src.ft ? S.ftNode(p, src.key) : S.stackNode(p, src.key); // Aquas are in the Bank at the Home Bernal (2B3a)
      if (k === 'hand') return !src.ft && !p.stacks[src.key].cards[src.i].crew;
      if (z.dataset.only === 'ft' && !src.ft) return false;
      if (src.ft && src.grade === 'isotope' && k === 'leo') return false; // gold FTs are not Aquas
      if (z.dataset.fuel && src.ft && S.isFueled(k) && p.stacks[k] && S.ftNode(p, k) === from) return true;
      if (S.isBernal(k) && !p.stacks[k]) { // only a Bernal card creates a Bernal Stack (2B1)
        const c = !src.ft && p.stacks[src.key].cards[src.i];
        if (!c || c.crew || HF.cards.deckOf(c.id) !== 'bernal') return false;
      }
      if (k === 'freighter' && !p.stacks.freighter) { // only the Freighter card creates a Freighter Stack (1B2)
        const c = !src.ft && p.stacks[src.key].cards[src.i];
        if (!c || c.crew || HF.cards.deckOf(c.id) !== 'freighter') return false;
      }
      const to = p.stacks[k] ? (src.ft ? S.ftNode(p, k) : S.stackNode(p, k)) : from;
      return k !== src.key && to === from && !(k === 'leo' && from !== (src.ft ? S.bankNode(p) : MAP.LEO));
    },

    /** Highlight drop zones: colocated stacks, empty slots, and the hand targets. */
    mark(on) {
      document.querySelectorAll('.dnd-zone').forEach(z => {
        z.classList.remove('drop-ok', 'drop-no', 'drop-hover');
        if (!on || !DnD.src) return;
        z.classList.add(DnD.zoneOk(z) ? 'drop-ok' : 'drop-no');
      });
    },

    drop(src, to, asFuel) {
      const App = HF.app;
      const A = HF.actions;
      const G = App.G;
      const p = G.players[G.current];
      if (src.hand) {
        const id = p.hand[src.i];
        const name = esc(HF.cards.front(id).name);
        if (to === 'leo') {
          if (HF.cards.entersViaEt(id)) return UI.toast(HF.cards.front(id).name + ' enters the map only via ET production, not by Boost.', 'bad');
          return UI.dialogs.op_boost([src.i]);
        }
        if (to === 'sell') return UI.confirm('Free Market', '<p class="eb-chip">' + UI.cardThumb({ id, side: HF.cards.frontKey(id) }, {}) + ' Sell <b>' + name + '</b> for 3 Aquas? This is your Operation for the turn.</p>', 'Sell', () => App.act(g => HF.ops.sellHand(g, src.i)));
        if (to === 'discard') return UI.confirm('Discard', '<p class="eb-chip">' + UI.cardThumb({ id, side: HF.cards.frontKey(id) }, {}) + ' Discard <b>' + name + '</b> to the bottom of its deck (free action)?</p>', 'Discard', () => App.act(g => A.discardHand(g, src.i)), 'danger');
        return;
      }
      if (to === 'hand') {
        const c = p.stacks[src.key].cards[src.i];
        return UI.confirm('Decommission to Hand', '<p class="eb-chip">' + UI.cardThumb(c, {}) + ' Take <b>' + esc(HF.cards.stats(c).name) + '</b> out of ' + S.STACK_NAME[src.key] + ' back into your Hand (voluntary decommission)?</p>',
          'Decommission', () => App.act(g => A.voluntaryDecommission(g, src.key, src.i)), 'danger');
      }
      if (src.ft) {
        const gold = src.grade === 'isotope';
        const max = gold ? S.stackIsoFts(p, src.key) : S.stackFts(p, src.key);
        const what = gold ? 'isotope FTs' : (src.key === 'leo' ? 'Aquas' : 'FTs');
        if (asFuel && S.isFueled(to)) {
          const bern = S.isBernal(to); // a Bernal is a dirt rocket (Module 2): everything loaded becomes dirt Fuel
          const mixes = r => !bern && r.fuel && FS.fuelSteps(r.fuel) > 0 && r.fuel.grade && r.fuel.grade !== src.grade && (gold || r.fuel.grade === 'isotope');
          const rk = p.stacks[to];
          return UI.askNumber('Load fuel', '<p>Load ' + what + ' from ' + S.STACK_NAME[src.key] + ' into ' + S.STACK_NAME[to] + ' as Wet Mass Fuel' + (bern ? ' (dirt Fuel)' : gold ? ' (gold, isotope grade)' : '') + '.</p>' +
            (mixes(rk) ? '<p class="warn">Your Fuel is ' + HF.cards.gradeName(rk.fuel.grade).toLowerCase() + ' grade: mixing makes all of it the lower grade.</p>' : ''), 1, max, Math.min(max, 3), 'Load',
            n => App.act(g => (src.key === to ? A.ftToFuel(g, n, src.grade, bern ? to : null) : A.loadFuel(g, src.key, n, src.grade, bern ? to : null))));
        }
        if (to === src.key) return;
        return UI.askNumber('Move FTs', '<p>Move ' + what + ' from ' + S.STACK_NAME[src.key] + ' to ' + S.STACK_NAME[to] + ' as cargo.</p>' +
          (S.isFueled(to) && p.stacks[to] ? '<p class="muted small">Cargo has Mass: each FT moves both the Dry and the Wet Mass chit one Mass right (G1a). To load them as Fuel instead, drop them on the Fuel Strip.</p>' : ''), 1, max, max, 'Move',
          n => App.act(g => (gold ? A.transfer(g, src.key, to, [], 0, n) : A.transfer(g, src.key, to, [], n))));
      }
      if (to === src.key) return;
      App.act(g => A.transfer(g, src.key, to, [src.i], 0));
    }
  };

  UI.dock = Dock;
  UI.dnd = DnD;
})(window.HF = window.HF || {});
