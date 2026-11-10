package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Is a move that plainly brings a goal closer rewarded by that goal? Every check builds one position, plans it as the bot does (the
 * standard goal set, the first decision of the Turn) and reads the candidate's contributions: the goal's distance falls, the goal's
 * contribution is positive, no other goal charges for the move and, where nothing better can be there, the move wins the decision.
 *
 * <p>Not part of the automatic flow: the class name matches none of Surefire's default patterns, so {@code mvn test} skips it and a
 * failure here is a finding about the bot, not a broken build. Run it by name:
 * <pre>
 *   mvn -o test -Dtest=GoalPromotionChecks
 * </pre>
 */
class GoalPromotionChecks {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = params();

    private static BotParams params() {
        BotParams p = BotParams.defaults();
        p.planner.horizon = 1; // the first decision is all a check reads
        return p;
    }

    /** One position planned with the standard goals. */
    private record Trial(GoalPlanner planner, GameState g, int me, GoalPlanner.Decision decision) {

        /** The candidate whose label contains {@code text}, or null. */
        GoalPlanner.Scored find(String text) {
            return decision.candidates().stream().filter(c -> c.action().label().contains(text)).findFirst().orElse(null);
        }

        GoalPlanner.Scored candidate(String text) {
            GoalPlanner.Scored c = find(text);
            assertNotNull(c, "a candidate \"" + text + "\" among:\n" + this);
            return c;
        }

        /** The goal's distance after the candidate, played on a copy of the position. */
        double distanceAfter(Goal goal, GoalPlanner.Scored c) {
            Simulator sim = new Simulator(g, me, PARAMS);
            assertTrue(c.action().run(sim), "the candidate runs: " + c);
            sim.resolvePending();
            return goal.distance(sim.state(), me);
        }

        @Override public String toString() {
            return decision.candidates().stream().limit(10).map(GoalPromotionChecks::line).collect(Collectors.joining("\n"));
        }
    }

    private static String line(GoalPlanner.Scored c) { return String.format(java.util.Locale.ROOT, "  %.3f %s %s", c.score(), c.action().label(), c.contributions()); }

