package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Change 124: an Isotope triangle that burns on a water tank (0 per Burn) is modelled without its afterburn, which needs gold Fuel (F4c). */
class EnginesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final String DIPOLE = "M1W158"; // Levitated Dipole 6Li-H Fusion: thrust 2 at 0 per Burn, isotope, afterburn 1 for +4

    private static GameState withDipole(String grade) { return withDipole(grade, 6); }

    private static GameState withDipole(String grade, int steps) {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        Player p = g.players.get(0);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        p.stacks.rocket = Stack.at("33");
        p.stacks.rocket.cards.add(crew);
        p.stacks.rocket.cards.add(CardInst.patent(DIPOLE, "b", Operations.newUid(g)));
        p.stacks.rocket.cards.add(CardInst.patent("CD095", "w", Operations.newUid(g))); // Ti / K Heat Pipe: 2 Therms
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(p.stacks.rocket.fuel, steps, grade);
        return g;
    }

    private static Engines.Handle dipole(GameState g) {
        return Engines.of(g, "rocket").stream().filter(h -> DIPOLE.equals(g.players.get(0).stacks.rocket.cards.get(h.idx()).id)).findFirst().orElse(null);
    }

    /** Change 128: a leg whose first step the engine refuses flies nothing: NOT_STARTED (its route is then forgotten), the stack where it stood. */
    @Test
    void aLegThatFliesNoSpaceIsNotStarted() {
        GameState g = withDipole("water", 1); // 1 step: the Crew burns 8
        Player p = g.players.get(0);
        CardInst crew = p.stacks.rocket.cards.get(0);
        GameState c = Sim.asCurrent(g, 0);
        com.hf4all.game.api.Rpc.call(c, "movement.start", Cmd.of("movement.start", 0, false, java.util.Map.of()).args());
        String to = null;
        for (com.hf4all.game.engine.Movement.MoveOption o : com.hf4all.game.engine.Movement.options(c))
            if (!o.legal && o.reason != null && o.reason.contains("insufficient Fuel")) { to = o.to; break; }
        assertTrue(to != null, "a step the Crew cannot pay: " + com.hf4all.game.engine.Movement.options(c).stream().map(o -> o.to + " " + o.legal + " " + o.reason + " burns " + o.burns).toList() + " net " + c.move.net + " cons " + c.move.fuelCons + " avail " + c.move.fuelAvail);
        Simulator sim = new Simulator(g, 0, BotParams.defaults());
        RoutePlan.Leg leg = new RoutePlan.Leg(1, "33", 0, false, 0, List.of(to), to, 0, 0);
        assertEquals(Flight.Outcome.NOT_STARTED, Flight.fly(sim, null, "rocket", leg, crew.uid));
        assertEquals("33", sim.state().players.get(0).stacks.rocket.node);
        assertTrue(sim.state().move == null, "the move cancelled");
        assertTrue(sim.lastRefusal() != null && sim.lastRefusal().contains("flew no Space"), sim.lastRefusal());
    }

    @Test
    void anIsotopeTriangleOnWaterHasNoAfterburn() {
        GameState water = withDipole("water");
        Engines.Handle h = dipole(water);
        assertTrue(h != null, "the Dipole burns on water (0 per Burn): " + Engines.of(water, "rocket"));
        assertFalse(h.canAfterburn(), "no afterburn on a water tank");
        assertEquals(0, h.spec().afterburnFuelCost());
        GameState gold = withDipole("isotope");
        Engines.Handle hg = dipole(gold);
        assertTrue(hg != null && hg.canAfterburn() && hg.spec().afterburnFuelCost() > 0, "afterburn on gold Fuel: " + hg);
    }
}
