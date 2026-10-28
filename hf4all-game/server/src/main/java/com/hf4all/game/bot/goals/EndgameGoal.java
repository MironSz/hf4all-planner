package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * "VP now" in the last {@code endgame.years} years (WNIOSKI 17). The distance is the VP of the conversions still open, each
 * {@code vp(VP)}, so it falls as one is made:
 * <ul>
 *   <li>a Colony on each of our Factories without one: 1 + the Site's bonus (Submarine +2, Astrobiology +1);</li>
 *   <li>in the last 2 years, a delegate from every free cube (when one can be elected): 1 each;</li>
 *   <li>on the last year, the Rocket figure on the map: 1 when we have no Rocket stack.</li>
 * </ul>
 * Unspent Aquas in the last 3 years are only reported in the status line (a later goal spends them). The Claims of the last
 * years are the claims-and-glory goal's: this goal adds {@code endgame.claimsBoost} to its importance. Importance:
 * {@code endgame.priority x (years - yearsLeft + 1) / years}, 1 at most.
 */
public final class EndgameGoal implements Goal {

    public static final String ID = "endgame";

    private final BotParams params;
    private final Currency cur;

    public EndgameGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) { return yearsLeft(g) <= params.endgame.years; }

    @Override public double importance(GameState g, int me) {
        int y = params.endgame.years;
        return params.endgame.priority * Math.min(1.0, (y - yearsLeft(g) + 1) / (double) Math.max(1, y));
    }

    @Override public Map<String, Double> boosts(GameState g, int me) {
        return Glitches.merge(Map.of(ClaimsGloryGoal.ID, params.endgame.claimsBoost), Glitches.boost(g, me, () -> importance(g, me), params, "rocket"));
    }

    /** VP of a Colony on this Site: 1 + the Site's bonus. */
    static int colonyVp(String node) {
        GameMap.Node n = GameData.get().map.node(node);
        return 1 + (n.sub ? 2 : 0) + (n.astro ? 1 : 0);
    }

    /** Our Factories without a Colony. */
    static List<String> bareFactories(GameState g, int me) {
        List<String> out = new ArrayList<>();
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && !s.colony && s.claim != null && s.claim == me) out.add(id);
        }
        return out;
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket"); }

    /** The distance without the Glitch penalty of the stacks the goal relies on ({@link Glitches}). */
    double raw(GameState g, int me) {
        Player p = g.players.get(me);
        double vp = 0;
        for (String id : bareFactories(g, me)) vp += colonyVp(id);
        int left = yearsLeft(g);
        if (left <= 1 && !Politics.electable(g, me).isEmpty()) vp += Math.max(0, Politics.cubesFree(g, me));
        if (left <= 0 && p.stacks.rocket == null) vp += 1;
        return cur.vp(vp);
    }

    @Override public String status(GameState g, int me) {
        Player p = g.players.get(me);
        String aquas = yearsLeft(g) <= 3 ? ", " + p.aquas + " Aquas unspent" : "";
        return String.format(java.util.Locale.ROOT, "%d Factories without a Colony%s (distance %.2f)", bareFactories(g, me).size(), aquas, distance(g, me));
    }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        // A Colony where the Crew stands on our Factory - never with a glory chit aboard (the parade first, WNIOSKI 6).
        if (loc != null && bareFactories(g, me).contains(loc.node())) {
            CardInst crew = RocketKit.crewCard(p);
            if (crew != null && crew.glory == null) out.add(MacroAction.of("build a Colony at " + GameData.get().map.name(loc.node()), this, Cmd.of("actions.buildColony")));
        }
        int left = yearsLeft(g);
        if (left <= 1 && g.turn.op == null && Politics.cubesFree(g, me) > 0) {
            List<String> el = Politics.electable(g, me);
            if (!el.isEmpty()) {
                String own = Politics.factionIdeology(p);
                String pick = el.contains(own) ? own : el.get(0);
                out.add(MacroAction.of("Fundraise with a delegate into " + pick + " (endgame)", this, Cmd.of("ops.fundraise", pick)));
            }
        }
        if (left <= 0 && p.stacks.rocket == null && loc != null && StateOps.bankNode(p).equals(loc.node())) {
            String bankKey = BernalStack.homeKey(p) != null ? BernalStack.homeKey(p) : "leo";
            if (bankKey.equals(loc.key())) out.add(MacroAction.of("the Rocket figure on the map (the Crew into a Rocket at the Bank)", this,
                    Cmd.of("actions.transfer", bankKey, "rocket", List.of(loc.idx()), 0, 0)));
        }
        return out;
    }
}
