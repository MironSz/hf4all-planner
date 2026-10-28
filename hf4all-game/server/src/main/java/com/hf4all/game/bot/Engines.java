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
    public record Handle(int idx, Integer uid, String name, EngineSpec spec, int net, double fuelCons, boolean canAfterburn, int abSteps) {}

    /** The usable engines of the current player's stack {@code key} ({@code g} must have that player current, see {@link Sim#asCurrent}). */
    public static List<Handle> of(GameState g, String key) {
        List<Handle> out = new ArrayList<>();
        Player p = g.players.get(g.current);
        Stack s = p.stacks.get(key);
        if (s == null || s.cards.isEmpty()) return out;
        for (Movement.Plan pl : Movement.thrustOptions(g, null, key)) {
            if (!pl.ok || pl.engine == null) continue;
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
                        pl.canAfterburn ? pl.abSteps : 0, pl.canAfterburn ? 1 : 0, pl.engine.magSail(), pl.engine.decommissionsOnAerobrake());
            } catch (IllegalArgumentException e) {
                continue;
            }
            CardInst c = s.cards.get(pl.idx);
            out.add(new Handle(pl.idx, c.uid, pl.name, spec, pl.net, pl.fuelCons, pl.canAfterburn, pl.abSteps));
        }
        return out;
    }

    /** The modifier of a weight-class band by its playmat name ("Wisp" +2 ... "Tug" -2). */
    static int classMod(String name) {
        for (FuelTrack.WeightClass c : FuelTrack.CLASSES) if (c.name().equals(name)) return c.mod();
        return 0;
    }

    /** The index of the card with {@code uid} in the stack now, or -1. */
    public static int indexOf(Stack s, Integer uid) {
        if (s == null || uid == null) return -1;
        for (int i = 0; i < s.cards.size(); i++) if (uid.equals(s.cards.get(i).uid)) return i;
        return -1;
    }
}
