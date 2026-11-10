package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Anchoring a Bernal Stack, the leaf {@code anchor[stack=KEY, at=NODE]} (BOT-KONCEPCJA-3, section 3; 2B5): {@code ops.anchor}
 * without a push, as v2 anchored. A Colocated Industrialist with its free action unused anchors for free (2C1c): the
 * Operation stays free, and the anchoring is proposed with the Operation used too. The first Home Bernal's anchoring moves the
 * Bank away from LEO (2B3a: the Crew in the LEO Stack goes along, the Aquas are no longer available in LEO); a Crew in a Rocket in
 * LEO that cannot reach the anchoring Space with the fuel aboard would be stranded there, so it steps into the LEO Stack first
 * ({@link #crewLeftInLeo}; the Rocket's other cards are decommissioned to the Hand) and the anchoring takes it along.
 * <pre>
 *   distance = 0 anchored there, or standing there with the anchoring possible; turns(1) while it waits for its transport
 * </pre>
 */
public final class AnchorLeaf extends Leaf {

    public static final String NAME = "anchor";

    public AnchorLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new AnchorLeaf(p, params)); }

    /** The anchor parameters. */
    public static Map<String, String> args(String stack, String at) { return Map.of("stack", stack, "at", at); }

    private String key() { return arg("stack", BernalStack.KALPANA); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        Stack s = g.players.get(me).stacks.get(p.getOrDefault("stack", BernalStack.KALPANA));
        return BernalStack.isAnchored(s) && s.node.equals(p.get("at"));
    }

    /** The stack stands at the place and the engine would anchor it. */
    boolean ready(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key());
        return s != null && s.node.equals(arg("at", null)) && BernalStack.anchorOpt(g, p, key(), false).ok;
    }

    @Override public double distance(GameState g, int me) { return satisfies(g, me, params()) || ready(g, me) ? 0 : cur.turns(1); }

    @Override public String status(GameState g, int me) { return "anchor the " + key() + " at " + arg("at", "?") + (ready(g, me) ? ": ready" : ": not there yet"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me) || !ready(g, me)) return out;
        boolean free = ColonistUse.freeIndustrialist(g, me, arg("at", null));
        if (!free && g.turn.op != null) return out;
        String label = label("anchor the " + key() + " at " + GameData.get().map.name(arg("at", null))) + (free ? " (the Industrialist's free action)" : "");
        // Change 202 (opening-03): an anchoring with an Epic Hazard (Lofstrom Loop / GEO Elevator in a Home Orbit, 2B4f, 2B4i) pays FINAO, or waits
        // for its money (the Home Bernal goal asks it) - never a roll, not even at the end of the game or in War (the user's rule of 2026-11-10).
        Player p = g.players.get(me);
        boolean epic = BernalStack.anchorOpt(g, p, key(), false).epicHazard;
        com.hf4all.game.bot.EpicHazards.Choice choice = epic ? com.hf4all.game.bot.EpicHazards.chooseAnchoring(g, me) : com.hf4all.game.bot.EpicHazards.Choice.ROLL;
        if (choice == com.hf4all.game.bot.EpicHazards.Choice.WAIT) return out;
        boolean finao = choice == com.hf4all.game.bot.EpicHazards.Choice.PAY;
        Cmd anchor = Cmd.of("ops.anchor", key(), Map.of(), free, finao);
        if (finao) label += " (FINAO: no Epic Hazard Roll)";
        if (!crewLeftInLeo(g, me, ctx, arg("at", null))) out.add(MacroAction.of(label, this, anchor));
        else out.add(new MacroAction(label + " (the Crew steps out of its Rocket in LEO to go along)", this, ops -> crewIntoLeoStack(ops) && ops.exec(anchor), null, null));
        return tagAll(out);
    }

    /**
     * Would the first Home Bernal's anchoring at {@code at} leave our Crew behind in LEO: the Crew in a Rocket in LEO, no Home Bernal
     * yet, and no route from LEO to {@code at} with the fuel aboard (once the Bank has moved, LEO sells no fuel)?
     */
    static boolean crewLeftInLeo(GameState g, int me, GoalContext ctx, String at) {
        Player p = g.players.get(me);
        String leo = GameData.get().map.leo;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (BernalStack.hasHome(p) || loc == null || !"rocket".equals(loc.key()) || !leo.equals(loc.node()) || leo.equals(at)) return false;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        Routes rt = ship == null ? null : RocketKit.routes(ctx, ship, leo, ship.fuelSteps(), g.cyclePos);
        return rt == null || rt.best(at) == null;
    }

    /** The Rocket's cards but the Crew decommissioned to the Hand, then the Crew moved into the LEO Stack; true when it is there. */
    private static boolean crewIntoLeoStack(GameOps ops) {
        int me = ops.me();
        Stack r = ops.state().players.get(me).stacks.rocket;
        for (int i = r == null ? -1 : r.cards.size() - 1; i >= 0; i--)
            if (r.cards.get(i).crew == null) ops.exec(Cmd.of("actions.voluntaryDecommission", "rocket", i).labeled("the Rocket left in LEO: decommission to the Hand"));
        StateOps.CrewLoc loc = StateOps.crewLocation(ops.state(), ops.state().players.get(me));
        return loc != null && "rocket".equals(loc.key())
                && ops.exec(Cmd.of("actions.transfer", "rocket", "leo", List.of(loc.idx()), 0, 0).labeled("the Crew into the LEO Stack"));
    }
}
