package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Simulator;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 275 (sim-vs-real-10, SVR-04): a leg on an engine that burns no fuel is flown without the fuel pump. Seed 59807 g76 (78db495) P0
 * Y68-Y84: the Crew's Rocket at Hohmann #360 with the Levitated Dipole 6Li-H Fusion (base 2, no fuel), planned home with one water step
 * jettisoned (Tug to Transport, net 1); the pump for the GW made the 6 water steps 6 FTs, net 0, "coasting: no Burns or Pivots allowed
 * (H2b)", and the Rocket drifted between #360 and #371 for 16 years.
 */
class FuelFreeLegTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** The g76 Rocket: the Crew, Monatomic Plug Nozzle, its reactor, the Levitated Dipole (Black side), a Black freighter and a radiator, 6 water steps. */
    private static GameState g76() {
        GameState g = HomeBernalGoalTest.game();
        Player p = g.players.get(g.current);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at("360");
        r.cards.add(crew);
        int uid = 9100;
        for (String[] c : new String[][] {{"CT051", "w"}, {"CX088", "w"}, {"M1W158", "b"}, {"CF072", "b"}, {"CD102", "w"}}) r.cards.add(CardInst.patent(c[0], c[1], uid++));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 6, "water");
        return g;
    }

    @Test
    void aLegOnAnEngineThatBurnsNothingJettisonsTheWaterTheRoutePlannedAndFlies() {
        GameState g = g76();
        int me = g.current;
        Stack r = g.players.get(me).stacks.rocket;
        int lev = -1;
        for (Movement.Plan pl : Movement.thrustOptions(g, null)) if (pl.name.startsWith("Levitated Dipole")) { lev = pl.idx; assertTrue(pl.coastOnly, "net 0 at the start: " + pl.net + " " + pl.weightClass); assertEquals(0, pl.fuelCons, 1e-12); }
        assertTrue(lev >= 0, "the Levitated Dipole is an engine of the Rocket");
        Integer uid = r.cards.get(lev).uid;
        Simulator sim = new Simulator(g, me, BotParams.defaults());
        RoutePlan.Leg leg = new RoutePlan.Leg(1, "360", 0, false, 1, List.of("318", "316"), "316", 5, 0);
        Flight.Outcome o = Flight.fly(sim, null, "rocket", leg, uid);
        assertNotEquals(Flight.Outcome.NOT_STARTED, o, "the leg's first Burn: " + sim.lastRefusal());
        Stack after = sim.state().players.get(me).stacks.rocket;
        assertNotEquals("360", after.node, "the Rocket left #360");
        assertEquals(0, after.ftsOr0(), "the water stayed Fuel, no FTs");
    }
}
