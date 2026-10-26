/*
 * Module 4 - Exodus: augmentations (4A4, 4C3-4C7). The six chits drawn on the Colonist cards that carry them, the Implant Operation (places, Colocated
 * Colonists, available chits by portfolio, side choice, juggling), the coming of age of a child (4C5), Chipjack and the Interstellar Exploration grant.
 * The server decides every rule: view.implant = { ok, block, reserve[], portfolio[], places[], parenthoodOpen };
 * a card in a stack has aug: ["shape:face"] (face f / b = the chit tile face that is up), p.child = { year, uid }.
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const esc = HF.escape;

  const SHAPES = ['goo', 'wardens', 'lifesupport', 'jars', 'batteries', 'engine'];
  const NAME = { goo: 'Domesticated goo', wardens: 'Wardens', lifesupport: 'Life-support', jars: 'Hibernation jars', batteries: 'Batteries', engine: 'Engine' };
  const KIND = { earth: 'earthborn', space: 'spaceborn', robot: 'Robot' };

  const V = () => (HF.app && HF.app.V && HF.app.V.implant) || null;
  const def = shape => ((window.HF_CARDS && HF_CARDS.augments) || []).find(a => a.id === shape) || null;
  const abilityOf = (shape, face) => { const d = def(shape); return d ? (face === 'b' ? d.b : d.f).ability : ''; };
  const iconOf = (shape, face) => { const d = def(shape); return d ? (face === 'b' ? d.b : d.f).icon : ''; };
  const front = id => (HF.cards.def(id).w ? 'w' : 'b');
  const cname = id => HF.cards.sideStats(id, front(id)).name;

  const Aug = {
    view: V,
    SHAPES, NAME,

    /** One chit tile (the face that is up) as a small image with its ability on hover. */
    chit(a, size) {
      const [shape, face] = a.split(':');
      const src = UI.gfx.src('m4-augment-' + shape + (face === 'b' ? '-b' : '') + '.png');
      const tip = '<b>' + esc(NAME[shape]) + '</b><br>' + esc(abilityOf(shape, face));
      return src ? '<img class="aug-chit" style="height:' + (size || 18) + 'px" src="' + src + '" alt="' + esc(NAME[shape]) + '" draggable="false" data-tip="' + tip + '" onerror="this.outerHTML=\'<span class=&quot;aug-chit txt&quot;>' + esc(NAME[shape]) + '</span>\'">'
        : '<span class="aug-chit txt" data-tip="' + tip + '">' + esc(NAME[shape]) + '</span>';
    },

    /** The chits on a Colonist card, drawn on its thumbnail; '' for a card without any. */
    badges(inst) {
      if (!inst || !inst.aug || !inst.aug.length) return '';
      return '<span class="aug-row">' + inst.aug.map(a => Aug.chit(a, 18)).join('') + (inst.wunder ? '<i class="aug-wk" data-tip="Wunderkind: came of age Promoted (4C5d)">★</i>' : '') + '</span>';
    },

    /** A line about a player's chits: the Reserve (chits not on a Colonist) and the child chit. '' without Module 4's augmentations. */
    line(G, p) {
      if (!S.hasModule(G, 'm4') || !S.hasModule(G, 'm1') || !S.hasModule(G, 'm2')) return '';
      const used = new Set();
      S.STACKS.forEach(k => { const s = p.stacks[k]; if (s) s.cards.forEach(c => (c.aug || []).forEach(a => used.add(a.split(':')[0]))); });
      const res = SHAPES.filter(s => !used.has(s));
      return '<span data-tip="Augmentation chits in the Reserve (those not implanted on a Colonist, 4C3a)">🧬 ' + (res.length ? res.map(s => Aug.chit(s + ':f', 14)).join('') : '<span class="muted">none</span>') + '</span>' +
        (p.child ? '<span data-tip="Child chit on the Sunspot Cycle: the child comes of age after year ' + p.child.year + ' (4C5)">' + Aug.childImg(p, 16) + ' ' + p.child.year + '</span>' : '');
    },

    childImg(p, size) {
      const src = UI.gfx.src('m4-child-' + UI.gfx.vcol(p) + '.png');
      return src ? '<img class="aug-child" style="height:' + (size || 18) + 'px" src="' + src + '" alt="child" draggable="false" onerror="this.remove()">' : '<span class="aug-child">👶</span>';
    },

    /* ------------------------------------------------------------------------------------------------ the Implant Operation */

    /** The Implant dialog (4C4): choose where, juggle chits off Colocated Colonists, then the chits, their side and their Colonist. */
    implant() {
      const App = HF.app, G = App.G, v = V();
      if (!v || !v.places.length) return UI.toast(v && v.block ? v.block : 'None of your Colonists can be implanted now.', 'bad');
      const me = G.players[G.current];
      const st = { place: 0, removes: new Set(), picks: {}, free: true, permission: false };
      const place = () => v.places[st.place];
      const heldBy = shape => { let r = null; S.STACKS.forEach(k => { const s = me.stacks[k]; if (s) s.cards.forEach(c => { if ((c.aug || []).some(a => a.split(':')[0] === shape)) r = c; }); }); return r; };
      const colOf = (pl, uid) => pl.colonists.find(c => c.uid === uid);
      const render = () => {
        const pl = place();
        const needPerm = pl.owner != null && pl.owner !== G.current && pl.why;
        let h = '<p>Place augmentation chits on <b>Colocated Colonists</b> (earthborn, spaceborn or Robot) at an Anchored Bernal. You need a BEO Colony owned since the start of your Turn and, for each chit, its cybernetics icon in your portfolio: ' +
          (v.portfolio.length ? v.portfolio.map(s => Aug.chit(s + ':f', 16)).join(' ') : '<b>none</b>') + '. One chit of each shape per Faction.</p>';
        if (v.places.length > 1) h += '<div class="fr-opts">' + v.places.map((x, i) => '<button class="chip' + (i === st.place ? ' on' : '') + '" data-place="' + i + '">' + esc(x.name) + (x.owner != null && x.owner !== G.current ? ' (' + esc(G.players[x.owner].name) + ')' : '') + '</button>').join('') + '</div>';
        if (needPerm) h += '<label class="chk perm"><input type="checkbox" class="im-perm"' + (st.permission ? ' checked' : '') + '> <span>' + esc(G.players[pl.owner].name) + ' gives permission to implant at their Bernal (a negotiated on-site Operation), or the Freedom To Roam Treaty is in force</span></label>';
        if (pl.free) h += '<label class="chk"><input type="checkbox" class="im-free"' + (st.free ? ' checked' : '') + '> <span>Use a <b>free action</b> (' + { ability: 'Life Support Test Protocol: implants are free', future: 'the Nanite Goo Future at its Site', drone: 'the Drone Queen, once a Turn', industrialist: 'a Colocated Industrialist, once a Turn' }[pl.free] + ') instead of the Operation</span></label>';
        h += '<div class="im-cols">' + pl.colonists.map(c => '<div class="im-col"><div class="th-thumb">' + UI.cardThumb({ id: c.card, side: c.side, aug: c.aug }, { cls: 'col-thumb' }) + '</div><div><b>' + esc(cname(c.card)) + '</b> <span class="muted small">' + KIND[c.kind] + '</span><br>' +
          (c.aug.length ? c.aug.map(a => '<button class="chip aug-rm' + (st.removes.has(c.uid + ':' + a.split(':')[0]) ? ' on' : '') + '" data-rm="' + c.uid + ':' + a.split(':')[0] + '" data-tip="Juggling (4C4e): take this chit off first so it can be implanted again">' + Aug.chit(a, 14) + (st.removes.has(c.uid + ':' + a.split(':')[0]) ? ' removing' : ' remove') + '</button>').join(' ') : '<span class="muted small">no chits</span>') + '</div></div>').join('') + '</div>';
        h += '<table class="im-table"><tbody>' + SHAPES.map(shape => {
          const owner = heldBy(shape);
          const inPlace = owner && pl.colonists.some(c => c.uid === owner.uid);
          const removed = inPlace && st.removes.has(owner.uid + ':' + shape);
          const avail = !owner || removed;
          const hasIcon = v.portfolio.includes(shape);
          const pick = st.picks[shape];
          const why = !hasIcon ? 'no ' + NAME[shape] + ' cybernetics icon in your portfolio' : !avail ? (inPlace ? 'on ' + cname(owner.id) + ' - remove it first' : 'on ' + cname(owner.id) + ' elsewhere') : '';
          const face = f => '<button class="chip im-face' + (pick && pick.face === f ? ' on' : '') + (why ? ' off' : '') + '" data-shape="' + shape + '" data-face="' + f + '"' + (why ? ' disabled' : '') + '>' + Aug.chit(shape + ':' + f, 22) + ' <span class="small">' + esc(iconOf(shape, f)) + '</span></button>';
          const sel = pick ? '<select class="im-to" data-shape="' + shape + '">' + pl.colonists.filter(c => !(pick.face === 'b' && shape === 'lifesupport') || c.canHeart || (owner && owner.uid === c.uid && removed)).map(c => '<option value="' + c.uid + '"' + (pick.uid === c.uid ? ' selected' : '') + '>' + esc(cname(c.card)) + '</option>').join('') + '</select>' : '';
          return '<tr class="' + (why ? 'off' : '') + '"><td><b>' + esc(NAME[shape]) + '</b>' + (why ? '<div class="muted small">' + esc(why) + '</div>' : '') + '</td><td>' + face('f') + '</td><td>' + face('b') + '</td><td>' + sel + '</td></tr>';
        }).join('') + '</tbody></table>';
        return h;
      };
      UI.modal({
        title: '🧬 Implant', wide: true,
        body: '<div class="im-body"></div>',
        buttons: [{ label: 'Cancel' }, { label: 'Implant', kind: 'primary', onClick: (c, w) => {
          const places = Object.keys(st.picks).filter(k => st.picks[k]).map(k => st.picks[k].uid + ':' + k + ':' + st.picks[k].face);
          if (!places.length) return UI.toast('Choose at least one chit to implant.', 'bad');
          const pl = place();
          const needPerm = pl.owner != null && pl.owner !== G.current && pl.why;
          if (needPerm && !st.permission) return UI.toast('Tick the owner\'s permission.', 'bad');
          c();
          App.act(g => HF.ops.implant(g, pl.node, pl.owner != null && pl.owner !== G.current ? pl.owner : null, !!st.permission, pl.free && st.free ? 'free' : null, [...st.removes], places));
        } }],
        onMount(root) {
          const el = root.querySelector('.im-body');
          const draw = () => { el.innerHTML = render(); };
          draw();
          el.addEventListener('click', e => {
            const pb = e.target.closest('[data-place]');
            if (pb) { st.place = +pb.dataset.place; st.removes.clear(); st.picks = {}; return draw(); }
            const rm = e.target.closest('[data-rm]');
            if (rm) { const k = rm.dataset.rm; if (st.removes.has(k)) st.removes.delete(k); else st.removes.add(k); const shape = k.split(':')[1]; if (!st.removes.has(k)) delete st.picks[shape]; return draw(); }
            const fb = e.target.closest('.im-face');
            if (fb && !fb.disabled) {
              const shape = fb.dataset.shape, face = fb.dataset.face;
              if (st.picks[shape] && st.picks[shape].face === face) delete st.picks[shape];
              else {
                const pl = place();
                const ok = pl.colonists.filter(c => !(shape === 'lifesupport' && face === 'b') || c.canHeart);
                if (!ok.length) return UI.toast('No Colocated Colonist can take the parenthood chit: it needs an earthborn Human (4C5a) and no child chit out.', 'bad');
                st.picks[shape] = { face, uid: (st.picks[shape] && ok.some(c => c.uid === st.picks[shape].uid) ? st.picks[shape].uid : ok[0].uid) };
              }
              draw();
            }
          });
          el.addEventListener('change', e => {
            if (e.target.classList.contains('im-to')) { st.picks[e.target.dataset.shape].uid = +e.target.value; }
            if (e.target.classList.contains('im-free')) st.free = e.target.checked;
            if (e.target.classList.contains('im-perm')) st.permission = e.target.checked;
          });
        }
      });
    },

    /** Free-action entries for the Turn tab: the Implant Operation as a free action where a free source exists. */
    freeAvailable() {
      const v = V();
      return !!(v && v.ok && v.places.some(x => x.free));
    },

    /* ------------------------------------------------------------------------------------------------ coming of age (4C5c) */

    /** The child is ten: look at the whole queue and choose the successor of the retired parent. */
    age() {
      const App = HF.app, G = App.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi];
      const space = pd.stacks[0] === 'space';
      const queue = (space ? G.spaceborn : G.colonists).filter(id => !(HF.cards.def(id).b && !HF.cards.def(id).w));
      let parent = null;
      S.STACKS.forEach(k => { const s = p.stacks[k]; if (s) s.cards.forEach(c => { if (c.uid === pd.amount) parent = c; }); });
      UI.modal({
        title: '👶 Coming of age: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + '\'s child chit has been passed by the Sunspot Cube: the child is ten years old. ' + (parent ? '<b>' + esc(cname(parent.id)) + '</b> is decommissioned into the ' + (space ? 'spaceborn' : 'earthborn') + ' queue and replaced in the same place by the Colonist you choose from the whole queue below (it is then shuffled). ' +
          'The child inherits all the augmentations (the heart on its non-parenthood side) and comes into play <b>Promoted</b> (a wunderkind) if the parent was Promoted or stood at its promotion Colony or a Lab. No delegate is placed.' : '') + '</p>' +
          (parent ? '<div class="col-row">' + UI.cardThumb({ id: parent.id, side: parent.side, aug: parent.aug }, { cls: 'col-thumb big' }) + '<b>▸</b><span class="muted">?</span></div>' : '') +
          '<div class="col-row">' + queue.map(id => '<button class="btn pick-card" data-id="' + id + '">' + UI.cardThumb({ id, side: 'w' }, { cls: 'col-thumb' }) + '<br>' + esc(cname(id)) + '</button>').join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => { const b = e.target.closest('button[data-id]'); if (b) { close(); App.act(g => HF.colonists.resolveAge(g, b.dataset.id)); } });
        }
      });
    },

    /** Chipjack: the owner of the target augmented Colonist discards 8 Aquas or the Colonist moves to LEO. */
    chipjack() {
      const App = HF.app, G = App.G, pd = G.pending;
      const pi = pd.queue[0], p = G.players[pi];
      let target = null;
      S.STACKS.forEach(k => { const s = p.stacks[k]; if (s) s.cards.forEach(c => { if (c.uid === pd.max) target = c; }); });
      UI.modal({
        title: '☠ Chipjack: ' + esc(p.name), dismissable: false,
        body: '<p>Chipjack targets ' + UI.pname(p) + '\'s augmented Colonist ' + (target ? '<b>' + esc(cname(target.id)) + '</b>' : '') + ': discard <b>' + pd.amount + ' Aquas</b> (you have ' + p.aquas + ') or it moves to LEO.</p>' +
          (target ? '<div class="col-row">' + UI.cardThumb({ id: target.id, side: target.side, aug: target.aug }, { cls: 'col-thumb big' }) + '</div>' : '') +
          '<div class="btn-col"><button class="btn primary" data-pay="1"' + (p.aquas < pd.amount ? ' disabled' : '') + '>Discard ' + pd.amount + ' Aquas</button><button class="btn danger" data-pay="">The Colonist moves to LEO</button></div>',
        onMount(root, close) {
          root.addEventListener('click', e => { const b = e.target.closest('button[data-pay]'); if (b && !b.disabled) { close(); App.act(g => HF.contracts.resolveChipjack(g, !!b.dataset.pay)); } });
        }
      });
    },

    /** Interstellar Exploration: an immediate research grant - the top card of a patent deck of your choice, at no cost. */
    grant() {
      const App = HF.app, G = App.G, pd = G.pending;
      const p = G.players[pd.queue[0]];
      UI.modal({
        title: '🔭 Research grant: ' + esc(p.name), dismissable: false, wide: true,
        body: '<p>' + UI.pname(p) + ' takes the top card of a patent deck at no cost (Interstellar Exploration).</p><div class="card-grid deck-row">' +
          HF.cards.decksIn(G).filter(d => (G.decks[d] || []).length).map(d => '<div class="deck-col pick" data-deck="' + d + '">' + UI.cardFull(HF.cards.front(G.decks[d][0]), { footer: '<div class="card-actions"><button class="btn xs primary" data-deck="' + d + '">Take</button></div>' }) + '</div>').join('') + '</div>',
        onMount(root, close) {
          root.addEventListener('click', e => { const b = e.target.closest('button[data-deck]'); if (b) { close(); App.act(g => HF.futures.resolveGrant(g, b.dataset.deck)); } });
        }
      });
    }
  };

  UI.augment = Aug;
  UI.augBadges = Aug.badges;
})(window.HF);
