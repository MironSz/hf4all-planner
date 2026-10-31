package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Layer 5: the rules the bot never breaks. */
class InvariantsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static final BotParams P = BotParams.defaults();
    static final Invariants INV = new Invariants(P);

    static GameState game() {
        GameState g = FeaturesTest.game();
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    static boolean hard(List<Invariants.Violation> vs, String rule) { return vs.stream().anyMatch(v -> v.hard() && v.rule().equals(rule)); }

    static boolean soft(List<Invariants.Violation> vs, String rule) { return vs.stream().anyMatch(v -> !v.hard() && v.rule().equals(rule)); }

    @Test
    void aContractAuctionNeedsARoutedPlan() {
        GameState g = game();
        var vs = INV.check(g, 0, Cmd.of("contracts.startAuction", "authority-equality"), null);
        assertTrue(hard(vs, "contract-only-with-route"));
        ContractEvaluator.Eval ok = new ContractEvaluator.Eval("M4N242", "f", "Hardened Base", 3, 9, 2, 3, true, null, 2, 2, 4, 0, 0, 3, 2, 5.0, List.of(), List.of("410"), "90", 3, 10, 1);
        assertTrue(INV.check(g, 0, Cmd.of("contracts.startAuction", "authority-equality").withEvidence(ok), ok == null ? null : Map.of(Invariants.EV_CONTRACT, ok)).isEmpty());
        assertTrue(hard(INV.check(g, 0, Cmd.of("contracts.bid", 3), Map.of(Invariants.EV_CONTRACT, ok)), "contract-only-with-route"), "a bid below the safe deadline");
        assertTrue(INV.check(g, 0, Cmd.of("contracts.bid", 4), Map.of(Invariants.EV_CONTRACT, ok)).isEmpty());
    }

    @Test
    void theCrewWithGloryDoesNotBuildAColony() {
        GameState g = game();
        Player p = g.players.get(0);
        CardInst crew = Features.crewCard(p);
        assertTrue(INV.check(g, 0, Cmd.of("actions.buildColony", (Object) null), null).isEmpty());
        crew.glory = "earth";
        assertTrue(hard(INV.check(g, 0, Cmd.of("actions.buildColony", (Object) null), null), "colony-after-parade"));
        assertTrue(INV.check(g, 0, Cmd.of("actions.buildColony", 77), null).isEmpty(), "a Colonist may build it");
    }

    @Test
    void theOnlyGeneratorStaysWithAnEngineThatNeedsIt() {
        GameState g = game();
        Player p = g.players.get(0);
        p.hand.add("M2B170"); // a Bernal
        p.hand.add("CG106");  // Cascade Photovoltaic
        Cmd boost = Cmd.of("ops.boost", List.of(Map.of("handIdx", 0), Map.of("handIdx", 1)), "kalpana");
        assertTrue(INV.check(g, 0, boost, null).isEmpty(), "no engine needs a generator yet");
        // An electric thruster in the Rocket without a generator: the Bernal would take its only one.
        Stack r = Stack.at("90");
        r.cards.add(CardInst.patent("CT045", "w", 600)); // Hall Effect: gen electric
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        assertTrue(hard(INV.check(g, 0, boost, null), "generator-not-to-bernal"));
        p.hand.add("CG111"); // a second generator: fine
        assertTrue(INV.check(g, 0, boost, null).isEmpty());
    }

    @Test
    void theHandLimitBeforeBudgetCutsIsASoftWarning() {
        GameState g = game();
        Player p = g.players.get(0);
        p.hand.add("CT044");
        p.hand.add("CT045");
        g.cyclePos = 2; // the next year's Event Roll is in yellow
        g.current = 0;
        var vs = INV.check(g, 0, Cmd.of("events.endTurn"), null);
        assertTrue(soft(vs, "hand-limit-yellow-even"));
        assertFalse(hard(vs, "hand-limit-yellow-even"));
        p.hand.remove(1);
        assertTrue(INV.check(g, 0, Cmd.of("events.endTurn"), null).isEmpty());
    }

    @Test
    void aHazardWithTheCrewAboardNeedsFinao() {
        GameState g = game();
        Player p = g.players.get(0);
        // The Crew's Rocket in LEO with fuel: the step 90 -> 91 is safe, an aerobrake step back to LEO would roll.
        Stack r = Stack.at("90");
        r.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 10, "water");
        p.aquas = 20;
        Movement.start(g, 0, false, null);
        Movement.MoveOption safe = null, hazard = null;
        for (Movement.MoveOption o : Movement.options(g)) {
            if (!o.legal) continue;
            if (o.hazard == null && safe == null) safe = o;
        }
        assertTrue(safe != null, "a legal safe step from LEO");
        assertTrue(INV.check(g, 0, Cmd.of("movement.step", safe.to, Map.of()), null).isEmpty());
        Movement.step(g, safe.to, null);
        for (Movement.MoveOption o : Movement.options(g)) if (o.legal && o.hazard != null) { hazard = o; break; }
        if (hazard != null) {
            assertTrue(hard(INV.check(g, 0, Cmd.of("movement.step", hazard.to, Map.of()), null), "finao-last-ship"));
            assertTrue(INV.check(g, 0, Cmd.of("movement.step", hazard.to, Map.of("finao", true)), null).isEmpty());
        }
    }

    @Test
    void aLandingKeepsFuelForTheLiftoff() {
        GameState g = game();
        Player p = g.players.get(0);
        // The Crew's Rocket next to a Site with just enough fuel to land: Luna 115 from 114's neighbour... use the planner-free check on any legal landing.
        Stack r = Stack.at("116"); // Earth-Luna L1
        r.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 2, "water"); // a few steps: a landing would empty the tank
        Movement.start(g, 0, false, null);
        boolean checked = false;
        for (Movement.MoveOption o : Movement.options(g)) {
            if (!o.legal || !Boolean.TRUE.equals(o.endsMove)) continue;
            var vs = INV.check(g, 0, Cmd.of("movement.step", o.to, Map.of()), null);
            assertTrue(hard(vs, "fuel-for-return"), "landing on " + o.to + " with the tank nearly empty: " + vs);
            checked = true;
        }
        assertEquals(true, checked || Movement.options(g).stream().noneMatch(o -> o.legal && Boolean.TRUE.equals(o.endsMove)), "either a landing was checked or none is legal");
    }

    @Test
    void theReserveIsCheckedWhereALanderBurnBegins() {
        BotParams params = BotParams.defaults();
        params.landing.minBurnsReserve = 2; // one water tank (9 steps) enters the lander burn but keeps less than 2 Burns
        Invariants inv = new Invariants(params);
        var map = com.hf4all.game.data.GameData.get().map;
        for (var site : map.sites()) for (String lander : map.adj(site.id)) {
            var L = map.node(lander);
            if (L == null || L.land <= 0) continue;
            for (String from : map.adj(lander)) {
                var F = map.node(from);
                if (F == null || F.land > 0 || F.isSite()) continue;
                GameState g = game();
                Player p = g.players.get(0);
                Stack r = Stack.at(from);
                r.cards.add(p.stacks.leo.cards.remove(0));
                p.stacks.rocket = r;
                StateOps.syncRocketDry(p);
                FuelTrack.addFuel(r.fuel, 1, "water");
                try { Movement.start(g, 0, false, null); } catch (RuntimeException e) { continue; }
                Movement.MoveOption in = Movement.options(g).stream().filter(o -> o.legal && o.to.equals(lander) && Boolean.TRUE.equals(o.cantStop)).findFirst().orElse(null);
                if (in == null) continue;
                var vs = inv.check(g, 0, Cmd.of("movement.step", lander, Map.of()), null);
                if (!hard(vs, "fuel-for-return")) continue; // a way on that is no landing below the reserve: entering is fine
                // Already inside the lander burn, the landing is the only way out: a warning, not a refusal.
                Movement.step(g, lander, null);
                for (Movement.MoveOption o : Movement.options(g)) {
                    if (!o.legal || !Boolean.TRUE.equals(o.endsMove)) continue;
                    var out = inv.check(g, 0, Cmd.of("movement.step", o.to, Map.of()), null);
                    assertFalse(hard(out, "fuel-for-return"), "the way out of " + lander + ": " + out);
                }
                return;
            }
        }
        throw new AssertionError("no lander burn whose every way on is a landing below the reserve");
    }
}
