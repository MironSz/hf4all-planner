package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The Home Bernal goal: a distance that falls stage by stage, the research first, the repair of a stack that lost its generator. */
class HomeBernalGoalTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static GameState game() {
        return StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                List.of("m0", "m1", "m2", "m4"), false, true);
    }

    private static final BotParams PARAMS = BotParams.defaults();

    private static HomeBernalGoal goal() {
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        return goal;
    }

    /** Move the top card of {@code deck} (or the first one matching) into the player's Hand. */
    private static String take(GameState g, Player p, String deck, java.util.function.Predicate<String> ok) {
        for (String id : g.decks.get(deck)) {
            if (!ok.test(id)) continue;
            g.decks.get(deck).remove(id);
            p.hand.add(id);
            return id;
        }
        return null;
    }

    private static void run(GameState g, Cmd c) { Rpc.call(g, c.cmd(), c.args()); }

    @Test
    void theCoarseDistanceMovesOnlyWithAStage() {
        HomeBernalGoal goal = goal();
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        double none = goal.distance(g, me);

        take(g, p, "bernal", id -> true);
        assertNotNull(take(g, p, "generator", id -> !BernalKit.goodGenerator(g, p, id)), "a generator that does not make a Bernal fly");
        double badGen = goal.distance(g, me);
        assertEquals(2, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        // A good generator: the bundle flies (try the generators until one does, with radiators when needed).
        p.aquas = 40;
        for (String id : new ArrayList<>(g.decks.get("generator"))) {
            if (!BernalKit.goodGenerator(g, p, id)) continue;
            g.decks.get("generator").remove(id);
            p.hand.add(id);
            if (BernalKit.bestBundle(g, me) != null) break;
            p.hand.remove(id);
        }
        if (BernalKit.bestBundle(g, me) == null) take(g, p, "radiator", id -> true);
        BernalKit.Bundle b = BernalKit.bestBundle(g, me);
        assertNotNull(b, "a flyable bundle");
        goal.begin(goalContextOf(goal));
        double flyable = goal.distance(g, me);
        assertEquals(3, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        run(g, Cmd.of("actions.loadFuel", "leo", 4, "water", fig));
        double inLeo = goal.distance(g, me);
        assertEquals(4, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        Stack s = p.stacks.get(fig);
        s.node = "91";
        g.turn = Turn.fresh();
        double atOrbit = goal.distance(g, me);
        assertEquals(5, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        run(g, Cmd.of("ops.anchor", fig, Map.of(), false, false));
        assertTrue(BernalStack.hasHome(p), "anchored");
        double anchored = goal.distance(g, me);

        // The coarse distance moves only when a stage is delivered (BOT-KONCEPCJA-3, section 2).
        BotParams.HomeBernal v = PARAMS.homeBernal;
        assertEquals(v.stage("card") + v.stage("kit") + v.stage("money") + v.stage("atOrbit") + v.stage("anchored"), none, 1e-9);
        assertEquals(none - v.stage("card"), badGen, 1e-9, "the Bernal card delivers its stage, a useless generator none");
        assertEquals(v.stage("atOrbit") + v.stage("anchored"), flyable, 1e-9, "the kit and its money (40 Aquas) are in hand");
        assertEquals(flyable, inLeo, 1e-9, "the boost delivers no stage: the transport prices it");
        assertEquals(v.stage("anchored"), atOrbit, 1e-9);
        assertEquals(0, anchored, 1e-9);
        assertEquals(0, anchored);
    }

    private static com.hf4all.game.bot.GoalContext goalContextOf(HomeBernalGoal goal) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        return planner.context();
    }

    @Test
    void theFirstTurnResearchesABernal() {
        HomeBernalGoal goal = goal();
        GameState g = game();
        int me = g.current;
        List<MacroAction> ps = Proposals.of(goal, g, me, goalContextOf(goal));
        assertTrue(ps.stream().anyMatch(a -> a.label().equals("research a Bernal")), "proposals: " + ps);
    }

    @Test
    void aStackThatLostItsGeneratorInLeoGetsOneFromTheHand() {
        HomeBernalGoal goal = goal();
        var ctx = goalContextOf(goal);
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 40;
        take(g, p, "bernal", id -> true);
        List<String> goods = new ArrayList<>();
        for (String id : g.decks.get("generator")) if (BernalKit.goodGenerator(g, p, id)) goods.add(id);
        String used = null;
        for (String id : goods) {
            p.hand.add(id);
            if (BernalKit.bestBundle(g, me) != null) { used = id; break; }
            p.hand.remove(id);
        }
        assertNotNull(used, "a generator that makes the Bernal fly");
        g.decks.get("generator").remove(used);
        BernalKit.Bundle b = BernalKit.bestBundle(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        // An event takes the generator from the stack; the same kind of generator waits in the Hand.
        Stack s = p.stacks.get(fig);
        s.cards.removeIf(c -> c.crew == null && "generator".equals(GameData.get().cards.deckOf(c.id)));
        g.decks.get("generator").remove(used);
        p.hand.add(used);
        g.turn = Turn.fresh();
        assertEquals(-1, goal.assess(g, me).stage(), goal.assess(g, me).detail());
        List<MacroAction> ps = Proposals.of(goal, g, me, ctx);
        assertTrue(ps.stream().anyMatch(a -> a.label().equals("boost a generator and transfer it into the Bernal")), "proposals: " + ps);
        assertTrue(goal.boosts(g, me, ctx).stream().noneMatch(x -> com.hf4all.game.bot.goals.leaf.AquasLeaf.NAME.equals(x.to())), "the purse does");
        p.aquas = 0;
        assertTrue(goal.boosts(g, me, ctx).stream().anyMatch(x -> com.hf4all.game.bot.goals.leaf.AquasLeaf.NAME.equals(x.to())), "short of the boost's money it asks for it");
    }

    /** The Bernal comes first: its chain is not the ship's, the kit's or another card's support until a Home is anchored. */
    @Test
    void theBernalsChainIsReservedUntilAHomeIsAnchored() {
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        assertTrue(BernalKit.reserved(g, me).isEmpty(), "nothing without a Bernal");
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String gen0 = null;
        for (int i : b.handIdxs()) if ("generator".equals(GameData.get().cards.deckOf(p.hand.get(i)))) gen0 = p.hand.get(i);
        assertNotNull(gen0);
        final String generator = gen0;
        java.util.Set<String> reserved = BernalKit.reserved(g, me);
        assertTrue(reserved.contains(generator), "the bundle's generator: " + reserved);
        assertTrue(GoodRocketGoal.owned(g, me).stream().noneMatch(o -> reserved.contains(o.card().id)), "not the ship's");
        assertTrue(FactoryKitGoal.owned(g, me).stream().noneMatch(o -> reserved.contains(o.card().id)), "not the kit's");
        assertTrue(SupportChainGoal.ownedSupports(g, me).stream().noneMatch(c -> reserved.contains(c.id)), "not another card's");
        String bernal = p.hand.get(BernalKit.handIndex(p, "bernal"));
        assertTrue(SupportChainGoal.ownedSupports(g, me, bernal).stream().anyMatch(c -> c.id.equals(generator)), "the Bernal's own chain sees it");
        // A Home anchored: the Hand's supports are everyone's again.
        Stack home = Stack.at("91");
        home.cards.add(CardInst.patent(g.decks.get("bernal").remove(0), "w", 990400));
        home.anchored = 990401;
        p.stacks.set(BernalStack.KALPANA, home);
        assertTrue(BernalKit.reserved(g, me).isEmpty());
        assertTrue(GoodRocketGoal.owned(g, me).stream().anyMatch(o -> o.card().id.equals(generator)));
    }

    /** Seed 7 P0 Y4-Y13: the Bernal's own cards filled the Hand, their boost was far off, Fundraise for 10 years. A sale opens the research. */
    @Test
    void aHandFullOfTheBernalsOwnCardsSellsTheLeastNeededWhenTheAquasAreFarShort() {
        HomeBernalGoal goal = goal();
        var ctx = goalContextOf(goal);
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        // The Hand P0 held: the Bernal, a generator, its reactor, two radiators (a third one missing): every one in its chain, none
        // surplus with the radiator then on top of the deck, the limit reached.
        p.hand.clear();
        for (String id : List.of("M2B170", "CG110", "CX084", "CD103", "CD093")) {
            boolean had = false;
            for (String d : List.of("bernal", "generator", "reactor", "radiator")) had |= g.decks.get(d).remove(id);
            org.junit.jupiter.api.Assumptions.assumeTrue(had, id + " in the decks");
            p.hand.add(id);
        }
        int bi = BernalKit.handIndex(p, "bernal");
        boolean found = false;
        for (String top : new ArrayList<>(g.decks.get("radiator"))) {
            g.decks.get("radiator").remove(top);
            g.decks.get("radiator").add(0, top);
            if (!Operations.canBid(g, me) && goal.assess(g, me).stage() == 2 && HomeBernalGoal.surplusCard(g, p) == null) { found = true; break; }
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(found, "a radiator on top with which no card of the Hand is surplus");
        p.aquas = 0;
        g.turn = Turn.fresh();
        List<Boost> asks = goal.boosts(g, me, ctx);
        Boost sale = null;
        for (Boost x : asks) if (DiscardCardLeaf.NAME.equals(x.to()) && x.note() != null && x.note().startsWith("room for the next research")) sale = x;
        assertNotNull(sale, "a sale for room: " + asks);
        List<Integer> parts = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) parts.add(i);
        assertEquals(goal.leastNeeded(g, p, parts), sale.params().get("card"));
        assertNotEquals(p.hand.get(bi), sale.params().get("card"), "never the Bernal");
        p.aquas = 999;
        g.turn = Turn.fresh();
        for (Boost x : goal.boosts(g, me, ctx)) assertFalse(x.note() != null && x.note().startsWith("room for the next research"), "with the Aquas the cards go up instead: " + x);
        assertTrue(goal.boosts(g, me, ctx).stream().anyMatch(x -> TransportGoal.NAME.equals(x.to())), "off: the Bernal goes up before a bundle of it flies");

        // OT-14 (opening.bundleFirst): with the decks as they are, the boost goes up exactly when some completion of the chain flies home
        BotParams on = BotParams.defaults();
        on.opening.bundleFirst = true;
        HomeBernalGoal first = new HomeBernalGoal(on);
        GoalPlanner planner = new GoalPlanner(on, new InProcessRoutePlanner(on), null, null);
        Goals.registerFactories(planner, on);
        planner.begin(List.of(first));
        g.turn = Turn.fresh();
        Boolean flies = first.completionFlies(g, me, List.copyOf(p.hand)); // the whole Hand is the Bernal's: all of it would go up
        boolean boosts = first.boosts(g, me, planner.context()).stream().anyMatch(x -> TransportGoal.NAME.equals(x.to()));
        assertEquals(!Boolean.FALSE.equals(flies), boosts, "on: the boost follows the completion holding the cards that go up (" + flies + ")");
        // no radiator left in the game's deck: no completion flies - no boost, the least needed card is sold for room
        g.decks.get("radiator").clear();
        HomeBernalGoal empty = new HomeBernalGoal(on);
        planner = new GoalPlanner(on, new InProcessRoutePlanner(on), null, null);
        Goals.registerFactories(planner, on);
        planner.begin(List.of(empty));
        g.turn = Turn.fresh();
        assertEquals(Boolean.FALSE, empty.completionFlies(g, me, List.copyOf(p.hand)), "no radiator to complete it");
        first = empty;
        List<Boost> held = empty.boosts(g, me, planner.context());
        assertTrue(held.stream().noneMatch(x -> TransportGoal.NAME.equals(x.to())), "on: no boost of the Bernal in stage 2: " + held);
        // the room comes from a sale of a named Hand card (the surplus one, or the least needed one), never the Bernal
        Boost room = null;
        for (Boost x : held) if (DiscardCardLeaf.NAME.equals(x.to()) && p.hand.contains(x.params().get("card"))) room = x;
        assertNotNull(room, "on: a sale for room: " + held);
        assertNotEquals(p.hand.get(bi), room.params().get("card"), "never the Bernal");
    }

    /** A Bernal at LEO ready to fly, with no Aquas for its tanks, asks for the money instead of nothing (seed 7 P0 Y21-Y29: nine idle years). */
    @Test
    void aBernalReadyToFlyButShortOfTheTanksMoneyAsksForTheAquas() {
        HomeBernalGoal goal = goal();
        var ctx = goalContextOf(goal);
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        p.aquas = 0;
        g.turn = Turn.fresh();
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        assertTrue(a.detail().startsWith("fly "), a.detail());
        List<Boost> asks = goal.boosts(g, me, ctx);
        Boost aquas = asks.stream().filter(x -> com.hf4all.game.bot.goals.leaf.AquasLeaf.NAME.equals(x.to())).findFirst().orElse(null);
        assertNotNull(aquas, "an Aquas ask for the flight's tanks: " + asks);
        assertTrue(Integer.parseInt(aquas.params().get("amount")) >= 1 + PARAMS.economy.reserveAquas, aquas.toString());
        assertEquals(String.valueOf(g.year), aquas.params().get("by"), "wanted now, not by the abandon year");
    }

    /** A Bernal on a free Home Orbit, the Crew aboard, one support short and no ship to fetch it: no write-off, not stuck (seed 19 P0 Y26). */
    @Test
    void aBernalOnAFreeHomeOrbitOneSupportShortIsNeverWrittenOff() {
        HomeBernalGoal goal = goal();
        var ctx = goalContextOf(goal);
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        run(g, Cmd.of("actions.transfer", "leo", fig, List.of(loc.idx()), 0, 0));
        Stack s = p.stacks.get(fig);
        s.node = "80"; // L1, a free Home Orbit
        s.fuel = com.hf4all.game.engine.FuelTrack.create(Math.max(1, StateOps.cargoMass(p, fig)));
        // One support gone (a radiator, else a generator): the Bernal is not Operational, so it cannot anchor.
        int gone = -1;
        for (String deck : List.of("radiator", "generator")) for (int i = 0; i < s.cards.size() && gone < 0; i++) if (deck.equals(Cards.stats(s.cards.get(i)).deck)) gone = i;
        assertTrue(gone >= 0, "a support to remove: " + s.cards);
        s.cards.remove(gone);
        g.turn = Turn.fresh();
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(-1, a.stage(), a.detail());
        List<Boost> asks = goal.boosts(g, me, ctx);
        assertTrue(asks.stream().noneMatch(x -> com.hf4all.game.bot.goals.leaf.WriteOffLeaf.NAME.equals(x.to())), "one card from anchoring: no write-off: " + asks);
        assertFalse(StuckShipGoal.stuck(g, me, ctx, fig, PARAMS), "a Bernal on a free Home Orbit is not stuck");
    }

    @Test
    void aBernalWithAnEmptyTankAwayFromTheBankGetsFuelByFerry() {
        HomeBernalGoal goal = goal();
        var ctx = goalContextOf(goal);
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = HomeFixtures.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        // Stranded in the 93 belt Space with an empty tank (957 itself would be a Home Orbit to anchor in at once).
        Stack s = p.stacks.get(fig);
        s.node = "93";
        s.fuel = com.hf4all.game.engine.FuelTrack.create(Math.max(1, StateOps.cargoMass(p, fig)));
        p.aquas = 20;
        g.turn = Turn.fresh();
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        assertEquals(HomeBernalGoal.FUEL, a.missingDeck(), a.detail());
        assertTrue(a.price() < com.hf4all.game.bot.Currency.UNREACHABLE, a.detail());
        List<MacroAction> ps = Proposals.of(goal, g, me, ctx);
        assertTrue(ps.stream().anyMatch(x -> x.label().equals("ferry fuel to the Bernal")), "proposals: " + ps);
    }
}
