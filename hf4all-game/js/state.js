/*
 * Game state creation and shared state queries.
 *
 * The whole game is one plain JSON object `G` (saved/undone by snapshot):
 *   G.players[i].stacks = { leo, rocket, out1, out2, freighter, kalpana, stanford, mobile }
 *     kalpana / stanford : { node, cards, fts, fuel, glitch }  Module 2 Bernal Stacks (2B): null in a core game; hold a Bernal card, have a Fuel Strip (dirt)
 *     mobile  : [{ id: 'mf:<uid>', node, ... }]  Module 1 Mobile Factories (1B6) off a Claim (null when none); a Factory cube on its Claim is
 *               G.sites[id].factory (and sites[id].big when it is the big cube). A stack may carry `cubes` (Mobile Factories as Cargo).
 *     leo    : { cards, glitch }                      (FTs in LEO are the player's Aquas)
 *     rocket : { node, cards, fts, fuel, glitch }     (fuel = Fuel Strip, see fuelstrip.js)
 *     out1/2 : { node, cards, fts, glitch }
 *     freighter : { node, cards, fts, isoFts, glitch }  Module 1 Freighter Stack (1B): null in a core game; holds the
 *                                                       Freighter card, no Fuel Strip, carries up to its Load-limit
 *   G.sites[nodeId] = { claim: playerIdx|null, factory, colony, busted, visited: [playerIdx] }
 */
