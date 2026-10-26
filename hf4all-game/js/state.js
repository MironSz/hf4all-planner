/*
 * Shared lookups of the game state the server sends (G) and of the view it computes with it (HF.app.V): stack keys and names, where a stack is,
 * what a card weighs. No rule is decided here: privileges, locks, Colonist limits, Masses, Loads, prices and turn order are read from the server's view.
 *
 * The whole game is one plain JSON object `G` (the server's state):
 *   G.players[i].stacks = { leo, rocket, out1, out2, freighter, kalpana, stanford, starship }
 *     kalpana / stanford : { node, cards, fts, fuel, glitch }  Module 2 Bernal Stacks (2B): null in a core game; hold a Bernal card, have a Fuel Strip (dirt)
 *     leo    : { cards, glitch }                      (FTs in LEO are the player's Aquas)
 *     rocket : { node, cards, fts, fuel, glitch }     (fuel = Fuel Strip, see fuelstrip.js)
 *     out1/2 : { node, cards, fts, glitch }
 *     freighter : { node, cards, fts, isoFts, glitch }  Module 1 Freighter Stack (1B): null in a core game
 *     starship  : the Module 4 desperation starship's Stack, on its commander's mat (not a normal stack: it moves only through movement.startStarship)
 *   G.sites[nodeId] = { claim: playerIdx|null, factory, colony, busted, visited: [playerIdx] }
 */
