/* Title screen and new-game setup (C: Core Setup). */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const esc = HF.escape;

  function shuffled(arr) {
    const a = arr.slice();
    for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; }
    return a;
  }

  const SU = {
    st: null,

    title(root) {
      root.innerHTML =
        '<div class="title-screen"><div class="title-bg"></div><div class="title-card">' +
        '<div class="logo">HIGH <span>FRONTIER</span></div><div class="logo-sub">4 ALL · hot-seat table</div>' +
        '<p class="tagline">Bid for patents, boost them to LEO, fly water-hungry rockets across the solar system, prospect, industrialize - and outlive your rivals for 48 years.</p>' +
        '<div class="title-btns">' +
        '<button class="btn primary big" data-t="new">New hot-seat game</button>' +
        '<button class="btn big" data-t="bot">🤖 New game against the bot</button>' +
        '<button class="btn big" data-t="bots" data-tip="Two bots play the test game of the bots (2 players, Modules 0-2 with Futures, 7 cycles, no Pad Explosions) on the server; you watch the board.">🤖 Bot vs bot game</button>' +
        '<button class="btn big" data-t="demo">🎬 Demo scenarios…</button>' +
        '<button class="btn big" data-t="load">Load game file…</button>' +
        '<button class="btn big ghost" data-t="rules">Rules summary</button></div>' +
        '<div class="saved-games"></div>' +
        '<p class="small muted">Core game, with any combination of Module 0 (Politics), Module 1 (Terawatt), Module 2 (Colonization) and Module 4 (Exodus) chosen at setup. One browser window, every player takes turns at the same screen; the game server keeps every game. ' +
        'Original card art: run <code>python tools/extract_cards.py --download</code> once (see README).</p></div></div>';
      root.querySelector('.title-card').addEventListener('click', e => {
        const b = e.target.closest('button');
        if (!b) return;
        if (b.dataset.t === 'new') HF.app.showSetup();
        if (b.dataset.t === 'bot') HF.app.showSetup('bot');
        if (b.dataset.t === 'load') HF.app.loadFile();
        if (b.dataset.t === 'demo') HF.app.demoPicker();
        if (b.dataset.t === 'bots') HF.app.startBotGame();
        if (b.dataset.t === 'rules') UI.modal({ title: 'Rules summary', wide: true, body: UI.panels.rules() });
        if (b.dataset.resume) HF.app.resume(b.dataset.resume);
        if (b.dataset.del) {
          UI.confirm('Delete game', 'Delete this game from the server for good?', 'Delete', () =>
            HF.api.remove(b.dataset.del).then(() => SU.title(root)).catch(err => UI.toast(err.message, 'bad')), 'danger');
        }
      });
      SU.savedGames(root.querySelector('.saved-games'));
    },

    /** The games kept by the server, most recent first. */
    savedGames(el) {
      HF.api.games().then(list => {
        if (!list.length) return;
        el.innerHTML = '<div class="sg-h">Continue a game</div>' + list.slice(0, 8).map(g =>
          '<div class="sg-row"><button class="btn sm primary" data-resume="' + esc(g.id) + '">Resume ▸</button>' +
          '<span class="sg-who">' + g.players.map((p, i) => '<span class="pdot" style="--pc:' + (HF_RULES.playerColors[p.color] || '#888') + '"></span>' + esc(p.name) + (g.bots && g.bots[i] ? ' <span class="muted small" title="Played by the server\'s bot (' + esc(g.bots[i]) + ')">🤖</span>' : '')).join(', ') + '</span>' +
          (g.botRun !== undefined ? '<span class="small" title="' + (g.botRun ? 'The bots are playing' : 'A bot game') + '">🤖' + (g.botRun ? ' ▶' : '') + '</span>' : '') +
          '<span class="muted small">' + (g.gameOver ? 'finished' : 'year ' + g.year + '/' + g.totalYears) + ' · ' + esc((g.updated || '').replace('T', ' ').slice(0, 16)) + '</span>' +
          '<button class="icon-btn sg-del" data-del="' + esc(g.id) + '" title="Delete">✕</button></div>').join('');
      }).catch(e => { el.innerHTML = '<p class="bad small">Game server: ' + esc(e.message) + '</p>'; });
    },

    /** The bot kinds the server offers for a seat (POST /api/games players[i].bot). */
    BOTS: [['goal', 'Bot (goals)']],

    /** mode "bot": the standard game against the server's bot - 2 players, Modules 0-2 with Futures (7 cycles), seat 2 played by the bot. */
    setup(root, mode) {
      if (!SU.st || (mode === 'bot') !== !!SU.st.botMode) {
        SU.st = mode === 'bot'
          ? { n: 2, cycles: 7, m0: true, m1: true, m2: true, m4: false, noIso: false, noImpl: false, fut: true, qs: false, noPad: false, seed: Math.floor(Math.random() * 1e9), handover: false, rows: [], botMode: true }
          : { n: 3, cycles: 4, m0: false, m1: false, m2: false, m4: false, noIso: false, noImpl: false, fut: false, qs: false, noPad: false, seed: Math.floor(Math.random() * 1e9), handover: true, rows: [] };
        SU.deal();
        if (mode === 'bot') SU.st.rows[1].bot = SU.BOTS[0][0];
      }
      SU.draw(root);
    },

    deal() {
      const st = SU.st;
      const crews = shuffled(HF_CARDS.crews.map(c => c.id));
      const prev = st.rows;
      st.rows = [];
      for (let i = 0; i < 5; i++) {
        st.rows.push({ name: (prev[i] && prev[i].customName) ? prev[i].name : '', customName: prev[i] && prev[i].customName, crew: crews[i], face: Math.random() < 0.5 ? 0 : 1, bot: prev[i] ? prev[i].bot : null });
      }
    },

    draw(root) {
      const st = SU.st;
      let rows = '';
      for (let i = 0; i < st.n; i++) {
        const r = st.rows[i];
        const crew = HF.cards.crew(r.crew);
        const col = HF_RULES.playerColors[crew.color];
        rows += '<div class="setup-row' + (r.bot ? ' is-bot' : '') + '" style="--pc:' + col + '"><div class="sr-head"><span class="pdot" style="--pc:' + col + ';--ps:22px"></span>' +
          '<input class="sr-name" data-i="' + i + '" placeholder="' + esc(crew.sides[r.face].faction) + '" value="' + esc(r.name) + '">' +
          '<select class="sr-crew" data-i="' + i + '">' + HF_CARDS.crews.map(c => '<option value="' + c.id + '" ' + (c.id === r.crew ? 'selected' : '') +
            (st.rows.slice(0, st.n).some((o, j) => j !== i && o.crew === c.id) ? ' disabled' : '') + '>' + HF.cap(c.color) + ' crew</option>').join('') + '</select>' +
          '<select class="sr-bot" data-i="' + i + '" data-tip="Who plays this seat: a person at this screen, or the game server\'s bot (it takes its Turns and decisions by itself; every move of the game is recorded in the move trace)">' +
            '<option value="" ' + (r.bot ? '' : 'selected') + '>Human</option>' + SU.BOTS.map(([id, label]) => '<option value="' + id + '" ' + (r.bot === id ? 'selected' : '') + '>🤖 ' + esc(label) + '</option>').join('') + '</select></div>' +
          '<div class="sr-sides">' + crew.sides.map((s, f) => {
            const pr = HF_RULES.privileges[s.privilege];
            const art = UI.artSrc({ deck: 'crew', crewId: r.crew, face: f });
            return '<button class="side-tile' + (r.face === f ? ' on' : '') + '" data-i="' + i + '" data-f="' + f + '">' +
              (art ? '<img class="st-art" src="' + art + '" alt="" onerror="this.remove()">' : '') +
              '<div class="st-fac">' + (UI.gfx.logoTry(s.faction) ? '<img class="st-logo" src="' + UI.gfx.logoTry(s.faction) + '" alt="" onerror="this.remove()">' : '') + esc(s.faction) + ' <span class="clout" title="Clout (A = most)">' + s.clout + '</span></div>' +
              '<div class="st-priv"><b>' + esc(pr.name) + '</b> - ' + esc(pr.text) + '</div>' +
              '<div class="st-crew">' + UI.thrustSvg(s.thrust, 34) + '<span>' + esc(s.engine) + '<br>ISRU ' + s.isru.r + ' ' + HF.cards.platforms(s.isru).join('+') + ' · mass ' + s.mass + ' · rad ' + s.rad +
                (s.thrust ? '' : ' · no thrust triangle') + '</span></div></button>';
          }).join('') + '</div></div>';
      }
      const first = st.rows.slice(0, st.n).map((r, i) => ({ i, c: HF.cards.crew(r.crew).sides[r.face].clout })).sort((a, b) => a.c.localeCompare(b.c))[0];
      root.innerHTML =
        '<div class="setup-screen"><div class="setup-card"><h1>' + (st.botMode ? 'New game against the bot' : 'New game') + '</h1>' +
        (st.botMode ? '<p class="small muted">The standard game against the server\'s bot: 2 players, Modules 0-2 with Futures (7 cycles, 84 years). The bot plays seat 2 - change any seat to Human or Bot below. Every move of both sides is recorded (Menu → Download move trace).</p>' : '') +
        '<div class="setup-opts"><div><label>Players</label><div class="chips">' + [1, 2, 3, 4, 5].map(n =>
          '<button class="chip' + (st.n === n ? ' on' : '') + '" data-n="' + n + '">' + n + '</button>').join('') + '</div></div>' +
        '<div><label>Modules</label><label class="chk"><input type="checkbox" class="m0" ' + (st.m0 ? 'checked' : '') + '> Module 0 – Politics</label>' +
        '<label class="chk"><input type="checkbox" class="m1" ' + (st.m1 ? 'checked' : '') + '> Module 1 – Terawatt</label>' +
        '<label class="chk"><input type="checkbox" class="m2" ' + (st.m2 ? 'checked' : '') + '> Module 2 – Colonization</label>' +
        '<label class="chk" data-tip="Module 4 (Exodus): contract auctions after a Fundraise, bids in years, timepieces on the Sunspot Cycle, late fees and the default chit. Needs Module 0; 4-5 Solar Cycles (6-7 with Futures)."><input type="checkbox" class="m4" ' + (st.m4 ? 'checked' : '') + '> Module 4 – Exodus</label>' +
        (st.m4 ? '<label class="chk" data-tip="Module 4 without the isobank: isotope monetization still happens (Isotopes at the Bank are worth 10 Aquas), but the isobank is never founded - no starship chit, isobanker, isovaults or starship - and FINAO stays in Aquas. The contracts change as in full Module 4 (the Exodus deck unlocks, the decks flip to gold); the contracts that have to do with the isobank are out of the game."><input type="checkbox" class="noiso" ' + (st.noIso ? 'checked' : '') + '> without the isobank</label>' +
          '<label class="chk" data-tip="Module 4 option: a Promotion to the Purple-Side needs no augmentations (implants) - the counts of 4C7e are waived. A GW thruster still needs a completed gold-side or Exodus contract to become a TW thruster, a Bernal still needs a Dirtside promotion Colony."><input type="checkbox" class="noimpl" ' + (st.noImpl ? 'checked' : '') + '> Promotions without implants</label>' : '') + '</div>' +
        (SU.futuresOk() ? '<div><label>Futures</label><label class="chk" data-tip="Module 1 (1D): the Purple-Side quests of promoted Colonists, Freighters and GW thrusters earn orange stars worth VP through an Epic Hazard. Needs Modules 0, 1 and 2, and lengthens the game to 7 Solar Cycles (84 years)."><input type="checkbox" class="fut" ' + (st.fut ? 'checked' : '') + '> Futures – 7 cycles (84 years)</label></div>' : '') +
        '<div><label>Length</label><div class="chips">' + (SU.futuresOn() ? (st.m4 ? [[6, 'Futures: 6 cycles (72 years)'], [7, 'Futures: 7 cycles (84 years)']] : [[7, 'Futures: 7 cycles (84 years)']]) : st.m4 ? [[5, 'Exodus: 5 cycles (60 years)'], [4, 'Exodus: 4 cycles (48 years)']] : (st.m0 || st.m1 || st.m2 ? [[5, 'Modules: 5 cycles (60 years)']] : []).concat([[4, 'Full: 4 cycles (48 years)'], [2, 'Medium: 2 cycles (24y)'], [1, 'Taster: 1 cycle (12y)']])).map(([c, l]) =>
          '<button class="chip' + (st.cycles === c ? ' on' : '') + '" data-c="' + c + '">' + l + '</button>').join('') + '</div></div>' +
        '<div><label>Variant</label><label class="chk" data-tip="Appendix V1, for 2+ players and games of 4+ cycles: the first 12 years are a draft - each Turn take the top card of a patent deck into your Hand (no bonus supports, no academia hand limit). Then a bonus round: sell any Hand cards for 1 Aqua each. Then the first Seniority Disk is discarded and the game goes on as normal. Everyone starts with 0 Aquas.">' +
          '<input type="checkbox" class="qs" ' + (SU.qsOk() ? '' : 'disabled ') + (st.qs && SU.qsOk() ? 'checked' : '') + '> Quick Start' + (SU.qsOk() ? '' : ' <span class="muted small">(2+ players, 4+ cycles)</span>') + '</label></div>' +
        '<div><label>House rules</label><label class="chk" data-tip="An Event Roll of 4 (Pad Explosion / Space Debris, K2c) takes nothing. Used in the bots\' training games."><input type="checkbox" class="nopad" ' + (st.noPad ? 'checked' : '') + '> No Pad Explosions</label></div>' +
        '<div><label>Seed</label><input class="seed" type="number" value="' + st.seed + '"></div>' +
        (st.rows.slice(0, st.n).some(r => r.bot) ? '' : '<div><label class="chk"><input type="checkbox" class="ho" ' + (st.handover ? 'checked' : '') + '> Turn report and "pass the device" screen between turns</label></div>') + '</div>' +
        '<div class="setup-help">Each player is dealt a Crew card and secretly picks one of its two factions. Crew lives in LEO, starts with ' + (st.qs && SU.qsOk() ? '0 Aquas (Quick Start).' : '6 Aquas ' +
        '(+2 for Secretary-General).') + ' The best clout becomes 1st Player: <b>' + esc(HF.cards.crew(st.rows[first.i].crew).sides[st.rows[first.i].face].faction) + '</b>.' +
        (st.n >= 3 ? ' Heroism chits are in play.' : ' Heroism chits are not used with fewer than 3 players.') + '</div>' +
        '<div class="setup-rows">' + rows + '</div>' +
        '<div class="setup-foot"><button class="btn ghost" data-a="back">◂ Back</button><button class="btn" data-a="deal">Deal crews again</button>' +
        '<button class="btn primary big" data-a="start">Start game ▸</button></div></div></div>';

      root.querySelector('.setup-card').addEventListener('click', e => {
        const b = e.target.closest('button');
        if (!b) return;
        if (b.dataset.n) { st.n = +b.dataset.n; SU.draw(root); }
        else if (b.dataset.c) { st.cycles = +b.dataset.c; SU.draw(root); }
        else if (b.dataset.f != null) { st.rows[+b.dataset.i].face = +b.dataset.f; SU.draw(root); }
        else if (b.dataset.a === 'deal') { SU.deal(); SU.draw(root); }
        else if (b.dataset.a === 'back') { HF.app.showTitle(); }
        else if (b.dataset.a === 'start') SU.start();
      });
      root.querySelector('.setup-card').addEventListener('change', e => {
        const t = e.target;
        if (t.classList.contains('sr-crew')) { st.rows[+t.dataset.i].crew = t.value; SU.draw(root); }
        if (t.classList.contains('sr-bot')) { st.rows[+t.dataset.i].bot = t.value || null; SU.draw(root); }
        if (t.classList.contains('seed')) st.seed = +t.value || 1;
        if (t.classList.contains('ho')) st.handover = t.checked;
        if (t.classList.contains('nopad')) st.noPad = t.checked;
        if (t.classList.contains('noiso')) st.noIso = t.checked;
        if (t.classList.contains('noimpl')) st.noImpl = t.checked;
        if (t.classList.contains('qs')) { st.qs = t.checked; SU.draw(root); }
        if (t.classList.contains('fut')) { st.fut = t.checked; st.cycles = t.checked ? (st.m4 ? 6 : 7) : 4; SU.draw(root); }
        if (t.classList.contains('m0') || t.classList.contains('m1') || t.classList.contains('m2') || t.classList.contains('m4')) {
          st[['m0', 'm1', 'm2', 'm4'].find(m => t.classList.contains(m))] = t.checked;
          if (st.m4) st.m0 = true;      // Module 4 needs Module 0 (Politics)
          if (!st.m0) st.m4 = false;
          if (st.m4 && !SU.futuresOn() && (st.cycles < 4 || st.cycles > 5)) st.cycles = 4;
          if (!st.m0 && !st.m1 && !st.m2 && st.cycles === 5) st.cycles = 4; // the 60-year game is a module length
          if (!SU.futuresOk() && st.fut) { st.fut = false; st.cycles = 4; }   // Futures need all three modules
          if (st.fut && st.m4 && st.cycles !== 6 && st.cycles !== 7) st.cycles = 6;
          SU.draw(root);
        }
      });
      root.querySelector('.setup-card').addEventListener('input', e => {
        const t = e.target;
        if (t.classList.contains('sr-name')) { st.rows[+t.dataset.i].name = t.value; st.rows[+t.dataset.i].customName = !!t.value; }
      });
    },

    /** Futures (1D) are offered only with Modules 0, 1 and 2 together; with them the game has 7 cycles. */
    futuresOk() { return SU.st.m0 && SU.st.m1 && SU.st.m2; },
    futuresOn() { return SU.futuresOk() && SU.st.fut; },

    /** Quick Start (Appendix V1) needs 2+ players and a game long enough for play after its draft cycle. */
    qsOk() { return SU.st.n >= 2 && SU.st.cycles >= 4; },

    start() {
      const st = SU.st;
      const players = st.rows.slice(0, st.n).map(r => ({ name: r.name.trim(), crew: r.crew, face: r.face, bot: r.bot || undefined }));
      const ids = players.map(p => p.crew);
      if (new Set(ids).size !== ids.length) return UI.toast('Each player needs a different Crew card.', 'bad');
      if (players.some(p => p.bot) && !players.some(p => !p.bot) && !confirm('Every seat is a bot: you would only watch. Start anyway?')) return;
      HF.app.settings.handover = st.handover;
      HF.app.startGame({ players, cycles: st.cycles, seed: st.seed, modules: (st.m0 || st.m1 || st.m2 || st.m4) ? ['m0', 'm1', 'm2', 'm4'].filter(m => st[m]) : undefined, quickStart: st.qs && SU.qsOk() || undefined, futures: SU.futuresOn() || undefined, noPadExplosion: st.noPad || undefined, noIsobank: st.m4 && st.noIso || undefined, noPromotionImplants: st.m4 && st.noImpl || undefined });
      SU.st = null;
    }
  };

  UI.setup = SU;
})(window.HF = window.HF || {});
