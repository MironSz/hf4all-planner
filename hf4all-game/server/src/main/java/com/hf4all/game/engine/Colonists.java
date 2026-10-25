package com.hf4all.game.engine;

import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

/**
 * HOOKS for the Colonists part of Module 2 (2A6 exomigration, 2Ca the Colonist limit). Nothing is modelled yet: the next part fills these in.
 */
public final class Colonists {

    private Colonists() {}

    /**
     * Anchoring a Bernal (2A5f) triggers exomigration: take Colonists from the top of {@code G.colonists} until a Human arrives, move it to
     * the Bank (LEO or Home Bernal), maybe a delegate and a vote tally. Does nothing yet.
     */
    public static void afterAnchor(GameState g, Player p) {}

    /**
     * Unanchoring a Bernal (2B6b) leaves the player with more Colonists than their Anchored Bernals allow: discard one (two if promoted)
     * to the Colonist queue (Humans) or the queue / Decommission (Robots). Does nothing yet.
     */
    public static void afterUnanchor(GameState g, Player p, String bernalKey) {}
}
