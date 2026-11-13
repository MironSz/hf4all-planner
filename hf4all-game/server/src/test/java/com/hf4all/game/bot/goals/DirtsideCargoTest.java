package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The user's rule of 2026-11-08 (change 76): the second Bernal is carried as the Rocket's Cargo, on an engine of at most 2 fuel per Burn,
 * never flown on its own triangle; without such an engine the goal asks good-rocket[fuel=2] and the Bernal waits at the Home Bernal.
 */
class DirtsideCargoTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private record Setup(GameState g, int me, DirtsideBernalGoal goal, GoalPlanner planner, String anchorage) {}

    private static CardInst take(GameState g, String id) {
        for (List<String> d : g.decks.values()) d.remove(id);
        return CardInst.patent(id, "w", Operations.newUid(g));
    }

    /** The Home Bernal at 91, a Factory of ours next to an anchorage, the second Bernal built at 91 with a generator that makes it Operational there. */
    private static Setup setup() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        HomeFixtures.anchorHome(g, me);
        Player p = g.players.get(me);
        p.hand.clear();
        p.aquas = 40;
        GameMap map = GameData.get().map;
        String site = null, anchorage = null;
        String homeCard0 = p.stacks.get(BernalStack.homeKey(p)).cards.get(BernalStack.indexOfCard(p.stacks.get(BernalStack.homeKey(p)).cards)).id;
        // Change 149: the second Bernal anchors only where it can be promoted - a Factory of ours of its dome's Site kind.
        java.util.function.Predicate<GameMap.Node> matches = n -> g.decks.get("bernal").stream().anyMatch(id -> !id.equals(homeCard0)
                && com.hf4all.game.engine.Promotion.colonyKind(com.hf4all.game.engine.Cards.sideStats(id, "w").dome, n) != null);
        for (GameMap.Node n : map.sites()) {
            if (n.water <= 0 || Operations.isLuna(n.id) || !matches.test(n)) continue;
            for (String a : map.adj(n.id)) {
                GameMap.Node A = map.node(a);
                if (A != null && !A.isSite() && A.land == 0 && A.haz == null && !"radhaz".equals(A.t) && !"decorative".equals(A.t) && !BernalStack.isHomeOrbit(a)
                        && map.zonesFromEarth(a) == 0) { site = n.id; anchorage = a; break; }
            }
            if (site != null) break;
        }
        if (site == null) for (GameMap.Node n : map.sites()) { // any zone when the map has no inner one
            if (n.water <= 0 || Operations.isLuna(n.id) || !matches.test(n)) continue;
            for (String a : map.adj(n.id)) {
                GameMap.Node A = map.node(a);
                if (A != null && !A.isSite() && A.land == 0 && A.haz == null && !"radhaz".equals(A.t) && !"decorative".equals(A.t) && !BernalStack.isHomeOrbit(a)) { site = n.id; anchorage = a; break; }
            }
            if (site != null) break;
        }
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
        String home = BernalStack.homeNode(p);
        String fig = BernalStack.freeFigures(p).get(0);
        Stack bs = Stack.at(home);
        String homeCard = p.stacks.get(BernalStack.homeKey(p)).cards.get(BernalStack.indexOfCard(p.stacks.get(BernalStack.homeKey(p)).cards)).id;
        final GameMap.Node siteNode = map.node(site);
        String bernal = g.decks.get("bernal").stream().filter(id -> !id.equals(homeCard)
                && com.hf4all.game.engine.Promotion.colonyKind(com.hf4all.game.engine.Cards.sideStats(id, "w").dome, siteNode) != null).findFirst().orElseThrow();
        bs.cards.add(take(g, bernal));
        p.stacks.set(fig, bs);
        DirtsideBernalGoal goal = new DirtsideBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        final String at = anchorage;
        if (!DirtsideBernalGoal.operationalAt(bs.cards, at)) {
            for (String deck : List.of("generator", "reactor", "radiator")) {
                if (DirtsideBernalGoal.operationalAt(bs.cards, at)) break;
                for (String id : new ArrayList<>(g.decks.get(deck))) {
                    List<CardInst> with = new ArrayList<>(bs.cards);
                    with.add(CardInst.patent(id, "w", 0));
                    if (DirtsideBernalGoal.operationalAt(with, at)) { bs.cards.add(take(g, id)); break; }
                }
            }
        }
        assertTrue(DirtsideBernalGoal.operationalAt(bs.cards, at), "the second Bernal is Operational on the anchorage " + at + ": " + bs.cards);
        return new Setup(g, me, goal, planner, at);
    }

    /** The Crew moved into a Rocket on the Home Bernal's Space with {@code cards}. */
    private static void rocket(Setup st, List<String> cards) {
        Player p = st.g().players.get(st.me());
        StateOps.CrewLoc loc = StateOps.crewLocation(st.g(), p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(BernalStack.homeNode(p));
        r.cards.add(crew);
        for (String id : cards) r.cards.add(take(st.g(), id));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
    }

    /** A thruster of the deck that flies the Crew's Rocket alone with fuel per Burn within or above 2 (the strongest such), or null. */
    private static String thruster(GameState g, int me, boolean thrifty) {
        String best = null;
        int bestNet = 0;
        Player p = g.players.get(me);
        for (String id : g.decks.get("thruster")) {
            List<CardInst> cards = new ArrayList<>(List.of(RocketKit.crewCard(p), CardInst.patent(id, "w", 0)));
            for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, BernalStack.homeNode(p))) {
                if (e.engine().idx() != 1) continue;
                boolean ok = thrifty ? e.fuelPerBurn() <= 2 : e.fuelPerBurn() > 2;
                if (ok && e.net() > bestNet) { best = id; bestNet = e.net(); }
            }
        }
        return best;
    }

    private static List<Boost> asks(Setup st) { return st.goal().boosts(st.g(), st.me(), st.planner().context()); }

    private static boolean has(List<Boost> bs, String note) { return bs.stream().anyMatch(b -> b.note() != null && b.note().startsWith(note)); }

    /** A thruster of the deck, alone or with one generator or reactor, on whose engines of at most 2 fuel per Burn the Crew's Rocket carries the second Bernal to the anchorage. */
    private static List<String> carrierKit(Setup st) {
        GameState g = st.g();
        int me = st.me();
        Player p = g.players.get(me);
        List<CardInst> bernal = BernalKit.bernalStack(p).cards;
        List<String> supports = new ArrayList<>();
        supports.add(null);
        for (String d : List.of("generator", "reactor")) supports.addAll(g.decks.get(d));
        for (String t : g.decks.get("thruster"))
            for (String sup : supports) {
                List<CardInst> kit = new ArrayList<>(List.of(RocketKit.crewCard(p), CardInst.patent(t, "w", 0)));
                if (sup != null) kit.add(CardInst.patent(sup, "w", 0));
                boolean thrifty = false;
                for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, kit, BernalStack.homeNode(p))) if (e.engine().idx() == 1 && e.fuelPerBurn() <= 2 && e.net() >= 3) thrifty = true;
                if (!thrifty) continue;
                GameState c = com.hf4all.game.bot.Sim.copy(g);
                Setup sc = new Setup(c, me, st.goal(), st.planner(), st.anchorage());
                rocket(sc, sup == null ? List.of(t) : List.of(t, sup));
                Player q = c.players.get(me);
                List<CardInst> all = new ArrayList<>(q.stacks.rocket.cards);
                all.addAll(bernal);
                RocketKit.Ship ship = st.goal().carrier(c, me, bernal);
                if (ship != null && st.goal().carry(c, me, ship, all) != null) return sup == null ? List.of(t) : List.of(t, sup);
            }
        return null;
    }

    /**
     * Change 149, the user's rules: the second Bernal anchors only where a Factory of ours promotes it; a top Bernal that matches a Factory of
     * ours is bought (researched, worth keeping in an auction) unless a second Bernal we can promote is ours already; a Hand Bernal no Factory
     * of ours promotes counts for nothing.
     */
    @Test
    void aBernalOurFactoryPromotesIsBoughtUnlessWeHoldOne() {
        Setup st = setup();
        GameState g = st.g();
        int me = st.me();
        Player p = g.players.get(me);
        Stack built = BernalKit.bernalStack(p);
        String promotes = built.cards.get(BernalStack.indexOfCard(built.cards)).id;
        p.stacks.set(BernalKit.keyOf(p, built), null);
        assertTrue(st.goal().promotable(g, me, promotes));
        String other = g.decks.get("bernal").stream().filter(id -> !st.goal().promotable(g, me, id)).findFirst().orElseThrow();
        g.decks.get("bernal").remove(other);
        p.hand.add(other);
        g.decks.get("bernal").add(0, promotes);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        DirtsideBernalGoal goal = new DirtsideBernalGoal(PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        assertEquals(-1, goal.handIndex(g, me), "the Hand Bernal no Factory of ours promotes counts for nothing");
        assertTrue(goal.active(g, me));
        if (Operations.limitBlock(p, "bernal") != null) { // the useless Bernal takes the room of the 2-Bernal limit (2A7c): it is sold first
            assertTrue(goal.boosts(g, me, planner.context()).stream().anyMatch(b -> "discard".equals(b.to()) && other.equals(b.params().get("card"))), "the useless Bernal sold");
            p.hand.remove(other);
        }
        assertTrue(goal.boosts(g, me, planner.context()).stream().anyMatch(b -> "acquire-card".equals(b.to()) && !"yes".equals(b.params().get("cycle"))), "the matching top is researched");
        assertEquals(50, goal.cardValue(g, me, promotes), 1e-9, "and worth keeping");
        assertEquals(0, goal.cardValue(g, me, other), 1e-9);
        g.decks.get("bernal").remove(promotes);
        p.hand.add(promotes);
        String second = g.decks.get("bernal").stream().filter(id -> goal.promotable(g, me, id)).findFirst().orElse(null);
        if (second != null) assertEquals(0, goal.cardValue(g, me, second), 1e-9, "not with a second Bernal we can promote in the Hand");
        assertTrue(goal.boosts(g, me, planner.context()).stream().noneMatch(b -> "acquire-card".equals(b.to())), "no research then");
    }

    @Test
    void aThriftyRocketLoadsFliesAndUnloadsTheSecondBernal() {
        Setup st = setup();
        st.g().config.modules = new ArrayList<>(st.g().config.modules);
        st.g().config.modules.remove("m4"); // the loop games' modules: the Lab promotion without Module 4's augmentations (4C7e)
        List<String> kit = carrierKit(st);
        assertNotNull(kit, "a thruster of at most 2 fuel per Burn that carries the second Bernal");
        rocket(st, kit);
        GameState g = st.g();
        int me = st.me();
        Player p = g.players.get(me);
        assertEquals(List.of("aboard", "atAnchorage", "anchored", "promoted"), st.goal().stagesLeft(g, me));
        List<Boost> asks = asks(st);
        assertTrue(has(asks, "load the second Bernal into the Rocket"), "the load: " + asks);
        assertFalse(asks.stream().anyMatch(b -> "transport".equals(b.to()) && "bernal".equals(b.params().get("cargo")) && !"rocket".equals(b.params().get("stack"))),
                "the Bernal never flies itself: " + asks);

        // loaded: the Bernal Stack leaves the map, its figure is free, the Rocket carries the cards
        String key = BernalKit.keyOf(p, BernalKit.bernalStack(p));
        Stack bs = p.stacks.get(key);
        p.stacks.rocket.cards.addAll(bs.cards);
        p.stacks.set(key, null);
        StateOps.syncRocketDry(p);
        assertTrue(DirtsideBernalGoal.aboard(p));
        assertEquals(List.of("atAnchorage", "anchored", "promoted"), st.goal().stagesLeft(g, me));
        asks = asks(st);
        assertTrue(asks.stream().anyMatch(b -> "transport".equals(b.to()) && "rocket".equals(b.params().get("stack"))), "the Rocket flies it: " + asks);

        // at the anchorage: unloaded into a free figure, which the transfer leaf creates
        p.stacks.rocket.node = st.anchorage();
        asks = asks(st);
        Boost unload = asks.stream().filter(b -> b.note() != null && b.note().startsWith("unload the second Bernal")).findFirst().orElse(null);
        assertNotNull(unload, "the unload: " + asks);
        TransferLeaf leaf = new TransferLeaf(unload.params(), PARAMS);
        List<MacroAction> props = leaf.propose(g, me, st.planner().context());
        assertEquals(1, props.size(), "the transfer into the free figure is proposed: " + unload.params());
        com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, me, PARAMS);
        assertTrue(props.get(0).run(sim), "the unload runs");
        GameState after = sim.state();
        Player q = after.players.get(me);
        Stack made = BernalKit.bernalStack(q);
        assertNotNull(made, "a Bernal Stack on the anchorage");
        assertEquals(st.anchorage(), made.node);
        assertTrue(BernalStack.anchorOpt(after, q, BernalKit.keyOf(q, made), false).ok, BernalStack.anchorOpt(after, q, BernalKit.keyOf(q, made), false).reason);
        assertEquals(List.of("anchored", "promoted"), st.goal().stagesLeft(after, me));
        anchoredAndPromoted(st, after, BernalKit.keyOf(q, made));
    }

    /**
     * Change 170 (loop g26-s87247 P1 Y76-Y77): the second Bernal unloaded on its anchorage is not a stuck stack, and its anchoring lowers the
     * distance (before, the anchored Bernal read as none at all: the distance went back to 5 and the anchoring was never chosen); once anchored
     * the goal asks the Colony on the Adjacent Factory of its dome, then the Lab promotion.
     */
    private static void anchoredAndPromoted(Setup st, GameState g, String key) {
        int me = st.me();
        DirtsideBernalGoal goal = st.goal();
        assertFalse(StuckShipGoal.stuck(g, me, st.planner().context(), key, PARAMS), "the second Bernal on its anchorage is not stuck");
        double before = goal.distance(g, me);
        com.hf4all.game.bot.goals.leaf.AnchorLeaf leaf = new com.hf4all.game.bot.goals.leaf.AnchorLeaf(com.hf4all.game.bot.goals.leaf.AnchorLeaf.args(key, st.anchorage()), PARAMS);
        List<MacroAction> props = leaf.propose(g, me, st.planner().context());
        assertEquals(1, props.size(), "the anchoring is proposed");
        com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, me, PARAMS);
        assertTrue(props.get(0).run(sim), "the anchoring runs");
        GameState after = sim.state();
        Player q = after.players.get(me);
        assertTrue(BernalStack.isAnchored(q.stacks.get(key)), "anchored");
        assertEquals(List.of("promoted"), goal.stagesLeft(after, me), "only the Lab left: the Factory next to it matches its dome");
        assertTrue(goal.distance(after, me) < before - 1e-9, "the anchoring lowers the distance: " + before + " -> " + goal.distance(after, me));
        assertTrue(goal.active(after, me), "the goal stays for the promotion");
        assertTrue(goal.importance(after, me) > 0);
        after.pending = null; // the exomigration's Colonist choice (2A6), the out-of-turn decider's
        List<String> sites = DirtsideBernalGoal.promotionSites(after, me, q.stacks.get(key));
        assertFalse(sites.isEmpty());
        List<Boost> asks = goal.boosts(after, me, st.planner().context());
        assertTrue(asks.stream().anyMatch(b -> "colony".equals(b.to()) && sites.get(0).equals(b.params().get("site"))), "a Colony on the Dirtside of its dome: " + asks);
        after.sites.get(sites.get(0)).colony = true;
        after.turn.op = null;
        asks = goal.boosts(after, me, st.planner().context());
        Boost promote = asks.stream().filter(b -> "promote".equals(b.to())).findFirst().orElse(null);
        assertNotNull(promote, "the Lab promotion: " + asks + " options " + com.hf4all.game.engine.Promotion.options(after).stream().map(o -> o.key + "/" + o.why + "/" + o.block).toList());
        List<MacroAction> pp = new com.hf4all.game.bot.goals.leaf.PromoteLeaf(promote.params(), PARAMS).propose(after, me, st.planner().context());
        assertEquals(1, pp.size());
        com.hf4all.game.bot.Simulator sim2 = new com.hf4all.game.bot.Simulator(after, me, PARAMS);
        assertTrue(pp.get(0).run(sim2), "the promotion runs");
        Stack lab = sim2.state().players.get(me).stacks.get(key);
        assertEquals("p", lab.cards.get(BernalStack.indexOfCard(lab.cards)).side, "a Lab");
        assertEquals(List.of(), goal.stagesLeft(sim2.state(), me));
        assertEquals(0, goal.distance(sim2.state(), me), 1e-9);
    }

    /**
     * Change 170 (loop g19-s95254 P1 Y62-Y84): the Home Bernal's ten spare supports went into the second Bernal (Dry Mass 22) and no thrifty
     * Rocket lifted it. A support it does not need on the anchorage keeps the stage at "supported" while it stands with the Home Bernal, and the
     * goal asks it back there; without it the stage is done.
     */
    @Test
    void aSpareSupportGoesBackToTheHomeBernal() {
        Setup st = setup();
        GameState g = st.g();
        int me = st.me();
        Player p = g.players.get(me);
        Stack bs = BernalKit.bernalStack(p);
        assertEquals("aboard", st.goal().stagesLeft(g, me).get(0), "Operational on the anchorage, nothing spare");
        String spare = null;
        for (String deck : List.of("radiator", "reactor", "generator")) {
            for (String id : g.decks.get(deck)) {
                List<CardInst> with = new ArrayList<>(bs.cards);
                with.add(CardInst.patent(id, "w", 0));
                if (DirtsideBernalGoal.operationalAt(with, st.anchorage())) { spare = id; break; }
            }
            if (spare != null) break;
        }
        assertNotNull(spare, "a support it does not need");
        CardInst extra = take(g, spare);
        bs.cards.add(extra);
        assertFalse(st.goal().lean(g, me, bs));
        assertEquals("supported", st.goal().stagesLeft(g, me).get(0), "a spare aboard: not ready to load");
        Boost back = asks(st).stream().filter(b -> b.note() != null && b.note().startsWith("the second Bernal's spare supports back")).findFirst().orElse(null);
        assertNotNull(back, "the spare asked back: " + asks(st));
        assertEquals(String.valueOf(extra.uid), back.params().get("cards"));
        assertEquals(BernalStack.homeKey(p), back.params().get("to"));
        double before = st.goal().distance(g, me);
        bs.cards.remove(extra);
        p.stacks.get(BernalStack.homeKey(p)).cards.add(extra);
        assertEquals("aboard", st.goal().stagesLeft(g, me).get(0));
        assertTrue(st.goal().distance(g, me) < before - 1e-9, "sending it back lowers the distance");
    }

    @Test
    void withoutAThriftyEngineTheBernalWaitsAndAsksForOne() {
        Setup st = setup();
        String t = thruster(st.g(), st.me(), false);
        assertNotNull(t, "a thruster of more than 2 fuel per Burn");
        rocket(st, List.of(t));
        // the Crew's own engine may be thrifty: the test needs a Rocket of only wasteful engines
        RocketKit.Ship ship = st.goal().carrier(st.g(), st.me(), BernalKit.bernalStack(st.g().players.get(st.me())).cards);
        org.junit.jupiter.api.Assumptions.assumeTrue(ship == null, "the Crew's own engine carries it: " + (ship == null ? null : ship.engine()));
        List<Boost> asks = asks(st);
        assertFalse(has(asks, "load the second Bernal"), "no load: " + asks);
        Boost ask = asks.stream().filter(b -> GoodRocketGoal.NAME.equals(b.to())).findFirst().orElse(null);
        assertNotNull(ask, "good-rocket asked: " + asks);
        assertEquals(Map.of("fuel", "2"), ask.params());
    }
    /**
     * Change 82: the supports that make the second Bernal Operational on an anchorage are a stage of their own ("supported"): moved in from
     * the Home Bernal they lower the distance (before, the ask scored nothing and seed 59 P0's second Bernal waited at home for 23 years).
     */
    @Test
    void theSupportsFromTheHomeBernalAreAStage() {
        Setup st = setup();
        GameState g = st.g();
        int me = st.me();
        Player p = g.players.get(me);
        Stack bs = BernalKit.bernalStack(p);
        Stack hs = p.stacks.get(BernalStack.homeKey(p));
        assertEquals(hs.node, bs.node, "the second Bernal stands at the Home Bernal");
        for (String deck : List.of("generator", "reactor", "radiator")) { // the Home Bernal Operational on its own cards, as in a game
            if (DirtsideBernalGoal.worksNow(hs.cards, hs.node)) break;
            for (String id : new ArrayList<>(g.decks.get(deck))) {
                List<CardInst> with = new ArrayList<>(hs.cards);
                with.add(CardInst.patent(id, "w", 0));
                if (DirtsideBernalGoal.worksNow(with, hs.node)) { hs.cards.add(take(g, id)); break; }
            }
        }
        assertTrue(DirtsideBernalGoal.worksNow(hs.cards, hs.node), "the Home Bernal works: " + hs.cards.stream().map(c -> c.id).toList());
        List<CardInst> own = new ArrayList<>(hs.cards);
        List<CardInst> supports = new ArrayList<>(bs.cards.stream().filter(c -> !BernalStack.isBernalCard(c)).toList());
        bs.cards.removeAll(supports);
        hs.cards.addAll(supports); // the supports wait in the Home Bernal
        assertEquals("supported", st.goal().stagesLeft(g, me).get(0), "bare, it needs its supports");
        double before = st.goal().distance(g, me);
        List<Boost> asks = asks(st);
        Boost b = asks.stream().filter(x -> x.note() != null && x.note().startsWith("supports from the Home Bernal")).findFirst().orElse(null);
        assertNotNull(b, "the supports are asked for: " + asks);
        List<String> uids = List.of(b.params().get("cards").split(","));
        for (CardInst c : supports) assertTrue(uids.contains(String.valueOf(c.uid)), c.id + " is asked for: " + uids);
        Stack after = Stack.at(hs.node);
        for (CardInst c : hs.cards) if (c.uid == null || !uids.contains(String.valueOf(c.uid))) after.cards.add(c);
        assertTrue(DirtsideBernalGoal.worksNow(after.cards, after.node), "the Home Bernal keeps what it needs: " + uids);
        hs.cards.removeAll(supports);
        bs.cards.addAll(supports);
        assertEquals("aboard", st.goal().stagesLeft(g, me).get(0), "Operational on the anchorage, it waits for the Rocket");
        assertTrue(st.goal().distance(g, me) < before - 1e-9, "the move scores: " + before + " -> " + st.goal().distance(g, me));
    }
}
