/* Right-hand side panel: Turn, Hand, Patents, Players, Log, Help tabs; the Mat button opens the playmat. */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const MAP = HF.map;
  const O = HF.ops;
  const esc = HF.escape;
  const FS = HF.FS;

  const TABS = [
    ['turn', 'Turn', '▶'], ['mat', 'Mat', '🛰'], ['hand', 'Hand', '🂠'], ['patents', 'Patents', '🔬'], ['players', 'Players', '👥'], ['assembly', 'Assembly', '🏛'], ['contracts', 'Contracts', '📑'], ['log', 'Log', '📜'], ['help', 'Help', '❔']
  ];
  /** The tabs of this game: the Assembly tab only with Module 0, the Contracts tab with Module 4. */
  const tabsOf = G => TABS.filter(t => (t[0] !== 'assembly' || S.hasModule(G, 'm0')) && (t[0] !== 'contracts' || S.hasModule(G, 'm4')));
  /** Hand cards that count against the academia limit: a contract is no patent (Module 4). */
  const patentHand = p => p.hand.filter(id => !HF.cards.isContract(id)).length;

  /** Expansion modules a game can use, by id (G.config.modules). */
  const MODULE_NAMES = { m0: 'Module 0 – Politics', m1: 'Module 1 – Terawatt', m2: 'Module 2 – Colonization', m4: 'Module 4 – Exodus' };

  const P = {
    render(G) {
      const root = document.getElementById('side');
      if (!root) return;
      const ui = HF.app.ui;
      const cur = G.players[G.current];
      const tabs = '<nav class="tabs">' + tabsOf(G).map(([k, l, ic], i) => {
        let badge = '';
        if (k === 'hand') badge = '<span class="tab-badge">' + cur.hand.length + '</span>';
        if (k === 'contracts' && (HF.contracts.view() || {}).step && HF.contracts.view().step.ok && G.turn.op === 'fundraise') badge = '<span class="tab-badge" data-tip="A contract auction is open">🔨</span>';
        const title = k === 'mat' ? 'Your playmat (' + (i + 1) + ' / P)' : l + ' (' + (i + 1) + ')';
        return '<button class="tab' + (ui.tab === k ? ' on' : '') + '" data-act="tab" data-tab="' + k + '" title="' + title + '"><span class="tab-ic">' + ic + '</span>' + l + badge + '</button>';
      }).join('') + '</nav>';
      let body = '';
      if (ui.tab === 'mat' || typeof P[ui.tab] !== 'function' || !tabsOf(G).some(t => t[0] === ui.tab)) ui.tab = 'turn';
      try {
        body = P[ui.tab](G);
      } catch (ex) { console.error(ex); body = '<p class="err">Render error: ' + esc(ex.message) + '</p>'; }
      root.innerHTML = tabs + '<div class="tab-body">' + body + '</div>';
    },

    /** Module 0: the Political Assembly (placard, delegates, Active Law). */
    assembly(G) { return UI.assembly.tab(G); },

    /** Module 4: the contract decks, the Sunspot Cycle with the timepieces, the contracts and enterprises. */
    contracts(G) { return UI.contracts.tab(G); },

    tabs: tabsOf,

    /** The War of Independence: who is an Independent and who a Loyalist, and what it means for the player whose Turn it is. */
    warLine(G, p) {
      if (!G.war) return '';
      const ind = G.war.independents.includes(p.idx);
      const names = G.war.independents.map(i => G.players[i].name).join(', ');
      return '<div class="th-priv anarchy war" data-tip="' + esc('War of Independence since year ' + G.war.since + '. Independents: ' + names + '. No Earth Operations (Income / Fundraise, Free Market, Boost, Delivery); research auctions are free war grants; ' +
        'everybody is Felonious; no FINAO, glory parades or Laws; ' + (ind ? 'Independents unanchor their Home Bernal and may homestead, but not lobby.' : 'Loyalists lose their Home Bernal profits, may lobby (free) but not homestead.') + ' It ends when the Sunspot Cube leaves this season.') + '">⚔ War of Independence: you are ' + (ind ? 'an Independent' : 'a Loyalist') + '</div>';
    },

    /** Futures: the orange stars of a player (the original star piece), with the Future names in the tooltip. */
    starsHtml(G, p) {
      const n = (p.stars || []).length;
      const names = (p.stars || []).map(s => s.future).join(', ');
      return '<span class="fut-stars" data-tip="' + esc(n ? 'Orange stars (Futures): ' + names : 'No orange stars yet (Futures)') + '">' + UI.gfx.icon('star-orange.png', '★', 'gico star-ico') + ' ' + n + '</span>';
    },

    /** Module 0 (I7f, O2a): what the cubes of a player are used for. */
    cubeTip(G, p) {
      const S0 = HF.state;
      const f = S0.counts(G, p.idx).factories;
      const d = Object.values(G.assembly.delegates).reduce((s, a) => s + a[p.idx], 0);
      return 'Cubes in use out of 7: Factory cubes (' + f + ' on Claims, plus Mobile Factories), delegates (' + d + ')' + (p.idx === G.firstPlayer ? ' and the Sunspot Cube you hold as 1st Player' : '') + '. No free cube: discard a delegate or a Factory first.';
    },

    /* ---------------- Turn ---------------- */
    turn(G) {
      if (G.gameOver) return P.finished(G);
      const p = G.players[G.current];
      const sc = HF.events.score(G, p.idx);
      const priv = HF_RULES.privileges[p.privilege];
      let h = '<section class="turn-head" style="--pc:' + S.color(p) + '">' +
        '<div class="th-name">' + UI.gfx.logoHtml(p, 28) + ' <b>' + esc(p.name) + '</b> <span class="muted">' + esc(p.faction) + '</span></div>' +
        '<div class="th-priv' + (G.anarchy || S.privilegeLock(G, p) ? ' struck locked' : '') + '" data-tip="' + esc(priv.text + (S.privilegeLock(G, p) ? ' - ' + S.privilegeLock(G, p) : '')) + '">✦ ' + esc(priv.name) + '</div>' +
        (S.privilegeLock(G, p) && !G.anarchy ? '<div class="lock-note">🔒 ' + esc(S.privilegeLock(G, p)) + '</div>' : '') +
        (G.emancipated ? '<div class="lock-note" data-tip="The Colonist queue ran out: every Robot is a Human for all purposes and never enters a Hand (2A6b)">⚙ Robots emancipated</div>' : '') +
        (G.anarchy ? '<div class="th-priv anarchy" data-tip="Anarchy: privileges replaced by Felonious until season blue ends">☠ Anarchy: Felonious</div>' : '') +
        '<div class="th-stats"><span data-tip="Aquas (water in LEO = money)"><i class="aqua"></i> ' + p.aquas + '</span>' +
        (p.isoStd ? '<span class="iso-std" data-tip="' + esc(P.isoTip(p)) + '">' + UI.goldBead() + ' ' + esc(P.isoName(p)) + '</span>' : '') +
        '<span data-tip="Hand cards (academia limit: auctions need fewer than 4' + (G.contracts ? '; contracts do not count' : '') + ')">🂠 ' + patentHand(p) + '</span>' +
        (G.config.futures ? P.starsHtml(G, p) : '') +
        (G.assembly ? '<span data-tip="' + esc(P.cubeTip(G, p)) + '">' + UI.smallCube(S.color(p), 14) + ' ' + (((HF.politics.view() || {}).cubesInUse || [])[p.idx] || 0) + ' / 7</span>' : '') +
        (S.hasModule(G, 'm2') ? '<span data-tip="Colonists in play / allowed by your Anchored Bernals (1 each, 2 when promoted); exomigration brings the next Human by itself">👥 ' + S.colonistInfo(G, p).count + ' / ' + S.colonistInfo(G, p).limit + '</span>' + UI.colonists.pill(G, p) + UI.augment.line(G, p) : '') + UI.isobank.pill(G, p) +
        '<span data-tip="Current victory points">★ ' + sc.total + ' VP</span></div></section>';
      h += P.warLine(G, p);
      h += UI.assembly.lawLine(G);
      if (G.contracts) h += UI.contracts.turnLine(G, p);
      if (G.config.futures && HF.futures.effects(p.idx).length) h += '<div class="th-law extra" data-tip="' + esc(HF.futures.effects(p.idx).join('<br>')) + '">' + UI.gfx.icon('star-orange.png', '★', 'gico star-ico') + ' Future effects: ' + HF.futures.effects(p.idx).map(esc).join(' · ') + '</div>';
      if (G.config.futures && !G.quickStart) h += UI.futures.section(G);
      h += UI.assist.html(G);
      if (G.quickStart) return h + P.quickStart(G) + P.recentLog(G);

      // Movement
      const r = p.stacks.rocket;
      let mv;
      if (G.move) mv = '<span class="state live">moving…</span>';
      else if (G.turn.moved) mv = '<span class="state done">✓ moved</span>';
      else if (!r) mv = '<span class="state na">no Rocket</span>';
      else mv = '<button class="btn primary sm" data-act="move-prep">Move Rocket ▸</button>';
      h += '<section class="step"><div class="step-h"><span class="step-n">1</span> Movement <small>once per turn</small>' + mv + '</div>';
      if (r) h += '<div class="step-sub">Rocket at <a data-act="goto" data-fk="' + p.idx + ':rocket" data-node="' + r.node + '">' + esc(MAP.name(r.node)) + '</a> · ' + UI.fuelSummary(r.fuel) + '</div>';
      else h += '<div class="step-sub">Create a Rocket by dragging cards out of LEO in the dock or the playmat (a card dropped on the empty Rocket slot starts it).</div>';
      // Module 1: the Freighter Stack moves on its own, once per Turn, with no Fuel (1B4, H1b).
      const fr = p.stacks.freighter;
      if (fr) {
        const fp = HF.movement.freighterPlan(G);
        const fmoved = (G.turn.movedCraft || []).includes('freighter');
        h += '<div class="step-sub fr-row">' + UI.bigCube(S.color(p), 16) + ' Freighter Stack at <a data-act="goto" data-fk="' + p.idx + ':freighter" data-node="' + fr.node + '">' + esc(MAP.name(fr.node)) + '</a>' +
          (fp ? ' · net thrust <b>' + fp.net + '</b>' + (fp.pivots ? ' · ' + fp.pivots + '✦' : '') : '') + ' ' +
          (G.move ? (G.move.craft === 'freighter' ? '<span class="state live">moving…</span>' : '')
            : fmoved ? '<span class="state done">✓ moved</span>'
            : fp && !fp.ok ? '<span class="state na" data-tip="' + esc(fp.reason) + '">cannot move</span>'
            : '<button class="btn primary sm" data-act="move-freighter" data-tip="Move the Freighter Stack: one Burn, two when pushed by a Powersat; no Fuel">Move Freighter ▸</button>') + '</div>';
      }
      // Module 4 (4D3): the desperation starship flies on the commander's Turn, once, with no Fuel.
      const sv = (HF.app.V || {}).starship;
      if (sv && sv.launched && sv.phase === 'flying' && sv.commander === p.idx) {
        const smoved = (G.turn.movedCraft || []).includes('starship');
        h += '<div class="step-sub fr-row">🚀 Starship at <a data-act="goto" data-node="' + sv.node + '">' + esc(sv.name) + '</a> · net thrust 1 (2 with afterburn) ' +
          (G.move ? (G.move.craft === 'starship' ? '<span class="state live">moving…</span>' : '')
            : smoved ? '<span class="state done">✓ moved</span>'
            : '<button class="btn primary sm" data-ss="fly" data-tip="Net thrust 1, one burn, 3 Bonus Pivots, no Fuel; it never lands. A Hazard Roll can be skipped by paying 1 Isotope at a Bank.">Fly starship ▸</button> ' +
              '<button class="btn sm" data-ss="fly-ab"' + ((G.isobank.vaults[p.idx] || 0) >= 1 ? '' : ' disabled') + ' data-tip="Afterburn: net thrust 2 for 1 Isotope of your isovault (expended)">with afterburn ▸</button>') + '</div>';
      }
      // Module 2 (2B2): each Bernal Stack moves like a Rocket on its own Fuel Strip, but only ONE Bernal Stack per Turn (2B2d).
      for (const bk of S.BERNALS) {
        const b = p.stacks[bk];
        if (!b) continue;
        const bmoved = (G.turn.movedCraft || []).includes(bk);
        const other = G.turn.bernal && G.turn.bernal !== bk;
        const bv = HF.movement.bernals()[bk];
        const can = bv && bv.engines.some(e => e.plan.ok);
        h += '<div class="step-sub fr-row">' + UI.bernal(bk, S.color(p), 18) + ' ' + S.STACK_NAME[bk] + ' at <a data-act="goto" data-fk="' + p.idx + ':' + bk + '" data-node="' + b.node + '">' + esc(MAP.name(b.node)) + '</a> · ' + UI.fuelSummary(b.fuel) + ' ' +
          (G.move ? (G.move.craft === bk ? '<span class="state live">moving…</span>' : '')
            : bmoved ? '<span class="state done">✓ moved</span>'
            : other ? '<span class="state na" data-tip="Only one Bernal Stack may be used per Turn (2B2d)">other Bernal used</span>'
            : !can ? '<span class="state na" data-tip="No engine of this Bernal can fire: it needs its generator and Fuel">cannot move</span>'
            : '<button class="btn primary sm" data-act="move-bernal" data-key="' + bk + '" data-tip="Move this Bernal Stack like a Rocket (one Bernal Stack per Turn)">Move Bernal ▸</button>') + '</div>';
      }
      // Module 1 (1B6): once the Freighter is promoted every small cube is a Mobile Factory that moves like it, once per Turn, in any order.
      const cubes = HF.movement.mobileCubes();
      if (cubes.length) {
        h += '<div class="step-sub cube-rows" data-tip="Your cubes are Mobile Factories: each moves like the promoted Freighter, once per Turn, in any order. A cube is a Factory only on top of your own Claim disk.">' +
          cubes.map(c => '<div class="fr-row">' + UI.smallCube(S.color(p), 15) + ' ' + (c.onClaim ? 'Factory' : 'Mobile Factory') + ' at <a data-act="goto"' + (c.onClaim ? '' : ' data-fk="' + p.idx + ':' + c.key + '"') + ' data-node="' + c.node + '">' + esc(MAP.name(c.node)) + '</a> ' +
            (G.move ? (G.move.craft === c.key ? '<span class="state live">moving…</span>' : '')
              : c.moved ? '<span class="state done">✓ moved</span>'
              : !c.ok ? '<span class="state na" data-tip="' + esc(c.why || '') + '">cannot move</span>'
              : '<button class="btn primary sm" data-act="move-cube" data-key="' + c.key + '" data-tip="Move this cube: like the Freighter, no Fuel">Move ▸</button>') + '</div>').join('') + '</div>';
      }
      h += '</section>';

      // Operation
      h += '<section class="step"><div class="step-h"><span class="step-n">2</span> Operation <small>one per turn</small>' +
        (G.turn.op ? '<span class="state done">✓ ' + esc(HF_RULES.operations.find(o => o.id === G.turn.op).name) + '</span>' : '') + '</div>';
      if (!G.turn.op) {
        const av = P.opAvailability(G);
        h += '<div class="op-grid">' + HF_RULES.operations.filter(o => (!(o.card || o.module) && (o.id !== 'income' || ((HF.app.V && HF.app.V.ops) || {}).income)) || ((HF.app.V && HF.app.V.ops) || {})[o.id]).map(o => {
          const a = av[o.id];
          // Research stays clickable when not possible: it opens the decks to look at, nothing can be bought.
          return '<button class="op-btn' + (a.ok ? '' : o.id === 'auction' ? ' peek' : ' off') + '" data-act="op" data-op="' + o.id + '" data-tip="' + esc('<b>' + o.name + '</b><br>' + o.text + (a.ok ? '' : '<br><i>' + a.why + '</i>')) + '">' +
            '<span class="op-ic">' + P.opIcon(o.id) + '</span><span>' + o.name + '</span></button>';
        }).join('') + '</div>';
      }
      h += UI.contracts.turnStep(G);
      h += '</section>';

      // Free actions
      h += '<section class="step"><div class="step-h"><span class="step-n">∞</span> Free actions <small>any time outside move/op</small></div>';
      h += '<div class="free-grid">' + P.freeActions(G).map(f =>
        '<button class="btn sm' + (f.ok ? '' : ' off') + '" data-act="' + f.act + '"' + (f.data || '') + ' data-tip="' + esc(f.tip + (f.ok ? '' : '<br><i>' + (f.why || '') + '</i>')) + '">' + f.label + '</button>').join('') + '</div></section>';

      const probs = HF.events.endTurnProblems(G);
      h += '<button class="btn end-turn' + (probs.length ? ' off' : '') + '" data-act="end-turn" data-tip="' + esc(probs.join(' ') || 'Pass to the next player') + '">End turn ▸ ' +
        (S.nextPlayer(G) != null ? esc(G.players[S.nextPlayer(G)].name) : 'end of year ' + G.year) + '</button>';
      h += P.recentLog(G);
      return h;
    },

    /** Quick Start (Appendix V1): the draft Turn - take a deck's top card - or the bonus round - sell Hand cards for 1 Aqua each. */
    quickStart(G) {
      const p = G.players[G.current];
      const front = id => UI.cardThumb({ id, side: HF.cards.frontKey(id) }, { cls: 'boost-thumb' });
      if (G.quickStart === 'draft') {
        const decks = HF.cards.decksIn(G);
        const open = decks.filter(d => !HF.qs.draftBlock(d));
        return '<section class="step qs"><div class="step-h">⚡ Quick Start draft <small>year ' + G.year + ' of 12</small></div>' +
          '<div class="step-sub">Take the top card of any patent deck into your Hand: no bonus supports, no academia hand limit. Your Turn then ends. Nothing else happens in the first Solar Cycle.</div>' +
          '<div class="qs-decks">' + decks.map(d => {
            const deck = G.decks[d], info = HF.cards.DECK_INFO[d], why = HF.qs.draftBlock(d);
            return '<div class="qs-deck' + (why ? ' off' : '') + '"><div class="deck-h" style="--deck:' + info.color + '">' + info.name + ' <span class="muted">' + deck.length + '</span></div>' +
              (deck.length ? front(deck[0]) : '<p class="muted">Empty</p>') +
              '<button class="btn xs primary' + (why ? ' off' : '') + '" data-act="qs-draft" data-deck="' + d + '"' + (why ? ' data-tip="' + esc(why) + '"' : '') + '>Take</button></div>';
          }).join('') + '</div>' +
          (open.length ? '' : '<button class="btn end-turn" data-act="qs-pass">No card can be taken: pass ▸</button>') + '</section>';
      }
      const next = S.nextPlayer(G);
      return '<section class="step qs"><div class="step-h">💰 Quick Start bonus round</div>' +
        '<div class="step-sub">Sell any of your Hand cards for <b>1 Aqua</b> each; they go to the bottom of their decks. Then end your bonus round.</div>' +
        (p.hand.length ? '<div class="qs-decks">' + p.hand.map((id, i) => {
          const why = HF.qs.sellBlock(i);
          return '<div class="qs-deck' + (why ? ' off' : '') + '">' + front(id) +
            '<button class="btn xs primary' + (why ? ' off' : '') + '" data-act="qs-sell" data-i="' + i + '"' + (why ? ' data-tip="' + esc(why) + '"' : '') + '>Sell · 1 Aqua</button></div>';
        }).join('') + '</div>' : '<p class="muted">No Hand cards.</p>') +
        '<button class="btn end-turn" data-act="qs-done" data-tip="' + esc(next != null ? 'The next player sells' : 'The first Seniority Disk is discarded and the game goes on as normal') + '">Done selling ▸ ' +
        (next != null ? esc(G.players[next].name) : 'start the game') + '</button></section>';
    },

    finished(G) {
      const go = G.gameOver;
      return '<section class="step"><div class="step-h">🏆 Game over</div><p>' + esc(G.players[go.ranking[0]].name) + ' wins with <b>' +
        go.scores[go.ranking[0]].total + ' VP</b>.</p><ol>' + go.ranking.map(pi => '<li>' + UI.pname(G.players[pi]) + ' — ' + go.scores[pi].total + ' VP</li>').join('') +
        '</ol><div class="btn-row"><button class="btn primary sm" data-act="final-scores">Final scores</button><button class="btn sm" data-act="new-game">New game</button></div></section>' +
        P.recentLog(G);
    },

    opIcon(id) {
      return { income: '💧', fundraise: '🏛', auction: '🔨', freeMarket: '💱', boost: '🚀', refuel: '⛽', prospect: '⛏',
        industrialize: '🏭', etProduction: '⚙', delivery: '📦', mineRevival: '🐜', promote: '🟣', epicHazard: '🗼', anchor: '⚓', dirtsideAscent: '⬆', homestead: '🏠', nanofacture: '🧬', implant: '🧬' }[id];
    },

    /** The nine Operations with the reason when one is not possible - decided by the server (view.ops). */
    opAvailability() {
      const ops = (HF.app.V && HF.app.V.ops) || {};
      const res = {};
      for (const o of HF_RULES.operations) res[o.id] = ops[o.id] || { ok: false, why: 'Not available.' };
      return res;
    },

    /** Contextual free actions (G); whether each is possible comes from the server (view.free). */
    freeActions(G) {
      const p = G.players[G.current];
      const free = (HF.app.V && HF.app.V.free) || {};
      const av = (id) => free[id] || { ok: false, why: 'Not available.' };
      const list = [];
      const add = (act, label, tip, a, data) => list.push({ act, label, tip, ok: a.ok, why: a.why, data });
      add('tab', 'Cargo & fuel…', 'Transfer cards/FTs, load fuel, internal tankage, jettison (playmat).', { ok: true }, ' data-tab="mat"');
      add('dirt-refuel', 'Dirt refuel', 'On a Site with a Factory or an Operational ISRU card, refuel an activated dirt thruster.', av('dirtRefuel'));
      if (free.mooncable) add('mooncable', 'Mooncable', HF_RULES.privileges.mooncable.text, free.mooncable);
      add('load-glory', '★ Take glory', 'A Human landing on a never-visited Site may take that zone\'s glory chit.', av('loadGlory'));
      if (G.assembly) {
        const pv = HF.politics.view() || {};
        add('lobby', '🏛 Lobby', 'Pay 1 Aqua and discard one of your delegates in an Ideology whose Law is not in force: that Law is in force for you for the rest of your Turn (once per Turn).', { ok: !pv.lobbyBlock, why: pv.lobbyBlock });
      }
      if (G.assembly) add('discard-delegate', '🏛 Discard delegate', 'Discard one of your delegates from the assembly (frees a cube); a vote tally follows.', { ok: Object.values(G.assembly.delegates).some(a => a[p.idx] > 0), why: 'You have no delegates.' });
      add('build-colony', '⌂ Build colony', 'Decommission your Crew or a Human Colonist at your Factory to place a Colony dome (G3a).', av('buildColony'));
      if (free.claimJump) {
        add('claim-jump', '☠ Claim jump', 'Felony: replace an opponent\'s Claim where your Crew stands (no Factory, no defending Human).', free.claimJump);
      }
      if (free.murder) add('murder', '☠ Murder/Suicide', 'Felony, once per Turn: decommission your Crew (it returns to your LEO stack; a glory chit it carries scores its low side), or an opponent\'s Crew riding in your stack.', av('murder'));
      if (G.contracts) {
        const cv = HF.contracts.view() || {};
        if ((cv.transport || []).length) add('transport', '🚚 Transport', 'A fulfilled contract: move cargo between two of your stacks joined by a buggy road or a Dirtside and its Bernal (one destination a Turn).', { ok: true });
        if (cv.airEater) add('air-eater', '🌪 Air-eater', 'The Refueling Trawler: an Air-eater refuel as a free action, once a Turn.', cv.airEater);
      }
      if (S.hasModule(G, 'm4')) { // Module 4: promoted spaceborn Colonists with free actions
        if (G.isobank) add('isobank', '🥇 Isobank', 'The Isobank/Starship placard: the isovaults, the Blue/Gold exchange (once a Turn, free), deposits and withdrawals (4D1, 4D2).', { ok: true });
        if (UI.augment.freeAvailable()) add('implant-free', '🧬 Implant (free action)', 'A free source of an implant is available at one of your Colonists\' Spaces: Life Support Test Protocol, a Nanite Goo Future, a Drone Queen or a Colocated Industrialist.', { ok: true });
        if (HF.colonists.has(p, 'M4B264')) add('home-leo-transfer', '🧠 Shipbrain transfer', 'A promoted Shipbrain: cargo transfer between your Home Bernal and LEO, as a free action.', { ok: !!S.homeKey(p), why: 'You have no anchored Home Bernal.' });
        if (S.hasModule(G, 'm1') && HF.colonists.has(p, 'M4B261')) add('elevator-build', '🗼 Space Elevator (Space Jockeys)', 'A promoted Space Jockeys: constructing a Space Elevator (the Epic Hazard) is a free action.', { ok: HF.ops.epicOptions().length > 0, why: 'You have no cube at the end of a Space Elevator opposite an industrialized one (1B9).' });
      }
      // Module 2 (2B6, 2A7c): unanchoring, and constructing a Bernal at the Home Bernal for 10 Aquas.
      for (const bk of S.BERNALS) {
        if (free['unanchor:' + bk]) add('unanchor', '⚓ Unanchor: ' + S.STACK_NAME[bk], 'Take the dome off so this Bernal can move to a new anchorage (needs its supports again); optional free dirt Fuel. A Home Bernal loses the Bank and all Home benefits.', free['unanchor:' + bk], ' data-key="' + bk + '"');
      }
      if (free.buildBernal && S.hasModule(G, 'm2')) add('build-bernal', '🛠 Construct Bernal', 'With a Home Bernal: move a Bernal card from your Hand into a new Bernal Stack there for 10 Aquas (2A7c).', free.buildBernal);
      // Module 2 (2C1): the once-per-Turn free actions of Prospector and Industrialist Colonists.
      if (S.hasModule(G, 'm2')) {
        const prof = new Set();
        for (const uid of HF.ops.colonistFreeUnused()) for (const k of S.STACKS) for (const c of ((p.stacks[k] || {}).cards || [])) if (c.uid === uid) prof.add(HF.cards.stats(c).profession);
        if (prof.has('prospector')) {
          add('prospect-free', '⛏ Prospect (Prospector)', 'A Colocated Prospector prospects (or promotes) once per Turn as a free action, with its own ISRU platform or a Colocated card (2C1b).', { ok: HF.ops.prospectOptions().length > 0, why: 'No ISRU card with a Site to prospect.' });
          add('promote-free', '🟣 Promote (Prospector)', 'A Colocated Prospector promotes a card as a free action (2C1b).', { ok: HF.ops.promoteOptions().length > 0, why: 'Nothing can promote here.' });
        }
        if (prof.has('industrialist')) {
          add('industrialize-free', '🏭 Industrialize (Industrialist)', 'A Colocated Industrialist industrializes once per Turn as a free action (2C1c).', { ok: HF.ops.industrializeOptions().some(o => o.free), why: 'No Claim of yours with a robonaut and refinery here.' });
          if (S.hasModule(G, 'm1')) add('nanofacture-free', '🧬 Nanofacture (Industrialist)', 'A Colocated Industrialist nanofactures a Mobile Factory at your Anchored Bernal as a free action (1A7, 2C1c).', { ok: HF.ops.nanofactureOptions().some(o => o.free), why: 'Needs a promoted Freighter and an Operational robonaut and refinery at an Anchored Bernal (not the Home Bernal).' });
          add('anchor-free', '⚓ Anchor (Industrialist)', 'A Colocated Industrialist anchors a Bernal once per Turn as a free action (2C1c).', { ok: HF.ops.anchorOptions().some(o => o.ok), why: 'No Bernal can anchor now.' });
        }
      }
      if (free.jellybots) add('jellybots', '🏭 Industrialize (Jellybots)', 'JELLYBOTS (Solid Flame): industrializing on the Space of your Operational Solid Flame is a free action.', free.jellybots);
      if (G.contracts) for (const f of UI.contracts.freeActions(G)) list.push(f);
      for (const k of S.STACKS) {
        if (free['glitchRepair:' + k]) add('glitch-repair', 'Repair glitch: ' + S.STACK_NAME[k], 'A Human on the same Space removes the Glitch.', free['glitchRepair:' + k], ' data-key="' + k + '"');
      }
      if (free.futureHomestead) add('future-homestead', '🏠 Homestead (Future)', 'Your Aerostat / TNO Future: Homesteading as a free action, once per Turn.', free.futureHomestead);
      if (free.seti) add('seti', '✨ Seti: Inspiration + Homestead', 'Your Seti Future: one Inspiration (the top card of every deck goes to the bottom), then one Homesteading, as a free action once per Turn.', free.seti);
      if (free.swapBigCube && S.hasModule(G, 'm1') && HF.movement.mobileCubes().length) {
        add('swap-big-cube', '⇄ Swap big cube', 'While your promoted Freighter Stack carries nothing, swap its big cube with one of your small cubes on the map. Does not use the Freighter\'s move.', free.swapBigCube);
        add('cube-cargo', '📥 Cubes as Cargo', 'Load a Mobile Factory into a Colocated stack (it weighs what the Freighter card does) or set a carried one down.', { ok: true });
      }
      if (free.elevatorTransfer && HF.actions.elevators().length) {
        add('elevator-transfer', '🗼 Space Elevator', 'Cargo transfer (cards, FTs, Mobile Factories) between the two Spaces of a built Space Elevator - for a Factory owner at an end, or with their permission. Not a move.', free.elevatorTransfer);
      }
      if (G.config.heroism) {
        const lastYear = G.year >= G.config.cycles * 12;
        add('heroism', '🎖 Heroism vote', 'L c: nominate a player for a heroism chit (2 VP), any time before the last year.',
          { ok: !lastYear && Object.values(G.heroism).some(v => v === null), why: lastYear ? 'Not in the last year of the game.' : 'All heroism chits are awarded.' });
      }
      return list;
    },

    recentLog(G) {
      const items = G.log.slice(-6).reverse();
      return '<section class="recent"><div class="recent-h">Recent <a data-act="tab" data-tab="log">full log ▸</a></div>' + items.map(P.logLine(G)).join('') + '</section>';
    },

    logLine(G) {
      return e => {
        const p = e.player != null ? G.players[e.player] : null;
        return '<div class="log-line k-' + e.kind + '">' + (p ? UI.dot(p) : '<span class="pdot sys"></span>') + '<span class="ly">Y' + e.year + '</span> ' + esc(HF.noRefs(e.text)) + '</div>';
      };
    },

    /* ---------------- Hand ---------------- */
    hand(G) {
      const p = G.players[G.current];
      const ui = HF.app.ui;
      let h = '<div class="hand-tools"><span>' + esc(p.name) + ' holds <b>' + p.hand.length + '</b> card' + (p.hand.length === 1 ? '' : 's') +
        (patentHand(p) >= 4 && !S.academiaExempt(G, p) ? ' <span class="warn" data-tip="Academia hand limit' + (G.contracts ? ' (contracts do not count)' : '') + '">auction-locked</span>' : '') + '</span>' +
        '<label class="toggle"' + (p.hand.some(id => HF.cards.def(id).module) ? ' data-tip="Black-Side of a core card, Purple-Side of a Module 1 card"' : '') + '><input type="checkbox" data-act="hand-black" ' + (ui.handBlack ? 'checked' : '') + '> show ' + HF.cards.flipLabel(p.hand) + '</label></div>';
      if (!p.hand.length) return h + '<p class="hint">Your Hand is empty. Win patents in Research Auctions (Patents tab) - decommissioned cards also return here.</p>';
      h += '<div class="card-grid">' + p.hand.map((id, i) => {
        const s = ui.handBlack ? HF.cards.back(id) : HF.cards.front(id);
        const lock = HF.negotiation.tradeLock(G, id);
        if (HF.cards.isContract(id)) { // Module 4: a contract is no patent: it cannot be sold or discarded, and a default one lies horizontally
          const inf = ((HF.contracts.view() || {}).players || [])[p.idx];
          const c = inf && inf.contract && inf.contract.id === id ? inf.contract : null;
          return UI.cardFull(s, { cls: c && c.defaulted ? 'ct-default' : '', footer: '<div class="card-actions">' + (lock ? '<span class="tag">🔒</span>' : '') +
            (c ? '<span class="tag' + (c.defaulted || c.late ? ' bad' : '') + '">' + (c.defaulted ? 'default contract' : c.late ? 'late' : 'due year ' + c.deadline) + '</span>' : '') +
            '<button class="btn xs" data-act="card-detail" data-id="' + id + '">Both sides</button></div>' });
        }
        return UI.cardFull(s, { footer: '<div class="card-actions">' +
          (lock ? '<span class="tag" data-tip="' + esc('Traded from ' + G.players[lock.owner].name + '’s Hand: cannot be traded again before their next Turn') + '">🔒</span>' : '') +
          '<button class="btn xs" data-act="card-detail" data-id="' + id + '">Both sides</button>' +
          '<button class="btn xs" data-act="discard" data-i="' + i + '" data-tip="Discard to the bottom of its deck (free action)">Discard</button></div>' });
      }).join('') + '</div>';
      return h;
    },

    /* ---------------- Patents ---------------- */
    patents(G) {
      const p = G.players[G.current];
      const canOp = !G.turn.op && !G.move && !G.pending && !G.gameOver && !G.quickStart;
      const solo = G.players.length === 1;
      let h = '<p class="hint">The front of each deck’s top card is always visible. ' + (solo
        ? 'Solitaire: no auctions - researching takes the top card and its bonus supports for 1 Aqua per card, as your Operation for the turn.'
        : 'Auctioning it is your Operation for the turn.') + '</p>' +
        // Module 2: the Colonists are no patent deck - a shuffled queue, not auctioned.
        (G.spaceborn ? UI.colonists.queueLine(G) : G.colonists ? '<p class="hint colonist-queue" data-tip="The Colonists are not auctioned: they come from this shuffled queue. Inspiration moves its top card to the bottom.">Colonist queue: <b>' + G.colonists.length + '</b> card' + (G.colonists.length === 1 ? '' : 's') + '</p>' : '') + '<div class="card-grid">';
      for (const d of HF.cards.decksIn(G)) {
        const deck = G.decks[d];
        const info = HF.cards.DECK_INFO[d];
        h += '<div class="deck-col"><div class="deck-h" style="--deck:' + info.color + '">' + info.name + ' <span class="muted">' + deck.length + ' left</span></div>';
        if (deck.length) {
          const grants = !!((HF.politics.view() || {}).grants); // Module 0, Research Grants (O5e): 1 Aqua for the top card, no auction, no academia limit
          let why = O.bidBlock(G, p.idx, d);
          if (grants && why && /^Academia/.test(why)) why = null;
          if (grants && !why && p.aquas < 1) why = 'A research grant costs 1 Aqua';
          const offer = solo && !grants ? O.researchOffer(d) : null;
          if (offer && !why && p.aquas < offer.cost) why = 'Costs ' + offer.cost + ' Aquas, you have ' + p.aquas;
          const can = canOp && !why;
          const label = G.war ? 'War grant · free' : grants ? 'Research grant · 1 Aqua' : offer ? 'Research · ' + offer.cost + ' Aqua' + (offer.cost === 1 ? '' : 's') : 'Auction';
          const takes = offer && offer.cards.length > 1 ? 'Takes ' + offer.cards.map(id => HF.cards.front(id).name).join(', ') + '. ' : '';
          h += UI.cardFull(HF.cards.front(deck[0]), { footer: '<div class="card-actions"><button class="btn xs" data-act="card-detail" data-id="' + deck[0] + '">Both sides</button>' +
            '<button class="btn xs primary' + (can ? '' : ' off') + '" data-act="auction" data-deck="' + d + '"' +
            (can ? (takes ? ' data-tip="' + esc(takes) + '"' : '') : ' data-tip="' + esc(why ? why + (offer ? '.' : ': you cannot start an auction for this deck.') : 'Needs your Operation for the turn and fewer than 4 Hand cards.') + '"') + '>' + label + '</button></div>' });
        } else h += '<p class="muted">Empty</p>';
        h += '</div>';
      }
      return h + '</div>';
    },

    /** "Isotope: H (Helium-3)": the player's iso-standard (Module 1, 1C-b), the one type of isotope fuel they make and hold. */
    isoName(p) { return 'Isotope: ' + p.isoStd + ' (' + HF_RULES.spectralTypes[p.isoStd] + ')'; },

    isoTip(p) {
      return '<b>Iso-standard ' + p.isoStd + '</b> (' + HF_RULES.spectralTypes[p.isoStd] + ')<br>Set by the GW/TW thruster this player has had in space (1C-b). Isotope FTs (gold) are made only ' +
        'by factory refuel at a ' + p.isoStd + ' Factory, 1 per refuel, and all the isotope fuel they hold is of this type.';
    },

    /* ---------------- Players ---------------- */
    players(G) {
      let h = '<div class="btn-row"><button class="btn sm primary" data-act="negotiate" data-tip="Negotiation (N): Aquas, Hand cards, stack cargo, stacks and Claims">🤝 Negotiate a deal…</button>' +
        '<span class="muted small">at any time, even on an opponent’s Turn (not during movement)</span></div>';
      h += P.vpRace(G);
      h += '<div class="player-cards">';
      for (const pi of S.order(G)) {
        const p = G.players[pi];
        const sc = HF.events.score(G, pi);
        const c = S.counts(G, pi);
        h += '<section class="pcard' + (pi === G.current ? ' current' : '') + '" style="--pc:' + S.color(p) + '">' +
          '<div class="pc-h">' + UI.gfx.logoHtml(p, 24) + ' <b>' + esc(p.name) + '</b> <span class="muted">' + esc(p.faction) + '</span>' +
          (pi === G.firstPlayer ? '<span data-tip="1st Player (Sol secretary-general)">' + UI.gfx.icon('firstplayer.png', '<span class="first">1st</span>', 'first-ico') + '</span>' : '') + '<span class="vp">' + sc.total + ' VP</span></div>' +
          '<div class="pc-priv">' + esc(HF_RULES.privileges[p.privilege].name) + (G.war ? ' <b class="war-tag">⚔ ' + (G.war.independents.includes(pi) ? 'Independent' : 'Loyalist') + '</b>' : '') + '</div>' +
          (p.isoStd ? '<div class="pc-iso" data-tip="' + esc(P.isoTip(p)) + '">' + UI.goldBead() + ' ' + esc(P.isoName(p)) + '</div>' : '') +
          (G.contracts ? '<div class="pc-ct" data-tip="' + esc(p.contract ? 'Contract ' + HF.cards.sideStats(p.contract.id, p.contract.side).name + ': timepiece on year ' + p.contract.deadline + (p.contract.late ? ' (late)' : '') : 'Timepiece free') + '">' + UI.contracts.timepiece(p, p.contract && p.contract.late, 16) +
            (p.contract ? ' ' + esc(HF.cards.sideStats(p.contract.id, p.contract.side).name) + ' · year ' + p.contract.deadline + (p.contract.late ? ' <b class="bad">late</b>' : '') : ' <span class="muted small">no contract</span>') +
            ((HF.contracts.view() || {}).defaultHolder === pi ? ' ' + UI.contracts.chit(HF.contracts.view().defaultSide, 18) : '') + ((p.enterprises || []).length ? ' <span class="small muted">· ' + p.enterprises.length + ' enterprise' + (p.enterprises.length === 1 ? '' : 's') + '</span>' : '') + '</div>' : '') +
          '<div class="pc-stats"><span><i class="aqua"></i> ' + p.aquas + '</span><span>🂠 ' + p.hand.length + '</span>' +
          '<span data-tip="Claims">● ' + c.claims + '</span><span data-tip="Factories">■ ' + c.factories + '</span><span data-tip="Colonies">⌂ ' + c.colonies + '</span></div>' +
          (G.config.futures && HF.futures.effects(pi).length ? '<div class="pc-fx small muted">' + HF.futures.effects(pi).map(esc).join(' · ') + '</div>' : '') +
          (G.config.futures ? '<div class="pc-stars">' + P.starsHtml(G, p) + (sc.stars || []).map(s => '<span class="muted small" data-tip="' + esc(s.active ? 'Scores ' + s.vp + ' VP now' : 'Cancelled: its Endgame requirements no longer hold') + '">' + esc(s.future) + ' ' + (s.active ? '+' + s.vp : '✗') + '</span>').join(' ') + '</div>' : '') +
          '<div class="pc-vp">tokens ' + sc.tokens + (sc.bernalTokens ? ' <span data-tip="Bernal Figures (1 VP each, M2a) and Colony domes on Bernals (2 VP each, M2b)">(incl. ' + sc.bernalTokens + ' Bernal)</span>' : '') + (sc.mobile ? ' <span data-tip="Mobile Factories not on a Claim (the big cube included) count as Factory cubes for token VP but give no stock VP (1E2)">(incl. ' + sc.mobile + ' Mobile Factor' + (sc.mobile === 1 ? 'y' : 'ies') + ')</span>' : '') + ' · stock ' + sc.stock + (sc.elevator ? ' <span data-tip="Space Elevators double the stock price of the Factories they connect: +' + sc.elevator + ' VP of this stock value">(incl. +' + sc.elevator + ' 🗼)</span>' : '') + ' · colonies +' + sc.colonyBonus + (sc.hydration ? ' · <span data-tip="Dirtside hydration (2B5): an Anchored Home Bernal 6, any other Anchored Bernal the Hydration of the Sites holding its Dirtside Factories">dirtside 💧 +' + sc.hydration + '</span>' : '') + (sc.bernal ? ' · <span data-tip="VP from Bernal abilities (+2 per Dirtside of a promoted Climate Control / Tourism Bernal, +1 per Colony dome of the Cancer Lab)">Bernals +' + sc.bernal + '</span>' : '') + ' · glory ' + sc.glory + ' · heroism ' + sc.heroism + (G.assembly ? P.politicsScore(G, sc) : '') + '</div>' +
          '<div class="pc-stacks">' + ['rocket', 'out1', 'out2', 'freighter', 'kalpana', 'stanford'].filter(k => p.stacks[k]).map(k =>
            '<a data-act="goto" data-fk="' + p.idx + ':' + k + '" data-node="' + p.stacks[k].node + '">' + S.STACK_NAME[k] + ': ' + esc(MAP.name(p.stacks[k].node)) + '</a>').join('') + '</div>' +
          '<div class="btn-row"><button class="btn xs" data-act="mat-player" data-p="' + pi + '">Playmat</button>' +
          (pi !== G.current ? '<button class="btn xs" data-act="negotiate" data-p="' + pi + '" data-tip="' + esc('Deal between ' + G.players[G.current].name + ' and ' + p.name) + '">🤝 Deal…</button>' : '') + '</div></section>';
      }
      h += '</div>';
      h += '<section><div class="sec-h">Exploitation tracks <small class="muted">(stock price → free market & endgame VP per Factory)</small></div><div class="expl">';
      for (const t of Object.keys(HF_RULES.spectralTypes)) {
        const n = S.factoryCount(G, t);
        h += '<div class="expl-col"><div class="expl-t" data-tip="' + esc(HF_RULES.spectralTypes[t]) + '">' + t + '</div>' + HF_RULES.stockPrice.map((v, i) =>
          '<div class="expl-cell' + (Math.min(n, 3) === i ? ' on' : '') + '">' + v + '</div>').join('') + '<div class="muted small">' + n + ' fact.</div></div>';
      }
      h += '</div></section>';
      h += '<section><div class="sec-h">Glory chits</div><div class="glory-row">' + HF_RULES.zones.map(z =>
        '<span class="glory-chip' + (G.glory[z.id] ? '' : ' taken') + (UI.gfx.on() ? ' gimg' : '') + '" data-tip="' + esc(z.name + ': ' + (G.glory[z.id] ? 'still on the map' : 'taken') + ' - ' + z.gloryVp + ' VP in LEO') + '">' +
          (UI.gfx.on() ? '<img src="' + UI.gfx.glory(z.id) + '" alt="">' : z.symbol + ' ' + z.gloryVp) + '</span>').join('') + '</div></section>';
      if (G.config.heroism) {
        h += '<section><div class="sec-h">Heroism chits</div>' + HF_RULES.heroism.map(x =>
          '<div class="hero-row"><span>🎖 ' + esc(x.name) + '</span>' + (G.heroism[x.id] === null ? '<span class="muted">unawarded</span>' : UI.pname(G.players[G.heroism[x.id]])) + '</div>').join('') + '</section>';
      }
      return h;
    },

    /** Stacked VP bars per player (what the score is made of) + game clock. */
    /** Module 0: delegates (token VP) and the projected politics VP by the Active Law, for the Players tab. */
    politicsScore(G, sc) {
      const r = HF_RULES.ideologies.find(i => i.id === G.assembly.law);
      return ' · <span data-tip="Delegates in the Assembly: 1 token VP each (already in tokens)">delegates ' + (sc.delegates || 0) + '</span> · <span data-tip="' +
        esc(G.anarchy ? 'Anarchy: no politics VP while it lasts.' : 'Projection: the Active Law now is ' + r.law.name + ' (' + r.scoring + '). Only the final Active Law counts at the end of the game.') + '">politics (projected) +' + (sc.politics || 0) + '</span>';
    },

    vpRace(G) {
      const parts = [['tokens', 'Claims, Factories, Colonies, Rocket (Module 2: Bernal Figures 1 each, Colony domes on Bernals 2 each)', '#8fb3ff'], ['stock', 'Factory stock value', '#ffb547'], ['colonyBonus', 'Colony bonus', '#42d17a'],
        ['hydration', 'Dirtside hydration (Module 2): Home Bernal 6, other Anchored Bernals the Hydration of their Dirtside Sites', '#5ad1c8'], ['bernal', 'Bernal abilities (Module 2)', '#b47cff'],
        ['glory', 'Glory', '#ffd34d'], ['heroism', 'Heroism', '#ff8ad8']];
      if (G.config.futures) parts.push(['futures', 'Orange stars of the Futures (Endgame stars only while their requirements hold)', '#ff7a1a']);
      if (G.contracts) parts.push(['contracts', 'Fulfilled contracts (Module 4)', '#4aa3df']);
      if (G.assembly) parts.push(['politics', 'Politics VP of the Active Law (Module 0) - a projection until the final vote; none in Anarchy', '#ff9f6b']);
      const scores = G.players.map((p, pi) => ({ pi, s: HF.events.score(G, pi) })).sort((a, b) => b.s.total - a.s.total || G.players[b.pi].aquas - G.players[a.pi].aquas);
      const max = Math.max(10, ...scores.map(x => x.s.total));
      const total = G.config.cycles * 12;
      let h = '<section class="vprace"><div class="sec-h">Victory points <small class="muted">(ties: most Aquas)</small></div>';
      h += scores.map((x, rank) => {
        const p = G.players[x.pi];
        return '<div class="vr-row' + (x.pi === G.current ? ' current' : '') + '" style="--pc:' + S.color(p) + '"><span class="vr-rank">' + (rank + 1) + '</span>' +
          '<span class="vr-name">' + UI.dot(p) + ' ' + esc(p.name) + '</span><div class="vr-bar">' + parts.map(([k, l, c]) => x.s[k] ? '<i style="width:' + (x.s[k] / max * 100).toFixed(1) + '%;background:' + c + '" data-tip="' + esc(l + ': ' + x.s[k] + ' VP') + '"></i>' : '').join('') +
          '</div><b class="vr-total">' + x.s.total + '</b></div>';
      }).join('');
      h += '<div class="vr-legend">' + parts.map(([, l, c]) => '<span><i style="background:' + c + '"></i>' + l + '</span>').join('') + '</div>';
      h += '<div class="vr-clock" data-tip="The game ends when the last Seniority Disk is taken (at a seniority threshold), or after ' + total + ' years"><span>Year ' + G.year + ' / ' + total + '</span>' +
        '<div class="vr-clock-bar"><i style="width:' + Math.min(100, G.year / total * 100).toFixed(1) + '%"></i></div><span>' + G.seniority + ' Seniority Disk' + (G.seniority === 1 ? '' : 's') + ' left</span></div>' +
        (G.config.modules ? '<div class="vr-modules muted small">Modules: ' + G.config.modules.map(m => esc(MODULE_NAMES[m] || m)).join(', ') + '</div>' : '') + '</section>';
      return h;
    },

    /* ---------------- Log ---------------- */
    log(G) {
      const f = HF.app.ui.logFilter || 'all';
      const items = G.log.filter(e => f === 'all' || (f === 'dice' && e.kind === 'dice') || (f === 'event' && (e.kind === 'event' || e.kind === 'system')) ||
        (f === 'me' && e.player === G.current)).slice().reverse();
      return '<div class="chips">' + [['all', 'All'], ['dice', 'Dice'], ['event', 'Events'], ['me', 'Current player']].map(([k, l]) =>
        '<button class="chip' + (f === k ? ' on' : '') + '" data-act="log-filter" data-f="' + k + '">' + l + '</button>').join('') + '</div>' +
        '<div class="log-full">' + items.map(P.logLine(G)).join('') + '</div>';
    },

    /* ---------------- Rules ---------------- */
    rules() {
      return '<div class="rules-ref">' +
        '<h3>Year</h3><ol><li>Each player, from the 1st Player clockwise, takes a Turn: <b>move</b> the Rocket once, perform <b>one Operation</b>, and any number of <b>free actions</b> (not during a move or an operation).</li>' +
        '<li>The Sunspot Cube advances. Crossing an <b>event</b> space rolls an Event; crossing the <b>seniority</b> threshold removes a Seniority Disk - the last one ends the game.</li></ol>' +
        '<h3>Movement</h3><ul><li>Activate one Operational thrust triangle. <b>Net thrust</b> = base + afterburn (+1; a GW/TW thruster adds its printed +X, Module 1) + weight class + solar + push + supports. It is the <b>burn limit</b>.</li>' +
        '<li>Entering a magenta <b>Burn</b> space costs 1 burn (fuel steps = fuel consumption). <b>Lander burns</b>: no stopping, no bonus burns, half-landers cost half fuel.</li>' +
        '<li>Turning at a <b>Hohmann</b> is a Pivot: 2 burns. Turning at any marked space is free. Stopping and leaving next turn (loiter) is free. No U-turns.</li>' +
        '<li><b>Flybys</b> give Bonus Burns (no fuel, no limit). <b>Radiation belts</b>: Belt Roll 1d6 − net thrust (+2 in red); cards with rad-hardness below it are lost.</li>' +
        '<li><b>Hazards</b>: roll 1d6, on a 1 the whole stack is lost - or pay FINAO (4 Aquas).</li>' +
        '<li><b>Landing/liftoff</b> on a Site: net thrust &gt; Size, or aerobrake path (landing only), or factory-assist (Hazard Roll unless colonised/Powersat).</li></ul>' +
        '<h3>Operations</h3><ul>' + HF_RULES.operations.filter(o => !o.module).map(o => '<li><b>' + o.name + '</b>: ' + o.text + '</li>').join('') + '</ul>' +
        '<h3>Supports</h3><ul><li>Cards list required generators (⚡E electric / ⚡P pulsed), reactors (☢S/B/X) and cooling Therms (❄). A card is <b>Operational</b> when Operational supports of that kind are in the same stack and the stack’s radiators give enough Therms.</li>' +
        '<li>Wrench supports in the activated thruster’s chain modify thrust / fuel consumption. You pick one support per requirement when preparing a move.</li></ul>' +
        '<h3>Negotiation & Felonies</h3><ul><li>Any two players may trade Aquas, Hand cards, stack cargo, whole stacks and Claims at any time except during movement (🤝 Deal). ' +
        'A traded Hand card cannot be traded on before its previous holder’s next Turn; a Crew in an opponent’s stack stays under its owner’s control.</li>' +
        '<li>Felonies need the Felonious privilege or Anarchy: claim jump, Murder/Suicide (once per Turn) and Factory Hijack - using an opponent’s Factory without permission while your Human is there and no enemy Human is.</li></ul>' +
        '<h3>Events</h3><table class="ev"><tr><td>1-2</td><td>Inspiration: top card of each deck to the bottom</td></tr><tr><td>3</td><td>Glitch: each player glitches their biggest unmanned stack</td></tr>' +
        '<tr><td>4</td><td>Pad explosion: each player loses their heaviest White-Side card in LEO</td></tr><tr><td>5-6</td><td>Blue: Anarchy · Yellow: Budget cuts · Red: Solar flare</td></tr></table>' +
        '<h3>Module 0 - Politics (optional, chosen at setup; any combination with Modules 1 and 2)</h3><ul>' +
        '<li><b>The Assembly</b> (Assembly tab): six Ideologies in a ring and centrist in the middle; each holds your <b>delegates</b> (cubes of your colour - they count against your 7 cubes with your Factories and the 1st Player\'s Sunspot Cube) and has a <b>Law</b>. The gold star marks the <b>Active Law</b>; after any change of delegates the active player moves it into an Ideology with the most delegates (a tie: they choose, and the star may stay).</li>' +
        '<li><b>Fundraise</b> replaces Income: +1 Aqua (under the Paleoconservative Directive: one per glory chit), optionally elect a delegate into your faction Ideology or one where you have one, optionally move a delegate to an adjacent Ideology; then the vote tally.</li>' +
        '<li><b>Representation</b>: building a Colony or exomigrating a Colonist lets you place a delegate into the Ideology of the Crew or Colonist. <b>Lobby</b> (free action, once per Turn): pay 1 Aqua and discard a delegate to have another Law in force for your Turn (not under the UN General Assembly; allowed in Anarchy).</li>' +
        '<li><b>Laws</b>: Free Trade (sell two cards for 5), Paleoconservative (income by glory chits), UN General Assembly (every other Ideology with 2+ delegates also counts, no lobbying), Martial Law (discard an opponent\'s delegate after your Fundraise\'s tally; no change of 1st Player), Research Grants (1 Aqua for the top card, no auction), Freedom To Roam (no permission needed at opponents\' Factories and Bernals), Mishap Insurance (centrist: paid the Mass of a card lost to a pad explosion; lobbied out of turn).</li>' +
        '<li><b>Anarchy</b> (Lawlessness): no Law is in force, and a <b>Purge Roll</b> discards a delegate of every player in the Ideology with that number. <b>Every Seniority Disk</b> is placed by the 1st Player into an Ideology (legacy, counted only in the final vote); then the Baton passes to another player (Cube Swap: they discard a cube if none is free) unless Martial Law is in force. The last disk starts the <b>final vote</b> and ends the game.</li>' +
        '<li><b>Scoring</b>: each delegate is 1 token VP; the final Active Law (not in Anarchy) adds: freedom 1 per Factory cube, honor 1 per glory chit, unity 1 per Ideology with your delegate, authority 1 per Claim disk, equality 1 per Colony dome (also on Bernals), individuality 1 per token on Sites with a hazardous lander burn, centrist nothing. During the game the Players tab shows this as a projection. The SSO Diplomatic Bernal adds +1 VP per delegate in your faction Ideology (HOME) or in the whole Assembly (Purple-Side).</li></ul>' +
        '<h3>Module 1 - Terawatt (optional, chosen at setup)</h3><ul>' +
        '<li><b>New cards</b>: <b>Freighters</b> (a big-cube Spacecraft with no Fuel: one Burn, two when pushed; a Load Limit for its Cargo) and <b>GW / TW thrusters</b> (isotope fuel, a big afterburn "+X"). A player owns one of each. They enter play by ET production, never by Boost, and the Delivery operation is not used. Games may last 5 Sunspot Cycles (60 years).</li>' +
        '<li><b>Isotope</b>: gold FTs. A GW/TW thruster in space sets your iso-standard (its spectral type); you refuel 1 isotope FT at Factories of that type.</li>' +
        '<li><b>Promotion</b> (an Operation): at a Colony of the type on its dome icon a Freighter or GW card flips to its Purple-Side - permanent, never sold or traded (a GW card becomes a TW thruster).</li>' +
        '<li><b>Mobile Factories</b>: once your Freighter is promoted every cube of yours moves like it, once per Turn each; a cube is a Factory only on top of your own Claim disk (leaving abandons it, landing on a free own Claim establishes one; a Colony makes it permanent). The big cube may swap places with a small cube while the Freighter carries nothing. If the promoted Freighter is decommissioned the big cube may replace one small cube; the others off a Claim are discarded.</li>' +
        '<li><b>Space Elevators</b>: the <b>Epic Hazard</b> Operation (Hazard Roll or FINAO) builds one between two marked Spaces - a Factory at one end, your cube at the other. It Claims unclaimed ends, lets Factory owners cargo-transfer across it as a free action and doubles the stock price of the Factories it connects; it is destroyed when neither end is industrialized at the end of a Turn.</li>' +
        '<li><b>War of Independence</b>: completing a Casus Belli Future (Secession, Footfall, Pan Sapiens, Uplift) makes you an <b>Independent</b>, everybody else a <b>Loyalist</b>, until the Sunspot Cube leaves the season (once per game). No Earth Operations (Income / Fundraise, Free Market, Boost, Delivery); research auctions become free <b>war grants</b> (top card of a deck, no bonus supports); Independents unanchor their Home Bernal and may homestead, Loyalists lose its profits and may lobby (free); all are Felonious, FINAO, glory parades and the Laws are off. A game that ends in War scores 2 VP per Factory and no politics VP.</li><li><b>Ad Astra</b>: a Future that says so is attempted with the Spacecraft standing at the Space an exit path leaves from (Jupiter-Sol-Jupiter, Sol Exit Neptune, Sol Exit Oort); on success the whole stack leaves the map and exported Colonists return to the queue. <b>Manifest Destiny</b>: a Future you hold that names a Site lets you Claim Jump an opponent there without being Felonious.</li><li><b>Futures</b> (optional, needs Modules 0, 1 and 2; the game is 7 cycles): the Purple-Side text of a promoted Colonist, Freighter or GW thruster is a quest. When its requirements are met (the Turn tab lists them) an <b>Epic Hazard</b> with a Human of yours at its Space (a Hazard Roll, or FINAO) earns an <b>orange star</b>: a 1 kills that Human. Stars score their VP at the end; an <b>Endgame</b> star is lost if its requirements no longer hold then. </li></ul>' +
        '<h3>Module 2 - Colonization (optional, chosen at setup; any combination with Module 1)</h3><ul>' +
        '<li><b>Bernals</b> (10 patent cards, researched and <b>boosted</b> like any card; a player owns at most 2): a Bernal forms a <b>Bernal Stack</b> with its own Figure (Kalpana, a finned sphere, or Stanford, a torus) in LEO, with a Fuel Strip: a <b>dirt rocket</b> - water you load becomes dirt - that moves like a Rocket, but only <b>one Bernal Stack per Turn</b>; house rule: a Bernal keeps its Fuel across Turns while it is your flying Bernal, and moving another Bernal forfeits it. The supports you boost with it join its stack.</li>' +
        '<li><b>Anchoring</b> (an Operation): an Operational Bernal in a <b>Home Orbit</b> (the starred Spaces near Earth) or next to a Factory (anyone\'s, never Luna\'s) gets a Colony dome; its supports and radiators are decommissioned and it can no longer move until you <b>unanchor</b> it (a free action). Every Factory next to an Anchored Bernal is its <b>Dirtside</b> (first come); a Bernal that loses all its Dirtsides is unanchored. The <b>Dirtside Ascent</b> Operation lifts a stack from a Dirtside up to its Bernal; factory refuel and ET products may appear at the Bernal.</li>' +
        '<li><b>Home Bernal</b> (an Anchored Bernal in a Home Orbit; one only): it is your <b>Bank</b> - your Aquas and Crew are there, not in LEO - and unlocks your <b>faction privilege</b> (locked in a Module 2 game until then; the Secretary-General\'s 2 Aquas come now), pays <b>+1 Aqua</b> at the start of every Turn, takes boosts directly for <b>double cost</b>, and lets you build a second Bernal there for 10 Aquas. Cards next to an Anchored Bernal are safe from flares, and it cannot be glitched.</li>' +
        '<li><b>Colonists</b> (18 cards from a queue, not auctioned): each Anchored Bernal supports 1 (a promoted one 2); <b>exomigration</b> fills the gap by itself - a Human enters your Bank, a Robot goes to your Hand and the next card follows; when the queue runs dry the Robots are <b>emancipated</b> and become Humans. Humans guard stacks like your Crew; a Human is lost to the queue (Murder/Suicide returns it without exomigration), a Robot to your Hand and must be ET produced. <b>Homesteading</b> (an Operation) trades a Black-Side card from your Bank and a Colonist for a Colony dome on your Factory. Professions: miners add a refuel, engineers an extra ET card, prospectors a free prospect or promotion, industrialists a free industrialization or anchoring (once per Turn each, Colocated).</li>' +
        '<li><b>Promotion</b>: a Bernal promotes at a Colony of its dome type Adjacent to it and becomes a <b>Lab</b>, where every Colonist (and, with Module 1, Freighter and GW card) can promote. Each Bernal has an ability on its White-Side (<i>HOME</i>: only as the Home Bernal) and on its Purple-Side (promoted); the Bernal shows whether it works. Anchoring a Lofstrom Loop or GEO Elevator Bernal in a Home Orbit risks an Epic Hazard.</li>' +
        '<li><b>With Modules 1 and 2 together</b>: anchoring the GEO Elevator Bernal in GEO builds the <b>GEO Space Elevator</b> (Earth/LEO - GEO; it stays when the Bernal is unanchored, and its owner can let another Home Bernal at GEO boost without doubling); the <b>Nanofacture</b> Operation turns a robonaut, refinery and supports at an Anchored Bernal (not the Home Bernal) into a Mobile Factory, with a promoted Freighter; isotope factory refuels may be taken at your Anchored Bernal that has a Dirtside Factory of your iso-standard; a Factory-loading-only Freighter may also load at an Anchored Bernal outside the Home Orbits; a Bernal may anchor at Luna if a Luna Site is your iso-standard; a Lab promotes Freighters and GW thrusters too.</li>' +
        '<li>Not played: Futures (the Purple-Side star texts).</li></ul>' +
        '<h3>Scoring</h3><ul><li>1 VP per Claim disk, Factory cube, Colony dome and Rocket figure on the map (Module 1: Mobile Factories and the big cube count as Factory cubes, with no stock value off a Claim).</li><li>Each Factory: its stock price (8 / 5 / 4); doubled when a Space Elevator connects it.</li>' +
        '<li>Colony on astrobiology +1, submarine +2. Glory chits as shown, heroism 2 VP. Ties: most Aquas.</li>' +
        '<li><b>Module 2</b>: each Bernal Figure in play 1 VP and each Colony dome on a Bernal 2 VP (token VP); <b>dirtside hydration</b>: an Anchored Home Bernal 6, every other Anchored Bernal the Hydration of all the Sites holding its Dirtside Factories (any owner); some Bernals add VP (+2 per Dirtside, +1 per dome). The game lasts 48 (4 cycles) or 60 years (5 cycles).</li></ul>' +
        '<h3>Module 4 - Exodus (optional, needs Module 0)</h3><ul>' +
        '<li><b>Contract auction</b>: the last step of a Fundraise, with a free timepiece. Choose a contract deck that shares an ideology with the Active Law (centrist matches none), optionally discard its top card, then auction the top card: bids are in <b>years</b>, starting at 10 (never past the end of the game), everybody with a free timepiece may bid the same or lower, the lowest bid wins (0 allowed; the initiator wins ties they are in, the Marketeer always). The winner takes the cash <b>advance</b> in Aquas and puts the timepiece on the Sunspot Cycle that many years ahead; if somebody else won, the initiator takes 1 Aqua of the advance (finder’s fee).</li>' +
        '<li><b>Contracts in play</b>: boost them (their Mass is the cost) into a stack like any card; they are no patents (no academia limit, no discard or sale, immune to budget cuts and pad explosions). A manned contract is Human: decommissioning it voluntarily is a Felony and any decommission makes it a default contract.</li>' +
        '<li><b>Fulfill</b> a contract by taking its stack to the destination (announce each step, a Glitch Trigger; "& return" means back to your Bank or LEO): it joins your enterprises, the timepiece returns and its VP and cybernetics count.</li>' +
        '<li><b>Late</b>: when the Sunspot Cube leaves the year of your timepiece it flips to deadbeat. At the start of each of your Turns pay the late fee onto the contract - fail to pay it all and the contract <b>defaults</b> (back to your Hand for good) and you take the <b>default chit</b> (-3 VP blue, -6 gold; no bids on manned contracts). Payments reaching the advance (twice if never boosted) discard the contract and free the timepiece. Mishap Insurance pays the first late fee.</li>' +
        '<li><b>Scoring</b>: fulfilled contracts score their VP; an unfulfilled one costs 1 VP per Aqua still owed, and the most indebted player ends with the default chit.</li><li><b>Starship and Project Exodus</b>: with an Anchored Bernal isobank, an Operational TW thruster there, an augmented Colonist, a completed Exodus contract and the isototal at the desperation minimum, a free <b>Launch</b> (Isobank tab) lets each player with an augmented Colonist there send one as a passenger; the one with the most Isotopes in their isovault commands. The starship flies on the commander\'s Turn (net thrust 1, 2 with an afterburn for 1 Isotope, no Fuel, never lands; any player may pay 1 Isotope at their Bank instead of a Hazard Roll) to an Ad Astra exit. Launching means Exodus Anarchy and the last Seniority Disk 9 years ahead. At the end, a starshot (an exit, or an isobank Bernal at the Reckless isototal with a TW thruster) scores the isovault ranking (6/3/1, 12/6/3 or 18/9/4 VP), 4 VP each for the command and propulsion medallions and 1 VP per augmentation; a starship that never exited ends in mutiny.</li>' +
        '<li><b>Solitaire</b> (one player): contract auctions have no bidding and a flat 6 years; with Modules 0 and 4 the solitaire assembly has an extra centrist delegate and its own Laws (Launch Contracts, Subsidized Research, Regime Change, Sol Unification, Paleoconservative Directive II, Free Trade Act II); you win by exiting the map with a Max starship - Polynesian within 5 cycles, Columbus 6, Viking 7.</li></ul>' +
        '<p class="hint">Card data transcribed from the official Vassal module; some printed abilities are display-only (see README). How to use the app: the Help tab.</p></div>';
    },

    /* ---------------- Help: how to use the app ---------------- */
    help() {
      const kb = (k) => k.split(' / ').map(x => '<kbd>' + esc(x) + '</kbd>').join(' / ');
      return '<div class="rules-ref help-ref">' +
        '<p class="hint">How to use this table. The game rules themselves: <a data-act="rules-summary">rules summary</a> (also in the Menu).</p>' +
        '<h3>❶ Your turn</h3><ul>' +
        '<li>The <b>Turn</b> tab is your checklist: <b>1 Movement</b> (once, optional), <b>2 Operation</b> (exactly one), <b>free actions</b> (any number), then <b>End turn</b>.</li>' +
        '<li><b>Next steps</b> at the top suggests what you can do right now; click a suggestion to do it.</li>' +
        '<li>Greyed-out buttons say why they are not possible - hover or click them.</li>' +
        '<li>Between turns a <b>hand-over</b> screen tells the next player what happened since their last turn.</li></ul>' +
        '<h3>❷ Moving the Rocket</h3><ul>' +
        '<li><b>Move ▸</b> (or ' + kb('M') + ') picks the thrust triangle: net thrust, fuel per burn, the support chain and afterburn.</li>' +
        '<li>Glowing Spaces on the map are legal steps; badges show the cost (<b>B</b> burns, <b>b</b> bonus burns, ✦ bonus pivot, ☠ hazard, ☢ radiation belt, <b>+n</b> flyby, ⬇ landing). Hover a Space to see your burns and fuel <i>after</i> that step; click it to move.</li>' +
        '<li>The bar under the map counts burns and fuel. ' + kb('Enter') + ' ends the move, ' + kb('Backspace') + ' steps back, ' + kb('Esc') + ' cancels before the first step. Hazards ask whether to pay FINAO or roll.</li></ul>' +
        '<h3>❸ Cards, cargo and fuel</h3><ul>' +
        '<li>The <b>dock</b> under the map shows your Rocket with its Fuel Strip, the stacks on the same Space and your Hand. <b>Drag</b> cards and FT chips between stacks (cargo transfer), onto the <b>New outpost</b> slot, or onto the Fuel Strip to load fuel. ' + kb('D') + ' shows or hides it - also while moving.</li>' +
        '<li><b>Playmat</b> (' + kb('P') + ', or the <b>Mat</b> button) shows a playmat as on the table: Fuel Strip with the Dry and Wet chits, all four stacks wherever they are, the Hand and the fuel actions; drag cards there too, drop Hand cards on LEO to boost them, click FT beads to jettison them. The player chips at its top show the other players\' mats. During a move it opens read-only.</li>' +
        '<li>Hover a card to see it large; <b>hold ' + kb('Alt') + ' to see the other side</b> of every card (Black-Side / White-Side, Black-Side / Purple-Side for Module 1 cards, the Crew\'s other faction). Click a card for its actions (decommission, rotate a radiator); to move cards or FTs between stacks, drag them.</li>' +
        '<li>A green dot on a card means Operational; hover the card for the reason when it is not.</li></ul>' +
        '<h3>❹ Operations and auctions</h3><ul>' +
        '<li>Pick the Operation in the Turn tab. Patents: the <b>Patents</b> tab shows each deck\'s top card - <b>Auction</b> it.</li>' +
        '<li>In a <b>Research Auction</b> the device goes around the table: each player in turn <b>Raises</b>, <b>Matches</b>, <b>Holds</b> or <b>Passes</b>; ties are settled automatically or by the initiator.</li></ul>' +
        '<h3>❺ Between players</h3><ul>' +
        '<li><b>🤝 Deal</b> (' + kb('N') + ') carries out a negotiated deal at any time: Aquas, Hand cards, cargo, whole stacks, Claims.</li>' +
        '<li>The <b>Players</b> tab shows the VP race, every faction, the exploitation tracks and the chits; click a name in the top bar to see that player\'s mat.</li></ul>' +
        '<h3>❻ The map</h3><ul>' +
        '<li>Drag to pan, wheel to zoom, the minimap (top right) to jump; ' + kb('F') + ' fits the whole map, ' + kb('C') + ' centres on the current player.</li>' +
        '<li>Hover a Space for its type and what is there; click a Site to inspect it (size, type, hydration, owner, stacks). The ∷ button colours every Space by type.</li></ul>' +
        '<h3>❼ Undo, saving, settings</h3><ul>' +
        '<li><b>Undo</b> (' + kb('Ctrl+Z') + ') works within the turn until a die is rolled - dice are final.</li>' +
        '<li>The game server keeps every game: the title screen lists them under <i>Continue a game</i>. <b>Save</b> downloads a file, <i>Menu → Load game file</i> opens one.</li>' +
        '<li><b>Menu</b>: hand-over screen, hints, the end-turn confirmation, original game graphics, card library, rules summary.</li></ul>' +
        '<h3>❽ Module 1 in the app</h3><ul>' +
        '<li>The Freighter Stack (a big cube on the map) has its own <b>Move Freighter ▸</b> in the Turn tab, the dock and the playmat; no Fuel Strip.</li>' +
        '<li>After a Promotion every cube gets its own <b>Move ▸</b> row in the Turn tab (or select its Space on the map and use the inspector); small cubes off a Claim are drawn next to the Claim disk or in space. <b>⇄ Swap big cube</b>, <b>📥 Cubes as Cargo</b> and <b>🗼 Space Elevator</b> are free-action buttons.</li>' +
        '<li><b>Epic Hazard</b> is an Operation: the map rings the Spaces of the elevators you could build; the dialog offers FINAO or the roll. Built elevators are sticks between their Spaces.</li>' +
        '<li>A decommissioned promoted Freighter asks what the big cube does; the Players tab and the final scores show Mobile Factories and the elevator bonus.</li></ul>' +
        '<h3>❾ Module 2 in the app</h3><ul>' +
        '<li>A boosted Bernal asks for its <b>Figure</b>; each Bernal Stack has a section in the dock (Fuel Strip, <b>Move Bernal ▸</b>, Load fuel) and its own slot and Fuel Strip on the playmat; only one Bernal moves per Turn. Anchored Bernals wear a <b>dome</b> on the map; a Lab is badged <b>LAB</b>; the Space of every Dirtside is ringed and joined to its Bernal.</li>' +
        '<li><b>Anchor</b>, <b>Dirtside Ascent</b>, <b>Homesteading</b> and <b>Promotion</b> are Operations in the Turn tab; <b>Unanchor</b> and <b>Construct Bernal</b> are free actions. The Anchor dialog lists the Spaces that qualify (or why not), what is decommissioned and the Dirtsides with their hydration.</li>' +
        '<li>Under each Bernal its ability line shows whether it works now and why not; a locked faction privilege is struck through with the reason. "👥 n / limit" counts your Colonists; exomigration and emancipation are announced. Prospectors and Industrialists get free-action buttons in the Turn tab.</li>' +
        '<li>The final scores add the Bernal and dirtside-hydration columns; the VP race shows them as their own bars.</li></ul>' +
        '<h3>❿ Module 4 in the app</h3><ul>' +
        '<li>The <b>Contracts</b> tab shows the contract decks, your timepiece and enterprises and the default chit. A Fundraise ends with the <b>contract auction step</b> (choose a deck, review, auction or give up); boost the card to LEO and take it to its destination, then use <b>Fulfill</b> step by step.</li>' +
        '<li><b>Colonists</b>: Earthborn and Spaceborn queues, the Spacer Union and partner enterprises are announced as they happen; <b>Implant</b> (Turn tab / Operations) places augmentation chits on a Colonist at an Anchored Bernal or BEO Colony.</li>' +
        '<li><b>🥇 Isobank</b> (Turn tab, once isotopes are monetized): the placard with the isovaults, the Blue/Gold exchange, deposits and withdrawals, and the <b>starship</b>: the launch checklist, the passenger choice, loading Isotopes and Colonists while it flies, and <b>Fly the starship ▸</b> on the commander\'s Turn (the starship chit moves on the map; a Hazard can be paid with an Isotope at any Bank). The final scores add the Contracts and Exodus columns.</li>' +
        '<li>In a one-player game the <b>Assembly</b> tab shows the solitaire Laws; the Regime Change choice appears after an Event Roll.</li></ul>' +
        '<h3>⌨ Keyboard</h3><table class="keys">' + HF.app.SHORTCUTS.map(([k, d]) => '<tr><td>' + kb(k) + '</td><td>' + esc(d) + '</td></tr>').join('') + '</table>' +
        '</div>';
    }
  };

  UI.panels = P;
})(window.HF = window.HF || {});