(function (HF) {
  'use strict';

  const STACKS = ['leo', 'rocket', 'out1', 'out2', 'freighter', 'kalpana', 'stanford'];
  const STACK_NAME = { leo: 'LEO', rocket: 'Rocket', out1: 'Outpost 1', out2: 'Outpost 2', freighter: 'Freighter', kalpana: 'Kalpana Bernal', stanford: 'Stanford Bernal', starship: 'Starship' };
  /** Module 2 (2B): the two Bernal Figures; a Bernal Stack has a Fuel Strip like the Rocket (dirt Fuel only). */
  const BERNALS = ['kalpana', 'stanford'];

  const V = () => (HF.app && HF.app.V) || {};

  const S = {
    STACKS, STACK_NAME, BERNALS,

    /** Is key a Bernal Stack (Module 2)? */
    isBernal: key => BERNALS.includes(key),
    /** Has the stack key a Fuel Strip: the Rocket or a Bernal Stack. */
    isFueled: key => key === 'rocket' || BERNALS.includes(key),

    player(G, i) { return G.players[i == null ? G.current : i]; },
    color(p) { return HF_RULES.playerColors[p.color]; },
    /** Where the FTs of stack `key` are: the Aquas (the "leo" stack) live in the Bank - the Home Bernal's Space while one is anchored, not in LEO (2B3a). */
    ftNode(p, key) { return key === 'leo' ? S.bankNode(p) : S.stackNode(p, key); },

    /** Module 2 (2B4): the keys of the Bernal abilities that work for player pi now (from the server's view). */
    abilityKeys(pi) { return (V().abilityKeys || [])[pi] || []; },

    /** The server's view of player pi's rules status (view.players[pi]): privileges in force, privilege lock, academia exemption, Colonists, Home Bernal, Bank Space. */
    pv(pi) { return (V().players || [])[pi] || {}; },

    /** May the player hold 4+ Hand cards in auctions (Skunkworks, unless an opponent's Pharmaceutics Lab imposes the limit, 2B4g)? As the server decides. */
    academiaExempt(G, p) { return !!S.pv(p.idx).academiaExempt; },

    /** Is the faction privilege (or Felonious, Powersat, Skunkworks) `key` in force for the player now? As the server decides (Anarchy, War, locks, Bernal-granted). */
    privilegeActive(G, p, key) { return (S.pv(p.idx).privileges || []).includes(key); },

    /** Module 2 (2B3b): why the player's faction privilege is locked, or null - as the server decides. */
    privilegeLock(G, p) { return S.pv(p.idx).privilegeLock || null; },

    /** Module 2 (2C): is this stack card a Colonist (Human or Robot)? */
    isColonist: c => !!(c && !c.crew && HF.cards.isColonistDeck(HF.cards.deckOf(c.id))),

    /** Module 2 (2Ca): the Colonists in play and how many the player's Anchored Bernals allow, as the server counts them. */
    colonistInfo(G, p) { const v = S.pv(p.idx); return { count: v.colonists || 0, limit: v.colonistLimit || 0 }; },

    /** Module 2 (2A5): is this Bernal Stack Anchored (a dome stands on its figure)? */
    isAnchored: st => !!(st && st.anchored != null),

    /** Module 2 (2B3): the key of the player's Home Bernal (an Anchored Bernal in a Home Orbit), or null - from the server's view. */
    homeKey(p) { return S.pv(p.idx).homeBernal || null; },

    /** The Space of the player's Bank: the Home Bernal's, else LEO (2B3a) - from the server's view. */
    bankNode(p) { return S.pv(p.idx).bankNode || HF.map.LEO; },

    stackNode(p, key) {
      if (key === 'leo') return HF.map.LEO;
      return p.stacks[key] ? p.stacks[key].node : null;
    },

    stackFts(p, key) {
      if (key === 'leo') return p.aquas;
      return p.stacks[key] ? p.stacks[key].fts || 0 : 0;
    },

    /** Isotope FTs (gold beads, Module 1) in a stack; the LEO stack's are the Isotopes at the Bank (Module 4, after isotope monetization). */
    stackIsoFts(p, key) {
      return p.stacks[key] ? p.stacks[key].isoFts || 0 : 0;
    },

    /** Cargo Mass of a stack (cards, FTs, carried cubes; a Freighter Stack at least 1), as the server computes it (view.stacks). */
    cargoMass(p, key) { const sv = ((V().stacks || [])[p.idx] || {})[key]; return sv ? sv.mass : 0; },

    /** A stack's Mass as the server computes it (a Freighter Stack has a minimum Mass of 1). */
    stackMass(p, key) { return S.cargoMass(p, key); },

    /** Is expansion module `id` ("m1" = Terawatt) in play in this game? */
    hasModule(G, id) { return !!(G.config && G.config.modules && G.config.modules.includes(id)); },

    /** Does the player have a Freighter card in one of their stacks at `node` (that could become the Freighter Stack, 1B2)? */
    freighterCardAt(p, node) {
      return STACKS.some(k => k !== 'freighter' && p.stacks[k] && S.stackNode(p, k) === node &&
        p.stacks[k].cards.some(c => !c.crew && HF.cards.deckOf(c.id) === 'freighter'));
    },

    /** The Freighter Stack's Load against its limit (1B3a): { limit, used, factoryOnly } from the server's view, or null when the stack is not a Freighter Stack. */
    freighterLoad(p, key) { const sv = ((V().stacks || [])[p.idx] || {})[key || 'freighter']; return (sv && sv.load) || null; },

    /** All stacks (of every player) at a node. */
    stacksAt(G, nodeId) {
      const out = [];
      G.players.forEach((p, pi) => {
        for (const k of STACKS) {
          if (!p.stacks[k] || S.stackNode(p, k) !== nodeId) continue;
          out.push({ p: pi, key: k, stack: p.stacks[k] });
        }
      });
      return out;
    },

    ownStackKeysAt(p, nodeId) { return STACKS.filter(k => p.stacks[k] && S.stackNode(p, k) === nodeId); },

    /** The player controlling a Crew card. A Crew moved into an opponent's stack stays under its owner's control (N3d). */
    crewOwner(G, card, fallback) {
      const i = G.players.findIndex(p => p.crew === card.crew);
      return i >= 0 ? i : fallback;
    },

    /** Where p's Crew is: { pi: owner of the stack holding it, key, idx, node }. */
    crewLocation(G, p) {
      for (const q of G.players) {
        for (const k of STACKS) {
          const s = q.stacks[k];
          if (!s) continue;
          const i = s.cards.findIndex(c => c.crew && c.crew === p.crew);
          if (i >= 0) return { pi: q.idx, key: k, idx: i, node: S.stackNode(q, k) };
        }
      }
      return null;
    },

    /** Factories built of a spectral type (a count of the state's Sites). */
    factoryCount(G, spec) {
      let n = 0;
      for (const id in G.sites) if (G.sites[id].factory && HF.map.node(id).spec === spec) n++;
      return n;
    },

    /** The stock price of a spectral type (8 / 5 / 4 by Factories built), from the server's view. */
    stockPrice(G, spec) { return (V().stockPrices || {})[spec]; },

    /** Claims, Factories and Colonies of a player (a count of the state's Sites). */
    counts(G, pi) {
      let claims = 0, factories = 0, colonies = 0;
      for (const id in G.sites) {
        const s = G.sites[id];
        if (s.claim !== pi) continue;
        claims++;
        if (s.factory) factories++;
        if (s.colony) colonies++;
      }
      return { claims, factories, colonies };
    },

    /** The season of the Sunspot Cube's space and the turn order, as the server tells them. */
    season(G) { return V().season || HF.seasonAt(G.cyclePos); },
    order(G) { return V().order || Array.from({ length: G.players.length }, (_, k) => (G.firstPlayer + k) % G.players.length); },
    nextPlayer(G) { return V().nextPlayer != null ? V().nextPlayer : null; }
  };

  HF.state = S;
})(window.HF = window.HF || {});
