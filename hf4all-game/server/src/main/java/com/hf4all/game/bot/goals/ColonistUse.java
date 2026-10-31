package com.hf4all.game.bot.goals;

import com.hf4all.game.engine.Colonists;
import com.hf4all.game.model.GameState;

/**
 * What our Colonists (2C1) give an Operation on the spot, in one place for the leaves and the Transport pricing of later
 * fragments (BOT-KONCEPCJA-3, section 5): the once-per-Turn free action of a Colocated Industrialist (anchoring,
 * industrializing, nanofacture, 2C1c) or Prospector (a prospect, a promotion, 2C1b), and the extra ET-produced card per
 * Engineer present at a Factory or its Bernal (2C1d).
 */
public final class ColonistUse {

    private ColonistUse() {}

    /** An Industrialist of ours Colocated with {@code node} with its free action unused this Turn. */
    public static boolean freeIndustrialist(GameState g, int me, String node) {
        return Colonists.freeUnused(g, g.players.get(me), node, "industrialist") != null;
    }

    /** A Prospector of ours Colocated with {@code node} with its free action unused this Turn. */
    public static boolean freeProspector(GameState g, int me, String node) {
        return Colonists.freeUnused(g, g.players.get(me), node, "prospector") != null;
    }

    /** The extra cards one ET production at {@code node} makes: one per Engineer of ours there or at its Bernal (2C1d). */
    public static int engineersAt(GameState g, int me, String node) {
        return Colonists.colocated(g, g.players.get(me), node, "engineer");
    }
}
