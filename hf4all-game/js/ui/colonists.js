/*
 * Module 4 - Exodus: the two Colonist queues (4A5g, 4C1, 4C2). Exomigration may draw from the earthborn queue or - with a BEO Colony owned since the Turn
 * began - from the spaceborn queue (the Spacer Union); several Robots drawn at once leave a pick; Deep Freeze discards the top card first.
 * The server decides every rule: view.spaceborn = { earthborn, spaceborn, emancipated, dissolved, union[], beo[], options[] };
 * G.pending of type colonistQueue / colonistRobots / colonistFreeze (cards and queues are in pending.stacks / pending.cards).
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const esc = HF.escape;

  const V = () => (HF.app && HF.app.V && HF.app.V.spaceborn) || null;
  /** The sides a Colonist card shows in play: White for a Human, Black for a Robot (the Purple-Side is its promotion). */
  const front = id => (HF.cards.def(id).w ? 'w' : 'b');
  const name = id => HF.cards.sideStats(id, front(id)).name;
  const thumb = (id, cls) => UI.cardThumb({ id, side: front(id) }, { cls: cls || 'col-thumb' });

  /** The earthborn Colonists of a player that joining the Union discards: Human Colonists of Module 2 (not spaceborn, not Robots). */
  function earthbornOf(p) {
    const out = [];
    S.STACKS.forEach(k => { const s = p.stacks[k]; if (s) s.cards.forEach(c => { if (S.isColonist(c)) { const st = HF.cards.stats(c); if (!st.spaceborn && !st.robot) out.push(c); } }); });
    return out;
  }

  const Col = {
    view: V,

    /** Small badges for a player: Spacer Union member, BEO Colony. '' without Module 4's queues. */
    pill(G, p) {
      const v = V();
      if (!v) return '';
      let h = '';
      if (v.union[p.idx]) h += '<span class="union-pill" data-tip="Spacer Union: ' + esc(p.name) + ' holds a spaceborn or a Robot, so they exomigrate from the spaceborn queue only, and cannot hold earthborn Colonists (4C2c, 4C2d).">🚀 Spacer Union</span>';
      else if (v.beo[p.idx]) h += '<span class="union-pill off" data-tip="A BEO Colony owned since the Turn began: ' + esc(p.name) + ' may exomigrate from the spaceborn queue (4C2a).">🪐 BEO Colony</span>';
      return h;
    },

    /** A line about the two queues, for the deck panel. */
    queueLine(G) {
      const v = V();
      if (!v) return '';
      return '<p class="hint colonist-queue" data-tip="Earthborn: the Module 2 Humans. Spaceborn: the Module 4 spaceborns plus every Robot. Rank &amp; File: when the queue a player must draw from is empty or holds only Robots, the Robots are emancipated and the Spacer Union is dissolved (4C2e).">' +
        'Earthborn queue: <b>' + v.earthborn + '</b> · Spaceborn queue: <b>' + v.spaceborn + '</b>' + (v.dissolved ? ' · <i>Spacer Union dissolved</i>' : '') + '</p>';
    },

    /** The queue choice of an exomigration (4C2b): earthborn, or spaceborn - which joins the Spacer Union and discards the earthborn Colonists. */
    queue() {
      const App = HF.app, G = App.G, v = V(), pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi];
      const earth = earthbornOf(p);
      UI.modal({
        title: '🚀 Exomigration: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' owns a Colony beyond Earth orbit and may draw the next Colonist from either queue.</p>' +
          '<div class="btn-col"><button class="btn primary" data-q="earth">Earthborn queue <span class="muted small">(' + v.earthborn + ' cards)</span></button>' +
          '<button class="btn" data-q="space">Spaceborn queue <span class="muted small">(' + v.spaceborn + ' cards, Robots included) - join the Spacer Union</span></button></div>' +
          '<p class="small muted">Joining the Spacer Union means all your <b>earthborn</b> Colonists are discarded (not a Felony; they go to the bottom of their queue) and from then on you draw spaceborn only. ' +
          'If several Robots come out you keep one and the others are shuffled back.</p>' +
          (earth.length ? '<div class="col-row"><span class="small">Earthborn Colonists you would discard:</span> ' + earth.map(c => thumb(c.id)).join('') + '</div>' : '<p class="small muted">You hold no earthborn Colonist now.</p>'),
        onMount(root, close) {
          root.addEventListener('click', e => { const b = e.target.closest('button[data-q]'); if (b) { close(); App.act(g => HF.colonists.resolveQueue(g, b.dataset.q)); } });
        }
      });
    },

    /** Several Robots drawn in one exomigration (4A6i): keep one; the others return to the spaceborn queue, which is shuffled. */
    robots() {
      const App = HF.app, G = App.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi];
      UI.modal({
        title: '⚙ Robots drawn: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' drew <b>' + pd.cards.length + ' Robots</b> in one exomigration: keep one in the Hand, the others return to the spaceborn queue, which is shuffled.</p>' +
          '<div class="col-row">' + pd.cards.map(id => '<button class="btn pick-card" data-id="' + id + '" data-tip="' + esc(name(id)) + '">' + thumb(id, 'col-thumb big') + '<br>' + esc(name(id)) + '</button>').join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => { const b = e.target.closest('button[data-id]'); if (b) { close(); App.act(g => HF.colonists.resolveRobots(g, b.dataset.id)); } });
        }
      });
    },

    /** Deep Freeze (a fulfilled contract): look at the top card of the queue about to be drawn from and discard it - or not. */
    freeze() {
      const App = HF.app, G = App.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi], id = pd.cards[0];
      UI.modal({
        title: '❄ Deep Freeze: ' + esc(p.name), dismissable: false,
        body: '<p>Before exomigrating from the <b>' + (pd.stacks[0] === 'space' ? 'spaceborn' : 'earthborn') + ' queue</b>, ' + UI.pname(p) + ' may discard its top card to the bottom of the queue:</p>' +
          '<div class="col-row">' + thumb(id, 'col-thumb big') + '<b>' + esc(name(id)) + '</b></div>' +
          '<div class="btn-col"><button class="btn danger" data-d="1">Discard it</button><button class="btn primary" data-d="">Keep it on top</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => { const b = e.target.closest('button[data-d]'); if (b) { close(); App.act(g => HF.colonists.resolveFreeze(g, !!b.dataset.d)); } });
        }
      });
    },

    /**
     * Shipbrain (a promoted Colonist): cargo transfer between the Home Bernal and LEO. Cards, FTs and isotope FTs of one stack go to the other, as a free action.
     */
    homeLeoTransfer() {
      const App = HF.app, G = App.G, p = G.players[G.current];
      const home = S.homeKey(p);
      if (!home) return UI.toast('You have no anchored Home Bernal.', 'bad');
      const pairs = [{ from: 'leo', to: home }, { from: home, to: 'leo' }];
      UI.modal({
        title: '🧠 Shipbrain: Home Bernal ⇄ LEO', wide: true,
        body: '<p>Shipbrain lets you cargo-transfer between your Home Bernal and LEO as a free action.</p>' +
          pairs.map((r, i) => '<label class="opt-row"><input type="radio" name="hl" value="' + i + '" ' + (i === 0 ? 'checked' : '') + '> ' + esc(S.STACK_NAME[r.from] || r.from) + ' ▸ ' + esc(S.STACK_NAME[r.to] || r.to) + '</label>').join('') +
          '<div class="hl-form"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Transfer', kind: 'primary', onClick: (c, w) => {
          const r = pairs[+w.querySelector('input[name=hl]:checked').value];
          const cards = [...w.querySelectorAll('.hl-card:checked')].map(x => +x.value);
          const fts = +(w.querySelector('.hl-fts').value || 0), iso = +(w.querySelector('.hl-iso').value || 0);
          c(); App.act(g => HF.actions.elevatorTransfer(g, r.from, r.to, cards, fts, iso, 'home', null));
        } }],
        onMount(root) {
          const draw = () => {
            const r = pairs[+root.querySelector('input[name=hl]:checked').value];
            const s = p.stacks[r.from];
            root.querySelector('.hl-form').innerHTML = '<div class="card-grid">' + s.cards.map((c, i) => '<label class="pickable"><input type="checkbox" class="hl-card" value="' + i + '">' + UI.cardFull(HF.cards.stats(c), {}) + '</label>').join('') + '</div>' +
              '<div class="form-row"><label>FTs (max ' + (s.fts || 0) + ')</label><input type="number" class="hl-fts" min="0" max="' + (s.fts || 0) + '" value="0"></div>' +
              '<div class="form-row"><label>Isotope FTs (max ' + (s.isoFts || 0) + ')</label><input type="number" class="hl-iso" min="0" max="' + (s.isoFts || 0) + '" value="0"></div>';
          };
          draw();
          root.addEventListener('change', e => { if (e.target.name === 'hl') draw(); });
        }
      });
    }
  };

  UI.colonists = Col;
})(window.HF);
