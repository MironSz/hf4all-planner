package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Idle-plan (2026-11-18): the switches of {@code BotParams.Idle}, each off by default, on fixtures from the real idle states of the j1 / f1
 * rounds. IP-01 the kit ship counts the good rocket's kit the factory kit's boost brings up; IP-02 the ETA of a kit made at our Factory.
 */
class IdlePlanTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private record Bot(GoalPlanner planner, List<Goal> goals, FactoryNetworkGoal net) {}

    /** The loop games' parameters (the plan framework on), as {@code loop-games/merged/merged.json} sets them. */
    private static BotParams base() {
        BotParams p = BotParams.defaults();
        p.projects.enabled = true;
        p.projects.gw.enabled = true;
        p.projects.commit.enabled = true;
        return p;
    }

    private static Bot bot(BotParams params) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        List<Goal> goals = Goals.standard(params);
        planner.begin(goals);
        FactoryNetworkGoal net = null;
        for (Goal x : goals) if (x instanceof FactoryNetworkGoal fn) net = fn;
        return new Bot(planner, goals, net);
    }

    private static GameState fixture(String name, int me) {
        return Sim.asCurrent(Json.read(TestSupport.fixture(name).toString(), GameState.class), me);
    }

    private static boolean asksKitBoost(Bot b, GameState g, int me) {
        for (Goal x : b.goals()) {
            if (!(x instanceof FactoryNetworkGoal)) continue;
            for (Boost ask : x.boosts(g, me, b.planner().context())) if ("factory-kit".equals(ask.to())) {
                // the network's ask reaches the kit capability: its own asks hold the boost
                FactoryKitGoal kitGoal = new FactoryKitGoal(ask.params(), b.planner().context().params());
                kitGoal.begin(b.planner().context());
                for (Boost k : kitGoal.boosts(g, me, b.planner().context())) if (k.note() != null && k.note().startsWith("boost the factory kit")) return true;
            }
        }
        return false;
    }

    /**
     * IP-01: f1-s12230 P1 Y60 (loop-games/opening-tempo/runs/f1-s12230/state-y60.json) - the kit [Blackbody-pumped Laser, Basalt Fiber
     * Spinning, Pebble Bed Fission, Steel / Pb-Bi Pumped Loop] complete, 30 Aquas, no Rocket; the good rocket's kit is Monatomic Plug Nozzle on
     * the Home Bernal with Pebble Bed Fission from the Hand. Off: no ship for the kit, no boost asked (ten idle years in the game). On: the
     * kit flies on that thruster and its boost is asked.
     */
    @Test
    void theKitFliesOnTheRocketKitItsBoostBringsUp() {
        int me = 1;
        GameState g = fixture("f1-s12230-y60.json", me);
        Bot off = bot(base());
        FactoryKitGoal.Kit kit = off.net().kit(g, me);
        assertTrue(kit.complete());
        assertEquals(2, off.net().assess(g, me).stage());
        assertFalse(FactoryNetworkGoal.kitFlies(g, me, kit, off.planner().context()), "off: no ship for the kit (the game's reading)");
        assertFalse(asksKitBoost(off, g, me), "off: the kit waits in the Hand");

        BotParams p = base();
        p.idle.kitShipShared = true;
        Bot on = bot(p);
        assertFalse(FactoryNetworkGoal.sharedRocketKit(g, me, kit, on.planner().context()).isEmpty(), "the thruster on the Home Bernal");
        assertTrue(FactoryNetworkGoal.kitFlies(g, me, on.net().kit(g, me), on.planner().context()), "on: the kit flies on the rocket kit");
        assertTrue(asksKitBoost(on, g, me), "on: the factory kit's boost is asked");
    }

    /**
     * IP-02: j1-s54608 P0 Y60 (loop-games/merged/runs/j1-s54608/state-y60.json) - the kit made at our Factory on Ganymede: Uruk Sulcus (one ET
     * production), our Claim on Memphis Facula a Turn from it, the Rocket a Turn from home. Off: ETA 16 (home, 4 out, 7 "refuels"). On: the
     * trip, the ET production and the Turn out; the Rocket at the Factory reads nearer than where it stands.
     */
    @Test
    void theMadeKitsEtaReadsTheTripToTheFactory() {
        int me = 0;
        GameState g = fixture("j1-s54608-y60.json", me);
        Bot off = bot(base());
        assertTrue(off.net().assess(g, me).detail().startsWith(FactoryNetworkGoal.MADE));
        double before = NextFactory.eta(off.net(), g, me, off.planner().context().params(), new Currency(off.planner().context().params()), off.planner().context()).turns();
        assertEquals(16.0, before, 1e-9, "off: the game's reading");

        BotParams p = base();
        p.idle.etaMade = true;
        Bot on = bot(p);
        Currency cur = new Currency(p);
        NextFactory.Eta now = NextFactory.eta(on.net(), g, me, p, cur, on.planner().context());
        assertTrue(now.turns() < before, "on: " + now.line());
        FactoryNetworkGoal.MadeStep step = on.net().madeStep(g, me);
        assertNotNull(step);
        GameState there = Sim.asCurrent(g, me);
        there.players.get(me).stacks.rocket.node = step.node();
        Bot on2 = bot(p);
        NextFactory.Eta at = NextFactory.eta(on2.net(), there, me, p, cur, on2.planner().context());
        assertTrue(at.turns() < now.turns(), "the Rocket at the Factory is nearer the next Factory: " + now.line() + " -> " + at.line());
    }

    /**
     * IP-04: j1-s53921 P0 Y54 (loop-games/merged/runs/j1-s53921/state-y54.json) - the Rocket on its Operational GW (Dense Plasma H-B Focus
     * Fusion) with the kit at Lysithea, its last 2 isotope steps; our iso-standard Factory on Badenia a Turn away. Off: "no Site from here: the
     * kit flies home" (1 Turn on the afterburn) - a flight the leaf refuses (FW-06: a GW ship keeps the fuel to fly back unless it ends at our
     * iso Factory), so 32 idle years. On: the stop at Badenia to refuel, the flight there asked.
     */
    @Test
    void theGwKitShipRefuelsAtOurIsoFactoryInsteadOfFlyingHome() {
        int me = 0;
        GameState g = fixture("j1-s53921-y54.json", me);
        Bot off = bot(base());
        assertTrue(off.net().assess(g, me).detail().startsWith(FactoryNetworkGoal.COMES_HOME), "off: " + off.net().assess(g, me).detail());

        BotParams p = base();
        p.idle.homeSafe = true;
        Bot on = bot(p);
        String d = on.net().assess(g, me).detail();
        assertTrue(d.startsWith(FactoryNetworkGoal.STOP) && d.contains("Badenia"), "on: " + d);
        boolean asked = false;
        for (Boost b : on.net().boosts(g, me, on.planner().context())) if ("transport".equals(b.to()) && "479".equals(b.params().get("to"))) asked = true;
        assertTrue(asked, "on: the kit's flight to Badenia asked");
    }

    /** The network's distance for seat {@code me} with the loop parameters, {@code idle.homeBest} as given. */
    private static double netDistance(GameState g, int me, boolean homeBest) {
        BotParams p = base();
        p.idle.homeBest = homeBest;
        return bot(p).net().distance(g, me);
    }

    /**
     * IP-05 (GT-18): k1-s82478 P0 Y42 (loop-games/gw-to-tw/runs/k1-s82478/state-y42.json) - the Crew's Rocket with the GW on our Factory,
     * its tank empty. The Factory's refuel keeps the water as 7 FTs aboard. Off: the way home read arithmetically ("1 refuel, then 3") and,
     * after the refuel, with the FTs not counted ("2 refuels, then 3"): the refuel raises the network's distance, so it is never taken
     * (44 years in the game). On: the refuels played and the FTs poured - the refuel brings the next Factory nearer.
     */
    @Test
    void aRefuelOnOurFactoryBringsTheRocketsWayHomeNearer() {
        int me = 0;
        GameState g = fixture("k1-s82478-y42.json", me);
        java.util.List<com.hf4all.game.engine.Operations.RefuelOpt> opts = com.hf4all.game.engine.Operations.refuelOptions(g);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) if ("rocket".equals(opts.get(i).key) && (idx < 0 || opts.get(i).fts > opts.get(idx).fts)) idx = i;
        assertTrue(idx >= 0, "a refuel on our Factory");
        GameState after = Sim.asCurrent(g, me);
        com.hf4all.game.engine.Operations.refuel(after, idx, "rocket", false, null);
        after.turn = com.hf4all.game.model.Turn.fresh();
        assertTrue(after.players.get(me).stacks.rocket.ftsOr0() > 0, "the water kept as FTs");
        assertTrue(netDistance(after, me, false) > netDistance(g, me, false), "off: the refuel reads as a loss");
        assertTrue(netDistance(after, me, true) < netDistance(g, me, true), "on: the refuel brings the next Factory nearer");
    }
}
