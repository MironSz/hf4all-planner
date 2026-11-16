package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FW-20b (g113 P0, FW-21 round, Y64): the GW deck cycled toward a card our Factory makes - the cycle's research puts a GW card no Factory
 * of ours makes into the Hand (a card to sell). The GW model read that card as "our GW" with no maker and closed the way: every cycle
 * step priced eta:gw -4.67. With it: the way is read from the deck as without the card.
 */
class GwCycleEtaTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState load() throws Exception {
        GameState g = Json.read(new String(GwCycleEtaTest.class.getClassLoader().getResourceAsStream("fixtures/gw-scn2c-y52.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 0;
        g.players.get(0).stacks.rocket.cards.removeIf(c -> Isotope.isGw(c)); // P0 without its GW: the deck's way
        return g;
    }

    @Test
    void aGwCardToSellInTheHandDoesNotCloseTheDecksWay() throws Exception {
        GameState g = load();
        int me = 0;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        // a card our Factory makes at the deck's bottom: the cycle's way is open
        String ours = null;
        for (int i = 100; i < 200 && ours == null; i++) {
            String id = "M1W" + i;
            if (Isotope.DECK.equals(com.hf4all.game.data.GameData.get().cards.deckOf(id)) && !g.decks.get(Isotope.DECK).contains(id)
                    && !GwRocketGoal.makers(g, me, id).isEmpty()) ours = id;
        }
        assertNotNull(ours, "a GW card a Factory of P0 makes");
        String o = ours;
        for (var p : g.players) { p.hand.remove(o); for (String k : List.of("rocket", "out1", "out2", "freighter")) { var st = p.stacks.get(k); if (st != null) st.cards.removeIf(x -> x.id.equals(o)); } }
        g.decks.get(Isotope.DECK).remove(o);
        g.decks.get(Isotope.DECK).add(o);
        GwProject.Eta before = gw.eta(g, me);
        assertTrue(before.open(), "the cycle's way: " + before.line());
        String dead = null;
        FactoryNetworkGoal.Assessment as = net.assess(g, me);
        String kitType = as.site() == null || as.site().node() == null ? null : com.hf4all.game.data.GameData.get().map.node(as.site().node()).spec;
        for (String id : g.decks.get(Isotope.DECK))
            if (GwRocketGoal.makers(g, me, id).isEmpty() && !gw.planTypes(g, me).contains(GwRocketGoal.blackSpec(id))
                    && !GwRocketGoal.blackSpec(id).equals(kitType)) { dead = id; break; }
        assertNotNull(dead, "a GW card P0 does not make");
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        c.decks.get(Isotope.DECK).remove(dead);
        c.players.get(me).hand.add(dead);
        GwProject.Eta after = gw.eta(c, me);
        assertFalse(after.why().contains("no maker Factory of ours") && !before.why().contains("no maker Factory of ours"),
                "the card to sell is not our GW: " + after.line() + " / without it: " + before.line());
        assertEquals(before.open(), after.open(), "the way as without the card: " + after.line() + " / " + before.line());
    }

    /**
     * FW-24 (g114 P1, FW-20c round, Y53-Y61): research is barred with 4+ patents in the Hand (I2a). The deck's way with a full Hand reads the
     * Operations that make room: one Turn more per card over the limit - a sale (or a boost) of a spare card is a step of the GW's way.
     */
    @Test
    void aFullHandCostsTheSalesBeforeTheResearch() throws Exception {
        GameState g = load();
        int me = 0;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        String ours = null;
        for (int i = 100; i < 200 && ours == null; i++) {
            String id = "M1W" + i;
            if (Isotope.DECK.equals(com.hf4all.game.data.GameData.get().cards.deckOf(id)) && !g.decks.get(Isotope.DECK).contains(id)
                    && !GwRocketGoal.makers(g, me, id).isEmpty()) ours = id;
        }
        assertNotNull(ours, "a GW card a Factory of P0 makes");
        String o = ours;
        for (var p : g.players) { p.hand.remove(o); for (String k : List.of("rocket", "out1", "out2", "freighter")) { var st = p.stacks.get(k); if (st != null) st.cards.removeIf(x -> x.id.equals(o)); } }
        g.decks.get(Isotope.DECK).remove(o);
        g.decks.get(Isotope.DECK).add(o);
        g.players.get(me).hand.clear();
        GwProject.Eta empty = gw.eta(g, me);
        assertTrue(empty.open(), "the cycle's way: " + empty.line());
        List<String> spare = g.decks.get("radiator");
        for (int k = 0; k < 5; k++) g.players.get(me).hand.add(spare.remove(spare.size() - 1));
        GwProject.Eta five = gw.eta(g, me);
        g.players.get(me).hand.remove(0);
        GwProject.Eta four = gw.eta(g, me);
        assertTrue(five.open() && four.open(), five.line() + " / " + four.line());
        assertEquals(1.0, five.turns() - four.turns(), 1e-6, "one Hand card more over the limit is one sale more: " + five.line() + " / " + four.line());
        assertTrue(four.turns() > empty.turns(), "a full Hand is slower than an empty one: " + four.line() + " / " + empty.line());
    }

    /**
     * FW-25 (g112 P0, FW-24 round, Y60): a GW card of a type the plan heads for (plannedTypes) that no Factory of
     * ours makes and no kit flies to is sold when drawn (compute, FW-20c) - so the cycle aims past it, as past any card to sell: one cycle,
     * not a cycle to it and a second one to the card our Factory makes.
     */
    @Test
    void aTypePlanCardTheKitDoesNotFlyToIsACardToSell() throws Exception {
        GameState g = load();
        int me = 0;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        var cards = com.hf4all.game.data.GameData.get().cards;
        String ours = null;
        for (int i = 100; i < 200 && ours == null; i++) {
            String id = "M1W" + i;
            if (Isotope.DECK.equals(cards.deckOf(id)) && !g.decks.get(Isotope.DECK).contains(id) && !GwRocketGoal.makers(g, me, id).isEmpty()) ours = id;
        }
        assertNotNull(ours, "a GW card a Factory of P0 makes");
        String o = ours;
        for (var p : g.players) { p.hand.remove(o); for (String k : List.of("rocket", "out1", "out2", "freighter")) { var st = p.stacks.get(k); if (st != null) st.cards.removeIf(x -> x.id.equals(o)); } }
        List<String> d = g.decks.get(Isotope.DECK);
        d.remove(o);
        d.add(o);
        g.players.get(me).hand.clear();
        FactoryNetworkGoal.Assessment as = net.assess(g, me);
        String kitType = as.site() == null || as.site().node() == null ? null : com.hf4all.game.data.GameData.get().map.node(as.site().node()).spec;
        // two deck cards P0 does not make, of types no kit flies to and not the plan's
        String planCard = null, dead = null;
        for (String a : d) {
            String t = GwRocketGoal.blackSpec(a);
            if (a.equals(o) || t == null || t.equals(kitType) || !GwRocketGoal.makers(g, me, a).isEmpty() || gw.planTypes(g, me).contains(t)) continue;
            for (String b : d)
                if (!b.equals(a) && !b.equals(o) && GwRocketGoal.makers(g, me, b).isEmpty() && !t.equals(GwRocketGoal.blackSpec(b))
                        && !gw.planTypes(g, me).contains(GwRocketGoal.blackSpec(b)) && !GwRocketGoal.blackSpec(b).equals(kitType)) { planCard = a; dead = b; break; }
            if (planCard != null) break;
        }
        assertNotNull(planCard, "two GW deck cards P0 does not make");
        String planType = GwRocketGoal.blackSpec(planCard);
        // the deck: the plan's card, a card to sell, ours (the rest to P1's Hand, out of P0's way)
        for (String x : List.copyOf(d)) if (!x.equals(planCard) && !x.equals(dead) && !x.equals(o)) { d.remove(x); g.players.get(1).hand.add(x); }
        d.clear();
        d.addAll(List.of(planCard, dead, o));
        // without the plan's type: a fresh planner
        GoalPlanner p2 = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw2 = new GwRocketGoal(params);
        Goals.registerFactories(p2, params);
        FactoryNetworkGoal net2 = new FactoryNetworkGoal(params);
        p2.begin(List.of(gw2, net2));
        gw2.begin(p2.context());
        net2.begin(p2.context());
        assertFalse(gw2.planTypes(g, me).contains(planType), "no " + planType + " in the plan's types: " + gw2.planTypes(g, me));
        GwProject.Eta asDead = gw2.eta(g, me);
        // with it: the type plan heads for the card's type (a Factory we are on the way to, as read by plannedTypes), the kit flies elsewhere
        planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        planner.context().memo().put(List.of("gwPlannedTypes", RocketKit.stateKey(g, me), g.cyclePos, FactoryNetworkGoal.claimsSignature(g)),
                new java.util.TreeSet<>(java.util.Set.of(planType)));
        assertTrue(gw.planTypes(g, me).contains(planType), planType + " in the plan's types: " + gw.planTypes(g, me));
        GwProject.Eta withPlanCard = gw.eta(g, me);
        assertTrue(withPlanCard.open() && asDead.open(), withPlanCard.line() + " / " + asDead.line());
        assertEquals(1, withPlanCard.why().split("\\[cycle the GW deck", -1).length - 1, "one cycle: " + withPlanCard.line());
        assertEquals(asDead.turns(), withPlanCard.turns(), 1e-6, "the plan's card reads as a card to sell: " + withPlanCard.line() + " / " + asDead.line());
    }

    /**
     * FW-27 (g108 P0, FW-24 round, Y46): the kit Rocket ran dry on the way to our Vesta Claim, the network back at stage 2 (a new kit for the
     * same Claim) - a GW card of the Claim's type is still made by the Factory we are on the way to, not a card to sell.
     */
    @Test
    void ourClaimOfTheCardsTypeKeepsItWhileItsKitIsBuilt() throws Exception {
        GameState g = load();
        int me = 0;
        var map = com.hf4all.game.data.GameData.get().map;
        String node = null;
        for (String id : com.hf4all.game.engine.StateOps.siteIds(g)) {
            var st = g.sites.get(id);
            if (map.node(id).spec != null && (st == null || (st.claim == null && !st.factory))) { node = id; break; }
        }
        assertNotNull(node, "a free Site");
        String type = map.node(node).spec;
        String other = type.equals("V") ? "S" : "V";
        FactoryNetworkGoal.SiteChoice site = new FactoryNetworkGoal.SiteChoice(node, 1, null, null, 0, 1, 1, false, java.util.Set.of());
        FactoryNetworkGoal.Assessment building = new FactoryNetworkGoal.Assessment(2, 1, "stage 2", null, site);
        FactoryNetworkGoal.Assessment flying = new FactoryNetworkGoal.Assessment(3, 1, "stage 3", null, site);
        assertFalse(GwProject.towardType(g, me, building, type), "stage 2 to a Site no one claims: the type plan's reading only");
        assertTrue(GwProject.towardType(g, me, flying, type), "stage 3: the kit on its way");
        com.hf4all.game.model.Site s = g.sites.computeIfAbsent(node, k -> new com.hf4all.game.model.Site());
        s.claim = me;
        assertTrue(GwProject.towardType(g, me, building, type), "stage 2 to our Claim: the Factory we are on the way to");
        assertFalse(GwProject.towardType(g, me, building, other), "another type");
        s.claim = 1;
        assertFalse(GwProject.towardType(g, me, building, type), "a rival's Claim");
    }

    /**
     * FW-27b (g108 P0, FW-27 round, Y46): a stage 1-2 Assessment names no Site - the kit built for the card's type with a Claim of ours of that
     * type waiting for its Factory keeps the card; the type plan's type alone (no such Claim) does not.
     */
    @Test
    void aKitBuiltForTheTypeOfOurClaimKeepsTheCard() throws Exception {
        GameState g = load();
        int me = 0;
        var map = com.hf4all.game.data.GameData.get().map;
        String node = null;
        for (String id : com.hf4all.game.engine.StateOps.siteIds(g)) {
            var st = g.sites.get(id);
            if (map.node(id).spec != null && (st == null || (st.claim == null && !st.factory && !st.busted))) { node = id; break; }
        }
        assertNotNull(node, "a free Site");
        String type = map.node(node).spec;
        String other = type.equals("V") ? "S" : "V";
        for (var e : g.sites.entrySet()) // no other Claim of ours of the type
            if (e.getValue() != null && Integer.valueOf(me).equals(e.getValue().claim) && !e.getValue().factory && type.equals(map.node(e.getKey()).spec)) e.getValue().claim = null;
        assertFalse(GwProject.claimWaits(g, me, 2, type, type), "the kit's type with no Claim of ours: the type plan's reading only");
        com.hf4all.game.model.Site s = g.sites.computeIfAbsent(node, k -> new com.hf4all.game.model.Site());
        s.claim = me;
        assertTrue(GwProject.claimWaits(g, me, 2, type, type), "stage 2, the kit for our Claim's type");
        assertTrue(GwProject.claimWaits(g, me, 1, type, type), "stage 1 (cards missing), the kit for our Claim's type");
        assertFalse(GwProject.claimWaits(g, me, 3, type, type), "stage 3 names its Site (towardType)");
        assertTrue(GwProject.claimWaits(g, me, 2, other, type), "a kit of another type: it flies to our waiting Claim (FW-29b)");
        s.busted = true;
        assertFalse(GwProject.claimWaits(g, me, 2, type, type), "a Busted Claim");
        s.busted = false;
        s.claim = 1;
        assertFalse(GwProject.claimWaits(g, me, 2, type, type), "a rival's Claim");
    }

    /**
     * FW-29 (g108 P0, FW-27c round, Y48): our GW card in the Hand, not yet made, is held from the sales once a Factory of ours makes it (or the
     * kit of the one that will is on its way); a Hand GW the project is not far along with is not.
     */
    @Test
    void aGwCardOurFactoryMakesIsHeldFromTheSales() throws Exception {
        GameState g = load();
        int me = 0;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        var cards = com.hf4all.game.data.GameData.get().cards;
        for (var p : g.players) for (String k : List.of("rocket", "out1", "out2", "freighter")) { var st = p.stacks.get(k); if (st != null) st.cards.removeIf(Isotope::isGw); }
        assertNull(GwRocketGoal.gwStack(g, me), "no GW in space");
        List<String> hand = g.players.get(me).hand;
        hand.removeIf(x -> Isotope.DECK.equals(cards.deckOf(x)));
        String made = null;
        List<String> others = new java.util.ArrayList<>();
        for (int i = 100; i < 200; i++) {
            String id = "M1W" + i;
            if (!Isotope.DECK.equals(cards.deckOf(id)) || g.players.get(1).hand.contains(id)) continue;
            if (made == null && !GwRocketGoal.makers(g, me, id).isEmpty()) made = id;
            else if (GwRocketGoal.makers(g, me, id).isEmpty()) others.add(id);
        }
        assertNotNull(made, "a GW card a Factory of P0 makes");
        g.decks.get(Isotope.DECK).remove(made);
        hand.add(0, made);
        assertTrue(gw.reservedCards(g, me).contains(made), "the GW our Factory makes is held: " + gw.reservedCards(g, me));
        assertTrue(planner.context().reservedCards(g, me).contains(made), "through the context too");
        // FW-29c: in a plan of a few goals (a committed project's: the factory's alone) the hold of every goal of the bot stands
        planner.context().setHolders(List.of(gw, net));
        planner.begin(List.of(net));
        assertTrue(planner.context().reservedCards(g, me).contains(made), "held in the factory project's plan too: " + planner.context().reservedCards(g, me));
        planner.begin(List.of(gw, net));
        String loose = null;
        for (String id : others) {
            hand.set(0, id);
            if (!GwProject.kitOnItsWay(g, me, planner.context(), id)) { loose = id; break; }
        }
        assertNotNull(loose, "a GW card P0 does not make and no kit flies for");
        String l = loose;
        assertFalse(gw.reservedCards(g, me).contains(l), "a GW the project is not far along with is not held");
    }

    /**
     * FW-30 (g113 P1, FW-27c round, Y69-Y84): the GW made into an Outpost with no Rocket (written off) is fetched by a new Rocket from the
     * Bank - an open way, not "no Rocket".
     */
    @Test
    void aGwInAnOutpostWithNoRocketIsFetchedByANewOne() throws Exception {
        GameState g = load();
        int me = 0;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        var cards = com.hf4all.game.data.GameData.get().cards;
        var pl = g.players.get(me);
        String made = null;
        for (int i = 100; i < 200 && made == null; i++) {
            String id = "M1W" + i;
            if (Isotope.DECK.equals(cards.deckOf(id)) && !GwRocketGoal.makers(g, me, id).isEmpty()) made = id;
        }
        assertNotNull(made, "a GW card a Factory of P0 makes");
        String m = made;
        for (var p : g.players) { p.hand.remove(m); for (String k : List.of("rocket", "out1", "out2", "freighter")) { var st = p.stacks.get(k); if (st != null) st.cards.removeIf(x -> Isotope.isGw(x) || x.id.equals(m)); } }
        g.decks.get(Isotope.DECK).remove(m);
        pl.hand.removeIf(x -> Isotope.DECK.equals(cards.deckOf(x)));
        com.hf4all.game.model.Stack out = com.hf4all.game.model.Stack.at(GwRocketGoal.makers(g, me, m).get(0));
        out.cards.add(com.hf4all.game.model.CardInst.patent(m, "b", 728600));
        pl.stacks.set("out2", out);
        assertEquals("out2", GwRocketGoal.gwStack(g, me), "the GW in the Outpost");
        pl.stacks.rocket = null;
        GwProject.Eta eta = gw.eta(g, me);
        assertTrue(eta.open(), "fetched by a new Rocket: " + eta.line());
        assertTrue(eta.line().contains("a new Rocket from the Bank"), eta.line());
    }

    /**
     * FW-32 (g108 P0, FW-29c round, Y46-Y64): a Hand GW our Factory makes, with no Rocket in its slot (written off or parked), is made after a
     * new Rocket is assembled at the Bank - an open way, not "no Rocket".
     */
    @Test
    void aHandGwWithNoRocketWaitsForANewOne() throws Exception {
        GameState g = load();
        int me = 0;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = new GwRocketGoal(params);
        Goals.registerFactories(planner, params);
        FactoryNetworkGoal net = new FactoryNetworkGoal(params);
        planner.begin(List.of(gw, net));
        gw.begin(planner.context());
        net.begin(planner.context());
        var cards = com.hf4all.game.data.GameData.get().cards;
        var pl = g.players.get(me);
        String made = null;
        for (int i = 100; i < 200 && made == null; i++) {
            String id = "M1W" + i;
            if (Isotope.DECK.equals(cards.deckOf(id)) && !GwRocketGoal.makers(g, me, id).isEmpty()) made = id;
        }
        assertNotNull(made, "a GW card a Factory of P0 makes");
        String m = made;
        for (var p : g.players) { p.hand.remove(m); for (String k : List.of("rocket", "out1", "out2", "freighter")) { var st = p.stacks.get(k); if (st != null) st.cards.removeIf(x -> Isotope.isGw(x) || x.id.equals(m)); } }
        g.decks.get(Isotope.DECK).remove(m);
        pl.hand.removeIf(x -> Isotope.DECK.equals(cards.deckOf(x)));
        pl.hand.add(0, m);
        assertNull(GwRocketGoal.gwStack(g, me), "no GW in space");
        pl.stacks.rocket = null;
        GwProject.Eta eta = gw.eta(g, me);
        assertTrue(eta.open(), "a new Rocket at the Bank: " + eta.line());
        assertTrue(eta.line().contains("a new Rocket at the Bank"), eta.line());
    }
}
