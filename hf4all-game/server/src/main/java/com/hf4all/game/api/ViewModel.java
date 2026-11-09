package com.hf4all.game.api;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.Augmentations;
import com.hf4all.game.engine.BernalAbilities;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Isobank;
import com.hf4all.game.engine.Starship;
import com.hf4all.game.engine.MobileFactory;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Nanofacture;
import com.hf4all.game.engine.Negotiation;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.FreighterStack;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.QuickStart;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.engine.War;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything the client needs to render a position that comes from the
 * rules: scores, card statuses, which Operations and free actions are
 * possible (with the reason when not), thrust options, move options. The
 * client stays a renderer; the server decides.
 */
public final class ViewModel {

    public record Avail(boolean ok, String why) {}

    /** {@code mass}: the stack's cargo Mass (a Freighter Stack at least 1); {@code load}: the Freighter Stack's Load against its limit (1B3), null for other stacks. */
    public record StackView(List<String> status, List<Boolean> ok, int therms, int mass, String node, Load load) {}

    public record Load(int limit, int used, boolean factoryOnly) {}

    /**
     * What the rules say about each player that is not plain state: the privileges in force (faction privilege unless locked / Anarchy, Felonious, Bernal-granted),
     * why the faction privilege is locked, the academia exemption (Skunkworks), the Colonists in play against the limit (2Ca), the Home Bernal's key and the Bank's Space.
     */
    public record PlayerView(List<String> privileges, String privilegeLock, boolean academiaExempt, int colonists, int colonistLimit, String homeBernal, String bankNode) {}

    public List<PlayerView> players = new ArrayList<>();

    /**
     * One Hand card of the current player, as an API client needs it to choose: {@code deck} (thruster, robonaut, ..., contract, exodus), the printed Mass of its
     * White (or contract) side, why it cannot be boosted at all (Freighter, GW/TW and Robot cards enter via ET production, 1A2a; a default contract) and why it cannot be sold on the
     * Free Market (null = it can).
     */
    public record HandCard(int idx, String id, String name, String deck, boolean contract, int mass, String boostBlock, String sellBlock) {}

    public List<HandCard> hand = new ArrayList<>();
    /** Who must act next: the player whose Turn it is, or the one the open decision waits for ({@code pending.seat}). Send commands with this {@code seat}. */
    public Integer actor;
    /** The open decision in API terms: type, deciding seat, resolving command, argument meaning and valid argument lists; null when nothing is pending. */
    public Pendings.View pending;

    public List<Score> scores = new ArrayList<>();
    /** Per player: stack key -> card statuses. */
    public List<Map<String, StackView>> stacks = new ArrayList<>();
    public List<Boolean> powersat = new ArrayList<>();
    /** Module 0 (O): cubes in use per player out of {@code limit} (Factory cubes, delegates, the 1st Player's Sunspot Cube) and the Laws in force now; null unless Module 0 is in play. */
    public PoliticsView politics;

    /**
     * {@code activeLaws} = the Laws in force for the current player and {@code lawHow} how each is ("star", "unity", "lobbied"); {@code lobbyBlock} = why they
     * cannot lobby now (null = they can) and {@code lobbyable} the Ideologies they could lobby; {@code treaty} = Freedom To Roam in force (opponent
     * Factories and Bernals need no permission); {@code grants} = Research Grants in force; {@code freeTrade} = Free Trade Act in force.
     */
    public record PoliticsView(List<Integer> cubesInUse, int limit, List<String> activeLaws, int fundraiseIncome, List<String> electable,
                               Map<String, String> lawHow, String lobbyBlock, List<String> lobbyable, boolean treaty, boolean grants, boolean freeTrade, List<BatonOpt> baton,
                               boolean solitaire, boolean intlAssist, boolean launchContracts, boolean subsidized) {}

    /** A candidate for 1st Player in the Baton Pass: {@code why} = null when they can be chosen, else why not; {@code swap} = they must discard a cube. */
    public record BatonOpt(int pi, String why, boolean swap) {}
    /** Module 4 (Exodus): the contract decks, the auction step, each player's contract / enterprises, the default chit; null unless Module 4 is in play. */
    public ContractsView contracts;

    /** One player's unfulfilled contract: {@code where} = "hand" or the stack key; {@code owed} = the debt basis (advance, twice if never boosted), {@code debt} = what is still unpaid. */
    public record ContractInfo(String id, String side, int deadline, boolean late, boolean defaulted, int paid, int owed, int debt, boolean boosted, String where,
                               int step, int steps, boolean ret, boolean reached, List<String> texts) {}

    /** Transport (4B2f): the current player's stacks between which cargo may go now: {@code from} / {@code to} stack keys and the Space {@code to} is at. */
    public record TransportLink(String from, String to, String node) {}

