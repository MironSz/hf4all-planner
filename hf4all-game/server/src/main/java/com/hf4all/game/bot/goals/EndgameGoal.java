package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.goals.leaf.BuildBernalLeaf;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.RocketFigureLeaf;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "VP now" in the last {@code endgame.years} years (WNIOSKI 17), layer 1 of the goal DAG. The distance is the VP of the conversions
 * still open, each {@code vp(VP)}, so it falls as one is made:
 * <ul>
 *   <li>in the delegates' window, a delegate from every free cube (when one can be elected): 1 each;</li>
 *   <li>on the last year, the Rocket figure on the map: 1 when we have no Rocket stack;</li>
 *   <li>in the last {@code endgame.conversionYears}, a Bernal card in the Hand built at the Home Bernal: its figure, 1 token VP
 *       (2D2; Aquas into VP).</li>
 * </ul>
 * The Colonies are the colonies goal's and the Claims of the last years the claims-and-glory goal's: this goal boosts both (and
 * the second Bernal) LOW / MID. Importance: {@code endgame.priority x (years - yearsLeft + 1) / years}, 1 at most.
 * Boosts: from {@code endgame.conversionYears} left a delegate from every free cube ({@code cubes[n]} HIGH), the sale of spare
 * cards MID and the construction of a Bernal card in the Hand ({@code build-bernal}); {@code rocket-figure} on the last year;
 * {@code colonies}, {@code dirtside-bernal}.
 */
public final class EndgameGoal implements Goal {

    public static final String ID = "endgame";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public EndgameGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    /** The cubes free for delegates: free cubes less those the factory network still plans to place. */
    int freeForDelegates(GameState g, int me) {
        int planned = 0;
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof FactoryNetworkGoal fg) planned = fg.plannedCubes(g, me);
        return Math.max(0, Politics.cubesFree(g, me) - planned);
    }

    /** The delegates' window: once {@code yearsLeft <= free cubes + 2} (one Fundraise a Turn), every free cube is a delegate (1 VP). */
    boolean delegateTime(GameState g, int me) {
        int free = freeForDelegates(g, me);
        return free > 0 && yearsLeft(g) <= free + 2 && !Politics.electable(g, me).isEmpty();
    }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) { return yearsLeft(g) <= params.endgame.years; }

    @Override public double importance(GameState g, int me) {
        int y = params.endgame.years;
        return params.endgame.priority * Math.min(1.0, (y - yearsLeft(g) + 1) / (double) Math.max(1, y));
    }

    @Override public double distance(GameState g, int me) {
        double vp = 0;
        if (delegateTime(g, me)) vp += freeForDelegates(g, me);
        if (yearsLeft(g) <= 0 && g.players.get(me).stacks.rocket == null) vp += 1;
        if (buildable(g, me) != null) vp += 1;
        return cur.vp(vp);
    }

    /** In the conversion years: a Bernal card in the Hand that can be built at the Home Bernal now (a free figure, the Aquas), or null. */
    String buildable(GameState g, int me) {
        Player p = g.players.get(me);
        if (yearsLeft(g) > params.endgame.conversionYears || !BernalStack.hasHome(p) || BernalStack.freeFigures(p).isEmpty() || p.aquas < BernalStack.BUILD_COST) return null;
        int bi = BernalKit.handIndex(p, "bernal");
        if (bi < 0) return null;
        String id = p.hand.get(bi);
        if (params.dirtside.value >= 8.0 && yearsLeft(g) > 2) {
            DirtsideBernalGoal dg = new DirtsideBernalGoal(params);
            if (!dg.anchorages(g, me).isEmpty() && !dg.promotable(g, me, id)) return null;
        }
        return id;
    }

    @Override public String status(GameState g, int me) {
        Player p = g.players.get(me);
        String aquas = yearsLeft(g) <= 3 ? ", " + p.aquas + " Aquas unspent" : "";
        return String.format(java.util.Locale.ROOT, "%d delegates%s (distance %.2f)", Politics.delegates(g, me), aquas, distance(g, me));
    }

    @Override public Set<String> boostsTo() {
        return Set.of(CubesLeaf.NAME, DiscardCardLeaf.NAME, RocketFigureLeaf.NAME, ColoniesGoal.ID, DirtsideBernalGoal.ID, BuildBernalLeaf.NAME, CrewHomeGoal.ID);
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        out.add(Asks.to(this, params, ColoniesGoal.ID, Map.of(), "the last Colonies"));
        out.add(Asks.to(this, params, DirtsideBernalGoal.ID, Map.of(), "the second Bernal's VP"));
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc != null && !StateOps.bankNode(g.players.get(me)).equals(loc.node())) out.add(Asks.to(this, params, CrewHomeGoal.ID, Map.of(), "the Crew home for the last Turns"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        boolean converting = yearsLeft(g) <= params.endgame.conversionYears;
        if ((converting || delegateTime(g, me)) && freeForDelegates(g, me) > 0) out.add(Asks.delegates(this, params, Politics.delegates(g, me) + freeForDelegates(g, me), "Fundraise with a delegate (endgame)"));
        if (converting) out.add(Asks.sale(this, params, "endgame: cards into Aquas"));
        String bernal = buildable(g, me);
        if (bernal != null) out.add(Asks.to(this, params, BuildBernalLeaf.NAME, Map.of("card", bernal), "construct a Bernal for its figure (endgame)"));
        if (yearsLeft(g) <= 0) out.add(Asks.to(this, params, RocketFigureLeaf.NAME, Map.of(), "the Rocket figure on the map (the Crew into a Rocket at the Bank)"));
        return out;
    }
}
