/*
 * Futures (Module 1, 1D): the Turn tab section that lists the Purple-Side Future cards of the current player with their requirement lines,
 * and the Epic Hazard dialog for one. The server decides everything: view.futures = [{ key, idx, card, name, title, text, vp, vpKind, endgame,
 * casus, adAstra, done, ok, items: [{ text, ok, notYet }], units: [{ pi, key, idx, name }], block }].
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const esc = HF.escape;

  /** What a Future is worth, as text. */
  function vpText(f) {
    const k = f.vpKind;
    if (k === 'dyson') return '5 VP per Factory on Mercury (any player)';
    if (k === 'beanstalk') return '+3 VP per Factory connected to a Space Elevator (Endgame)';
    if (k === 'etlife') return '+2 VP per Astrobiological Colony (Endgame)';
    if (k === 'pansapiens') return '+2 VP per glory chit (Endgame)';
    if (k === 'starwisp') return '6 VP / 11 VP at a sunlens (Endgame)';
    return f.vp ? f.vp + ' VP' + (f.endgame ? ' (Endgame)' : '') : 'no VP';
  }

  const F = {
    /** The requirement lines of a Future. */
    lines(f) {
      return '<ul class="fut-req">' + f.items.map(i => '<li class="' + (i.ok ? 'ok' : i.notYet ? 'later' : 'no') + '">' + esc(i.text) + '</li>').join('') + '</ul>';
    },

    /** The Turn tab section; empty when the player has no Purple-Side Future card. */
    section(G) {
      const list = HF.futures.view() || [];
      if (!list.length) return '';
      return '<section class="step fut-sec"><div class="step-h">' + UI.gfx.icon('star-orange.png', '★', 'gico star-ico') + ' Futures <small>Epic Hazard for an orange star</small></div>' + list.map(f => {
        const can = f.ok && !f.done && !f.block;
        return '<div class="fut-card">' + UI.cardThumb({ id: f.card, side: 'p' }, { cls: 'boost-thumb' }) + '<div class="fut-info"><b>' + esc(f.title) + '</b> <span class="muted">· ' + esc(vpText(f)) + '</span>' +
          (f.done ? '<div class="muted">★ You completed this Future.</div>' : F.lines(f) +
            '<button class="btn xs primary' + (can ? '' : ' off') + '" data-act="future" data-key="' + f.key + '" data-idx="' + f.idx + '"' + (can ? '' : ' data-tip="' + esc(f.block || 'Not all requirements are met.') + '"') + '>Epic Hazard ▸</button>') +
          '</div></div>';
      }).join('') + '</section>';
    },

    /** A dialog with all Futures (the Epic Hazard Operation when no Space Elevator can be built). */
    open() {
      const list = HF.futures.view() || [];
      UI.modal({
        title: 'Futures: Epic Hazard', wide: true,
        body: list.length ? list.map(f => '<div class="fut-card">' + UI.cardThumb({ id: f.card, side: 'p' }, { cls: 'boost-thumb' }) + '<div class="fut-info"><b>' + esc(f.title) + '</b> <span class="muted">· ' + esc(vpText(f)) + '</span>' +
          (f.done ? '<div class="muted">★ Completed.</div>' : F.lines(f) + '<button class="btn xs primary' + (f.ok && !f.block ? '' : ' off') + '" data-key="' + f.key + '" data-idx="' + f.idx + '"' + (f.ok && !f.block ? '' : ' disabled') + '>Epic Hazard ▸</button>') + '</div></div>').join('')
          : '<p class="muted">None of your cards has a Future in play: promote a Colonist, Freighter or GW thruster first.</p>',
        onMount(root, close) {
          root.addEventListener('click', e => {
            const b = e.target.closest('button[data-key]');
            if (b && !b.disabled) { close(); F.attempt(b.dataset.key, +b.dataset.idx); }
          });
        }
      });
    },

    /** The Epic Hazard for one Future card: who risks their life, FINAO or the roll. */
    attempt(key, idx) {
      const G = HF.app.G;
      const f = (HF.futures.view() || []).find(x => x.key === key && x.idx === idx);
      if (!f) return;
      const p = G.players[G.current];
      const cost = HF.actions.finaoCost(G, p, true);
      const unit = HF.actions.finaoUnit();
      const spend = f.items.filter(i => /spent by the attempt|decommissioned by the attempt/.test(i.text)).map(i => '<li>' + esc(i.text) + '</li>').join('');
      UI.modal({
        title: UI.gfx.icon('star-orange.png', '★', 'gico star-ico') + ' ' + esc(f.title), wide: true,
        body: '<div class="fut-card">' + UI.cardThumb({ id: f.card, side: 'p' }, { cls: 'boost-thumb' }) + '<div class="fut-info"><p>' + esc(f.text || '') + '</p>' + F.lines(f) + '</div></div>' +
          '<p>Epic Hazard: a Human of yours at the card\'s Space risks their life. Roll a die: on a <b>1</b> they are decommissioned and there is no star; the Future card stays unless it is that Colonist. Or pay <b>FINAO</b> (' + cost + ' ' + unit + ') and skip the roll.</p>' +
          (spend ? '<p class="warn small">The attempt spends:</p><ul>' + spend + '</ul>' : '') +
          '<div class="fr-sec">Who takes the risk</div>' + f.units.map((u, i) => '<label class="opt-row"><input type="radio" name="fu" value="' + i + '"' + (i === 0 ? ' checked' : '') + '> ' + esc(u.name) +
            ' <span class="muted small">(' + esc(HF.state.STACK_NAME[u.key] || u.key) + ')</span></label>').join('') +
          '<label class="chk"><input type="checkbox" class="fu-finao"> <span>Pay FINAO (' + cost + ' ' + unit + ') instead of rolling' + (HF.actions.finaoPurse(true) < cost ? ' <span class="bad">(you have ' + HF.actions.finaoPurse(true) + ')</span>' : '') + '</span></label>',
        buttons: [{ label: 'Cancel' }, { label: 'Epic Hazard', kind: 'primary', onClick: (c, w) => {
          const u = f.units[+(w.querySelector('input[name=fu]:checked') || { value: 0 }).value];
          if (!u) return UI.toast('No Human of yours is at the card\'s Space.', 'bad');
          const finao = w.querySelector('.fu-finao').checked;
          c();
          HF.app.act(g => HF.ops.epicFuture(g, f.key, f.idx, u.key, u.idx, finao));
        } }]
      });
    }
  };

  UI.futures = F;
})(window.HF = window.HF || {});
