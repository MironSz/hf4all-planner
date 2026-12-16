package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;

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

    /* ---------------------------------------------------------------- change 189: keep it or found a Colony with it */

    /**
     * Change 189 (colonists-01, the user's rule of 2026-11-10: an Engineer speeds up ET production a lot, a Miner the refuels - "often we
     * may want to wait a few rounds, or never found it, when the gain is large"): the VP-equivalent of keeping Colonist {@code c} in play
     * rather than founding a Colony with it now. The Operations its profession saves - now (what the bot plans: the Engineer's extra ET
     * cards at the Factory where it would save most, the Industrialist's free industrialization of our open Claims and of a kit aboard) plus
     * a rate a year to the end of the game (colonies.*PerYear) - less the rate of the replacement exomigrated at the founding (the mean of the
     * four professions, 2A6); never below 0.
     * <pre>
     *   keep = turns(max(0, now + (rate(profession) - mean rate) x years left))
     * </pre>
     */
    public static double keepValue(GameState g, int me, CardInst c, BotParams params) {
        if (c == null || !Colonists.isColonist(c)) return 0;
        String prof = Cards.stats(c).profession;
        Player p = g.players.get(me);
        int yearsLeft = Math.max(0, g.config.cycles * 12 - g.year);
        int factories = 0, openClaims = 0;
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s == null || s.claim == null || s.claim != me) continue;
            if (s.factory) factories++; else if (!s.busted) openClaims++;
        }
        BotParams.Colonies cp = params.colonies;
        double eng = cp.engineerPerFactoryYear * Math.max(1, factories);
        double mean = (eng + cp.minerPerYear + cp.industrialistPerYear + cp.prospectorPerYear) / 4;
        double rate, now = 0;
        switch (prof == null ? "" : prof) {
            case "engineer" -> {
                rate = eng;
                if (g.current == me) for (int saved : FactoryNetworkGoal.producePlan(g, me).values()) now = Math.max(now, saved);
            }
            case "miner" -> rate = cp.minerPerYear;
            case "industrialist" -> {
                rate = cp.industrialistPerYear;
                now = openClaims + (kitAboard(g, me) ? 1 : 0);
            }
            case "prospector" -> rate = cp.prospectorPerYear;
            default -> rate = mean;
        }
        double base = "p".equals(c.side) ? new Currency(params).vp(6.0) : 0.0;
        return base + new Currency(params).turns(Math.max(0, now + (rate - mean) * yearsLeft));
    }

    /** A factory kit aboard our Rocket away from the Bank (its Factory is still to come). */
    private static boolean kitAboard(GameState g, int me) {
        Player p = g.players.get(me);
        return p.stacks.rocket != null && !StateOps.atBank(p, p.stacks.rocket.node) && FactoryNetworkGoal.kitAboard(g, me);
    }

    /** VP-equivalent of a Colony on Site {@code node}: its dome and the Site's bonus (the delegates are not counted: cubes go to Factories first). */
    public static double colonyValue(String node, BotParams params) { return new Currency(params).vp(ColoniesGoal.colonyVp(node)); }

    /** Change 189: does Colonist {@code c} found the Colony on {@code node} now - is the Colony worth more than keeping it? */
    public static boolean founds(GameState g, int me, CardInst c, String node, BotParams params) {
        return colonyValue(node, params) >= keepValue(g, me, c, params);
    }
}
