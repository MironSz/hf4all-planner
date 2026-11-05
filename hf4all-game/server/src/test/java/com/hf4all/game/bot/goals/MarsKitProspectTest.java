package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The position of the seed-7 replay of 2026-11-04 (year 39, P0): a Rocket with a complete factory kit (Flywheel Tractor, ISRU 3) and the
 * Crew on Mars: Arsia Mons caves (341, Hydration 3), every card Operational - and the plan had no prospect candidate for ten Turns. The
 * engine's prospect options, the free-action lookup and the claim leaf's proposal, taken apart on a rebuilt position.
 */
class MarsKitProspectTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    static GameState game() {
        return StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                List.of("m0", "m1", "m2"), false, true);
    }

    /**
     * The replay's Rocket on Mars 341: Ablative Plate, Optoelectric Nuclear Battery, Flywheel Tractor, ISRU Sabatier, Catalyzed Fission Scintillator,
     * D-T Gun Fusion - and an SS / NaK Pumped Loop (3 Therms) where the replay had a Li Heatsink Fountain: the fountain's 1 Therm after its first use
     * was the replay's trouble (change 36), this kit prospects.
     */
    static Stack marsRocket(GameState g, int me) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        crew.onboard = "x"; // the replay's Crew carried the L4 Antimatter Factory's On-Board reactor (2B4a): the exotic reactor the Scintillator needs
        Stack r = Stack.at("341");
        r.cards.add(crew);
        int uid = 1017;
        for (String id : List.of("CX091", "CT052", "CG120", "CB059", "CD093", "CF075", "CG114")) {
            CardInst c = CardInst.patent(id, "w", uid++);
            if ("CD093".equals(id)) c.orient = "heavy";
            r.cards.add(c);
        }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 12, "water");
        return r;
    }

    /** A kit whose only cooling is a heatsink fountain is no kit: the fountain flips to 1 Therm on its first use, the prospect (seed 19 P0 Y48-Y60). */
    @Test
    void aKitCooledByAHeatsinkFountainAloneDoesNotCount() {
        GameState g0 = game();
        int me = g0.current;
        Player p = g0.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g0, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at("341");
        r.cards.add(crew);
        int uid = 1019;
        for (String id : List.of("CB063", "CD102", "CX083", "CX084", "CF070")) { // the seed-19 kit: a Mass Driver robonaut, the Li Heatsink Fountain, two reactors, a refinery
            CardInst c = CardInst.patent(id, "w", uid++);
            if ("CD102".equals(id)) c.orient = "heavy";
            r.cards.add(c);
        }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        GameState g = Sim.asCurrent(g0, me);
        String zone = GameData.get().map.zoneOf("341");
        Cards.Analysis heavy = Cards.analyze(r.cards, zone);
        for (int i = 0; i < r.cards.size(); i++) assertTrue(Cards.operational(heavy, i), "with the fountain heavy everything works: " + r.cards.get(i).id + " " + heavy.reasons.get(i));
        List<CardInst> used = new ArrayList<>();
        for (CardInst c : r.cards) used.add(FactoryKitGoal.afterFirstUse(c));
        Cards.Analysis light = Cards.analyze(used, zone);
        assertTrue(java.util.stream.IntStream.range(0, used.size()).anyMatch(i -> !Cards.operational(light, i)), "once used, the fountain's 1 Therm leaves a card without cooling");
        assertNull(FactoryKitGoal.kitIn(g, me, r, zone), "no kit: its first use kills it");
    }

    @Test
    void theKitOnMarsCanProspectAndTheClaimLeafProposesIt() {
        GameState g0 = game();
        int me = g0.current;
        Stack r = marsRocket(g0, me);
        GameState g = Sim.asCurrent(g0, me);
        String zone = GameData.get().map.zoneOf("341");
        Cards.Analysis an = Cards.analyze(r.cards, zone);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < r.cards.size(); i++) sb.append(r.cards.get(i).id).append(" op=").append(Cards.operational(an, i)).append(' ').append(an.reasons.get(i)).append("; ");
        for (int i = 0; i < r.cards.size(); i++) assertTrue(Cards.operational(an, i), sb.toString());
        FactoryKitGoal.Kit kit = FactoryKitGoal.kitIn(g, me, r, zone);
        assertNotNull(kit, "a complete kit aboard");
        assertEquals(3, kit.isru());
        assertTrue(FactoryNetworkGoal.claimable(g, me, "341", kit.isru()), "the goal's view: claimable");
        List<Operations.ProspectOpt> opts = Operations.prospectOptions(g);
        assertFalse(opts.isEmpty(), "the engine offers a prospect");
        assertTrue(opts.stream().anyMatch(o -> o.targets.contains("341")), "of Mars 341: " + opts.stream().map(o -> o.name + " " + o.targets).toList());
        assertNotNull(FreeActions.prospectOption(g, me, "341"));
        GoalContext ctx = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null).context();
        ClaimLeaf leaf = new ClaimLeaf(ClaimLeaf.args("rocket", "341"), PARAMS);
        leaf.begin(ctx);
        assertEquals(0, leaf.distance(g, me), 1e-9, "there, and the prospect is possible");
        List<MacroAction> ps = leaf.propose(g, me, ctx);
        assertEquals(1, ps.size(), "proposals: " + ps);
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(ps.get(0).run(sim), sim.lastRefusal());
    }
}
