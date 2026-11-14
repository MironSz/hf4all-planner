/* Dialogs for movement, cargo, operations, events and game end. */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const MAP = HF.map;
  const O = HF.ops;
  const A = HF.actions;
  const Mv = HF.movement;
  const FS = HF.FS;
  const esc = HF.escape;

  const act = (fn, after) => HF.app.act(fn, after);
  const G = () => HF.app.G;
  const me = () => G().players[G().current];
  const sel = (root, s) => root.querySelector(s);

  const D = {
    /* ================= Movement ================= */
    /**
     * Prepare the Freighter Stack's move (Module 1, 1B4): no thrust triangle and no Fuel - the Freighter card moves the stack with
     * net thrust 1 (2 pushed by a Powersat, plus its Abilities). A negotiated push (N4a) is asked from the server like in movePrep.
     */
    moveFreighter(cube) {
      const g = G();
      const p = me();
      const fr = p.stacks.freighter;
      // Module 1 (1B6): with a cube key ("mfc:<site>" / "mf:<id>") the same dialog moves a Mobile Factory, which moves like the Freighter.
      if (!fr && !cube) return UI.toast('You have no Freighter Stack.', 'bad');
      const V = HF.app.V || {};
      const own = (V.powersat || [])[p.idx];
      const others = g.players.filter(q => q.idx !== p.idx && (V.powersat || [])[q.idx]);
      const card = cube ? null : fr.cards.find(c => !c.crew && HF.cards.deckOf(c.id) === 'freighter');
      const state = { push: false, plan: cube ? null : Mv.freighterPlan(g), seq: 0 };
      let root = null;
      const fetchPlan = () => {
        if (!state.push && !cube) { state.plan = Mv.freighterPlan(g); return draw(); }
        const seq = ++state.seq;
        state.plan = null;
        draw();
        (cube ? HF.app.query('movement.mobilePlan', [cube, { push: state.push }]) : HF.app.query('movement.freighterPlan', [{ push: true }])).then(pl => {
          if (seq !== state.seq) return;
          state.plan = pl;
          if (root && root.isConnected) draw();
        }).catch(err => UI.toast(err.message, 'bad'));
      };
      const draw = () => {
        const pl = state.plan;
        let h = cube
          ? '<p class="hint">A <b>Mobile Factory</b> moves like your promoted Freighter, with its numbers: <b>no Fuel</b>, 1 Burn Space then it coasts (2 pushed by a Powersat), the card\'s Bonus Pivots. ' +
            'It lands and lifts off a Claim of Size 5 or less using itself as the Factory; on top of your own free Claim it becomes a Factory, leaving your Claim abandons the Factory. ' +
            'Each cube moves once per Turn, in any order.</p>'
          : '<p class="hint">The Freighter Stack moves with its Freighter card, not a thrust triangle: <b>no Fuel</b> is burned or tracked. ' +
          'It can move 1 Burn Space and then coasts; pushed by a Powersat it can move 2 - one Pivot or 2 Burn Spaces. Flybys give Bonus Burns as usual. ' +
          'It moves once per Turn, independently of your Rocket.</p>';
        if (!pl) h += '<p class="muted">Loading…</p>';
        else {
          h += '<div class="thr-row' + (pl.ok ? ' on' : ' bad') + '" style="grid-template-columns:56px 1fr">' +
            '<div class="thr-card">' + (card ? UI.cardThumb(card, {}) : cube ? UI.smallCube(S.color(p), 34) : UI.bigCube(S.color(p), 40)) + '</div>' +
            '<div class="thr-info"><div class="thr-name">' + esc(pl.name) + ' <span class="tag" data-tip="No Fuel Strip, no weight class, no solar modifier, no supports">no Fuel</span></div>' +
            '<table class="breakdown">' + pl.parts.map(x => '<tr><td>' + esc(x.label) + '</td><td>' + (x.value > 0 ? '+' : '') + x.value + '</td></tr>').join('') +
            '<tr class="tot"><td>Net thrust (burn limit)</td><td>' + pl.net + '</td></tr></table>' +
            '<div class="thr-foot">' + HF.plural(pl.burnLimit, 'Burn Space') + ' · ' + (pl.pivots ? HF.plural(pl.pivots, 'Bonus Pivot') + ' (not convertible into Burns)' : 'no Bonus Pivots') +
            (pl.pushed ? ' · <span class="good">pushed by a Powersat</span>' : '') + '</div>' +
            (pl.zoneLimit ? '<div class="thr-foot warn">Solar heated: unpushed, it may move out only as far as the ' + esc(HF.zone(pl.zoneLimit).name) + ' zone.</div>' : '') +
            '<div class="thr-foot muted small">Landing and liftoff: always at Size 1 Sites; larger Sites with factory-assist (not through lander burns), net thrust above the Size or an aerobrake landing' +
            (pl.landBelow ? '; Sites below Size ' + pl.landBelow + ' without help' : '') + ' . Hazards apply.</div>' +
            (pl.ok ? '' : '<div class="why">✖ ' + esc(pl.reason) + '</div>') + '</div></div>';
        }
        h += own ? '<p class="muted small">Your Powersat pushes the Freighter Stack automatically.</p>'
          : (others.length ? '<label class="chk perm"><input type="checkbox" data-push ' + (state.push ? 'checked' : '') + '><span>' + others.map(q => UI.dot(q) + '<b>' + esc(q.name) + '</b>').join(' / ') +
            ' <b>gives permission</b>: a negotiated push from ' + (others.length > 1 ? 'a' : 'their') + ' Powersat</span></label>' : '');
        root.querySelector('.modal-body').innerHTML = h;
        const go = root.querySelector('.fr-go');
        if (go) go.disabled = !(pl && pl.ok);
      };
      UI.modal({
        title: cube ? 'Move Mobile Factory' : 'Move Freighter Stack', wide: true, body: '',
        buttons: [{ label: 'Cancel' }, {
          label: 'Start movement ▸', kind: 'primary fr-go', onClick: (c) => {
            if (!state.plan || !state.plan.ok) return UI.toast('The ' + (cube ? 'Mobile Factory' : 'Freighter Stack') + ' cannot move: ' + (state.plan && state.plan.reason), 'bad');
            const push = state.push;
            c();
            act(g2 => (cube ? Mv.startMobile(g2, cube, { push }) : Mv.startFreighter(g2, { push })), () => UI.board.centerOnPlayer());
          }
        }],
        onMount(r0) {
          root = r0;
          if (cube) fetchPlan(); else draw();
          root.addEventListener('change', e => {
            if (e.target.hasAttribute('data-push')) { state.push = e.target.checked; fetchPlan(); }
          });
        }
      });
    },

    /**
     * Prepare movement (H2): only the player's engines - the ones built in the
     * engine builder and the thrust triangles that need no supports.
     */
    movePrep(craft) {
      const g = G();
      const p = me();
      // Module 2 (2B2): the same dialog moves a Bernal Stack ('kalpana' / 'stanford'), a Rocket with its own Fuel Strip; null = the Rocket.
      const ck = craft && craft !== 'rocket' ? craft : null;
      const r = p.stacks[ck || 'rocket'];
      if (!r) return UI.toast('You have no ' + S.STACK_NAME[ck || 'rocket'] + '.', 'bad');
      const engines = Mv.engines(g, ck);
      const an = { st: r.cards.map(HF.cards.stats) };
      const V = HF.app.V || {};
      const others = g.players.filter(q => q.idx !== p.idx && (V.powersat || [])[q.idx]);
      const keyOf = e => e.id || ('card' + e.idx);
      const state = { pick: null, ab: {}, push: false, belt: S.abilityKeys(p.idx).includes('beltSkip') };
      const beltOwn = S.abilityKeys(p.idx).includes('beltSkip');
      const beltOther = g.players.filter(q => q.idx !== p.idx && S.abilityKeys(q.idx).includes('beltSkip'));
      // A negotiated push changes the numbers: those previews are asked from the server.
      const pushed = {};
      const planOf = e => {
        if (!state.push) return state.ab[keyOf(e)] && e.planAb ? e.planAb : e.plan;
        return pushed[keyOf(e) + (state.ab[keyOf(e)] ? '+ab' : '')] || null;
      };
      let root = null;
      const fetchPushed = () => {
        if (!state.push) return;
        const need = engines.filter(e => !planOf(e));
        Promise.all(need.map(e => {
          const k = keyOf(e) + (state.ab[keyOf(e)] ? '+ab' : '');
          return HF.app.query('movement.plan', [e.idx, !!state.ab[keyOf(e)], { push: true, chain: e.chain || null }, ck]).then(pl => { pushed[k] = pl; });
        })).then(() => { if (root && root.isConnected) draw(); }).catch(err => UI.toast(err.message, 'bad'));
      };
      const unbuilt = an.st.map((s, i) => ({ s, i })).filter(x => Mv.needsSupports(x.s) && !engines.some(e => e.idx === x.i));
      const draw = () => {
        const rows = engines.map(e => {
          const k = keyOf(e);
          const pl = planOf(e) || e.plan;
          const ready = !!planOf(e);
          if (state.pick == null && pl.ok && ready) state.pick = k;
          // One line per engine: its name, its numbers and what is special about it; the supports and the thrust breakdown are in the tooltips.
          const st = an.st[e.idx];
          const breakdown = '<table class="breakdown">' + pl.parts.map(x => '<tr><td>' + esc(x.label) + '</td><td>' + (x.value > 0 ? '+' : '') + x.value + '</td></tr>').join('') +
            '<tr class="tot"><td>Net thrust (burn limit)</td><td>' + pl.net + '</td></tr></table>';
          const tags = [];
          if (st.thrust && st.thrust.push) tags.push(['⇉ pushable', 'Pushable: +1 net thrust with a Powersat push']);
          if (pl.pivots) tags.push(['✦ ' + pl.pivots + ' bonus pivot' + (pl.pivots === 1 ? '' : 's'), 'Bonus Pivots: Hohmann pivots without burns']);
          if (st.deck === 'gw') tags.push(['GW/TW', 'GW/TW thrusters ignore movement-modifying supports (1C-a)']);
          if (pl.twSynodic) tags.push(['☄ synodic comets', 'Terawatt: may enter and exit Synodic Comets in any season']);
          if (pl.grade && pl.grade !== 'water') tags.push([HF.cards.gradeName(pl.grade), 'Burns ' + HF.cards.gradeName(pl.grade).toLowerCase() + ' grade Fuel or better']);
          return '<label class="thr-row' + (pl.ok ? '' : ' bad') + (state.pick === k ? ' on' : '') + (ready ? '' : ' plan-loading') + '">' +
            '<input type="radio" name="thr" value="' + k + '" ' + (state.pick === k ? 'checked' : '') + (pl.ok && ready ? '' : ' disabled') + '>' +
            '<div class="thr-thumbs">' + (r.cards[e.idx] ? UI.cardThumb(r.cards[e.idx], { cls: 'eb-mini' }) : '') + '</div>' +
            '<div class="thr-info"><div class="thr-name">' + esc(e.name || pl.name) +
            (e.simple ? ' <span class="tag" data-tip="Needs no generator or reactor: always available">no supports</span>'
              : ' <span class="muted small" data-tip="' + esc('Supports: ' + (pl.chainNames || []).join(', ')) + '">🔧</span>' +
                ' <button type="button" class="icon-btn eng-del" data-del="' + e.id + '" data-tip="Delete this engine">🗑</button>') + '</div>' +
            '<div class="thr-vals"><span data-tip="' + esc(breakdown) + '">Net thrust <b>' + pl.net + '</b></span> · Fuel <b>' + HF.fmtNum(pl.fuelCons) + '</b>/burn' +
            (pl.fuelCons > 0 ? ' · <b>' + Math.floor(pl.fuelAvail / pl.fuelCons) + '</b> burn' + (Math.floor(pl.fuelAvail / pl.fuelCons) === 1 ? '' : 's') : ' · no Fuel needed') +
            tags.map(t => ' <span class="tag" data-tip="' + esc(t[1]) + '">' + esc(t[0]) + '</span>').join('') +
            (pl.gradeOk ? '' : ' · <span class="bad">' + (pl.grade === 'isotope' ? 'an Isotope thruster needs gold Fuel' : 'fuel grade too low') + '</span>') +
            (pl.thermsNeeded > pl.thermsHave ? ' · <span class="bad">cooling ' + pl.thermsNeeded + '/' + pl.thermsHave + ' ❄</span>' : '') +
            (pl.coastOnly ? ' · <span class="warn">net &lt; 1: coasting only</span>' : '') + '</div>' +
            (pl.canAfterburn ? '<label class="ab"><input type="checkbox" data-ab="' + k + '" ' + (state.ab[k] ? 'checked' : '') + '> Afterburn (+' + (pl.afterburnGain || 1) + ' thrust for ' + pl.abSteps + ' fuel step' + (pl.abSteps === 1 ? '' : 's') + ', +1 Therm' +
              (pl.afterburnGain ? '; a GW/TW afterburn,' : '') + ')</label>' : '') +
            (pl.ok ? '' : '<div class="why">✖ ' + esc(pl.reason) + '</div>') + '</div></label>';
        }).join('');
        root.querySelector('.modal-body').innerHTML = '<p class="hint">Choose the engine for this move. Net thrust is fixed for the whole move. ' +
          'Build engines - a thrust triangle with its chosen supports - in the engine builder; they stay with the Rocket.</p>' +
          (rows || '<p class="warn">No engine yet: build one from the thrust-triangle cards in your Rocket.</p>') +
          // Right under the list: build another engine from the cards in the Rocket.
          '<div class="eng-new"><button type="button" class="btn sm" data-build data-tip="Engine builder: a thrust triangle with the supports you choose">🔧 Construct new engine</button>' +
          (unbuilt.length ? '<span class="hint">Not built yet: ' + unbuilt.map(x => esc(x.s.name)).join(', ') + '</span>' : '') + '</div>' +
          (others.length ? '<label class="chk perm"><input type="checkbox" data-push ' + (state.push ? 'checked' : '') + '><span>' + others.map(q => UI.dot(q) + '<b>' + esc(q.name) + '</b>').join(' / ') +
            ' <b>gives permission</b>: a negotiated push from ' + (others.length > 1 ? 'a' : 'their') + ' Powersat</span></label>' : '') +
          // Module 2 (2B4j): a Tourism Cycler Home Bernal designates Spacecraft to forgo the Belt Rolls of the Earth-zone Radiation Belts.
          (beltOwn ? '<label class="chk"><input type="checkbox" data-belt ' + (state.belt ? 'checked' : '') + '><span>🛰 <b>Tourism Cycler</b>: forgo the Belt Rolls in the Radiation Belts near Earth</span></label>'
            : beltOther.length ? '<label class="chk perm"><input type="checkbox" data-belt ' + (state.belt ? 'checked' : '') + '><span>' + beltOther.map(q => UI.dot(q) + '<b>' + esc(q.name) + '</b>').join(' / ') + ' <b>designates this Spacecraft</b> (Tourism Cycler): no Belt Rolls near Earth</span></label>' : '');
      };
      UI.modal({
        title: 'Prepare movement' + (ck ? ' · ' + S.STACK_NAME[ck] : ''), wide: true, body: '',
        buttons: [{ label: 'Cancel' }, {
          label: 'Start movement ▸', kind: 'primary', onClick: (c) => {
            const e = engines.find(x => keyOf(x) === state.pick);
            if (!e) return UI.toast('Choose an engine that can fire.', 'bad');
            const ab = !!state.ab[state.pick];
            c();
            act(g2 => (e.simple ? Mv.start(g2, e.idx, ab, { push: state.push, beltSkip: state.belt }, ck) : Mv.startEngine(g2, e.id, ab, { push: state.push, beltSkip: state.belt }, ck)), () => UI.board.centerOnPlayer());
          }
        }],
        onMount(r0, close) {
          root = r0;
          draw();
          root.addEventListener('click', e => {
            if (e.target.closest('[data-build]')) { e.preventDefault(); close(); return D.engineBuilder(true, ck); }
            const b = e.target.closest('[data-del]');
            if (!b) return;
            e.preventDefault();
            close();
            act(g2 => Mv.deleteEngine(g2, b.dataset.del, ck), () => D.movePrep(ck));
          });
          root.addEventListener('change', e => {
            const t = e.target;
            if (t.name === 'thr') state.pick = t.value;
            if (t.dataset.ab != null) state.ab[t.dataset.ab] = t.checked;
            if (t.hasAttribute('data-push')) state.push = t.checked;
            if (t.hasAttribute('data-belt')) state.belt = t.checked;
            const e0 = engines.find(x => keyOf(x) === state.pick);
            if (e0 && !(planOf(e0) && planOf(e0).ok)) state.pick = null;
            draw();
            fetchPushed();
          });
        }
      });
    },

    /**
     * Engine builder (J1c): pick a thrust-triangle card of the Rocket, then ADD its supports one by one from the cards of the stack - nothing
     * is filled in for the player. The engine being built (the thruster and its open requirements: a generator, one or two reactors, the
     * supports of the supports you pick) stands next to the stack's cards; the cards that can meet the current requirement are highlighted and
     * the player clicks one or drags it onto a requirement (an ineligible drop says why). A picked support can be removed again. The engine
     * can be saved only when every requirement is filled; the saved engine stays with the Rocket until one of its cards leaves it.
     * `back`: return to Prepare movement.
     */
    engineBuilder(back, craft) {
      const g = G();
      const p = me();
      const ck = craft && craft !== 'rocket' ? craft : null; // a Bernal Stack (Module 2), or the Rocket
      const r = p.stacks[ck || 'rocket'];
      if (!r) return UI.toast('You have no ' + S.STACK_NAME[ck || 'rocket'] + '.', 'bad');
      const an = { st: r.cards.map(HF.cards.stats) };
      const cands = an.st.map((s, i) => ({ s, i })).filter(x => Mv.needsSupports(x.s));
      const simple = an.st.map((s, i) => ({ s, i })).filter(x => x.s.thrust && !Mv.needsSupports(x.s));
      const built = Mv.engines(g, ck).filter(e => !e.simple);
      const solar = HF.zone(MAP.zoneOf(r.node)).solar;
      const state = { pick: cands.length ? cands[0].i : null, chain: {}, plan: null, seq: 0, drag: null };
      let root = null;
      const complete = pl => pl && pl.slots && pl.slots.every(sl => sl.chosen && !sl.invalid && sl.pick >= 0);
      const dup = pl => complete(pl) && built.some(e => e.idx === state.pick && e.chain && Object.keys(e.chain).length === pl.slots.length &&
        pl.slots.every(sl => e.chain[sl.key] === sl.pick));
      const picked = () => Object.values(state.chain);
      /** The requirements the player can see: the thruster's, and those of the supports they have picked so far. */
      const visible = pl => ((pl && pl.slots) || []).filter(sl => sl.k === state.pick || picked().includes(sl.k));
      const current = pl => visible(pl).find(sl => !sl.chosen) || null;
      const slotText = sl => {
        const req = an.st[sl.k].req || {};
        const kinds = (sl.type === 'gen' ? req.gen : req.reactor) || [];
        const n = (req.reactors || 1) > 1 && sl.type === 'reactor' ? (+sl.key.replace(/^\d+:reactor/, '') || 1) + ' of ' + req.reactors + ' ' : '';
        return esc(an.st[sl.k].name) + ' needs ' + (sl.type === 'gen' ? 'a generator' : 'a reactor') + ' (' + n + esc(kinds.join(' / ') || 'any') + ')';
      };
      /** Why card j cannot meet requirement sl (the drop is refused with this), or null when it can. */
      const why = (sl, j) => {
        const s = an.st[j], kind = sl.type === 'gen' ? 'generator' : 'reactor';
        if (j === sl.k) return s.name + ' cannot support itself.';
        if (j === state.pick) return 'The thruster is the engine itself.';
        if (picked().includes(j)) return s.name + ' already supports another requirement of this engine.';
        const prov = ((s.prov || {})[sl.type === 'gen' ? 'gen' : 'reactor']) || [];
        const want = ((an.st[sl.k].req || {})[sl.type === 'gen' ? 'gen' : 'reactor']) || [];
        if (!prov.length) return s.name + ' is not a ' + kind + '.';
        if (!prov.some(x => want.includes(x))) return s.name + ' is a ' + prov.join(' / ') + ' ' + kind + '; ' + an.st[sl.k].name + ' needs ' + want.join(' / ') + '.';
        if (!(sl.options || []).includes(j)) return s.name + ' is not Operational here (it needs its own supports and cooling).';
        return null;
      };
      const fetch = () => {
        if (state.pick == null) return draw();
        const seq = ++state.seq;
        HF.app.query('movement.plan', [state.pick, false, { chain: state.chain }, ck]).then(pl => {
          if (seq !== state.seq) return;
          state.plan = pl;
          if (root && root.isConnected) draw();
        }).catch(err => UI.toast(err.message, 'bad'));
      };
      const assign = (sl, j) => {
        const bad = why(sl, j);
        if (bad) return UI.toast(bad, 'bad');
        state.chain[sl.key] = j;
        fetch();
      };
      /** Take a support out again, with the supports that were picked for it. */
      const remove = key => {
        const j = state.chain[key];
        delete state.chain[key];
        ((state.plan && state.plan.slots) || []).filter(x => x.k === j && state.chain[x.key] != null).forEach(x => remove(x.key));
      };
      const draw = () => {
        const pl = state.plan;
        let h = '<p class="hint">An engine is a thrust triangle with the supports you choose for it. <b>Add the supports yourself</b>: for each requirement click a highlighted card of the stack, ' +
          'or drag a card onto the requirement. Supports can have requirements of their own. The engine stays with the Rocket, ready in Prepare movement, until one of its cards leaves it.</p>';
        if (simple.length) h += '<div class="hint eb-avail">Always available, nothing to build: ' + simple.map(x => '<span class="eb-chip">' + UI.cardThumb(r.cards[x.i], { cls: 'eb-mini' }) + esc(x.s.name) + '</span>').join('') + '</div>';
        if (built.length) h += '<div class="hint eb-avail">Built: ' + built.map(e => '<span class="eb-chip">' + [e.idx].concat(Object.values(e.chain || {})).map(j => r.cards[j] ? UI.cardThumb(r.cards[j], { cls: 'eb-mini' }) : '').join('') + esc(e.name) + '</span>').join('') + '</div>';
        if (!cands.length) {
          h += '<p class="warn">No card in your Rocket needs supports.</p>';
        } else {
          h += '<div class="eb-cards">' + cands.map(x => '<label class="opt-row"><input type="radio" name="ebt" value="' + x.i + '"' + (x.i === state.pick ? ' checked' : '') + '> ' +
            UI.cardThumb(r.cards[x.i], { cls: 'eb-mini' }) + UI.thrustSvg(x.s.thrust, 30) + ' <b>' + esc(x.s.name) + '</b></label>').join('') + '</div>';
          if (!pl) h += '<p class="muted">Loading…</p>';
          else {
            const cur = current(pl);
            const slotsHtml = visible(pl).map(sl => {
              const j = sl.chosen ? state.chain[sl.key] : null;
              const head = '<span class="eb-req">' + slotText(sl) + '</span>';
              const body = j != null
                ? '<span class="eb-got">' + UI.cardThumb(r.cards[j], { cls: 'eb-mini' }) + '<b>' + esc(an.st[j].name) + '</b>' + (sl.invalid ? ' <span class="bad">cannot support it</span>' : '') +
                  ' <button type="button" class="icon-btn" data-rm="' + sl.key + '" data-tip="Remove this support (back to the stack)">✕</button></span>'
                : !sl.options.length ? '<span class="bad">no Operational card of your stack can meet this</span>'
                : '<span class="eb-hole">' + (cur === sl ? 'click a highlighted card, or drop one here' : 'drop a card here') + '</span>';
              return '<div class="eb-slot ' + (j != null ? 'filled' : 'open') + (cur === sl ? ' current' : '') + '" data-slot="' + sl.key + '" style="--d:' + sl.depth + '">' + head + body + '</div>';
            }).join('');
            const stackHtml = r.cards.map((c, j) => {
              if (j === state.pick) return '';
              const used = picked().includes(j);
              const ok = cur && !used && !why(cur, j);
              const rad = an.st[j].deck === 'radiator';
              return '<div class="eb-card' + (used ? ' used' : ok ? ' eligible' : cur ? ' dim' : '') + '" data-j="' + j + '"' + (used ? '' : ' draggable="true"') + '>' +
                UI.cardThumb(c, { attrs: 'draggable="false"' }) + '<span class="eb-tag">' + (used ? 'in the engine' : rad ? '❄ ' + (an.st[j].therms || '') + ' (cools automatically)' : ok ? 'can be added' : '') + '</span></div>';
            }).join('');
            h += '<div class="eb-wrap"><div class="eb-engine"><div class="eb-head">The engine' + (cur ? '' : complete(pl) ? ' - complete' : '') + '</div>' +
              '<div class="eb-thr">' + UI.cardThumb(r.cards[state.pick], { cls: 'eb-mini' }) + '<b>' + esc(an.st[state.pick].name) + '</b></div>' +
              (slotsHtml || '<p class="muted">No requirement.</p>') +
              '<table class="breakdown">' + pl.parts.map(x => '<tr><td>' + esc(x.label) + '</td><td>' + (x.value > 0 ? '+' : '') + x.value + '</td></tr>').join('') +
              '<tr class="tot"><td>Net thrust now (burn limit)</td><td>' + pl.net + '</td></tr></table>' +
              '<div class="thr-foot">Fuel ' + HF.fmtNum(pl.fuelCons) + ' steps/burn' + (pl.fuelMul !== 1 ? ' (×' + HF.fmtNum(pl.fuelMul) + ')' : '') +
              (pl.thermsNeeded ? ' · cooling ' + pl.thermsNeeded + '/' + pl.thermsHave + ' ❄' : '') + '</div>' +
              (dup(pl) ? '<p class="hint">✓ This engine is already built.</p>' : complete(pl) ? '' : '<p class="warn">' + (cur ? 'Next: ' + slotText(cur) + '.' : 'Complete the supports of the supports.') + ' Every requirement must be filled to save the engine.</p>') +
              '</div><div class="eb-stack"><div class="eb-head">Cards in your Rocket</div><div class="eb-grid">' + stackHtml + '</div></div></div>';
          }
        }
        root.querySelector('.modal-body').innerHTML = h;
        const save = root.querySelector('.eb-save');
        if (save) save.disabled = !complete(pl) || dup(pl);
      };
      UI.modal({
        title: '🔧 Engine builder', wide: true, body: '',
        buttons: [{ label: back ? '◂ Back' : 'Close', onClick: c => { c(); if (back) D.movePrep(ck); } }, {
          label: 'Save engine', kind: 'primary eb-save', onClick: (c) => {
            if (!complete(state.plan)) return UI.toast('Choose a support for every requirement.', 'bad');
            if (dup(state.plan)) return UI.toast('That engine is already built.', 'bad');
            const i = state.pick, chain = Object.assign({}, state.chain);
            c();
            act(g2 => Mv.saveEngine(g2, i, chain, ck), () => (back ? D.movePrep(ck) : D.engineBuilder(false, ck)));
          }
        }],
        onMount(r0) {
          root = r0;
          draw();
          fetch();
          const markSlots = on => root.querySelectorAll('.eb-slot.open').forEach(s => {
            s.classList.remove('drop-ok', 'drop-no', 'drop-hover');
            if (!on || state.drag == null) return;
            const sl = ((state.plan && state.plan.slots) || []).find(x => x.key === s.dataset.slot);
            s.classList.add(sl && !why(sl, state.drag) ? 'drop-ok' : 'drop-no');
          });
          root.addEventListener('change', e => {
            const t = e.target;
            if (t.name === 'ebt') { state.pick = +t.value; state.chain = {}; state.plan = null; draw(); fetch(); }
          });
          root.addEventListener('click', e => {
            const rm = e.target.closest('[data-rm]');
            if (rm) { remove(rm.dataset.rm); return fetch(); }
            const card = e.target.closest('.eb-card[data-j]');
            if (!card || !state.plan) return;
            const j = +card.dataset.j;
            const cur = current(state.plan);
            if (picked().includes(j)) return UI.toast(an.st[j].name + ' is already in the engine: remove it with ✕ first.', 'bad');
            if (!cur) return UI.toast('Every requirement is filled' + (complete(state.plan) ? ': save the engine.' : '.'), 'bad');
            assign(cur, j);
          });
          root.addEventListener('dragstart', e => {
            const card = e.target.closest('.eb-card[data-j]');
            if (!card) return;
            state.drag = +card.dataset.j;
            e.dataTransfer.effectAllowed = 'move';
            try { e.dataTransfer.setData('text/plain', 'hf4a-support'); } catch (err) { /* old browsers */ }
            card.classList.add('dragging');
            markSlots(true);
          });
          root.addEventListener('dragend', () => { state.drag = null; root.querySelectorAll('.dragging').forEach(x => x.classList.remove('dragging')); markSlots(false); });
          root.addEventListener('dragover', e => {
            const s = e.target.closest('.eb-slot');
            if (!s || state.drag == null || !s.classList.contains('open')) return;
            e.preventDefault();   // always accept, so the drop can say why it was refused
            e.dataTransfer.dropEffect = 'move';
            s.classList.add('drop-hover');
          });
          root.addEventListener('dragleave', e => {
            const s = e.target.closest('.eb-slot');
            if (s && !s.contains(e.relatedTarget)) s.classList.remove('drop-hover');
          });
          root.addEventListener('drop', e => {
            const s = e.target.closest('.eb-slot');
            if (!s || state.drag == null) return;
            e.preventDefault();
            const j = state.drag;
            state.drag = null;
            markSlots(false);
            const sl = ((state.plan && state.plan.slots) || []).find(x => x.key === s.dataset.slot);
            if (!sl) return;
            if (s.classList.contains('filled')) return UI.toast('Remove the support in that slot first (✕).', 'bad');
            assign(sl, j);
          });
        }
      });
    },
    /** The support chain of thruster i as one picker per requirement (J1b, J1c). */
    chainPicker(an, i, slots, solar, explicit) {
      if (!slots || !slots.length) return '';
      const note = (j) => {
        const s = an.st[j], m = s.mod || {}, req = s.req || {};
        const bits = [];
        if (m.thrust) bits.push((m.thrust > 0 ? '+' : '') + m.thrust + ' thrust');
        if (m.solar || s.solar) bits.push(solar == null ? 'solar: dead here' : 'solar ' + (solar > 0 ? '+' : '') + solar);
        if (m.fuelMul) bits.push('fuel ×' + HF.fmtNum(m.fuelMul));
        if (req.therms) bits.push('❄' + req.therms);
        if ((req.gen || []).length) bits.push('needs ' + req.gen.join('/') + ' gen.');
        if ((req.reactor || []).length) bits.push('needs ' + ((req.reactors || 1) > 1 ? req.reactors + ' ' : '') + req.reactor.join('/') + ((req.reactors || 1) > 1 ? ' reactors' : ' reactor'));
        return s.name + (bits.length ? ' (' + bits.join(', ') + ')' : '');
      };
      return '<div class="chain"><div class="chain-h">Support chain</div>' + slots.map(sl => {
        // A card needing two reactors (Colliding FRC, 1C3a) has two reactor slots, keys 'k:reactor' and 'k:reactor2'.
        const nReact = (an.st[sl.k].req || {}).reactors || 1;
        const ord = sl.type === 'reactor' && nReact > 1 ? ' (' + (+sl.key.replace(/^\d+:reactor/, '') || 1) + ' of ' + nReact + ')' : '';
        const what = esc(an.st[sl.k].name) + ' needs a ' + (sl.type === 'gen' ? 'generator' : 'reactor') + ord + ': ';
        let pick;
        if (sl.pick < 0 || !sl.options.length) pick = '<span class="bad">none Operational</span>';
        else if (sl.options.length === 1 && (!explicit || sl.chosen)) pick = '<b>' + esc(note(sl.options[0])) + '</b>';
        else {
          pick = '<select data-chain="' + i + '" data-slot="' + sl.key + '"' + (explicit && !sl.chosen ? ' class="eb-open"' : '') + '>' +
            (explicit && !sl.chosen ? '<option value="" selected>- choose -</option>' : '') + sl.options.map(j =>
            '<option value="' + j + '"' + (j === sl.pick && (!explicit || sl.chosen) ? ' selected' : '') + '>' + esc(note(j)) + '</option>').join('') + '</select>';
        }
        return '<div class="chain-slot" style="--d:' + sl.depth + '">' + what + pick + '</div>';
      }).join('') + '</div>';
    },

    /**
     * Click on a move option: an opponent's Factory asks for permission or a
     * hijack, hazards ask about FINAO first.
     */
    stepTo(nodeId, powered) {
      const g = G();
      const opt = Mv.options(g).find(o => o.to === nodeId);
      if (!opt) return false;
      if (!opt.legal) { UI.toast('Cannot move to ' + MAP.name(nodeId) + ': ' + opt.reason, 'bad'); return true; }
      if (opt.canAssist && !powered) { // H6: the thrust allows a powered liftoff, but the player may use the Factory instead (H6c)
        UI.modal({
          title: '🏭 Liftoff method',
          body: '<p>Your thrust lifts you off <b>' + esc(MAP.name(g.move.node)) + '</b> powered. You may use the Factory there instead: a factory-assisted liftoff ' +
            'ignores a Crash Hazard in the first Space and makes a Hazard Roll unless the Site is colonized or you have Powersat (H6c).</p>',
          buttons: [{ label: 'Cancel' },
            { label: 'Powered liftoff ▸', onClick: c => { c(); D.stepTo(nodeId, true); } },
            { label: 'Factory-assist ▸', kind: 'primary', onClick: c => { c(); act(g2 => Mv.step(g2, nodeId, { assist: true })); } }]
        });
        return true;
      }
      const needsRoll = opt.hazard || ((opt.factoryLiftoff || opt.factoryLanding) && opt.hazardRoll);
      const owner = opt.factoryOwner != null ? g.players[opt.factoryOwner] : null;
      // H6a: the thrust is too low for a powered liftoff - the Factory lifts the Rocket off (H6c); say so, with its cost and risk.
      const weak = opt.factoryLiftoff && !opt.rocketplane;
      const weakIntro = weak ? '<p>Your net thrust <b>' + g.move.net + '</b> is not above the Size <b>' + MAP.node(g.move.node).size + '</b> of <b>' + esc(MAP.name(g.move.node)) +
        '</b>: a powered liftoff is impossible (H6a). The Factory there can lift you off instead - a <b>factory-assisted liftoff</b> (H6c), which also ignores a Crash Hazard in the first Space.</p>' : '';
      if (weak && !needsRoll && !owner) {
        UI.modal({
          title: '🏭 Thrust too low: factory-assisted liftoff?',
          body: weakIntro + '<p><b>Cost:</b> none. <b>Risk:</b> none - no Hazard Roll, ' + (MAP.node(g.move.node) && g.sites[g.move.node] && g.sites[g.move.node].colony ? 'the Site is colonized' : 'you have Powersat') + ' (H6c).</p>',
          buttons: [{ label: 'Cancel' }, { label: 'Factory-assisted liftoff ▸', kind: 'primary', onClick: c => { c(); act(g2 => Mv.step(g2, nodeId, {})); } }]
        });
        return true;
      }
      if (!needsRoll && !owner && !opt.rocketplane) { act(g2 => Mv.step(g2, nodeId, {})); return true; }
      // null when the opponent's Factory is used without a ticked permission or hijack.
      const choices = (w, finao, tophat) => {
        const c = { finao };
        if (tophat) c.tophat = true;
        if (owner) {
          const use = D.permUse(w, 'fu', 0);
          if (!use) { UI.toast('Tick “' + owner.name + ' gives permission” (or a Factory Hijack).', 'bad'); return null; }
          c[use] = true;
        }
        return c;
      };
      const factory = owner ? '<div class="fac-use"><p>This factory-assisted ' + (opt.factoryLanding ? 'landing' : 'liftoff') + ' uses <b>' + esc(owner.name) + '’s Factory</b> on ' +
        esc(MAP.name(opt.factoryLanding ? nodeId : g.move.node)) + ' .</p>' +
        D.permBox(opt, 'fu', 0, 'N5', ' - agree any price in the 🤝 Deal screen') + '</div>' : '';
      const plane = opt.rocketplane ? '<p>🛩 <b>Acetylene rocketplane liftoff</b>: your stacks on ' + esc(MAP.name(g.move.node)) + ' spend <b>' +
        opt.rocketplane + ' FTs</b> (2 × the Wet Mass at liftoff; they are burnt, not loaded aboard). The rocketplane carries you into the lander burn ' +
        'without thrust above the Site’s Size; after it, lander burns are burns you cannot stop on.</p>' : '';
      if (!needsRoll) {
        UI.modal({
          title: opt.rocketplane ? '🛩 Acetylene rocketplane' : weak ? '🏭 Thrust too low: factory-assisted liftoff?' : '🏭 Opponent’s Factory',
          body: weakIntro + plane + factory + (weak ? '<p><b>Risk:</b> none - no Hazard Roll (a colonized Site or Powersat, H6c).</p>' : ''),
          buttons: [{ label: 'Cancel' }, { label: opt.rocketplane ? 'Spend ' + opt.rocketplane + ' FTs & lift off ▸' : 'Move ▸', kind: 'primary', onClick: (c, w) => { const ch = choices(w, false); if (!ch) return; c(); act(g2 => Mv.step(g2, nodeId, ch)); } }]
        });
        return true;
      }
      if (g.move.craft === 'starship') { // Module 4 (4D3f): any player may pay 1 Isotope at their Bank so the starship makes no Hazard Roll
        const payers = g.players.filter(q => ((q.stacks.leo && q.stacks.leo.isoFts) || 0) >= 1);
        UI.modal({
          title: '⚠ Starship Hazard Roll',
          body: '<p>Moving to <b>' + esc(MAP.name(nodeId)) + '</b> means ' + (opt.hazard === 'aero' ? 'an Aerobrake Hazard' : 'a Crash Hazard') + '. Roll 1d6: on a <b>1</b> the starship and everything aboard is lost (the medallions with it).</p>' +
            '<p>Instead, <b>any player</b> may pay 1 Isotope from their Bank (it goes to the speculator) so that no roll is made (4D3f).' + (payers.length ? '' : ' Nobody has an Isotope at their Bank.') + '</p>',
          buttons: [{ label: 'Cancel' },
            ...payers.map(q => ({ label: 'Pay 1 Isotope: ' + q.name, onClick: c => { c(); act(g2 => Mv.step(g2, nodeId, { payer: q.idx })); } })),
            { label: 'Roll the die', kind: 'primary', onClick: c => { c(); act(g2 => Mv.step(g2, nodeId, {})); } }]
        });
        return true;
      }
      const cost = A.finaoCost(g, me());
      const what = opt.hazard ? (opt.hazard === 'aero' ? 'an Aerobrake Hazard' : 'a Crash Hazard') :
        opt.rocketplane ? 'a factory-assisted rocketplane liftoff' : 'a factory-assisted ' + (opt.factoryLanding ? 'landing' : 'liftoff');
      UI.modal({
        title: weak ? '🏭 Thrust too low: factory-assisted liftoff?' : '⚠ Hazard Roll',
        body: weakIntro + plane + factory + '<p>' + (weak ? '<b>Risk:</b> ' : '') + 'Moving to <b>' + esc(MAP.name(nodeId)) + '</b> means ' + what + '. Roll 1d6: on a <b>1</b> every card and FT in your Rocket is lost.</p>' +
          (opt.flags.includes('Sails burn up!') ? '<p class="warn">Your Sails are decommissioned on entering the aerobrake regardless of the roll.</p>' : '') +
          '<p>You may instead pay <b>FINAO</b> (' + cost + ' ' + HF.actions.finaoUnit() + ', you have ' + HF.actions.finaoPurse() + ') to succeed automatically.</p>' +
          (opt.tophat ? '<p>🎩 Your <b>tophat</b> contract can pay for this Hazard: no roll and no FINAO (once a Turn).</p>' : ''),
        buttons: [{ label: 'Cancel' },
          ...(opt.tophat ? [{ label: '🎩 Tophat: free', kind: 'primary', onClick: (c, w) => { const ch = choices(w, false, true); if (!ch) return; c(); act(g2 => Mv.step(g2, nodeId, ch)); } }] : []),
          { label: 'Pay FINAO (' + cost + ')', disabled: HF.actions.finaoPurse() < cost, onClick: (c, w) => { const ch = choices(w, true); if (!ch) return; c(); act(g2 => Mv.step(g2, nodeId, ch)); } },
          { label: 'Roll the die', kind: 'primary', onClick: (c, w) => { const ch = choices(w, false); if (!ch) return; c(); act(g2 => Mv.step(g2, nodeId, ch)); } }]
      });
      return true;
    },

    /**
     * Using an opponent's Factory (o.owner / o.factoryOwner): the owner's permission is an
     * orange tick box, unticked every time; the Factory Hijack (Felony) is the alternative
     * (an option without a `hijack` check - Promotion - has the permission only).
     */
    permBox(o, cls, i, ref, note) {
      const ownerIdx = o.owner != null ? o.owner : o.factoryOwner;
      if (ownerIdx == null) return '';
      const owner = G().players[ownerIdx];
      // Module 0, Freedom To Roam Treaty: the opponent's Factory counts as your own - no permission to ask for.
      if (D.treaty()) return '<div class="perm-box treaty" data-i="' + i + '"><span class="muted small">' + UI.dot(owner) + 'Freedom To Roam Treaty: ' + esc(owner.name) + '’s Factory counts as yours, no permission needed.</span></div>';
      return '<div class="perm-box" data-i="' + i + '">' +
        '<label class="chk perm"><input type="checkbox" class="' + cls + '-perm" data-i="' + i + '"><span>' + UI.dot(owner) + '<b>' + esc(owner.name) + ' gives permission</b>' + (note || '') + '</span></label>' +
        (o.hijack ? '<label class="chk' + (o.hijack.ok ? '' : ' off') + '"><input type="checkbox" class="' + cls + '-hijack" data-i="' + i + '"' + (o.hijack.ok ? '' : ' disabled') + '> ☠ Factory Hijack instead (Felony, no permission)' +
          (o.hijack.ok ? '' : ' <span class="muted">- ' + esc(o.hijack.reason) + '</span>') + '</label>' : '') + '</div>';
    },

    /** Module 0: is the Freedom To Roam Treaty in force for the current player (view.politics.treaty)? */
    treaty() { const v = HF.politics.view(); return !!(v && v.treaty); },

    /** 'permission' / 'hijack' as ticked in a permBox, or null. */
    permUse(w, cls, i) {
      if (D.treaty()) return 'permission';
      const on = k => { const x = w.querySelector('.' + cls + '-' + k + '[data-i="' + i + '"]'); return !!(x && x.checked); };
      return on('perm') ? 'permission' : on('hijack') ? 'hijack' : null;
    },

    /** An operation option at an opponent's Factory without a ticked permission or hijack: warn and stay. */
    permMissing(o, use) {
      if (o.owner == null || use) return false;
      UI.toast('Tick “' + G().players[o.owner].name + ' gives permission” (or a Factory Hijack).', 'bad');
      return true;
    },

    /** Murder/Suicide (Felony, once per Turn). */
    murder() {
      const g = G();
      const opts = A.murderOptions(g);
      if (!opts.length) return UI.toast('No Human under your control to decommission.', 'bad');
      UI.modal({
        title: '☠ Murder / Suicide (Felony)', wide: true,
        body: '<p>Once per Turn, a Felony lets you voluntarily decommission a Human under your control: it returns to its owner’s LEO stack. ' +
          'A glory chit it carries goes to the owner’s playmat low side up. Suicide is the same as Murder except no other Human needs to be present.</p>' +
          opts.map((o, i) => {
            const q = g.players[o.pi];
            const card = q.stacks[o.key].cards[o.idx];
            return '<label class="opt-row' + (o.ok ? '' : ' bad') + '"><input type="radio" name="mu" value="' + i + '"' + (o.ok ? '' : ' disabled') + (o.ok && !opts.slice(0, i).some(x => x.ok) ? ' checked' : '') + '> ' +
              '<b>' + o.kind + ':</b> ' + UI.cardMini(card) + ' in ' + esc(q.name) + '’s ' + S.STACK_NAME[o.key] + ' at ' + esc(MAP.name(o.node)) +
              (o.ok ? '' : ' <span class="muted">- ' + esc(o.reason) + '</span>') + '</label>';
          }).join(''),
        buttons: [{ label: 'Cancel' }, { label: 'Commit the Felony', kind: 'danger', onClick: (c, w) => {
          const r = sel(w, 'input[name=mu]:checked');
          if (!r) return UI.toast('Nothing possible.', 'bad');
          const o = opts[+r.value];
          c(); act(g2 => A.murder(g2, o.pi, o.key, o.idx));
        } }]
      });
    },

    /* ================= Cargo: cards and FTs move by drag and drop (dock, playmat), no dialog ================= */
    cardActions(pi, key, idx) {
      const g = G();
      const p = g.players[pi];
      const c = p.stacks[key].cards[idx];
      const st = HF.cards.stats(c);
      const status = HF.cards.statusAt(pi, key, idx);
      const mine = pi === g.current && !g.move && !g.pending;
      const buttons = [{ label: 'Close' }];
      if (mine) {
        if (!c.crew) buttons.unshift({ label: 'Decommission to Hand', kind: 'danger', onClick: cl => { cl(); act(g2 => A.voluntaryDecommission(g2, key, idx)); } });
        if (st.deck === 'radiator' && c.orient !== 'light') buttons.unshift({ label: 'Rotate to light', onClick: cl => { cl(); act(g2 => A.radiatorToLight(g2, key, idx)); } });
        const fuel = key === 'rocket' && p.stacks.rocket.fuel;
        if (st.deck === 'radiator' && c.orient !== 'light' && fuel && fuel.grade === 'dirt') {
          buttons.unshift({ label: 'Fogg: rotate, keep Wet', onClick: cl => { cl(); act(g2 => A.radiatorToLight(g2, key, idx, true)); } });
        }
      }
      UI.modal({ title: esc(st.name), body: '<div class="card-pair">' + UI.cardFull(st, { status, statusOk: status === 'Operational' }) + '</div>' +
        '<p class="hint">' + esc(p.name) + ' · ' + S.STACK_NAME[key] + ' at ' + esc(MAP.name(S.stackNode(p, key))) + '</p>', buttons });
    },

    /** Mixing note for Fuel of the Rocket's tanks meeting FTs of `grade`, or ''. */
    mixNote(fuel, grade) {
      if (!fuel || !FS.fuelSteps(fuel) || !fuel.grade || fuel.grade === grade) return '';
      const low = HF.cards.gradeName(FS.lowerGrade(fuel.grade, grade)).toLowerCase();
      return '<p class="warn">Your Fuel is ' + HF.cards.gradeName(fuel.grade).toLowerCase() + ' grade: loading ' + HF.cards.gradeName(grade).toLowerCase() + ' makes all of it ' + low + ' grade.</p>';
    },

    /**
     * Ask for a number of FTs of one colour: counts = { water: n, isotope: m } (blue / gold beads, F4); the
     * colour is a choice only when both are there. cb(grade, n).
     */
    askFts(title, html, counts, label, cb) {
      const grades = ['water', 'isotope'].filter(g => counts[g] > 0);
      if (!grades.length) return UI.toast('No FTs.', 'bad');
      const name = g => (g === 'isotope' ? 'isotope (gold) FTs' : 'water (blue) FTs');
      UI.modal({
        title, body: html +
          (grades.length > 1 ? '<div class="form-row"><label>Colour</label><select class="af-g">' + grades.map(g => '<option value="' + g + '">' + name(g) + ' (' + counts[g] + ')</option>').join('') + '</select></div>' : '') +
          '<div class="form-row"><label>How many</label><input type="number" class="af-n" min="1" max="' + Math.max(...grades.map(g => counts[g])) + '" value="1"></div>',
        buttons: [{ label: 'Cancel' }, { label, kind: 'primary', onClick: (c, w) => {
          const g = sel(w, '.af-g') ? sel(w, '.af-g').value : grades[0];
          const n = Math.max(1, Math.min(counts[g], +sel(w, '.af-n').value || 1));
          c(); cb(g, n);
        } }]
      });
    },

    loadFuel(craft) {
      const p = me();
      const ck = craft && craft !== 'rocket' ? craft : null; // a Bernal Stack (Module 2): all its Fuel is dirt
      const tk = ck || 'rocket';
      const r = p.stacks[tk];
      if (!r) return UI.toast('You have no ' + S.STACK_NAME[tk] + '.', 'bad');
      // Sources are (stack, colour): blue FTs / Aquas, and gold isotope FTs (Module 1).
      const srcs = [];
      for (const k of S.STACKS) {
        if (k === tk || !p.stacks[k] || S.ftNode(p, k) !== r.node) continue; // the Aquas are at the Home Bernal's Space, not in LEO (2B3a)
        if (S.stackFts(p, k) > 0) srcs.push({ k, g: 'water', n: S.stackFts(p, k) });
        if (S.stackIsoFts(p, k) > 0) srcs.push({ k, g: 'isotope', n: S.stackIsoFts(p, k) });
      }
      if (r.fts) srcs.push({ k: tk, g: 'water', n: r.fts });
      if (r.isoFts) srcs.push({ k: tk, g: 'isotope', n: r.isoFts });
      if (!srcs.length) return UI.toast('No FTs or Aquas are Colocated with your ' + S.STACK_NAME[tk] + '.', 'bad');
      const room = FS.MAX_MASS - FS.stepToPos(r.fuel ? r.fuel.wet : FS.massToStep(r.fuel ? r.fuel.dry : 1)).mass;
      // With a Home Bernal the Aquas are in the Bank there (2B3a), not in LEO.
      const label = x => (x.k === tk ? S.STACK_NAME[tk] + ' cargo' : x.k === 'leo' && S.homeKey(p) ? 'Home Bernal (Bank)' : S.STACK_NAME[x.k]) + ' (' + x.n + (x.g === 'isotope' ? ' isotope FT, gold' : (x.k === 'leo' ? ' Aquas' : ' FT')) + ')';
      // "Load all": every FT of the source that fits (the craft's own Cargo FTs always fit: the Wet chit stays).
      const most = x => x.k === tk ? x.n : Math.max(0, Math.min(x.n, room));
      const load = (x, n) => act(g2 => (x.k === tk ? A.ftToFuel(g2, n, x.g, ck) : A.loadFuel(g2, x.k, n, x.g, ck)));
      UI.modal({
        title: 'Load fuel' + (ck ? ' · ' + S.STACK_NAME[ck] : ''),
        body: '<div class="form-row"><label>From</label><select class="lf-src">' + srcs.map((x, i) => '<option value="' + i + '">' + esc(label(x)) + '</option>').join('') + '</select></div>' +
          '<div class="form-row"><label>Tanks</label><input type="number" class="lf-n" min="1" value="1"></div><p class="hint">' +
          (ck ? 'A Bernal is a dirt rocket: every FT you load becomes dirt Fuel. A Bernal keeps its Fuel across Turns while it is your flying Bernal; moving another Bernal forfeits it (house rule, 2B2d).' : 'Gold (isotope) FTs give isotope Fuel, the only grade a GW/TW thruster burns; Fuel of two grades mixes down to the lower one.') + '</p>' +
          '<div class="lf-preview"></div>',
        buttons: [{ label: 'Cancel' },
          { label: 'Load all', id: 'lf-all', onClick: (c, w) => { const x = srcs[+sel(w, '.lf-src').value]; if (!most(x)) return UI.toast('No room left on the Fuel Strip.', 'bad'); c(); load(x, most(x)); } },
          { label: 'Load', kind: 'primary', onClick: (c, w) => { const x = srcs[+sel(w, '.lf-src').value], n = +sel(w, '.lf-n').value; c(); load(x, n); } }],
        onMount(root) {
          const upd = () => {
            const all = document.getElementById('lf-all');
            if (all) all.textContent = 'Load all (' + most(srcs[+sel(root, '.lf-src').value]) + ')';
            const n = +sel(root, '.lf-n').value || 0;
            const x = srcs[+sel(root, '.lf-src').value];
            const f0 = r.fuel || FS.create(Math.max(1, S.cargoMass(p, tk)));
            const f = Object.assign({}, f0);
            const own = x.k === tk;
            try {
              if (n > x.n) throw new Error('Only ' + x.n + (own ? ' FTs are carried as Cargo.' : x.k === 'leo' ? ' Aquas are there.' : ' FTs are there.'));
              if (own) { // the craft's own Cargo FTs (G2a): they leave the Cargo - the Dry chit drops, the Wet chit stays
                const had = FS.fuelSteps(f) > 0;
                FS.setDry(f, Math.max(1, f.dry - n), 'fixed');
                f.grade = ck ? 'dirt' : had ? FS.lowerGrade(f.grade, x.g) : x.g;
              } else FS.addFuel(f, n, ck ? 'dirt' : x.g); // G1b: Fuel is not Cargo - only the Wet chit moves
              sel(root, '.lf-preview').innerHTML = (ck ? '' : D.mixNote(r.fuel, x.g)) + UI.fuelStrip(f, { color: S.color(p) }) +
                '<p>Dry <b>' + f0.dry + ' → ' + f.dry + '</b> · Wet <b>' + FS.label(f0.wet) + ' → ' + FS.label(f.wet) + '</b> · ' +
                (own ? 'Cargo FTs become Fuel: the Dry Mass drops, the Wet Mass stays (G2a).'
                  : 'Fuel is not Cargo: each tank moves only the Wet Mass chit one Mass right along the red line (G1b); room left on the strip: ' + room + ' tanks.') + '</p>' +
                '<p>' + UI.fuelSummary(f) + '</p>';
            } catch (e) { sel(root, '.lf-preview').innerHTML = '<p class="bad">' + esc(e.message) + '</p>'; }
          };
          sel(root, '.lf-n').addEventListener('input', upd);
          sel(root, '.lf-src').addEventListener('change', upd);
          upd();
        }
      });
    },

    ftToFuel(craft) {
      const ck = craft && craft !== 'rocket' ? craft : null;
      const r = me().stacks[ck || 'rocket'];
      if (!r) return UI.toast('You have no ' + S.STACK_NAME[ck || 'rocket'] + '.', 'bad');
      if (!r.fts && !r.isoFts) return UI.toast('Your ' + S.STACK_NAME[ck || 'rocket'] + ' carries no FT beads.', 'bad');
      D.askFts('FT → Fuel', '<p>Turn FT beads carried as cargo into Wet Mass Fuel. Dry Mass drops, Wet Mass stays. Gold FTs give isotope Fuel; mixed grades mix down.</p>' +
        (r.fuel && FS.fuelSteps(r.fuel) ? '<p class="muted small">Your Fuel is ' + HF.cards.gradeName(r.fuel.grade).toLowerCase() + ' grade.</p>' : ''),
        { water: r.fts || 0, isotope: r.isoFts || 0 }, 'Convert', (g, n) => act(g2 => A.ftToFuel(g2, n, g, ck)));
    },

    fuelToFt(craft) {
      const ck = craft && craft !== 'rocket' ? craft : null;
      const r = me().stacks[ck || 'rocket'];
      if (!r || !r.fuel) return UI.toast('No fuel.', 'bad');
      let max = 0;
      while (r.fuel.wet >= FS.massToStep(r.fuel.dry + max + 1) && r.fuel.dry + max + 1 <= FS.MAX_MASS) max++;
      if (!max) return UI.toast('Not enough fuel for a whole FT.', 'bad');
      const gold = r.fuel.grade === 'isotope';
      UI.askNumber('Unload fuel (Fuel → FT)', '<p>Pump Fuel back into ' + (gold ? 'gold (isotope) ' : '') + 'FT beads carried as Cargo in the ' + S.STACK_NAME[ck || 'rocket'] +
        ' (G2b): the Dry Mass grows by one per FT, the Wet Mass stays - nothing is jettisoned. Not possible with dirt Fuel.</p>', 1, max, max, 'Unload', n => act(g2 => A.fuelToFt(g2, n, ck)));
    },

    /** G1f: dump Fuel steps to space; n = the steps first proposed (the Wet Mass chit dragged on the strip), default 1. */
    jettisonFuel(craft, n) {
      const ck = craft && craft !== 'rocket' ? craft : null;
      const r = me().stacks[ck || 'rocket'];
      if (!r) return UI.toast('You have no ' + S.STACK_NAME[ck || 'rocket'] + '.', 'bad');
      const steps = FS.fuelSteps(r.fuel);
      if (!steps) return UI.toast('No fuel to jettison.', 'bad');
      const n0 = Math.max(1, Math.min(steps, Math.round(+n || 1)));
      UI.modal({
        title: 'Jettison fuel' + (ck ? ' · ' + S.STACK_NAME[ck] : ''), body: '<p>Dump fuel steps to space, e.g. to reach a lighter weight class before moving.</p>' +
          '<div class="num-row"><input type="range" min="1" max="' + steps + '" value="' + n0 + '" class="num-range"><input type="number" min="1" max="' + steps + '" value="' + n0 + '" class="num-input"></div><div class="jf-prev"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Jettison', kind: 'danger', onClick: (c, w) => { const n = +sel(w, '.num-input').value; c(); act(g2 => A.jettisonFuel(g2, n, ck)); } }],
        onMount(root) {
          const rng = sel(root, '.num-range'), num = sel(root, '.num-input');
          const upd = () => {
            const f = Object.assign({}, r.fuel); f.wet -= +num.value;
            sel(root, '.jf-prev').innerHTML = UI.fuelStrip(f, { color: S.color(me()) }) + '<p>' + UI.fuelSummary(f) + '</p>';
          };
          rng.addEventListener('input', () => { num.value = rng.value; upd(); });
          num.addEventListener('input', () => { rng.value = num.value; upd(); });
          upd();
        }
      });
    },

    /** Jettison FT beads of a stack; grade ('isotope' for the gold beads) when the bead clicked is known. */
    jettisonFts(key, grade) {
      const counts = { water: S.stackFts(me(), key), isotope: S.stackIsoFts(me(), key) };
      if (grade === 'isotope') counts.water = 0;
      else if (grade === 'water') counts.isotope = 0;
      D.askFts('Jettison FTs', '<p>Discard FT beads from ' + S.STACK_NAME[key] + ' to the Pool.</p>', counts, 'Jettison', (g, v) => act(g2 => A.jettisonFts(g2, key, v, g)));
    },

    fogg() {
      const r = me().stacks.rocket;
      const list = r.cards.map((c, i) => ({ c, i })).filter(x => !x.c.crew);
      if (!list.length) return UI.toast('Nothing to feed into the hopper.', 'bad');
      UI.modal({
        title: 'Phileas Fogg refuel', body: '<p>Decommission Rocket cards to your Hand: Dry Mass drops by their mass, Wet Mass stays, and all fuel becomes <b>dirt</b> grade. ' +
          'Once the Wet Mass chit is gray, a heavy radiator can also be rotated to light this way (card menu: <i>Fogg: rotate, keep Wet</i>).</p>' +
          '<div class="t-cards">' + list.map(x => '<label class="chk"><input type="checkbox" value="' + x.i + '"> ' + UI.cardMini(x.c) + '</label>').join('') + '</div>',
        buttons: [{ label: 'Cancel' }, { label: 'Feed the hopper', kind: 'danger', onClick: (c, w) => {
          const idxs = UI.$$('.t-cards input:checked', w).map(x => +x.value); c(); act(g2 => A.phileasFogg(g2, idxs));
        } }]
      });
    },

    swap() {
      const g = G();
      if (S.hasModule(g, 'm1')) return D.swapStacks();
      UI.modal({
        title: 'Swap Rocket and Outpost', body: '<p>The Rocket figure and an outpost chit trade places (and stacks). Fuel left on the strip is lost - convert it to FTs first if you want to keep it.</p>',
        buttons: [{ label: 'Cancel' }, { label: 'With Outpost 1', onClick: c => { c(); act(g2 => A.swapRocket(g2, 'out1')); } },
          { label: 'With Outpost 2', onClick: c => { c(); act(g2 => A.swapRocket(g2, 'out2')); } }]
      });
    },

    /**
     * G1e with Module 1: exchange any two of the Rocket, Outpost and Freighter slots (1Ba). A stack becomes the
     * Freighter Stack only if it holds the Freighter card (1B2) and fits its Load-limit (1B3a).
     */
    swapStacks() {
      const p = me();
      const slots = ['rocket', 'out1', 'out2', 'freighter'];
      const nm = k => (k === 'freighter' ? 'Freighter Stack' : S.STACK_NAME[k]);
      const opt = (k, sel_) => '<option value="' + k + '"' + (k === sel_ ? ' selected' : '') + '>' + nm(k) + (p.stacks[k] ? ' (' + HF.escape(HF.map.name(p.stacks[k].node)) + ')' : ' (empty slot)') + '</option>';
      UI.modal({
        title: 'Swap stacks',
        body: '<p>Exchange two of your Rocket, Outpost and Freighter stacks: their figures and the stacks (cards, Glitch, FTs) trade slots; an empty slot just receives the stack. ' +
          'Fuel left on the Rocket’s strip is lost - convert it to FTs first. The Freighter Stack must hold your Freighter card and carry no more than its Load-limit; it has no Fuel Strip.</p>' +
          '<div class="form-row"><label>Swap</label><select class="sw-a">' + slots.map(k => opt(k, 'rocket')).join('') + '</select></div>' +
          '<div class="form-row"><label>with</label><select class="sw-b">' + slots.map(k => opt(k, 'freighter')).join('') + '</select></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Swap', kind: 'primary', onClick: (c, w) => {
          const a = sel(w, '.sw-a').value, b = sel(w, '.sw-b').value;
          if (a === b) return UI.toast('Pick two different slots.', 'bad');
          c(); act(g2 => A.swapStacks(g2, a, b));
        } }]
      });
    },

    dirtRefuel() {
      const info = A.dirtRefuelInfo(G());
      if (!info.ok) return UI.toast(info.reason, 'bad');
      if (info.crewOnly) return act(g2 => A.dirtRefuel(g2, 1));
      UI.askNumber('Dirt refuel', '<p>Scoop regolith as dirt-grade fuel (' + info.source + '). Mixing makes all fuel dirt grade.</p>', 1, 20, 4, 'Refuel', n => act(g2 => A.dirtRefuel(g2, n)));
    },

    heroism() {
      const g = G();
      const free = HF_RULES.heroism.filter(h => g.heroism[h.id] === null);
      UI.modal({
        title: '🎖 Heroism nomination',
        body: '<p>Nominate a player for an accomplishment. Players vote starting with the 1st Player; the majority (1st Player breaks ties) awards the chit permanently.</p>' +
          '<div class="form-row"><label>Chit</label><select class="h-c">' + free.map(h => '<option value="' + h.id + '">' + esc(h.name) + '</option>').join('') + '</select></div>' +
          '<div class="form-row"><label>Nominee</label><select class="h-p">' + g.players.map(p => '<option value="' + p.idx + '">' + esc(p.name) + '</option>').join('') + '</select></div>',
        buttons: [{ label: 'Vote fails' }, { label: 'Majority agrees', kind: 'primary', onClick: (c, w) => {
          const ch = sel(w, '.h-c').value, pi = +sel(w, '.h-p').value; c(); act(g2 => HF.events.awardHeroism(g2, ch, pi));
        } }]
      });
    },

    /* ================= Operations ================= */
    op(id) {
      const fn = D['op_' + id];
      if (fn) fn();
    },

    op_income() { act(g => O.income(g)); },
    op_fundraise() { UI.assembly.fundraise(); },

    op_auction() {
      const g = G();
      // One row of patent decks, one of the three support decks, one of the Module 1 decks when in play.
      // A deck the player may not auction for (1A4: they already own its card) shows why instead of a button.
      // Solitaire: no auctions - the top card and its bonus supports for 1 Aqua per card (Marketeer: 3+ cards one less).
      // When the Operation is not possible now the dialog only shows the decks: every button is disabled.
      const solo = g.players.length === 1, me = g.players[g.current];
      const av = UI.panels.opAvailability().auction;
      const peek = !av.ok;
      const row = decks => '<div class="card-grid deck-row">' + decks.filter(d => (g.decks[d] || []).length).map(d => {
        const grants = !!((HF.politics.view() || {}).grants); // Module 0, Research Grants (O5e)
        let why = O.bidBlock(g, g.current, d);
        if (grants && why && /^Academia/.test(why)) why = null;
        if (grants && !why && me.aquas < 1) why = 'A research grant costs 1 Aqua';
        const offer = solo && !grants ? O.researchOffer(d) : null;
        if (offer && !why && me.aquas < offer.cost) why = 'Costs ' + offer.cost + ' Aquas, you have ' + me.aquas;
        const sub = offer && offer.freeSupports != null; // Subsidized Research (4G3d): the top card and one bonus support free, a second one for 2 Aquas
        const takes = sub && offer.cards.length > 1 ? '<span class="muted small eb-avail">' + offer.cards.slice(1).map((id, i) => '<label class="chk eb-chip"><input type="checkbox" class="rs-sup" data-d="' + d + '" value="' + HF.cards.deckOf(id) + '"' + (i === 0 ? ' checked' : '') + '> ' + UI.cardThumb({ id, side: HF.cards.frontKey(id) }, { cls: 'eb-mini' }) + esc(HF.cards.front(id).name) + (i === 0 ? '' : ' (+' + offer.extraCost + ' Aquas)') + '</label>').join('') + '</span>'
          : offer && offer.cards.length > 1 ? '<span class="muted small eb-avail">+ ' + offer.cards.slice(1).map(id => '<span class="eb-chip">' + UI.cardThumb({ id, side: HF.cards.frontKey(id) }, { cls: 'eb-mini' }) + esc(HF.cards.front(id).name) + '</span>').join('') + '</span>' : '';
        const label = g.war ? 'War grant · free' : grants ? 'Research grant · 1 Aqua' : sub ? 'Subsidized research · free' : offer ? 'Research · ' + offer.cost + ' Aqua' + (offer.cost === 1 ? '' : 's') : 'Auction this';
        return '<div class="deck-col pick" data-deck="' + d + '">' + UI.cardFull(HF.cards.front(g.decks[d][0]), { footer: '<div class="card-actions">' +
          (why ? '<span class="muted small">' + esc(why) + '</span>' : takes) +
          '<button class="btn xs primary" data-deck="' + d + '"' + (why || peek ? ' disabled' : '') + '>' + label + '</button></div>' }) + '</div>';
      }).join('') + '</div>';
      const moduleDecks = HF.cards.decksIn(g).filter(d => HF.cards.isModuleDeck(d));
      const insight = peek || g.war || (HF.politics.view() || {}).grants ? 0 : ((HF.contracts.view() || {}).insight || 0);
      const insightHtml = insight ? '<div class="insight-box"><b>Insight</b> (a fulfilled contract): before the auction you may move the top card of ' + (insight === 1 ? 'one patent deck' : 'up to ' + insight + ' patent decks') + ' to the bottom.' +
        Array.from({ length: insight }, (_, k) => ' <select class="insight-deck"><option value="">no deck</option>' + HF.cards.decksIn(g).map(d => '<option value="' + d + '">' + esc(HF.cards.DECK_INFO[d].name) + '</option>').join('') + '</select>').join('') + '</div>' : '';
      UI.modal({
        title: peek ? 'Research: the decks on offer' : g.war ? 'War grant: choose a deck' : (HF.politics.view() || {}).grants ? 'Research grant: choose a deck' : solo ? 'Research: choose a deck' : 'Research auction: choose a deck', wide: true,
        body: (peek ? '<p class="warn">You cannot research now: ' + esc((av.why || 'not available').replace(/[.\s]*$/, '')) + '. You can only look at the decks.</p>' : '') + (g.war ? '<p class="hint"><b>War of Independence</b>: no auction. Take the top card of a deck for free - no bonus supports.</p>' : '') + ((HF.politics.view() || {}).grants && !g.war ? '<p class="hint"><b>Research Grants</b> are in force: no auction. Pay 1 Aqua and take the top card of a deck - no bonus supports, no academia hand limit.</p>' : '') + (solo && (HF.politics.view() || {}).subsidized ? '<p class="hint"><b>Subsidized Research</b> (solitaire Equality Law): the top card and one bonus support are free; tick a second bonus support for 2 Aquas.</p>' : '') + (solo && !(HF.politics.view() || {}).grants && !(HF.politics.view() || {}).subsidized ? '<p class="hint">Solitaire: no auctions. Take the top card of a deck together with its bonus supports, for 1 Aqua per card taken' +
            (HF.state.privilegeActive(g, me, 'marketeer') ? ' (Marketeer: 3 or more cards cost 1 Aqua less)' : '') + '.</p>' : '') +
          insightHtml + row(['thruster', 'robonaut', 'refinery']) + row(['generator', 'reactor', 'radiator']) + (moduleDecks.length ? row(moduleDecks) : ''),
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-deck]');
            const cycle = UI.$$('.insight-deck', root).map(x => x.value).filter(Boolean);
            const sups = UI.$$('.rs-sup:checked', root).filter(x => x.dataset.d === (b && b.dataset.deck)).map(x => x.value);
            if (b && sups.length > 2) return UI.toast('Subsidized Research takes at most two bonus supports.', 'bad');
            if (b) { close(); act(g2 => solo ? (UI.$$('.rs-sup', root).length ? O.research(g2, b.dataset.deck, sups) : O.research(g2, b.dataset.deck)) : cycle.length ? O.startAuction(g2, b.dataset.deck, null, cycle) : O.startAuction(g2, b.dataset.deck)); }
          });
        }
      });
    },

    auctionPending() {
      const g = G();
      const pd = g.pending;
      const order = S.order(g);
      const start = order.indexOf(pd.initiator);
      const seq = order.slice(start).concat(order.slice(0, start));
      const rows = seq.map(pi => {
        const p = g.players[pi];
        const why = O.bidBlock(g, pi, pd.deck);
        const ok = !why;
        return '<tr><td>' + UI.pname(p) + (pi === pd.initiator ? ' <span class="tag">initiator</span>' : '') +
          (S.privilegeActive(g, p, 'marketeer') ? ' <span class="tag" data-tip="Marketeer wins ties">marketeer</span>' : '') + '</td>' +
          '<td>' + p.aquas + '</td><td>' + (ok ? '<input type="number" class="bid" data-p="' + pi + '" min="0" max="' + p.aquas + '" placeholder="' + (pi === pd.initiator ? '0+' : 'pass') + '"' + (pi === pd.initiator ? ' value="0"' : '') + '>' :
          '<span class="muted" data-tip="' + esc(why) + '">cannot bid</span>') + '</td></tr>';
      }).join('');
      UI.modal({
        title: '🔨 Research auction', wide: true, dismissable: false,
        body: '<div class="auction"><div>' + UI.auction.lotHtml(g, pd, '<button class="btn xs" data-detail>' + UI.auction.seeLabel(pd.card) + '</button>') + '</div><div>' +
          '<p>Bid in Aquas, going around the table starting with the initiator; continue until nobody raises. Enter each player’s <b>final</b> bid (empty = pass).</p>' +
          '<table class="bids"><tr><th>Player</th><th>Aquas</th><th>Final bid</th></tr>' + rows + '</table>' +
          '<div class="form-row tie-row"><label>If tied (initiator chooses)</label><select class="tie">' + seq.map(pi => '<option value="' + pi + '">' + esc(g.players[pi].name) + '</option>').join('') + '</select></div>' +
          '<p class="hint">Winner pays the Pool if they are the initiator, otherwise pays the initiator.</p></div></div>',
        buttons: [{ label: 'Resolve auction', kind: 'primary', onClick: (c, w) => {
          const bids = {};
          UI.$$('.bid', w).forEach(i => { if (i.value !== '') bids[i.dataset.p] = +i.value; });
          const tie = sel(w, '.tie').value;
          c();
          act(g2 => O.resolveAuction(g2, bids, tie));
        } }],
        onMount(root) { root.querySelector('[data-detail]').addEventListener('click', () => UI.showCard(pd.card)); }
      });
    },

    op_freeMarket() {
      const g = G();
      const p = me();
      const pol = HF.politics.view() || {};
      const trade = !!pol.freeTrade; // Module 0: the Free Trade Act (O5a) - two cards for 5 Aquas in total
      const many = HF.futures.keys().includes('freeMarketAny'); // Artificial Consciousness Future: any number of cards
      const hand = p.hand.map((id, i) => '<div class="fm-item">' + UI.cardFull(HF.cards.front(id), { footer: '<div class="card-actions"><button class="btn xs primary" data-hand="' + i + '">Sell for 3</button>' +
        (trade || many ? '<label class="chk"><input type="checkbox" class="fm-two" data-ref="h:' + i + '" value="' + i + '"> ' + (many ? 'sell with the ticked' : 'with another') + '</label>' : '') + '</div>' }) + '</div>').join('');
      const black = [];
      S.ownStackKeysAt(p, HF_RULES.LEO).forEach(k => p.stacks[k].cards.forEach((c, i) => {
        const price = O.blackSalePrice(g, c);
        if (price != null) black.push({ c, k, i, price });
      }));
      UI.modal({
        title: '💱 Free market', wide: true,
        body: (black.length ? '<h3>Black-Side cards in your Bank - your stacks in LEO (stock price)</h3><div class="card-grid">' + black.map(x =>
          UI.cardFull(HF.cards.stats(x.c), { footer: '<div class="card-actions"><span class="muted small">' + S.STACK_NAME[x.k] + '</span> <button class="btn xs primary" data-k="' + x.k + '" data-leo="' + x.i + '">Sell for ' + x.price + '</button>' + (trade && pol.solitaire ? '<label class="chk"><input type="checkbox" class="fm-two" data-ref="b:' + x.k + ':' + x.i + '" value="-1"> with another</label>' : '') + '</div>' })).join('') + '</div>' : '') +
          (many ? '<p class="hint"><b>Artificial Consciousness</b>: tick any number of Hand cards and sell them together, 3 Aquas each. <button class="btn xs primary fm-sell2" disabled>Sell the ticked cards</button></p>' : '') + (trade && !many ? '<p class="hint"><b>' + (pol.solitaire ? 'Free Trade Act II' : 'Free Trade Act') + '</b> is in force: tick two ' + (pol.solitaire ? 'cards (Hand or Black-Side)' : 'Hand cards') + ' and sell them together' + (pol.solitaire ? '' : ' for <b>5 Aquas</b>') + '. <button class="btn xs primary fm-sell2" disabled>Sell the two ticked cards for 5</button></p>' : '') +
          '<h3>Hand cards (3 Aquas, card goes to the bottom of its deck)</h3><div class="card-grid">' + (hand || '<p class="muted">Hand is empty.</p>') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button');
            if (!b) return;
            if (b.classList.contains('fm-sell2')) {
              const t = [...root.querySelectorAll('.fm-two:checked')].map(x => +x.value);
              const refs = [...root.querySelectorAll('.fm-two:checked')].map(x => x.dataset.ref);
              if (!many && pol.solitaire && refs.length === 2) { close(); act(g2 => O.sellTwo(g2, refs[0], refs[1])); }
              else if (many && t.length >= 1) { close(); act(g2 => O.sellMany(g2, t)); }
              else if (!many && t.length === 2) { close(); act(g2 => O.sellHand(g2, t[0], t[1])); }
              return;
            }
            if (b.dataset.hand != null) { close(); act(g2 => O.sellHand(g2, +b.dataset.hand)); }
            if (b.dataset.leo != null) { close(); act(g2 => O.sellBlack(g2, b.dataset.k, +b.dataset.leo)); }
          });
          root.addEventListener('change', e => {
            if (!e.target.classList.contains('fm-two')) return;
            const t = root.querySelectorAll('.fm-two:checked');
            if (!many && t.length > 2) e.target.checked = false;
            const btn = root.querySelector('.fm-sell2');
            const n = root.querySelectorAll('.fm-two:checked').length;
            if (btn) btn.disabled = many ? n < 1 : n !== 2;
          });
        }
      });
    },

    /** pre: Hand indices to tick (e.g. a card dropped on LEO in the playmat). */
    op_boost(pre) {
      const p = me();
      UI.modal({
        title: '🚀 Boost to LEO', wide: true,
        body: '<p>Pay Aquas equal to the total Mass of the White-Side cards you launch. You have <b>' + p.aquas + '</b> Aquas.</p>' +
          '<div class="boost-list">' + p.hand.map((id, i) => {
            const s = HF.cards.front(id);
            // Freighter and GW/TW cards enter the map only via ET production (1A2a); the server refuses a Boost.
            const noEt = HF.cards.entersViaEt(id);
            // A tile with the card's art (hover enlarges it, as in the stacks) above its tick box, name and options.
            return '<label class="boost-row' + (noEt ? ' off' : '') + '"' + (noEt ? ' data-tip="Freighter and GW/TW cards enter the map only via ET production"' : '') + '>' +
              UI.cardThumb({ id, side: HF.cards.frontKey(id) }, { cls: 'boost-thumb' }) +
              '<span class="boost-info"><input type="checkbox" class="b-c" value="' + i + '"' + (noEt ? ' disabled' : (pre && pre.includes(i) ? ' checked' : '')) + '> ' +
              '<span class="mc-mass">' + s.mass + '</span> <b>' + esc(s.name) + '</b></span>' +
              '<span class="muted small">' + HF.cards.DECK_INFO[s.deck].name + (noEt ? ' · ET production only' : '') + '</span>' +
              (s.deck === 'bernal' ? D.bernalFigureSelect(p, i) : '') +
              (s.deck === 'radiator' ? ' <select class="b-o" data-i="' + i + '"><option value="heavy">heavy (' + s.mass + 'M, ❄' + s.therms + ')</option><option value="light">light (' + s.light.mass + 'M, ❄' + s.light.therms + ')</option></select>' : '') + '</label>';
          }).join('') + '</div>' +
          (S.homeKey(p) && (G().elevators || []).includes('geo') && p.stacks[S.homeKey(p)].node === '96' && !S.abilityKeys(p.idx).includes('geoBoost') ? '<label class="chk perm"><input type="checkbox" class="b-geo"> the owner of the <b>GEO Elevator Bernal</b> permits a boost to my Home Bernal at GEO without doubling (2B4i)</label>' : '') +
          (S.homeKey(p) ? '<label class="chk"><input type="checkbox" class="b-home"> Deliver to my <b>Home Bernal</b> instead of LEO: <b>double cost</b>, no Fuel and no Belt Roll (2B3e). Not for a Bernal card.' +
            (HF.colonists.has(p, 'M4B260') ? ' <i>Transplaneteers: contracts are not doubled.</i>' : '') + '</label>' : '') +
          (D.beoBernals(p).length ? '<label class="chk"><input type="checkbox" class="b-beo"> Offworld Replicators: deliver white-side patents to my Anchored BEO Bernal <select class="b-beo-key">' +
            D.beoBernals(p).map(k => '<option value="' + k + '">' + esc(S.STACK_NAME[k]) + ' at ' + esc(MAP.name(p.stacks[k].node)) + '</option>').join('') + '</select> for <b>2 Aquas per Mass</b></label>' : '') +
          '<p class="boost-total"></p>',
        buttons: [{ label: 'Cancel' }, { label: 'Boost', kind: 'primary', id: 'boost-go', onClick: (c, w) => {
          const items = D.boostItems(w);
          const fig = D.boostFigure(w);
          const home = !!(sel(w, '.b-home') && sel(w, '.b-home').checked);
          const geo = !!(sel(w, '.b-geo') && sel(w, '.b-geo').checked);
          const beo = !!(sel(w, '.b-beo') && sel(w, '.b-beo').checked);
          if (beo) { const key = sel(w, '.b-beo-key').value; c(); return act(g2 => O.boost(g2, items, null, false, 'beo:' + key)); }
          c(); act(g2 => (home && geo ? O.boost(g2, items, fig, true, 'permission') : home ? O.boost(g2, items, fig, true) : fig ? O.boost(g2, items, fig) : O.boost(g2, items)));
        } }],
        onMount(root) {
          let seq = 0;
          const upd = () => { // the cost is the server's figure (query ops.boostCost), asked again whenever the choice changes
            const items = D.boostItems(root);
            const home = !!(sel(root, '.b-home') && sel(root, '.b-home').checked);
            const geo = !!(sel(root, '.b-geo') && sel(root, '.b-geo').checked);
            const beo = !!(sel(root, '.b-beo') && sel(root, '.b-beo').checked);
            const use = beo ? 'beo:' + sel(root, '.b-beo-key').value : home && geo ? 'permission' : null;
            const btn = root.parentElement.querySelector('#boost-go');
            if (!items.length) { sel(root, '.boost-total').innerHTML = 'Total cost: <b>0</b> Aquas'; if (btn) btn.disabled = true; return; }
            const my = ++seq;
            if (btn) btn.disabled = true;
            O.boostCost(items, home, use).then(cost => {
              if (my !== seq) return;
              sel(root, '.boost-total').innerHTML = 'Total cost: <b>' + cost + '</b> Aquas' + (cost > p.aquas ? ' <span class="bad">(not enough)</span>' : '');
              if (btn) btn.disabled = cost > p.aquas;
            }).catch(e => { if (my === seq) sel(root, '.boost-total').innerHTML = '<span class="bad">' + esc(e.message) + '</span>'; });
          };
          root.addEventListener('change', upd);
          upd();
        }
      });
    },
    /**
     * Module 2 (2B1): which Bernal Figure a boosted Bernal card takes - a Kalpana (finned sphere) or a Stanford (torus) not yet on the map;
     * the generators, reactors and radiators boosted in the same batch join its new Stack. With both Figures out it travels as Cargo.
     */
    bernalFigureSelect(p, i) {
      const free = S.BERNALS.filter(k => !p.stacks[k]);
      if (!free.length) return ' <span class="muted small" data-tip="Both Bernal Figures are on the map (2B1b)">no free Figure: Cargo</span>';
      return ' <select class="b-fig" data-i="' + i + '" data-tip="The Bernal Figure of the new Bernal Stack in LEO">' +
        free.map(k => '<option value="' + k + '">' + (k === 'kalpana' ? 'Kalpana (sphere)' : 'Stanford (torus)') + '</option>').join('') + '</select>';
    },
    /** Offworld Replicators (Module 4): the player's Anchored Bernals away from the Home Orbits, to which white-side patents may be boosted for 2 Aquas per Mass. */
    beoBernals(p) {
      if (!HF.colonists.has(p, 'M4B257')) return [];
      return S.BERNALS.filter(k => p.stacks[k] && p.stacks[k].anchored != null && k !== S.homeKey(p));
    },
    boostFigure(root) {
      const row = UI.$$('.b-c:checked', root).map(x => root.querySelector('.b-fig[data-i="' + x.value + '"]')).find(Boolean);
      return row ? row.value : null;
    },
    boostItems(root) {
      return UI.$$('.b-c:checked', root).map(x => {
        const o = root.querySelector('.b-o[data-i="' + x.value + '"]');
        return { handIdx: +x.value, orient: o ? o.value : 'heavy' };
      });
    },

    /**
     * Where FTs / a produced card go: the player's stacks on the Space, or a new Outpost. `cid` = the produced
     * card (ET production): a Freighter card may start a new Freighter Stack at the Factory (Module 1, 1Ba / I8),
     * offered first.
     */
    targetSelect(p, node, cls, cid, et) {
      const own = S.ownStackKeysAt(p, node);
      const opts = own.map(k => '<option value="' + k + '">' + (k === 'freighter' ? 'Freighter Stack' : S.STACK_NAME[k]) + '</option>');
      if (cid && !p.stacks.freighter && HF.cards.deckOf(cid) === 'freighter') opts.unshift('<option value="freighter">new Freighter Stack here (big cube, Load-limit from the card)</option>');
      if (!p.stacks.out1 || !p.stacks.out2) opts.push('<option value="new">new Outpost here</option>');
      // Module 2 (2A7d, 2A7e): at a Dirtside Factory the FTs / the product may appear at the Bernal Stack (or, for a product, in a new Outpost there).
      for (const d of O.dirtsides()) {
        if (d.pi !== p.idx || d.site !== node || !p.stacks[d.key]) continue;
        opts.push('<option value="' + d.key + '">' + S.STACK_NAME[d.key] + ' (Dirtside: at the Bernal)</option>');
        if (et && (!p.stacks.out1 || !p.stacks.out2)) opts.push('<option value="new:' + d.key + '">new Outpost at the ' + S.STACK_NAME[d.key] + '</option>');
      }
      return '<select class="' + cls + '">' + opts.join('') + '</select>';
    },

    /** Transport (a fulfilled contract): move cargo between two of your stacks joined by a buggy road or a Dirtside and its Bernal - one destination a Turn. */
    transport() {
      const g = G(), p = me();
      const links = (HF.contracts.view() || {}).transport || [];
      if (!links.length) return UI.toast('No two of your stacks are joined by a buggy road or a Dirtside and its Bernal.', 'bad');
      UI.modal({
        title: '🚚 Transport', wide: true,
        body: '<p>Move cards and FTs between two of your stacks that are not Colocated: along a buggy road, or between a Dirtside and its Bernal. One destination a Turn.</p>' +
          '<div class="form-row"><label>From → to</label><select class="tr-link">' + links.map((l, i) => '<option value="' + i + '">' + esc(S.STACK_NAME[l.from]) + ' → ' + esc(S.STACK_NAME[l.to]) + ' at ' + esc(MAP.name(l.node)) + '</option>').join('') + '</select></div>' +
          '<div class="tr-cards"></div><div class="form-row"><label>FTs</label><input type="number" class="tr-fts" min="0" value="0"> <label>isotope FTs</label><input type="number" class="tr-iso" min="0" value="0"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Transport ▸', kind: 'primary', onClick: (c, w) => {
          const l = links[+sel(w, '.tr-link').value];
          const idxs = UI.$$('.tr-c:checked', w).map(x => +x.value);
          c(); act(g2 => HF.actions.roadTransfer(g2, l.from, l.to, idxs, +sel(w, '.tr-fts').value || 0, +sel(w, '.tr-iso').value || 0, l.node));
        } }],
        onMount(root) {
          const draw = () => {
            const l = links[+sel(root, '.tr-link').value];
            sel(root, '.tr-cards').innerHTML = p.stacks[l.from].cards.map((c, i) => '<label class="chk"><input type="checkbox" class="tr-c" value="' + i + '"> ' + esc(HF.cards.stats(c).name) + '</label>').join('');
          };
          root.addEventListener('change', e => { if (e.target.classList.contains('tr-link')) draw(); });
          draw();
        }
      });
    },

    /** The Refueling Trawler: an Air-eater refuel as a free action (once a Turn). */
    airEater() {
      const g = G(), p = me();
      const opts = O.refuelOptions(g);
      const i = opts.findIndex(o => o.kind === 'airEater');
      if (i < 0) return UI.toast('Needs a Stack on an Aerobrake Hazard.', 'bad');
      const o = opts[i];
      UI.modal({
        title: '🌪 Air-eater refuel (free action)', body: '<p>Scoop <b>' + o.fts + ' FTs</b> at ' + esc(MAP.name(o.node)) + ' (a Hazard Roll). Once a Turn.</p>' +
          '<label class="chk"><input type="checkbox" class="ae-finao"> Pay FINAO (' + A.finaoCost(g, p) + ' ' + HF.actions.finaoUnit() + ')</label>',
        buttons: [{ label: 'Cancel' }, { label: 'Refuel ▸', kind: 'primary', onClick: (c, w) => { const f = sel(w, '.ae-finao').checked; c(); act(g2 => A.airEaterFree(g2, i, o.key, f)); } }]
      });
    },

    op_refuel() {
      const p = me();
      const opts = O.refuelOptions(G());
      UI.modal({
        title: '⛽ Site refuel', wide: true,
        body: '<p>Produces FTs at a Site (a Glitch Trigger). Load them as fuel afterwards with a free action.</p>' +
          (p.isoStd ? '<p class="hint">' + UI.goldBead() + ' Your iso-standard is <b>' + esc(p.isoStd + ' (' + HF_RULES.spectralTypes[p.isoStd] + ')') + '</b>: a ' + esc(p.isoStd) + ' Factory can refuel gold isotope FTs instead of water - 1 per refuel.</p>' : '') +
          opts.map((o, i) => '<label class="opt-row"><input type="radio" name="rf" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> <b>' + esc(o.label) + '</b> at ' + esc(MAP.name(o.node)) + ' → ' +
            (o.grade === 'isotope' ? UI.goldBead() + ' <b>' + o.fts + ' isotope FT' + (o.fts === 1 ? '' : 's') + '</b>' : '<b>' + o.fts + ' FT</b>') +
            ' · into ' + D.targetSelect(p, o.node, 'rf-t').replace('<select', '<select data-i="' + i + '"') + '</label>' + D.permBox(o, 'rf', i, 'N6')).join('') +
          (G().isobank && (me().stars || []).some(x => x.card === 'M4B262') ? '<label class="chk"><input type="checkbox" class="rf-bank"> LIC Scan: move 1 of the Isotopes a factory refuel produces to your Bank</label>' : '') +
          (opts.some(o => o.kind === 'airEater') ? '<label class="chk"><input type="checkbox" class="rf-finao"> Pay FINAO for the air-eater Hazard Roll (' + A.finaoCost(G(), p) + ' ' + HF.actions.finaoUnit() + ')</label>' : ''),
        buttons: [{ label: 'Cancel' }, { label: 'Refuel', kind: 'primary', onClick: (c, w) => {
          const i = +sel(w, 'input[name=rf]:checked').value;
          const t = w.querySelector('.rf-t[data-i="' + i + '"]').value;
          const finao = !!(sel(w, '.rf-finao') && sel(w, '.rf-finao').checked);
          const bankMove = !!(sel(w, '.rf-bank') && sel(w, '.rf-bank').checked);
          const use = D.permUse(w, 'rf', i);
          if (D.permMissing(opts[i], use)) return;
          c(); act(g2 => O.refuel(g2, i, bankMove ? (t || '') + '+bank' : t, finao, use));
        } }]
      });
    },

    op_prospect(free) {
      const g = G();
      const opts = O.prospectOptions(g);
      const odds = (i, id) => {
        const s = MAP.node(id).size;
        if (s >= 6) return 'automatic';
        const mod = O.prospectTarget(i, id).mod;
        const pct = Math.round(100 * Math.max(0, Math.min(6, s - mod)) / 6) + '%';
        return pct + (mod ? ' (roll ' + (mod > 0 ? '+' : '') + mod + ')' : '');
      };
      const draw = (root, i) => {
        const o = opts[i];
        sel(root, '.pr-sites').innerHTML = o.targets.map((id, k) => '<label class="chk"><input type="' + (o.raygun ? 'checkbox' : 'radio') + '" name="prs" value="' + id + '" ' + (k === 0 ? 'checked' : '') + '> ' +
          '<b>' + esc(MAP.name(id)) + '</b> size ' + MAP.node(id).size + ' ' + MAP.node(id).spec + ' 💧' + O.prospectTarget(i, id).water + ' — success ' + odds(i, id) +
          (O.prospectTarget(i, id).luna && g.firstPlayer !== g.current ? ' <span class="perm-tag">Luna: 1st Player’s permission</span>' : '') + '</label>').join('') +
          (o.targets.some(id => O.prospectTarget(i, id).luna) && g.firstPlayer !== g.current ? '<label class="chk perm"><input type="checkbox" class="pr-luna"><span>' + UI.dot(g.players[g.firstPlayer]) +
            '<b>' + esc(g.players[g.firstPlayer].name) + ' gives permission</b> (1st Player) to prospect Luna</span></label>' +
            (S.privilegeActive(g, me(), 'felonious') ? '<p class="hint">Without permission, prospecting Luna is a Felony: your Human on the Site and no enemy Human there.</p>' : '') : '') +
          (o.reroll && o.raygun && o.targets.length > 1 ? '<div class="form-row"><label data-tip="Nanites: all rolls first, then one failed Site is re-rolled.">Nanites re-roll first</label><select class="pr-reroll">' +
            '<option value="">the failed Site with the best odds</option>' + o.targets.map(id => '<option value="' + id + '">' + esc(MAP.name(id)) + '</option>').join('') + '</select></div>' : '');
      };
      const mine = Object.keys(g.sites).filter(id => g.sites[id].claim === g.current);
      const spare = mine.filter(id => !g.sites[id].factory);
      UI.modal({
        title: '⛏ Prospect' + (free ? ' (Prospector: free action)' : ''), wide: true,
        body: '<p>Choose the ISRU card and the Site(s). Roll ≤ Size to Claim (Size 6+ automatic); a failure Busts the Site. Raygun platforms may prospect Adjacent Sites too.</p>' +
          '<div class="pr-opts">' + opts.map((o, i) => '<label class="opt-row"><input type="radio" name="pro" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> <b>' + esc(o.name) + '</b> (' + o.kind + ', ISRU ' + o.isru + ') in ' + S.STACK_NAME[o.key] + ' at ' + esc(MAP.name(o.node)) + '</label>').join('') + '</div>' +
          '<div class="sec-h">Sites</div><div class="pr-sites"></div>' +
          (mine.length >= 9 ? '<div class="form-row"><label data-tip="With no disk left, a success may take the disk from one of your unindustrialized Claims.">No Claim disk left</label><select class="pr-vacate">' +
            '<option value="">keep my Claims (a success is wasted)</option>' + spare.map(id => '<option value="' + id + '">take it from ' + esc(MAP.name(id)) + '</option>').join('') + '</select></div>' : ''),
        buttons: [{ label: 'Cancel' }, { label: 'Prospect', kind: 'primary', onClick: (c, w) => {
          const i = +sel(w, 'input[name=pro]:checked').value;
          const sites = UI.$$('input[name=prs]:checked', w).map(x => x.value);
          const luna = !!(sel(w, '.pr-luna') && sel(w, '.pr-luna').checked);
          const vacate = sel(w, '.pr-vacate') && sel(w, '.pr-vacate').value ? [sel(w, '.pr-vacate').value] : null;
          const reroll = sel(w, '.pr-reroll') && sel(w, '.pr-reroll').value ? [sel(w, '.pr-reroll').value] : null;
          c(); act(g2 => O.prospect(g2, i, sites, luna, vacate, reroll, !!free));
        } }],
        onMount(root) {
          const first = Math.max(0, opts.findIndex(x => !x.block));
          draw(root, first);
          root.addEventListener('change', e => { if (e.target.name === 'pro') draw(root, +e.target.value); });
        }
      });
    },

    /** @param freeOnly only the JELLYBOTS (Solid Flame) options, industrialized as a free action */
    op_industrialize(freeOnly) {
      const g = G();
      const opts = O.industrializeOptions(g);
      const shown = opts.map((o, i) => i).filter(i => !freeOnly || opts[i].free);
      const p = me();
      // The supports decommissioned with the robonaut and the refinery are the player's pick ("k:type" -> card index, J1c).
      let choice = {};
      const draw = (root, i) => {
        const o = opts[i];
        const s = p.stacks[o.key];
        const zone = HF.zone(MAP.zoneOf(o.node));
        const solar = zone ? zone.solar : null;
        choice = {};
        const roboOpts = o.robos.map(j => '<option value="' + j + '">' + esc(o.an.st[j].name) + '</option>').join('') +
          (o.arcology.length ? '<option value="-1">none - ARCOLOGY refinery works alone here</option>' : '');
        sel(root, '.in-pick').innerHTML = '<div class="form-row"><label>Robonaut</label><select class="in-r">' + roboOpts + '</select></div>' +
          '<div class="form-row"><label>Refinery</label><select class="in-f">' + o.refs.map(j => '<option value="' + j + '">' + esc(o.an.st[j].name) + '</option>').join('') + '</select></div><div class="in-prev"></div>';
        const prev = () => {
          const rI = +sel(root, '.in-r').value, fI = +sel(root, '.in-f').value;
          const parts = (rI >= 0 ? [rI] : []).concat([fI]).map(j => ({ j, cs: HF.cards.chainSlots(o.an, j, solar, choice) }));
          const set = new Set([].concat(...parts.map(x => x.cs.chain)));
          sel(root, '.in-prev').innerHTML = parts.map(x => D.chainPicker(o.an, x.j, x.cs.slots, solar, false)).join('') +
            '<p>These cards will be decommissioned (radiators are not needed):</p>' +
            [...set].filter(j => o.an.st[j].deck !== 'radiator').map(j => UI.cardMini(s.cards[j])).join('');
        };
        root.querySelector('.in-pick').addEventListener('change', e => {
          if (e.target.dataset.slot) { if (e.target.value === '') delete choice[e.target.dataset.slot]; else choice[e.target.dataset.slot] = +e.target.value; }
          else if (!e.target.closest('.in-prev')) choice = {}; // another robonaut or refinery: its own chain
          prev();
        });
        prev();
      };
      UI.modal({
        title: freeOnly ? '🏭 Industrialize — JELLYBOTS free action' : '🏭 Industrialize', wide: true,
        body: '<p>Decommission an Operational robonaut and refinery (with their support chains) on your Claim to build a Factory. Its type = the Site’s spectral type.</p>' +
          shown.map((i, k) => { const o = opts[i]; return '<label class="opt-row"><input type="radio" name="ino" value="' + i + '" ' + (k === 0 ? 'checked' : '') + '> ' + esc(MAP.name(o.node)) + ' (' + MAP.node(o.node).spec + ', stock price now ' + S.stockPrice(g, MAP.node(o.node).spec) + ') — ' + S.STACK_NAME[o.key] +
            (o.free ? ' — <b>free action</b> (JELLYBOTS)' : '') + '</label>'; }).join('') +
          '<div class="in-pick"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Build Factory', kind: 'primary', onClick: (c, w) => {
          const i = +sel(w, 'input[name=ino]:checked').value;
          const rI = +sel(w, '.in-r').value, fI = +sel(w, '.in-f').value;
          c(); act(g2 => O.industrialize(g2, i, rI, fI, Object.keys(choice).length ? choice : null));
        } }],
        onMount(root) {
          draw(root, shown[0]);
          root.addEventListener('change', e => { if (e.target.name === 'ino') draw(root, +e.target.value); });
        }
      });
    },

    /** MINE REVIVAL (Termite Nest) or Zombie Wanderers (Module 4, decommissioned for the same effect): a card Operation. */
    op_mineRevival() {
      const g = G();
      const opts = O.mineRevivalOptions();
      const mine = Object.keys(g.sites).filter(id => g.sites[id].claim === g.current);
      const spare = mine.filter(id => !g.sites[id].factory);
      UI.modal({
        title: '🐜 Mine Revival',
        body: '<p>MINE REVIVAL: as your Operation, remove the busted disk from a Site of Size 2+ where your Operational Termite Nest stands and place your Claim there. Promoted <b>Zombie Wanderers</b> do the same by being decommissioned.</p>' +
          opts.map((o, i) => '<label class="opt-row"><input type="radio" name="mro" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> <b>' + esc(MAP.name(o.node)) + '</b> size ' + MAP.node(o.node).size + ' ' + MAP.node(o.node).spec + ' — ' + S.STACK_NAME[o.key] +
            (o.zombie != null ? ' — <b>Zombie Wanderers are decommissioned</b>' : '') + '</label>').join('') +
          (mine.length >= 9 ? '<div class="form-row"><label data-tip="With no disk left, take the disk from one of your unindustrialized Claims.">No Claim disk left</label><select class="mr-vacate">' +
            spare.map(id => '<option value="' + id + '">take it from ' + esc(MAP.name(id)) + '</option>').join('') + '</select></div>' : ''),
        buttons: [{ label: 'Cancel' }, { label: 'Revive the mine', kind: 'primary', onClick: (c, w) => {
          const i = +sel(w, 'input[name=mro]:checked').value;
          const vacate = sel(w, '.mr-vacate') && sel(w, '.mr-vacate').value ? [sel(w, '.mr-vacate').value] : null;
          c(); act(g2 => O.mineRevival(g2, i, vacate));
        } }]
      });
    },

    /**
     * PROMOTION (Module 1, 1A5): flip a Freighter or GW thruster to its Purple-Side at a Colony of the
     * type its dome icon shows. The server lists the (card, Site) pairs; an opponent's Colony needs
     * their permission (N6), an orange tick box that starts unticked.
     */
    op_promote(free) {
      const g = G();
      const us = id => HF.cards.def(id).w ? 'w' : 'b'; // the unpromoted side: a Human Colonist's is its White-Side
      const opts = O.promoteOptions();
      const draw = (root, i) => {
        const o = opts[i];
        const b = HF.cards.sideStats(o.card, us(o.card)), pu = HF.cards.sideStats(o.card, 'p');
        sel(root, '.pr-prev').innerHTML = '<div class="card-pair">' + UI.cardFull(b, { noAlt: true }) + '<div class="pr-arrow">▸</div>' + UI.cardFull(pu, { noAlt: true }) + '</div>' +
          '<p class="hint">The Purple-Side is permanent: it cannot be sold on the Free Market nor given to another player. Decommissioned, the card returns to the Hand as a normal patent card.</p>';
      };
      UI.modal({
        title: '🟣 Promotion' + (free ? ' (Prospector: free action)' : ''), wide: true,
        body: '<p>As your Operation, flip a Freighter, GW thruster or Colonist - or an <b>Anchored Bernal</b> - to its Purple-Side. A card must be in one of your stacks on a Site with a <b>Colony</b> of the type its dome icon shows; a Bernal must be Anchored <b>Adjacent</b> to such a Colony (it then becomes a <b>Lab</b> and supports 2 Colonists). A <b>Lab</b> - a promoted Anchored Bernal - is a promotion place for every Colonist (and Freighter / GW) card in its stack or at its Space: ' +
          'a Site of that spectral type, a Push, Submarine, Astrobiology or Atmospheric Site. The Colony is yours, or an opponent’s with their permission.</p>' +
          opts.map((o, i) => {
            const owner = o.owner != null ? g.players[o.owner] : null;
            const aug = o.need === 0 ? (o.block ? '<div class="small bad">' + esc(o.block) + '</div>' : '') : o.need != null ? '<div class="small ' + (o.block ? 'bad' : 'muted') + '">🧬 Needs ' + o.need + ' different augmentation' + (o.need === 1 ? '' : 's') + ' (4C7e); ' + o.have + ' present' + (o.block ? ' - ' + esc(o.block) : '') + '</div>' : '';
            return '<label class="opt-row' + (o.block ? ' off' : '') + '"><input type="radio" name="pro" value="' + i + '" ' + (o.block ? 'disabled' : opts.findIndex(x => !x.block) === i ? 'checked' : '') + '> ' +
              '<b>' + esc(HF.cards.sideStats(o.card, us(o.card)).name) + '</b> ▸ ' + esc(HF.cards.sideStats(o.card, 'p').name) +
              ' — ' + S.STACK_NAME[o.key] + ' at ' + esc(MAP.name(o.node)) + ' — <b>' + esc(o.why) + '</b> · ' +
              (owner ? UI.dot(owner) + esc(owner.name) + '’s Colony' : 'your Colony') + aug + '</label>' + (owner ? D.permBox(o, 'pr', i, 'N6', ' to use their Colony for the promotion') : '');
          }).join('') +
          '<div class="pr-prev"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Promote', kind: 'primary', onClick: (c, w) => {
          const chosen = sel(w, 'input[name=pro]:checked');
          if (!chosen) return UI.toast('No card can be promoted yet: ' + ((opts.find(x => x.block) || {}).block || 'nothing qualifies') + '.', 'bad');
          const i = +chosen.value;
          const o = opts[i];
          const use = D.permUse(w, 'pr', i);
          if (o.owner != null && !use) return UI.toast('Tick “' + g.players[o.owner].name + ' gives permission”.', 'bad');
          c(); act(g2 => O.promote(g2, i, use, !!free));
        } }],
        onMount(root) {
          draw(root, 0);
          root.addEventListener('change', e => { if (e.target.name === 'pro') draw(root, +e.target.value); });
        }
      });
    },

    /* ================= Module 2: Anchoring, Dirtsides, the Home Bernal, Colonists ================= */

    /**
     * NANOFACTURE (Modules 1+2, 1A7): with a promoted Freighter, an Anchored Bernal that is not your Home Bernal produces its own Mobile Factory:
     * an Operational robonaut, an Operational refinery and their supports (radiators too) in your stack there are decommissioned and a small cube is placed at the Bernal.
     */
    op_nanofacture(free) {
      const p = me();
      const opts = O.nanofactureOptions().filter(o => !free || o.free);
      if (!opts.length) return UI.toast('Nanofacture needs an Operational robonaut and refinery in your stack at an Anchored Bernal that is not your Home Bernal, and a promoted Freighter.', 'bad');
      const names = (o, list) => list.map(j => '<option value="' + j + '">' + esc(HF.cards.stats(p.stacks[o.key].cards[j]).name) + '</option>').join('');
      const draw = (root, i) => {
        const o = opts[i];
        sel(root, '.nf-pick').innerHTML = '<div class="form-row"><label>Robonaut</label><select class="nf-r">' + names(o, o.robos) + '</select></div>' +
          '<div class="form-row"><label>Refinery</label><select class="nf-f">' + names(o, o.refs) + '</select></div>' +
          '<p class="hint small">The cards, their generators and reactors and every radiator of the stack are decommissioned (to your Hand); a Mobile Factory cube appears at ' + esc(MAP.name(o.node)) + '.</p>';
      };
      UI.modal({
        title: '🧬 Nanofacture' + (free ? ' (Industrialist: free action)' : ''), wide: true,
        body: '<p>' + (free ? 'An Industrialist Colonist at the Bernal does it as a free action.' : 'As your Operation (an Industrialist at the Bernal may do it as a free action instead).') + '</p>' +
          opts.map((o, i) => '<label class="opt-row"><input type="radio" name="nfo" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> ' + UI.bernal(o.bernal, S.color(p), 18) + ' ' + S.STACK_NAME[o.bernal] + ' at <b>' + esc(MAP.name(o.node)) + '</b> - your ' + S.STACK_NAME[o.key] + '</label>').join('') +
          '<div class="nf-pick"></div>' + (!free && opts.some(o => o.free) ? '<label class="chk"><input type="checkbox" class="nf-free"> use an Industrialist\'s free action (the Operation stays unused)</label>' : ''),
        buttons: [{ label: 'Cancel' }, { label: 'Nanofacture', kind: 'primary', onClick: (c, w) => {
          const o = opts[+sel(w, 'input[name=nfo]:checked').value];
          const f = !!free || !!(sel(w, '.nf-free') && sel(w, '.nf-free').checked);
          c(); act(g2 => O.nanofacture(g2, o.bernal, o.key, +sel(w, '.nf-r').value, +sel(w, '.nf-f').value, f));
        } }],
        onMount(root) {
          draw(root, 0);
          root.addEventListener('change', e => { if (e.target.name === 'nfo') draw(root, +e.target.value); });
        }
      });
    },

    /** HOMESTEADING (Module 2, 2A4): a Black-Side card from the Bank goes to the bottom of its deck, a Colony dome on one of your Factories, a Colonist back to the queue. */
    op_implant() { UI.augment.implant(); },

    op_homestead() { D.homesteadDialog('op'); },

    /** Homesteading: as the Operation ('op'), as the free action of the Aerostat / TNO Futures ('free') or after the Inspiration of the Seti Future ('seti'). */
    homesteadDialog(mode) {
      const h = O.homesteadInfo();
      if (!h.cards.length || !h.sites.length || !h.colonists.length) return UI.toast('Homesteading needs a Black-Side card in your Bank, a Factory without a Colony and a Colonist to give up.', 'bad');
      UI.modal({
        title: mode === 'seti' ? '✨ Seti: Inspiration, then Homesteading' : mode === 'free' ? '🏠 Homesteading (free action)' : '🏠 Homesteading',
        body: (mode === 'seti' ? '<p><b>Seti Future:</b> first an Inspiration - the top card of every patent deck and of the Colonist queue goes to the bottom - then the Homesteading below, both as a free action (once per Turn).</p>' : mode === 'free' ? '<p><b>Future:</b> a free action, once per Turn; it is not your Operation.</p>' : '') + '<p>' + (mode === 'op' ? 'As your Operation: ' : '') + 'return a <b>Black-Side card from your Bank</b> (LEO, or the Home Bernal) to the bottom of its deck, place a <b>Colony dome</b> on one of your Factories, and send one of your <b>Colonists</b> back to the bottom of the queue (not a Felony; a Robot only once emancipated). Exomigration then brings the next Human.</p>' +
          '<div class="form-row"><label>Card</label><select class="hs-c">' + h.cards.map((c, i) => '<option value="' + i + '">' + esc(c.name) + ' (' + S.STACK_NAME[c.key] + ')</option>').join('') + '</select></div>' +
          '<div class="form-row"><label>Factory</label><select class="hs-s">' + h.sites.map(s => '<option value="' + s.site + '">' + esc(s.name) + '</option>').join('') + '</select></div>' +
          '<div class="form-row"><label>Colonist</label><select class="hs-k">' + h.colonists.map(k => '<option value="' + k.uid + '">' + esc(k.name) + ' (' + S.STACK_NAME[k.key] + ')</option>').join('') + '</select></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Homestead', kind: 'primary', onClick: (c, w) => {
          const card = h.cards[+sel(w, '.hs-c').value], site = sel(w, '.hs-s').value, uid = +sel(w, '.hs-k').value;
          c(); act(g2 => (mode === 'seti' ? A.seti(g2, card.key, card.idx, site, uid) : mode === 'free' ? A.futureHomestead(g2, card.key, card.idx, site, uid) : O.homestead(g2, card.key, card.idx, site, uid)));
        } }]
      });
    },

    /** BUILD COLONY (G3, 2A7b): decommission your Crew, or a Human Colonist, on your Factory to place a Colony dome there. */
    buildColony() {
      const g = G();
      const p = me();
      // G3a: the settler is a Human card on your Factory without a Colony - your Crew or (Module 2) a Human Colonist.
      const okSite = node => { const site = node && g.sites[node]; return !!(site && site.factory && site.claim === p.idx && !site.colony); };
      const cands = [];
      for (const k of S.STACKS) {
        const s = p.stacks[k];
        if (!s) continue;
        const node = S.stackNode(p, k);
        if (!okSite(node)) continue;
        for (const c of s.cards) if (S.isColonist(c) && (HF.cards.stats(c).human || g.emancipated)) cands.push({ c, node });
      }
      const crew = S.crewLocation(g, p);
      const crewOk = !!(crew && okSite(crew.node));
      if (!cands.length) return UI.confirm('Build colony', 'Your Crew settles at your Factory and returns to LEO as a card (it becomes the colonists). Continue?', 'Build colony', () => act(g2 => A.buildColony(g2)));
      UI.modal({
        title: '⌂ Build colony',
        body: '<p>Decommission your Crew, or a Human Colonist of yours standing on your Factory, to place a Colony dome there (G3a). A Colonist goes to the bottom of the queue and exomigration follows (G3d, 2A6).</p>' +
          (crewOk ? '<label class="opt-row"><input type="radio" name="bc" value="" checked> Your <b>Crew</b> on ' + esc(MAP.name(crew.node)) + ' (it returns to the Bank)</label>' : '') +
          cands.map(({ c, node }, i) => '<label class="opt-row"><input type="radio" name="bc" value="' + c.uid + '"' + (!crewOk && i === 0 ? ' checked' : '') + '> ' + UI.cardThumb(c, { cls: 'eb-mini' }) +
            ' <b>' + esc(HF.cards.stats(c).name) + '</b> (' + HF.cards.stats(c).profession + ') on ' + esc(MAP.name(node)) + '</label>').join(''),
        buttons: [{ label: 'Cancel' }, { label: 'Build colony', kind: 'primary', onClick: (c, w) => {
          const v = sel(w, 'input[name=bc]:checked').value;
          c(); act(g2 => (v === '' ? A.buildColony(g2) : A.buildColony(g2, +v)));
        } }]
      });
    },


    /** The Bernal card of a Bernal Stack (for names in the dialogs). */
    bernalCard(p, key) { return p.stacks[key].cards.find(c => !c.crew && HF.cards.deckOf(c.id) === 'bernal'); },

    /**
     * ANCHOR (Module 2, 2A5): an Operational Bernal becomes a Colony: its support chains and radiators are decommissioned (to the Hand), a
     * dome goes on it. In a Home Orbit it is the Home Bernal (Bank, faction privilege, profits, boost-to-Home, the Crew moves in); next to
     * Factories those Factories become its Dirtsides (hydration shown). Anchoring is a Glitch Trigger and brings a Colonist (later part).
     */
    op_anchor(free) {
      const g = G();
      const p = me();
      const opts = O.anchorOptions();
      const V = HF.app.V || {};
      const own = (V.powersat || [])[p.idx];
      const others = g.players.filter(q => q.idx !== p.idx && (V.powersat || [])[q.idx]);
      const first = opts.findIndex(o => o.ok);
      const row = (o, i) => {
        const card = D.bernalCard(p, o.key);
        const name = card ? HF.cards.stats(card).name : S.STACK_NAME[o.key];
        let h = '<label class="opt-row' + (o.ok ? '' : ' off') + '"><input type="radio" name="anc" value="' + i + '" ' + (i === first ? 'checked' : '') + (o.ok ? '' : ' disabled') + '> ' +
          UI.bernal(o.key, S.color(p), 22) + ' <b>' + esc(name) + '</b> <span class="muted">(' + S.STACK_NAME[o.key] + ')</span> at <b>' + esc(o.place) + '</b>';
        if (!o.ok) return h + '<div class="why">✖ ' + esc(o.reason) + '</div></label>';
        if (o.epicHazard) h += '<div class="small warn">⚠ Epic Hazard (2B4): anchoring this Bernal in a Home Orbit rolls a die - on a 1 its generator is decommissioned and the anchoring fails (the Operation is spent). <label class="chk"><input type="checkbox" class="anc-finao" data-i="' + i + '"> pay FINAO (' + A.finaoCost(g, p, true) + ' ' + HF.actions.finaoUnit() + ') to skip the roll</label></div>';
        h += '<div class="small">' + (o.home ? '<b class="good">Home Orbit: it becomes your Home Bernal</b> - your Bank (Aquas and Crew move there), your faction privilege unlocks, +1 Aqua profit at the start of every Turn, boost straight to it for double cost, and the Dirtside count is 6 hydration (2B3, 2B5).'
          : '<b>Dirtsides:</b> ' + o.dirtsides.map(d => esc(d.name) + ' (hydration ' + d.water + ', ' + (d.owner == null ? 'no owner' : d.owner === p.idx ? 'yours' : esc(g.players[d.owner].name) + '’s') + ')').join(', ') +
            ' - every Factory Adjacent to it becomes a Dirtside (not Luna’s; a Factory already Dirtside stays with the first Bernal).') + '</div>' +
          '<div class="small">Decommissioned: ' + (o.decommission.length ? o.decommission.map(esc).join(', ') : 'nothing (no supports)') + ' - back to your Hand.</div></label>';
        return h;
      };
      if (first < 0 && !opts.length) return UI.toast('You have no Bernal Stack.', 'bad');
      UI.modal({
        title: '⚓ Anchor a Bernal' + (free ? ' (Industrialist: free action)' : ''), wide: true,
        body: '<p>As your Operation, anchor an <b>Operational Bernal</b> where it floats: a <b>Home Orbit</b>, or a Space <b>Adjacent to a Factory</b> (anyone’s) that is no Dirtside yet - not a Site, lander burn or Hazard, nor the Space of another Anchored Bernal, never Luna. ' +
          'Its generators, reactors and radiators are decommissioned and a Colony dome goes on the figure; it can then no longer move (until you unanchor it, a free action). Solar-Powered supports do not work in the Jupiter zone or beyond unless a Powersat pushes.</p>' +
          opts.map(row).join('') +
          (own ? '<p class="muted small">Your Powersat pushes the anchoring automatically.</p>'
            : (others.length ? '<label class="chk perm"><input type="checkbox" data-push> ' + others.map(q => UI.dot(q) + '<b>' + esc(q.name) + '</b>').join(' / ') + ' <b>gives permission</b>: a negotiated Powersat push (beamed power for Solar-Powered supports)</label>' : '')),
        buttons: [{ label: 'Cancel' }, { label: 'Anchor', kind: 'primary', onClick: (c, w) => {
          const x = sel(w, 'input[name=anc]:checked');
          if (!x) return UI.toast('No Bernal can anchor now.', 'bad');
          const o = opts[+x.value];
          const push = !!(sel(w, '[data-push]') && sel(w, '[data-push]').checked);
          const finao = !!(sel(w, '.anc-finao[data-i="' + x.value + '"]') && sel(w, '.anc-finao[data-i="' + x.value + '"]').checked);
          c(); act(g2 => (finao ? O.anchor(g2, o.key, { push }, !!free, true) : O.anchor(g2, o.key, { push }, !!free)));
        } }]
      });
    },

    /** DIRTSIDE ASCENT (Module 2, 2A7f): move any or all cards (and FTs) of one of your stacks on a Dirtside up to its Anchored Bernal. */
    op_dirtsideAscent() {
      const g = G();
      const p = me();
      const opts = O.ascentOptions();
      if (!opts.length) return UI.toast('No stack of yours stands on a Dirtside of an Anchored Bernal.', 'bad');
      const draw = (root, i) => {
        const o = opts[i], s = p.stacks[o.stack];
        sel(root, '.da-body').innerHTML = '<div class="eb-grid">' + s.cards.map((c, j) => '<label class="pickable"><input type="checkbox" class="da-c" value="' + j + '" checked>' + UI.cardThumb(c, {}) + '</label>').join('') + '</div>' +
          (s.fts ? '<div class="form-row"><label>FTs</label><input type="number" class="da-f" min="0" max="' + s.fts + '" value="' + s.fts + '"></div>' : '') +
          (s.isoFts ? '<div class="form-row"><label>Isotope FTs</label><input type="number" class="da-i" min="0" max="' + s.isoFts + '" value="' + s.isoFts + '"></div>' : '');
      };
      UI.modal({
        title: '⬆ Dirtside Ascent', wide: true,
        body: '<p>As your Operation, move cards of a stack on a <b>Dirtside</b> up to its Anchored Bernal: the Dirtside’s railguns lift them (factory-assist), so no Fuel is needed. Untick the cards that stay.</p>' +
          opts.map((o, i) => '<label class="opt-row"><input type="radio" name="dao" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> ' + S.STACK_NAME[o.stack] + ' at <b>' + esc(o.place) + '</b> ▸ ' + UI.bernal(o.bernal, S.color(p), 18) + ' ' + S.STACK_NAME[o.bernal] + '</label>').join('') +
          '<div class="da-body"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Ascend', kind: 'primary', onClick: (c, w) => {
          const o = opts[+sel(w, 'input[name=dao]:checked').value];
          const all = UI.$$('.da-c', w), picked = all.filter(x => x.checked).map(x => +x.value);
          const f = sel(w, '.da-f') ? +sel(w, '.da-f').value || 0 : 0, iso = sel(w, '.da-i') ? +sel(w, '.da-i').value || 0 : 0;
          if (!picked.length && !f && !iso) return UI.toast('Nothing selected.', 'bad');
          c(); act(g2 => O.dirtsideAscent(g2, o.stack, o.bernal, picked.length === all.length ? null : picked, f, iso));
        } }],
        onMount(root) {
          draw(root, 0);
          root.addEventListener('change', e => { if (e.target.name === 'dao') draw(root, +e.target.value); });
        }
      });
    },

    /**
     * UNANCHOR (Module 2, 2B6, free action): take the dome off (onto one of your uncolonized Dirtside Factories, else back to the Reserves);
     * the Bernal needs supports again to move or re-anchor, and may take free dirt Fuel up to the strip's maximum (G1c). A Home Bernal that
     * unanchors loses all Home benefits - the Bank (Aquas, Crew) returns to LEO.
     */
    unanchor(key) {
      const p = me();
      const st = p.stacks[key];
      if (!st || !S.isAnchored(st)) return UI.toast('That Bernal is not Anchored.', 'bad');
      const home = S.homeKey(p) === key;
      const max = Math.max(0, FS.MAX_MASS - Math.max(1, S.cargoMass(p, key)));
      // Module 2 (2Ca): the Colonists over the new limit have to go - the player's choice, the cheapest ones are preselected (unpromoted Robots first).
      const info = S.colonistInfo(G(), p);
      const bc = st.cards.find(c => !c.crew && HF.cards.deckOf(c.id) === 'bernal');
      const excess = Math.max(0, info.count - (info.limit - (bc && bc.side === 'p' ? 2 : 1)));
      const worth = c => (c.side === 'p' ? 2 : 0) + (HF.cards.stats(c).human ? 1 : 0);
      const mine = [];
      for (const k of S.STACKS) for (const c of ((p.stacks[k] || {}).cards || [])) if (S.isColonist(c)) mine.push(c);
      mine.sort((a, b) => worth(a) - worth(b));
      UI.modal({
        title: 'Unanchor the ' + S.STACK_NAME[key],
        body: '<p>Strip the Bernal down so it can move to a new anchorage. The dome comes off - onto one of its uncolonized Dirtside Factories of yours, else back to the Reserves. It needs its supports again to fire its thruster or to anchor.</p>' +
          (home ? '<p class="warn">This is your <b>Home Bernal</b>: the Bank, your faction privilege, the profit Aqua and the boost-to-Home option end; your Aquas and Crew return to LEO (2B6d).</p>' : '') +
          (excess > 0 ? '<div class="sec-h">Homeless: discard ' + excess + ' Colonist' + (excess === 1 ? '' : 's') + ' (2B6b)</div><p class="hint small">Humans go to the bottom of the queue without exomigration, Robots to your Hand.</p>' +
            mine.map((c, i) => '<label class="chk"><input type="checkbox" class="ua-d" value="' + c.uid + '" ' + (i < excess ? 'checked' : '') + '> ' + UI.cardThumb(c, { cls: 'eb-mini' }) + ' ' + esc(HF.cards.stats(c).name) + ' (' + HF.cards.stats(c).profession + (HF.cards.stats(c).robot ? ', Robot' : '') + (c.side === 'p' ? ', promoted' : '') + ')</label>').join('') : '') +
          '<div class="form-row"><label>Free dirt Fuel (tanks)</label><input type="number" class="ua-n" min="0" max="' + max + '" value="0"></div>' +
          '<p class="hint small">The unanchored Bernal may take a dirt Wet Mass chit set to any value (G1c): up to ' + max + ' tanks on the Fuel Strip with its present Dry Mass.</p>',
        buttons: [{ label: 'Cancel' }, { label: 'Unanchor', kind: 'danger', onClick: (c, w) => {
          const n = Math.max(0, Math.min(max, +sel(w, '.ua-n').value || 0));
          const dis = UI.$$('.ua-d:checked', w).map(x => +x.value);
          if (excess > 0 && dis.length !== excess) return UI.toast('Pick exactly ' + excess + ' Colonist' + (excess === 1 ? '' : 's') + ' to discard.', 'bad');
          c(); act(g2 => (excess > 0 ? A.unanchor(g2, key, n, dis) : A.unanchor(g2, key, n)));
        } }]
      });
    },

    /** BERNALS BUILDING BERNALS (Module 2, 2A7c / 2B1c): with a Home Bernal, a Bernal card of the Hand goes into a new Bernal Stack there for 10 Aquas. */
    buildBernal() {
      const p = me();
      const hand = p.hand.map((id, i) => ({ id, i })).filter(x => HF.cards.deckOf(x.id) === 'bernal');
      const free = S.BERNALS.filter(k => !p.stacks[k]);
      if (!hand.length) return UI.toast('No Bernal card in your Hand.', 'bad');
      if (!free.length) return UI.toast('Both Bernal Figures are on the map.', 'bad');
      UI.modal({
        title: '🛠 Construct a Bernal at the Home Bernal',
        body: '<p>With a Home Bernal anchored, move a Bernal card from your Hand into a <b>new Bernal Stack at the Home Bernal</b> for <b>10 Aquas</b> (a free action; you have ' + p.aquas + ').</p>' +
          hand.map((x, j) => '<label class="opt-row"><input type="radio" name="bb" value="' + x.i + '" ' + (j === 0 ? 'checked' : '') + '> <b>' + esc(HF.cards.front(x.id).name) + '</b></label>').join('') +
          '<div class="form-row"><label>Figure</label><select class="bb-f">' + free.map(k => '<option value="' + k + '">' + (k === 'kalpana' ? 'Kalpana (sphere)' : 'Stanford (torus)') + '</option>').join('') + '</select></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Construct (10 Aquas)', kind: 'primary', disabled: p.aquas < 10, onClick: (c, w) => {
          const i = +sel(w, 'input[name=bb]:checked').value, f = sel(w, '.bb-f').value;
          c(); act(g2 => A.buildBernal(g2, i, f));
        } }]
      });
    },

    /**
     * EPIC HAZARD (Module 1, 1A6) building a Space Elevator (1B9): with a Factory at one end of an elevator's two Spaces and your cube
     * (Factory, Freighter big cube or Mobile Factory) at the other, make a Hazard Roll - a 1 fails, the elevator is not built and the cube
     * is decommissioned - or pay FINAO to skip the roll.
     */
    op_epicHazard() {
      const g = G();
      const p = me();
      const opts = O.epicOptions();
      const cost = HF.actions.finaoCost(g, p, true);
      const unit = HF.actions.finaoUnit();
      const rows = [];
      opts.forEach(o => o.units.forEach(u => rows.push({ o, u })));
      const futs = HF.futures.view();
      if (futs && futs.some(f => f.ok && !f.done) && !rows.length) return UI.futures.open();
      UI.modal({
        title: '🗼 Epic Hazard: build a Space Elevator', wide: true,
        body: '<p>A Space Elevator links two Spaces marked with the elevator icon. One of them must be industrialized (a Factory, anyone\'s) and the unit performing the Epic Hazard - your Factory cube, ' +
          'your Freighter\'s big cube or a Mobile Factory - stands at the <b>other</b> end. Roll a die: on a <b>1</b> the elevator is not built and the unit is decommissioned (a Freighter). ' +
          'Or pay <b>FINAO</b> (' + cost + ' ' + unit + ') and skip the roll. A built elevator Claims its unclaimed Sites (even Busted ones); a Factory it connects counts its stock price double at the end of the game.</p>' +
          rows.map((r, i) => '<label class="opt-row"><input type="radio" name="eh" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> <b>' + esc(r.o.name) + '</b> Space Elevator (' +
            esc(MAP.name(r.o.a)) + ' ↔ ' + esc(MAP.name(r.o.b)) + ') — your ' + esc(r.u.label.toLowerCase()) + ' at <b>' + esc(MAP.name(r.u.node)) + '</b></label>').join('') +
          '<label class="chk"><input type="checkbox" class="eh-finao"> <span>Pay FINAO (' + cost + ' ' + unit + ') instead of rolling' + (HF.actions.finaoPurse(true) < cost ? ' <span class="bad">(you have ' + HF.actions.finaoPurse(true) + ')</span>' : '') + '</span></label>',
        buttons: [{ label: 'Cancel' }].concat(futs && futs.length ? [{ label: 'Futures…', onClick: c => { c(); UI.futures.open(); } }] : []).concat([{ label: 'Epic Hazard', kind: 'primary', onClick: (c, w) => {
          const r = rows[+sel(w, 'input[name=eh]:checked').value];
          const finao = sel(w, '.eh-finao').checked;
          if (finao && HF.actions.finaoPurse(true) < cost) return UI.toast('FINAO costs ' + cost + ' ' + unit + '.', 'bad');
          c(); act(g2 => O.epicHazard(g2, r.o.elevator, r.u.key, finao));
        } }])
      });
    },

    /**
     * SPACE ELEVATOR (Module 1, 1B9c): a free action. A player with a Factory at one end of a built elevator cargo-transfers cards and FTs between their
     * stacks at its two Spaces (the destination may be a new stack there), or sends a Mobile Factory across; anyone else needs a Factory owner's
     * permission (a negotiated privilege - the orange tick box).
     */
    elevatorTransfer() {
      const g = G();
      const p = me();
      const els = HF.actions.elevators();
      if (!els.length) return UI.toast('No Space Elevator is built yet.', 'bad');
      const keys = ['rocket', 'out1', 'out2', 'freighter'];
      const nm = k => (k === 'freighter' ? 'Freighter Stack' : S.STACK_NAME[k]);
      const rows = [];   // every way to cross: a stack or a Mobile Factory standing at an end
      els.forEach(el => [el.a, el.b].forEach(end => {
        const far = end === el.a ? el.b : el.a;
        keys.forEach(k => { if (p.stacks[k] && p.stacks[k].node === end) rows.push({ el, end, far, k }); });
        (p.stacks.mobile || []).forEach(m => { if (m.node === end) rows.push({ el, end, far, cube: m.id }); });
      }));
      if (!rows.length) return UI.toast('None of your stacks or Mobile Factories stands at the end of a Space Elevator.', 'bad');
      const others = (el) => el.holders.filter(h => h !== p.idx);
      UI.modal({
        title: '🗼 Space Elevator', wide: true,
        body: '<p>Cargo transfer between the two Spaces of an elevator is a free action, not a move. Cards (Humans too), FTs and Mobile Factories cross.</p>' +
          rows.map((r, i) => '<label class="opt-row"><input type="radio" name="el" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> ' +
            (r.cube ? 'Mobile Factory' : nm(r.k)) + ' at <b>' + esc(MAP.name(r.end)) + '</b> ▸ <b>' + esc(MAP.name(r.far)) + '</b> (' + esc(r.el.name) + ')</label>').join('') +
          '<div class="el-form"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Transfer', kind: 'primary', onClick: (c, w) => {
          const r = rows[+sel(w, 'input[name=el]:checked').value];
          const byv = r.el.mine || !sel(w, '.el-by') ? '' : sel(w, '.el-by').value;
          const by = byv === '' ? null : +byv;
          if (!r.el.mine && by == null) return UI.toast('You need a Factory owner\'s permission to use this elevator.', 'bad');
          if (r.cube) { c(); return act(g2 => HF.actions.elevatorCube(g2, r.el.id, r.cube, by)); }
          const cards = [...w.querySelectorAll('.el-card:checked')].map(x => +x.value);
          const fts = +(sel(w, '.el-fts').value || 0), iso = +(sel(w, '.el-iso').value || 0);
          const to = sel(w, '.el-to').value;
          c(); act(g2 => HF.actions.elevatorTransfer(g2, r.k, to, cards, fts, iso, r.el.id, by));
        } }],
        onMount(root) {
          const draw = () => {
            const r = rows[+sel(root, 'input[name=el]:checked').value];
            let h = '';
            if (!r.el.mine) {
              const hs = others(r.el);
              h += '<div class="form-row"><label>Permission from</label><select class="el-by"><option value="">— nobody yet —</option>' +
                hs.map(x => '<option value="' + x + '">' + esc(g.players[x].name) + ' (Factory owner)</option>').join('') + '</select></div>' +
                '<p class="hint">You have no Factory at either end: a Factory owner gives you permission (a negotiated privilege). Pick who does.</p>';
            }
            if (!r.cube) {
              const s = p.stacks[r.k];
              const targets = keys.filter(k => k !== r.k && ((p.stacks[k] && p.stacks[k].node === r.far) || (!p.stacks[k] && k !== 'freighter')));
              h += '<div class="form-row"><label>Into</label><select class="el-to">' + targets.map(k => '<option value="' + k + '">' + nm(k) +
                (p.stacks[k] ? ' (at ' + esc(MAP.name(r.far)) + ')' : ' (new, at ' + esc(MAP.name(r.far)) + ')') + '</option>').join('') + '</select></div>' +
                '<div class="card-grid">' + s.cards.map((c, i) => '<label class="pickable"><input type="checkbox" class="el-card" value="' + i + '">' + UI.cardFull(HF.cards.stats(c), {}) + '</label>').join('') + '</div>' +
                '<div class="form-row"><label>FTs (max ' + (s.fts || 0) + ')</label><input type="number" class="el-fts" min="0" max="' + (s.fts || 0) + '" value="0"></div>' +
                '<div class="form-row"><label>Isotope FTs (max ' + (s.isoFts || 0) + ')</label><input type="number" class="el-iso" min="0" max="' + (s.isoFts || 0) + '" value="0"></div>';
            }
            sel(root, '.el-form').innerHTML = h;
          };
          draw();
          root.addEventListener('change', e => { if (e.target.name === 'el') draw(); });
        }
      });
    },

    op_etProduction() {
      const g = G();
      const p = me();
      const opts = O.etOptions(g).filter(o => o.cards.length || (o.stackCards || []).length);
      // The candidates of a Factory: Hand cards, then cards of the player's stacks (decommissioned to the Hand first, G6). Up to 1 + Engineers of them (2C1d).
      const cands = o => o.cards.concat(o.stackCards || []);
      let picked = []; // indices into cands(o), in the order ticked: the first is the produced card, the others the Engineers' extras
      const draw = (root, k) => {
        const o = opts[k];
        const list = cands(o);
        const limit = 1 + (o.engineers || 0);
        picked = [0];
        sel(root, '.et-cards').innerHTML = '<p class="hint">Choose ' + (limit > 1 ? 'up to <b>' + limit + '</b> cards (1 + ' + o.engineers + ' Engineer' + (o.engineers === 1 ? '' : 's') + ' here, 2C1d)' : 'one card') + '.</p>' +
          '<div class="card-grid">' + list.map((x, j) => '<label class="pickable"><input type="checkbox" class="etc" value="' + j + '" ' + (j === 0 ? 'checked' : '') + '>' +
          UI.cardFull(HF.cards.sideStats(x.cid, 'b')) +
          (x.key ? '<div class="et-from warn small">Decommissioned from ' + esc(S.STACK_NAME[x.key]) + ' at ' + esc(MAP.name(S.stackNode(p, x.key))) + '</div>' : '') + '</label>').join('') + '</div>' +
          // Module 1: a GW thruster in space sets the iso-standard, the type of isotope FTs this player can make (1C-b).
          (list.some(x => HF.cards.deckOf(x.cid) === 'gw') ? '<p class="hint">' + UI.goldBead() + ' A GW thruster in space sets your <b>iso-standard</b> to its spectral type (1C-b); ' +
            'gold isotope FTs are then refuelled at Factories of that type, 1 per refuel.' + (p.isoStd ? ' Now: ' + esc(p.isoStd) + '.' : '') + '</p>' : '') +
          '<div class="form-row"><label>Place into</label><span class="et-tsel"></span></div>' +
          '<div class="form-row et-orow" hidden><label>Radiator orientation</label><select class="et-o"><option value="heavy">heavy</option><option value="light">light</option></select></div>';
      };
      UI.modal({
        title: '⚙ ET production', wide: true,
        body: '<p>Bring a card into play Black-Side up at a Factory; its spectral type must match the Factory’s. A card in one of your stacks is first decommissioned to your Hand (a free action). ' +
          'An opponent’s Factory needs their permission, or a Factory Hijack (Felony: your Human there, no enemy Human). The cards come into play in an Outpost; choosing the Rocket moves them there by cargo transfer ' +
          '(a Glitch Roll if the Rocket is glitched).</p>' +
          opts.map((o, i) => '<label class="opt-row"><input type="radio" name="eto" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> ' +
            (o.owner != null ? UI.dot(g.players[o.owner]) + '<span><b>' + esc(g.players[o.owner].name) + '’s</b> ' : '<span>Your ') + 'Factory on ' + esc(MAP.name(o.node)) + ' (type ' + o.spec + ')' +
            (o.engineers ? ' · ' + o.engineers + ' Engineer' + (o.engineers === 1 ? '' : 's') : '') + '</span>' +
            '</label>' + D.permBox(o, 'et', i, 'N6')).join('') +
          '<div class="et-cards"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Produce', kind: 'primary', onClick: (c, w) => {
          const k = +sel(w, 'input[name=eto]:checked').value;
          const o = opts[k];
          const list = cands(o);
          if (!picked.length) return UI.toast('Choose a card to produce.', 'bad');
          const t = sel(w, '.et-t').value, or = sel(w, '.et-orow').hidden ? null : sel(w, '.et-o').value; // the orientation only matters for a radiator
          const use = D.permUse(w, 'et', k);
          if (D.permMissing(o, use)) return;
          c(); act(g2 => {
            // Stack cards first go to the Hand (G6), each to its end; from the highest index down so the others keep theirs.
            const hand = new Map();
            let n = p.hand.length;
            picked.map(j => list[j]).filter(x => x.key).sort((a, b) => (a.key < b.key ? -1 : a.key > b.key ? 1 : b.idx - a.idx)).forEach(x => { A.voluntaryDecommission(g2, x.key, x.idx); hand.set(x, n++); });
            const hi = x => (x.key ? hand.get(x) : x.i);
            const extra = picked.slice(1).map(j => hi(list[j]));
            return extra.length ? O.etProduce(g2, o.node, hi(list[picked[0]]), t, or, use, extra) : O.etProduce(g2, o.node, hi(list[picked[0]]), t, or, use);
          });
        } }],
        onMount(root) {
          // The target list follows the produced card (the first ticked): a Freighter card can start a Freighter Stack (1Ba).
          const fill = () => {
            const k = +sel(root, 'input[name=eto]:checked').value;
            const list = cands(opts[k]), limit = 1 + (opts[k].engineers || 0);
            const cid = picked.length ? list[picked[0]].cid : null;
            UI.$$('.etc', root).forEach(b => { b.disabled = !b.checked && picked.length >= limit; });
            sel(root, '.et-tsel').innerHTML = D.targetSelect(p, opts[k].node, 'et-t', cid, true);
            sel(root, '.et-orow').hidden = !(cid && HF.cards.deckOf(cid) === 'radiator'); // Radiator orientation only for a radiator
          };
          draw(root, 0);
          fill();
          root.addEventListener('change', e => {
            if (e.target.name === 'eto') { draw(root, +e.target.value); fill(); }
            if (e.target.classList.contains('etc')) {
              const j = +e.target.value;
              picked = e.target.checked ? picked.concat([j]) : picked.filter(x => x !== j);
              fill();
            }
          });
        }
      });
    },

    op_delivery() {
      const opts = O.deliveryOptions(G());
      UI.modal({
        title: '📦 Delivery', wide: true,
        body: '<p>Send a Black-Side card from a stack at a Factory to your LEO stack (where it can be sold at stock price). Cost: 2 FTs per Heliocentric Zone from Earth, +1 if the Site is Size 7+.</p>' +
          opts.map((o, i) => '<label class="opt-row' + (o.affordable ? '' : ' bad') + '"><input type="radio" name="dl" value="' + i + '" ' + (o.affordable ? '' : 'disabled') + (o.affordable && !opts.slice(0, i).some(x => x.affordable) ? ' checked' : '') + '> <b>' + esc(o.name) + '</b> from ' +
            esc(MAP.name(o.node)) + ' — cost <b>' + o.cost + ' FT</b> (stack has ' + (me().stacks[o.key].fts || 0) + ')</label>').join(''),
        buttons: [{ label: 'Cancel' }, { label: 'Deliver', kind: 'primary', onClick: (c, w) => {
          const r = sel(w, 'input[name=dl]:checked');
          if (!r) return UI.toast('Nothing affordable.', 'bad');
          c(); act(g2 => O.deliver(g2, +r.value));
        } }]
      });
    },

    /* ================= Pending decisions & events ================= */
    budgetCuts() {
      const g = G();
      const p = g.players[g.pending.queue[0]];
      UI.modal({
        title: '✂ Budget cuts: ' + esc(p.name), wide: true, dismissable: false,
        body: '<p>' + UI.pname(p) + ' must discard one Hand card of their choice to the bottom of its deck.</p><div class="card-grid">' +
          p.hand.map((id, i) => UI.cardFull(HF.cards.front(id), { footer: '<div class="card-actions"><button class="btn xs danger" data-i="' + i + '">Discard this</button></div>' })).join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-i]');
            if (b) { close(); act(g2 => HF.events.resolveBudgetCut(g2, +b.dataset.i)); }
          });
        }
      });
    },

    glitchChoice() {
      const g = G();
      const p = g.players[g.pending.queue[0]];
      UI.modal({
        title: '⚠ Glitch: ' + esc(p.name) + ' chooses', dismissable: false,
        body: '<p>' + UI.pname(p) + ' has several stacks with the most cards and no Humans on their Space. Choose the one that gets the Glitch.</p>' +
          '<div class="btn-col">' + g.pending.stacks.map(k => {
            const s = p.stacks[k];
            return '<button class="btn" data-k="' + k + '">' + S.STACK_NAME[k] + ' at ' + esc(MAP.name(s.node)) + ' · ' + s.cards.length + ' card' + (s.cards.length === 1 ? '' : 's') +
              (s.fts ? ' · ' + s.fts + ' FT' : '') + (s.isoFts ? ' · ' + s.isoFts + ' isotope FT' : '') + '</button>';
          }).join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-k]');
            if (b) { close(); act(g2 => HF.events.resolveGlitch(g2, b.dataset.k)); }
          });
        }
      });
    },

    padChoice() {
      const g = G();
      const p = g.players[g.pending.queue[0]];
      UI.modal({
        title: '💥 Pad explosion: ' + esc(p.name) + ' chooses', wide: true, dismissable: false,
        body: '<p>' + UI.pname(p) + ' has several cards with the highest Mass in LEO. Choose the one that is decommissioned to the Hand.</p><div class="card-grid">' +
          g.pending.cards.map(ref => {
            const [k, i] = ref.split(':');
            const c = p.stacks[k].cards[+i];
            return UI.cardFull(HF.cards.stats(c), { footer: '<div class="card-actions"><span class="muted small">' + S.STACK_NAME[k] + '</span> <button class="btn xs danger" data-ref="' + ref + '">Lose this</button></div>' });
          }).join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-ref]');
            if (b) { close(); act(g2 => HF.events.resolvePadExplosion(g2, b.dataset.ref)); }
          });
        }
      });
    },

    /**
     * 1B7a: the promoted Freighter card was decommissioned. The big cube is discarded and so are the small cubes off a Claim,
     * except that the big cube may replace one small cube (it becomes the Freighter Stack there and the promoted card stays
     * in play); or the figure stays in the Reserves and the card returns to the Hand.
     */
    freighterDecom() {
      const g = G();
      const pd = g.pending;
      const p = g.players[pd.queue[0]];
      const what = k => k.startsWith('mfc:')
        ? 'the Factory cube on <b>' + esc(MAP.name(k.slice(4))) + '</b>' + (g.sites[k.slice(4)].colony ? ' (its Colony: it may not lift off)' : ' (it stays a Factory: the Exploitation Track is unchanged)')
        : 'the Mobile Factory at <b>' + esc(MAP.name((p.stacks.mobile || []).find(m => m.id === k).node)) + '</b>';
      const card = p.heldFreighter ? HF.cards.stats(p.heldFreighter).name : 'Freighter';
      UI.modal({
        title: '📦 Promoted Freighter lost: ' + esc(p.name) + ' decides', wide: true, dismissable: false,
        body: '<p>' + UI.pname(p) + '’s promoted <b>' + esc(card) + '</b> was decommissioned: its big cube is discarded, its Cargo became an Outpost or was decommissioned, and the small cubes not on a Claim are discarded. ' +
          'The big cube may <b>replace one small cube</b> on the map: that becomes the new Freighter Stack and the promoted card stays in the Freighter slot. Or the figure stays in the Reserves and the card returns to the Hand.</p>' +
          '<div class="btn-col">' + pd.stacks.map(k => '<button class="btn" data-k="' + k + '">Replace ' + what(k) + '</button>').join('') +
          '<button class="btn" data-k="hand">Figure to the Reserves, card to the Hand</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-k]');
            if (b) { close(); act(g2 => HF.events.resolveFreighterDecom(g2, b.dataset.k === 'hand' ? null : b.dataset.k)); }
          });
        }
      });
    },

    /** 1B8: swap the (empty) promoted Freighter Stack's big cube with one of the small cubes - a free action. */
    swapBigCube() {
      const g = G();
      const p = me();
      const targets = HF.movement.swapTargets();
      if (!targets.length) return UI.toast((((HF.app.V || {}).free || {}).swapBigCube || {}).why || 'No small cube to swap with.', 'bad');
      const where = k => k.startsWith('mfc:') ? 'Factory cube on ' + esc(MAP.name(k.slice(4))) : 'Mobile Factory at ' + esc(MAP.name((p.stacks.mobile || []).find(m => m.id === k).node));
      UI.modal({
        title: 'Swap the big cube',
        body: '<p>Your promoted Freighter Stack at <b>' + esc(MAP.name(p.stacks.freighter.node)) + '</b> carries nothing, so its big cube may trade places with one of your small cubes (a 3D-printer reconfiguration). ' +
          'The Freighter Stack (card and figure) is then where that cube was; a small cube takes its old place - a Factory there if the big cube was the Claim\'s Factory. ' +
          'It is a free action and does not use the Freighter\'s move for the Turn.</p><div class="btn-col">' +
          targets.map(k => '<button class="btn" data-k="' + k + '">Swap with the ' + where(k) + '</button>').join('') + '</div>',
        buttons: [{ label: 'Cancel' }],
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-k]');
            if (b) { close(); act(g2 => HF.actions.swapBigCube(g2, b.dataset.k)); }
          });
        }
      });
    },

    /** 1B6a: Mobile Factories as Cargo (G1): load a cube into a Colocated stack, or set one down. */
    cubeCargo() {
      const g = G();
      const p = me();
      const rows = [];
      for (const c of HF.movement.mobileCubes()) {
        if (c.colony) continue;
        for (const k of ['rocket', 'out1', 'out2', 'freighter']) {
          const st = p.stacks[k];
          if (st && st.node === c.node) rows.push('<button class="btn" data-load="' + c.key + '" data-k="' + k + '">Load the cube ' + (c.onClaim ? 'on its Claim' : 'next to it') + ' at ' + esc(MAP.name(c.node)) +
            ' into the ' + (k === 'freighter' ? 'Freighter Stack' : S.STACK_NAME[k]) + '</button>');
        }
      }
      for (const k of ['rocket', 'out1', 'out2', 'freighter']) {
        const st = p.stacks[k];
        if (st && st.cubes) rows.push('<button class="btn" data-unload="' + k + '">Set a cube down from the ' + (k === 'freighter' ? 'Freighter Stack' : S.STACK_NAME[k]) + ' (' + st.cubes + ') at ' + esc(MAP.name(st.node)) + '</button>');
      }
      if (!rows.length) return UI.toast('No Mobile Factory shares a Space with one of your stacks, and none is carried.', 'bad');
      UI.modal({
        title: 'Mobile Factories as Cargo',
        body: '<p>A Mobile Factory weighs what your promoted Freighter card does and counts in a Freighter Stack\'s Load-limit. Small cubes cannot carry Cargo themselves.</p><div class="btn-col">' + rows.join('') + '</div>',
        buttons: [{ label: 'Close' }],
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button');
            if (!b) return;
            if (b.dataset.load) { close(); act(g2 => HF.actions.loadCube(g2, b.dataset.load, b.dataset.k)); }
            if (b.dataset.unload) { close(); act(g2 => HF.actions.unloadCube(g2, b.dataset.unload)); }
          });
        }
      });
    },

    /**
     * What a human seat lost against its will (the server's losses: {seq, player, key, node, card, why, inst}), one row per player with the
     * picture of every lost card (a cube for a lost Factory cube). Only OK closes it.
     */
    losses(list, after) {
      const g = G();
      const players = new Set(list.map(l => l.player));
      const n = list.length;
      UI.modal({
        title: '💥 ' + (players.size === 1 ? esc(g.players[list[0].player].name) + ' lost ' : 'Lost: ') + n + ' card' + (n === 1 ? '' : 's'), cls: 'losses-modal', dismissable: false,
        body: D.lossList(list), buttons: [{ label: 'OK', kind: 'primary' }], onClose: after
      });
    },

    /** The lost cards grouped by player (a heading only when several): each card's picture (a cube for a Factory cube), the cause, stack and Space. */
    lossList(list) {
      const g = G();
      const groups = [];
      for (const l of list) {
        let gr = groups.find(x => x.player === l.player);
        if (!gr) groups.push(gr = { player: l.player, items: [] });
        gr.items.push(l);
      }
      const item = (p, l) => '<div class="loss-item">' + (l.inst ? UI.cardThumb(l.inst, {}) : '<span class="loss-cube">' + UI.smallCube(S.color(p), 34) + '</span>') +
        '<div class="loss-txt"><b>' + esc(l.card) + '</b><span class="muted small">' + esc(HF.cap(l.why || 'lost')) + ' · ' + esc(S.STACK_NAME[l.key] || 'Factory') +
        (l.node ? ' at ' + esc(HF.map.name(l.node)) : '') + '</span></div></div>';
      return groups.map(gr => {
        const p = g.players[gr.player];
        return (groups.length > 1 ? '<h3 class="loss-who">' + UI.pname(p) + '</h3>' : '') + '<div class="loss-list">' + gr.items.map(l => item(p, l)).join('') + '</div>';
      }).join('');
    },

    eventPopup(ev, after) {
      UI.modal({
        title: '☀ Sunspot event: ' + esc(ev.name), cls: 'event-modal',
        body: '<div class="event-box">' + UI.dieHtml(ev.roll, 'tumble') + '<div><h3>' + esc(ev.name) + '</h3><p>' + esc(ev.text) + '</p></div></div>',
        buttons: [{ label: 'OK', kind: 'primary' }], onClose: after
      });
    },

    /**
     * The start of a human seat's Turn: who plays, then what happened since their last Turn - the events, the cards they lost (losses: the
     * server's new losses), where they got a Glitch, and what each other player did (main action and effects only, UI.assist.report).
     * In a hot-seat game it also asks to pass the device.
     */
    handover(g, after, losses) {
      const p = g.players[g.current];
      const r = p.stacks.rocket;
      const rep = UI.assist.report(g, g.current);
      const line = UI.panels.logLine(g);
      const sec = (title, html) => '<div class="ho-news"><div class="ho-news-h">' + title + '</div>' + html + '</div>';
      const others = S.order(g).filter(i => i !== g.current).map(i => {
        const row = rep.others.find(x => x.pi === i);
        const lines = row ? row.lines.slice(-8) : [];
        return '<div class="ho-other"><div class="ho-who">' + UI.pname(g.players[i]) + '</div>' +
          (lines.length ? '<ul>' + lines.map(t => '<li>' + esc(t) + '</li>').join('') + '</ul>' : '<div class="muted small">no Operation</div>') + '</div>';
      }).join('');
      UI.modal({
        title: 'Year ' + g.year + ' · ' + HF.cap(S.season(g)) + ' season', cls: 'handover', dismissable: false, wide: true,
        body: '<div class="handover-box" style="--pc:' + S.color(p) + '">' + UI.gfx.logoHtml(p, 56) + '<div><div class="ho-name">' + esc(p.name) + '</div><div class="ho-fac">' + esc(p.faction) +
          ' · ' + esc(HF_RULES.privileges[p.privilege].name) + '</div></div>' +
          '<div class="ho-stats"><span><i class="aqua"></i> ' + p.aquas + '</span><span>🂠 ' + p.hand.length + '</span><span>★ ' + HF.events.score(g, g.current).total + ' VP</span>' +
          '<span class="muted">' + (r ? 'Rocket at ' + esc(HF.map.name(r.node)) : 'no Rocket') + '</span></div></div>' +
          (rep.events.length ? sec('☀ Events', rep.events.map(line).join('')) : '') +
          (losses && losses.length ? sec('💥 Lost', D.lossList(losses)) : '') +
          (rep.glitches.length ? sec('⚡ Glitches', rep.glitches.map(line).join('')) : '') +
          (g.players.length > 1 ? sec('👥 The other players', others) : '') +
          (HF.app.bots ? '' : '<p class="hint">Pass the device to ' + esc(p.name) + '.</p>'),
        buttons: [{ label: 'Start turn ▸', kind: 'primary', onClick: c => { c(); if (after) after(); } }]
      });
    },

    gameOver() {
      const g = G();
      const go = g.gameOver;
      const m2 = S.hasModule(g, 'm2'); // Module 2: the dirtside hydration and the Bernal VP columns (2D2); the Bernal Figures and domes are in the token columns
      const rows = go.ranking.map((pi, rank) => {
        const s = go.scores[pi];
        const p = g.players[pi];
        return '<tr' + (rank === 0 ? ' class="winner"' : '') + '><td>' + (rank + 1) + '</td><td>' + UI.pname(p) + '</td><td>' + s.claims + '</td><td>' + s.factories + (s.mobile ? ' <span class="muted" data-tip="Mobile Factories off a Claim, the big cube included: token VP, no stock VP (1E2)">+' + s.mobile + ' mobile</span>' : '') + '</td><td>' + s.colonies + '</td><td>' + s.rocket +
          '</td><td>' + s.stock + '</td><td>' + s.colonyBonus + '</td>' + (m2 ? '<td>' + (s.hydration || 0) + '</td><td>' + (s.bernal || 0) + '</td>' : '') + '<td>' + s.glory + '</td><td>' + s.heroism + '</td>' + (g.config.futures ? '<td>' + (s.futures || 0) + ((s.stars || []).length ? ' <span class="muted small">(' + s.stars.map(x => (x.active ? '' : '✗ ') + x.future).join(', ') + ')</span>' : '') + '</td>' : '') + (g.assembly ? '<td>' + (s.politics || 0) + (s.delegates ? ' <span class="muted small" data-tip="Delegates in the Assembly (1 token VP each, in the token columns)">(' + s.delegates + ' del.)</span>' : '') + '</td>' : '') + (g.isobank ? '<td>' + (s.exodus != null ? s.exodus + ' <span class="muted small" data-tip="Project Exodus (4E4): ranked isovaults ' + s.exodusRank + ' + medallions ' + s.exodusMedals + ' + augmentations ' + s.exodusAug + '">(' + s.exodusRank + '+' + s.exodusMedals + '+' + s.exodusAug + ')</span>' : '-') + '</td>' : '') + (g.contracts ? '<td>' + (s.contracts || 0) + (s.unfulfilled ? ' <span class="bad small" data-tip="Aquas still owed on the unfulfilled contract (twice the advance if it was never boosted)">' + s.unfulfilled + '</span>' : '') + (s.defaultChit ? ' <span class="bad small" data-tip="The default chit">' + s.defaultChit + '</span>' : '') + '</td>' : '') + '<td><b>' + s.total + '</b></td><td>' + s.aquas + '</td></tr>';
      }).join('');
      UI.modal({
        title: '🏆 Game over', wide: true,
        body: '<h3>' + esc(g.players[go.ranking[0]].name) + ' wins!</h3>' + (go.result ? '<p class="' + (/^Victory/.test(go.result) ? 'good' : 'warn') + '"><b>' + esc(go.result) + '</b></p>' : '') + (g.war ? '<p class="warn small">The game ends in a War of Independence: every Factory scores 2 VP and the politics VP do not count.</p>' : '') + (g.assembly ? '<p class="muted small">Final vote: the Active Law is <b>' + esc(HF_RULES.ideologies.find(i => i.id === g.assembly.law).law.name) + '</b> (' + esc(HF_RULES.ideologies.find(i => i.id === g.assembly.law).name) + ')' + (g.anarchy ? ', but Anarchy is on: no Law in force' : '') + '.</p>' : '') + '<table class="score"><tr><th>#</th><th>Player</th><th>Claims</th><th>Factories</th><th>Colonies</th><th>Rocket</th>' +
          '<th>Stock</th><th>Colony bonus</th>' + (m2 ? '<th data-tip="2B5: Home Bernal 6, other Anchored Bernals the Hydration of their Dirtside Sites">Dirtside 💧</th><th data-tip="Bernal abilities">Bernal VP</th>' : '') + '<th>Glory</th><th>Heroism</th>' + (g.config.futures ? '<th data-tip="Orange stars of the Futures (Endgame stars only while their requirements hold)">Futures</th>' : '') + (g.assembly ? '<th data-tip="Politics VP by the final Active Law (none in Anarchy); delegates are in the token columns">Politics</th>' : '') + (g.isobank ? '<th data-tip="Project Exodus (4E4): the isovault ranking, the command and propulsion medallions (4 VP each) and 1 VP per augmentation, for a starshot">Exodus</th>' : '') + (g.contracts ? '<th data-tip="Fulfilled contracts, minus the Aquas still owed on an unfulfilled one, minus the default chit">Contracts</th>' : '') + '<th>Total</th><th>Aquas (tiebreak)</th></tr>' + rows + '</table>',
        buttons: [{ label: 'Look at the board' }, { label: 'New game', kind: 'primary', onClick: c => { c(); HF.app.showSetup(); } }]
      });
    }
  };

  UI.dialogs = D;
})(window.HF = window.HF || {});

/* A permission and a Factory Hijack exclude each other. */
document.addEventListener('change', e => {
  const box = e.target.closest && e.target.closest('.perm-box');
  if (box && e.target.checked) box.querySelectorAll('input[type=checkbox]').forEach(x => { if (x !== e.target) x.checked = false; });
});
