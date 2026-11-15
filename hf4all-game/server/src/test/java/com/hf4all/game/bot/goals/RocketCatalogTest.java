package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rocket catalog (the user's rule of 2026-11-06): the whole of each deck in order, the ships it could build, the cards many ships share. */
class RocketCatalogTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.GoodRocket.legacyShip(BotParams.defaults()); // SQ-11: tests of the old ship view (no Q)

    private record Setup(GoodRocketGoal ship, StrongEngineGoal strong) {}

    private static Setup setup() {
        GoodRocketGoal ship = new GoodRocketGoal(PARAMS);
        StrongEngineGoal strong = new StrongEngineGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), ship, strong));
        return new Setup(ship, strong);
    }

    private static String named(GameState g, String deck, String name) {
        for (String id : g.decks.get(deck)) if (Cards.sideStats(id, "w").name.equals(name)) return id;
        throw new AssertionError(name + " is not in the " + deck + " deck");
    }

    @Test
    void everyDeckIsListedInOrderAndDeeperCardsCostMore() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<RocketCatalog.Reach> cards = RocketCatalog.cards(s.ship(), g, me, PARAMS);
        Currency cur = new Currency(PARAMS);
        for (String deck : List.of("thruster", "generator", "reactor", "radiator")) {
            List<String> d = g.decks.get(deck);
            List<RocketCatalog.Reach> listed = cards.stream().filter(r -> r.deck().equals(deck) && "w".equals(r.side())).toList();
            assertEquals(d.size(), listed.size(), deck + ": the whole deck");
            for (int k = 0; k < d.size(); k++) {
                RocketCatalog.Reach r = listed.get(k);
                assertEquals(d.get(k), r.cardId());
                assertEquals(k, r.depth());
                assertEquals(k == 0 ? RocketCatalog.Where.TOP : RocketCatalog.Where.DECK, r.where());
                assertEquals(cur.turns(1) + cur.aquas(PARAMS.research.assumedCost) + k * cur.turns(PARAMS.rocketCatalog.cycleTurns), r.cost(), 1e-9);
            }
        }
        assertTrue(cards.stream().noneMatch(r -> "gw".equals(r.deck())), "a GW card only by its Black-Side, and no Factory of ours makes one");
    }

    @Test
    void anOwnedCardCostsNothingAndKeepsItsPlace() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String id = g.decks.get("thruster").remove(2);
        g.players.get(me).hand.add(id);
        List<RocketCatalog.Reach> cards = RocketCatalog.cards(s.ship(), g, me, PARAMS);
        RocketCatalog.Reach r = cards.stream().filter(x -> x.cardId().equals(id)).findFirst().orElseThrow();
        assertEquals(RocketCatalog.Where.HAND, r.where());
        assertEquals(0, r.cost(), 1e-9);
        assertEquals(1, cards.stream().filter(x -> x.cardId().equals(id)).count());
    }

    @Test
    void aBlackSideWhereAFactoryOfOursMakesIt() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String gw = g.decks.get("gw").get(0);
        String spec = GameData.get().cards.def(gw).b.spec;
        String site = GameData.get().map.nodes().keySet().stream().filter(id -> GameData.get().map.isSite(id) && spec.equals(GameData.get().map.node(id).spec)).findFirst().orElseThrow();
        Site st = StateOps.site(g, site);
        st.claim = me;
        st.factory = true;
        Currency cur = new Currency(PARAMS);
        RocketCatalog.Reach r = RocketCatalog.cards(s.ship(), g, me, PARAMS).stream().filter(x -> x.cardId().equals(gw)).findFirst().orElseThrow();
        assertEquals("b", r.side());
        assertEquals(cur.turns(1) + cur.aquas(PARAMS.research.assumedCost) + cur.turns(PARAMS.rocketCatalog.etTurns), r.cost(), 1e-9);
        st.factory = false; // only a Claim: industrialized first
        r = RocketCatalog.cards(s.ship(), g, me, PARAMS).stream().filter(x -> x.cardId().equals(gw)).findFirst().orElseThrow();
        assertEquals(cur.turns(1) + cur.aquas(PARAMS.research.assumedCost) + cur.turns(PARAMS.rocketCatalog.etTurns + PARAMS.rocketCatalog.industrializeTurns), r.cost(), 1e-9);
    }

    @Test
    void oneCopyOfTheGameReadsTheSameEnginesAsAFreshOneEachTime() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        GameState copy = Sim.asCurrent(g, me);
        List<String> thrusters = g.decks.get("thruster");
        for (int i = 0; i < 4; i++) {
            List<CardInst> kit = new ArrayList<>(List.of(CardInst.patent(thrusters.get(i), "w", 870000 + i)));
            for (String d : List.of("generator", "reactor", "radiator")) kit.add(CardInst.patent(g.decks.get(d).get(i), "w", 871000 + i));
            List<RocketKit.EngineInfo> fresh = RocketKit.enginesOf(g, me, kit), reused = RocketKit.enginesOn(copy, me, kit, true);
            assertEquals(fresh.size(), reused.size());
            for (int j = 0; j < fresh.size(); j++) {
                assertEquals(fresh.get(j).net(), reused.get(j).net());
                assertEquals(fresh.get(j).fuelPerBurn(), reused.get(j).fuelPerBurn(), 1e-9);
                assertEquals(fresh.get(j).dry(), reused.get(j).dry());
            }
        }
    }

    /** Card {@code name} (either side) of {@code deck}, out of every Hand, at {@code depth} of its deck. */
    private static String place(GameState g, String deck, String name, int depth) {
        String id = GameData.get().cards.deck(deck).stream().filter(c -> Cards.sideStats(c.id, "w").name.equals(name) || (c.b != null && Cards.sideStats(c.id, "b").name.equals(name))).findFirst().orElseThrow().id;
        g.decks.get(deck).remove(id);
        g.players.forEach(p -> p.hand.remove(id));
        g.decks.get(deck).add(depth, id);
        return id;
    }

    /** A Factory of ours where the Black-Side of {@code id} is made (a Site of its type without a Powersat push). */
    private static void factoryFor(GameState g, int me, String id) {
        String spec = GameData.get().cards.def(id).b.spec;
        String site = GameData.get().map.nodes().keySet().stream().filter(n -> GameData.get().map.isSite(n) && spec.equals(GameData.get().map.node(n).spec) && !GameData.get().map.node(n).push).findFirst().orElseThrow();
        Site st = StateOps.site(g, site);
        st.claim = me;
        st.factory = true;
    }

    @Test
    void aDeepChainOfModifiersIsFoundPastTheCheapestProviders() {
        // Dumbo's reactor Project Valkyrie [b] (+8, fuel x0.25) needs an exotic reactor (Macron Blowpipe Fusion [b] needs a pulsed generator in
        // turn: MHD Open-Cycle [b], which takes the burst reactor Valkyrie). The supports that serve only Valkyrie count no modifiers (J5d).
        // The cheapest providers alone never reach this ship: net 6 + 8 at 5 x 0.25 fuel.
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String dumbo = place(g, "thruster", "Dumbo", 0);
        String valkyrie = place(g, "reactor", "Project Valkyrie", 4);
        String macron = place(g, "reactor", "Macron Blowpipe Fusion", 7);
        String mhd = place(g, "generator", "MHD Open-Cycle", 6);
        for (String id : List.of(valkyrie, macron, mhd)) factoryFor(g, me, id);
        List<RocketCatalog.Ship> ships = RocketCatalog.ships(s.ship(), g, me, PARAMS);
        RocketCatalog.Ship deep = ships.stream().filter(sh -> sh.thrusterId().equals(dumbo) && "w".equals(sh.cards().get(0).side())
                && sh.cards().stream().anyMatch(r -> r.cardId().equals(valkyrie) && "b".equals(r.side()))).findFirst().orElse(null);
        assertNotNull(deep, "ships of Dumbo: " + ships.stream().filter(sh -> sh.thrusterId().equals(dumbo)).map(sh -> sh.cards().stream().map(r -> Cards.sideStats(r.cardId(), r.side()).name).toList()).toList());
        RocketKit.EngineInfo e = deep.options().stream().filter(x -> x.engine().idx() == 1).findFirst().orElseThrow();
        assertEquals(1.25, e.fuelPerBurn(), 1e-9, "Valkyrie's x0.25 counts, the exotic reactor's (it serves a reactor) does not");
        assertTrue(e.net() >= 10, "net " + e.net());
    }

    @Test
    void anOwnedShipOfTheCatalogIsTheBestKitWhenEverySupportTogetherIsTooHeavy() {
        // Hall Effect with every reactor and radiator in the Hand: the kit of all the supports is far over Dry Mass 23 and does not fly; the
        // catalog's Hall Effect + Photon Tether Rectenna does, and the goal's best kit is it, not the Crew's engine.
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<String> hand = g.players.get(me).hand;
        hand.add(place(g, "thruster", "Hall Effect", 0));
        hand.add(place(g, "generator", "Photon Tether Rectenna", 0));
        for (String d : List.of("reactor", "radiator")) { hand.addAll(g.decks.get(d)); g.decks.get(d).clear(); }
        for (String id : hand) g.decks.values().forEach(deck -> deck.remove(id));
        GoodRocketGoal.Kit k = s.ship().bestKit(g, me, List.of());
        assertNotNull(k);
        assertNotNull(k.thrusterId(), "a thruster's kit, not the Crew's engine: " + k);
        assertEquals("Hall Effect", Cards.sideStats(k.thrusterId(), "w").name);
        assertTrue(k.cards().size() <= 1 + 5, k.cards().toString());
    }

    @Test
    void everyShipFliesOnItsThrusterWithOperationalSupports() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        long t0 = System.nanoTime();
        List<RocketCatalog.Ship> ships = RocketCatalog.ships(s.ship(), g, me, PARAMS);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertFalse(ships.isEmpty());
        assertTrue(ships.size() <= PARAMS.rocketCatalog.exact, "the engines of at most `exact` ships are read");
        assertTrue(ms < 5000, "built in " + ms + " ms");
        for (RocketCatalog.Ship sh : ships) {
            assertTrue(sh.options().stream().anyMatch(e -> e.engine().idx() == 1 && e.net() >= 1), "the thruster flies");
            assertTrue(GoodRocketGoal.THRUSTERS.contains(sh.cards().get(0).deck()));
            for (int i = 1; i < sh.cards().size(); i++) assertTrue(GoodRocketGoal.SUPPORTS.contains(sh.cards().get(i).deck()));
            assertTrue(sh.cards().stream().allMatch(r -> r.depth() <= PARAMS.rocketCatalog.maxDepth));
        }
        RocketCatalog.ships(s.ship(), g, me, PARAMS);
        assertEquals(1, RocketCatalog.searches(s.ship().context()), "one search for the plan");
    }

    @Test
    void aCardInAStackAwayFromTheBankIsNotAtHand() {
        // Seed 61, P1: the Rocket at Ceres held a Black-Side thruster and the catalog paired it with a support at the Bank for 0 steps, so the
        // engine goals looked met and nothing asked for a real engine. The ships are assembled at the Bank: a card elsewhere is away.
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        com.hf4all.game.model.Player p = g.players.get(me);
        String hall = place(g, "thruster", "Hall Effect", 0);
        g.decks.get("thruster").remove(hall);
        p.hand.add(place(g, "generator", "Photon Tether Rectenna", 0));
        g.decks.values().forEach(d -> d.removeAll(p.hand));
        String bank = StateOps.bankNode(p);
        String far = GameData.get().map.nodes().keySet().stream().filter(n -> !n.equals(bank) && GameData.get().map.isSite(n)).findFirst().orElseThrow();
        com.hf4all.game.model.Stack r = com.hf4all.game.model.Stack.at(far);
        r.cards.add(CardInst.patent(hall, "w", 990001));
        p.stacks.rocket = r;
        RocketCatalog.Reach away = RocketCatalog.cards(s.ship(), g, me, PARAMS).stream().filter(x -> x.cardId().equals(hall)).findFirst().orElseThrow();
        assertEquals(RocketCatalog.Where.AWAY, away.where(), "the Rocket is out at " + far);
        assertTrue(RocketCatalog.ships(s.ship(), g, me, PARAMS).stream().noneMatch(sh -> sh.thrusterId().equals(hall)), "no ship of a card away");
        r.node = bank;
        Setup s2 = setup();
        RocketCatalog.Ship home = RocketCatalog.ships(s2.ship(), g, me, PARAMS).stream().filter(sh -> sh.thrusterId().equals(hall)).findFirst().orElse(null);
        assertNotNull(home, "the Rocket back at the Bank: its Hall Effect makes a ship");
        assertEquals(RocketCatalog.Where.STACK, home.cards().get(0).where());
    }

    @Test
    void aBlackSideInAStackNamesNoMaker() {
        String id = GameData.get().cards.deck("thruster").stream().filter(c -> c.b != null).findFirst().orElseThrow().id;
        String text = new RocketCatalog.Reach(id, "b", "thruster", RocketCatalog.Where.STACK, "rocket", 0, 0, null).text();
        assertTrue(text.endsWith("(Black-Side) in the rocket"), text);
        assertFalse(text.contains("?"), text);
    }

    @Test
    void theSearchRunsAgainOnlyWhenTheHandOrTheStacksGainACardOrLoseOneAShipUses() {
        // The user's rule of 2026-11-08: no new search while the cards in the Hand and the stacks do not change in a way that matters.
        GoodRocketGoal ship = new GoodRocketGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        List<com.hf4all.game.bot.Goal> goals = List.of(new HomeBernalGoal(PARAMS), ship);
        planner.begin(goals);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<String> hand = g.players.get(me).hand;
        hand.add(place(g, "thruster", "Hall Effect", 0));
        hand.add(place(g, "generator", "Photon Tether Rectenna", 0));
        hand.addAll(g.decks.get("radiator")); // more radiators than the ships use
        g.decks.get("radiator").clear();
        java.util.function.IntSupplier plan = () -> {
            planner.begin(goals); // a new plan: the memo cleared, the catalog's search kept
            RocketCatalog.ships(ship, g, me, PARAMS);
            return RocketCatalog.searches(ship.context());
        };
        assertEquals(1, plan.getAsInt());
        assertEquals(1, plan.getAsInt(), "the same cards: no search");
        for (String d : List.of("thruster", "generator", "reactor")) g.players.get(1 - me).hand.add(g.decks.get(d).remove(0));
        assertEquals(1, plan.getAsInt(), "the decks moved: no search");
        String robonaut = g.decks.get("robonaut").remove(0);
        hand.add(robonaut);
        assertEquals(1, plan.getAsInt(), "a card of no rocket deck in the Hand: no search");
        hand.remove(robonaut);
        assertEquals(1, plan.getAsInt(), "and gone again: no search");
        hand.add(g.decks.get("reactor").remove(0));
        assertEquals(2, plan.getAsInt(), "a new support in the Hand: a search");
        List<RocketCatalog.Ship> ships = RocketCatalog.ships(ship, g, me, PARAMS);
        java.util.Set<String> used = new java.util.HashSet<>();
        for (RocketCatalog.Ship sh : ships) for (RocketCatalog.Reach r : sh.cards()) if (r.owned()) used.add(r.cardId());
        String unused = hand.stream().filter(id -> !used.contains(id) && GameData.get().cards.deckOf(id) != null && GoodRocketGoal.SUPPORTS.contains(GameData.get().cards.deckOf(id))).findFirst().orElseThrow(() -> new AssertionError("every Hand support is in a ship: " + used));
        hand.remove(unused);
        assertEquals(2, plan.getAsInt(), "a support no ship uses gone: no search");
        String rectenna = hand.stream().filter(id -> Cards.sideStats(id, "w").name.equals("Photon Tether Rectenna")).findFirst().orElseThrow();
        assertTrue(used.contains(rectenna), "a ship uses the Rectenna");
        hand.remove(rectenna);
        assertEquals(3, plan.getAsInt(), "a support a ship uses gone: a search");
        List<RocketCatalog.Ship> now = RocketCatalog.ships(ship, g, me, PARAMS);
        assertTrue(now.stream().allMatch(sh -> sh.cards().stream().noneMatch(r -> r.cardId().equals(rectenna))), "no ship of a card gone");
    }

    @Test
    void aStrongShipUnderTheTopIsATargetAndItsDeckIsCycled() {
        // Re Solar Moth flies alone; moved to depth 2 of its deck, two Turns of cycling away.
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<String> thrusters = g.decks.get("thruster");
        String moth = named(g, "thruster", "Re Solar Moth");
        thrusters.remove(moth);
        thrusters.add(2, moth);
        GoodRocketGoal.Target t = s.ship().targets(g, me).stream().filter(x -> x.plan() != null && x.thrusterId().equals(moth) && x.chain().isEmpty()).findFirst().orElse(null);
        assertNotNull(t, s.ship().targets(g, me).toString());
        Currency cur = new Currency(PARAMS);
        assertEquals(RocketCatalog.Where.DECK, t.plan().cards().get(0).where());
        double boost = cur.turns(1) + cur.aquas(Cards.sideStats(moth, "w").massOr0()) + PARAMS.goodRocket.handStep; // change 86
        assertEquals(cur.turns(1) + cur.aquas(PARAMS.research.assumedCost) + 2 * cur.turns(PARAMS.rocketCatalog.cycleTurns) + boost, t.cost(), 1e-9);
        // The best ships' next cards are asked for: the thruster deck is cycled for the Moth when its ship is among them.
        List<Boost> asks = RocketCatalog.asks(s.ship(), g, me, 99, java.util.Set.of("generator", "reactor", "radiator"), PARAMS);
        assertTrue(asks.stream().anyMatch(b -> AcquireCardLeaf.NAME.equals(b.to()) && "thruster".equals(b.params().get("deck"))), asks.toString());
        for (Boost b : asks) assertFalse(List.of("generator", "reactor", "radiator").contains(b.params().get("deck")), "a deck asked for already is not asked again");
    }

    @Test
    void noResearchIsAskedForACardOrShipWorthLessThanAskDrop() {
        // Change 209: the 0.05-0.13 asks of loop g25 (P0 Y34-Y42) cost planner trials and Turns for no better ship.
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        double now = s.ship().nowView(g, me);
        BotParams low = BotParams.GoodRocket.legacyShip(BotParams.defaults()), high = BotParams.GoodRocket.legacyShip(BotParams.defaults());
        low.rocketCatalog.askDrop = 0;
        high.rocketCatalog.askDrop = 1e6;
        assertFalse(RocketCatalog.asks(s.ship(), g, me, now, java.util.Set.of(), low).isEmpty(), "with no threshold the catalog asks");
        assertTrue(RocketCatalog.asks(s.ship(), g, me, now, java.util.Set.of(), high).isEmpty(), "nothing is worth a threshold above every gain");
    }

    @Test
    void theCatalogBringsTheRocketGoalCloser() {
        Setup s = setup();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        List<GoodRocketGoal.Target> all = s.ship().targets(g, me);
        assertTrue(all.stream().anyMatch(t -> t.plan() != null));
        double now = s.ship().nowView(g, me);
        double best = all.stream().mapToDouble(t -> t.gain(now)).max().orElseThrow();
        assertTrue(best > 0, "a ship gains");
        assertTrue(s.ship().raw(g, me) <= now - best + 1e-9, "at least the best expected gain");
        assertTrue(s.ship().raw(g, me) >= now - 2 * best - 1e-9, "at most twice it");
    }

    @Test
    void manyShipsThatGainBringTheGoalCloserButAtMostTwiceTheBestGain() {
        assertEquals(1.0, RocketCatalog.softDistance(2, List.of(1.0, 2.0, 3.0), 0), 1e-12, "the plain best at temperature 0");
        assertEquals(2 - 1 - 0.3 * Math.log(3), RocketCatalog.softDistance(2, List.of(1.0, 1.0, 1.0), 0.3), 1e-12);
        assertEquals(1.0, RocketCatalog.softDistance(2, List.of(1.0, 2.5, 2.0), 0.3), 1e-12, "ships no better than the current one add nothing");
        assertEquals(2.0, RocketCatalog.softDistance(2, List.of(2.0, 2.0, 2.0, 3.0), 0.3), 1e-12, "no ship gains: the current ship");
        java.util.List<Double> crowd = java.util.Collections.nCopies(20, 1.9);
        assertEquals(1.8, RocketCatalog.softDistance(2, crowd, 0.3), 1e-12, "a crowd of ships barely better gains at most twice their gain");
    }

    /** A catalog target of these cards (all on top of their decks) at this distance. */
    private static GoodRocketGoal.Target ship(double distance, String... ids) {
        List<RocketCatalog.Reach> cards = new ArrayList<>();
        for (String id : ids) cards.add(new RocketCatalog.Reach(id, "w", "thruster", RocketCatalog.Where.TOP, "thruster", 0, 0, null));
        double chance = Math.pow(PARAMS.rocketCatalog.pTop, ids.length);
        RocketCatalog.Priced p = new RocketCatalog.Priced(new RocketCatalog.Ship(cards, List.of(), 0), cards, 0, chance);
        return new GoodRocketGoal.Target(ids[0], false, false, List.of(), distance, 0, distance, "ship", p, chance);
    }

    /**
     * Change 206 (the user's rule of 2026-11-10): a deck card is never planned as certain. A ship of two deck tops counts its gain times both their
     * chances; held, the same ship counts in full - the research of one of its cards gains a share of the ship, not only the research it saves.
     */
    @Test
    void aShipOfDeckCardsCountsOnlyAsLikelyAsItsCards() {
        double now = 4, tau = PARAMS.rocketCatalog.softness, pt = PARAMS.rocketCatalog.pTop;
        GoodRocketGoal.Target two = ship(1.0, "A", "B");
        assertEquals(pt * pt, two.p(), 1e-12);
        assertEquals(now - pt * pt * 3, RocketCatalog.expected(now, List.of(two), tau), 1e-12, "the gain of 3 times the chance of both cards");
        assertTrue(RocketCatalog.expected(now, List.of(two), tau) > 1.0 + 1, "far from the ship it needs two cards for");
        double a = RocketCatalog.cardValue(List.of(two), "A", now, PARAMS);
        assertEquals(10 * (pt * pt * 3 - pt * 3), -a, 1e-9, "holding A: the ship as likely as B");
        GoodRocketGoal.Target deep = new GoodRocketGoal.Target("D", false, false, List.of(), 1.0, 0, 1.0, "deep", new RocketCatalog.Priced(two.plan().ship(),
                List.of(new RocketCatalog.Reach("D", "w", "thruster", RocketCatalog.Where.DECK, "thruster", 3, 0, null)), 0, pt * Math.pow(PARAMS.rocketCatalog.pDeep, 3)), pt * Math.pow(PARAMS.rocketCatalog.pDeep, 3));
        assertTrue(deep.gain(now) < ship(1.0, "D").gain(now), "a card three deep is less likely than a deck top");
    }

    /** Change 206: a support in many good ships (a strong modifier for every thruster that takes it) is worth more than a thruster in one. */
    @Test
    void aSupportManyShipsTakeOutweighsAThrusterOfOneShip() {
        double now = 4;
        List<GoodRocketGoal.Target> all = List.of(ship(1.5, "T1", "R"), ship(1.6, "T2", "R"), ship(1.7, "T3", "R"), ship(1.0, "T4", "G"));
        double r = RocketCatalog.cardValue(all, "R", now, PARAMS), t4 = RocketCatalog.cardValue(all, "T4", now, PARAMS);
        assertTrue(r > 0 && t4 > 0, r + " " + t4);
        assertTrue(r > RocketCatalog.cardValue(all, "T1", now, PARAMS), "the shared reactor above a thruster of one of its ships");
    }

    @Test
    void aCardManyGoodShipsShareIsWorthMore() {
        // A is in three good ships, B in one; C only in a ship worse than the current one.
        List<GoodRocketGoal.Target> all = List.of(ship(2.0, "A", "B"), ship(2.0, "A", "X"), ship(2.1, "A", "Y"), ship(2.0, "Z"), ship(6.0, "C"));
        double now = 4;
        double a = RocketCatalog.cardValue(all, "A", now, PARAMS), b = RocketCatalog.cardValue(all, "B", now, PARAMS), c = RocketCatalog.cardValue(all, "C", now, PARAMS);
        assertTrue(a > b && b > 0, a + " " + b);
        assertEquals(0, c, 1e-12, "a ship no better than the current one gives its card nothing");
        assertEquals(0, RocketCatalog.cardValue(all, "Q", now, PARAMS), 1e-12, "a card in no ship");
    }
}
