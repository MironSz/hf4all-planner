package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Rocket with no engine left is stuck on our Factory too (change 79). Seed 61 P1 Y46: the kit's supports were industrialized at
 * Ceres, the Crew went home with the Colony, and the Rocket stood there with a lone thruster: no refuel flies it, yet a Factory of
 * ours counted as a help point, so nothing freed the Rocket slot and the next kit waited in the Hand for 36 years.
 */
class DeadRocketTest {

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String SITE = "438";

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** The kit Rocket on a Site with a Factory of ours, holding only the Pulsed Inductive (no generator); the Crew at home when {@code crewHome}. */
    private static GameState onOurFactory(Fragment7Test.Setup s, boolean crewHome) {
        GameState g = Fragment7Test.kitRocketAtHome(s, 4);
        int me = g.current;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        CardInst crew = null;
        for (CardInst c : r.cards) if (c.crew != null) crew = c;
        r.cards.clear();
        r.cards.add(CardInst.patent("CT055", "w", 990500)); // Pulsed Inductive, needs a pulsed generator
        if (crewHome) { // the Crew card leaves the Rocket for the Home Bernal
            Stack home = p.stacks.get(com.hf4all.game.engine.BernalStack.KALPANA);
            if (home == null) home = p.stacks.get(com.hf4all.game.engine.BernalStack.STANFORD);
            home.cards.add(crew);
        } else r.cards.add(crew);
        StateOps.syncRocketDry(p);
        r.node = SITE;
        Site site = StateOps.site(g, SITE);
        site.claim = me;
        site.factory = true;
        return g;
    }

    @Test
    void anEnginelessRocketOnOurFactoryIsStuck() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = onOurFactory(s, true);
        int me = g.current;
        assertTrue(StuckShipGoal.helpPoint(g, me, SITE), "the Site is our Factory");
        assertNull(RocketKit.shipOf(g, me, "rocket", s.ctx()), "the lone thruster lacks its generator");
        assertTrue(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "nothing flies it off our Factory");
    }

    /** Change 80: the Rocket's thruster away from the Bank pairs with no generator at the Bank. */
    @Test
    void aKitIsMadeOfCardsInOnePlace() {
        GoodRocketGoal rocket = new GoodRocketGoal(PARAMS);
        com.hf4all.game.bot.GoalPlanner planner = new com.hf4all.game.bot.GoalPlanner(PARAMS, new com.hf4all.game.bot.InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(java.util.List.of(new HomeBernalGoal(PARAMS), new FactoryNetworkGoal(PARAMS), rocket));
        GameState g = onOurFactory(Fragment7Test.setup(), false);
        int me = g.current;
        Player p = g.players.get(me);
        Stack home = p.stacks.get(com.hf4all.game.engine.BernalStack.KALPANA);
        if (home == null) home = p.stacks.get(com.hf4all.game.engine.BernalStack.STANFORD);
        assertTrue(StateOps.bankNode(p).equals(home.node), "the Home Bernal is the Bank");
        home.cards.add(CardInst.patent("CG104", "b", 990501)); // JTEC H2 Thermoelectric: a pulsed generator, no needs
        CardInst pulsed = p.stacks.rocket.cards.get(0);
        assertEquals("CT055", pulsed.id);
        java.util.Map<String, java.util.List<GoodRocketGoal.Owned>> places = GoodRocketGoal.places(g, me, GoodRocketGoal.owned(g, me));
        assertTrue(places.size() >= 2, "the Rocket at the Site is a place of its own: " + places.keySet());
        GoodRocketGoal.Kit k = rocket.bestKit(g, me, java.util.List.of());
        assertNotNull(k);
        assertFalse(k.cards().stream().anyMatch(o -> o.card() == pulsed) && k.cards().stream().anyMatch(o -> "CG104".equals(o.card().id)),
                "no kit of the Rocket's thruster at the Site and the generator at the Bank: " + k.cards());
    }

    /** Change 132: a Rocket without the Crew that flies, on our Factory where no fuel lifts it home (Mars north pole, a net 3 VASIMR), is stuck too. */
    @Test
    void aCrewlessRocketNoFuelLiftsOffOurFactoryIsStuck() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = onOurFactory(s, true);
        int me = g.current;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        r.cards.clear();
        for (String id : java.util.List.of("CT047", "CG107", "CX088", "CD098")) { // Ponderomotive VASIMR and its supports (seed 131 fix126 P0 Y56)
            for (java.util.List<String> d : g.decks.values()) d.remove(id);
            r.cards.add(CardInst.patent(id, "w", 990600 + r.cards.size()));
        }
        r.node = "340"; // Mars: north pole
        Site site = StateOps.site(g, "340");
        site.claim = me;
        site.factory = true;
        StateOps.syncRocketDry(p);
        assertTrue(StuckShipGoal.helpPoint(g, me, "340"), "the Site is our Factory");
        assertNotNull(RocketKit.shipOf(g, me, "rocket", s.ctx()), "the VASIMR flies: " + r.cards);
        assertTrue(StuckShipGoal.marooned(g, me, s.ctx(), r), "no fuel lifts it off Mars");
        assertTrue(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "it holds the Rocket slot for good");
        // Change 133: the kit's price counts the Rocket's write-off, so the write-off itself costs the network nothing.
        double writeOff = WriteOff.cost(g, me, "rocket", new com.hf4all.game.bot.Currency(PARAMS), PARAMS);
        assertEquals(writeOff, s.goal().rocketHome(g, me), 1e-9, "no fuel lifts it home: its write-off");
    }

    @Test
    void aRocketWithItsCrewOnOurFactoryIsNotStuck() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = onOurFactory(s, false);
        int me = g.current;
        assertNotNull(RocketKit.shipOf(g, me, "rocket", s.ctx()), "the Crew is an engine");
        assertFalse(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "our Factory is a help point for a ship that flies");
    }

    @Test
    void aGwRocketOnOurFactoryWaitsForItsSupports() {
        // Change 136 (seed 131 fix130 P0 Y80-Y84): the GW alone in the Rocket on our Factory at Titan: Kraken Mare was written off as stuck and
        // ET-produced again the next Turn, three times; it waits there for its supports.
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = onOurFactory(s, true);
        int me = g.current;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        assertTrue(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "the fixture: an engineless Rocket on our Factory is stuck");
        r.cards.clear();
        for (java.util.List<String> d : g.decks.values()) d.remove("M1W158");
        r.cards.add(CardInst.patent("M1W158", "b", 990800)); // Levitated Dipole 6Li-H Fusion, its supports not aboard
        StateOps.syncRocketDry(p);
        assertNull(RocketKit.shipOf(g, me, "rocket", s.ctx()), "the GW flies nothing without its supports");
        // Change 238 (B027): without the Crew it is stuck again, but parked there as an Outpost - no write-off sends the GW to the Hand
        // to be made again; it waits on our Factory for its supports, and the Rocket slot is free.
        assertNotNull(StuckShipGoal.gwParkSlot(g, me, s.ctx()), "an Outpost slot for the GW Rocket");
        assertTrue(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "the dead GW Rocket holds the Rocket slot");
        GameState view = s.goal().deadView(g, me);
        if (view != null) assertTrue(view.players.get(me).hand.stream().noneMatch("M1W158"::equals), "the network reads the park, not the write-off: the GW stays on the Factory");
        Site site = StateOps.site(g, SITE);
        site.factory = false;
        site.claim = null;
        assertTrue(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "away from our Factories it is stuck as before");
    }
}
