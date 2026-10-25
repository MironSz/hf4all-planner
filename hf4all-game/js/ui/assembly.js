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
  const RULES = () => HF_RULES.ideologies;
  const rule = id => RULES().find(i => i.id === id);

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
      const picture = UI.gfx.src('assembly.jpg');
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
        // the 12-year legacy (a later rule): Seniority Disks go in the circular spot - a count badge once any is there
        const leg = (a.legacy || {})[id] || 0;
        if (leg && r.pos.legacy) {
          svg += '<g class="asm-legacy"><circle cx="' + r.pos.legacy[0] + '" cy="' + r.pos.legacy[1] + '" r="26" fill="#0b1020" stroke="#f5c542" stroke-width="4"/>' +
            '<text x="' + r.pos.legacy[0] + '" y="' + (r.pos.legacy[1] + 9) + '" text-anchor="middle" class="asm-leg" fill="#f5c542">' + leg + '</text></g>';
        }
        // delegate cubes: rows of 5, centred on the anchor, tinted by player colour
        const cubes = cubesOf(G, id);
        const [ax, ay] = r.pos.delegates;
        const per = 5, gap = 36;
        cubes.forEach((pi, k) => {
          const row = Math.floor(k / per), inRow = Math.min(per, cubes.length - row * per), col = k % per;
          const x = ax + (col - (inRow - 1) / 2) * gap, y = ay + row * 34;
          svg += '<g class="asm-cube" transform="translate(' + x + ',' + y + ') scale(1.15)"><title>' + esc(G.players[pi].name) + '</title>' + UI.smallCubeInner(S.color(G.players[pi])) + '</g>';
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

    /** One-line summary of the Active Law for headers: star, Law name and Ideology (clickable: opens the assembly). */
    lawLine(G) {
      if (!G.assembly) return '';
      const r = rule(G.assembly.law);
      return '<div class="th-law' + (G.anarchy ? ' dead' : '') + '" data-act="assembly" role="button" data-tip="' + esc('<b>' + r.law.name + '</b> (' + r.name + ')<br>' + r.law.text +
        (G.anarchy ? '<br><i>Anarchy: the Laws are not in force.</i>' : '') + '<br>Click to open the assembly.') + '">' +
        UI.gfx.icon('star-gold.png', '★', 'asm-ico') + ' Active Law: <b>' + esc(r.law.name) + '</b> <span class="muted">(' + esc(r.name) + ')</span>' + (G.anarchy ? ' <span class="muted">· not in force</span>' : '') + '</div>';
    },

    /** The Assembly tab of the side panel. */
    tab(G) {
      if (!G.assembly) return '<p class="hint">Module 0 (Politics) is not in play.</p>';
      const r = rule(G.assembly.law);
      return '<section class="step asm-tab"><div class="step-h">' + UI.gfx.icon('star-gold.png', '★', 'asm-ico') + ' Political Assembly</div>' +
        '<div class="step-sub">' + Asm.lawLine(G) + '<div class="small muted">' + esc(r.law.text) + '</div></div>' +
        Asm.board(G) + Asm.players(G) + '<details class="asm-det"><summary>All Laws and final scoring</summary>' + Asm.table(G) + '</details></section>';
    },

    /** A dialog with the assembly (from the Active Law line). */
    open() {
      const G = HF.app.G;
      if (!G.assembly) return;
      UI.modal({ title: 'Political Assembly', wide: true, body: Asm.lawLine(G) + Asm.board(G) + Asm.players(G) + Asm.table(G) });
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
