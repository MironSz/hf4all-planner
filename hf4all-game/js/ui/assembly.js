/*
 * Module 0 - Politics: the Sol Political Assembly. The original placard (assets/gfx/assembly.jpg, extracted from the Vassal
 * module) with the delegate cubes laid over each Ideology, the gold star on the Active Law's Ideology and (a hook for the
 * 12-year legacy) the circular spot of each Ideology; a drawn hexagon replaces the picture when the graphics are off.
 * The server decides every rule: G.assembly = { law, delegates: { ideology: [count per player] }, legacy: { ideology: n } },
 * view.politics = { cubesInUse, limit, activeLaws }.
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const esc = HF.escape;

  const W = 1240, H = 876;
  /** Outline of each Ideology on the placard (picture coordinates): the ring clockwise from the top, then the centre hexagon. */
  const POLY = {
    freedom: '470,115 850,115 745,297 575,297',
    honor: '850,115 1035,440 830,440 745,297',
    unity: '1035,440 850,765 745,585 830,440',
    authority: '850,765 470,765 575,585 745,585',
    equality: '470,765 285,440 490,440 575,585',
    individuality: '285,440 470,115 575,297 490,440',
    centrist: '575,297 745,297 830,440 745,585 575,585 490,440'
  };
  /** Label position and fill of each Ideology for the drawn fallback. */
  const FALLBACK = {
    freedom: ['#a3125f', 660, 215], honor: ['#d9d9d4', 880, 330], unity: ['#e8b50c', 880, 560], authority: ['#b27ec0', 660, 700],
    equality: ['#8fcca0', 440, 560], individuality: ['#6c706e', 440, 330], centrist: ['#f4f4f4', 660, 410]
  };
  /** The Laws of the solitaire political assembly (Module 4, 4G3): the printed placard replaces the competitive Laws; the server enforces them. */
  const SOLO = {
    individuality: ['Launch Contracts', 'Boosting is a free action (no Operation) and earns NASA no Aqua.'],
    equality: ['Subsidized Research', 'Take the top card of a patent deck and one bonus support for free when researching; pay 2 Aquas to take a second bonus support.'],
    authority: ['Regime Change', 'After an Event Roll, discard a delegate here to change it to Inspiration or cancel an Inspiration. It may be the same delegate as a lobby.'],
    unity: ['Sol Unification', 'Lobbying costs 0 Aquas. A season-blue Anarchy Event Roll becomes International Assistance: FINAO costs half (rounded up) until the end of season blue.'],
    honor: ['Paleoconservative Directive II', 'In a fundraise Operation the Aquas gained equal the glory chits brought back to LEO (ticker tape parade only).'],
    freedom: ['Free Trade Act II', 'May sell 2 cards (Black-Side ones included) with a Free Market Operation.']
  };
  const isSolo = () => !!(HF.app && HF.app.G && HF.app.G.assembly && HF.app.G.assembly.solitaire);
  const RAW = () => HF_RULES.ideologies;
  const withSolo = r => (isSolo() && SOLO[r.id]) ? Object.assign({}, r, { law: { name: SOLO[r.id][0], text: SOLO[r.id][1] } }) : r;
  const RULES = () => RAW().map(withSolo);
  const rule = id => withSolo(RAW().find(i => i.id === id));

  /** Delegate counts of one Ideology as [{ pi }] cubes, grouped by player. */
  function cubesOf(G, id) {
    const out = [];
    G.assembly.delegates[id].forEach((n, pi) => { for (let k = 0; k < n; k++) out.push(pi); });
    return out;
  }

  /** A gold star centred on (x, y), the original piece or a drawn five-point star. */
  function star(x, y, size) {
    const src = UI.gfx.src('star-gold.png');
    if (src) return '<image href="' + src + '" x="' + (x - size / 2) + '" y="' + (y - size / 2) + '" width="' + size + '" height="' + size + '"/>';
    const pts = [];
    for (let i = 0; i < 10; i++) {
      const r = (i % 2 ? 0.42 : 1) * size / 2, a = -Math.PI / 2 + i * Math.PI / 5;
      pts.push((x + r * Math.cos(a)).toFixed(1) + ',' + (y + r * Math.sin(a)).toFixed(1));
    }
    return '<polygon points="' + pts.join(' ') + '" fill="#f5c542" stroke="#6b4d00" stroke-width="3"/>';
  }

  const Asm = {
    /** The Laws in force now (view.politics.activeLaws): the Active Law's, plus whatever later rules add. */
    activeLaws() { return ((HF.app.V || {}).politics || {}).activeLaws || []; },

    /** The assembly placard as an inline <svg> (+ the picture below it). opts: { choices: [ideology ids that can be clicked], width }. */
    board(G, opts) {
      opts = opts || {};
      const a = G.assembly;
      const picture = UI.gfx.src(a.solitaire ? 'assembly-solitaire.png' : 'assembly.jpg');
      const choices = opts.choices || [];
      let svg = '';
      for (const r of RULES()) {
        const id = r.id, fb = FALLBACK[id];
        const isLaw = a.law === id;
        if (!picture) {
          svg += '<polygon class="asm-region" points="' + POLY[id] + '" fill="' + fb[0] + '" stroke="#0b1020" stroke-width="6"/>' +
            '<text class="asm-name" x="' + fb[1] + '" y="' + fb[2] + '" text-anchor="middle" fill="#1b1b1b">' + esc(r.name.toUpperCase()) + '</text>' +
            (r.die ? '<text x="' + (fb[1] + (id === 'freedom' || id === 'authority' ? 0 : 0)) + '" y="' + (fb[2] + 32) + '" text-anchor="middle" class="asm-die" fill="#1b1b1b">' + r.die + '</text>' : '') +
            '<text class="asm-law" x="' + fb[1] + '" y="' + (fb[2] + 58) + '" text-anchor="middle" fill="#1b1b1b">' + esc(r.law.name) + '</text>';
          if (r.pos.legacy) svg += '<circle cx="' + r.pos.legacy[0] + '" cy="' + r.pos.legacy[1] + '" r="52" fill="none" stroke="#e6ebf5" stroke-width="4" opacity=".6"/>';
        }
        // the 12-year legacy (O6): the Seniority Disks placed in the circular spot of the Ideology (they count in the final vote only)
        const leg = (a.legacy || {})[id] || 0;
        if (leg && r.pos.legacy) {
          const disk = UI.gfx.src('disk-12-year-marker.png');
          const [lx, ly] = r.pos.legacy;
          for (let k = 0; k < Math.min(leg, 3); k++) {
            const o = k * 9;
            svg += disk ? '<image class="asm-legacy" href="' + disk + '" x="' + (lx - 42 + o) + '" y="' + (ly - 42 - o) + '" width="84" height="84"/>'
              : '<circle class="asm-legacy" cx="' + (lx + o) + '" cy="' + (ly - o) + '" r="36" fill="#7a1220" stroke="#f5c542" stroke-width="5"/>';
          }
          svg += '<text class="asm-badge" x="' + (lx + 38) + '" y="' + (ly + 40) + '" text-anchor="middle"><title>' + leg + ' Seniority Disk' + (leg === 1 ? '' : 's') + ' (legacy)</title>' + (leg > 1 ? leg : '') + '</text>';
        }
        // delegate cubes: one big cube per player with delegates there (a count badge from 2), rows of 3 growing up or down from the anchor
        const groups = G.players.map((p, pi) => ({ pi, n: a.delegates[id][pi] })).filter(x => x.n > 0);
        const [ax, ay, dir] = r.pos.delegates;
        const per = 3, gap = 66, rowGap = 62, sc = 1.85;
        groups.forEach((gr, k) => {
          const row = Math.floor(k / per), inRow = Math.min(per, groups.length - row * per), col = k % per;
          const x = ax + (col - (inRow - 1) / 2) * gap, y = ay + (dir || 1) * row * rowGap;
          svg += '<g class="asm-cube" transform="translate(' + x + ',' + y + ')"><title>' + esc(G.players[gr.pi].name + ': ' + gr.n + ' delegate' + (gr.n === 1 ? '' : 's')) + '</title>' +
            '<g transform="scale(' + sc + ')">' + UI.smallCubeInner(S.color(G.players[gr.pi])) + '</g>' +
            (gr.n > 1 ? '<text class="asm-badge" x="26" y="-14" text-anchor="middle">' + gr.n + '</text>' : '') + '</g>';
        });
        if (isLaw) svg += '<g class="asm-star"><title>Active Law: ' + esc(r.law.name) + '</title>' + star(r.pos.star[0], r.pos.star[1], 52) + '</g>';
        if (choices.includes(id)) {
          svg += '<polygon class="asm-choice" data-ideology="' + id + '" points="' + POLY[id] + '"><title>' + esc(r.name + ': ' + r.law.name) + '</title></polygon>';
        }
      }
      return '<div class="asm-board' + (picture ? ' pic' : '') + '" style="' + (opts.width ? 'max-width:' + opts.width + 'px' : '') + '">' +
        (picture ? '<img src="' + picture + '" alt="Sol Political Assembly" draggable="false">' : '') +
        '<svg viewBox="0 0 ' + W + ' ' + H + '" xmlns="http://www.w3.org/2000/svg" aria-label="Political Assembly">' + svg + '</svg></div>';
    },

    /** The players' delegates and cubes in use (out of 7: Factory cubes, delegates and the 1st Player's Sunspot Cube). */
    players(G) {
      const pol = (HF.app.V || {}).politics || {};
      return '<div class="asm-players">' + G.players.map((p, pi) => {
        const n = Object.values(G.assembly.delegates).reduce((s, d) => s + d[pi], 0);
        const used = (pol.cubesInUse || [])[pi];
        return '<div class="asm-pl" style="--pc:' + S.color(p) + '">' + UI.dot(p) + ' <b>' + esc(p.name) + '</b> ' + UI.smallCube(S.color(p), 15) + ' ' + n + ' delegate' + (n === 1 ? '' : 's') +
          (used != null ? ' <span class="muted" data-tip="Cubes out of 7: Factory cubes + delegates' + (pi === G.firstPlayer ? ' + the Sunspot Cube you hold as 1st Player' : '') + '">· ' + used + ' / ' + (pol.limit || 7) + ' cubes</span>' : '') + '</div>';
      }).join('') + '</div>';
    },

    /** One row per Ideology: its delegates, Law and endgame scoring; the Laws in force are marked. */
    table(G) {
      const active = Asm.activeLaws();
      return '<table class="asm-table"><thead><tr><th>Ideology</th><th>Delegates</th><th>Law</th><th>Final scoring</th></tr></thead><tbody>' + RULES().map(r => {
        const isLaw = G.assembly.law === r.id;
        const cubes = cubesOf(G, r.id);
        return '<tr class="' + (active.includes(r.id) ? 'inforce' : isLaw ? 'star' : '') + '"><td><b>' + esc(r.name) + '</b>' + (isLaw ? ' ' + UI.gfx.icon('star-gold.png', '★', 'asm-ico') : '') + '</td>' +
          '<td>' + (cubes.length ? cubes.map(pi => UI.smallCube(S.color(G.players[pi]), 14)).join('') : '<span class="muted">-</span>') + '</td>' +
          '<td><b>' + esc(r.law.name) + '</b><div class="small muted">' + esc(r.law.text) + '</div></td><td class="small">' + esc(r.scoring) + '</td></tr>';
      }).join('') + '</tbody></table>';
    },

    /** The Laws in force for the current player (view.politics.lawHow): the star's, the UN General Assembly's extras and a lobbied one. */
    inForceLine(G) {
      const pol = (HF.app.V || {}).politics;
      if (!pol) return '';
      const how = pol.lawHow || {};
      const ids = Object.keys(how).filter(id => !(how[id] === 'star' && id === G.assembly.law));
      if (!ids.length) return '';
      const tag = { unity: 'UN General Assembly', lobbied: 'lobbied', star: 'Active Law' };
      return '<div class="th-law extra">' + ids.map(id => '<span data-tip="' + esc(rule(id).law.text) + '">+ <b>' + esc(rule(id).law.name) + '</b> <span class="muted">(' + tag[how[id]] + ')</span></span>').join(' ') + '</div>';
    },

    /** One-line summary of the Active Law for headers: star, Law name and Ideology (clickable: opens the assembly). */
    lawLine(G) {
      if (!G.assembly) return '';
      const r = rule(G.assembly.law);
      return '<div class="th-law' + (G.anarchy ? ' dead' : '') + '" data-act="assembly" role="button" data-tip="' + esc('<b>' + r.law.name + '</b> (' + r.name + ')<br>' + r.law.text +
        (G.anarchy ? '<br><i>Anarchy: the Laws are not in force.</i>' : '') + '<br>Click to open the assembly.') + '">' +
        UI.gfx.icon('star-gold.png', '★', 'asm-ico') + ' Active Law: <b>' + esc(r.law.name) + '</b> <span class="muted">(' + esc(r.name) + ')</span>' + (G.anarchy ? ' <span class="muted">· not in force</span>' : '') + '</div>' + Asm.inForceLine(G);
    },

    /** The Assembly tab of the side panel. */
    tab(G) {
      if (!G.assembly) return '<p class="hint">Module 0 (Politics) is not in play.</p>';
      const r = rule(G.assembly.law);
      return '<section class="step asm-tab"><div class="step-h">' + UI.gfx.icon('star-gold.png', '★', 'asm-ico') + ' Political Assembly</div>' +
        '<div class="step-sub">' + Asm.lawLine(G) + '<div class="small muted">' + esc(r.law.text) + '</div></div>' +
        Asm.board(G) + Asm.players(G) +
        (G.current != null && !G.pending && !G.move && !G.gameOver ? '<div class="btn-row"><button class="btn sm" data-act="discard-delegate" data-tip="Free action: discard one of your own delegates (frees a cube); a vote tally follows.">Discard delegate…</button></div>' : '') +
        '<details class="asm-det"><summary>All Laws and final scoring</summary>' + Asm.table(G) + '</details></section>';
    },

    /** A dialog with the assembly (from the Active Law line). */
    open() {
      const G = HF.app.G;
      if (!G.assembly) return;
      UI.modal({ title: 'Political Assembly', wide: true, body: Asm.lawLine(G) + Asm.board(G) + Asm.players(G) + Asm.table(G) });
    },

    /** Your own delegates as [{ id, name, n }] (the current player's, or player pi's). */
    mine(G, pi) {
      return RULES().map(r => ({ id: r.id, name: r.name, n: G.assembly.delegates[r.id][pi] })).filter(x => x.n > 0);
    },

    /** Module 4 (4B8): the partner delegates of player pi as [{ ref: 'owner:index', owner, name, side, id }] - their cubes on opponents' enterprises. */
    partners(G, pi) {
      const out = [];
      G.players.forEach(q => (q.enterprises || []).forEach((e, i) => { if ((e.partners || []).includes(pi)) out.push({ ref: q.idx + ':' + i, owner: q.idx, id: e.id, side: e.side, name: HF.cards.sideStats(e.id, e.side).name }); }));
      return out;
    },

    /** The Presence (Module 4): does the player have the promoted Colonist that adds a second move to a Fundraise? */
    hasPresence(G, pi) {
      const p = G.players[pi];
      return S.STACKS.some(k => p.stacks[k] && p.stacks[k].cards.some(c => !c.crew && c.id === 'M4B265' && c.side === 'p'));
    },

    /** Module 4 (4C3): does a Colonist of the player carry the heart augmentation's delegate-move side (an extra move in a Fundraise)? */
    hasHeartMove(G, pi) {
      const p = G.players[pi];
      return S.STACKS.some(k => p.stacks[k] && p.stacks[k].cards.some(c => !c.crew && (c.aug || []).includes('lifesupport:f')));
    },

    /** Cube counter text for a player: "x / 7". */
    cubes(G, pi) {
      const pol = (HF.app.V || {}).politics || {};
      return ((pol.cubesInUse || [])[pi] || 0) + ' / ' + (pol.limit || 7);
    },

    /** The Fundraise Operation: income preview, optional election, optional move; all choices are made here, then one command. */
    fundraise() {
      const G = HF.app.G;
      const pi = G.current, p = G.players[pi];
      const pol = HF.politics.view() || {};
      const st = { elect: null, from: null, to: null, from2: null, to2: null, from3: null, to3: null, partner: null, permission: false };
      const ctv = HF.contracts.view();
      const partnerOpts = ((ctv && ctv.partners) || []).filter(o => !o.placed);
      const extraMoves = S.hasModule(G, 'm4') ? (Asm.hasPresence(G, pi) ? 1 : 0) + (Asm.hasHeartMove(G, pi) ? 1 : 0) : 0; // The Presence, and the heart augmentation's delegate-move side
      const full = (pol.cubesInUse || [])[pi] >= (pol.limit || 7);
      // (the markup is built by render() below)
      const render = () => {
        const present = {};
        RULES().forEach(r => { present[r.id] = G.assembly.delegates[r.id][pi] + (st.elect === r.id ? 1 : 0); });
        const froms = RULES().filter(r => present[r.id] > 0);
        const tos = st.from ? rule(st.from).adj : [];
        const income = pol.fundraiseIncome == null ? 1 : pol.fundraiseIncome;
        const electable = pol.electable || [];
        return '<p>' + UI.pname(p) + ' takes <b>+' + income + ' Aqua' + (income === 1 ? '' : 's') + '</b>' +
          (G.assembly.law === 'honor' && !G.anarchy ? ' <span class="muted small">(Paleoconservative Directive: one per glory chit you hold)</span>' : '') + '.</p>' +
          '<div class="fr-sec">1. Elect a delegate <span class="muted small">(optional; into your faction Ideology or one where you have a delegate; cubes ' + Asm.cubes(G, pi) + ')</span></div>' +
          (full ? '<p class="warn small">All your cubes are in use: discard a delegate or a Factory cube first to elect.</p>' : '') +
          '<div class="fr-opts"><button class="chip' + (st.elect == null && !st.partner ? ' on' : '') + '" data-elect="">No election</button>' +
          electable.map(id => '<button class="chip' + (st.elect === id ? ' on' : '') + (full ? ' off' : '') + '" data-elect="' + id + '">' + UI.smallCube(S.color(p), 14) + ' ' + esc(rule(id).name) + '</button>').join('') + '</div>' +
          (partnerOpts.length ? '<div class="fr-sec">1b. Or put the delegate on an opponent\'s enterprise <span class="muted small">(a partner enterprise: its cybernetics join your portfolio, and the cube counts as a delegate in the final score; needs the owner\'s negotiated permission)</span></div>' +
            '<div class="fr-opts">' + partnerOpts.map(o => '<button class="chip fr-ent' + (st.partner === o.owner + ':' + o.index ? ' on' : '') + (full ? ' off' : '') + '" data-partner="' + o.owner + ':' + o.index + '">' +
              UI.cardThumb({ id: o.card, side: o.side }, {}) + '<span>' + esc(o.name) + '<br><span class="muted small">' + esc(G.players[o.owner].name) + (o.icons.length ? ' · ' + o.icons.join(', ') : '') + '</span></span></button>').join('') + '</div>' +
            (st.partner ? '<label class="chk"><input type="checkbox" class="fr-perm"' + (st.permission ? ' checked' : '') + '> <span>' + esc(G.players[+st.partner.split(':')[0]].name) + ' agreed to this partner delegate (a negotiated permission)</span></label>' : '') : '') +
          '<div class="fr-sec">2. Move one delegate <span class="muted small">(optional; to an adjacent Ideology)</span></div>' +
          '<div class="fr-opts"><button class="chip' + (st.from == null ? ' on' : '') + '" data-from="">No move</button>' +
          froms.map(r => '<button class="chip' + (st.from === r.id ? ' on' : '') + '" data-from="' + r.id + '">from ' + esc(r.name) + '</button>').join('') + '</div>' +
          (st.from ? '<div class="fr-opts">' + tos.map(id => '<button class="chip' + (st.to === id ? ' on' : '') + '" data-to="' + id + '">to ' + esc(rule(id).name) + '</button>').join('') + '</div>' : '') +
          [2, 3].map(k => extraMoves >= k - 1 ? '<div class="fr-sec">2' + (k === 2 ? 'b' : 'c') + '. Move ' + (k === 2 ? 'a second' : 'a third') + ' delegate <span class="muted small">(' + (Asm.hasPresence(G, pi) && k === 2 ? 'The Presence' : 'heart augmentation') + ')</span></div>' +
            '<div class="fr-opts"><button class="chip' + (st['from' + k] == null ? ' on' : '') + '" data-from' + k + '="">No ' + (k === 2 ? 'second' : 'third') + ' move</button>' +
            froms.map(r => '<button class="chip' + (st['from' + k] === r.id ? ' on' : '') + '" data-from' + k + '="' + r.id + '">from ' + esc(r.name) + '</button>').join('') + '</div>' +
            (st['from' + k] ? '<div class="fr-opts">' + rule(st['from' + k]).adj.map(id => '<button class="chip' + (st['to' + k] === id ? ' on' : '') + '" data-to' + k + '="' + id + '">to ' + esc(rule(id).name) + '</button>').join('') + '</div>' : '') : '').join('') +
          '<p class="muted small">Then one vote tally' + (G.assembly.law === 'authority' && !G.anarchy ? '; Martial Law is in force: you may then discard an opponent delegate' : '') + '.</p>';
      };
      UI.modal({
        title: '🏛 Fundraise', wide: true,
        body: Asm.board(G, { width: 520 }) + '<div class="fr-body"></div>',
        buttons: [{ label: 'Fundraise ▸', kind: 'primary', onClick(close) {
          if (st.from && !st.to) return UI.toast('Choose where the delegate moves, or choose "No move".', 'bad');
          if (st.from2 && !st.to2) return UI.toast('Choose where the second delegate moves, or choose "No second move".', 'bad');
          if (st.from3 && !st.to3) return UI.toast('Choose where the third delegate moves, or choose "No third move".', 'bad');
          if (st.partner && !st.permission) return UI.toast('A partner delegate needs the owner\'s permission: tick the box once they agree.', 'bad');
          close();
          if (S.hasModule(G, 'm4')) HF.app.ui.contractOffer = true; // the contract auction is the last step of the Fundraise
          HF.app.act(g => HF.ops.fundraise(g, st.elect, st.from, st.from ? st.to : null, st.partner, !!st.permission, st.from2, st.from2 ? st.to2 : null, st.from3, st.from3 ? st.to3 : null));
        } }, { label: 'Cancel', onClick(close) { close(); } }],
        onMount(root) {
          const el = root.querySelector('.fr-body');
          const draw = () => { el.innerHTML = render(); };
          draw();
          el.addEventListener('click', e => {
            const b = e.target.closest('button');
            if (!b || b.classList.contains('off')) return;
            if (b.dataset.elect != null) { st.elect = b.dataset.elect || null; st.partner = null; st.permission = false; if (st.from && !(G.assembly.delegates[st.from][pi] + (st.elect === st.from ? 1 : 0))) { st.from = null; st.to = null; } }
            else if (b.dataset.partner) { st.partner = st.partner === b.dataset.partner ? null : b.dataset.partner; st.permission = false; st.elect = null; if (st.from && !G.assembly.delegates[st.from][pi]) { st.from = null; st.to = null; } }
            else if (b.dataset.from != null) { st.from = b.dataset.from || null; st.to = null; }
            else if (b.dataset.to) st.to = b.dataset.to;
            else if (b.dataset.from2 != null) { st.from2 = b.dataset.from2 || null; st.to2 = null; }
            else if (b.dataset.to2) st.to2 = b.dataset.to2;
            else if (b.dataset.from3 != null) { st.from3 = b.dataset.from3 || null; st.to3 = null; }
            else if (b.dataset.to3) st.to3 = b.dataset.to3;
            draw();
          });
          el.addEventListener('change', e => { if (e.target.classList.contains('fr-perm')) st.permission = e.target.checked; });
        }
      });
    },

    /** Regime Change (4G3e): after an Event Roll the player may change it to Inspiration, or cancel an Inspiration, by discarding an authority delegate. */
    regime() {
      const App = HF.app, G = App.G, pd = G.pending, die = pd.amount;
      const free = !!G.assembly.lobbiedAuthority;
      UI.modal({
        title: '👑 Regime Change', dismissable: false,
        body: '<p>The Event Roll is <b>' + die + '</b>' + (die <= 2 ? ': an Inspiration.' : '.') + ' The solitaire Authority Law lets you ' + (die <= 2 ? '<b>cancel</b> the Inspiration' : 'change it to <b>Inspiration</b>') + ' by discarding ' + (free ? 'the delegate you lobbied authority with' : 'a delegate in authority') + '.</p>' +
          '<div class="btn-col"><button class="btn primary" data-r="1">' + (die <= 2 ? 'Cancel the Inspiration' : 'Change it to Inspiration') + '</button><button class="btn ghost" data-r="">Leave the roll</button></div>',
        onMount(root, close) { root.addEventListener('click', e => { const b = e.target.closest('button[data-r]'); if (b) { close(); App.act(g => HF.events.resolveRegime(g, !!b.dataset.r)); } }); }
      });
    },

    /** Lobby (a free action, once per Turn): the Ideologies whose Law you can put in force now, at 1 Aqua and one of your delegates there. */
    lobby() {
      const G = HF.app.G, pi = G.current, p = G.players[pi];
      const pol = HF.politics.view() || {};
      const ok = pol.lobbyable || [];
      UI.modal({
        title: '🏛 Lobby', wide: true,
        body: '<p>' + (G.war ? 'During the War lobbying is <b>free</b> (Loyalists only). Discard' : 'Pay <b>' + (pol.solitaire && (pol.activeLaws || []).includes('unity') ? '0 Aquas' : '1 Aqua') + '</b> and discard') + ' one of your delegates in an Ideology whose Law is not in force: that Law is in force for you for the rest of your Turn. Once per Turn; a vote tally follows the discard. You have ' + p.aquas + ' Aquas.</p>' +
          (pol.lobbyBlock ? '<p class="warn">' + esc(pol.lobbyBlock) + '</p>' : '') +
          Asm.board(G, { width: 520, choices: ok }) +
          '<div class="btn-col">' + RULES().map(r => {
            const n = G.assembly.delegates[r.id][pi];
            const can = ok.includes(r.id);
            const why = r.id === 'centrist' ? 'only during a pad explosion' : !n ? 'no delegate of yours there' : (pol.activeLaws || []).includes(r.id) ? 'in force already' : pol.lobbyBlock || '';
            return '<button class="btn' + (can ? ' primary' : ' off') + '" data-ideology="' + r.id + '"' + (can ? '' : ' disabled') + '>' + esc(r.name) + ' · <b>' + esc(r.law.name) + '</b> <span class="small">' + esc(r.law.text) + '</span>' +
              (can ? '' : ' <span class="muted small">(' + esc(why) + ')</span>') + '</button>';
          }).join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('[data-ideology]');
            if (b && !b.disabled) { close(); HF.app.act(g => HF.politics.lobby(g, b.dataset.ideology)); }
          });
        }
      });
    },

    /** Free action: discard one of your own delegates (the next vote tally may move the Active Law). */
    discardDialog() {
      const G = HF.app.G, pi = G.current;
      const mine = Asm.mine(G, pi);
      const partners = Asm.partners(G, pi);
      UI.modal({
        title: '🏛 Discard a delegate',
        body: '<p>Discard one of your delegates (a free action). It leaves the assembly and frees a cube; a vote tally follows.</p><div class="btn-col">' +
          (mine.length ? mine.map(x => '<button class="btn" data-id="' + x.id + '">' + UI.smallCube(S.color(G.players[pi]), 16) + ' ' + esc(x.name) + ' <span class="muted small">(' + x.n + ')</span></button>').join('') : '<p class="muted">You have no delegates in the assembly.</p>') + '</div>' +
          (partners.length ? '<p class="small">Or take a partner delegate off an enterprise (frees the cube, no vote tally):</p><div class="btn-col">' + partners.map(x => '<button class="btn" data-partner="' + x.ref + '">' + UI.cardThumb({ id: x.id, side: x.side }, { cls: 'col-thumb' }) + ' ' + esc(x.name) + ' <span class="muted small">(' + esc(G.players[x.owner].name) + ')</span></button>').join('') + '</div>' : ''),
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-id]');
            if (b) { close(); HF.app.act(g => HF.politics.discardDelegate(g, b.dataset.id)); return; }
            const q = e.target.closest('button[data-partner]');
            if (q) { close(); HF.app.act(g => HF.politics.discardPartner(g, q.dataset.partner)); }
          });
        }
      });
    },

    /** Representation: place a cube as a delegate into the Ideology of the Crew or Colonist used, or decline (discarding a cube first if none is free). */
    representation() {
      const G = HF.app.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi], id = pd.stacks[0], r = rule(id);
      const pol = HF.politics.view() || {};
      const full = (pol.cubesInUse || [])[pi] >= (pol.limit || 7);
      const sites = Object.keys(G.sites).filter(k => { const s = G.sites[k]; return s.claim === pi && s.factory && !s.colony && !s.big; });
      const mine = Asm.mine(G, pi);
      UI.modal({
        title: 'Representation: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' may place one cube as a <b>delegate into ' + esc(r.name) + '</b> (the Ideology of the Crew or Colonist used) - ' + esc(r.law.name) + '. Cubes: ' + Asm.cubes(G, pi) + '.</p>' +
          Asm.board(G, { width: 520, choices: [id] }) +
          (full ? '<p class="warn">All your cubes are in use. To place the delegate, first discard one:</p><div class="btn-col">' +
            mine.map(x => '<button class="btn" data-place="1" data-discard="delegate:' + x.id + '">Discard a delegate in ' + esc(x.name) + ' and place</button>').join('') +
            sites.map(k => '<button class="btn" data-place="1" data-discard="factory:' + k + '">Discard the Factory cube on ' + esc(HF.map.name(k)) + ' and place</button>').join('') +
            Asm.partners(G, pi).map(x => '<button class="btn" data-place="1" data-discard="partner:' + x.ref + '">Take the partner delegate off ' + esc(x.name) + ' and place</button>').join('') + '</div>'
            : '<div class="btn-col"><button class="btn primary" data-place="1">Place a delegate into ' + esc(r.name) + '</button></div>') +
          '<div class="btn-col"><button class="btn ghost" data-place="">No delegate</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-place]');
            if (b) { close(); HF.app.act(g => HF.politics.resolveRepresentation(g, !!b.dataset.place, b.dataset.discard || null)); }
          });
        }
      });
    },

    /**
     * Mishap Insurance (pad explosion): out of turn, the player at the head of pending.queue may lobby it - pay 1 Aqua and discard a centrist delegate - to be paid the
     * Mass of the card they are about to lose (known: it is in G.assembly.pad). Everybody who loses a card is listed so the table sees what is at stake.
     */
    insurance() {
      const G = HF.app.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi];
      const loss = (G.assembly.pad || []).find(l => l.pi === pi);
      const thumb = () => {
        if (!loss) return '';
        const [k, i] = loss.ref.split(':');
        const c = G.players[pi].stacks[k] && G.players[pi].stacks[k].cards[+i];
        return c ? UI.cardThumb({ id: c.id, side: c.side }, { cls: 'boost-thumb' }) : '';
      };
      const others = (G.assembly.pad || []).filter(l => l.pi !== pi).map(l => UI.dot(G.players[l.pi]) + ' ' + esc(G.players[l.pi].name) + ' loses ' + esc(l.card) + ' (Mass ' + l.mass + ')').join('<br>');
      UI.modal({
        title: '💥 Pad explosion: ' + esc(p.name) + ' decides', dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' is about to lose <b>' + esc(loss ? loss.card : 'a card') + '</b> (Mass ' + (loss ? loss.mass : '?') + ') to the pad explosion. ' +
          'Lobby <b>Mishap Insurance</b>: pay 1 Aqua and discard a delegate in centrist (you have ' + p.aquas + ' Aquas) and you are paid <b>' + (loss ? loss.mass : '?') + ' Aqua' + (loss && loss.mass === 1 ? '' : 's') + '</b>.</p>' +
          '<div class="ins-card">' + thumb() + '</div>' + (others ? '<p class="muted small">Also losing a card:<br>' + others + '</p>' : '') +
          '<div class="btn-col"><button class="btn primary" data-ins="1">Lobby Mishap Insurance · 1 Aqua + a centrist delegate</button><button class="btn ghost" data-ins="">No insurance</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-ins]');
            if (b) { close(); HF.app.act(g => HF.politics.resolveInsurance(g, !!b.dataset.ins)); }
          });
        }
      });
    },

    /** 12-Year Legacy: the 1st Player places the removed Seniority Disk into an Ideology - on the placard or from the list. */
    legacy() {
      const G = HF.app.G, pd = G.pending;
      const p = G.players[pd.queue[0]];
      const last = G.seniority <= 0;
      UI.modal({
        title: '12-Year Legacy: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' (1st Player) places the Seniority Disk that was just removed into an Ideology. It is a vote in the <b>final vote</b> only and can never be moved or removed.' +
          (last ? ' <b>This is the last disk: the final vote follows and the game ends.</b>' : ' Then the 1st Player passes the Baton, unless Martial Law is in force.') + '</p>' +
          Asm.board(G, { width: 600, choices: pd.stacks }) +
          '<div class="btn-col">' + pd.stacks.map(id => '<button class="btn" data-ideology="' + id + '">' + esc(rule(id).name) + ' <span class="muted small">· ' + esc(rule(id).law.name) + ' · ' + (G.assembly.legacy[id] || 0) + ' disk(s), ' +
            G.assembly.delegates[id].reduce((a, b) => a + b, 0) + ' delegates</span></button>').join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('[data-ideology]');
            if (b) { close(); HF.app.act(g => HF.politics.resolveLegacy(g, b.dataset.ideology)); }
          });
        }
      });
    },

    /** Term Limits Baton Pass: the 1st Player names the next one; players who cannot take the Sunspot Cube are listed with the reason (view.politics.baton). */
    baton() {
      const G = HF.app.G, pd = G.pending;
      const p = G.players[pd.queue[0]];
      const opts = ((HF.app.V || {}).politics || {}).baton || [];
      UI.modal({
        title: 'Baton Pass: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' must name <b>another player</b> as 1st Player (Term Limits). A player with no free cube must discard one to carry the Sunspot Cube (Cube Swap).</p><div class="btn-col">' +
          G.players.map(q => {
            const o = opts.find(x => x.pi === q.idx) || { why: null };
            const ok = pd.stacks.includes(String(q.idx));
            return '<button class="btn' + (ok ? ' primary' : ' off') + '" data-pi="' + q.idx + '"' + (ok ? '' : ' disabled') + '>' + UI.pname(q) + ' ' + esc(q.faction) +
              (o.swap && ok ? ' <span class="muted small">(must discard a cube)</span>' : '') + (ok ? '' : ' <span class="muted small">(' + esc(o.why || 'not possible') + ')</span>') + '</button>';
          }).join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-pi]');
            if (b && !b.disabled) { close(); HF.app.act(g => HF.politics.resolveBaton(g, +b.dataset.pi)); }
          });
        }
      });
    },

    /** Cube Swap: the new 1st Player has no free cube for the Sunspot Cube and discards a delegate or a Factory cube. */
    cubeSwap() {
      const G = HF.app.G, pd = G.pending;
      const p = G.players[pd.queue[0]];
      UI.modal({
        title: 'Cube Swap: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' is the new 1st Player but all 7 cubes are in use: discard one to make room for the Sunspot Cube.</p><div class="btn-col">' +
          pd.stacks.map(ref => {
            const [kind, id] = ref.split(':');
            return '<button class="btn" data-ref="' + esc(ref) + '">' + UI.smallCube(S.color(p), 16) + ' ' + (kind === 'delegate' ? 'Discard a delegate in ' + esc(rule(id).name) : 'Discard the Factory cube on ' + esc(HF.map.name(id))) + '</button>';
          }).join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-ref]');
            if (b) { close(); HF.app.act(g => HF.politics.resolveCubeSwap(g, b.dataset.ref)); }
          });
        }
      });
    },

    /** Martial Law: discard one opponent delegate, or decline. pending.stacks = "ideology:player". */
    martial() {
      const G = HF.app.G, pd = G.pending;
      const p = G.players[pd.queue[0]];
      UI.modal({
        title: 'Martial Law: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ': Martial Law is in force. You may discard one opponent delegate.</p>' + Asm.board(G, { width: 520 }) + '<div class="btn-col">' +
          pd.stacks.map(ref => {
            const [id, q] = ref.split(':');
            const o = G.players[+q];
            return '<button class="btn" data-ref="' + ref + '">' + UI.smallCube(S.color(o), 16) + ' Discard ' + esc(o.name) + '’s delegate in ' + esc(rule(id).name) + '</button>';
          }).join('') + '<button class="btn ghost" data-ref="">Do not discard</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-ref]');
            if (b) { close(); HF.app.act(g => HF.politics.resolveMartial(g, b.dataset.ref || null)); }
          });
        }
      });
    },

    /**
     * The vote tally tie (pending politicsTally): the player who moves the Active Law picks one of the tied Ideologies - on the placard
     * or from the buttons. pending.stacks = the Ideologies they may choose (the current one means "stays").
     */
    tallyChoice() {
      const G = HF.app.G, pd = G.pending;
      const p = G.players[pd.queue[0]];
      const choices = pd.stacks;
      UI.modal({
        title: 'Vote tally: ' + esc(p.name) + ' moves the Active Law', wide: true, dismissable: false,
        body: '<p>' + UI.pname(p) + ': these Ideologies are tied for the most delegates. Move the Active Law into one of them' +
          (choices.includes(G.assembly.law) ? ' (or leave it where it is)' : '') + '.</p>' +
          Asm.board(G, { choices, width: 640 }) +
          '<div class="btn-col">' + choices.map(id => {
            const r = rule(id);
            return '<button class="btn' + (id === G.assembly.law ? '' : ' primary') + '" data-ideology="' + id + '">' + (id === G.assembly.law ? 'Keep it in ' : 'Move to ') +
              esc(r.name) + ' · ' + esc(r.law.name) + ' <span class="muted small">(' + G.assembly.delegates[id].reduce((a, b) => a + b, 0) + ' delegates)</span></button>';
          }).join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('[data-ideology]');
            if (b) { close(); HF.app.act(g => HF.politics.resolveTally(g, b.dataset.ideology)); }
          });
        }
      });
    }
  };

  UI.assembly = Asm;
})(window.HF = window.HF || {});
