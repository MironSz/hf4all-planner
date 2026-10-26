package com.hf4all.game.engine;

import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.WarState;

import static com.hf4all.game.engine.RuleError.check;

/**
 * The War of Independence (core glossary; Futures 1D2c) as it is played without Module 3: the player who completes a Casus Belli Future becomes an
 * Independent (others who also complete one join them) and everybody else is a Loyalist. The War lasts until the Sunspot Cube leaves the season it began in
 * and can happen only once ({@code GameState.warOver}). Effects, all through this class: no Earth Operations (Income / Fundraise, research auctions - replaced by
 * war grants -, Free Market, Boost, Delivery); Homesteading for Independents only, Lobbying for Loyalists only (and free); Independents unanchor their Home Bernal
 * (and cannot anchor one), Loyalists lose its profits; no ticker tape parades; everybody is Felonious and loses the faction privilege (like Anarchy); no FINAO; the
 * Laws are not in force and the politics VP do not score; Factory stock prices are 2 each if the game ends in War (not solitaire).
 */
public final class War {

    private War() {}

    public static boolean active(GameState g) { return g.war != null; }

    public static boolean independent(GameState g, int pi) { return g.war != null && g.war.independents.contains(pi); }

    public static boolean loyalist(GameState g, int pi) { return g.war != null && !g.war.independents.contains(pi); }

    /** A player completed a Casus Belli Future: the War starts (once), or they join the Independents. */
    static void casusBelli(GameState g, Player p) {
        if (Boolean.TRUE.equals(g.warOver)) {
            Dice.log(g, "A War of Independence can happen only once: " + p.name + "'s Casus Belli starts none.", p.idx, null);
            return;
        }
        if (g.war == null) {
            g.war = new WarState();
            g.war.since = g.year;
            Dice.log(g, "WAR OF INDEPENDENCE! " + p.name + " is an Independent, the other players are Loyalists until the Sunspot Cube leaves this season.", null, "event");
        } else if (!g.war.independents.contains(p.idx)) {
            Dice.log(g, p.name + " also claims a Casus Belli and becomes an Independent.", p.idx, "event");
        } else return;
        g.war.independents.add(p.idx);
        Contracts.dissolveEnemyPartners(g); // Module 4 (4B7a)
        unanchorHome(g, p);
    }

    /** The War ends (the Sunspot Cube left its season). */
    static void end(GameState g) {
        if (g.war == null) return;
        g.war = null;
        g.warOver = true;
        Dice.log(g, "The War of Independence ends: privileges and the Earth Operations are back.", null, "system");
    }

    /** An Independent's Home Bernal must unanchor at the first opportunity (free action): now, or at the start of their Turn. */
    static void unanchorHome(GameState g, Player p) {
        if (!independent(g, p.idx) || !StateOps.hasModule(g, "m2")) return;
        String key = BernalStack.homeKey(p);
        if (key == null) return;
        BernalStack.forcedUnanchor(g, p, key);
    }

    /** Why an Earth Operation is not possible, or null (no War). */
    public static String earthBlock(GameState g, String what) {
        return g.war == null ? null : "War of Independence: no Earth Operations (" + what + ").";
    }

    public static void requireNoEarth(GameState g, String what) { check(g.war == null, earthBlock(g, what)); }

    /** FINAO may not be paid during War. */
    public static void requireNoFinao(GameState g) { check(g.war == null, "FINAO is not allowed during War."); }
}
