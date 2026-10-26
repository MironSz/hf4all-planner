/*
 * The rules engine as seen by the browser: thin stand-ins for the modules the
 * server runs (HF.actions, HF.ops, HF.movement, HF.events, HF.negotiation).
 *
 *  - A command (e.g. HF.ops.income(G)) called inside HF.app.act(fn) is not
 *    executed here: it is recorded, and act() sends the recorded commands to
 *    the server as one step.
 *  - A query (e.g. HF.movement.options(G)) answers from the view the server
 *    computed with the state (HF.app.V), or - for pure lookups of the state
 *    (trade locks, owned Sites) - directly from the state.
 * No rule is decided in the browser.
 */
(function (HF) {
  'use strict';

  const Remote = { recording: null };
  const V = () => (HF.app && HF.app.V) || {};

  const cmd = (name) => function (G, ...args) {
    if (!Remote.recording) throw new Error('Command ' + name + ' used outside HF.app.act()');
    Remote.recording.push({ cmd: name, args: args.map(a => (a === undefined ? null : a)) });
  };
  const cmds = (prefix, names) => Object.fromEntries(names.map(n => [n, cmd(prefix + '.' + n)]));

  HF.actions = Object.assign(cmds('actions', ['transfer', 'loadFuel', 'ftToFuel', 'fuelToFt', 'jettisonFuel', 'jettisonFts',
    'voluntaryDecommission', 'radiatorToLight', 'futureHomestead', 'seti', 'phileasFogg', 'dirtRefuel', 'mooncable', 'swapRocket', 'swapStacks', 'buildColony', 'claimJump',
    'loadGlory', 'glitchRepair', 'murder', 'discardHand', 'discardFactory', 'discardClaim', 'unanchor', 'buildBernal',
    'swapBigCube', 'loadCube', 'unloadCube', 'elevatorTransfer', 'elevatorCube', 'roadTransfer', 'airEaterFree']), {  // Module 1: the big cube swap (1B8), Mobile Factories as Cargo (1B6a), Space Elevators (1B9c)
    /** Module 1 (1B9c): the built Space Elevators - { id, name, a, b, holders, mine } - from the server's view. */
    elevators: () => V().elevators || [],
    dirtRefuelInfo: () => V().dirtRefuel || { ok: false, reason: 'Not available.' },
    murderOptions: () => V().murderOptions || [],
    /** FINAO for the current player (view.finao: cost, unit, what they can spend); an Epic Hazard's may be halved (Apex Algorithms). After isotope monetization it is 1 Isotope (4D1c). */
    finaoCost: (G, p, epic) => { const f = V().finao; return f && p === G.players[G.current] ? (epic ? f.epicCost : f.cost) : (HF.state.privilegeActive(G, p, 'openSourceFinao') ? 3 : 4); },
    finaoUnit: () => (V().finao ? V().finao.unit : 'Aquas'),
    finaoPurse: epic => { const f = V().finao; return f ? (epic ? f.epicPurse : f.purse) : 0; }
  });

  HF.ops = Object.assign(cmds('ops', ['income', 'startAuction', 'resolveAuction', 'sellHand', 'sellBlack', 'sellTwo', 'boost', 'refuel',
    'prospect', 'industrialize', 'etProduce', 'deliver', 'mineRevival', 'promote', 'epicHazard', 'research', 'fundraise', 'implant', 'epicFuture', 'sellMany', 'anchor', 'dirtsideAscent', 'homestead', 'nanofacture']), {
    /** Modules 1+2 (1A7): where the current player could nanofacture - { bernal, node, key, robos, refs, free }. */
    nanofactureOptions: () => V().nanofactureOptions || [],
    /** Module 2 (2A4): what a Homesteading could use - { cards: [{ key, idx, name }], sites: [{ site, name }], colonists: [{ uid, key, idx, name }] }. */
    homesteadInfo: () => V().homestead || { cards: [], sites: [], colonists: [] },
    /** Module 2 (2C1b, 2C1c): uids of the Prospectors / Industrialists that still have their free action this Turn. */
    colonistFreeUnused: () => V().colonistFreeUnused || [],
    /** Module 2 (2C4): the factor New Attica Secessionists put on this player's boost cost (1 or 2). */
    boostFactor: () => V().boostFactor || 1,
    /** Module 2 (2A5): the current player's Bernal Stacks with whether each can anchor now - { key, node, place, ok, reason, home, decommission, dirtsides: [{ site, name, water, owner }] }. */
    anchorOptions: () => V().anchorOptions || [],
    /** Module 2 (2B4): the ability line of each of the current player's Bernals - { bernal, card, name, text, side, active, why }. */
    bernalAbilities: () => V().bernalAbilities || [],
    /** Module 2 (2A7f): stacks on a Dirtside Site that could ascend - { bernal, site, place, stack, cards, fts }. */
    ascentOptions: () => V().ascentOptions || [],
    /** Module 2 (2B): every Dirtside Factory of every Anchored Bernal - { site, pi, key }. */
    dirtsides: () => V().dirtsides || [],
    /** Solitaire research: what researching `deck` takes ({ deck, cards, cost }), or null with 2+ players. */
    researchOffer: deck => (V().research || {})[deck] || null,
    /** Module 1 (1A6, 1B9): the Space Elevators the current player could build now - { elevator, name, a, b, units: [{ key, node, label }] }. */
    epicOptions: () => V().epicOptions || [],
    /**
     * Why player pi may not initiate or bid in a research auction for a card of `deck`, or null: the
     * academia hand limit (I2a) and, with Module 1, the one-Freighter / one-GW/TW card limit (1A4),
     * as the server worked it out with the state (view.bidBlocks).
     */
    bidBlock(G, pi, deck) {
      const bb = (V().bidBlocks || [])[pi];
      if (bb) return bb[deck] || null;
      return HF.ops.canBid(G, pi) ? null : 'Academia hand limit: 4+ Hand cards';
    },
    /** May pi take part in an auction for `deck`? Without a deck: only the academia hand limit (I2a). */
    canBid: (G, pi, deck) => deck ? !HF.ops.bidBlock(G, pi, deck) : (G.players[pi].hand.length < 4 || HF.state.privilegeActive(G, G.players[pi], 'skunkworks')),
    /** Stock price of a Black-Side card in one of the current player's stacks in LEO (I3b), or null. */
    blackSalePrice(G, card) {
      const p = G.players[G.current];
      for (const k of HF.state.ownStackKeysAt(p, HF_RULES.LEO)) {
        const i = p.stacks[k].cards.indexOf(card);
        if (i >= 0) { const v = (V().blackSalePrices || {})[k + ':' + i]; return v == null ? null : v; }
      }
      return null;
    },
    /** Boost cost is the printed Mass (light radiators: light Mass) - card data, no rule. */
    boostCost: (G, items, home, beo) => (V().boostFactor || 1) * HF.sum(items, it => { // a boost to the Home Bernal costs double (2B3e); to a BEO Bernal 2 per Mass (Offworld Replicators)
      const id = G.players[G.current].hand[it.handIdx];
      const s = HF.cards.sideStats(id, 'w');
      const mass = s.deck === 'radiator' && it.orient === 'light' ? s.light.mass : s.mass;
      const free = home && HF.cards.isContract(id) && HF.colonists.has(G.players[G.current], 'M4B260'); // Transplaneteers: contracts are not doubled
      return (beo ? 2 : home && !free ? 2 : 1) * mass;
    }),
    refuelOptions: () => V().refuelOptions || [],
    prospectOptions: () => V().prospectOptions || [],
    industrializeOptions: () => V().industrializeOptions || [],
    mineRevivalOptions: () => V().mineRevivalOptions || [],
    /** Module 1: the cards that can promote now (1A5), as the server worked them out. */
    promoteOptions: () => V().promoteOptions || [],
    etOptions: () => V().etOptions || [],
    deliveryOptions: () => V().deliveryOptions || [],
    deliveryCost: (node) => 2 * HF.map.zonesFromEarth(node) + (HF.map.node(node).size >= 7 ? 1 : 0),
    isLuna: (id) => /^Luna/i.test(HF.map.node(id).name || ''),
    /** Size-roll modifier, hydration and Luna flag of a prospect target (from the server's view). */
    prospectTarget: (optIndex, siteId) => ((V().prospectTargets || [])[optIndex] || {})[siteId] || { mod: 0, water: HF.map.node(siteId).water, luna: false }
  });

  HF.movement = Object.assign(cmds('movement', ['start', 'step', 'end', 'cancel', 'saveEngine', 'deleteEngine', 'startEngine', 'startFreighter', 'startMobile', 'startStarship']), {
    /**
     * Module 1 (1B6): the current player's small cubes that are Mobile Factories - { key, node, onClaim, colony, moved, ok, why } -
     * ("mfc:<site>" for a Factory cube on its Claim, "mf:<id>" for one off a Claim); empty until the Freighter is promoted.
     * The plan of one comes from HF.app.query('movement.mobilePlan', [key, { push }]).
     */
    mobileCubes: () => V().mobileCubes || [],
    /** Module 1 (1B8): the small cubes the big cube could swap with now (cube keys). */
    swapTargets: () => V().swapTargets || [],
    thrustOptions: (G, craft) => craft && craft !== 'rocket' ? (((V().bernals || {})[craft] || {}).thrustOptions || []) : (V().thrustOptions || []),
    /** The current player's engines - built ones and supportless thrust triangles - with previews; craft = a Bernal Stack key (Module 2), default the Rocket. */
    engines: (G, craft) => craft && craft !== 'rocket' ? (((V().bernals || {})[craft] || {}).engines || []) : (V().engines || []),
    /** Module 2 (2B2): the current player's Bernal Stacks as { thrustOptions, engines, jettisonToLighterClass } by key (empty without one). */
    bernals: () => V().bernals || {},
    /** A thrust triangle that needs a generator or reactor: it moves only as a built engine. */
    needsSupports: (s) => !!(s && s.thrust && s.req && (((s.req.gen || []).length) || ((s.req.reactor || []).length))),
    options: () => V().moveOptions || [],
    canEnd: () => V().canEnd || { ok: false },
    thrusterAlive: () => V().thrusterAlive !== false,
    /**
     * Module 1: the Freighter Stack's move (1B4) as the server worked it out - net thrust, burn limit, Bonus Pivots, zone limit -
     * or null (no Freighter Stack). A negotiated push is asked with HF.app.query('movement.freighterPlan', [{ push: true }]).
     */
    freighterPlan: () => V().freighterPlan || null,
    /** The default activation preview; other variants come from HF.app.query('movement.plan', ...). */
    plan: (G, idx) => (V().thrustOptions || []).find(o => o.idx === idx) || null
  });

  /** The Quick Start variant (Appendix V1): the draft and the bonus round. */
  HF.qs = Object.assign(cmds('qs', ['draft', 'pass', 'sell', 'done']), {
    /** Why the current player may not take the top card of `deck` in the draft, or null (view.draftBlocks). */
    draftBlock: deck => (V().draftBlocks || {})[deck] || null,
    /** Why the current player's Hand card `i` cannot be sold in the bonus round, or null (view.sellBlocks). */
    sellBlock: i => (V().sellBlocks || [])[i] || null
  });

  /** Futures (Module 1, 1D): the Purple-Side Future cards of the current player with their requirement lines (view.futures); null without Futures. */
  /** Module 4 (4D): isotope monetization - deposits, withdrawals and the exchange at the isobank; view.isobank has the state. */
  HF.isobank = Object.assign(cmds('isobank', ['deposit', 'withdraw', 'exchange', 'rival']), { view: () => V().isobank || null });

  /** Module 4 (4D3): the desperation starship - launch and the passenger choice; view.starship has the requirements, the phase and the crew. */
  HF.starship = Object.assign(cmds('starship', ['launch', 'resolvePassenger', 'load']), { view: () => V().starship || null });

  HF.futures = Object.assign(cmds('futures', ['resolveGrant']), {
    view: () => V().futures || null,
    /** Effect lines of a player's Futures ("Future: effect"), view.futureEffects. */
    effects: pi => ((V().futureEffects || [])[pi]) || [],
    /** Effect keys in force for the current player that need the client (freeMarketAny, freeHomestead, freeInspirationHomestead). */
    keys: () => V().futureKeys || []
  });

  /** Module 0 - Politics (O): the vote tally choice; the Assembly itself is read from G.assembly and view.politics. */
  HF.politics = Object.assign(cmds('politics', ['resolveTally', 'resolveRepresentation', 'resolveMartial', 'discardDelegate', 'lobby', 'resolveInsurance', 'resolveLegacy', 'resolveBaton', 'resolveCubeSwap', 'discardPartner']), {
    /** view.politics for the current player: { cubesInUse[], limit, activeLaws[], fundraiseIncome, electable[] } (null without Module 0). */
    view: () => V().politics || null
  });

  /** Module 4 - Exodus (contracts): the auction step of a Fundraise, fulfillment and the late fee; view.contracts has what the server worked out. */
  HF.contracts = Object.assign(cmds('contracts', ['discardTop', 'startAuction', 'resolveAuction', 'abandon', 'fulfill', 'resolveLate', 'resolveInsurance', 'resolveDelegates', 'resolveColonyTax', 'resolveChipjack', 'resolveSwap', 'resolveDiscard', 'resolveWarden']), {
    view: () => V().contracts || null
  });

  /** Module 4 - Exodus (spaceborns): the queue choice of an exomigration, the Robot pick, Deep Freeze; view.spaceborn has the queues. */
  HF.colonists = Object.assign(cmds('colonists', ['resolveQueue', 'resolveRobots', 'resolveFreeze', 'resolveAge']), {
    view: () => V().spaceborn || null,
    /** Does the player have the promoted (Purple-Side) Colonist card `id` in a stack? */
    has: (p, id) => HF.state.STACKS.some(k => p.stacks[k] && p.stacks[k].cards.some(c => !c.crew && c.id === id && c.side === 'p'))
  });

  HF.events = Object.assign(cmds('events', ['endTurn', 'resolveBudgetCut', 'resolveGlitch', 'resolvePadExplosion', 'awardHeroism', 'resolveFreighterDecom', 'resolveRegime']), {
    score: (G, pi) => (V().scores || [])[pi] || { claims: 0, factories: 0, colonies: 0, rocket: 0, stock: 0, colonyBonus: 0, glory: 0, heroism: 0, tokens: 0, total: 0 },
    endTurnProblems: () => V().endTurnProblems || []
  });

  HF.negotiation = Object.assign(cmds('negotiation', ['giveIsotopes', 'giveVault', 'giveAquas', 'giveHandCards', 'giveStackItems', 'giveStack', 'giveSite']), {
    canTrade: () => V().canTrade || { ok: false, reason: 'Not now.' },
    tradeLock: (G, id) => (G.tradeLocks || []).find(l => l.id === id) || null,
    /** Where cards from a stack can go in another player's playmat (same Space, or a free slot there). */
    stackTargets(G, from, key, to) {
      const S = HF.state, a = G.players[from], b = G.players[to];
      const node = S.stackNode(a, key);
      const out = [];
      for (const k of S.STACKS) {
        if (b.stacks[k] && S.stackNode(b, k) === node) out.push({ key: k, label: S.STACK_NAME[k], exists: true });
        else if (!b.stacks[k] && k !== 'leo' && k !== 'freighter' && k !== 'kalpana' && k !== 'stanford') out.push({ key: k, label: 'new ' + S.STACK_NAME[k] + ' here', exists: false });
      }
      return out;
    },
    freeSlots: (G, to) => ['rocket', 'out1', 'out2'].filter(k => !G.players[to].stacks[k]),
    ownedSites: (G, pi) => Object.keys(G.sites).filter(id => G.sites[id].claim === pi)
  });

  /** Server view of a stack: card statuses, cooling (therms) and mass. */
  HF.cards.stackViewAt = function (pi, key) {
    const pv = (V().stacks || [])[pi];
    return (pv && pv[key]) || { status: [], ok: [], therms: 0, mass: 0 };
  };

  /** Card status in a stack as decided by the server ("Operational" or why not). */
  HF.cards.statusAt = function (pi, key, i) {
    const pv = (V().stacks || [])[pi];
    const sv = pv && pv[key];
    return sv && sv.status[i] != null ? sv.status[i] : '';
  };

  HF.remote = Remote;
})(window.HF = window.HF || {});
