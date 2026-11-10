package com.hf4all.game.bot.goals;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.GameState;

/**
 * Change 171 (expansion-02): the Kreutz Sungrazer passes perihelion each time the Sunspot Cube leaves the yellow season
 * ({@code Events.kreutzMelts}): its Factory is lost (the Claim stays) and every stack standing on it is decommissioned. Seed 95254
 * loop g25 P1 (8ac4803): the kit made a Factory there at Y53 and again at Y64 (a sure prospect, Size 1, H); both melted at the next
 * yellow end (Y54, Y66) together with the Crew's Rocket (Dumbo, Project Orion, 7 cards more), Factories 1-2-1-2-1, 29 VP.
 */
public final class Sungrazer {

    private Sungrazer() { }

    /** The penalty's VP-equivalents: more than any Site's price, so another Site always comes first (a fixed rule, not a tuned weight). */
    public static final double PENALTY = 30.0;

    /** The Kreutz Sungrazer's node, null on a map without it. */
    public static String node() { return GameData.get().map.idByName("Kreutz Sungrazer"); }

    /** The year-ends from now to the next perihelion: 0 = at the end of this year; -1 when the cycle has no yellow season. */
    public static int yearsToMelt(GameState g) {
        Rules r = GameData.get().rules;
        int n = r.cycle.size();
        for (int k = 0; k < n; k++) {
            int pos = (g.cyclePos + k) % n;
            if ("yellow".equals(r.seasonAt(pos)) && !"yellow".equals(r.seasonAt((pos + 1) % n))) return k;
        }
        return -1;
    }

    /**
     * A Factory made on it from now on still stands at the game's end: no perihelion comes before it (the melt at the last year's end
     * comes before the final scoring). Once true it stays true; until then its Factory is only lost, and so is the ship that brings it.
     */
    public static boolean factoryLasts(GameState g) {
        int k = yearsToMelt(g);
        return k < 0 || k > g.config.cycles * 12 - g.year;
    }

    /**
     * The VP-equivalents a trip to {@code node} pays for the perihelion's effect (the user's rule of 2026-11-10: a huge penalty):
     * {@link #PENALTY} on the Kreutz Sungrazer while a perihelion comes before the game's end, else 0.
     */
    public static double penalty(GameState g, String node) {
        return node != null && node.equals(node()) && !factoryLasts(g) ? PENALTY : 0;
    }
}
