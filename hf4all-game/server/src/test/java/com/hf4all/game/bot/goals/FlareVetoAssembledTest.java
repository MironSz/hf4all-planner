package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Features;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 277 (sim-vs-real-12, OPN-05): the flare veto reads the Rocket a leg assembles first. Seed 82438 g79 P1 Y33 (red, a flare Event Roll
 * next): the kit stood in our Anchored Bernal at the Bank, immune there; the leg assembled it into a new Rocket and flew it to Hohmann #86,
 * the veto read no Rocket and let it go, the Y34 Solar Flare took the kit.
 */
class FlareVetoAssembledTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    private static final GoalId FROM = GoalId.of("transport", Map.of("cargo", "kit", "stack", "rocket"));

    /** The kit (Monatomic Plug Nozzle, its reactor, a radiator) in the stack at the Bank, no Rocket on the map, the Crew elsewhere. */
    private static GameState kitAtBank(Set<Integer> uids) {
        GameState g = HomeBernalGoalTest.game();
        Player p = g.players.get(g.current);
        p.stacks.rocket = null;
        String bank = StateOps.bankNode(p);
        Stack at = p.stacks.get(StateOps.STACKS.stream().filter(k -> p.stacks.get(k) != null && bank.equals(p.stacks.get(k).node)).findFirst().orElse("leo"));
        if (at == null) { at = Stack.at(bank); p.stacks.leo = at; }
        int uid = 9200;
        for (String[] c : new String[][] {{"CT051", "w"}, {"CX088", "w"}, {"CD102", "w"}}) { uids.add(uid); at.cards.add(CardInst.patent(c[0], c[1], uid++)); }
        at.cards.removeIf(c -> c.crew != null);
        return g;
    }

    private static List<MacroAction> legs(GameState g, int me, String to, FlightLeaf.Plan plan, com.hf4all.game.bot.GoalContext ctx) {
        Map<String, String> args = FlightLeaf.args("rocket", to, null);
        FlightLeaf leaf = new FlightLeaf(args, PARAMS);
        leaf.begin(ctx);
        leaf.receive(g, me, List.of(Boost.of(FROM, FlightLeaf.NAME, args, Boost.Strength.HIGH, "fly the factory kit").with(plan)));
        return leaf.propose(g, me, ctx);
    }

    private static void cycle(GameState g, boolean flare) {
        for (int c = 0; c < 12; c++) { g.cyclePos = c; if (Features.flareNextYear(g) == flare) return; }
        throw new IllegalStateException("no such Sunspot space");
    }

    @Test
    void aRocketTheLegAssemblesAtASheltedBankIsVetoedAsOneAboard() {
        Set<Integer> uids = new java.util.HashSet<>();
        GameState g = kitAtBank(uids);
        int me = g.current;
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        assertTrue(FlareShelter.sheltered(p, bank), "the Bank shelters the kit");
        FlightLeaf.Plan plan = new FlightLeaf.Plan(null, null, 0, c -> c.uid != null && uids.contains(c.uid), 0, false).leaving(true);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        var ctx = planner.context();
        RocketKit.Ship ship = RocketKit.assembled(g, me, plan.assemble(), true, ctx);
        List<CardInst> kit = new ArrayList<>(RocketKit.assembledCards(g, me, plan.assemble()));
        assertEquals(3, kit.size(), "the kit is what the leg assembles: " + kit);
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), 6, g.cyclePos);
        int checked = 0;
        for (String to : rt.reachable()) {
            RoutePlan best = rt.best(to);
            if (best == null || best.turns < 2 || FlareShelter.sheltered(p, to)) continue;
            cycle(g, false);
            List<MacroAction> calm = legs(g, me, to, plan, ctx);
            if (calm.isEmpty()) continue;
            String end = (String) calm.get(0).evidence().get(GoalPlanner.EV_FLIGHT_TO);
            if (end == null || FlareShelter.sheltered(p, end) || FlareShelter.exposed(p, kit, end, PARAMS.flare.safeRad) == 0) continue;
            cycle(g, true);
            assertTrue(legs(g, me, to, plan, ctx).isEmpty(), "a red Event Roll next: the kit stays at the Bank, the leg to " + to + " ends exposed at " + end);
            if (++checked >= 3) break;
        }
        assertTrue(checked > 0, "a leg out of the Bank that ends in open space");
    }
}
