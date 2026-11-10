/*
 * Module 4 - Exodus: isotope monetization and the isobank (4D1, 4D2). The Isobank/Starship placard with an isovault of gold beads per player colour and the
 * speculator's in the middle, the starship chit on the map where the isobank is, the Blue/Gold exchange, deposits and withdrawals, the isobanker medallion.
 * The server decides every rule: view.isobank = { kind, node, name, banker, cube, vaults[], speculator, rate, isototal, bank[], exchanged };
 * G.isobank exists once monetization has happened; the Isotopes at a Bank are the gold beads of the player's LEO stack (stacks.leo.isoFts).
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const esc = HF.escape;

  const V = () => (HF.app && HF.app.V && HF.app.V.isobank) || null;
  /** Where each colour's isovault lies on the placard (% of its width / height); the speculator's hexagon is in the middle. */
  const POS = { red: [50, 15], white: [62.5, 24.7], yellow: [62.5, 46], purple: [50, 54], green: [37.5, 46], gray: [37.5, 24.7], grey: [37.5, 24.7] };
  const med = size => { const src = UI.gfx.src('m4-medallion-isobanker.png'); return src ? '<img class="ib-med" style="height:' + (size || 22) + 'px" src="' + src + '" alt="isobanker medallion" draggable="false" onerror="this.remove()">' : '🏅'; };
  const beads = (n, max) => { let h = ''; for (let i = 0; i < Math.min(n, max || 8); i++) h += UI.goldBead(); return h + (n > (max || 8) ? '<b class="ib-more">×' + n + '</b>' : ''); };

  const Ib = {
    view: V,

    /** "🥇 2 · vault 3": the Isotopes at the player's Bank and in their isovault. '' before monetization. */
    pill(G, p) {
      const v = V();
      if (!v) return '';
      const bank = (p.stacks.leo && p.stacks.leo.isoFts) || 0;
      return '<span data-tip="Isotopes at the Bank (currency worth ' + v.rate + ' Aquas) and in the isovault of ' + esc(p.name) + ' (kept for the starship; FINAO is paid from it)">' + UI.goldBead() + ' ' + bank + ' · vault ' + v.vaults[p.idx] +
        (v.banker === p.idx ? ' ' + med(16) : '') + '</span>' + Ib.medals(p);
    },

    /** The command and propulsion medallions of the starship (4 VP each at scoring) a player holds. */
    medals(p) {
      const sv = HF.app && HF.app.V && HF.app.V.starship;
      if (!sv || !sv.launched) return '';
      const m = (file, tip) => { const src = UI.gfx.src(file); return src ? '<img class="ib-med" style="height:16px" src="' + src + '" alt="" draggable="false" data-tip="' + esc(tip) + '" onerror="this.remove()">' : ''; };
      return (sv.commander === p.idx ? m('m4-medallion-most-isofuel.png', 'Command medallion: the commander of the starship (4 VP)') : '') +
        (sv.propulsion === p.idx ? m('m4-medallion-starship-tw-thruster.png', "Propulsion medallion: owner of the starship's TW thruster with the highest base thrust (4 VP)") : '');
    },

    /** The desperation starship (4D3): the fueling level, the launch checklist, or the crew and what the commander can do. */
    starship(G) {
      const sv = HF.app && HF.app.V && HF.app.V.starship;
      if (!sv) return '';
      const nm = i => i == null ? '-' : UI.pname(G.players[i]);
      const src = UI.gfx.src('m4-starship.png');
      let h = '<div class="ss-sec"><div class="sec-h">' + (src ? '<img class="ss-img" src="' + src + '" alt="" draggable="false" onerror="this.remove()"> ' : '🚀 ') + 'Desperation starship (4D3)</div>';
      h += '<div class="small ss-level" data-tip="Exodus Fueling Table (4E3), ' + G.players.length + ' players: Reckless from the desperation minimum, Crisis, Max. Project Exodus ranks the isovaults 6/3/1, 12/6/3 or 18/9/4 VP.">Isobank fueling: isototal <b>' + sv.isototal + '</b> - <b>' + esc(sv.levelName) + '</b> · Reckless ' + sv.min + '+ (the desperation minimum), Crisis ' + sv.crisis + '+, Max ' + sv.max + '+</div>';
      if (!sv.launched) {
        h += '<ul class="ss-reqs">' + sv.reqs.map(r => '<li class="' + (r.ok ? 'ok' : 'no') + '">' + (r.ok ? '✓' : '✗') + ' ' + esc(r.text) + '</li>').join('') + '</ul>';
        const idle = !G.move && !G.pending && !G.gameOver;
        h += '<div class="ib-row"><button class="btn sm primary" data-ss="launch"' + (idle && sv.canLaunch ? '' : ' disabled') + ' data-tip="Free action: the players with an augmented Colonist at the isobank choose passengers in turn order; the one with the most Isotopes in their isovault commands. Exodus Anarchy begins and the last Seniority Disk goes 9 years ahead.">Launch the starship ▸</button></div>';
      } else {
        const phase = { flying: 'on the map', oberth: 'waiting at the solar oberth (' + sv.oberthTurns + ' commander Turn' + (sv.oberthTurns === 1 ? '' : 's') + ' left)', exited: 'EXITED the solar system (' + sv.exit + ') - frozen', lost: 'DECOMMISSIONED' }[sv.phase] || sv.phase;
        h += '<div>Starship ' + phase + (sv.node && sv.phase !== 'exited' && sv.phase !== 'lost' ? ' at <a data-act="goto" data-node="' + sv.node + '">' + esc(sv.name) + '</a>' : '') + '</div>';
        h += '<div class="small">Commander ' + nm(sv.commander) + ' · propulsion ' + nm(sv.propulsion) + ' · passengers ' + sv.passengers.map(nm).join(', ') + (sv.dishonored ? ' · <span class="bad">mutiny: dishonored</span>' : '') + '</div>';
        if (sv.endYear != null) h += '<div class="small muted">The game ends when the Sunspot Cube moves beyond year ' + sv.endYear + ' (Exodus Seniority Disk). Exodus Anarchy lasts until the starship exits.</div>';
        const cur = G.players[G.current];
        if (sv.phase === 'flying' && sv.commander === G.current && !G.move && !G.pending && !G.gameOver && !(G.turn.movedCraft || []).includes('starship')) {
          h += '<div class="ib-row"><button class="btn sm primary" data-ss="fly" data-tip="Net thrust 1, one burn, 3 Bonus Pivots, no Fuel; cannot land. A Hazard Roll can be skipped by paying 1 Isotope at a Bank.">Fly the starship ▸</button> ' +
            '<button class="btn sm" data-ss="fly-ab"' + ((G.isobank.vaults[cur.idx] || 0) >= 1 ? '' : ' disabled') + ' data-tip="Afterburn: net thrust 2 for 1 Isotope of your isovault (it is expended, no cooling)">Fly with afterburn (1 Isotope) ▸</button></div>';
        }
      }
      if (sv.launched && (sv.phase === 'flying' || sv.phase === 'oberth') && !G.move && !G.pending && !G.gameOver) h += Ib.loadRows(G, sv);
      return h + '</div>';
    },

    /** Cargo transfer into the starship underway (4D3d): Isotopes to the giver's isovault, one augmented Colonist per player. */
    loadRows(G, sv) {
      const cur = G.players[G.current];
      const aboard = sv.passengers.includes(cur.idx);
      let h = '';
      S.STACKS.forEach(k => {
        const st = cur.stacks[k];
        if (!st || S.stackNode(cur, k) !== sv.node) return;
        const iso = st.isoFts || 0;
        const cols = aboard ? [] : (st.cards || []).map((c, i) => ({ c, i })).filter(x => x.c.aug && x.c.aug.length && S.isColonist(x.c));
        if (!iso && !cols.length) return;
        h += '<div class="ib-row">' + esc(S.STACK_NAME[k]) + ' is Colocated with the starship: ';
        if (iso) h += UI.goldBead() + ' <input type="number" class="ss-n" data-k="' + k + '" min="1" max="' + iso + '" value="' + iso + '"> <button class="btn sm" data-ss="load-iso" data-k="' + k + '" data-tip="Cargo transfer (4D3d): the Isotopes go to your isovault and the isototal">Load Isotopes</button> ';
        cols.forEach(x => { h += '<button class="btn sm" data-ss="load-col" data-k="' + k + '" data-i="' + x.i + '" data-tip="Cargo transfer (4D3d): an augmented Colonist may join the passengers (one per player)">Load ' + esc(HF.cards.stats(x.c).name) + '</button> '; });
        h += '</div>';
      });
      return h ? '<div class="sec-h small">Load the starship</div>' + h : '';
    },

    /** The passenger choice of the launch (4D3b): the player picks one of their augmented Colonists at the isobank, or stays behind. */
    passengers() {
      const App = HF.app, G = App.G, pd = G.pending, p = G.players[pd.queue[0]];
      const cards = [];
      S.STACKS.forEach(k => { const st = p.stacks[k]; if (st) st.cards.forEach(c => { if (pd.stacks.includes(String(c.uid))) cards.push(c); }); });
      UI.modal({
        title: '🚀 Starship passenger: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' may send one augmented Colonist at the isobank on the desperation starship (turn order; at least one passenger is needed). Each augmentation on the Colonist scores 1 VP if the starship exits; the passenger with the most Isotopes in their isovault becomes the commander.</p>' +
          '<div class="col-row">' + cards.map(c => '<button class="btn pick-card" data-u="' + c.uid + '">' + UI.cardThumb(c, { cls: 'col-thumb' }) + '<br>' + esc(HF.cards.stats(c).name) + ' <span class="muted small">(' + (c.aug || []).length + ' augmentations)</span></button>').join('') + '</div>' +
          '<div class="btn-col"><button class="btn ghost" data-u="">Stay behind</button></div>',
        onMount(root, close) { root.addEventListener('click', e => { const b = e.target.closest('button[data-u]'); if (b) { close(); App.act(g => HF.starship.resolvePassenger(g, b.dataset.u || null)); } }); }
      });
    },

    /** The Isobank/Starship placard with the beads of every isovault. */
    board(G) {
      const v = V();
      const src = UI.gfx.src('m4-isobank-board.png');
      if (!src) return '';
      let h = '<div class="ib-board"><img src="' + src + '" alt="Isobank placard" draggable="false">';
      G.players.forEach(p => {
        const pos = POS[p.color] || [50, 50];
        h += '<div class="ib-vault" style="left:' + pos[0] + '%;top:' + pos[1] + '%" data-tip="' + esc(p.name + ': ' + v.vaults[p.idx] + ' Isotope' + (v.vaults[p.idx] === 1 ? '' : 's') + ' in the isovault') + '">' +
          UI.dot(p) + '<div class="ib-beads">' + (v.vaults[p.idx] ? beads(v.vaults[p.idx], 10) : '<span class="muted small">0</span>') + '</div></div>';
      });
      h += '<div class="ib-vault spec" style="left:50%;top:33.6%" data-tip="The speculator\'s isovault: FINAO payments end here; buy one for ' + v.rate + ' Aquas (4D1d)">' + beads(v.speculator, 10) + (v.speculator ? '' : '<span class="small">0</span>') + '</div></div>';
      return h;
    },

    /** The Isobank section: where it is, who is the isobanker, the isototal, the placard and what the current player can do. */
    panel(G) {
      const v = V();
      const noIso = !!(G.config && G.config.noIsobank);
      if (!v && noIso) return '<p class="hint">This game is played without the isobank. Isotope monetization still happens when a Monetization Home Bernal (Lofstrom Loop, or the GEO Elevator Bernal at GEO) is Anchored, or when the first Isotope is produced for a GW/TW thruster at its isostandard Factory (4D1a): then Isotopes at the Bank are worth 10 Aquas and the Exodus contracts unlock. FINAO stays in Aquas.</p>';
      if (!v) return '<p class="hint">No isotope monetization yet: it happens when a Monetization Home Bernal (Lofstrom Loop, or the GEO Elevator Bernal at GEO) is Anchored, or when the first Isotope is produced for a GW/TW thruster at its isostandard Factory (4D1a). It founds the isobank, makes FINAO cost an Isotope and unlocks the Exodus contracts.</p>';
      const banker = v.banker != null ? G.players[v.banker] : null;
      const where = v.node ? '<a data-act="goto" data-node="' + v.node + '">' + esc(v.name) + '</a>' : '<i>none</i>';
      let h = '<div class="ib-head"><b>' + (noIso ? 'Isotope monetization' : v.kind === 'bernal' ? 'Bernal isobank' : v.kind === 'factory' ? 'Factory isobank' : 'No isobank') + '</b>' + (noIso ? ' <span class="small muted">(no isobank in this game: FINAO stays in Aquas)</span>' : ' at ' + where) +
        (v.kind === 'factory' && v.cube != null ? ' (' + UI.pname(G.players[v.cube]) + '’s Factory cube)' : '') +
        (banker ? ' · isobanker ' + UI.pname(banker) + ' ' + med(22) + (v.kind === 'bernal' ? ' <span class="small muted">4 VP</span>' : '') : '') +
        ' · isototal <b>' + v.isototal + '</b> · exchange rate <b>' + v.rate + '</b> Aquas</div>' + (noIso ? '' : Ib.board(G)) + Ib.starship(G);
      const cur = G.players[G.current];
      const idle = !G.move && !G.pending && !G.gameOver;
      if (idle) {
        const stacksAt = S.STACKS.filter(k => cur.stacks[k] && v.node && S.stackNode(cur, k) === v.node && (cur.stacks[k].isoFts || 0) > 0 && !(k === 'leo' && S.homeKey(cur) && S.stackNode(cur, 'leo') !== v.node));
        const gwStacks = S.STACKS.filter(k => k !== 'leo' && cur.stacks[k] && v.node && cur.stacks[k].node === v.node && cur.stacks[k].cards.some(c => !c.crew && HF.cards.deckOf(c.id) === 'gw'));
        h += '<div class="ib-acts"><div class="sec-h">' + UI.pname(cur) + ': ' + (cur.stacks.leo.isoFts || 0) + ' at the Bank' + (noIso ? '' : ' · ' + v.vaults[cur.idx] + ' in the isovault') + '</div>';
        h += '<div class="ib-row"><button class="btn sm" data-ib="sell"' + (v.exchanged || !(cur.stacks.leo.isoFts) ? ' disabled' : '') + ' data-tip="Blue/Gold Exchange (4D1d), once a Turn, free: sell 1 Isotope at your Bank to the Pool">Sell 1 Isotope for ' + v.rate + ' Aquas</button> ' +
          '<button class="btn sm" data-ib="buy"' + (v.exchanged || cur.aquas < v.rate || !v.speculator ? ' disabled' : '') + ' data-tip="Pay Aquas at your Bank to move a speculator\'s Isotope into your ' + (noIso ? 'Bank' : 'isovault') + '">Buy a speculator\'s Isotope for ' + v.rate + ' Aquas</button>' + (v.exchanged ? ' <span class="muted small">used this Turn</span>' : '') + '</div>';
        stacksAt.forEach(k => { h += '<div class="ib-row">' + esc(S.STACK_NAME[k]) + ' carries ' + cur.stacks[k].isoFts + ' ' + UI.goldBead() + ' <input type="number" class="ib-n" data-k="' + k + '" min="1" max="' + cur.stacks[k].isoFts + '" value="' + cur.stacks[k].isoFts + '"> <button class="btn sm primary" data-ib="deposit" data-k="' + k + '" data-tip="Deliver Isotopes to the isobank into your isovault: they are dedicated to the starship and can leave only to fuel your GW/TW thruster (4D2e)">Deposit in my isovault</button></div>'; });
        if (v.vaults[cur.idx] > 0) gwStacks.forEach(k => { h += '<div class="ib-row">' + esc(S.STACK_NAME[k]) + ' has a GW/TW thruster: <input type="number" class="ib-w" data-k="' + k + '" min="1" max="' + v.vaults[cur.idx] + '" value="1"> <button class="btn sm" data-ib="withdraw" data-k="' + k + '" data-tip="Withdraw Isotopes only to fuel a GW/TW thruster of your isostandard (4D2e)">Withdraw to fuel it</button></div>'; });
        const rival = (cur.enterprises || []).some(e => e.id === 'M4N254' && e.side === 'r');
        if (rival) S.STACKS.filter(k => cur.stacks[k] && (cur.stacks[k].isoFts || 0) > 0 && k !== 'leo').forEach(k => { h += '<div class="ib-row"><button class="btn sm" data-ib="rival" data-k="' + k + '" data-tip="Rival Isobank: once a Turn, at your Anchored non-Home Bernal, exchange 1 Isotope for 6 Aquas">' + esc(S.STACK_NAME[k]) + ': exchange 1 Isotope for 6 Aquas (Rival Isobank)</button></div>'; });
        h += '</div>';
      }
      return h;
    },

    /** A dialog with the placard and the actions (the Isobank free action of the Turn tab). */
    open() {
      UI.modal({
        title: '🥇 Isobank', wide: true, body: '<div class="ib-panel"></div>',
        onMount(root) {
          const draw = () => { root.querySelector('.ib-panel').innerHTML = Ib.panel(HF.app.G); };
          draw();
        }
      });
    },

    /* ------------------------------------------------------------------------------------------------ choices of the Exodus contracts */

    /** Life Support Reconfig Team: swap your two Bernal cards between their stacks, or not. */
    swap() {
      const App = HF.app, G = App.G, p = G.players[G.pending.queue[0]];
      UI.modal({
        title: '🔄 Life Support Reconfig Team: ' + esc(p.name), dismissable: false,
        body: '<p>' + UI.pname(p) + ' may swap their two Bernal cards (each moves to the other Bernal Stack).</p>' +
          '<div class="col-row">' + S.BERNALS.filter(k => p.stacks[k]).map(k => { const c = p.stacks[k].cards.find(x => !x.crew && HF.cards.deckOf(x.id) === 'bernal'); return c ? UI.cardThumb(c, { cls: 'col-thumb big' }) : ''; }).join('') + '</div>' +
          '<div class="btn-col"><button class="btn primary" data-y="1">Swap the Bernal cards</button><button class="btn ghost" data-y="">Keep them</button></div>',
        onMount(root, close) { root.addEventListener('click', e => { const b = e.target.closest('button[data-y]'); if (b) { close(); App.act(g => HF.contracts.resolveSwap(g, !!b.dataset.y)); } }); }
      });
    },

    /** Life Support Test Protocol (may), Cyborg Transhumans and Spaceborn Political Rally (must): discard one of your Colonists - not a Felony. */
    discard() {
      const App = HF.app, G = App.G, pd = G.pending, p = G.players[pd.queue[0]];
      const must = pd.max != null;
      const cards = [];
      S.STACKS.forEach(k => { const s = p.stacks[k]; if (s) s.cards.forEach(c => { if (pd.stacks.includes(String(c.uid))) cards.push(c); }); });
      UI.modal({
        title: '⚰ Discard a Colonist: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + (must ? ' must discard one of these Colonists' : ' may discard one of their Colonists') + ' (not a Felony: it goes to the bottom of its queue and exomigration follows).</p>' +
          '<div class="col-row">' + cards.map(c => '<button class="btn pick-card" data-u="' + c.uid + '">' + UI.cardThumb(c, { cls: 'col-thumb' }) + '<br>' + esc(HF.cards.stats(c).name) + '</button>').join('') + '</div>' + (must ? '' : '<div class="btn-col"><button class="btn ghost" data-u="">Keep them all</button></div>'),
        onMount(root, close) { root.addEventListener('click', e => { const b = e.target.closest('button[data-u]'); if (b) { close(); App.act(g => HF.contracts.resolveDiscard(g, b.dataset.u || null)); } }); }
      });
    },

    /** Warden Proving Ground: Promote your Freighter, or gain a Mobile Factory at your Bank. */
    warden() {
      const App = HF.app, G = App.G, pd = G.pending, p = G.players[pd.queue[0]];
      UI.modal({
        title: '🛡 Warden Proving Ground: ' + esc(p.name), dismissable: false,
        body: '<p>' + UI.pname(p) + ' chooses one:</p><div class="btn-col">' +
          (pd.stacks.includes('promote') ? '<button class="btn primary" data-c="promote">Promote your Freighter to its Purple-Side</button>' : '') +
          (pd.stacks.includes('mobile') ? '<button class="btn" data-c="mobile">Gain a Mobile Factory at your Bank</button>' : '') + '</div>',
        onMount(root, close) { root.addEventListener('click', e => { const b = e.target.closest('button[data-c]'); if (b) { close(); App.act(g => HF.contracts.resolveWarden(g, b.dataset.c)); } }); }
      });
    }
  };

  UI.isobank = Ib;

  // The buttons of the panel (in the Contracts tab or the dialog): one listener for both.
  document.addEventListener('click', e => {
    const ss = e.target.closest && e.target.closest('[data-ss]');
    if (ss && !ss.disabled) {
      const dlg = ss.closest('.modal-wrap');
      if (ss.dataset.ss === 'launch') HF.app.act(g => HF.starship.launch(g));
      else if (ss.dataset.ss === 'load-iso') { const x = (ss.closest('.ib-panel') || document).querySelector('.ss-n[data-k="' + ss.dataset.k + '"]'); HF.app.act(g => HF.starship.load(g, ss.dataset.k, null, x ? +x.value || 0 : 0)); return; }
      else if (ss.dataset.ss === 'load-col') { HF.app.act(g => HF.starship.load(g, ss.dataset.k, +ss.dataset.i, 0)); return; }
      else HF.app.act(g => HF.movement.startStarship(g, ss.dataset.ss === 'fly-ab'));
      if (dlg) { const x = dlg.querySelector('.modal-x'); if (x) x.click(); }
      return;
    }
    const b = e.target.closest && e.target.closest('[data-ib]');
    if (!b || b.disabled) return;
    const root = b.closest('.ib-panel') || document;
    const k = b.dataset.k;
    const n = sel => { const x = root.querySelector(sel + '[data-k="' + k + '"]'); return x ? +x.value || 0 : 0; };
    const A = HF.isobank;
    switch (b.dataset.ib) {
      case 'sell': HF.app.act(g => A.exchange(g, 'sell')); break;
      case 'buy': HF.app.act(g => A.exchange(g, 'buy')); break;
      case 'deposit': HF.app.act(g => A.deposit(g, k, n('.ib-n'))); break;
      case 'withdraw': HF.app.act(g => A.withdraw(g, k, n('.ib-w'))); break;
      case 'rival': HF.app.act(g => A.rival(g, k)); break;
    }
  });
})(window.HF);