    private static Trial plan(GameState g, int me) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        return new Trial(planner, g, me, planner.plan(g, me, Goals.standard(PARAMS), null).turns().get(0).decisions().get(0));
    }

    /** A goal of the name bound to the trial's planner, to read its distance. */
    private static <T extends Goal> T bound(T goal, Trial t) {
        goal.begin(t.planner().context());
        return goal;
    }

    /** The contribution of the goal {@code name}, all its instances together. */
    private static double contribution(GoalPlanner.Scored c, String name) {
        return c.contributions().entrySet().stream().filter(e -> e.getKey().equals(name) || e.getKey().startsWith(name + "[")).mapToDouble(Map.Entry::getValue).sum();
    }

    private static void assertPromotedBy(Trial t, GoalPlanner.Scored c, String name) {
        assertTrue(contribution(c, name) > 0, name + " promotes " + c.action().label() + ":\n" + line(c) + "\namong:\n" + t);
        assertTrue(c.score() > 0, "worth doing: " + line(c));
    }

    private static void assertNobodyCharges(Trial t, GoalPlanner.Scored c) {
        Map<String, Double> charges = c.contributions().entrySet().stream().filter(e -> e.getValue() < 0 && !e.getKey().equals("risk")).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        assertTrue(charges.isEmpty(), "no goal charges for " + c.action().label() + ": " + charges + "\namong:\n" + t);
    }

    private static void assertWins(Trial t, GoalPlanner.Scored c) {
        assertEquals(c.action().label(), t.decision().chosen().action().label(), "the move wins the decision:\n" + t);
    }

    private static List<Map<String, Integer>> items(List<Integer> handIdxs) {
        List<Map<String, Integer>> out = new ArrayList<>();
        for (int i : handIdxs) out.add(Map.of("handIdx", i));
        return out;
    }

    /* ---------------------------------------------------------------- the Home Bernal */

    private static final String ANCHOR = "anchor the Home Bernal";

    /** A flyable Bernal kit in the Hand, the Home Bernal not started. */
    private static GameState bernalKitInHand() {
        GameState g = HomeBernalGoalTest.game();
        HomeFixtures.bundleInHand(g, g.current);
        return g;
    }

    /** The Bernal in flight, fuelled, at its orbit: only the anchoring is left. */
    private static GameState bernalAtItsOrbit() {
        GameState g = bernalKitInHand();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = BernalKit.bestBundle(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items(b.handIdxs()), fig).args());
        Rpc.call(g, "actions.loadFuel", Cmd.of("actions.loadFuel", "leo", 4, "water", fig).args());
        p.stacks.get(fig).node = "91";
        g.turn = Turn.fresh();
        return g;
    }

    @Test
    void anchoringTheBernalLowersTheHomeBernalsDistanceAndIsPromotedByIt() {
        GameState g = bernalAtItsOrbit();
        Trial t = plan(g, g.current);
        GoalPlanner.Scored anchor = t.candidate(ANCHOR);
        HomeBernalGoal goal = bound(new HomeBernalGoal(PARAMS), t);
        double before = goal.distance(g, t.me());
        assertTrue(t.distanceAfter(goal, anchor) < before, "the distance falls from " + before);
        assertPromotedBy(t, anchor, HomeBernalGoal.ID);
    }

    @Test
    void anchoringTheBernalIsChargedByNoOtherGoal() {
        GameState g = bernalAtItsOrbit();
        Trial t = plan(g, g.current);
        assertNobodyCharges(t, t.candidate(ANCHOR));
    }

    @Test
    void anchoringTheBernalWinsTheDecision() {
        GameState g = bernalAtItsOrbit();
        Trial t = plan(g, g.current);
        assertWins(t, t.candidate(ANCHOR));
    }

    /** Modelled on 7 P1 Y12, where a research for the Factory kit beat the anchoring: a robonaut in the Hand, a refinery on its deck. */
    @Test
    void anchoringTheBernalBeatsTheResearchOfAFactoryKitCard() {
        GameState g = bernalAtItsOrbit();
        Player p = g.players.get(g.current);
        p.hand.add(g.decks.get("robonaut").remove(0));
        Trial t = plan(g, g.current);
        assertNobodyCharges(t, t.candidate(ANCHOR));
        assertWins(t, t.candidate(ANCHOR));
    }

    @Test
    void boostingTheBernalKitIsPromotedByItsTransport() {
        GameState g = bernalKitInHand();
        Trial t = plan(g, g.current);
        GoalPlanner.Scored boost = t.candidate("boost");
        assertPromotedBy(t, boost, TransportGoal.NAME);
    }

    /* ---------------------------------------------------------------- the Factory */

    /** The Home Bernal anchored, a working Factory kit in the Hand; its cards. */
    private static List<String> factoryKitInHand(GameState g) { return FactoryNetworkGoalTest.kitInHand(FactoryNetworkGoalTest.goal(), g, g.current); }

    /** The Crew and the boosted kit in a fuelled Rocket on a Size-3 Site its robonaut can prospect, as the network would bring them. */
    private static GameState kitOnASite(boolean claimed) {
        Fragment7Test.Setup setup = Fragment7Test.setup();
        GameState g = Fragment7Test.kitRocketAtHome(setup, 10);
        int me = g.current;
        int isru = setup.goal().kit(g, me).isru();
        String site = null;
        for (var n : GameData.get().map.sites()) if (site == null && n.size == 3 && Operations.siteWater(g, g.players.get(me), n.id) >= isru && !Operations.isLuna(n.id)) site = n.id;
        assertNotNull(site, "a Size-3 Site for the kit");
        g.players.get(me).stacks.rocket.node = site;
        if (claimed) StateOps.site(g, site).claim = me;
        return g;
    }

    /** Three cards of the kit in the Hand (from four the Academia limit, I2a, forbids a bid), the others on top of their decks; the decks. */
    private static List<String> kitHalfInHand(GameState g) {
        Player p = g.players.get(g.current);
        List<String> kit = factoryKitInHand(g);
        List<String> decks = new ArrayList<>();
        for (String id : kit.subList(3, kit.size())) {
            p.hand.remove(id);
            String deck = GameData.get().cards.deckOf(id);
            g.decks.get(deck).add(0, id);
            decks.add(deck);
        }
        return decks;
    }

    @Test
    void researchingACardOfTheKitIsPromotedByTheFactoryKit() {
        GameState g = FactoryNetworkGoalTest.home();
        List<String> decks = kitHalfInHand(g);
        Trial t = plan(g, g.current);
        // The factory kit names the deck top it researches ("research <card> for the factory kit"); "research a reactor for <robonaut>" is the
        // robonaut's support chain, which owns a robonaut's supports (README "One owner per cost"), not the factory kit.
        // Change 206: the rocket's catalog may ask the same deck top first ("research <card> for the rocket"), and the candidate keeps the first
        // asker's label: the research of the kit's deck top is found by its card, the factory kit's promotion by the contributions.
        GoalPlanner.Scored research = t.decision().candidates().stream().filter(c -> decks.stream().anyMatch(d -> c.action().label().contains("research " + GameData.get().cards.def(g.decks.get(d).get(0)).front().name + " "))).findFirst().orElse(null);
        assertNotNull(research, "the research of a card of " + decks + " among:\n" + t);
        assertPromotedBy(t, research, FactoryKitGoal.NAME);
    }

    @Test
    void sellingACardOfTheKitIsNotPromotedByTheFactoryKit() {
        GameState g = FactoryNetworkGoalTest.home();
        kitHalfInHand(g);
        Trial t = plan(g, g.current);
        for (GoalPlanner.Scored c : t.decision().candidates())
            if (c.action().label().startsWith("sell hand")) assertTrue(contribution(c, FactoryKitGoal.NAME) <= 0, "the Hand " + t.g().players.get(t.me()).hand + " is the kit's:\n" + line(c) + "\namong:\n" + t);
    }

    @Test
    void boostingTheFactoryKitIsPromotedByTheFactoryKit() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        factoryKitInHand(g);
        Trial t = plan(g, me);
        assertPromotedBy(t, t.candidate("boost"), FactoryKitGoal.NAME);
    }

    @Test
    void prospectingWithTheKitOnASiteLowersTheNetworksDistanceAndIsPromotedByIt() {
        GameState g = kitOnASite(false);
        Trial t = plan(g, g.current);
        GoalPlanner.Scored prospect = t.candidate("prospect");
        FactoryNetworkGoal goal = bound(new FactoryNetworkGoal(PARAMS), t);
        double before = goal.distance(g, t.me());
        assertTrue(t.distanceAfter(goal, prospect) < before, "the distance falls from " + before);
        assertPromotedBy(t, prospect, FactoryNetworkGoal.ID);
    }

    /** The distance is not checked: a built Factory restarts it at the next one (at its share); {@code manualScore} pays for the rise. */
    @Test
    void buildingTheFactoryIsPromotedByTheNetwork() {
        GameState g = kitOnASite(true);
        Trial t = plan(g, g.current);
        assertPromotedBy(t, t.candidate("industrialize"), FactoryNetworkGoal.ID);
    }

    @Test
    void buildingTheFactoryIsChargedByNoOtherGoal() {
        GameState g = kitOnASite(true);
        Trial t = plan(g, g.current);
        assertNobodyCharges(t, t.candidate("industrialize"));
    }

    @Test
    void buildingTheFactoryWinsTheDecision() {
        GameState g = kitOnASite(true);
        Trial t = plan(g, g.current);
        assertWins(t, t.candidate("industrialize"));
    }

    /* ---------------------------------------------------------------- the rocket */

    /** A thruster that a reactor from the deck makes into the best ship; a reactor that does nothing for it (or null); the two engines. */
    private record ReactorCase(String thruster, String reactor, String useless, RocketKit.EngineInfo engine, RocketKit.EngineInfo crew, RocketKit.EngineInfo thrifty) {}

    /** The largest improvement over the deck: the thruster in the Hand, the reactor still on the deck. */
    private static ReactorCase reactorCase(GameState g, int me) {
        Player p = g.players.get(me);
        GoodRocketGoal goal = new GoodRocketGoal(PARAMS);
        ReactorCase best = null;
        double bestGain = 0;
        for (String thruster : g.decks.get("thruster")) {
            p.hand.add(thruster);
            GoodRocketGoal.Kit without = goal.bestKit(g, me, List.of());
            String useless = null;
            for (String reactor : g.decks.get("reactor")) {
                GoodRocketGoal.Kit with = goal.bestKit(g, me, List.of(reactor));
                double gain = without.quality() - with.quality();
                if (gain <= 1e-9 && useless == null) useless = reactor;
                if (gain > bestGain + 1e-9 && thruster.equals(with.thrusterId())) {
                    bestGain = gain;
                    best = new ReactorCase(thruster, reactor, null, with.engine(), goal.bestKit(g, me, List.of()).engine(), with.thrifty());
                }
            }
            if (best != null && best.thruster().equals(thruster)) best = new ReactorCase(best.thruster(), best.reactor(), useless, best.engine(), best.crew(), best.thrifty());
            p.hand.remove(thruster);
        }
        assertNotNull(best, "a thruster a reactor improves");
        return best;
    }

    /** The Home Bernal anchored, the thruster in the Hand and {@code onTop} the top of the reactor deck. */
    private static void thrusterInHand(GameState g, ReactorCase c, String onTop) {
        Player p = g.players.get(g.current);
        g.decks.get("thruster").remove(c.thruster());
        p.hand.add(c.thruster());
        g.decks.get("reactor").remove(onTop);
        g.decks.get("reactor").add(0, onTop);
    }

    @Test
    void theReactorCaseIsAHighThrustLowBurnShip() {
        GameState g = FactoryNetworkGoalTest.home();
        ReactorCase c = reactorCase(g, g.current);
        // Since the two-engine ships Kit.engine() is the strongest engine (here the Crew's triangle, for the landing) and Kit.thrifty() the
        // thriftiest (the thruster with the reactor, for the way): the case is high thrust from the one and a low burn from the other.
        assertTrue(c.engine().net() >= PARAMS.goodRocket.targetNet && c.thrifty().fuelPerBurn() < c.crew().fuelPerBurn(),
                "net " + c.crew().net() + " -> " + c.engine().net() + " (wanted " + PARAMS.goodRocket.targetNet + "), fuel per Burn " + c.crew().fuelPerBurn() + " -> " + c.thrifty().fuelPerBurn());
    }

    @Test
    void researchingTheReactorLowersTheRocketsDistanceAndIsPromotedByIt() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        ReactorCase c = reactorCase(g, me);
        thrusterInHand(g, c, c.reactor());
        Trial t = plan(g, me);
        GoalPlanner.Scored research = t.candidate("research " + GameData.get().cards.def(c.reactor()).front().name);
        GoodRocketGoal goal = bound(new GoodRocketGoal(PARAMS), t);
        double before = goal.distance(g, me);
        assertTrue(t.distanceAfter(goal, research) < before, "the distance falls from " + before);
        assertPromotedBy(t, research, GoodRocketGoal.NAME);
    }

    @Test
    void aReactorThatDoesNothingForTheThrusterIsPromotedLessThanOneThatDoes() {
        // Change 206 (the user's rule of 2026-11-10: a card is worth what it does in every good ship it is in): a reactor useless to the
        // thruster we hold may still be worth something to the ships of other thrusters, but less than the one that betters ours.
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        ReactorCase c = reactorCase(g, me);
        assertNotNull(c.useless(), "a reactor that does not help " + c.thruster());
        thrusterInHand(g, c, c.useless());
        Trial t = plan(g, me);
        GoalPlanner.Scored research = t.find("research " + GameData.get().cards.def(c.useless()).front().name);
        if (research == null) return;
        GameState h = FactoryNetworkGoalTest.home();
        thrusterInHand(h, c, c.reactor());
        Trial u = plan(h, me);
        GoalPlanner.Scored useful = u.candidate("research " + GameData.get().cards.def(c.reactor()).front().name);
        assertTrue(contribution(research, GoodRocketGoal.NAME) < contribution(useful, GoodRocketGoal.NAME), line(research) + "\nagainst the useful reactor:\n" + line(useful));
    }

    /** The Factory kit already at the Home Bernal: else the reactor in the Hand is the Factory kit's and the rocket may not boost it (one kit per card). */
    @Test
    void boostingTheRocketKitLowersTheRocketsDistanceAndIsPromotedByIt() {
        GameState g = Fragment7Test.kitRocketAtHome(Fragment7Test.setup(), -1);
        int me = g.current;
        Player p = g.players.get(me);
        ReactorCase c = reactorCase(g, me);
        thrusterInHand(g, c, c.reactor());
        g.decks.get("reactor").remove(c.reactor());
        p.hand.add(c.reactor());
        Trial t = plan(g, me);
        GoalPlanner.Scored boost = t.candidate("boost");
        GoodRocketGoal goal = bound(new GoodRocketGoal(PARAMS), t);
        double before = goal.distance(g, me);
        assertTrue(t.distanceAfter(goal, boost) < before, "the distance falls from " + before);
        assertPromotedBy(t, boost, GoodRocketGoal.NAME);
    }
}
