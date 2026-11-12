package com.hf4all.game.bot;

import com.hf4all.game.api.Rpc;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;

/**
 * The fuel pump (the user's rule of 2026-11-09): a stack carrying both grades keeps the one its next engine burns in the tank and the
 * other as FTs, moved by free actions only - "gdy silnik chce użyć wody, wypompowuje cały IF do baniaków, gdy chce użyć IF, wytankowuje
 * całe aqua do baniaków".
 * <ul>
 *   <li>Fuel of the other grade in the tank becomes FTs of its colour (G2b), every whole FT of it.</li>
 *   <li>A remainder below one FT: water left under isotopes would mix them down to water (F4d), so it is jettisoned (G1f, less than one FT);
 *       isotopes left under water simply become water (F4d), nothing is lost, so they stay.</li>
 *   <li>Then the FTs of the wanted grade become Fuel (G2a).</li>
 * </ul>
 * Dirt never moves (no dirt FTs, G2b); Bernal Stacks are dirt rockets and are left alone.
 */
public final class FuelPump {

    private FuelPump() {}

    /** Pump stack {@code key} of the seat playing {@code ops} to {@code grade} ("isotope" or "water"); false when a command was refused. */
    public static boolean to(GameOps ops, String key, String grade) {
        if (!"rocket".equals(key) || !("isotope".equals(grade) || "water".equals(grade))) return true;
        Stack s = ops.state().players.get(ops.me()).stacks.get(key);
        if (s == null) return true;
        // Change 286 (gw-tw-12): no isotope FTs aboard to fill the tank - the water stays the Fuel: pumped out, the GW's afterburn the leg was
        // planned on had nothing to burn. Seed 96391 (loop g66, expansion's replay with change 273) P1 Y73: the Levitated Dipole 6Li-H Fusion
        // (0 per Burn on water) set out on its afterburn, the 7 water steps became FTs, "afterburn needs 1 fuel steps": the Rocket stayed at the Bank.
        boolean noIsotopes = "isotope".equals(grade) && s.isoFtsOr0() == 0;
        if (!noIsotopes && s.fuel != null && FuelTrack.fuelSteps(s.fuel) > 0 && !grade.equals(s.fuel.grade) && !("water".equals(grade) && freeGw(s))) {
            if ("dirt".equals(s.fuel.grade)) return true;
            int n = wholeFts(s);
            if (n > 0 && !ops.exec(Cmd.of("actions.fuelToFt", n, key).labeled("pump the " + s.fuel.grade + " Fuel into " + n + " FTs for the " + grade + " engine (G2b)"))) return false;
            s = ops.state().players.get(ops.me()).stacks.get(key);
            int left = s.fuel == null ? 0 : FuelTrack.fuelSteps(s.fuel);
            if (left > 0 && "isotope".equals(grade)
                    && !ops.exec(Cmd.of("actions.jettisonFuel", left, key).labeled("jettison the water left below one FT: it would mix the isotopes down (F4d)"))) return false;
        }
        s = ops.state().players.get(ops.me()).stacks.get(key);
        int fts = "isotope".equals(grade) ? s.isoFtsOr0() : s.ftsOr0();
        if (fts > 0) {
            boolean clean = s.fuel == null || FuelTrack.fuelSteps(s.fuel) <= 0 || grade.equals(s.fuel.grade) || "water".equals(grade);
            if (clean && !ops.exec(Cmd.of("actions.ftToFuel", fts, grade, key).labeled("pump " + fts + " " + grade + " FTs into the tank (G2a)"))) return false;
        }
        s = ops.state().players.get(ops.me()).stacks.get(key);
        int over = overweightFts(s, grade);
        if (over > 0 && !ops.exec(Cmd.of("actions.jettisonFts", key, over, "water").labeled("jettison " + over + " water FTs: the Dry Mass above " + FuelTrack.MAX_DRY_TO_MOVE + " moves nothing (F2a)"))) return false;
        return true;
    }

    /**
     * Change 166 (gw-tw-05): the water FTs a stack flying on isotopes sheds so that its Dry Mass (the FTs count, G2b) stays within
     * {@link FuelTrack#MAX_DRY_TO_MOVE} - above it no engine is activated (F2a). Seed 87247 (loop g23) P1 Y64-Y73: the Operational Amat-catalyzed
     * Fission-fusion on 28 isotope steps at its Factory Karin A, the tank's water pumped into 21 FTs, Dry Mass 29: "Dry Mass 29 exceeds 23", every
     * engine refused and the Rocket stood ten years.
     */
    static int overweightFts(Stack s, String grade) {
        if (s == null || s.fuel == null || !"isotope".equals(grade) || s.ftsOr0() <= 0) return 0;
        return Math.min(s.ftsOr0(), Math.max(0, s.fuel.dry - FuelTrack.MAX_DRY_TO_MOVE));
    }

