package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.Rules;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A Space Elevator, the leaf {@code elevator[site=NODE]} (BOT-KONCEPCJA-3, section 3; 1B9): the Epic Hazard Operation that builds
 * an elevator with an end at {@code NODE}, performed by the first cube of ours the engine offers (a Factory, the Freighter, a
 * Mobile Factory, a promoted Colonist), with FINAO (change 202: EpicHazards; the roll only during War or at the end of the game).
 * <pre>
 *   distance = 0 built, or with the Epic Hazard possible; turns(1) while the cube waits for its transport
 * </pre>
 */
public final class ElevatorLeaf extends Leaf {

    public static final String NAME = "elevator";

    public ElevatorLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new ElevatorLeaf(p, params)); }

    private String site() { return arg("site", null); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        String s = p.get("site");
        for (Rules.Elevator e : Elevators.all()) if ((e.a().equals(s) || e.b().equals(s)) && Elevators.built(g, e.id())) return true;
        return false;
    }

    /** The engine's option of an elevator with an end at the Site, or null. */
    private Elevators.Opt option(GameState g, int me) {
        if (g.current != me) return null;
        for (Elevators.Opt o : Elevators.options(g)) if ((o.a.equals(site()) || o.b.equals(site())) && !o.units.isEmpty()) return o;
        return null;
    }

    @Override public double distance(GameState g, int me) { return satisfies(g, me, params()) || option(g, me) != null ? 0 : cur.turns(1); }

    @Override public String status(GameState g, int me) { return "an elevator at " + site() + (option(g, me) == null ? ": not possible yet" : ": possible"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        Elevators.Opt o = opFree(g, me) ? option(g, me) : null;
        if (o == null || satisfies(g, me, params())) return out;
        // Change 202 (opening-03): FINAO always, a roll only where EpicHazards allows (War, the end of the game); short of its money the build waits.
        com.hf4all.game.bot.EpicHazards.Choice choice = com.hf4all.game.bot.EpicHazards.choose(g, me, 0);
        if (choice == com.hf4all.game.bot.EpicHazards.Choice.WAIT) return out;
        boolean finao = choice == com.hf4all.game.bot.EpicHazards.Choice.PAY;
        out.add(MacroAction.of(label("build the " + o.name + " Space Elevator (Epic Hazard" + (finao ? ", FINAO" : "") + ")"), this, Cmd.of("ops.epicHazard", o.elevator, o.units.get(0).key, finao)));
        return tagAll(out);
    }
}
