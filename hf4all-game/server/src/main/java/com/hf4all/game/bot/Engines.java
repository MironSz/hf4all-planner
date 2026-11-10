package com.hf4all.game.bot;

import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.planner.api.EngineSpec;
import com.hf4all.planner.model.Fraction;

import java.util.ArrayList;
import java.util.List;

/**
 * The thrust triangles of a stack as the planner models them. The game's activation preview ({@link Movement#plan}) prices
 * the triangle with the weight class of the fuel on board and the zone's solar modifier; the planner adds both itself,
 * so they are taken out again (as {@code PlannerCrossCheck} does) and the supports' wrench modifiers stay folded in.
 */
public final class Engines {

    private Engines() {}

    /** One usable thrust triangle: the card's index now, its uid (stable while the card stays), the planner spec and the game's net thrust here. */
    public record Handle(int idx, Integer uid, String name, EngineSpec spec, int net, double fuelCons, boolean canAfterburn, int abSteps, String grade) {
        public Handle(int idx, Integer uid, String name, EngineSpec spec, int net, double fuelCons, boolean canAfterburn, int abSteps) {
            this(idx, uid, name, spec, net, fuelCons, canAfterburn, abSteps, null);
        }

        /** A GW/TW triangle that burns isotopes per Burn (F4, 1C1): it cannot fly on the water a Bank sells (change 163). */
        public boolean burnsIsotopes() { return "isotope".equals(grade) && fuelCons > 1e-9; }
    }

    /**
     * The usable engines of the current player's stack {@code key} ({@code g} must have that player current, see {@link Sim#asCurrent});
     * with fuel aboard, no isotope triangle on a tank it cannot burn (an empty tank shows every triangle).
     */
    public static List<Handle> of(GameState g, String key) {
        List<Handle> out = new ArrayList<>();
        Player p = g.players.get(g.current);
        Stack s = p.stacks.get(key);
        if (s == null || s.cards.isEmpty()) return out;
        boolean fuelled = s.fuel != null && FuelTrack.fuelSteps(s.fuel) > 0;
        for (Movement.Plan pl : Movement.thrustOptions(g, null, key)) {
            if (!pl.ok || pl.engine == null) continue;
            // A GW/TW triangle on a tank of water or dirt (F4, 1C1: it burns only isotopes): the move would be refused. Other triangles stay
            // (a Crew riding a Bernal on dirt fuel is read to coast, HomeRoutes.crewEngine).
            if (fuelled && "isotope".equals(pl.grade) && !pl.gradeOk) continue;
            // Change 124: a triangle that burns on this tank but cannot afterburn on it (F4c: an Isotope thruster afterburns only on gold Fuel) is
            // modelled without its afterburn. Seed 103 fix117, P0 Y53-Y84: Levitated Dipole (thrust 2 at 0 per Burn, so Operational on water)
            // aboard a water tank; every route the planner drew with its afterburn was refused by the engine, the flight to Vesta for its
            // isotopes too, and the GW never got them.
            boolean ab = pl.canAfterburn && (fuelled ? FuelTrack.gradeOk(pl.grade, s.fuel.grade) : !"isotope".equals(pl.grade));
            int weight = classMod(pl.weightClass);
            int solar = pl.parts.stream().filter(x -> x.label.startsWith("Solar power")).mapToInt(x -> x.value).sum();
            Fraction perBurn;
            try {
                perBurn = com.hf4all.game.engine.Fractions.of(pl.fuelCons);
            } catch (RuntimeException e) {
                continue;
            }
            EngineSpec spec;
            try {
                spec = new EngineSpec(pl.net - weight - solar, perBurn.numerator(), perBurn.denominator(), pl.engine.solarPowered(), pl.pivots,
                        ab ? pl.abSteps : 0, ab ? afterburnGain(pl) : 0, pl.engine.magSail(), pl.engine.decommissionsOnAerobrake());
            } catch (IllegalArgumentException e) {
                continue;
            }
            CardInst c = s.cards.get(pl.idx);
            out.add(new Handle(pl.idx, c.uid, pl.name, spec, pl.net, pl.fuelCons, ab, ab ? pl.abSteps : 0, pl.grade));
        }
        return out;
    }

    /**
     * A coast-only copy of an engine for the route planner: its real base thrust (the Belt Roll's severity depends on it) and a
     * fuel cost per Burn no tank can pay, so the planner only coasts with it - a Crew's triangle crossing a radiation belt
     * aboard a stack whose fuel grade it cannot burn (H10, entering a belt without a Burn costs no fuel).
     */
    public static EngineSpec coastOnly(EngineSpec s) {
        return new EngineSpec(s.baseThrust(), EngineSpec.MAX_FUEL_CONSUMPTION, 1, s.solarPowered(), s.bonusPivots(), 0, 0, s.magSail(), s.decommissionsOnAerobrake());
    }

    /** The modifier of a weight-class band by its playmat name ("Wisp" +2 ... "Tug" -2). */
    public static int classMod(String name) {
        for (FuelTrack.WeightClass c : FuelTrack.CLASSES) if (c.name().equals(name)) return c.mod();
        return 0;
    }

    /** The index of the card with {@code uid} in the stack now, or -1. */
    public static int indexOf(Stack s, Integer uid) {
        if (s == null || uid == null) return -1;
        for (int i = 0; i < s.cards.size(); i++) if (uid.equals(s.cards.get(i).uid)) return i;
        return -1;
    }

    /**
     * The net-thrust gain of {@code pl}'s afterburn: a GW/TW thruster's printed "+X" (1C2a, {@code Movement.Plan.afterburnGain}), else the MW +1
     * (H3a). Change 197 (gw-tw-07, seed 95254 loop g25 P0 Y66-Y84, B037): the planner read every afterburn as +1 - the promoted Crossfire H-B
     * Focus Fusion (thrust 3, afterburn +9) on Titan: Ontario Lacus (Size 9) was read as unable to lift off, its Rocket "marooned"
     * (StuckShipGoal.marooned), and the support that made it Operational scored gw-rocket -0.875; it stood there 18 years.
     */
    static int afterburnGain(Movement.Plan pl) { return pl.afterburnGain != null ? pl.afterburnGain : 1; }
}
