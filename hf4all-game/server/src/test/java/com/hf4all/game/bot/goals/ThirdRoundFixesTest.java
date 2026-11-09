package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.HandHygieneLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The third round of three games: room in the Hand at the academia limit, the way home that ended in LEO without the Bank, a view
 * that died on an anchored Home over the Fuel Strip, a Bernal adrift priced as a ferry and written off while the ferry ran.
 */
class ThirdRoundFixesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoalPlanner planner(com.hf4all.game.bot.Goal... goals) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goals));
        return planner;
    }

    /** A game at our Turn with the Hand of {@code n} cards of {@code deck}. */
    private static GameState withHand(String deck, int n) {
        GameState g = HomeBernalGoalTest.game();
        Player p = g.players.get(g.current);
        p.hand.clear();
        for (int i = 0; i < n; i++) p.hand.add(g.decks.get(deck).remove(0));
        p.aquas = 40;
        g.turn = Turn.fresh();
        return g;
    }

    /** Anchors a fuel-less Home Bernal at the Cycler. */
    private static String anchorHome(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = Stack.at("91");
        s.cards.add(CardInst.patent(g.decks.get("bernal").remove(0), "w", 990400));
        s.anchored = 990401;
        p.stacks.set(BernalStack.KALPANA, s);
        return BernalStack.KALPANA;
    }

    private static Boost blocked(String deck) {
        return Boost.of(GoalId.of(AcquireCardLeaf.NAME, Map.of("deck", deck)), HandHygieneLeaf.NAME, Map.of(), Boost.Strength.HIGH, "research");
    }

    /* ---------------------------------------------------------------- hand-hygiene */

    @Test
    void theGoalIsOnOnlyAtTheAcademiaLimit() {
        HandHygieneLeaf leaf = new HandHygieneLeaf(PARAMS);
        GameState g = withHand("robonaut", 3);
        int me = g.current;
        assertFalse(leaf.active(g, me), "3 patents: research is allowed");
        assertEquals(0, leaf.distance(g, me), 1e-9);
        g.players.get(me).hand.add(g.decks.get("robonaut").remove(0));
        assertTrue(leaf.active(g, me), "4 patents: I2a");
        assertEquals(new com.hf4all.game.bot.Currency(PARAMS).turns(1), leaf.distance(g, me), 1e-9);
    }

    /** The sale serves the money, yet the room it makes counts: without it the full Hand of seed 7 P0 Y27 did not sell. */
    @Test
    void aSaleGainsTheRoomItMakes() {
        GameState g = withHand("robonaut", 4);
        int me = g.current;
        com.hf4all.game.bot.Goal aquas = new com.hf4all.game.bot.goals.leaf.AquasLeaf(60, PARAMS);
        com.hf4all.game.bot.Goal room = new HandHygieneLeaf(PARAMS);
        GoalPlanner.Decision d = planner(aquas, room).plan(g, me, List.of(aquas, room), null).turns().get(0).decisions().get(0);
        GoalPlanner.Scored sale = d.candidates().stream().filter(s -> s.action().label().startsWith("sell hand")).findFirst().orElseThrow();
        assertTrue(sale.contributions().getOrDefault(HandHygieneLeaf.NAME, 0.0) > 0, "room in the Hand: " + sale);
    }

    @Test
    void aBlockedResearchBoostsTheGoalAndOnlyThen() {
        AcquireCardLeaf leaf = new AcquireCardLeaf(Map.of("deck", "thruster"), PARAMS);
        GameState g = withHand("robonaut", 3);
        int me = g.current;
        assertTrue(leaf.boosts(g, me, null).isEmpty());
        g.players.get(me).hand.add(g.decks.get("robonaut").remove(0));
        assertFalse(AcquireCardLeaf.researchable(g, me, "thruster"), "the leaf proposes nothing");
        assertTrue(AcquireCardLeaf.available(g, me, "thruster"), "but the demand stays");
        assertEquals(HandHygieneLeaf.NAME, leaf.boosts(g, me, null).get(0).to());
        assertDoesNotThrow(() -> planner(Goals.standard(PARAMS).toArray(new com.hf4all.game.bot.Goal[0])), "the edge is declared and goes down the layer");
    }

    @Test
    void theBoostPaysOnlyWithCollectorsAndGoesToLeoBeforeAHome() {
        HandHygieneLeaf leaf = new HandHygieneLeaf(PARAMS);
        GoalPlanner planner = planner(new HomeBernalGoal(PARAMS), leaf);
        GoalContext ctx = planner.context();
        leaf.begin(ctx);
        GameState g = withHand("refinery", 4); // a robonaut has no Mass: its boost is free
        int me = g.current;
        g.players.get(me).hand.add(g.decks.get("robonaut").remove(0)); // the factory kit's pair: before a Home only a kit's cards go up
        List<MacroAction> first = leaf.propose(g, me, ctx);
        assertEquals(1, first.size(), "one boost of every planned card the purse pays for (2026-11-04): " + first);
        assertTrue(first.get(0).label().contains("to LEO"), first.get(0).label());
        MacroAction one = first.get(0);
        leaf.receive(g, me, List.of());
        double alone = leaf.manualScore(g, g, one, me);
        assertTrue(alone < 0, "no collector: only its cost, " + alone);
        leaf.receive(g, me, List.of(blocked("thruster")));
        double once = leaf.manualScore(g, g, one, me);
        assertEquals(alone + PARAMS.handHygiene.boostBonus, once, 1e-9);
        assertTrue(once > 0, "a blocked research pays for it, " + once);
        leaf.receive(g, me, List.of(blocked("thruster"), blocked("reactor"), blocked("radiator")));
        assertEquals(alone + PARAMS.handHygiene.collectorsCounted * PARAMS.handHygiene.boostBonus, leaf.manualScore(g, g, one, me), 1e-9, "at most collectorsCounted");
        assertEquals(0, leaf.manualScore(g, g, MacroAction.NOTHING, me), 1e-9);
    }

    /** Seed 41 P0 Y24-Y30 (2026-11-06): the crewless ferry asked for 2 Aquas, the Hand's cards went up to LEO with them. */
    @Test
    void roomInTheHandNeverSpendsTheAquasAnotherGoalAskedFor() {
        HandHygieneLeaf leaf = new HandHygieneLeaf(PARAMS);
        com.hf4all.game.bot.goals.leaf.AquasLeaf aquas = new com.hf4all.game.bot.goals.leaf.AquasLeaf(PARAMS);
        HomeBernalGoal hb = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = planner(hb, leaf, aquas);
        GoalContext ctx = planner.context();
        leaf.begin(ctx);
        aquas.begin(ctx);
        GameState g = withHand("refinery", 4);
        int me = g.current;
        g.players.get(me).hand.add(g.decks.get("robonaut").remove(0));
        assertEquals(1, leaf.propose(g, me, ctx).size(), "nothing asked for: the boost");
        Boost ask = Boost.of(GoalId.of(HomeBernalGoal.ID, Map.of()), com.hf4all.game.bot.goals.leaf.AquasLeaf.NAME,
                Map.of("amount", String.valueOf(g.players.get(me).aquas), "by", String.valueOf(g.year)), Boost.Strength.HIGH, "ferry");
        aquas.receive(g, me, List.of(ask));
        for (MacroAction a : leaf.propose(g, me, ctx)) assertEquals(0, a.evidence().get("handHygieneQuote"), "only what costs nothing: " + a.label());
        assertEquals(0, com.hf4all.game.bot.goals.leaf.AquasLeaf.free(g, me, ctx, null), "all of it asked for");
        assertEquals(g.players.get(me).aquas, com.hf4all.game.bot.goals.leaf.AquasLeaf.free(g, me, ctx, hb), "the asker's own ask is its to spend");
        // Change 74 (seed 47 P0 Y27-Y40): a Fundraise that pays nothing leaves the research to sell, behind this room, the only income: the whole purse.
        g.players.get(me).glories.clear();
        g.assembly.law = "honor";
        assertEquals(0, com.hf4all.game.engine.Politics.fundraiseIncome(g, me));
        assertTrue(leaf.propose(g, me, ctx).stream().anyMatch(m -> m.evidence().get("handHygieneQuote") instanceof Integer q && q > 0), "a paid boost for room again");
    }

    /** Values every card: no spare card in the Hand. */
    private record Keeper() implements com.hf4all.game.bot.Goal {
        public String id() { return "keeper"; }
        public boolean active(GameState g, int me) { return true; }
        public double importance(GameState g, int me) { return 1; }
        public double distance(GameState g, int me) { return 0; }
        @Override public double cardValue(GameState g, int me, String cardId) { return 1; }
    }

    /** Change 94 (seed 91 P0 Y10-Y18): a research barred, every card valued, no Aquas for a boost: the least valued card's sale is the way out. */
    @Test
    void aLockedHandWithNoPurseSellsTheLeastValuedCard() {
        HandHygieneLeaf leaf = new HandHygieneLeaf(PARAMS);
        GoalPlanner planner = planner(new Keeper(), leaf);
        GoalContext ctx = planner.context();
        leaf.begin(ctx);
        GameState g = withHand("refinery", 4);
        int me = g.current;
        g.players.get(me).aquas = 0;
        assertTrue(com.hf4all.game.bot.goals.leaf.AquasLeaf.spareCards(g, me, ctx).isEmpty(), "every card valued");
        leaf.receive(g, me, List.of());
        assertTrue(leaf.propose(g, me, ctx).isEmpty(), "no research barred: nothing");
        leaf.receive(g, me, List.of(blocked("reactor")));
        List<MacroAction> out = leaf.propose(g, me, ctx);
        assertEquals(1, out.size(), "the sale: " + out);
        assertTrue(out.get(0).label().contains("least valued: research barred"), out.get(0).label());
        g.players.get(me).aquas = 40;
        assertTrue(leaf.propose(g, me, ctx).stream().noneMatch(m -> m.label().startsWith("sell")), "a purse for the boost: no sale");
    }

    @Test
    void anAnchoredHomeTakesTheCardsAtDoubleCostUntilItIsFull() {
        HandHygieneLeaf leaf = new HandHygieneLeaf(PARAMS);
        GoalPlanner planner = planner(new HomeBernalGoal(PARAMS), leaf);
        GoalContext ctx = planner.context();
        leaf.begin(ctx);
        GameState g = withHand("robonaut", 4);
        int me = g.current;
        Player p = g.players.get(me);
        anchorHome(g, me);
        p.aquas = 60;
        MacroAction a = leaf.propose(g, me, ctx).get(0);
        assertTrue(a.label().contains("to the Home Bernal"), a.label());
        leaf.receive(g, me, List.of());
        // As many planned cards as the purse pays for (2026-11-04): the quote in the evidence is the doubled quote of every card boosted.
        @SuppressWarnings("unchecked") List<String> boosted = (List<String>) a.evidence().get(com.hf4all.game.bot.GoalPlanner.EV_BOOSTS);
        assertTrue(boosted.size() >= 2, "several planned cards at once: " + boosted);
        List<Operations.BoostItem> items = new ArrayList<>();
        for (String id : boosted) items.add(new Operations.BoostItem(p.hand.indexOf(id), null));
        assertEquals(Operations.boostQuote(com.hf4all.game.bot.Sim.asCurrent(g, me), items, true, null), a.evidence().get("handHygieneQuote"), "the doubled quote: " + a.evidence());
        assertTrue(p.hand.indexOf(boosted.get(0)) == cheapest(g, me) || boosted.size() == p.hand.size(), "the cheapest first: " + boosted);
        Stack home = p.stacks.get(BernalStack.homeKey(p));
        List<String> robonauts = new ArrayList<>(g.decks.get("radiator"));
        for (String id : robonauts) {
            if (StateOps.cargoMass(p, BernalStack.homeKey(p)) >= FuelTrack.MAX_MASS) break;
            home.cards.add(CardInst.patent(id, "w", 990500 + home.cards.size()));
        }
        assertTrue(leaf.propose(g, me, ctx).isEmpty(), "no room left on the Home at " + StateOps.cargoMass(p, BernalStack.homeKey(p)));
    }

    /** The Hand index with the cheapest single boost. */
    private static int cheapest(GameState g, int me) {
        GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
        int best = 0, low = Integer.MAX_VALUE;
        for (int i = 0; i < c.players.get(me).hand.size(); i++) {
            int q = Operations.boostQuote(c, List.of(new Operations.BoostItem(i, null)), true, null);
            if (q < low) { low = q; best = i; }
        }
        return best;
    }

    @Test
    void aContractOrABernalCardIsNeverBoostedForRoom() {
        HandHygieneLeaf leaf = new HandHygieneLeaf(PARAMS);
        GoalPlanner planner = planner(leaf);
        leaf.begin(planner.context());
        GameState g = withHand("bernal", 2);
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.add(g.decks.get("thruster").remove(0));
        p.hand.add(g.decks.get("thruster").remove(0));
        assertEquals(4, Contracts.patentHand(p));
        // Two Bernal cards and two thrusters no goal values: the sale's business - unless a thruster has Mass 0, which goes up for free (2026-11-04).
        for (MacroAction a : leaf.propose(g, me, planner.context())) {
            @SuppressWarnings("unchecked") List<String> ids = (List<String>) a.evidence().get(com.hf4all.game.bot.GoalPlanner.EV_BOOSTS);
            for (String id : ids) {
                assertFalse("bernal".equals(GameData.get().cards.deckOf(id)), "a Bernal card never goes up for room: " + a.label());
                assertEquals(0, com.hf4all.game.engine.Cards.massOf(CardInst.patent(id, "w", 0)), "an unwanted card goes up only for free: " + a.label());
            }
        }
    }

    /**
     * Seed 7 P0 Y24, seed 19 P1 Y3: the boost for room took a card of the bundle that was being put together; seed 7 Y3-Y15: thrusters
     * merely valued toward a target ship went up while the Bernal waited for the Aquas. Before a Home only a chosen kit's cards go up.
     */
    @Test
    void beforeAHomeOnlyAKitsCardsGoUpForRoom() {
        HandHygieneLeaf leaf = new HandHygieneLeaf(PARAMS);
        GoalPlanner planner = planner(new HomeBernalGoal(PARAMS), new CruiseEngineGoal(PARAMS), leaf);
        leaf.begin(planner.context());
        GameState g = withHand("robonaut", 1);
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 60;
        p.hand.add(g.decks.get("bernal").remove(0));
        p.hand.add(g.decks.get("generator").remove(0));
        p.hand.add(g.decks.get("radiator").remove(0));
        p.hand.add(g.decks.get("radiator").remove(0));
        assertEquals(5, Contracts.patentHand(p));
        List<MacroAction> before = leaf.propose(g, me, planner.context());
        String robonaut = GameData.get().cards.def(p.hand.get(0)).front().name;
        assertEquals(1, before.size(), "only the factory kit's robonaut, not the Bernal's decks: " + before);
        assertTrue(before.get(0).label().contains(robonaut), before.get(0).label());
        p.hand.remove(0);
        p.hand.add(g.decks.get("thruster").remove(0));
        List<MacroAction> thruster = leaf.propose(g, me, planner.context());
        for (MacroAction a : thruster) assertFalse(a.label().contains("Bernal") || !a.label().contains(GameData.get().cards.def(p.hand.get(p.hand.size() - 1)).front().name), a.label());
        boolean inKit = HandHygieneLeaf.plannedKits(g, me, planner.context()).contains(p.hand.get(p.hand.size() - 1));
        boolean free = com.hf4all.game.engine.Cards.massOf(CardInst.patent(p.hand.get(p.hand.size() - 1), "w", 0)) == 0; // a Mass-0 card rides along for free (2026-11-04)
        assertEquals(inKit || free, !thruster.isEmpty(), "a thruster goes up only as the cruise engine's chosen kit, or for free: " + thruster);
        anchorHome(g, me);
        p.hand.remove(p.hand.size() - 1);
        p.hand.add(g.decks.get("robonaut").remove(0));
        assertFalse(leaf.propose(g, me, planner.context()).isEmpty(), "with a Home the kit cards go up");
    }

    /* ---------------------------------------------------------------- the LEO trap */

    /** Seed 19 P0 Y28, seed 11 P0 Y77: once a Home is anchored LEO has no Aquas (2B3a), a way home does not end there. */
    @Test
    void aWayHomeNeverEndsInLeoOnceAHomeIsAnchored() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        anchorHome(g, me);
        Player p = g.players.get(me);
        GoalPlanner planner = planner(new HomeBernalGoal(PARAMS));
        RocketKit.Ship ship = RocketKit.crewShip(g, me, planner.context());
        if (ship == null) return; // no Rocket that flies in this seed: nothing to route
        var back = RocketKit.returnHome(g, me, planner.context(), ship);
        if (back != null) assertEquals(StateOps.bankNode(p), back.end);
    }


    /* ---------------------------------------------------------------- an anchored Home over the Fuel Strip */

    /** Seed 19 Y57: {@code Dry Mass 36 does not fit on the Fuel Strip}, the game died in its view. */
    @Test
    void aHomeOverTheFuelStripIsOnlyReadNotCreated() {
        GameState g = withHand("robonaut", 0);
        int me = g.current;
        Player p = g.players.get(me);
        String key = anchorHome(g, me);
        Stack home = p.stacks.get(key);
        for (String id : List.copyOf(g.decks.get("radiator"))) {
            home.cards.add(CardInst.patent(id, "w", 990600 + home.cards.size()));
            if (StateOps.cargoMass(p, key) > FuelTrack.MAX_MASS) break;
        }
        assertTrue(StateOps.cargoMass(p, key) > FuelTrack.MAX_MASS, "mass " + StateOps.cargoMass(p, key));
        assertNull(home.fuel);
        assertDoesNotThrow(() -> ViewModel.of(g));
        assertEquals(FuelTrack.MAX_MASS, FuelTrack.preview(StateOps.cargoMass(p, key)).dry);
        assertTrue(FuelTrack.preview(StateOps.cargoMass(p, key)).dry > FuelTrack.MAX_DRY_TO_MOVE, "nothing on it flies");
    }

    /* ---------------------------------------------------------------- a Bernal adrift */

    /** At 91 with its only generator gone: stage -1, the ferry. */
    private static GameState adrift(HomeBernalGoal goal) {
        GameState g = BernalBeltTest.at91(false);
        Stack s = BernalKit.bernalStack(g.players.get(g.current));
        s.cards.removeIf(c -> !BernalStack.isBernalCard(c) && c.crew == null);
        return g;
    }

    /** Seed 19 P1 Y27: a generator lost at the belt priced as a ferry that never came. */
    @Test
    void aSupportWhoseLossLeavesNoThrustCostsTheRebuild() {
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        planner(goal);
        GameState g = BernalBeltTest.at91(false);
        int me = g.current;
        Stack s = BernalKit.bernalStack(g.players.get(me));
        String key = BernalKit.keyOf(g.players.get(me), s);
        CardInst generator = s.cards.stream().filter(c -> !BernalStack.isBernalCard(c)).findFirst().orElseThrow();
        assertEquals(goal.rebuild(g, me, key), goal.beltLoss(g, me, key, "93", List.of(generator)), 1e-9);
    }

    /** Seed 19 P1 Y29: the card researched for the ferry was sold as spare. */
    @Test
    void theCardABernalAdriftLacksIsNotSpare() {
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        planner(goal);
        GameState g = adrift(goal);
        int me = g.current;
        GameState flies = BernalBeltTest.at91(false);
        String id = g.decks.get("generator").stream().filter(c -> goal.cardValue(flies, me, c) == 0).findFirst().orElseThrow();
        assertTrue(goal.cardValue(g, me, id) > 0, "worth 0 to a stack that flies, not to this one: " + id);
    }

    /** Seed 19 P1 Y31: stuck-ship wrote the Bernal off while the ferry was under way. */
    @Test
    void aBernalInRepairIsNotStuckUnlessTheRepairIsDearerThanTheRebuild() {
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner with = planner(goal);
        GameState g = adrift(goal);
        int me = g.current;
        String key = BernalKit.keyOf(g.players.get(me), BernalKit.bernalStack(g.players.get(me)));
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(-1, a.stage(), a.detail());
        assertTrue(a.price() < goal.rebuild(g, me, key), a.detail() + " " + a.price());
        assertFalse(StuckShipGoal.stuck(g, me, with.context(), key, PARAMS), a.detail());
        GoalPlanner without = planner();
        assertTrue(StuckShipGoal.stuck(g, me, without.context(), key, PARAMS), "without the repair it has no help in reach");
    }
}
