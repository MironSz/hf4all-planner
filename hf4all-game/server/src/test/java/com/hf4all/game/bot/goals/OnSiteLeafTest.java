package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.bot.goals.leaf.ElevatorLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.IndustrializeLeaf;
import com.hf4all.game.bot.goals.leaf.PromoteLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The seven leaves of the Operations on the spot (BOT-KONCEPCJA-3, section 3) and the Colonists' free actions (section 5, 2C1). */
class OnSiteLeafTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final Currency CUR = new Currency(PARAMS);
    /** Colonists (2C1): a Prospector, an Engineer, an Industrialist. */
    private static final String CALYPSO = "M2C180", SIREN = "M2C181", MALCOLM = "M2C183";
    /** C-type radiators (an ET production at a C Factory). */
    private static final String RAD = "CD092", RAD2 = "CD094";

    private static GoalContext context() { return new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null).context(); }

    @SuppressWarnings("unchecked")
    private static <T extends Goal> T leaf(GoalFactory f, Map<String, String> args, GameState g, int me, GoalContext ctx) {
        Goal leaf = f.create(f.identity(args));
        leaf.begin(ctx);
        leaf.receive(g, me, List.of(Boost.of(GoalId.of("booster"), f.name(), args, Boost.Strength.HIGH, null)));
        return (T) leaf;
    }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static boolean run(Simulator sim, MacroAction a) {
        boolean ok = a.run(sim);
        sim.resolvePending();
        return ok;
    }

    /** The Crew moved from the Bank stack into a Rocket at {@code node} with fuel. */
    private static Stack crewRocket(GameState g, int me, String node) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(node);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        return r;
    }

    @Test
    void anchorLeafAnchorsAndAnIndustrialistDoesItForFree() {
        GoalContext ctx = context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = ClaimsGloryGoalTest.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, fig).args());
        g.turn = Turn.fresh();
        AnchorLeaf a = leaf(AnchorLeaf.factory(PARAMS), AnchorLeaf.args(fig, "91"), g, me, ctx);
        assertEquals(CUR.turns(1), a.distance(g, me), 1e-9, "in LEO: waits for its flight");
        assertTrue(a.propose(g, me, ctx).isEmpty());
        p.stacks.get(fig).node = "91";
        assertEquals(0, a.distance(g, me), 1e-9, "there and the anchoring possible");
        List<MacroAction> ps = a.propose(g, me, ctx);
        assertEquals(1, ps.size());
        g.turn.op = "fundraise";
        assertTrue(a.propose(g, me, ctx).isEmpty(), "the Operation used, no Industrialist");
        p.stacks.get(fig).cards.add(card(g, MALCOLM, "w"));
        ps = a.propose(g, me, ctx);
        assertEquals(1, ps.size(), "the Industrialist's free action");
        assertTrue(ps.get(0).label().endsWith("(the Industrialist's free action)"), ps.get(0).label());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(BernalStack.hasHome(sim.state().players.get(me)), "anchored");
        assertEquals("fundraise", sim.state().turn.op, "the Operation is the Fundraise's still");
        assertTrue(a.satisfies(sim.state(), me, a.params()));
    }

    /** A Site the Crew's Rocket can prospect, with the Crew there (the Rocket stack), or null. */
    private static String prospectableSite(GameState g, int me) {
        for (var n : GameData.get().map.sites()) {
            if (Operations.isLuna(n.id)) continue;
            GameState t = com.hf4all.game.bot.Sim.copy(g);
            crewRocket(t, me, n.id);
            if (FreeActions.prospectOption(t, me, n.id) != null) return n.id;
        }
        return null;
    }

    @Test
    void claimLeafProspectsAndAProspectorProspectsForFreeFromFreeActions() {
        GoalContext ctx = context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        String site = prospectableSite(g, me);
        assertNotNull(site, "a Site the Crew can prospect");
        Stack r = crewRocket(g, me, site);
        ClaimLeaf c = leaf(ClaimLeaf.factory(PARAMS), ClaimLeaf.args("rocket", site), g, me, ctx);
        assertEquals(0, c.distance(g, me), 1e-9);
        List<MacroAction> ps = c.propose(g, me, ctx);
        assertEquals(1, ps.size(), "proposals: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(c.satisfies(sim.state(), me, c.params()), "claimed (the best dice)");

        g.turn.op = "fundraise";
        assertTrue(c.propose(g, me, ctx).isEmpty(), "the Operation used, no Prospector");
        r.cards.add(card(g, CALYPSO, "w"));
        assertTrue(ColonistUse.freeProspector(g, me, site));
        ps = c.propose(g, me, ctx);
        assertEquals(1, ps.size());
        assertTrue(ps.get(0).label().endsWith("(the Prospector's free action)"), ps.get(0).label());
        Simulator free = new Simulator(g, me, PARAMS);
        assertEquals(1, FreeActions.freeProspects(free), free.lastRefusal());
        Site s = free.state().sites.get(site);
        assertTrue(s.claim != null && s.claim == me, "the free prospect always runs");
        assertEquals("fundraise", free.state().turn.op);
        assertEquals(0, FreeActions.freeProspects(free), "once per Turn");
    }

    /** The cards of a working factory kit (the Factory goal's own choice) as stack cards. */
    private static List<CardInst> kit(GameState g, int me) {
        FactoryNetworkGoal fg = new FactoryNetworkGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        planner.begin(List.of(fg));
        Player p = g.players.get(me);
        List<String> hand = new ArrayList<>(p.hand);
        for (String d : List.of("robonaut", "refinery", "generator", "reactor", "radiator")) p.hand.addAll(g.decks.get(d));
        FactoryKitGoal.Kit kit = fg.kit(g, me);
        assertTrue(kit.complete(), "a robonaut + refinery pair works");
        List<CardInst> out = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) out.add(com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(o.card()), CardInst.class));
        p.hand.clear();
        p.hand.addAll(hand);
        return out;
    }

    @Test
    void industrializeLeafBuildsTheFactoryAndAnIndustrialistDoesItForFree() {
        GoalContext ctx = context();
        GameState base = HomeBernalGoalTest.game();
        int me = base.current;
        List<CardInst> cards = kit(base, me);
        for (var n : GameData.get().map.sites()) {
            GameState g = com.hf4all.game.bot.Sim.copy(base);
            Stack r = crewRocket(g, me, n.id);
            r.cards.addAll(cards);
            StateOps.syncRocketDry(g.players.get(me));
            StateOps.site(g, n.id).claim = me;
            IndustrializeLeaf leaf = leaf(IndustrializeLeaf.factory(PARAMS), Map.of("site", n.id), g, me, ctx);
            List<MacroAction> ps = leaf.propose(g, me, ctx);
            if (ps.isEmpty()) continue;
            assertEquals(0, leaf.distance(g, me), 1e-9);
            g.turn.op = "fundraise";
            assertTrue(leaf.propose(g, me, ctx).isEmpty(), "the Operation used, no Industrialist");
            r.cards.add(card(g, MALCOLM, "w"));
            ps = leaf.propose(g, me, ctx);
            assertEquals(1, ps.size());
            assertTrue(ps.get(0).label().endsWith("(a free action)"), ps.get(0).label());
            Simulator sim = new Simulator(g, me, PARAMS);
            assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
            assertTrue(leaf.satisfies(sim.state(), me, leaf.params()), "our Factory");
            assertEquals("fundraise", sim.state().turn.op);
            return;
        }
        throw new AssertionError("no Site where the kit industrializes");
    }

    @Test
    void colonyLeafFoundsTheColonyWithTheCrew() {
        GoalContext ctx = context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        String site = "341";
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
        ColonyLeaf c = leaf(ColonyLeaf.factory(PARAMS), Map.of("site", site), g, me, ctx);
        assertEquals(CUR.turns(1), c.distance(g, me), 1e-9, "the Crew is at home");
        crewRocket(g, me, site);
        assertEquals(0, c.distance(g, me), 1e-9);
        List<MacroAction> ps = c.propose(g, me, ctx);
        assertEquals(1, ps.size(), "proposals: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(c.satisfies(sim.state(), me, c.params()));
    }

    @Test
    void promoteLeafPromotesAtOurColony() {
        GoalContext ctx = context();
        GameState g = StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                List.of("m0", "m1", "m2"), false, true); // no Module 4: its augmentations would block the promotion (4C7e)
        int me = g.current;
        Player p = g.players.get(me);
        String aristarchus = "114";
        Site s = StateOps.site(g, aristarchus);
        s.claim = me;
        s.factory = true;
        s.colony = true;
        CardInst gw = card(g, "M1W161", "b"); // a GW thruster, dome H
        Stack out = Stack.at(aristarchus);
        out.cards.add(gw);
        p.stacks.out1 = out;
        PromoteLeaf pr = leaf(PromoteLeaf.factory(PARAMS), Map.of("card", String.valueOf(gw.uid), "at", aristarchus), g, me, ctx);
        assertEquals(0, pr.distance(g, me), 1e-9);
        List<MacroAction> ps = pr.propose(g, me, ctx);
        assertEquals(1, ps.size(), "proposals: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(pr.satisfies(sim.state(), me, pr.params()), "the Purple-Side");
    }

    @Test
    void elevatorLeafBuildsTheMarsElevator() {
        GoalContext ctx = context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        String arsia = "341", phobos = "260";
        Site s = StateOps.site(g, arsia);
        s.claim = me;
        s.factory = true;
        Stack f = Stack.at(phobos);
        f.cards.add(card(g, "M1F163", "b"));
        p.stacks.freighter = f;
        ElevatorLeaf e = leaf(ElevatorLeaf.factory(PARAMS), Map.of("site", arsia), g, me, ctx);
        assertEquals(0, e.distance(g, me), 1e-9);
        List<MacroAction> ps = e.propose(g, me, ctx);
        assertEquals(1, ps.size(), "proposals: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(Elevators.built(sim.state(), "mars"), "built (the best dice)");
        assertTrue(e.satisfies(sim.state(), me, e.params()));
    }

    @Test
    void etProduceLeafMakesTheCardWithAnEngineersExtra() {
        GoalContext ctx = context();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        String site = null;
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && "C".equals(n.spec) && n.syn == null) { site = n.id; break; }
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
        Stack out = Stack.at(site);
        out.cards.add(card(g, SIREN, "w")); // an Engineer
        p.stacks.out1 = out;
        p.hand.clear();
        p.hand.addAll(List.of(RAD, RAD2));
        assertEquals(1, ColonistUse.engineersAt(g, me, site));
        EtProduceLeaf et = leaf(EtProduceLeaf.factory(PARAMS), Map.of("site", site, "card", RAD), g, me, ctx);
        assertEquals(0, et.distance(g, me), 1e-9);
        List<MacroAction> ps = et.propose(g, me, ctx);
        assertEquals(1, ps.size(), "proposals: " + ps);
        assertTrue(ps.get(0).label().endsWith("(+1 by the Engineers)"), ps.get(0).label());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(run(sim, ps.get(0)), sim.lastRefusal());
        assertTrue(sim.state().players.get(me).hand.isEmpty(), "both radiators made");
        assertTrue(et.satisfies(sim.state(), me, et.params()));
        assertFalse(et.satisfies(g, me, et.params()));
    }
}