(function (HF) {
  'use strict';

  const STACKS = ['leo', 'rocket', 'out1', 'out2', 'freighter', 'kalpana', 'stanford'];
  const STACK_NAME = { leo: 'LEO', rocket: 'Rocket', out1: 'Outpost 1', out2: 'Outpost 2', freighter: 'Freighter', kalpana: 'Kalpana Bernal', stanford: 'Stanford Bernal', starship: 'Starship' };
  /** Module 2 (2B): the two Bernal Figures; a Bernal Stack has a Fuel Strip like the Rocket (dirt Fuel only). */
  const BERNALS = ['kalpana', 'stanford'];

  const S = {
    STACKS, STACK_NAME, BERNALS,

    /** Is key a Bernal Stack (Module 2)? */
    isBernal: key => BERNALS.includes(key),
    /** Has the stack key a Fuel Strip: the Rocket or a Bernal Stack. */
    isFueled: key => key === 'rocket' || BERNALS.includes(key),

    newGame(cfg) {
      const G = {
        v: 1,
        rng: (cfg.seed >>> 0) || 1,
        seed: (cfg.seed >>> 0) || 1,
        config: { cycles: cfg.cycles || 4, heroism: cfg.players.length >= 3 },
        year: 1, cyclePos: 0, seniority: cfg.cycles || 4,
        firstPlayer: 0, current: 0, turnNo: 0,
        turn: null, move: null, pending: null,
        anarchy: false,
        players: [], decks: {}, sites: {},
        glory: {}, heroism: {},
        log: [], rolls: [], diceLocked: false, gameOver: null
      };
      for (const d of HF.cards.DECKS) {
        G.decks[d] = HF.rng.shuffle(G, HF_CARDS.decks[d].map(c => c.id));
      }
      cfg.players.forEach((pc, i) => {
        const crew = HF.cards.crew(pc.crew);
        const side = crew.sides[pc.face];
        G.players.push({
          idx: i, name: pc.name || side.faction, color: crew.color,
          crew: pc.crew, face: pc.face, faction: side.faction, privilege: side.privilege, clout: side.clout,
          aquas: 6 + (side.privilege === 'secretaryGeneral' ? 2 : 0),
          hand: [],
          stacks: { leo: { cards: [{ id: 'crew', crew: pc.crew, face: pc.face, glory: null, uid: i + 1 }], glitch: false }, rocket: null, out1: null, out2: null, freighter: null, kalpana: null, stanford: null },
          glories: [], heroism: []
        });
      });
      // C8: most clout (A best) becomes the 1st Player.
      let best = 0;
      G.players.forEach((p, i) => { if (p.clout < G.players[best].clout) best = i; });
      G.firstPlayer = best;
      G.current = best;
      for (const z of HF_RULES.zones) G.glory[z.id] = true;
      if (G.config.heroism) for (const h of HF_RULES.heroism) G.heroism[h.id] = null;
      G.turn = S.freshTurn();
      HF.log(G, 'New game: ' + G.players.map(p => p.name + ' (' + p.faction + ')').join(', ') + '. ' +
        G.players[best].name + ' has the most clout and is 1st Player.', { player: best, kind: 'system' });
      HF.log(G, 'Year 1 begins.', { kind: 'system' });
      return G;
    },

    freshTurn() {
      return { op: null, moved: false, mooncable: false, crewDirt: false, felony: false, murder: false, glitchRepairs: 0, opDetail: null };
    },

    /** Hand the turn to player pi (D1). Hand-card trade locks of pi expire now (N2a). */
    beginTurn(G, pi) {
      G.current = pi;
      G.turn = S.freshTurn();
      G.turnNo++;
      if (G.tradeLocks) G.tradeLocks = G.tradeLocks.filter(l => l.owner !== pi);
    },

    player(G, i) { return G.players[i == null ? G.current : i]; },
    color(p) { return HF_RULES.playerColors[p.color]; },
    /** Where the FTs of stack `key` are: the Aquas (the "leo" stack) live in the Bank - the Home Bernal's Space while one is anchored, not in LEO (2B3a). */
    ftNode(p, key) { return key === 'leo' ? S.bankNode(p) : S.stackNode(p, key); },

    /** Module 2 (2B4): the keys of the Bernal abilities that work for player pi now (from the server's view). */
    abilityKeys(pi) { return (((HF.app && HF.app.V) || {}).abilityKeys || [])[pi] || []; },

    /** May the player hold 4+ Hand cards in auctions: Skunkworks, unless an opponent's Pharmaceutics Lab imposes the academia limit on all (2B4g). */
    academiaExempt(G, p) {
      return S.privilegeActive(G, p, 'skunkworks') && !G.players.some(q => q !== p && S.abilityKeys(q.idx).includes('academiaLimit'));
    },

    privilegeActive(G, p, key) {
      if (G.anarchy) return key === 'felonious';
      if (S.hasModule(G, 'm2') && (key === 'powersat' || key === 'skunkworks') && S.abilityKeys(p.idx).includes(key)) return true; // Collimator / Pharmaceutics Bernal
      if (S.hasModule(G, 'm2') && !S.homeKey(p)) return false; // Module 2 (2A7a, 2B3b): locked until a Home Bernal is anchored
      return p.privilege === key;
    },

    /** Module 2 (2B3b): why the player's faction privilege is locked (a Module 2 game without an Anchored Home Bernal), or null. */
    privilegeLock(G, p) {
      if (!S.hasModule(G, 'm2') || S.homeKey(p)) return null;
      return G.anarchy ? 'Anarchy: privileges are lost' : 'Locked until you anchor a Home Bernal in a Home Orbit (2B3b)';
    },

    /** Module 2 (2C): is this stack card a Colonist (Human or Robot)? */
    isColonist: c => !!(c && !c.crew && HF.cards.isColonistDeck(HF.cards.deckOf(c.id))),

    /** Module 2 (2Ca): the Colonists in play (cards in the player's stacks) and how many their Anchored Bernals allow (1 each, 2 when promoted). */
    colonistInfo(G, p) {
      let count = 0, limit = 0;
      for (const k of STACKS) { const s = p.stacks[k]; if (s) for (const c of s.cards) if (S.isColonist(c)) count++; }
      for (const k of BERNALS) {
        const s = p.stacks[k];
        if (s && s.anchored != null) { const b = s.cards.find(c => !c.crew && HF.cards.deckOf(c.id) === 'bernal'); limit += b && b.side === 'p' ? 2 : 1; }
      }
      return { count, limit };
    },

    /** Module 2 (2A5): is this Bernal Stack Anchored (a dome stands on its figure)? */
    isAnchored: st => !!(st && st.anchored != null),

    /** Module 2 (2B3): the key of the player's Home Bernal (an Anchored Bernal in a Home Orbit), or null. */
    homeKey(p) {
      for (const k of BERNALS) {
        const st = p.stacks[k];
        if (st && st.anchored != null && (HF_RULES.homeOrbits || []).some(h => h.node === st.node)) return k;
      }
      return null;
    },

    /** The Space of the player's Bank: the Home Bernal's, else LEO (2B3a). */
    bankNode(p) { const k = S.homeKey(p); return k ? p.stacks[k].node : HF.map.LEO; },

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

    addFts(p, key, n) {
      if (key === 'leo') { p.aquas += n; HF.check(p.aquas >= 0, 'Not enough Aquas.'); return; }
      const s = p.stacks[key];
      s.fts = (s.fts || 0) + n;
      HF.check(s.fts >= 0, 'Not enough FTs in ' + STACK_NAME[key] + '.');
    },

    /** Cargo mass of a stack: cards + FT beads, water and isotope (F2). */
    cargoMass(p, key) {
      const s = p.stacks[key];
      if (!s) return 0;
      return HF.sum(s.cards, HF.cards.massOf) + (key === 'leo' ? 0 : (s.fts || 0) + (s.isoFts || 0)) + (s.cubes || 0) * S.cubeMass(p);
    },

    /** Module 1 (1B6a): the Mass of one Mobile Factory carried as Cargo - the promoted Freighter card's (display only; the server decides). */
    cubeMass(p) {
      for (const k of STACKS) {
        const s = p.stacks[k];
        const c = s && s.cards.find(x => !x.crew && HF.cards.deckOf(x.id) === 'freighter' && x.side === 'p');
        if (c) return HF.cards.massOf(c);
      }
      return 0;
    },

    /** Is expansion module `id` ("m1" = Terawatt) in play in this game? */
    hasModule(G, id) { return !!(G.config && G.config.modules && G.config.modules.includes(id)); },

    /** Does the player have a Freighter card in one of their stacks at `node` (that could become the Freighter Stack, 1B2)? */
    freighterCardAt(p, node) {
      return STACKS.some(k => k !== 'freighter' && p.stacks[k] && S.stackNode(p, k) === node &&
        p.stacks[k].cards.some(c => !c.crew && HF.cards.deckOf(c.id) === 'freighter'));
    },

    /**
     * The Freighter Stack's load (1B3a): { card, limit, used, factoryOnly } - the Mass of everything but the
     * Freighter card itself (cards, blue and gold FTs, 1 each) against the Freighter card's Load-limit - or
     * null when the stack is not a Freighter Stack. The server enforces the limit; this is for display.
     */
    freighterLoad(p, key) {
      const s = p.stacks[key || 'freighter'];
      if (!s) return null;
      const fi = s.cards.findIndex(c => !c.crew && HF.cards.deckOf(c.id) === 'freighter');
      if (fi < 0) return null;
      const f = HF.cards.stats(s.cards[fi]).freighter || { load: 0 };
      let used = (s.fts || 0) + (s.isoFts || 0);
      s.cards.forEach((c, i) => { if (i !== fi) used += HF.cards.massOf(c); });
      used += (s.cubes || 0) * HF.cards.massOf(s.cards[fi]); // carried Mobile Factories (1B6a)
      return { card: fi, limit: f.load, used, factoryOnly: !!f.factoryOnly, pivots: f.pivots || 0 };
    },

    /** A Freighter Stack has a minimum Mass of 1 (1Bb, F2a); other stacks show their cargo Mass. */
    stackMass(p, key) {
      const m = S.cargoMass(p, key);
      return key === 'freighter' ? Math.max(1, m) : m;
    },

    /** Recompute the Rocket's Dry Mass chit after cargo changed (F2b). */
    syncRocketDry(p) {
      const r = p.stacks.rocket;
      if (!r) return;
      const dry = Math.max(1, S.cargoMass(p, 'rocket'));
      if (!r.fuel) r.fuel = HF.FS.create(dry);
      else if (dry !== r.fuel.dry) HF.FS.setDry(r.fuel, dry, 'red');
    },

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

    stackIsEmpty(p, key) {
      const s = p.stacks[key];
      return !s || (s.cards.length === 0 && !(s.fts > 0) && !(s.isoFts > 0));
    },

    /** E2e: an empty non-LEO stack loses its Figure. */
    cleanupStacks(G, p) {
      for (const k of ['rocket', 'out1', 'out2', 'freighter']) {
        if (p.stacks[k] && S.stackIsEmpty(p, k)) {
          HF.log(G, p.name + "'s " + STACK_NAME[k] + ' is empty and leaves the map.', { player: p.idx });
          p.stacks[k] = null;
        }
      }
    },

    /**
     * The player controlling a Crew card. A Crew moved into an opponent's
     * stack stays under its owner's control (N3d).
     */
    crewOwner(G, card, fallback) {
      const i = G.players.findIndex(p => p.crew === card.crew);
      return i >= 0 ? i : fallback;
    },

    /** Humans of each player at a node: Crew in any stack (by controller), Colonies, LEO (always manned). */
    humansAt(G, nodeId) {
      const set = new Set();
      G.players.forEach((p, pi) => {
        if (nodeId === HF.map.LEO) set.add(pi);
        for (const k of STACKS) {
          if (!p.stacks[k] || S.stackNode(p, k) !== nodeId) continue;
          for (const c of p.stacks[k].cards) if (c.crew) set.add(S.crewOwner(G, c, pi));
        }
      });
      const site = G.sites[nodeId];
      if (site && site.colony && site.claim != null) set.add(site.claim);
      return set;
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

    /** Felonies are allowed with the Felonious privilege or during Anarchy (K2e). */
    canFelony(G, p) { return S.privilegeActive(G, p, 'felonious'); },

    /**
     * Can p commit a Felony at a node (glossary "Felony")? It needs the
     * privilege, p's Human on the Space (`aboard`: p's Crew arrives with the
     * moving Rocket) and no defending (enemy) Human there.
     */
    felonyAt(G, p, nodeId, aboard) {
      if (!S.canFelony(G, p)) return { ok: false, reason: 'Felonies need the Felonious privilege or Anarchy' };
      const humans = S.humansAt(G, nodeId);
      if (!humans.has(p.idx) && !aboard) return { ok: false, reason: 'your Human must be on the Space' };
      const enemy = [...humans].find(x => x !== p.idx);
      if (enemy != null) return { ok: false, reason: G.players[enemy].name + "'s Human defends it" };
      return { ok: true, reason: null };
    },

    /** Does the player have the Powersat Ability (privilege, push Factory, or card)? */
    hasPowersat(G, p) {
      if (S.privilegeActive(G, p, 'powersat')) return true;
      // Gained permanently through POWER GIRDLE / IONOSAT (lost during Anarchy like any privilege).
      if (p.powersat && !G.anarchy) return true;
      for (const id in G.sites) {
        const s = G.sites[id];
        if (s.factory && s.claim === p.idx && HF.map.node(id).push) return true;
      }
      for (const k of STACKS) {
        const st = p.stacks[k];
        if (!st) continue;
        const an = HF.cards.analyze(st.cards, HF.map.zoneOf(S.stackNode(p, k)));
        if (an.st.some((s, i) => s.ab && s.ab.powersat && HF.cards.operational(an, i))) return true;
      }
      return false;
    },

    site(G, id) {
      if (!G.sites[id]) G.sites[id] = { claim: null, factory: false, colony: false, busted: false, visited: [] };
      return G.sites[id];
    },

    factoryCount(G, spec) {
      let n = 0;
      for (const id in G.sites) if (G.sites[id].factory && HF.map.node(id).spec === spec) n++;
      return n;
    },

    stockPrice(G, spec) {
      const n = S.factoryCount(G, spec);
      return HF_RULES.stockPrice[Math.min(n, 3)];
    },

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

    season(G) { return HF.seasonAt(G.cyclePos); },
    order(G) {
      const n = G.players.length;
      return Array.from({ length: n }, (_, k) => (G.firstPlayer + k) % n);
    },
    nextPlayer(G) {
      const ord = S.order(G);
      const k = ord.indexOf(G.current);
      return k + 1 < ord.length ? ord[k + 1] : null;
    },

    /** Find a card instance by stack and index, with its stats. */
    cardAt(p, key, idx) {
      const s = p.stacks[key];
      return s && s.cards[idx];
    }
  };

  HF.state = S;
})(window.HF = window.HF || {});