    /** {@code portfolio} = the cybernetics icons of the player's enterprises and partner enterprises (4B8d). */
    public record PlayerContracts(boolean timepieceFree, ContractInfo contract, List<com.hf4all.game.model.Enterprise> enterprises, List<String> portfolio) {}

    /**
     * Module 4 (4A5g, 4C): the two Colonist queues; null unless Modules 2 and 4 are both in play. {@code union} / {@code beo} per player: in the Spacer Union (4C2d),
     * a BEO Colony owned since the Turn began (4C2a); {@code options} = the queues the current player may exomigrate from now ("earth" / "space").
     */
    public record SpacebornView(int earthborn, int spaceborn, boolean emancipated, boolean dissolved, List<Boolean> union, List<Boolean> beo, List<String> options) {}
    public SpacebornView spaceborn;
    /** Module 4 (4C4): what the Implant dialog needs for the current player (places, Colonists with their chits, the Reserve, the portfolio); null without augmentations. */
    public Augmentations.View implant;
    /** Module 4 (4D): the isobank, the isovaults, the rate and each Bank's Isotopes; null before isotope monetization. */
    public Isobank.View isobank;
    /** Module 4 (4D3): the desperation starship - launch requirements, passengers, commander, phase; null before the isobank. */
    public Starship.View starship;
    /** FINAO for the current player now: the cost (an Epic Hazard's may be halved), its unit (Aqua, or Isotope after monetization) and what they can spend (4D1c). */
    public record FinaoView(int cost, int epicCost, String unit, int purse, int epicPurse) {}
    public FinaoView finao;

    /**
     * {@code step} = the contract auction step of the Fundraise the current player just did (null when none); {@code players} = per player;
     * {@code bidBlocks} = while a contract auction is pending, per player why they cannot bid (null = may bid); {@code fulfill} = the current
     * player's contract in a stack and whether it can be announced now.
     */
    public record ContractsView(Contracts.StepView step, List<PlayerContracts> players, Integer defaultHolder, String defaultSide, boolean gold, boolean exodusOpen,
                                List<String> bidBlocks, List<Contracts.FulfillOpt> fulfill, int lastYear, int insight, Map<String, String> deferred, List<TransportLink> transport,
                                Avail airEater, List<Contracts.PartnerOpt> partners) {}

    private static ContractsView contractsView(GameState g) {
        List<PlayerContracts> pcs = new ArrayList<>();
        for (Player q : g.players) {
            ContractInfo ci = null;
            if (q.contract != null) {
                var r = q.contract;
                var loc = Contracts.locate(q, r.id);
                var d = Contracts.dest(r.id, r.side);
                ci = new ContractInfo(r.id, r.side, r.deadline, r.isLate(), r.isDefault(), r.paid, Contracts.owed(r), Contracts.debt(r), r.wasBoosted(), loc != null ? loc.key() : "hand",
                        r.stepsDone(), d.steps(), d.ret(), Boolean.TRUE.equals(r.reached), d.texts());
            }
            pcs.add(new PlayerContracts(q.contract == null, ci, q.enterprises, new ArrayList<>(Contracts.portfolio(g, q))));
        }
        List<String> blocks = null;
        if (g.pending != null && "contractAuction".equals(g.pending.type)) {
            blocks = new ArrayList<>();
            String side = Contracts.deckSide(g, g.pending.deck, g.pending.card);
            for (Player q : g.players) blocks.add(Contracts.bidBlock(g, q, g.pending.card, side));
        }
        Player cp = g.players.get(g.current);
        Map<String, String> deferred = new LinkedHashMap<>();
        for (Player q : g.players) if (q.enterprises != null) for (var e : q.enterprises) { String d = Contracts.deferred(e.id, e.side); if (d != null) deferred.put(e.id + e.side, d); }
        List<TransportLink> links = new ArrayList<>();
        if (g.gameOver == null && Contracts.has(g, cp, "transport") > 0 && !Boolean.TRUE.equals(g.turn.transport)) {
            for (String a : StateOps.STACKS) {
                if (cp.stacks.get(a) == null) continue;
                List<String> tg = Contracts.transportTargets(g, cp, StateOps.stackNode(cp, a));
                for (String b : StateOps.STACKS) if (!b.equals(a) && cp.stacks.get(b) != null && tg.contains(StateOps.stackNode(cp, b))) links.add(new TransportLink(a, b, StateOps.stackNode(cp, b)));
            }
        }
        Avail air = null;
        if (g.gameOver == null && Contracts.has(g, cp, "airEater") > 0) {
            boolean ok = !Boolean.TRUE.equals(g.turn.airEater) && g.move == null && g.pending == null && Operations.refuelOptions(g).stream().anyMatch(o -> "airEater".equals(o.kind));
            air = new Avail(ok, Boolean.TRUE.equals(g.turn.airEater) ? "Already used this Turn." : "Needs a Stack on an Aerobrake Hazard.");
        }
        return new ContractsView(Contracts.step(g), pcs, g.contracts.defaultHolder, g.contracts.defaultSide, Boolean.TRUE.equals(g.contracts.gold),
                Boolean.TRUE.equals(g.contracts.exodusOpen), blocks, g.gameOver == null ? Contracts.fulfillOptions(g, g.players.get(g.current)) : List.of(), g.config.cycles * 12,
                g.gameOver == null ? Contracts.insight(g, cp) : 0, deferred, links, air, Contracts.partnerOptions(g, cp.idx));
    }
    public Map<String, Avail> ops = new LinkedHashMap<>();
    public Map<String, Avail> free = new LinkedHashMap<>();
    /** Futures (1D): the Purple-Side Future cards of the current player with their requirement lines; null without Futures. */
    public List<Futures.View> futures;
    /** Futures: per player the effects of their stars ("Future: effect" lines), and for the current player the effect keys in force; null without Futures. */
    public List<List<String>> futureEffects;
    public List<String> futureKeys;
    public List<String> endTurnProblems;
    public Integer nextPlayer;
    public List<Integer> order;
    public String season;
    public Map<String, Integer> stockPrices = new LinkedHashMap<>();
    public StateOps.Check canTrade;
    public List<Movement.Plan> thrustOptions;
    /** The current player's engines (built ones and supportless cards), with activation previews. */
    public List<Movement.EngineView> engines;
    /** Fuel steps to jettison for the next lighter weight class (+1 net thrust), or null. */
    public Integer jettisonToLighterClass;
    /**
     * Module 1: the current player's Freighter Stack move (1B4) - net thrust, burn limit, Bonus Pivots, zone limit - while
     * they have a Freighter Stack and are not moving; null otherwise. Not ok once it has moved this Turn.
     */
    public Movement.Plan freighterPlan;
    /**
     * Module 2 (2B2): the current player's Bernal Stacks (key "kalpana" / "stanford") while they are not moving: thrust options,
     * engines and the jettison hint, like the Rocket's. Null without a Bernal Stack.
     */
    public Map<String, BernalView> bernals;

