/*
 * Live research auction (I2): the device goes around the table. Each eligible
 * player in turn raises, matches, holds or passes; the auction ends when every
 * player still in has acted since the last raise or match. Ties follow I2e
 * (initiator, Marketeer, otherwise the initiator chooses). The old "enter the
 * final bids" form stays available for groups that bid out loud.
 */
(function (HF) {
  'use strict';

  const UI = HF.ui;
  const S = HF.state;
  const O = HF.ops;
  const esc = HF.escape;

  const Auc = {
    /** Decks whose top card the winner also takes (I2g): one per support the card needs. */
    bonusDecks(cardId) {
      const req = HF.cards.front(cardId).req || {};
      const out = [];
      if (req.gen && req.gen.length) out.push('generator');
      if (req.reactor && req.reactor.length) out.push('reactor');
      if (req.therms) out.push('radiator');
      return out;
    },

    /** Label of the button that shows the card's other side(s): a module card has no White/Black pair. */
    seeLabel(cardId) { return HF.cards.def(cardId).module ? 'See both sides' : 'See Black-Side'; },

    /**
     * Everything the auction is for: the patent and, below it, the bonus supports
     * the winner also takes (I2g) - the top cards of those decks, which are open (I2f).
     */
    lotHtml(g, pd, buttons) {
      const bonus = Auc.bonusDecks(pd.card);
      let h = '<div class="auc-lot">' + UI.cardFull(HF.cards.front(pd.card)) + (buttons || '');
      if (bonus.length) {
        h += '<div class="auc-bonus-h">+ Bonus supports: the winner also takes</div><div class="auc-bonus-cards">' + bonus.map(d => {
          const top = (g.decks[d] || [])[0];
          const name = HF.cards.DECK_INFO[d].name;
          if (!top) return '<div class="auc-bonus-none muted small">' + esc(name) + ' deck empty: no bonus</div>';
          const s = HF.cards.front(top);
          return '<div class="auc-bonus-item" data-tip="' + esc(UI.artTip(s) + '<b>' + esc(s.name) + '</b> - top of the ' + name + ' deck') + '">' +
            UI.cardFull(s) + '<div class="muted small">top ' + esc(name.toLowerCase().replace(/s$/, '')) + '</div></div>';
        }).join('') + '</div>';
      }
      return h + '</div>';
    },

    open() {
      const App = HF.app;
      const g = App.G;
      const pd = g.pending;
      const order = S.order(g);
      const start = order.indexOf(pd.initiator);
      const ring = order.slice(start).concat(order.slice(0, start));
      const seq = ring.filter(pi => O.canBid(g, pi, pd.deck));
      let st = { bids: {}, passed: {}, acted: {}, turn: 0, high: -1, log: [], tie: null };
      const undo = [];
      const P = pi => g.players[pi];
      const active = () => seq.filter(pi => !st.passed[pi]);
      const done = () => st.high >= 0 && active().every(pi => st.acted[pi]);
      const leaders = () => Object.keys(st.bids).map(Number).filter(pi => st.bids[pi] === st.high);
      const marketeer = pi => S.privilegeActive(g, P(pi), 'marketeer');

      /** Winner under I2e, or null when the initiator must choose between the tied players. */
      const winner = () => {
        const tied = leaders();
        if (tied.length === 1) return tied[0];
        const mk = tied.filter(marketeer);
        if (tied.includes(pd.initiator) && !mk.some(k => k !== pd.initiator)) return pd.initiator;
        if (mk.length === 1) return mk[0];
        return st.tie != null && tied.includes(st.tie) ? st.tie : null;
      };

      const advance = () => {
        for (let k = 1; k <= seq.length; k++) {
          const i = (st.turn + k) % seq.length;
          if (!st.passed[seq[i]]) { st.turn = i; return; }
        }
      };

      const doAct = (pi, kind, n) => {
        undo.push(JSON.stringify(st));
        const name = P(pi).name;
        if (kind === 'raise') {
          st.bids[pi] = n; st.high = n; st.acted = { [pi]: true };
          st.log.push({ pi, t: (Object.keys(st.bids).length === 1 ? 'opens at ' : 'raises to ') + n });
        } else if (kind === 'match') {
          st.bids[pi] = st.high; st.acted = { [pi]: true };
          st.log.push({ pi, t: 'matches ' + st.high });
        } else if (kind === 'hold') {
          st.acted[pi] = true;
          st.log.push({ pi, t: 'holds at ' + st.bids[pi] });
        } else {
          st.passed[pi] = true; st.acted[pi] = true;
          st.log.push({ pi, t: st.bids[pi] === st.high ? 'stands at ' + st.bids[pi] + ' (done bidding)' : 'passes' });
        }
        if (!done()) advance();
        draw();
      };

      let root;
      const draw = () => {
        const body = root.querySelector('.modal-body');
        const cur = seq[st.turn];
        const fin = done();
        const w = fin ? winner() : null;
        let h = '<div class="auction live-auc"><div class="la-card">' + Auc.lotHtml(g, pd, '<button class="btn xs" data-a="black">' + Auc.seeLabel(pd.card) + '</button>') +
          '</div><div class="la-main">';
        h += '<div class="la-high">' + (st.high < 0 ? '<span class="muted">No bids yet - ' + esc(P(pd.initiator).name) + ' (initiator) opens, 0 or more.</span>' :
          'High bid <b class="la-amt">' + st.high + '</b> <i class="aqua"></i> · ' + leaders().map(pi => UI.pname(P(pi))).join(' · ')) + '</div>';
        h += '<div class="la-rows">' + ring.map(pi => {
          const p = P(pi);
          const can = seq.includes(pi);
          const isCur = can && !fin && pi === cur;
          const bid = st.bids[pi];
          let status = '';
          if (!can) status = '<span class="muted small" data-tip="' + esc(O.bidBlock(g, pi, pd.deck) || 'cannot bid') + '">cannot bid</span>';
          else if (st.passed[pi]) status = '<span class="muted small">' + (bid === st.high ? 'stands' : 'passed') + '</span>';
          else if (fin) status = '';
          else if (isCur) status = '<span class="la-turn">to act</span>';
          else if (st.acted[pi]) status = '<span class="muted small">✓</span>';
          let row = '<div class="la-row' + (isCur ? ' cur' : '') + (can ? '' : ' off') + '" style="--pc:' + S.color(p) + '">' +
            '<div class="la-who">' + UI.pname(p) + (pi === pd.initiator ? ' <span class="tag">initiator</span>' : '') + (marketeer(pi) ? ' <span class="tag" data-tip="Marketeer: wins every tie">marketeer</span>' : '') + '</div>' +
            '<div class="la-aq"><i class="aqua"></i> ' + p.aquas + '</div>' +
            '<div class="la-bid">' + (bid != null ? '<b' + (bid === st.high ? ' class="lead"' : '') + '>' + bid + '</b>' : '<span class="muted">-</span>') + '</div>' +
            '<div class="la-st">' + status + '</div></div>';
          if (isCur) {
            const opening = st.high < 0;
            const min = opening ? 0 : st.high + 1;
            const canRaise = min <= p.aquas;
            row += '<div class="la-ctl" style="--pc:' + S.color(p) + '">' +
              (canRaise ? '<div class="la-step"><button class="btn xs" data-a="dec">−</button><input type="number" class="la-n" min="' + min + '" max="' + p.aquas + '" value="' + min + '">' +
                '<button class="btn xs" data-a="inc">+</button></div><button class="btn sm primary" data-a="raise" data-p="' + pi + '">' + (opening ? 'Open' : 'Raise') + '</button>' : '<span class="muted small">cannot ' + (opening ? 'open' : 'raise') + ' (' + p.aquas + ' Aquas)</span>') +
              (!opening && bid !== st.high && st.high <= p.aquas ? '<button class="btn sm" data-a="match" data-p="' + pi + '">Match ' + st.high + '</button>' : '') +
              (!opening && bid === st.high ? '<button class="btn sm" data-a="hold" data-p="' + pi + '">Hold</button>' : '') +
              (opening ? '' : '<button class="btn sm ghost" data-a="pass" data-p="' + pi + '">Pass</button>') + '</div>';
          }
          return row;
        }).join('') + '</div>';
        if (fin) {
          const tied = leaders();
          if (w == null) {
            h += '<div class="la-end"><b>Tie at ' + st.high + '.</b> ' + esc(P(pd.initiator).name) + ' (initiator) chooses the winner:<div class="btn-row">' +
              tied.map(pi => '<button class="btn sm" data-a="tie" data-p="' + pi + '">' + UI.dot(P(pi)) + ' ' + esc(P(pi).name) + '</button>').join('') + '</div></div>';
          } else {
            h += '<div class="la-end"><b>' + esc(P(w).name) + '</b> wins for <b>' + st.high + '</b> <i class="aqua"></i>' +
              (tied.length > 1 ? ' <span class="muted small">(tie: ' + (w === pd.initiator ? 'initiator' : marketeer(w) ? 'Marketeer' : 'initiator’s choice') + ')</span>' : '') +
              ' - paid to ' + (w === pd.initiator ? 'the Pool' : esc(P(pd.initiator).name)) + '.</div>';
          }
        }
        h += '<div class="la-log">' + st.log.slice(-8).map(e => '<div>' + UI.dot(P(e.pi)) + ' ' + esc(P(e.pi).name) + ' ' + e.t + '</div>').join('') + '</div>';
        h += '</div></div>';
        body.innerHTML = h;
        const foot = root.querySelector('.modal-foot');
        foot.querySelector('[data-a="undo"]').disabled = !undo.length;
        const award = foot.querySelector('[data-a="award"]');
        award.disabled = !(fin && w != null);
        award.innerHTML = fin && w != null ? 'Award to ' + esc(P(w).name) + ' ▸' : 'Award card';
        const n = body.querySelector('.la-n');
        if (n) n.focus();
      };

      const awardNow = (close) => {
        const w = winner();
        const bids = {};
        for (const k in st.bids) bids[k] = st.bids[k];
        close();
        App.act(g2 => O.resolveAuction(g2, bids, w));
      };

      UI.modal({
        title: '🔨 Research auction · ' + esc(HF.cards.front(pd.card).name), wide: true, dismissable: false, cls: 'live',
        body: '',
        buttons: [
          { label: 'Enter final bids instead…', kind: 'ghost', onClick: c => { c(); UI.dialogs.auctionPending(); } },
          { label: '↶ Undo bid', onClick: () => { if (undo.length) { st = JSON.parse(undo.pop()); draw(); } } },
          { label: 'Award card', kind: 'primary', onClick: c => { if (done() && winner() != null) awardNow(c); } }
        ],
        onMount(r) {
          root = r;
          const foot = r.querySelector('.modal-foot');
          foot.children[1].dataset.a = 'undo';
          foot.children[2].dataset.a = 'award';
          r.addEventListener('click', e => {
            const b = e.target.closest('.modal-body [data-a]');
            if (!b) return;
            const a = b.dataset.a;
            const pi = b.dataset.p != null ? +b.dataset.p : null;
            const inp = r.querySelector('.la-n');
            if (a === 'black') return UI.showCard(pd.card);
            if (a === 'inc' || a === 'dec') {
              const v = Math.max(+inp.min, Math.min(+inp.max, +inp.value + (a === 'inc' ? 1 : -1)));
              inp.value = v;
              return;
            }
            if (a === 'raise') {
              const v = Math.floor(+inp.value);
              if (!(v >= +inp.min && v <= +inp.max)) return UI.toast('Bid between ' + inp.min + ' and ' + inp.max + ' Aquas.', 'bad');
              return doAct(pi, 'raise', v);
            }
            if (a === 'match' || a === 'hold' || a === 'pass') return doAct(pi, a);
            if (a === 'tie') { st.tie = pi; draw(); }
          });
          r.addEventListener('keydown', e => {
            if (e.key === 'Enter' && e.target.classList.contains('la-n')) { e.preventDefault(); r.querySelector('[data-a="raise"]').click(); }
          });
          draw();
        }
      });
    }
  };

  /**
   * The same auction in a game against the server's bot: the bids are sent seat by seat (ops.bid / ops.pass / ops.chooseWinner,
   * contracts.* for a contract auction) and the table is the server's view of the auction (view.pending.auction). The dialog
   * opens whenever a human seat must act, sends one command and closes; the bot answers on the server, and the dialog opens
   * again with the new bids when it is the human's turn once more.
   */
  Auc.openSeat = function () {
    const App = HF.app;
    const g = App.G;
    const pd = g.pending;
    const pv = App.V.pending;
    const a = pv && pv.auction;
    if (!a) return;
    const con = pd.type === 'contractAuction';
    const pre = con ? 'contracts' : 'ops';
    const unit = con ? 'years' : 'Aquas';
    const me = pv.seat;
    const P = pi => g.players[pi];
    const choices = pv.choices || [];
    const canPass = choices.some(c => c.cmd === pre + '.pass');
    const bidOk = a.tied == null && a.maxBid >= a.minBid;
    const opening = !con && a.best < 0;
    let name = pd.card;
    try { name = HF.cards.front(pd.card).name; } catch (e) { /* a contract card */ }
    const send = (close, cmd, args) => { close(); App.send([{ cmd, args }]); };

    let h = '<div class="auction live-auc">' + (con ? '' : '<div class="la-card">' + Auc.lotHtml(g, pd, '<button class="btn xs" data-a="black">' + Auc.seeLabel(pd.card) + '</button>') + '</div>') + '<div class="la-main">';
    h += '<div class="la-high">' + (a.best < 0 ? '<span class="muted">No bids yet - ' + esc(P(a.initiator).name) + ' (initiator) opens, 0 or more.</span>' :
      '<b>' + (con ? 'Lowest bid' : 'High bid') + ': ' + a.best + ' ' + unit + '</b>') + '</div>';
    h += '<div class="la-rows">' + a.order.map(pi => {
      const p = P(pi);
      const passed = (a.passed || []).includes(pi);
      const bid = a.bids && a.bids[pi] != null ? a.bids[pi] : null;
      let status = '';
      if (passed) status = '<span class="muted">' + (bid != null && bid === a.best ? 'stands at ' + bid : 'passed') + '</span>';
      else if (a.tied == null && a.turn === pi) status = '<span class="la-turn">to act</span>';
      return '<div class="la-row' + (a.turn === pi ? ' cur' : '') + (passed ? ' off' : '') + '" style="--pc:' + S.color(p) + '">' +
        '<div class="la-who">' + UI.pname(p) + (App.isBot(pi) ? ' 🤖' : '') + (pi === a.initiator ? ' <span class="tag">initiator</span>' : '') + '</div>' +
        '<div class="la-bid">' + (bid != null ? '<b' + (bid === a.best ? ' class="lead"' : '') + '>' + bid + '</b>' : '<span class="muted">-</span>') + '</div><div></div><div class="la-status">' + status + '</div></div>';
    }).join('') + '</div>';
    if (a.tied) {
      h += '<div class="la-end"><b>Tie at ' + a.best + '.</b> ' + esc(P(a.initiator).name) + ' (initiator) chooses the winner:<div class="btn-row">' +
        a.tied.map(pi => '<button class="btn sm" data-a="win" data-p="' + pi + '">' + esc(P(pi).name) + '</button>').join('') + '</div></div>';
    } else if (a.turn === me) {
      const start = con ? a.maxBid : Math.max(a.minBid, Math.min(a.maxBid, a.best + 1));
      h += '<div class="la-act"><div class="la-you">' + UI.pname(P(me)) + ', your bid (' + a.minBid + ' .. ' + a.maxBid + ' ' + unit + ')' + (con ? ' - the lowest bid wins' : '') + ':</div>' +
        (bidOk ? '<div class="la-ctl"><button class="btn sm" data-a="dec">−</button><input class="la-n" type="number" min="' + a.minBid + '" max="' + a.maxBid + '" value="' + start + '"><button class="btn sm" data-a="inc">+</button>' +
          '<button class="btn sm primary" data-a="bid">' + (opening ? 'Open' : con ? 'Bid' : 'Raise') + '</button>' +
          (!opening && a.best >= a.minBid && a.best <= a.maxBid ? '<button class="btn sm" data-a="match">' + (a.bids && a.bids[me] === a.best ? 'Hold at ' : 'Match ') + a.best + '</button>' : '') + '</div>'
          : '<div class="muted small">You cannot ' + (con ? 'lower' : 'raise') + ' the bid.</div>') +
        (canPass ? '<button class="btn sm ghost" data-a="pass">Pass</button>' : '') + '</div>';
    } else {
      h += '<div class="muted">Waiting for ' + esc(P(a.turn).name) + '…</div>';
    }
    h += '</div></div>';

    UI.modal({
      title: '🔨 ' + (con ? 'Contract auction' : 'Research auction') + ' · ' + esc(name), wide: !con, dismissable: false, cls: 'live',
      body: h,
      buttons: [],
      onMount(r, close) {
        r.addEventListener('click', e => {
          const b = e.target.closest('.modal-body [data-a]');
          if (!b) return;
          const act = b.dataset.a;
          const inp = r.querySelector('.la-n');
          if (act === 'black') return UI.showCard(pd.card);
          if (act === 'inc' || act === 'dec') { inp.value = Math.max(+inp.min, Math.min(+inp.max, +inp.value + (act === 'inc' ? 1 : -1))); return; }
          if (act === 'bid') {
            const v = Math.floor(+inp.value);
            if (!(v >= +inp.min && v <= +inp.max)) return UI.toast('Bid between ' + inp.min + ' and ' + inp.max + ' ' + unit + '.', 'bad');
            return send(close, pre + '.bid', [v]);
          }
          if (act === 'match') return send(close, pre + '.bid', [a.best]);
          if (act === 'pass') return send(close, pre + '.pass', []);
          if (act === 'win') return send(close, pre + '.chooseWinner', [+b.dataset.p]);
        });
        r.addEventListener('keydown', e => {
          if (e.key === 'Enter' && e.target.classList.contains('la-n')) { e.preventDefault(); const b = r.querySelector('[data-a="bid"]'); if (b) b.click(); }
        });
        const n = r.querySelector('.la-n');
        if (n) n.focus();
      }
    });
  };

  UI.auction = Auc;
})(window.HF = window.HF || {});
