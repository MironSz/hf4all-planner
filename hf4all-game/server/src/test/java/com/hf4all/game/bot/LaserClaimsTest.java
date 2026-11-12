package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.SimHooks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 274 (sim-vs-real-09, EXP-01): a laser Operation rolls one Size Roll per target. The simulation won every one (a Claim on every
 * target) while the risk took P(all rolls succeed) - riskWeight x nearly the whole gain; it now wins the expected Claims and the Operation's
 * rolls are one risk, P(no Claim).
 */
class LaserClaimsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Sites of the map with the given Sizes (1-5: a Size Roll), in that order. */
    private static List<String> sites(int... sizes) {
        List<String> out = new ArrayList<>();
        var map = GameData.get().map;
        for (int size : sizes) {
            String id = map.nodes().values().stream().filter(n -> map.isSite(n.id) && n.size == size && !out.contains(n.id)).map(n -> n.id).findFirst().orElseThrow();
            out.add(id);
        }
        return out;
    }

    private static String name(String id) { return GameData.get().map.name(id); }

    @Test
    void theSimulationWinsTheExpectedClaimsFirstSiteFirst() {
        List<String> s = sites(1, 1, 1, 1, 3);
        LinkedHashMap<String, Double> chance = new LinkedHashMap<>();
        for (String id : s) chance.put(id, GameData.get().map.node(id).size / 6.0);
        ClaimLeaf.Laser l = ClaimLeaf.laser(chance); // sum 7/6: one Claim, the first Site's
        assertEquals(Set.of(name(s.get(1)), name(s.get(2)), name(s.get(3)), name(s.get(4))), l.losses(), "EXP-01: four Size 1 and a Size 3, one Claim");
        assertEquals(Math.pow(5 / 6.0, 4) * 0.5, l.pNone(), 1e-12, "P(no Claim)");

        LinkedHashMap<String, Double> halves = new LinkedHashMap<>();
        for (String id : sites(3, 3, 3, 3)) halves.put(id, 0.5);
        ClaimLeaf.Laser h = ClaimLeaf.laser(halves); // sum 2: the first, then the next of equal chance in the Operation's order
        List<String> ids = new ArrayList<>(halves.keySet());
        assertEquals(Set.of(name(ids.get(2)), name(ids.get(3))), h.losses());
        assertEquals(1 / 16.0, h.pNone(), 1e-12);
    }

    /**
     * Change 278 (sim-vs-real-13, ECO-06): a sure Site is a Claim besides the expected ones - seed 67768 g80 P0 at Lagrange #642, Dione
     * (sure) and Polydeuses (Size 1, the only landing on 0 fuel): Polydeuses was always lost at no risk and the laser never fired.
     */
    @Test
    void aSureSiteIsAClaimBesidesTheOthersWhoseRiskIsTheOperations() {
        List<String> s = sites(1);
        LinkedHashMap<String, Double> chance = new LinkedHashMap<>();
        chance.put(s.get(0), 1 / 6.0);
        String sure = GameData.get().map.nodes().values().stream().filter(n -> GameData.get().map.isSite(n.id) && n.size >= 6).map(n -> n.id).findFirst().orElseThrow();
        chance.put(sure, 1.0);
        ClaimLeaf.Laser l = ClaimLeaf.laser(chance); // the Size 1 won as well, the sure Site no expected Claim of its
        assertEquals(Set.of(), l.losses(), "ECO-06: the Size 1 beside a sure Site is claimed");
        assertEquals(5 / 6.0, l.pNone(), 1e-12, "the risk: the Size 1 lost");

        List<String> two = sites(1, 1, 2);
        LinkedHashMap<String, Double> more = new LinkedHashMap<>();
        more.put(sure, 1.0);
        for (String id : two) more.put(id, GameData.get().map.node(id).size / 6.0);
        ClaimLeaf.Laser m = ClaimLeaf.laser(more); // sum 4/6: one Claim of the three, the likeliest (the Size 2)
        assertEquals(Set.of(name(two.get(0)), name(two.get(1))), m.losses(), "the sure Site first in the Operation: the likeliest of the others");
        assertEquals(Math.pow(5 / 6.0, 2) * (4 / 6.0), m.pNone(), 1e-12);

        LinkedHashMap<String, Double> only = new LinkedHashMap<>();
        only.put(sure, 1.0);
        ClaimLeaf.Laser o = ClaimLeaf.laser(only);
        assertEquals(Set.of(), o.losses());
        assertEquals(0, o.pNone(), 1e-12, "sure Sites alone: never no Claim");
    }

    @Test
    void aLostSiteLosesItsRerollsAndTheOperationIsOneRisk() {
        GameState g = FeaturesTest.game();
        g.sim = new SimHooks();
        double pNone = 0.25;
        int[] dice = new int[6];
        GameOps ops = new GameOps() {
            @Override public GameState state() { return g; }
            @Override public int me() { return g.current; }
            @Override public String lastRefusal() { return null; }
            @Override public boolean exec(Cmd c) { // the engine's labels of an Operation on Ariadne (lost) and Hertha (won)
                dice[0] = Simulator.bestOutcome(g, "Size Roll Ariadne (need <= 2) (-1)", 0);
                dice[1] = Simulator.bestOutcome(g, "Buggy re-roll Ariadne (-1)", 0);
                dice[2] = Simulator.bestOutcome(g, "Blink Telescope re-roll (-1)", 0);
                dice[3] = Simulator.bestOutcome(g, "Size Roll Hertha (need <= 3)", 0);
                dice[4] = Simulator.bestOutcome(g, "Nanites re-roll Ariadne", 0);
                return true;
            }
        };
        assertTrue(Simulator.laserProspect(ops, Cmd.of("ops.prospect"), Set.of("Ariadne", SimHooks.FIRST_SITE), pNone));
        assertEquals(6, dice[0], "the lost Site's Size Roll");
        assertEquals(6, dice[1], "its buggy re-roll");
        assertEquals(6, dice[2], "the first Site's Blink Telescope re-roll");
        assertEquals(1, dice[3], "the won Site");
        assertEquals(6, dice[4], "the Nanites re-roll of the lost Site");
        assertEquals(1, g.sim.risks.size(), "one risk for the Operation: " + g.sim.risks);
        assertEquals(pNone, g.sim.risks.get(0).pFail(), 1e-12);
        assertEquals(null, g.sim.sizeLosses, "the losses end with the Operation");
        assertEquals(1, Simulator.bestOutcome(g, "Size Roll Ariadne (need <= 2) (-1)", 0), "after it every Size Roll is won again");
        assertFalse(g.sim.risks.get(1).pFail() == 0, "and priced as one: " + g.sim.risks);
    }
}