    public record BernalView(List<Movement.Plan> thrustOptions, List<Movement.EngineView> engines, Integer jettisonToLighterClass) {}
    /**
     * Module 1 (1B6): the current player's small cubes that are Mobile Factories (Factory cubes on their Claims, cubes off a
     * Claim) with whether each can move now; null in a core game and until the Freighter is promoted.
     */
    public List<MobileFactory.Cube> mobileCubes;
    /** Module 1 (1B8): the small cubes the big cube could swap with now (cube keys); null in a core game. */
    public List<String> swapTargets;
    public List<Movement.MoveOption> moveOptions;
    public StateOps.Check canEnd;
    public Boolean thrusterAlive;
    public List<Operations.RefuelOpt> refuelOptions;
    public List<Operations.ProspectOpt> prospectOptions;
    /** Per prospect option: target Site -> size-roll modifier, hydration, Luna (needs permission). */
    public List<Map<String, ProspectTarget>> prospectTargets = new ArrayList<>();

    public record ProspectTarget(int mod, int water, boolean luna) {}
    public List<Operations.IndustrializeOpt> industrializeOptions;
    public List<Operations.MineRevivalOpt> mineRevivalOptions;
    /** Module 1: the cards that can promote now (1A5); empty in a core game. */
    public List<Promotion.Opt> promoteOptions;
    public List<Operations.EtOpt> etOptions;
    /** Module 1 (1A6, 1B9): the Space Elevators the current player could build now, with the cubes that can perform the Epic Hazard. */
    public List<Elevators.Opt> epicOptions;
    /** Module 1 (1B9c): the built Space Elevators, who owns a Factory at an end and whether the current player may cross one unasked; null in a core game. */
    public List<Elevators.Info> elevators;
    /** Module 2 (2A5): the current player's Bernal Stacks that could anchor, or why not; null in a core / Module 1 game. */
    public List<BernalStack.AnchorOpt> anchorOptions;
    /** Module 2 (2A7f): stacks on a Dirtside Site that could ascend to their Bernal. */
    public List<BernalStack.AscentOpt> ascentOptions;
    /** Module 2 (2B): every Dirtside Factory of every Anchored Bernal (the map highlights them). */
    public List<BernalStack.Dirtside> dirtsides;
    /** Module 2 (2B3): the key of the current player's Home Bernal, or null. */
    public String homeBernal;
    /** Module 2 (2C): the Colonists in play and the limit, what a Homesteading could use, and the prospectors / industrialists that still have their free action. */
    /** Module 2 (2B4): the ability line of each of the current player's Bernals - the printed text, whether it works now and why not. */
    public List<BernalAbilities.Line> bernalAbilities;
    /** Modules 1+2 (1A7): where the current player could nanofacture a Mobile Factory now; null unless both modules are in play. */
    public List<Nanofacture.Opt> nanofactureOptions;
    /** Module 2 (2B4): per player, the keys of the Bernal abilities that work now (privileges granted, academia limit, ...). */
    public List<List<String>> abilityKeys;
    public int[] colonistCount;
    public Colonists.HomesteadInfo homestead;
    public List<Integer> colonistFreeUnused;
    /** 2C4: the factor an opponent's New Attica Secessionists put on this player's boost cost (1 or 2). */
    public Integer boostFactor;
    public List<Operations.DeliveryOpt> deliveryOptions;
    /** A solitaire game (Appendix V4c): what researching each patent deck takes and costs; null with 2+ players. */
    public Map<String, Operations.ResearchOffer> research;
    public Actions.DirtInfo dirtRefuel;
    /** Quick Start draft (Appendix V1): patent deck -> why the current player may not take its top card (absent = may); null outside the draft. */
    public Map<String, String> draftBlocks;
    /** Quick Start bonus round: per Hand card of the current player, why it cannot be sold (null = it can); null outside the bonus round. */
    public List<String> sellBlocks;
    public List<Actions.MurderOpt> murderOptions;
    public Map<String, Integer> blackSalePrices = new LinkedHashMap<>();
    /**
     * Per player: patent deck -> why that player may not initiate or bid in a research auction for
     * it (academia hand limit I2a, Module 1 card limits 1A4). Decks they may bid for are absent.
     */
    public List<Map<String, String>> bidBlocks = new ArrayList<>();