    /**
     * The whole FTs the tank of {@code s} holds (G2b: the Dry Mass chit moves right one step per FT while the Wet Mass chit allows). The Dry Mass
     * stops at the end of the Strip: {@code massToStep} saturates there, and a tank filled to the last step looped for ever (sim-vs-real 03, seed
     * 87247 g18 replay from Y60: the plan's assessment of a full tank hung in {@code RocketKit.shipOfNow}).
     */
    static int wholeFts(Stack s) {
        if (s.fuel == null) return 0;
        int n = 0;
        while (s.fuel.dry + n + 1 <= FuelTrack.MAX_MASS && s.fuel.wet >= FuelTrack.massToStep(s.fuel.dry + n + 1)) n++;
        return n;
    }

    /**
     * Change 161 (gw-tw-02): the stack's GW/TW thrusters all burn nothing per Burn (the Levitated Dipole 6Li-H Fusion, every TW): isotopes serve them
     * only for the afterburn, so a water engine's leg mixes its water into the isotope tank (F4d) rather than pumping the isotopes out as FTs - cargo
     * that made the ship heavier than its route home. Seed 131 (loop g04) P0 Y52-Y84 at Dione: 7 water FTs refuelled, the 4 isotope steps pumped
     * into FTs, Dry Mass 10 -> 20, and no way home either way.
     */
    public static boolean freeGw(Stack s) {
        boolean any = false;
        for (CardInst c : s.cards) {
            if (c.crew != null || !Isotope.isGw(c)) continue;
            com.hf4all.game.data.CardDb.Thrust t = com.hf4all.game.engine.Cards.stats(c).thrust;
            if (t == null || t.f > 1e-9) return false;
            any = true;
        }
        return any;
    }

    /** Does the stack carry a GW/TW thruster? */
    public static boolean hasGw(Stack s) {
        if (s == null) return false;
        for (CardInst c : s.cards) if (c.crew == null && Isotope.isGw(c)) return true;
        return false;
    }

    /** Isotope FTs aboard: gold FTs as cargo plus the isotope Fuel in the tank, in FTs (a step inside an interval counts as its share). */
    public static double isotopes(Stack s) {
        if (s == null) return 0;
        double t = s.fuel != null && "isotope".equals(s.fuel.grade) ? com.hf4all.game.bot.goals.RoutePrice.water(s.fuel.dry, FuelTrack.fuelSteps(s.fuel)) : 0;
        return s.isoFtsOr0() + t;
    }

    /** Water aboard to pump in: blue FTs as cargo or water Fuel in the tank. */
    public static boolean hasWater(Stack s) {
        if (s == null) return false;
        return s.ftsOr0() > 0 || s.fuel != null && "water".equals(s.fuel.grade) && FuelTrack.fuelSteps(s.fuel) > 0;
    }

    /**
     * A copy of {@code g} with seat {@code me} current and its stack {@code key} pumped to {@code grade} (the planner's view of the stack as
     * it will fly); {@code g} itself when nothing moves or the pump is refused.
     */
    public static GameState pumped(GameState g, int me, String key, String grade) {
        GameState c = Sim.asCurrent(g, me);
        if (c.gameOver != null) return g;
        GameOps local = new GameOps() {
            String why;
            @Override public GameState state() { return c; }
            @Override public int me() { return me; }
            @Override public boolean exec(Cmd cmd) {
                try {
                    Rpc.call(c, cmd.cmd(), cmd.args());
                    return true;
                } catch (RuntimeException e) {
                    why = e.getMessage();
                    return false;
                }
            }
            @Override public String lastRefusal() { return why; }
        };
        return to(local, key, grade) ? c : g;
    }

    /** Is the stack's tank already as {@code grade} wants it (nothing to pump)? */
    public static boolean ready(Stack s, String grade) {
        if (s == null) return true;
        boolean tankOther = s.fuel != null && FuelTrack.fuelSteps(s.fuel) > 0 && !grade.equals(s.fuel.grade) && !"dirt".equals(s.fuel.grade) && !("water".equals(grade) && freeGw(s));
        if ("isotope".equals(grade) && s.isoFtsOr0() == 0) tankOther = false; // change 286: nothing to pump in
        int fts = "isotope".equals(grade) ? s.isoFtsOr0() : s.ftsOr0();
        return !tankOther && fts == 0 && overweightFts(s, grade) == 0;
    }
}
