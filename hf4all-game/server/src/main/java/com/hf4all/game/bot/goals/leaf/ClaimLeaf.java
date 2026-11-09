package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A Claim on a Site, the leaf {@code claim[stack=KEY, site=NODE]} (BOT-KONCEPCJA-3, section 3; I6): the prospect of the Site
 * where our stack stands, by the option with the best (lowest) ISRU reading, never Luna except as the 1st Player (WNIOSKI 18);
 * a Colocated Prospector with its free action unused prospects for free (2C1b; it is also proposed with the Operation used). A
 * failed Size Roll costs the attempt only ({@link GoalPlanner#EV_GAIN_AT_STAKE}: the risk is priced on the gain).
 * On a rival's Claim that is not industrialized, the Claim Jump where the engine allows it (a Felony).
 * <pre>
 *   distance = 0 claimed by us, or standing there with a prospect (or the jump) possible; turns(1) while it waits for transport
 * </pre>
 */
public final class ClaimLeaf extends Leaf {

    public static final String NAME = "claim";

    public ClaimLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new ClaimLeaf(p, params)); }

    /** The claim parameters. */
    public static Map<String, String> args(String stack, String site) { return Map.of("stack", stack, "site", site); }

    private String site() { return arg("site", null); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        Site s = g.sites.get(p.get("site"));
        return s != null && s.claim != null && s.claim == me;
    }

    /** Our stack stands on the Site, or a raygun of ours has it in reach ({@code Operations.prospectOptions}). */
    private boolean there(GameState g, int me) {
        String n = StateOps.stackNode(g.players.get(me), arg("stack", "rocket"));
        return n != null && (n.equals(site()) || FreeActions.prospectOption(g, me, site()) != null);
    }

    /**
     * The Sites one prospect by option {@code opt} takes: the Site alone, or with a raygun every target of the option (one Operation,
     * a Size Roll on each: the Koronis cluster from Lagrange 384 is ten Sites, 2026-11-04), Luna only as the 1st Player.
     */
    static List<String> targets(GameState g, int me, int opt, String site) {
        com.hf4all.game.engine.Operations.ProspectOpt o = com.hf4all.game.engine.Operations.prospectOptions(g).get(opt);
        if (!o.raygun) return List.of(site);
        List<String> out = new ArrayList<>();
        for (String id : o.targets) if (!com.hf4all.game.engine.Operations.isLuna(id) || g.firstPlayer == me) out.add(id);
        if (!out.contains(site)) out.add(0, site);
        return out;
    }

    /** A rival's Claim we may jump: not industrialized, our Crew there, a Felony possible. */
    private boolean jumpable(GameState g, int me) {
        Site s = g.sites.get(site());
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        return s != null && s.claim != null && s.claim != me && !s.factory && StateOps.canFelony(g, p) && loc != null && loc.pi() == me && site().equals(loc.node());
    }

    @Override public double distance(GameState g, int me) {
        if (satisfies(g, me, params())) return 0;
        return there(g, me) && (FreeActions.prospectOption(g, me, site()) != null || jumpable(g, me)) ? 0 : cur.turns(1);
    }

    @Override public String status(GameState g, int me) { return "claim " + site() + (there(g, me) ? ": there" : ": not there yet"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me) || !there(g, me) || satisfies(g, me, params())) return out;
        String name = GameData.get().map.name(site());
        Integer opt = FreeActions.prospectOption(g, me, site());
        // 2C1b: the Prospector must be Colocated with the prospecting stack (a raygun prospects from orbit: the stack's Space, not the Site).
        boolean free = opt != null ? ColonistUse.freeProspector(g, me, com.hf4all.game.engine.Operations.prospectOptions(g).get(opt).node) : ColonistUse.freeProspector(g, me, site());
        List<String> ids = opt == null ? List.of(site()) : targets(g, me, opt, site());
        if (ids.size() > 1) { // the rerolls of the Operation (the Blink Telescope's on the first Site, the Nanites' by this order) go where a Claim is worth most
            com.hf4all.game.bot.goals.RocketKit.Ship ship = com.hf4all.game.bot.goals.RocketKit.shipOf(g, me, arg("stack", "rocket"), ctx);
            ids = com.hf4all.game.bot.goals.ProspectOdds.order(g, me, StateOps.stackNode(g.players.get(me), arg("stack", "rocket")), ids, true, ship == null ? t -> true : com.hf4all.game.bot.goals.FactoryNetworkGoal.byThrust(ship));
        }
        String what =ids.size() == 1 ? "prospect " + name : "prospect " + ids.size() + " Sites from " + GameData.get().map.name(StateOps.stackNode(g.players.get(me), arg("stack", "rocket"))) + " with the laser";
        if (opt == null && ctx != null && ctx.log() != null && g.sim == null && g.turn.op == null) {
            // On the Site with nothing to prospect with: the engine's reading, for the log (a seed-7 replay of 2026-11-04 had a Rocket with a
            // complete kit on Mars 341, the goal asking for the prospect and the plan Fundraising for ten Turns - the cause was never seen).
            StringBuilder sb = new StringBuilder();
            for (var o : com.hf4all.game.engine.Operations.prospectOptions(g)) sb.append(o.name).append(" ISRU ").append(o.isru).append(" in ").append(o.key).append(" -> ").append(o.targets).append("; ");
            ctx.log().note(g, me, id() + ": on " + name + " with no prospect option for it (Hydration " + com.hf4all.game.engine.Operations.siteWater(g, g.players.get(me), site())
                    + ", options: " + (sb.length() == 0 ? "none" : sb) + ")");
        }
        if (opt != null && (free || g.turn.op == null))
            out.add(MacroAction.of(label(what) + (free ? " (the Prospector's free action)" : ""), this,
                    Cmd.of("ops.prospect", opt, ids, false, null, ids, free).withEvidence(GoalPlanner.EV_GAIN_AT_STAKE, true)));
        if (jumpable(g, me)) out.add(MacroAction.of("jump the Claim on " + name + " (a Felony)", this, Cmd.of("actions.claimJump")));
        return tagAll(out);
    }
}