    /** While the Baton Pass is pending: every player with whether they can be named 1st Player and whether it costs them a cube; else null. */
    private static List<BatonOpt> baton(GameState g) {
        if (g.pending == null || !"politicsBaton".equals(g.pending.type)) return null;
        List<BatonOpt> out = new ArrayList<>();
        for (Player p : g.players) out.add(new BatonOpt(p.idx, Politics.batonBlock(g, p.idx), g.firstBase == null && p.idx != Politics.cubeHolder(g) && Politics.cubesInUse(g, p.idx) >= Politics.CUBES));
        return out;
    }

    public static ViewModel of(GameState g) {
        GameMap map = GameData.get().map;
        ViewModel v = new ViewModel();
        v.actor = Pendings.seat(g);
        {
            Player cp0 = g.players.get(g.current);
            for (int i = 0; i < cp0.hand.size(); i++) {
                String id = cp0.hand.get(i);
                var cdb = GameData.get().cards;
                boolean contract = Contracts.isContract(id);
                String deck = contract ? Contracts.deckOf(id) : cdb.deckOf(id);
                String name = contract ? Contracts.name(g, id) : cdb.def(id).front().name;
                int mass = 0;
                try { mass = contract ? Cards.sideStats(id, Contracts.sideOf(g, id)).massOr0() : Cards.sideStats(id, "w").massOr0(); } catch (RuntimeException e) { /* no Mass */ }
                String sell = contract ? "A contract cannot be sold." : Operations.freeMarketBlock(cdb.def(id));
                String boost = Operations.entersViaEt(id) ? "Freighter, GW/TW and Robot cards enter the map only via ET production (1A2a)."
                        : contract && cp0.contract != null && cp0.contract.id.equals(id) && cp0.contract.isDefault() ? "A default contract can never be boosted again." : null;
                v.hand.add(new HandCard(i, id, name, deck, contract, mass, boost, sell));
            }
        }
        v.pending = Pendings.of(g);
        for (int i = 0; i < g.players.size(); i++) {
            v.scores.add(Events.score(g, i));
            Player p = g.players.get(i);
            Map<String, StackView> sv = new LinkedHashMap<>();
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null) continue;
                String node = StateOps.stackNode(p, k);
                Cards.Analysis an = Cards.analyze(s.cards, map.zoneOf(node));
                List<String> status = new ArrayList<>();
                List<Boolean> ok = new ArrayList<>();
                for (int c = 0; c < s.cards.size(); c++) {
                    String st = Cards.statusText(an, c);
                    status.add(st);
                    ok.add(st.equals("Operational"));
                }
                Load load = null;
                if (k.equals("freighter") && FreighterStack.indexOfCard(s.cards) >= 0) load = new Load(FreighterStack.loadLimit(s.cards), FreighterStack.load(s), FreighterStack.factoryOnly(s.cards));
                sv.put(k, new StackView(status, ok, an.therms, k.equals("freighter") ? Math.max(1, StateOps.cargoMass(p, k)) : StateOps.cargoMass(p, k), node, load));
            }
            v.stacks.add(sv);
            v.powersat.add(StateOps.hasPowersat(g, p));
            v.players.add(new PlayerView(StateOps.activePrivileges(g, p), StateOps.privilegeLock(g, p), StateOps.academiaExempt(g, p), Colonists.count(p), Colonists.limit(g, p),
                    BernalStack.homeKey(p), StateOps.bankNode(p)));
        }
        for (int i = 0; i < g.players.size(); i++) {
            Map<String, String> blocks = new LinkedHashMap<>();
            for (String d : StateOps.patentDecks(g)) {
                String why = Operations.bidBlock(g, i, d);
                if (why != null) blocks.put(d, why);
            }
            v.bidBlocks.add(blocks);
        }
        if (Politics.active(g)) {
            List<Integer> cubes = new ArrayList<>();
            for (int i = 0; i < g.players.size(); i++) cubes.add(Politics.cubesInUse(g, i));
            Map<String, String> how = new LinkedHashMap<>();
            for (String id : Politics.activeLaws(g)) how.put(id, Politics.lawHow(g, g.current, id));
            List<String> lobbyable = new ArrayList<>();
            for (String id : Politics.ids()) if (Politics.lobbyBlock(g, g.current, id) == null) lobbyable.add(id);
            v.politics = new PoliticsView(cubes, Politics.CUBES, Politics.activeLaws(g), Politics.fundraiseIncome(g, g.current), Politics.electable(g, g.current),
                    how, lobbyable.isEmpty() ? Politics.lobbyBlockAny(g, g.current) != null ? Politics.lobbyBlockAny(g, g.current) : "You have no delegate in an Ideology whose Law is not in force." : null, lobbyable,
                    Politics.treaty(g, g.current), Operations.researchGrants(g), Politics.lawInForce(g, g.current, "freedom"), baton(g),
                    Politics.solo(g), g.assembly != null && Boolean.TRUE.equals(g.assembly.intlAssist), Operations.launchContracts(g), Operations.subsidized(g));
        }
        if (g.contracts != null) v.contracts = contractsView(g);
        if (Augmentations.on(g) && g.gameOver == null) v.implant = Augmentations.view(g);
        if (g.isobank != null) v.isobank = Isobank.view(g);
        v.starship = Starship.view(g);
        { Player cp = g.players.get(g.current); v.finao = new FinaoView(Actions.finaoCost(g, cp), Actions.epicFinaoCost(g, cp), Actions.finaoUnit(g) + "s", Actions.finaoPurse(g, cp), Actions.finaoPurse(g, cp, true)); }
        if (g.spaceborn != null) {
            List<Boolean> union = new ArrayList<>(), beo = new ArrayList<>();
            for (Player q : g.players) { union.add(Colonists.isUnionMember(g, q)); beo.add(Colonists.beoSinceTurnStart(g, q)); }
            v.spaceborn = new SpacebornView(g.colonists.size(), g.spaceborn.size(), Colonists.isEmancipated(g), Boolean.TRUE.equals(g.unionDissolved), union, beo, Colonists.options(g, g.players.get(g.current)));
        }
        v.endTurnProblems = Events.endTurnProblems(g);
        v.nextPlayer = StateOps.nextPlayer(g);
        v.order = StateOps.order(g);
        v.season = StateOps.season(g);
        for (String spec : GameData.get().rules.spectralTypes.keySet()) v.stockPrices.put(spec, StateOps.stockPrice(g, spec));
        v.canTrade = Negotiation.canTrade(g);
        if (g.gameOver != null) return v;

        Player p = g.players.get(g.current);
        if (g.move != null) {
            v.moveOptions = Movement.options(g);
            v.canEnd = Movement.canEnd(g);
            v.thrusterAlive = Movement.thrusterAlive(g);
        } else {
            if (p.stacks.rocket != null) {
                v.thrustOptions = Movement.thrustOptions(g, null);
                v.engines = Movement.engines(g);
                v.jettisonToLighterClass = FuelTrack.jettisonToLighterClass(p.stacks.rocket.fuel);
            }
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (bs == null) continue;
                if (v.bernals == null) v.bernals = new LinkedHashMap<>();
                v.bernals.put(bk, new BernalView(Movement.thrustOptions(g, null, bk), Movement.engines(g, bk), FuelTrack.jettisonToLighterClass(bs.fuel)));
            }
            if (p.stacks.freighter != null) v.freighterPlan = Movement.freighterPlan(g, null);
        }
        v.refuelOptions = Operations.refuelOptions(g);
        v.prospectOptions = Operations.prospectOptions(g);
        for (Operations.ProspectOpt o : v.prospectOptions) {
            Map<String, ProspectTarget> info = new LinkedHashMap<>();
            for (String id : o.targets) {
                info.put(id, new ProspectTarget(Operations.sizeRollMod(g, p, o.node, id, o.raygun), Operations.siteWater(g, p, id), Operations.isLuna(id)));
            }
            v.prospectTargets.add(info);
        }
        v.industrializeOptions = Operations.industrializeOptions(g);
        v.mineRevivalOptions = Operations.mineRevivalOptions(g);
        v.promoteOptions = Promotion.options(g);
        v.etOptions = Operations.etOptions(g);
        if (StateOps.hasModule(g, "m1")) {
            v.epicOptions = Elevators.options(g);
            v.futures = Futures.views(g);
            if (Futures.enabled(g)) {
                v.futureEffects = new ArrayList<>();
                for (Player q : g.players) v.futureEffects.add(Futures.effectLines(g, q));
                v.futureKeys = new ArrayList<>();
                for (String k : List.of("freeMarketAny", "freeHomestead", "freeInspirationHomestead")) if (Futures.has(g, p, k)) v.futureKeys.add(k);
            }
            v.elevators = Elevators.built(g, p);
        }
        if (StateOps.hasModule(g, "m2")) {
            v.anchorOptions = new ArrayList<>();
            for (String bk : BernalStack.KEYS) if (p.stacks.get(bk) != null) v.anchorOptions.add(BernalStack.anchorOpt(g, p, bk, false));
            v.ascentOptions = BernalStack.ascentOptions(g, p);
            v.dirtsides = BernalStack.dirtsides(g);
            v.homeBernal = BernalStack.homeKey(p);
            v.colonistCount = new int[] {Colonists.count(p), Colonists.limit(g, p)};
            v.bernalAbilities = BernalAbilities.lines(g, p);
            if (StateOps.hasModule(g, "m1")) v.nanofactureOptions = Nanofacture.options(g);
            v.abilityKeys = new ArrayList<>();
            for (Player q : g.players) v.abilityKeys.add(BernalAbilities.activeKeys(g, q));
            v.homestead = Colonists.homesteadInfo(g, p);
            v.boostFactor = Operations.boostFactor(g, p);
            v.colonistFreeUnused = new ArrayList<>();
            for (Colonists.Held h : Colonists.inPlay(p)) {
                String pro = Cards.stats(h.card()).profession;
                if (("prospector".equals(pro) || "industrialist".equals(pro)) && Colonists.freeUnused(g, p, StateOps.stackNode(p, h.key()), pro) != null
                        && (g.turn.colonistFree == null || !g.turn.colonistFree.contains(h.card().uid))) v.colonistFreeUnused.add(h.card().uid);
            }
        }
        v.deliveryOptions = Operations.deliveryOptions(g);
        if (Operations.solitaire(g)) {
            v.research = new java.util.LinkedHashMap<>();
            for (String d : StateOps.patentDecks(g)) v.research.put(d, Operations.researchOffer(g, d));
        }
        if (QuickStart.DRAFT.equals(g.quickStart)) {
            v.draftBlocks = new LinkedHashMap<>();
            for (String d : StateOps.patentDecks(g)) {
                String why = QuickStart.draftBlock(g, g.current, d);
                if (why != null) v.draftBlocks.put(d, why);
            }
        } else if (QuickStart.BONUS.equals(g.quickStart)) {
            v.sellBlocks = new ArrayList<>();
            for (int i = 0; i < p.hand.size(); i++) v.sellBlocks.add(QuickStart.sellBlock(g, i));
        }
        v.dirtRefuel = Actions.dirtRefuelInfo(g);
        v.murderOptions = Actions.murderOptions(g);
        // I3b: Black-Side cards in any of the player's stacks in the Bank (LEO), keyed "stack:index".
        for (String k : StateOps.STACKS) {
            if (p.stacks.get(k) == null || !StateOps.atBank(p, StateOps.stackNode(p, k))) continue;
            List<CardInst> cards = p.stacks.get(k).cards;
            for (int i = 0; i < cards.size(); i++) {
                Integer price = Operations.blackSalePrice(g, cards.get(i));
                if (price != null) v.blackSalePrices.put(k + ":" + i, price);
            }
        }
        if (StateOps.hasModule(g, "m1") && MobileFactory.active(g, p)) {
            v.mobileCubes = MobileFactory.cubes(g, p);
            v.swapTargets = MobileFactory.swapTargets(g, p);
        }
        v.opAvailability(g, p);
        v.freeActions(g, p, map);
        if (v.futureKeys != null && StateOps.hasModule(g, "m2")) {
            boolean hs = !v.homestead.cards.isEmpty() && !v.homestead.sites.isEmpty() && !v.homestead.colonists.isEmpty();
            String busy = g.move != null ? "Not during movement." : g.pending != null ? "Resolve the pending decision." : null;
            if (Futures.has(g, p, "freeHomestead")) {
                String why = busy != null ? busy : Futures.freeHomesteadBlock(g);
                if (why == null && !hs) why = "Needs a Black-Side card in your Bank, one of your Factories without a Colony and a Colonist to give up.";
                v.free.put("futureHomestead", new Avail(why == null, why));
            }
            if (Futures.has(g, p, "freeInspirationHomestead")) {
                String why = busy != null ? busy : Futures.setiBlock(g);
                if (why == null && !hs) why = "Needs a Black-Side card in your Bank, one of your Factories without a Colony and a Colonist to give up.";
                v.free.put("seti", new Avail(why == null, why));
            }
        }
        if (StateOps.hasModule(g, "m1")) {
            String why = MobileFactory.swapProblem(g, p);
            v.free.put("swapBigCube", new Avail(why == null, why));
            v.free.put("elevatorTransfer", new Avail(!v.elevators.isEmpty(), "No Space Elevator is built yet (1B9)."));
        }
        return v;
    }

    /** The nine Operations with the reason when one is not possible (I1-I9). */
    private void opAvailability(GameState g, Player p) {
        String busy = g.move != null ? "Not during movement." : (g.pending != null ? "Resolve the pending decision." : null);
        if (busy == null && g.turn.op != null) busy = "You already performed an Operation this turn (D1b).";
        if (Politics.active(g)) op("fundraise", true, null, busy);
        else op("income", true, null, busy);
        op("auction", Operations.canBid(g, p.idx), "Academia hand limit: discard down to 3 cards first.", busy);
        op("freeMarket", !p.hand.isEmpty() || !blackSalePrices.isEmpty(), "Nothing to sell (Hand empty, no Black-Side card in LEO).", busy);
        boolean boostable = p.hand.stream().anyMatch(id -> !Operations.entersViaEt(id));
        String boostBusy = Operations.launchContracts(g) ? (g.move != null ? "Not during movement." : (g.pending != null ? "Resolve the pending decision." : null)) : busy; // Launch Contracts: a free action (4G3c)
        op("boost", boostable, p.hand.isEmpty() ? "No cards in Hand." : "Freighter and GW/TW cards enter the map only via ET production (1A2a).", boostBusy);
        boolean treaty = Politics.treaty(g, p.idx);
        op("refuel", !refuelOptions.isEmpty(), "Needs an Operational ISRU card on a Site with enough Hydration, a Factory (yours, or an opponent’s " + (treaty ? "under the Freedom To Roam Treaty" : "with permission or a hijack") + "), or an Air-Eater on an Aerobrake.", busy);
        op("prospect", !prospectOptions.isEmpty(), "Needs an Operational ISRU card on (or a raygun next to) an unclaimed Site with Hydration ≥ ISRU.", busy);
        op("industrialize", !industrializeOptions.isEmpty(), "Needs an Operational robonaut + refinery on your unindustrialized Claim.", busy);
        op("etProduction", etOptions.stream().anyMatch(o -> !o.cards.isEmpty() || !o.stackCards.isEmpty()), "Needs a Factory (yours, or an opponent’s " + (treaty ? "under the Freedom To Roam Treaty" : "with permission or a hijack") + ") and a card of its spectral type (in the Hand or in one of your stacks).", busy);
        op("delivery", deliveryOptions.stream().anyMatch(o -> o.affordable),
                StateOps.hasModule(g, "m1") ? Operations.DELIVERY_NOT_USED : "Needs a Black-Side card and enough FTs in a stack at a Factory.", busy);
        // A card Operation is offered only while the player has that card in play.
        if (hasAbility(p, "mineRevival") || Colonists.has(g, p, "zombieClaim")) op("mineRevival", !mineRevivalOptions.isEmpty(), "Needs an Operational Termite Nest or a promoted Zombie Wanderers on a Busted Site of Size 2+.", busy);
        // Promotion (1A5) exists only in a Module 1 game.
        boolean future = futures != null && futures.stream().anyMatch(f -> f.ok && !f.done);
        if (StateOps.hasModule(g, "m1")) op("epicHazard", !epicOptions.isEmpty() || future, "Needs a Factory at one end of a Space Elevator's two Spaces and your cube (Factory, Freighter or Mobile Factory) at the other (1A6, 1B9).", busy);
        if (StateOps.hasModule(g, "m1") && StateOps.hasModule(g, "m2")) {
            String np = Nanofacture.problem(g, p);
            op("nanofacture", nanofactureOptions != null && !nanofactureOptions.isEmpty(), np != null ? np : "Needs an Operational robonaut and refinery with their supports in a stack at your Anchored Bernal (not the Home Bernal) (1A7).", busy);
        }
        if (StateOps.hasModule(g, "m2")) {
            op("anchor", anchorOptions.stream().anyMatch(o -> o.ok), "Needs an Operational Bernal in a Home Orbit, or Adjacent to a Factory that is not a Dirtside already (2A5).", busy);
            op("dirtsideAscent", !ascentOptions.isEmpty(), "Needs a stack of yours on a Dirtside Site of your Anchored Bernal (2A7f).", busy);
            op("homestead", !homestead.cards.isEmpty() && !homestead.sites.isEmpty() && !homestead.colonists.isEmpty(), "Needs a Black-Side card in your Bank, one of your Factories without a Colony and a Colonist to give up (2A4).", busy);
        }
        if (g.war != null) { // War of Independence: no Earth Operations; homesteading for Independents only
            for (String id : List.of("income", "fundraise", "freeMarket", "boost", "delivery")) if (ops.containsKey(id)) ops.put(id, new Avail(false, War.earthBlock(g, id.equals("fundraise") ? "Fundraise" : id.equals("freeMarket") ? "Free Market" : id.substring(0, 1).toUpperCase() + id.substring(1))));
            if (ops.containsKey("homestead") && !War.independent(g, p.idx)) ops.put("homestead", new Avail(false, "During the War of Independence only Independents may homestead."));
        }
        if (implant != null) op("implant", implant.ok(), implant.block(), busy);
        if (StateOps.hasModule(g, "m1") || StateOps.hasModule(g, "m2")) op("promote", !promoteOptions.isEmpty(), "Needs a Freighter or GW thruster on its Black-Side at a matching promotion Colony (1A5).", busy);
    }

    private static boolean hasAbility(Player p, String key) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (Cards.stats(c).ab(key)) return true;
        }
        return false;
    }

    private void op(String id, boolean ok, String why, String busy) {
        ops.put(id, new Avail(ok && busy == null, busy != null ? busy : (ok ? null : why)));
    }

    /** Contextual free actions (G) and why they are not possible. */
    private void freeActions(GameState g, Player p, GameMap map) {
        free.put("dirtRefuel", new Avail(dirtRefuel.ok, dirtRefuel.reason));
        if (StateOps.privilegeActive(g, p, "mooncable")) {
            boolean ok = !g.turn.mooncable && p.stacks.rocket != null && map.leo.equals(p.stacks.rocket.node);
            free.put("mooncable", new Avail(ok, "Rocket must be in LEO; once per turn."));
        }
        StateOps.CrewLoc crew = StateOps.crewLocation(g, p);
        String zone = crew != null ? map.zoneOf(crew.node()) : null;
        boolean gloryOk = crew != null && crew.node().equals(g.turn.gloryEligible) && Boolean.TRUE.equals(g.glory.get(zone));
        free.put("loadGlory", new Avail(gloryOk, "Land your Crew on a Site no Human visited, in a zone whose glory is still on the map."));
        Site site = crew != null ? g.sites.get(crew.node()) : null;
        // G3a: the Human decommissioned to found the Colony is the Crew or (Module 2) a Human Colonist on the Factory.
        boolean colonyOk = crew != null && Actions.colonySiteOk(g, p, crew.node()) || !Actions.colonyColonists(g, p).isEmpty();
        free.put("buildColony", new Avail(colonyOk, "Your Crew or a Human Colonist must be at your Factory without a Colony."));
        if (!StateOps.canFelony(g, p) && crew != null && Futures.manifestDestiny(g, p, crew.node())) { // Manifest Destiny (1D1c): a Future of yours names this Site
            boolean cj = site != null && site.claim != null && site.claim != p.idx && !site.factory;
            free.put("claimJump", new Avail(cj, "Your Crew must be on an opponent's unindustrialized Claim (Manifest Destiny: your Future names this Site)."));
        }
        if (StateOps.canFelony(g, p)) {
            boolean cj = site != null && site.claim != null && site.claim != p.idx && !site.factory;
            free.put("claimJump", new Avail(cj, "Your Crew must be on an opponent's unindustrialized Claim."));
            boolean mo = murderOptions.stream().anyMatch(o -> o.ok);
            free.put("murder", new Avail(mo && !g.turn.murder, g.turn.murder ? "Already used this Turn." : "No Crew outside LEO you could decommission."));
        } else if (Contracts.murderAllowed(g, p)) { // Rescue Team: Murder/Suicide without the Felonious privilege
            boolean mo = murderOptions.stream().anyMatch(o -> o.ok);
            free.put("murder", new Avail(mo && !g.turn.murder, g.turn.murder ? "Already used this Turn." : "No Crew outside LEO you could decommission."));
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null && s.glitch) free.put("glitchRepair:" + k, new Avail(true, null));
        }
        if (StateOps.hasModule(g, "m2")) {
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (BernalStack.isAnchored(bs)) free.put("unanchor:" + bk, new Avail(true, null));
            }
            boolean hasB = p.hand.stream().anyMatch(id -> "bernal".equals(GameData.get().cards.deckOf(id)));
            String why = !BernalStack.hasHome(p) ? "Needs an Anchored Home Bernal (2A7c)." : !hasB ? "No Bernal card in your Hand." : p.aquas < BernalStack.BUILD_COST ? "Costs " + BernalStack.BUILD_COST + " Aquas." : BernalStack.freeFigures(p).isEmpty() ? "Both Bernal Figures are on the map." : null;
            free.put("buildBernal", new Avail(why == null, why));
        }
        if (hasAbility(p, "jellybots")) {
            boolean jb = g.move == null && g.pending == null && industrializeOptions.stream().anyMatch(o -> Boolean.TRUE.equals(o.free));
            free.put("jellybots", new Avail(jb, "Needs an Operational Solid Flame and an Operational robonaut + refinery on your unindustrialized Claim on that Space."));
        }
    }
}
