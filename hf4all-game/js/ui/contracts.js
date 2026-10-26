/*
 * Module 4 - Exodus: contracts. The contract decks and the Exodus placard, the Sunspot Cycle with the players' timepieces, the contract
 * auction that ends a Fundraise (bids in years), each player's contract and enterprises, the late fee prompt and the default chit.
 * The server decides every rule: view.contracts = { step, players, defaultHolder, defaultSide, gold, exodusOpen, bidBlocks, fulfill };
 * G.contracts = the decks, G.players[i].contract / .enterprises, G.pending of type contractAuction / contractLate / contractInsure.
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const esc = HF.escape;

  const DECK_NAME = { 'authority-equality': 'Equality - Authority', 'honor-unity': 'Honor - Unity', 'individuality-freedom': 'Individuality - Freedom', exodus: 'Exodus' };
  const DECK_TEXT = {
    'authority-equality': 'Science projects and megaprojects. Cybernetics: wardens or goo.',
    'honor-unity': 'Military contracts and government grants. Cybernetics: batteries or engine.',
    'individuality-freedom': 'Tourists and trillionaires, human or avatar passengers. Cybernetics: life-support or jars.',
    exodus: 'Project Exodus contracts: locked until the isobank is founded.'
  };
  const SHAPE_NAME = { goo: 'Domesticated goo', wardens: 'Wardens', lifesupport: 'Life-support', jars: 'Hibernation jars', batteries: 'Batteries', engine: 'Engine' };
  const ideoName = id => (HF_RULES.ideologies.find(i => i.id === id) || { name: id }).name;

  const V = () => ((HF.app && HF.app.V) || {}).contracts || null;
  const info = pi => { const v = V(); return v ? v.players[pi] : null; };

  const Ct = {
    view: V,

    /** Is Module 4 in play? */
    on(G) { return !!(G && G.contracts); },

    /** Timepiece picture of a player (clock side, or the ringing deadbeat side), or null without the graphics. */
    timepiece(p, late, size) {
      const src = UI.gfx.src('m4-timepiece-' + UI.gfx.vcol(p) + (late ? '-b' : '') + '.png');
      return src ? '<img class="tp-img" style="width:' + (size || 22) + 'px" src="' + src + '" alt="" draggable="false" onerror="this.remove()">'
        : '<span class="tp-dot' + (late ? ' late' : '') + '" style="--pc:' + S.color(p) + '">' + (late ? '!' : '◔') + '</span>';
    },

    /** The default chit on its blue (-3 VP) or gold (-6 VP) side. */
    chit(side, size) {
      const src = UI.gfx.src(side === 'r' ? 'm4-default-chit-b.png' : 'm4-default-chit.png');
      const vp = side === 'r' ? -6 : -3;
      return src ? '<img class="chit-img" style="width:' + (size || 30) + 'px" src="' + src + '" alt="' + vp + ' VP" draggable="false" onerror="this.remove()">'
        : '<span class="chit-dot ' + (side === 'r' ? 'gold' : 'blue') + '">' + vp + '</span>';
    },

    /** A cybernetics shape icon (the augmentation chit, front side) with its name on hover. */
    shape(s, size) {
      const src = UI.gfx.src('m4-augment-' + s + '.png');
      return '<span class="shape-ico" data-tip="' + esc(SHAPE_NAME[s] || s) + '">' + (src ? '<img src="' + src + '" style="height:' + (size || 18) + 'px" alt="" onerror="this.parentNode.textContent=\'' + esc(SHAPE_NAME[s] || s) + '\'">' : esc(SHAPE_NAME[s] || s)) + '</span>';
    },

    /** The text body of a contract side, for the drawn card and the tooltips. */
    body(s) {
      if (!s || !s.dest) return '';
      return '<div class="ct-body">' +
        '<div class="ct-row"><b>Destination:</b> ' + esc(s.dest) + '</div>' +
        (s.when ? '<div class="ct-row"><b>When fulfilling:</b> ' + esc(s.when) + '</div>' : '') +
        (s.ability ? '<div class="ct-row"><b>Fulfilled ability:</b> ' + esc(s.ability) + '</div>' : '') +
        '<div class="ct-row ct-nums"><span data-tip="Victory points when fulfilled">' + s.vp + ' VP</span><span data-tip="Late fee a Turn once late">⏰ ' + s.late + '</span><span data-tip="Cash advance in Aquas">💧 ' + s.adv + '</span>' +
        (s.human ? '<span data-tip="Humans on board: a manned contract is Human; decommissioning it makes it default">▲ manned</span>' : '') +
        (s.tophat ? '<span data-tip="Tophat: the Stack can enter one Hazard a Turn without paying FINAO">🎩</span>' : '') +
        (s.felony ? '<span data-tip="Felony: the Stack may commit Felonies">☠</span>' : '') +
        (s.icons || []).map(i => Ct.shape(i, 16)).join('') + '</div></div>';
    },

    /** Years left before the contract is late (negative = late), from its record. */
    yearsLeft(G, rec) { return rec.deadline - G.year; },

    /** One line about a player's contract: where it is, how long it has, what is paid. */
    contractLine(G, pi) {
      const inf = info(pi);
      if (!inf || !inf.contract) return '';
      const c = inf.contract;
      const s = HF.cards.sideStats(c.id, c.side);
      const left = c.deadline - G.year;
      const when = c.defaulted ? '<b class="bad">default contract</b> (in the Hand, never fulfilled)' : c.late ? '<b class="bad">late</b>: the deadline was year ' + c.deadline : left === 0 ? 'due <b>this year</b>' : 'due in year <b>' + c.deadline + '</b> (' + left + ' year' + (left === 1 ? '' : 's') + ' left)';
      const steps = (c.texts || []).map((t, i) => '<div class="ct-step-row' + (i < c.step || (c.reached && c.step >= c.steps) ? ' done' : i === c.step ? ' next' : '') + '">' + (i < c.step ? '✓' : i === c.step ? '▸' : '·') + ' ' + esc(HF.cap(t)) + '</div>').join('') +
        (c.ret ? '<div class="ct-step-row' + (c.reached ? ' next' : '') + '">' + (c.reached ? '▸' : '·') + ' back to your Bank or LEO</div>' : '');
      return '<div class="ct-line">' + UI.cardThumb({ id: c.id, side: c.side }, { cls: 'ct-thumb' }) + '<div><b>' + esc(s.name) + '</b> <span class="muted small">' + (c.where === 'hand' ? 'in the Hand' : 'in ' + esc(S.STACK_NAME[c.where] || c.where)) + (c.boosted ? '' : ', never boosted') + '</span><br>' + when + (c.defaulted ? '' : '<div class="ct-steps" data-tip="Destination: announce each step as a free action when the Stack is there">' + steps + '</div>') +
        '<br><span class="small">paid <b>' + c.paid + '</b> of <b>' + c.owed + '</b> Aquas · still owed <b>' + c.debt + '</b>' + (c.late || c.defaulted ? ' · late fee ' + s.late : '') + '</span></div></div>';
    },

    /** The fulfilled contracts (enterprises) of a player as a splay of thumbnails. */
    enterprises(G, p) {
      const list = p.enterprises || [];
      const port = (info(p.idx) || {}).portfolio || [...new Set(list.flatMap(e => HF.cards.sideStats(e.id, e.side).icons || []))];
      if (!list.length && !port.length) return '<span class="muted small">no fulfilled contracts</span>';
      const df = (V() || {}).deferred || {};
      const abil = list.map(e => { const s = HF.cards.sideStats(e.id, e.side); return s.ability ? '<div class="ct-abil' + (df[e.id + e.side] ? ' off' : '') + '" data-tip="' + esc(df[e.id + e.side] ? 'Not in force yet: ' + df[e.id + e.side] : 'In force') + '">' + (df[e.id + e.side] ? '⏳' : '✔') + ' <b>' + esc(s.name) + '</b>: ' + esc(s.ability) + '</div>' : ''; }).join('');
      const cubes = e => (e.partners || []).map(pi => UI.smallCube(S.color(G.players[pi]), 16)).join('');
      return '<div class="ct-splay">' + list.map(e => '<span class="ct-ent-wrap">' + UI.cardThumb({ id: e.id, side: e.side }, { cls: 'ct-ent' }) +
        ((e.partners || []).length ? '<span class="ct-partners" data-tip="Partner delegates: ' + esc(e.partners.map(pi => G.players[pi].name).join(', ')) + ' (4B8a)">' + cubes(e) + '</span>' : '') + '</span>').join('') + '</div>' + abil +
        '<div class="small muted">' + list.reduce((n, e) => n + HF.cards.sideStats(e.id, e.side).vp, 0) + ' VP · ' + '<span data-tip="Portfolio (4B8d): the cybernetics of your enterprises and of the partner enterprises you have a delegate on - needed to implant augmentations">portfolio</span> ' + port.map(i => Ct.shape(i, 14)).join(' ') + '</div>';
    },

    /* ------------------------------------------------------------------------------------------------ the Sunspot Cycle with timepieces */

    /** The 12 spaces of a Solar Cycle with the Sunspot Cube and the players' timepieces (the year each stands on). */
    ring(G, size) {
      const spaces = HF_RULES.cycle.spaces;
      const col = { blue: '#3b82f6', yellow: '#eab308', red: '#ef4444' };
      const v = V();
      const R1 = 92, R0 = 58, RT = 75;
      const at = (i, r) => { const a = ((i + 0.5) / 12) * 2 * Math.PI - Math.PI / 2; return [100 + r * Math.cos(a), 100 + r * Math.sin(a)]; };
      let s = '<svg class="ct-ring" viewBox="0 0 200 200" width="' + (size || 200) + '" height="' + (size || 200) + '">';
      spaces.forEach((sp, i) => {
        const a0 = (i / 12) * 2 * Math.PI - Math.PI / 2, a1 = ((i + 1) / 12) * 2 * Math.PI - Math.PI / 2;
        const p = (r, a) => (100 + r * Math.cos(a)).toFixed(1) + ',' + (100 + r * Math.sin(a)).toFixed(1);
        s += '<path d="M' + p(R0, a0) + ' L' + p(R1, a0) + ' A' + R1 + ',' + R1 + ' 0 0 1 ' + p(R1, a1) + ' L' + p(R0, a1) + ' A' + R0 + ',' + R0 + ' 0 0 0 ' + p(R0, a0) + 'Z" fill="' + col[sp.season] + '" opacity="' + (i === G.cyclePos ? 1 : 0.42) + '" stroke="#0b0f1a" stroke-width="2"/>';
        if (sp.event) { const [x, y] = at(i, R1 - 6); s += '<circle cx="' + x.toFixed(1) + '" cy="' + y.toFixed(1) + '" r="3" fill="#fff"/>'; }
      });
      const [cx, cy] = at(G.cyclePos, R0 - 9);
      s += '<rect x="' + (cx - 6).toFixed(1) + '" y="' + (cy - 6).toFixed(1) + '" width="12" height="12" fill="' + S.color(G.players[G.firstPlayer]) + '" stroke="#000" stroke-width="2"><title>The Sunspot Cube: Year ' + G.year + '</title></rect>';
      // timepieces: the year Y stands on the space (Y - 1) mod 12 of the cycle the cube is in (Y never lies more than a cycle ahead)
      const here = {};
      G.players.forEach(p => {
        if (!p.contract) return;
        const c = p.contract;
        const i = ((c.deadline - 1) % 12 + 12) % 12;
        const k = here[i] = (here[i] || 0) + 1;
        const [x, y] = at(i, RT - (k - 1) * 14);
        const src = UI.gfx.src('m4-timepiece-' + UI.gfx.vcol(p) + (c.late ? '-b' : '') + '.png');
        const tip = esc(p.name + ': ' + HF.cards.sideStats(c.id, c.side).name + ' - year ' + c.deadline + (c.late ? ' (late)' : ''));
        s += src ? '<image href="' + src + '" x="' + (x - 11).toFixed(1) + '" y="' + (y - 11).toFixed(1) + '" width="22" height="22" data-tip="' + tip + '"/>'
          : '<circle cx="' + x.toFixed(1) + '" cy="' + y.toFixed(1) + '" r="8" fill="' + S.color(p) + '" stroke="' + (c.late ? '#f33' : '#fff') + '" stroke-width="2.5" data-tip="' + tip + '"/>';
      });
      // child chits (4C5b): the year the child comes of age, on the same ring as the timepieces
      G.players.forEach(p => {
        if (!p.child) return;
        const i = ((p.child.year - 1) % 12 + 12) % 12;
        const k = here[i] = (here[i] || 0) + 1;
        const [x, y] = at(i, RT - (k - 1) * 14);
        const src = UI.gfx.src('m4-child-' + UI.gfx.vcol(p) + '.png');
        const tip = esc(p.name + ': child chit - comes of age after year ' + p.child.year);
        s += src ? '<image href="' + src + '" x="' + (x - 9).toFixed(1) + '" y="' + (y - 9).toFixed(1) + '" width="18" height="18" data-tip="' + tip + '"/>'
          : '<rect x="' + (x - 5).toFixed(1) + '" y="' + (y - 5).toFixed(1) + '" width="10" height="10" rx="5" fill="' + S.color(p) + '" stroke="#fff" stroke-width="2" data-tip="' + tip + '"/>';
      });
      return s + '<circle cx="100" cy="100" r="46" fill="#ffd34d"/><text x="100" y="112" text-anchor="middle" font-size="36" font-weight="700" fill="#5a3b00">' + G.seniority + '</text></svg>';
    },

    /* ------------------------------------------------------------------------------------------------ the Contracts tab */

    deckBlock(G, deck, dv) {
      const locked = deck === 'exodus' && !G.contracts.exodusOpen;
      const dname = DECK_NAME[deck];
      let h = '<div class="deck-col ct-deck' + (dv && !dv.ok && V() && V().step && V().step.ok ? ' off' : '') + '"><div class="deck-h" style="--deck:' + (deck === 'exodus' ? '#a98fd6' : '#4aa3df') + '">' + esc(dname) + ' <span class="muted">' + G.contracts.decks[deck].length + '</span></div>';
      if (locked) {
        const src = UI.gfx.src('m4-starship.png');
        h += '<div class="ct-locked" data-tip="The starship chit covers the Exodus deck: it is locked and not inspired until the isobank is founded.">' + (src ? '<img src="' + src + '" alt="" onerror="this.remove()">' : '') + '<div class="muted small">🔒 locked</div></div>';
      } else if (G.contracts.decks[deck].length) {
        const top = G.contracts.decks[deck][0];
        const side = deck === 'exodus' ? ((G.contracts.exodusSides || {})[top] || 'f') : (G.contracts.gold ? 'r' : 'f');
        h += UI.cardFull(HF.cards.sideStats(top, side), { footer: '<div class="card-actions"><button class="btn xs" data-act="card-detail" data-id="' + top + '">Both sides</button></div>' });
      }
      return h + '<div class="muted small">' + esc(DECK_TEXT[deck]) + '</div></div>';
    },

    /** The Contracts tab: decks, the Sunspot Cycle with timepieces, every player's contract and enterprises, the default chit. */
    tab(G) {
      const v = V();
      if (!v) return '<p class="hint">Module 4 is not in play.</p>';
      let h = '<p class="hint">Contracts are auctioned after a Fundraise, bidding <b>years</b> down from 10: the lowest bid wins and gets the cash advance at once, but must fulfill the contract by that year ' +
        '(a timepiece stands on the Sunspot Cycle) or pay late fees. The decks show their ' + (v.gold ? '<b>gold</b>' : '<b>blue</b>') + ' side' + (v.gold ? ' (the first isostandard flipped them)' : ' until the first isostandard is established') + '.</p>';
      const step = v.step;
      if (step && step.ok && G.current != null && !G.pending) h += '<div class="btn-row"><button class="btn primary sm" data-act="contract-step">🔨 Contract auction…</button></div>';
      const decks = (step ? step.decks : []).reduce((m, d) => { m[d.deck] = d; return m; }, {});
      h += '<div class="card-grid">' + ['authority-equality', 'honor-unity', 'individuality-freedom', 'exodus'].map(d => Ct.deckBlock(G, d, decks[d])).join('') + '</div>';
      const mk = UI.gfx.src('m4-exodus-market.png');
      if (mk) h += '<details class="ct-market"><summary>The Exodus Market placard</summary><img src="' + mk + '" alt="" loading="lazy" onerror="this.remove()"></details>';
      h += '<section><div class="sec-h">Sunspot Cycle <small class="muted">timepieces stand on the year their contract is due</small></div><div class="ct-ring-row">' + Ct.ring(G, 220) + '<div class="ct-legend">' +
        G.players.map(p => '<div>' + Ct.timepiece(p, p.contract && p.contract.late, 18) + ' ' + UI.pname(p) + ' ' + (p.contract ? '<span class="small">' + esc(HF.cards.sideStats(p.contract.id, p.contract.side).name) + ' · year ' + p.contract.deadline + (p.contract.late ? ' <b class="bad">late</b>' : '') + '</span>' : '<span class="muted small">timepiece free</span>') + '</div>').join('') +
        G.players.filter(p => p.child).map(p => '<div>' + UI.augment.childImg(p, 16) + ' ' + UI.pname(p) + ' <span class="small">child chit: of age after year ' + p.child.year + '</span></div>').join('') +
        '<div class="ct-chit">' + (v.defaultHolder != null ? Ct.chit(v.defaultSide, 34) + ' <span>' + UI.pname(G.players[v.defaultHolder]) + ' holds the default chit (' + (v.defaultSide === 'r' ? '-6' : '-3') + ' VP): no bids on manned contracts</span>' : '<span class="muted small">Nobody holds the default chit.</span>') + '</div></div></div></section>';
      h += '<section><div class="sec-h">Isobank and isotope monetization</div><div class="ib-panel">' + UI.isobank.panel(G) + '</div></section>';
      h += '<section><div class="sec-h">Contracts and enterprises</div>' + S.order(G).map(pi => {
        const p = G.players[pi];
        return '<div class="ct-player" style="--pc:' + S.color(p) + '"><div class="ct-ph">' + UI.pname(p) + ' ' + Ct.timepiece(p, p.contract && p.contract.late, 18) + '</div>' +
          (p.contract ? Ct.contractLine(G, pi) : '<div class="muted small">No unfulfilled contract: the timepiece is free to bid.</div>') + '<div class="ct-ent">' + Ct.enterprises(G, p) + '</div></div>';
      }).join('') + '</section>';
      return h;
    },

    /** The Contract auction block of the Turn tab, right after a Fundraise. */
    turnStep(G) {
      const v = V();
      if (!v || G.turn.op !== 'fundraise' || G.pending) return '';
      const st = v.step;
      if (!st) return '';
      if (G.turn.contractDone) return '<div class="step-sub ct-step"><span class="state done">✓ contract auction over</span></div>';
      return '<div class="step-sub ct-step">🔨 <b>Contract auction</b> <small>last step of the Fundraise</small> ' +
        (st.ok ? '<button class="btn primary sm" data-act="contract-step">Contract auction…</button> <button class="btn sm" data-act="contract-abandon">No auction</button>'
          : '<span class="state na" data-tip="' + esc(st.why || '') + '">not possible</span> <button class="btn sm" data-act="contract-abandon">Done</button>') + '</div>';
    },

    /** The Turn tab line about the current player's own contract, with the Fulfill buttons. */
    turnLine(G, p) {
      const v = V();
      if (!v) return '';
      let h = '';
      if (p.contract) h += '<div class="step-sub ct-mine">' + Ct.contractLine(G, p.idx) + '</div>';
      if (v.defaultHolder === p.idx) h += '<div class="step-sub ct-mine">' + Ct.chit(v.defaultSide, 26) + ' you hold the default chit (' + (v.defaultSide === 'r' ? '-6' : '-3') + ' VP): no bids on manned contracts.</div>';
      return h;
    },

    /** The fulfilled-contracts area and contract of a player on the playmat. */
    matHtml(G, p) {
      const v = V();
      if (!v) return '';
      return '<div class="pm-sec"><div class="pm-sec-h">Contracts ' + Ct.timepiece(p, p.contract && p.contract.late, 18) + (v.defaultHolder === p.idx ? ' ' + Ct.chit(v.defaultSide, 22) : '') + '</div>' +
        (p.contract ? Ct.contractLine(G, p.idx) : '<div class="muted small">no unfulfilled contract</div>') + '<div class="ct-ent">' + Ct.enterprises(G, p) + '</div></div>';
    },

    /** Free action buttons of the Turn tab: announce / fulfill the contract in a stack. */
    freeActions(G) {
      const v = V();
      const out = [];
      if (!v) return out;
      for (const f of v.fulfill || []) {
        const s = HF.cards.sideStats(f.id, G.players[G.current].contract.side);
        const last = f.step + 1 >= f.steps && !(f.ret && !f.reached);
        const label = f.reached || f.step >= f.steps ? '📜 Fulfill (back at the Bank)' : f.steps > 1 ? '📜 Announce step ' + (f.step + 1) + ' of ' + f.steps : last ? '📜 Fulfill contract' : '📜 Announce destination';
        out.push({ act: 'contract-fulfill', label, tip: 'Announce the destination of ' + s.name + ' (a Glitch Trigger): ' + s.dest, ok: f.ok, why: f.why, data: ' data-key="' + f.key + '" data-idx="' + f.idx + '"' });
      }
      return out;
    },

    /* ------------------------------------------------------------------------------------------------ the auction step dialog */

    /** After a Fundraise: offer the contract auction (once per Fundraise). `next` continues the chain of after-effects. */
    offer(next) {
      const App = HF.app;
      App.ui.contractOffer = false;
      const v = V();
      if (v && v.step && v.step.ok && !App.G.turn.contractDone) Ct.stepDialog();
      if (next) next();
    },

    stepDialog() {
      const App = HF.app;
      const G = App.G, v = V();
      if (!v || !v.step) return;
      const st = v.step;
      const p = G.players[G.current];
      const laws = ((HF.politics.view() || {}).activeLaws || []).map(ideoName);
      const body = '<p>' + UI.pname(p) + ' may auction one contract: choose a deck that shares an ideology with the Active Law' + (laws.length ? ' (<b>' + esc(laws.join(', ')) + '</b>)' : ' (none: centrist matches no deck)') +
        '. You may discard the top card of the deck first (Proposal Review), then auction the top card or give up. Bids are in <b>years</b>, starting at <b>' + st.startBid + '</b>; the lowest bid wins.</p>' +
        '<div class="card-grid ct-pick">' + st.decks.map(d => {
          const locked = d.deck === 'exodus' && !G.contracts.exodusOpen;
          const on = d.ok && !locked;
          const why = d.why || '';
          let h = '<div class="deck-col' + (on ? '' : ' off') + '"><div class="deck-h" style="--deck:' + (d.deck === 'exodus' ? '#a98fd6' : '#4aa3df') + '">' + esc(DECK_NAME[d.deck]) + ' <span class="muted">' + d.count + '</span></div>';
          if (d.top && !locked) h += UI.cardFull(HF.cards.sideStats(d.top, d.side), { footer: '<div class="card-actions">' +
            (on ? '<button class="btn xs" data-d="discard" data-deck="' + d.deck + '"' + (st.reviewed ? ' disabled' : '') + ' data-tip="Proposal Review: put this card at the bottom of the deck">Discard top card</button>' +
              '<button class="btn xs primary" data-d="auction" data-deck="' + d.deck + '"' + (d.manned && G.contracts.defaultHolder === p.idx ? ' disabled data-tip="The default chit bars you from auctioning a manned contract"' : '') + '>Auction this</button>' : '<span class="muted small">' + esc(why) + '</span>') + '</div>' });
          else h += '<p class="muted small">' + (locked ? '🔒 ' : '') + esc(why) + '</p>';
          return h + '</div>';
        }).join('') + '</div>' + (st.reviewed ? '<p class="hint">You reviewed the <b>' + esc(DECK_NAME[st.reviewed]) + '</b> deck.</p>' : '');
      UI.modal({
        title: '🔨 Contract auction', wide: true, body,
        buttons: [{ label: 'No auction', onClick: c => { c(); App.act(g => HF.contracts.abandon(g)); } }, { label: 'Decide later', kind: 'ghost' }],
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-d]');
            if (!b || b.disabled) return;
            close();
            if (b.dataset.d === 'discard') App.act(g => HF.contracts.discardTop(g, b.dataset.deck), () => Ct.stepDialog());
            else App.act(g => HF.contracts.startAuction(g, b.dataset.deck));
          });
        }
      });
    },

    /* ------------------------------------------------------------------------------------------------ the live auction (years, lowest wins) */

    /**
     * Live contract auction: the device goes around the table from the initiator, who opens at the starting bid. Each player who may bid
     * lowers the bid (to 0 or more), matches it, holds or passes; the auction ends when every player still in has acted since the last
     * change. The lowest bid wins; ties: the initiator, the Marketeer always, otherwise the initiator chooses.
     */
    auction() {
      const App = HF.app;
      const g = App.G, pd = g.pending, v = V();
      const order = S.order(g);
      const start = order.indexOf(pd.initiator);
      const ring = order.slice(start).concat(order.slice(0, start));
      const blocks = v.bidBlocks || [];
      const seq = ring.filter(pi => !blocks[pi]);
      const S0 = pd.amount;
      let st = { bids: { [pd.initiator]: S0 }, passed: {}, acted: { [pd.initiator]: true }, turn: 0, low: S0, log: [{ pi: pd.initiator, t: 'opens at ' + S0 + ' year' + (S0 === 1 ? '' : 's') }], tie: null };
      const undo = [];
      const P = pi => g.players[pi];
      const active = () => seq.filter(pi => !st.passed[pi]);
      const done = () => active().every(pi => st.acted[pi]);
      const leaders = () => Object.keys(st.bids).map(Number).filter(pi => st.bids[pi] === st.low);
      const marketeer = pi => S.privilegeActive(g, P(pi), 'marketeer');
      const winner = () => {
        const tied = leaders();
        if (tied.length === 1) return tied[0];
        const mk = tied.filter(marketeer);
        if (tied.includes(pd.initiator) && !mk.some(k => k !== pd.initiator)) return pd.initiator;
        if (mk.length === 1) return mk[0];
        return st.tie != null && tied.includes(st.tie) ? st.tie : null;
      };
      const advance = () => { for (let k = 1; k <= seq.length; k++) { const i = (st.turn + k) % seq.length; if (!st.passed[seq[i]]) { st.turn = i; return; } } };
      st.turn = Math.max(0, seq.indexOf(pd.initiator));
      advance();
      const act = (pi, kind, n) => {
        undo.push(JSON.stringify(st));
        if (kind === 'lower') { st.bids[pi] = n; st.low = n; st.acted = { [pi]: true }; st.log.push({ pi, t: 'lowers to ' + n }); }
        else if (kind === 'match') { st.bids[pi] = st.low; st.acted[pi] = true; st.log.push({ pi, t: 'matches ' + st.low }); }
        else if (kind === 'hold') { st.acted[pi] = true; st.log.push({ pi, t: 'holds at ' + st.bids[pi] }); }
        else { st.passed[pi] = true; st.acted[pi] = true; st.log.push({ pi, t: st.bids[pi] === st.low ? 'stands at ' + st.bids[pi] + ' (done bidding)' : 'passes' }); }
        if (!done()) advance();
        draw();
      };
      const side = (g.contracts.exodusSides && pd.deck === 'exodus') ? (g.contracts.exodusSides[pd.card] || 'f') : (g.contracts.gold ? 'r' : 'f');
      const lot = HF.cards.sideStats(pd.card, side);
      let root;
      const draw = () => {
        const body = root.querySelector('.modal-body');
        const cur = seq[st.turn];
        const fin = done();
        const w = fin ? winner() : null;
        let h = '<div class="auction live-auc ct-auc"><div class="la-card"><div class="auc-lot">' + UI.cardFull(lot) + '<button class="btn xs" data-a="both">See both sides</button></div></div><div class="la-main">';
        h += '<div class="la-high">Lowest bid <b class="la-amt">' + st.low + '</b> year' + (st.low === 1 ? '' : 's') + ' (the timepiece goes to year <b>' + (g.year + st.low) + '</b>) · ' + leaders().map(pi => UI.pname(P(pi))).join(' · ') + '</div>';
        h += '<div class="la-rows">' + ring.map(pi => {
          const p = P(pi);
          const can = seq.includes(pi);
          const isCur = can && !fin && pi === cur;
          const bid = st.bids[pi];
          let status = '';
          if (!can) status = '<span class="muted small" data-tip="' + esc(blocks[pi] || 'cannot bid') + '">cannot bid</span>';
          else if (st.passed[pi]) status = '<span class="muted small">' + (bid === st.low ? 'stands' : 'passed') + '</span>';
          else if (fin) status = '';
          else if (isCur) status = '<span class="la-turn">to act</span>';
          else if (st.acted[pi]) status = '<span class="muted small">✓</span>';
          let row = '<div class="la-row' + (isCur ? ' cur' : '') + (can ? '' : ' off') + '" style="--pc:' + S.color(p) + '"><div class="la-who">' + UI.pname(p) + (pi === pd.initiator ? ' <span class="tag">initiator</span>' : '') + (marketeer(pi) ? ' <span class="tag" data-tip="Marketeer: wins every tie">marketeer</span>' : '') + '</div>' +
            '<div class="la-aq">' + Ct.timepiece(p, false, 16) + '</div><div class="la-bid">' + (bid != null ? '<b' + (bid === st.low ? ' class="lead"' : '') + '>' + bid + '</b>' : '<span class="muted">-</span>') + '</div><div class="la-st">' + status + '</div></div>';
          if (isCur) {
            const canLower = st.low > 0;
            row += '<div class="la-ctl" style="--pc:' + S.color(p) + '">' +
              (canLower ? '<div class="la-step"><button class="btn xs" data-a="dec">−</button><input type="number" class="la-n" min="0" max="' + (st.low - 1) + '" value="' + (st.low - 1) + '"><button class="btn xs" data-a="inc">+</button></div>' +
                '<button class="btn sm primary" data-a="lower" data-p="' + pi + '">Lower</button>' : '<span class="muted small">cannot go lower than 0</span>') +
              (bid !== st.low ? '<button class="btn sm" data-a="match" data-p="' + pi + '">Match ' + st.low + '</button>' : '<button class="btn sm" data-a="hold" data-p="' + pi + '">Hold</button>') +
              '<button class="btn sm ghost" data-a="pass" data-p="' + pi + '">Pass</button></div>';
          }
          return row;
        }).join('') + '</div>';
        if (fin) {
          const tied = leaders();
          if (w == null) h += '<div class="la-end"><b>Tie at ' + st.low + '.</b> ' + esc(P(pd.initiator).name) + ' (initiator) chooses the winner:<div class="btn-row">' + tied.map(pi => '<button class="btn sm" data-a="tie" data-p="' + pi + '">' + UI.dot(P(pi)) + ' ' + esc(P(pi).name) + '</button>').join('') + '</div></div>';
          else h += '<div class="la-end"><b>' + esc(P(w).name) + '</b> wins at <b>' + st.low + '</b> year' + (st.low === 1 ? '' : 's') + (tied.length > 1 ? ' <span class="muted small">(tie: ' + (w === pd.initiator ? 'initiator' : marketeer(w) ? 'Marketeer' : 'initiator’s choice') + ')</span>' : '') +
            ' - takes the <b>' + lot.adv + ' Aqua</b> advance' + (w !== pd.initiator ? ' (1 of it goes to ' + esc(P(pd.initiator).name) + ' as finder’s fee)' : '') + '.</div>';
        }
        h += '<div class="la-log">' + st.log.slice(-8).map(e => '<div>' + UI.dot(P(e.pi)) + ' ' + esc(P(e.pi).name) + ' ' + e.t + '</div>').join('') + '</div></div></div>';
        body.innerHTML = h;
        const foot = root.querySelector('.modal-foot');
        foot.querySelector('[data-a="undo"]').disabled = !undo.length;
        const award = foot.querySelector('[data-a="award"]');
        award.disabled = !(fin && w != null);
        award.innerHTML = fin && w != null ? 'Award to ' + esc(P(w).name) + ' ▸' : 'Award contract';
        const n = body.querySelector('.la-n');
        if (n) n.focus();
      };
      UI.modal({
        title: '🔨 Contract auction · ' + esc(lot.name), wide: true, dismissable: false, cls: 'live', body: '',
        buttons: [
          { label: '↶ Undo bid', onClick: () => { if (undo.length) { st = JSON.parse(undo.pop()); draw(); } } },
          { label: 'Award contract', kind: 'primary', onClick: c => {
            if (!(done() && winner() != null)) return;
            const w = winner(), bids = {};
            for (const k in st.bids) bids[k] = st.bids[k];
            c();
            App.act(g2 => HF.contracts.resolveAuction(g2, bids, w));
          } }
        ],
        onMount(r) {
          root = r;
          const foot = r.querySelector('.modal-foot');
          foot.children[0].dataset.a = 'undo';
          foot.children[1].dataset.a = 'award';
          r.addEventListener('click', e => {
            const b = e.target.closest('.modal-body [data-a]');
            if (!b) return;
            const a = b.dataset.a;
            const pi = b.dataset.p != null ? +b.dataset.p : null;
            const inp = r.querySelector('.la-n');
            if (a === 'both') return UI.showCard(pd.card);
            if (a === 'inc' || a === 'dec') { inp.value = Math.max(+inp.min, Math.min(+inp.max, +inp.value + (a === 'inc' ? 1 : -1))); return; }
            if (a === 'lower') {
              const n = Math.floor(+inp.value);
              if (!(n >= 0 && n <= +inp.max)) return UI.toast('Bid between 0 and ' + inp.max + ' years.', 'bad');
              return act(pi, 'lower', n);
            }
            if (a === 'match' || a === 'hold' || a === 'pass') return act(pi, a);
            if (a === 'tie') { st.tie = pi; draw(); }
          });
          r.addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.classList.contains('la-n')) { e.preventDefault(); r.querySelector('[data-a="lower"]').click(); } });
          draw();
        }
      });
    },

    /* ------------------------------------------------------------------------------------------------ late fee, insurance */

    /** The start-of-Turn late fee: pay up to the fee onto the contract; less than the whole fee defaults it. */
    late() {
      const App = HF.app;
      const G = App.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi];
      const c = info(pi).contract;
      const s = HF.cards.sideStats(c.id, c.side);
      const def = c.defaulted;
      let n = pd.max;
      UI.modal({
        title: '⏰ Late fee: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + '’s contract <b>' + esc(s.name) + '</b> ' + (def ? 'is a <b>default contract</b>: paying it off is optional, but only paid-off contracts free the timepiece and the debt counts against you at the end.' :
          'is <b>late</b>. Pay the late fee of <b>' + pd.amount + ' Aqua' + (pd.amount === 1 ? '' : 's') + '</b> now - or default: the contract goes back to your Hand for good (it can never be fulfilled), keeps what is paid and you take the default chit.') + '</p>' +
          '<div class="ct-late">' + UI.cardThumb({ id: c.id, side: c.side }, { cls: 'boost-thumb' }) + '<div class="small">Paid <b>' + c.paid + '</b> of <b>' + c.owed + '</b> · owed <b>' + c.debt + '</b><br>You have <b>' + p.aquas + '</b> Aquas.' + (c.boosted ? '' : '<br><span class="muted">Never boosted: you repay twice the advance.</span>') + '</div></div>' +
          '<div class="btn-col"><button class="btn primary" data-pay="' + pd.max + '">Pay ' + pd.max + ' Aqua' + (pd.max === 1 ? '' : 's') + (pd.max < pd.amount ? ' (all you have: less than the fee)' : '') + '</button>' +
          (pd.max > 1 ? '<div class="la-step"><button class="btn xs" data-a="dec">−</button><input type="number" class="la-n" min="0" max="' + pd.max + '" value="' + Math.max(0, pd.max - 1) + '"><button class="btn xs" data-a="inc">+</button><button class="btn" data-a="part">Pay this part' + (def ? '' : ' (default)') + '</button></div>' : '') +
          '<button class="btn ghost" data-pay="0">' + (def ? 'Pay nothing' : 'Pay nothing and default') + '</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button');
            if (!b) return;
            const inp = root.querySelector('.la-n');
            if (b.dataset.a === 'inc' || b.dataset.a === 'dec') { inp.value = Math.max(0, Math.min(pd.max, +inp.value + (b.dataset.a === 'inc' ? 1 : -1))); return; }
            let v = null;
            if (b.dataset.pay != null) v = +b.dataset.pay;
            else if (b.dataset.a === 'part') v = Math.max(0, Math.min(pd.max, Math.floor(+inp.value)));
            if (v == null) return;
            close();
            App.act(g => HF.contracts.resolveLate(g, v));
          });
        }
      });
    },

    /** Planetary Protection: place up to two delegates into one Ideology of your choice. */
    delegates() {
      const App = HF.app, G = App.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi];
      UI.modal({
        title: '🏛 Delegates: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' places up to <b>' + pd.amount + ' delegates</b> into any one Ideology (cubes permitting); a vote tally follows.</p><div class="btn-col">' +
          HF_RULES.ideologies.map(r => '<button class="btn" data-id="' + r.id + '">' + esc(r.name) + ' · ' + esc(r.law.name) + '</button>').join('') + '<button class="btn ghost" data-id="">No delegates</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => { const b = e.target.closest('button[data-id]'); if (b) { close(); App.act(g => HF.contracts.resolveDelegates(g, b.dataset.id || null)); } });
        }
      });
    },

    /** Drug Smuggling: the owner of the Colony pays 4 Aquas or loses the Colony. */
    colonyTax() {
      const App = HF.app, G = App.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi], site = pd.stacks[0];
      UI.modal({
        title: '☠ Drug smuggling: ' + esc(p.name), dismissable: false,
        body: '<p>Contraband reached the Colony on <b>' + esc(HF.map.name(site)) + '</b>. ' + UI.pname(p) + ' discards <b>' + pd.amount + ' Aquas</b> (you have ' + p.aquas + ') or the Colony.</p>' +
          '<div class="btn-col"><button class="btn primary" data-pay="1"' + (p.aquas < pd.amount ? ' disabled' : '') + '>Discard ' + pd.amount + ' Aquas</button><button class="btn danger" data-pay="">Discard the Colony</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => { const b = e.target.closest('button[data-pay]'); if (b && !b.disabled) { close(); App.act(g => HF.contracts.resolveColonyTax(g, !!b.dataset.pay)); } });
        }
      });
    },

    /** Mishap Insurance for a contract whose timepiece just flipped: out of turn, pay 1 Aqua and discard a centrist delegate. */
    insurance() {
      const App = HF.app;
      const G = App.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi];
      const c = info(pi).contract;
      const s = HF.cards.sideStats(c.id, c.side);
      UI.modal({
        title: '⏰ Late contract: ' + esc(p.name) + ' decides', dismissable: false, wide: true,
        body: '<p>The timepiece of ' + UI.pname(p) + ' flipped: <b>' + esc(s.name) + '</b> is late (late fee <b>' + s.late + '</b> a Turn). Lobby <b>Mishap Insurance</b> - pay 1 Aqua and discard a delegate in centrist (you have ' + p.aquas + ' Aquas) - ' +
          'and the first late fee is paid from the Pool.</p><div class="ins-card">' + UI.cardThumb({ id: c.id, side: c.side }, { cls: 'boost-thumb' }) + '</div>' +
          '<div class="btn-col"><button class="btn primary" data-ins="1">Lobby Mishap Insurance · 1 Aqua + a centrist delegate</button><button class="btn ghost" data-ins="">No insurance</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-ins]');
            if (b) { close(); App.act(g => HF.contracts.resolveInsurance(g, !!b.dataset.ins)); }
          });
        }
      });
    }
  };

  UI.contracts = Ct;
})(window.HF = window.HF || {});
