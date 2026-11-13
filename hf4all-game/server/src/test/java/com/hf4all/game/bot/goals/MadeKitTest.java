package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 98: the factory network prices the kit made on its Black-Sides at our Factory where the Rocket stands (seed 75 fix86 P0 Y40: the D
 * Factory on Icarion just built, its D robonaut Flywheel Tractor and D refinery Froth Flotation back in the Hand, the Rocket on it; the network
 * priced only the boost from home and the kit was boosted again).
 */
class MadeKitTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    static { PARAMS.factoryNetwork.typePlan = false; } // change 313: these scenarios fix the kit's type by their cards and decks, with no rocket goal for the type plan to read
    private static final String ROBONAUT = "CB059", REFINERY = "CF076", GENERATOR = "CG113", RADIATOR = "CD103";

    /** Our D Factory on Icarion, the Rocket on it with the Crew and the Qu Tube, the kit's cards in the Hand. */
    private static GameState atIcarion() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        String site = map.sites().stream().filter(n -> "Icarion".equals(map.name(n.id))).map(n -> n.id).findFirst().orElseThrow();
        for (String id : List.of(ROBONAUT, REFINERY, GENERATOR, RADIATOR)) for (List<String> d : g.decks.values()) d.remove(id);
        p.hand.addAll(List.of(ROBONAUT, REFINERY, GENERATOR));
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
        StateOps.CrewLoc cl = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(cl.key()).cards.remove(cl.idx());
        StateOps.syncFuelDry(p, cl.key());
        p.stacks.rocket = Stack.at(site);
        p.stacks.rocket.cards.add(crew);
        p.stacks.rocket.cards.add(CardInst.patent(RADIATOR, "w", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        return g;
    }

    private static GoalContext ctx(FactoryNetworkGoal goal) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), goal));
        return planner.context();
    }

    @Test
    void theKitMadeWhereTheRocketStandsIsPricedAndAskedForWithNoBoost() {
        GameState g = atIcarion();
        int me = g.current;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalContext ctx = ctx(goal);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertEquals(2, a.stage(), a.toString());
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.MADE), a.detail());
        List<Boost> asks = goal.boosts(g, me, ctx);
        assertTrue(asks.stream().anyMatch(b -> FactoryKitGoal.NAME.equals(b.to())), "the kit goal makes it: " + asks);
        assertFalse(asks.stream().anyMatch(b -> AquasLeaf.NAME.equals(b.to())), "no money for a boost: " + asks);
        // The first ET production gains the network a Turn: the robonaut made into the Rocket, the refinery still in the Hand.
        Player p = g.players.get(me);
        p.hand.remove(ROBONAUT);
        p.stacks.rocket.cards.add(CardInst.patent(ROBONAUT, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        FactoryNetworkGoal after = new FactoryNetworkGoal(PARAMS);
        GoalContext ctx2 = ctx(after);
        FactoryNetworkGoal.Assessment b = after.assess(g, me);
        assertTrue(b.detail().startsWith(FactoryNetworkGoal.MADE), b.detail());
        assertEquals(a.price() - new Currency(PARAMS).turns(1), b.price(), 0.35, a + " -> " + b);
        assertTrue(b.price() < a.price(), a + " -> " + b);
        // The kit goal asks the refinery's ET production into the Rocket.
        FactoryKitGoal kit = new FactoryKitGoal(java.util.Map.of("type", "any"), PARAMS);
        kit.begin(ctx2);
        assertTrue(kit.boosts(g, me, ctx2).stream().anyMatch(x -> EtProduceLeaf.NAME.equals(x.to()) && REFINERY.equals(x.params().get("card"))));
    }

    @Test
    void aRocketAwayFliesToTheFactoryToMakeTheKit() {
        // the flight to make the kit, not the choice of type: change 155's penalty of 3 VP sends this D-Factory owner to a fresh kit for another type
        BotParams params = BotParams.defaults();
        params.factoryNetwork.duplicateTypePenalty = 1.0;
        GameState at = atIcarion();
        int me = at.current;
        FactoryNetworkGoal here = new FactoryNetworkGoal(params);
        ctx(here);
        double atPrice = here.assess(at, me).price();
        GameState g = atIcarion();
        Player p = g.players.get(me);
        p.stacks.rocket.node = "584"; // two Spaces from Icarion
        com.hf4all.game.engine.FuelTrack.addFuel(p.stacks.rocket.fuel, 12, "water");
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalContext ctx = ctx(goal);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.MADE), a.detail());
        assertTrue(a.price() > atPrice, "the trip to the Factory costs: " + a.price() + " vs " + atPrice);
        FactoryKitGoal kit = new FactoryKitGoal(java.util.Map.of("type", "any"), params);
        kit.begin(ctx);
        assertTrue(kit.boosts(g, me, ctx).stream().anyMatch(x -> x.note() != null && x.note().contains("to make the factory kit")), "the flight to the Factory");
    }

    /** The robonaut made at one Factory of ours, the refinery at another (seed 101 P1 Y56-Y62: MET Steamer at a C Factory, Froth Flotation at a D one). */
    @Test
    void theKitIsMadeAtTwoFactories() {
        GameState g = atIcarion();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        g.decks.values().forEach(d -> d.remove("CB062"));
        p.hand.addAll(List.of("CB062", REFINERY)); // MET Steamer (C robonaut, Black-Side Nanobot), Froth Flotation (D refinery)
        Site c = StateOps.site(g, "583"); // Philoctetes, C, two Spaces from Icarion
        c.claim = me;
        c.factory = true;
        p.stacks.rocket.node = "583";
        com.hf4all.game.engine.FuelTrack.addFuel(p.stacks.rocket.fuel, 12, "water");
        assertTrue(FactoryKitGoal.etKits(g, me, null).isEmpty(), "no one Factory makes the kit");
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalContext ctx = ctx(goal);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.MADE + " Philoctetes") && a.detail().contains("Icarion"), a.detail());
        List<Boost> asks = goal.boosts(g, me, ctx);
        assertTrue(asks.stream().anyMatch(b -> EtProduceLeaf.NAME.equals(b.to()) && "CB062".equals(b.params().get("card")) && "583".equals(b.params().get("site"))), "the robonaut made here first: " + asks);
        assertFalse(asks.stream().anyMatch(b -> AquasLeaf.NAME.equals(b.to())), "no boost money: " + asks);
    }

    /**
     * Change 107: the Rocket with no fuel on the first Factory - its refuels there come first, then the flight to the second (seed 109 fix106 P0 Y55:
     * the laser made at Khufu with 0 fuel aboard, the refinery's Factory on Vesta read as no trip, the made kit never priced).
     */
    @Test
    void theRocketRefuelsAtTheFirstFactoryForTheSecond() {
        GameState g = atIcarion();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        g.decks.values().forEach(d -> d.remove("CB062"));
        p.hand.addAll(List.of("CB062", REFINERY));
        Site c = StateOps.site(g, "583");
        c.claim = me;
        c.factory = true;
        p.stacks.rocket.node = "583";
        assertEquals(0, com.hf4all.game.engine.FuelTrack.fuelSteps(p.stacks.rocket.fuel), "no fuel aboard");
        assertTrue(Operations.refuelsOn(g, p, p.stacks.rocket, "583"), "our Factory refuels the Rocket");
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalContext ctx = ctx(goal);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.MADE + " Philoctetes") && a.detail().contains("Icarion"), a.detail());
        // The robonaut made: the flight to Icarion still needs the refuels, priced in the way there.
        p.hand.remove("CB062");
        p.stacks.rocket.cards.add(CardInst.patent("CB062", "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        FactoryNetworkGoal after = new FactoryNetworkGoal(PARAMS);
        GoalContext ctx2 = ctx(after);
        FactoryNetworkGoal.Assessment b = after.assess(g, me);
        assertTrue(b.detail().startsWith(FactoryNetworkGoal.MADE + " Icarion"), b.detail());
        List<Boost> asks = after.boosts(g, me, ctx2);
        assertTrue(asks.stream().anyMatch(x -> com.hf4all.game.bot.goals.leaf.RefuelLeaf.NAME.equals(x.to())), "the refuel first: " + asks);
    }

    /** Change 109: room in the Hand never boosts away the cards a Factory of ours makes for the kit on their Black-Side. */
    @Test
    void theHandKeepsTheCardsAFactoryMakes() {
        GameState g = atIcarion();
        int me = g.current;
        java.util.Set<String> made = com.hf4all.game.bot.goals.leaf.HandHygieneLeaf.etMade(g, me);
        assertTrue(made.contains(ROBONAUT) && made.contains(REFINERY), made.toString());
        Player p = g.players.get(me);
        StateOps.site(g, p.stacks.rocket.node).factory = false; // no Factory of ours makes them: free to go up
        assertTrue(com.hf4all.game.bot.goals.leaf.HandHygieneLeaf.etMade(g, me).isEmpty());
    }

    /** Change 108: each ET production of a made kit lowers the network's distance, not only its price (the stages left stay the same). */
    @Test
    void eachEtProductionLowersTheDistance() {
        GameState g = atIcarion();
        int me = g.current;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        ctx(goal);
        double before = goal.distance(g, me);
        Player p = g.players.get(me);
        p.hand.remove(ROBONAUT);
        p.stacks.rocket.cards.add(CardInst.patent(ROBONAUT, "b", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        FactoryNetworkGoal after = new FactoryNetworkGoal(PARAMS);
        ctx(after);
        assertTrue(after.assess(g, me).detail().startsWith(FactoryNetworkGoal.MADE), after.assess(g, me).detail());
        assertTrue(after.distance(g, me) < before - new Currency(PARAMS).turns(1) / 2, before + " -> " + after.distance(g, me));
    }

    /**
     * Change 114: the made kit's price is in the distance, so boosting its robonaut to LEO on its White-Side (for room in the Hand) is a loss for
     * the network, not a gain (seed 109 fix111 P0 Y55: the laser boosted home broke the chain priced 2.91 against 4.4).
     */
    @Test
    void breakingTheMadeKitChainIsALoss() {
        GameState g = atIcarion();
        int me = g.current;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        ctx(goal);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.MADE), a.detail());
        double before = goal.distance(g, me);
        Player p = g.players.get(me);
        p.hand.remove(ROBONAUT);
        String leo = StateOps.bankNode(p);
        if (p.stacks.leo == null) p.stacks.leo = Stack.at(leo);
        p.stacks.leo.cards.add(CardInst.patent(ROBONAUT, "w", Operations.newUid(g)));
        StateOps.syncFuelDry(p, "leo");
        FactoryNetworkGoal after = new FactoryNetworkGoal(PARAMS);
        ctx(after);
        assertTrue(after.distance(g, me) > before, before + " -> " + after.distance(g, me) + " (" + after.assess(g, me) + ")");
    }

    /**
     * Change 115: an action the network is not served by that boosts the robonaut away (room in the Hand) scores the network's loss; one it is
     * served by does not (the planner counts that loss itself); a flight away from our Factory is the planner's loss for every goal.
     */
    @Test
    void anUnservedActionBreakingTheChainScoresTheLoss() {
        GameState before = atIcarion();
        int me = before.current;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        ctx(goal);
        assertTrue(goal.assess(before, me).detail().startsWith(FactoryNetworkGoal.MADE));
        GameState after = atIcarion();
        Player p = after.players.get(me);
        p.hand.remove(ROBONAUT);
        if (p.stacks.leo == null) p.stacks.leo = Stack.at(StateOps.bankNode(p));
        p.stacks.leo.cards.add(CardInst.patent(ROBONAUT, "w", Operations.newUid(after)));
        StateOps.syncFuelDry(p, "leo");
        com.hf4all.game.bot.MacroAction other = new com.hf4all.game.bot.MacroAction("room in the Hand", new HomeBernalGoal(PARAMS), ops -> true, null, null);
        assertFalse(com.hf4all.game.bot.GoalPlanner.leavesFactory(before, after, me));
        double score = goal.manualScore(before, after, other, me);
        assertTrue(score < 0, "the chain's loss: " + score);
        com.hf4all.game.bot.MacroAction served = new com.hf4all.game.bot.MacroAction("room in the Hand", goal, ops -> true, null, null);
        assertEquals(0, goal.manualScore(before, after, served, me), 1e-12);
        assertEquals(0, goal.manualScore(before, atIcarion(), other, me), 1e-12, "nothing changed");
        GameState away = atIcarion();
        away.players.get(me).stacks.rocket.node = "584"; // two Spaces from Icarion
        assertTrue(com.hf4all.game.bot.GoalPlanner.leavesFactory(before, away, me));
        assertEquals(0, goal.manualScore(before, away, other, me), 1e-12, "the planner counts it");
    }

    /** Change 99: each special ability only the made card's Black-Side has lowers the made-kit price by vp(etAbilityBonus). */
    @Test
    void aBlackSideAbilityMakesTheMadeKitCheaper() {
        assertEquals(1, FactoryKitGoal.blackOnlyAbilities(REFINERY), "Femtochemistry: scavenging");
        assertEquals(0, FactoryKitGoal.blackOnlyAbilities(ROBONAUT));
        BotParams none = BotParams.defaults();
        none.factoryNetwork.etAbilityBonus = 0;
        GameState g = atIcarion();
        int me = g.current;
        FactoryNetworkGoal with = new FactoryNetworkGoal(PARAMS);
        ctx(with);
        FactoryNetworkGoal without = new FactoryNetworkGoal(none);
        ctx(without);
        FactoryNetworkGoal.Assessment a = with.assess(g, me), b = without.assess(atIcarion(), me);
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.MADE) && b.detail().startsWith(FactoryNetworkGoal.MADE), a + " / " + b);
        assertEquals(b.price() - new Currency(PARAMS).vp(PARAMS.factoryNetwork.etAbilityBonus), a.price(), 1e-6, a + " / " + b);
    }

    /** Change 100: the White-Side kit aboard at our D Factory, a D robonaut in the Hand whose Black-Side reads a lower ISRU: the network makes it. */
    @Test
    void theKitAboardIsBetteredAtOurFactory() {
        GameState g = atIcarion();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of(ROBONAUT, REFINERY, GENERATOR)) p.stacks.rocket.cards.add(CardInst.patent(id, "w", Operations.newUid(g)));
        StateOps.syncRocketDry(p);
        g.decks.values().forEach(d -> { d.remove("CB060"); d.remove("CF077"); });
        p.hand.add("CB060"); // Kuck Mosquito, Black-Side Ablative Laser: ISRU 2 against the Flywheel Tractor's 3, mass 0, no support
        List<FactoryKitGoal.EtKit> ets = FactoryKitGoal.etKits(g, me, null);
        assertFalse(ets.isEmpty(), "the better kit made on Icarion");
        assertTrue(ets.get(0).kit().isru() < 3, ets.toString());
        // On the map here ISRU 3 reaches Sites as good: the Turn of the ET production buys nothing, the kit flies as it is.
        FactoryNetworkGoal plain = new FactoryNetworkGoal(PARAMS);
        ctx(plain);
        assertFalse(plain.assess(g, me).detail().startsWith(FactoryNetworkGoal.MADE), plain.assess(g, me).detail());
        // A refinery of as low an ISRU with an ability of its own (Laser-heated Pedestal Growth: -1 Size Rolls) at a high ability bonus: made.
        p.hand.clear();
        p.hand.add("CF077");
        BotParams keen = BotParams.defaults();
        keen.factoryNetwork.etAbilityBonus = 1;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(keen);
        GoalContext ctx = ctx(goal);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.MADE), a.detail());
        List<Boost> asks = goal.boosts(g, me, ctx);
        assertTrue(asks.stream().anyMatch(b -> EtProduceLeaf.NAME.equals(b.to()) && "CF077".equals(b.params().get("card"))), "the network asks the ET production itself: " + asks);
    }

    /** Change 100: a Hand robonaut a Factory of ours makes counts on its Black-Side for the robonaut goal and the research filter. */
    @Test
    void aMakeableRobonautReadsItsBlackSideIsru() {
        GameState g = atIcarion();
        int me = g.current;
        assertTrue(FactoryKitGoal.makeable(g, me, ROBONAUT));
        assertTrue(RobonautGoal.robonauts(g, me, 1).stream().anyMatch(c -> ROBONAUT.equals(c.id) && "b".equals(c.side)), "Electrophoretic Sandworm, ISRU 1");
        assertTrue(com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.matches(g, me, ROBONAUT, "isru<=1"));
        assertFalse(com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.matches(ROBONAUT, "isru<=1"), "the White-Side alone reads 3");
        Site s = StateOps.site(g, g.players.get(me).stacks.rocket.node);
        s.factory = false;
        assertFalse(FactoryKitGoal.makeable(g, me, ROBONAUT), "no D Factory of ours");
        assertFalse(RobonautGoal.robonauts(g, me, 1).stream().anyMatch(c -> ROBONAUT.equals(c.id)));
    }

    /** Change 100: several pairs a Factory makes are priced, not only the best by ISRU. */
    @Test
    void aFactoryOffersSeveralMadePairs() {
        GameState g = atIcarion();
        int me = g.current;
        Player p = g.players.get(me);
        g.decks.values().forEach(d -> { d.remove("CB060"); d.remove("CF078"); });
        p.hand.addAll(List.of("CB060", "CF078"));
        List<FactoryKitGoal.EtKit> ets = FactoryKitGoal.etKits(g, me, null);
        assertTrue(ets.size() >= 2 && ets.size() <= FactoryKitGoal.MAX_ET_PAIRS, ets.toString());
    }

    /** Change 100: the Black-Side refinery needs a generator only the Hand holds: boosted into the Rocket at the Bank, then the kit made at the Factory. */
    @Test
    void aSupportFromTheHandJoinsTheMadeKit() {
        GameState g = atIcarion();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        g.decks.values().forEach(d -> { d.remove("CB060"); d.remove("CF077"); });
        p.hand.addAll(List.of("CB060", "CF077", GENERATOR)); // Ablative Laser (no support), Laser-heated Pedestal Growth (an electric generator), Rankine Solar Dynamic
        p.stacks.rocket.node = StateOps.bankNode(p);
        com.hf4all.game.engine.FuelTrack.addFuel(p.stacks.rocket.fuel, 20, "water");
        p.aquas = 30;
        g.decks.get("reactor").clear(); // no reactor to research: the boost from home is no kit
        assertTrue(FactoryKitGoal.etKits(g, me, null).isEmpty(), "no kit made without the generator aboard");
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        GoalContext ctx = ctx(goal);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertTrue(a.detail().startsWith(FactoryNetworkGoal.MADE) && a.detail().contains("boosted aboard"), a.detail());
        List<Boost> asks = goal.boosts(g, me, ctx);
        assertTrue(asks.stream().anyMatch(b -> com.hf4all.game.bot.goals.leaf.BoostLeaf.NAME.equals(b.to()) && GENERATOR.equals(b.params().get("cards")) && "rocket".equals(b.params().get("into"))), asks.toString());
    }

    /** Seed 107 fix103 Y60: the cards made into a Rocket full of Fuel would push the Wet Mass past 32 (F3a); no made kit, and no throw out of the planner. */
    @Test
    void aRocketFullOfFuelMakesNoKit() {
        GameState g = atIcarion();
        int me = g.current;
        Player p = g.players.get(me);
        com.hf4all.game.model.Fuel f = p.stacks.rocket.fuel;
        com.hf4all.game.engine.FuelTrack.addFuel(f, com.hf4all.game.engine.FuelTrack.MAX_MASS - com.hf4all.game.engine.FuelTrack.stepToPos(f.wet).mass(), "water");
        FactoryNetworkGoal goal = new FactoryNetworkGoal(PARAMS);
        ctx(goal);
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertFalse(a.detail().startsWith(FactoryNetworkGoal.MADE), a.detail());
    }
}
