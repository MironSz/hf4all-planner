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
        for (GameMap.Node n : map.sites()) {
            if (n.water <= 0 || Operations.isLuna(n.id)) continue;
            for (String a : map.adj(n.id)) {
                GameMap.Node A = map.node(a);
                if (A != null && !A.isSite() && A.land == 0 && A.haz == null && !"radhaz".equals(A.t) && !"decorative".equals(A.t) && !BernalStack.isHomeOrbit(a)
                        && map.zonesFromEarth(a) == 0) { site = n.id; anchorage = a; break; }
            }
            if (site != null) break;
        }
        if (site == null) for (GameMap.Node n : map.sites()) { // any zone when the map has no inner one
            if (n.water <= 0 || Operations.isLuna(n.id)) continue;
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
        String bernal = g.decks.get("bernal").stream().filter(id -> !id.equals(homeCard)).findFirst().orElseThrow();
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

    @Test
    void aThriftyRocketLoadsFliesAndUnloadsTheSecondBernal() {
        Setup st = setup();
        List<String> kit = carrierKit(st);
        assertNotNull(kit, "a thruster of at most 2 fuel per Burn that carries the second Bernal");
        rocket(st, kit);
        GameState g = st.g();
        int me = st.me();
        Player p = g.players.get(me);
        assertEquals(List.of("aboard", "atAnchorage", "anchored"), st.goal().stagesLeft(g, me));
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
        assertEquals(List.of("atAnchorage", "anchored"), st.goal().stagesLeft(g, me));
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
        assertEquals(List.of("anchored"), st.goal().stagesLeft(after, me));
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
}
