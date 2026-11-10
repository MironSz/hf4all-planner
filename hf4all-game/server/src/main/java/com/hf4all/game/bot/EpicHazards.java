package com.hf4all.game.bot;

import com.hf4all.game.engine.Actions;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

/**
 * Change 202 (opening-03), the user's rule of 2026-11-10: at every Epic Hazard Roll (1A6: anchoring a Lofstrom Loop or GEO Elevator Bernal
 * in a Home Orbit, 2B4f/2B4i; building a Space Elevator, 1B9; attempting a Future, 1D1) the bot pays FINAO (4 Aquas, 3 with Open Source
 * FINAO, half with the Colonist that halves it, 1 Isotope with the isobank) and never rolls. Two exceptions: FINAO is forbidden (War),
 * and the end of the game, when the money the FINAO lacks can no longer be raised in the Turns left (Fundraise's 1 Aqua a Turn). The
 * anchoring of a Bernal has no exception at all ({@link #chooseAnchoring}, the user's rule of 2026-11-10: the Home Bernal never takes the
 * risk): it pays, or waits. Short of
 * the money otherwise the action waits: the leaf proposes nothing and the goal behind it asks for the FINAO money first
 * ({@link #shortfall}). Seed 91215 P0 Y15, 2026-11-10: the anchoring rolled a 1 at 91, the Bernal lost its generator with the Crew aboard and
 * no fuel, and the Home Bernal anchored in Y82 (17 VP).
 */
public final class EpicHazards {

    private EpicHazards() {}

    /** What to do at an Epic Hazard now: pay FINAO, roll unpaid, or wait for the FINAO money. */
    public enum Choice { PAY, ROLL, WAIT }

    /** The FINAO of an Epic Hazard for {@code p} now, in its unit (Aquas, or Isotopes with the isobank), plus {@code extra} the action needs besides. */
    public static int cost(GameState g, Player p, int extra) { return Actions.epicFinaoCost(g, p) + extra; }

    /** What the FINAO (and {@code extra}) lacks in the purse now; 0 when it is paid for. */
    public static int shortfall(GameState g, int me, int extra) {
        Player p = g.players.get(me);
        return Math.max(0, cost(g, p, extra) - Actions.finaoPurse(g, p, true));
    }

    /** Our Turns left in the game, this one included (one a year). */
    static int turnsLeft(GameState g) { return Math.max(0, g.config.cycles * 12 - g.year + 1); }

    /**
     * The choice at an Epic Hazard with {@code extra} more of the purse the action spends besides the FINAO (an Uplift's 20 Aquas): pay when the
     * purse pays; roll only when FINAO is forbidden (War) or the shortfall cannot be raised before the game ends (1 Aqua a Turn); else wait.
     */
    public static Choice choose(GameState g, int me, int extra) {
        if (g.war != null) return Choice.ROLL;
        int lack = shortfall(g, me, extra);
        if (lack == 0) return Choice.PAY;
        return lack >= turnsLeft(g) ? Choice.ROLL : Choice.WAIT;
    }

    /**
     * The choice at the Epic Hazard of anchoring a Bernal (the user's rule of 2026-11-10: the Home Bernal never takes the risk): pay FINAO, or
     * wait - for the money, or for the end of a War, when FINAO is forbidden. Never a roll, not even at the end of the game.
     */
    public static Choice chooseAnchoring(GameState g, int me) {
        return g.war == null && shortfall(g, me, 0) == 0 ? Choice.PAY : Choice.WAIT;
    }
}
