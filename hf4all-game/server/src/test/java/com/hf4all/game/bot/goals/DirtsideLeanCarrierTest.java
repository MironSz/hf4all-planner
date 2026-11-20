package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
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
 * Change 170 (B030, the user's choice of 2026-11-10 "Lean carrier"): loop g24-s92919, replay of state-y48, P0 at the start of Y76
 * (fixtures/dirtside-lean-y76.json). The Rocket at the Home Bernal's Space 91 holds a Monatomic Plug Nozzle (1.5 fuel per Burn), a promoted
 * Solem Medusa TW kit and 7 water FTs (Dry Mass 23); the Operational second Bernal (Stanford, L4 Antimatter Factory) adds 9 - the 32 limit,
 * no engine at all, and the bot waited Y75-Y84.
 */
class DirtsideLeanCarrierTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    @Test
    void aHeavyRocketParksItsOtherCardsAndFTsAndFliesTheSecondBernalAsItStands() throws Exception {
        GameState g = Json.read(new String(DirtsideLeanCarrierTest.class.getClassLoader().getResourceAsStream("fixtures/dirtside-lean-y76.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null; // the Budget Cuts decision of the dump
        g.current = 0;
        int me = 0;
        DirtsideBernalGoal goal = new DirtsideBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        assertNotNull(s, "the second Bernal");
        assertEquals(List.of("aboard", "atAnchorage", "anchored", "promoted"), goal.stagesLeft(g, me));
        assertNull(goal.carrier(g, me, s.cards), "the whole Rocket with its FTs cannot carry it");
        List<CardInst> keep = goal.leanKeep(g, me, s.cards);
        assertNotNull(keep, "a lean carrier");
        assertTrue(keep.stream().anyMatch(c -> GameData.get().cards.def(c.id).front().name.equals("Monatomic Plug Nozzle")), "the thrifty engine stays: " + keep);
        assertTrue(goal.status(g, me).contains("lean carrier"), goal.status(g, me));

        // the parking: the Rocket's other cards and all its FTs to the Home Bernal
        Boost park = goal.boosts(g, me, planner.context()).stream().filter(b -> TransferLeaf.NAME.equals(b.to()) && "all".equals(b.params().get("fts"))).findFirst().orElse(null);
        assertNotNull(park, "the parking ask");
        assertEquals("rocket", park.params().get("from"));
        GameState parked = run(new TransferLeaf(park.params(), PARAMS), g, me, planner);
        Stack r = parked.players.get(me).stacks.rocket;
        assertEquals(0, r.allFts(), "the FTs parked");
        assertEquals(keep.size(), r.cards.size(), "only the lean set aboard");
        assertTrue(goal.carrierReady(parked, me, BernalKit.bernalStack(parked.players.get(me))), "the lean Rocket carries it");
        assertTrue(goal.distance(parked, me) < goal.distance(g, me) - 1e-9, "the parking scores");

        // the loading
        Boost load = goal.boosts(parked, me, planner.context()).stream().filter(b -> b.note() != null && b.note().startsWith("load the second Bernal")).findFirst().orElse(null);
        assertNotNull(load, "the loading ask");
        GameState aboard = run(new TransferLeaf(load.params(), PARAMS), parked, me, planner);
        assertTrue(DirtsideBernalGoal.aboard(aboard.players.get(me)));
        assertEquals(List.of("atAnchorage", "anchored", "promoted"), goal.stagesLeft(aboard, me));

        // the flight on the Rocket as it stands: nothing assembled at the Bank (the parked TW kit), the Crew left at the Home Bernal
        Boost fly = goal.boosts(aboard, me, planner.context()).stream().filter(b -> TransportGoal.NAME.equals(b.to())).findFirst().orElse(null);
        assertNotNull(fly, "the transport ask");
        FlightLeaf.Plan plan = ((TransportGoal.Plan) fly.payload()).flight();
        assertTrue(plan.leaveCrew(), "the Crew stays");
        for (CardInst c : aboard.players.get(me).stacks.get(BernalStack.homeKey(aboard.players.get(me))).cards) assertFalse(plan.assemble().test(c), "nothing assembled: " + c.id);
        TransportGoal t = new TransportGoal(fly.params(), PARAMS);
        t.begin(planner.context());
        t.receive(aboard, me, List.of(fly));
        Boost leg = t.boosts(aboard, me, planner.context()).stream().filter(b -> FlightLeaf.NAME.equals(b.to())).findFirst().orElseThrow();
        FlightLeaf f = new FlightLeaf(leg.params(), PARAMS);
        f.begin(planner.context());
        f.receive(aboard, me, List.of(leg));
        GameState flown = runFirst(f.propose(aboard, me, planner.context()), aboard, me);
        assertTrue(t.distance(flown, me) < t.distance(aboard, me) - 1e-9, "the flight scores: " + t.distance(aboard, me) + " -> " + t.distance(flown, me));
    }

    private static GameState run(TransferLeaf leaf, GameState g, int me, GoalPlanner planner) {
        return runFirst(leaf.propose(g, me, planner.context()), g, me);
    }

    private static GameState runFirst(List<MacroAction> props, GameState g, int me) {
        assertFalse(props.isEmpty(), "a proposal");
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(props.get(0).run(sim), "it runs: " + props.get(0).label());
        return sim.state();
    }

    /** Hub HUB-23: j5-s89026 Y73 / j5-s30888 Y76 - the lean carrier DP-04 finds holds the Crew, which has no card def; the status note threw and ended both games. */
    @Test
    void theStatusNoteNamesACrewInTheLeanCarrier() throws Exception {
        GameState g = Json.read(new String(DirtsideLeanCarrierTest.class.getClassLoader().getResourceAsStream("fixtures/j5-s89026-y73.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        BotParams hp = BotParams.parse(PARAMS.toJson());
        hp.dirtside.pathEnabled = true;
        hp.dirtside.pathBuilt = true;
        hp.dirtside.pathHomeCarrier = true;
        DirtsideBernalGoal goal = new DirtsideBernalGoal(hp);
        GoalPlanner planner = new GoalPlanner(hp, new InProcessRoutePlanner(hp), null, null);
        Goals.registerFactories(planner, hp);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        String st = goal.status(g, 0);
        assertNotNull(st);
        assertTrue(st.contains("Crew"), st);
    }
}
