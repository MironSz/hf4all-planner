/*
 * HTTP client of the game server (hf4all-game/server). The server holds the
 * game state and runs every rule; see server/.../ApiHandler.java for the API.
 */
(function (HF) {
  'use strict';

  const Api = {
    base: 'api',

    async req(method, path, body) {
      let r;
      try {
        r = await fetch(Api.base + path, {
          method,
          headers: body !== undefined ? { 'Content-Type': 'application/json' } : {},
          body: body !== undefined ? JSON.stringify(body) : undefined,
          cache: 'no-store'
        });
      } catch (e) {
        const err = new Error('The game server is not reachable (' + e.message + ').');
        err.status = 0;
        throw err;
      }
      let data = null;
      try { data = await r.json(); } catch (e) { /* empty or not JSON */ }
      if (!r.ok) {
        const err = new Error(HF.noRefs((data && data.error) || ('Server error ' + r.status)));
        err.status = r.status;
        throw err;
      }
      // The player reads no rulebook codes: strip them from every text the server sends (the game state itself is kept as it is, except the log).
      if (data && typeof data === 'object' && !/\/export$/.test(path) && HF.noRefs) {
        if (Array.isArray(data) || /\/(query|scenarios)$/.test(path)) HF.noRefs.deep(data);
        else {
          HF.noRefs.deep(data, ['state']);
          if (data.state) {
            (data.state.log || []).forEach(e => { e.text = HF.noRefs(e.text); });
            if (data.state.lastEvent) HF.noRefs.deep(data.state.lastEvent);
          }
        }
      }
      return data;
    },

    health() { return Api.req('GET', '/health'); },
    games() { return Api.req('GET', '/games'); },
    create(cfg) { return Api.req('POST', '/games', cfg); },
    /** The demo position, or a demo scenario (the reply then carries `scenario`: {id, group, title, text}). */
    demo(scenario) { return Api.req('POST', '/games/demo', scenario ? { scenario } : {}); },
    scenarios() { return Api.req('GET', '/scenarios'); },
    /** A game of two bots, played on the server at once (the reply carries `bots`: { running, acts, ... }). */
    botGame(cfg) { return Api.req('POST', '/games/bots', cfg || {}); },
    /** What the bots of a bot game do, with the game's version: { running, stopping, acts, error?, version, year, gameOver }. */
    bots(id) { return Api.req('GET', '/games/' + id + '/bots'); },
    botsStart(id) { return Api.req('POST', '/games/' + id + '/bots/start', {}); },
    botsStop(id) { return Api.req('POST', '/games/' + id + '/bots/stop', {}); },
    /** The tab watching a bot game closes: a beacon (it outlives the page) stops the bots as unwatched. */
    botsLeave(id) { navigator.sendBeacon(Api.base + '/games/' + id + '/bots/leave'); },
    importState(state) { return Api.req('POST', '/games/import', { state }); },
    get(id) { return Api.req('GET', '/games/' + id); },
    /** batch: [{ cmd, args }] applied as one step. */
    commands(id, version, batch) { return Api.req('POST', '/games/' + id + '/commands', { version, batch }); },
    undo(id, version) { return Api.req('POST', '/games/' + id + '/undo', { version }); },
    /** Back to the position before trace record `to` (the server replays the game's trace; the trace keeps both branches). */
    undoTo(id, version, to) { return Api.req('POST', '/games/' + id + '/undo', { version, to }); },
    /** The positions the game can go back to: every command of the trace's live line - { to, version, seat, who, fn, year, turnNo, pending, turnStart }. */
    rewinds(id) { return Api.req('GET', '/games/' + id + '/rewinds'); },
    query(id, cmd, args) { return Api.req('POST', '/games/' + id + '/query', { cmd, args: args || [] }).then(r => r.result); },
    exportUrl(id) { return Api.base + '/games/' + id + '/export'; },
    /** The game's move trace (JSON lines: the newGame config, then every command of every seat - the bot's too). */
    traceUrl(id) { return Api.base + '/games/' + id + '/trace'; },
    remove(id) { return Api.req('DELETE', '/games/' + id); }
  };

  HF.api = Api;
})(window.HF = window.HF || {});
