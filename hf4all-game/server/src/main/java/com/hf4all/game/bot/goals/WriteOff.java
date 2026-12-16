package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The bounded price of giving a stack up and rebuilding it, which replaces the "unreachable" sentinel in the goals' distances
 * (a goal that sees no route prices the write-off instead): the planner's deltas and risk stakes stay bounded, and the
 * write-off is a real candidate too ({@link #action}).
 * <pre>
 *   writeOff(stack) = turns(1)                       the voluntary decommissions (free actions: the cards go to the Hand)
 *                   + aquas(boost cost of its cards)  boosted again
 *                   + turns(1)                        the re-boost
 *                   + aquas(fuel and FTs aboard)      lost
 *                   + crew                            the Crew aboard: turns(1) + writeOff.felony when a Felony is possible
 *                                                     (Murder/Suicide returns it to the Bank, E7c), else writeOff.strandedCrew
 * </pre>
 * The goal adds its own remaining stages from the Hand.
 */
public final class WriteOff {

    private WriteOff() {}

    /** The evidence key that marks a write-off macro-action (the planner's stuck bonus finds it). */
    public static final String EVIDENCE = "writeOff";

    /** The write-off of stack {@code key} of ours (0 for no stack). */
    public static double cost(GameState g, int me, String key, Currency cur, BotParams params) {
        Player p = g.players.get(me);
        Stack s = key == null ? null : p.stacks.get(key);
        if (s == null) return 0;
        int boost = 0;
        boolean crew = false;
        for (CardInst c : s.cards) {
            if (c.crew != null) { crew = true; continue; }
            boost += Cards.massOf(c);
        }
        int fuel = s.fuel == null ? 0 : FuelTrack.stepToPos(s.fuel.wet).mass() - FuelTrack.stepToPos(FuelTrack.massToStep(s.fuel.dry)).mass();
        double d = cur.turns(2) + cur.aquas(boost + Math.max(0, fuel) + s.ftsOr0());
        if (crew) d += crewCost(g, p, cur, params);
        return d;
    }

    /** The Crew aboard a stack written off: a Felony when possible, else stranded. */
    public static double crewCost(GameState g, Player p, Currency cur, BotParams params) {
        return StateOps.canFelony(g, p) ? cur.turns(1) + params.writeOff.felony : params.writeOff.strandedCrew;
    }

    /**
     * Write off stack {@code key}: every card but the Crew voluntarily decommissioned to the Hand (the Bernal card last), then,
     * when a Felony is possible, Murder/Suicide of our Crew aboard (it returns to the Bank). Null when there is nothing to do.
     */
    public static MacroAction action(GameState g, int me, String key, Goal source, String why) { return action(g, me, key, source, why, true); }

    /** {@code withCrew}: also Murder/Suicide of our Crew aboard when a Felony is possible (false: only the cards). */
    public static MacroAction action(GameState g, int me, String key, Goal source, String why, boolean withCrew) { return action(g, me, key, source, why, withCrew, null); }

    /** As {@link #action(GameState, int, String, Goal, String, boolean)}, only the cards with these uids when {@code uids} is not null. */
    public static MacroAction action(GameState g, int me, String key, Goal source, String why, boolean withCrew, java.util.Set<Integer> uids) {
        return action(g, me, key, source, why, withCrew, uids, java.util.Set.of());
    }

    /**
     * As above, never the cards with the uids in {@code keep}: the cards a goal holds ({@code GoalContext.reservedUids}, change 265) stay in the
     * stack. Seed 1451 (loop g69) P1 Y56: the dead Rocket written off at Phoebe sent the Penning Trap and the Cermet NERVA Fission to the Hand -
     * the Factory built there made the Dense Plasma H-B Focus Fusion next Turn, and its TW (Y58) stood without a reactor to the end.
     */
    public static MacroAction action(GameState g, int me, String key, Goal source, String why, boolean withCrew, java.util.Set<Integer> uids, java.util.Set<Integer> keep) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null) return null;
        // Change 191 (colonists-01): never a Human Colonist - its voluntary decommission is a Felony the engine refuses (2A3e, 2C2b): it stays
        // aboard with the Crew (the drop), or, with no Crew aboard, its Murder/Suicide returns it to the Bank when a Felony is possible.
        java.util.function.Predicate<CardInst> human = c -> c.crew == null && com.hf4all.game.engine.Colonists.isColonist(c) && com.hf4all.game.engine.Colonists.isHuman(g, c);
        java.util.function.Predicate<CardInst> mine = c -> c.crew == null && !human.test(c) && (uids == null || (c.uid != null && uids.contains(c.uid))) && (c.uid == null || !keep.contains(c.uid));
        boolean cards = s.cards.stream().anyMatch(mine);
        List<String> ids = s.cards.stream().filter(mine).map(c -> c.id).toList(); // what goes back to the Hand (PlanPruning)
        boolean crewAboard = s.cards.stream().anyMatch(c -> c.crew != null && c.crew.equals(p.crew));
        boolean crew = withCrew && crewAboard && StateOps.canFelony(g, p);
        boolean colonist = withCrew && !crewAboard && uids == null && s.cards.stream().anyMatch(human) && StateOps.canFelony(g, p) && !StateOps.atBank(p, s.node);
        if (!cards && !crew && !colonist) return null;
        return new MacroAction("write off the " + key + " (" + why + ")", source, ops -> {
            boolean did = false;
            // The Bernal card last: decommissioning it dissolves a Bernal Stack and renames what is left (2B2).
            for (boolean bernal : new boolean[] {false, true}) {
                for (int i = ops.state().players.get(me).stacks.get(key) == null ? -1 : ops.state().players.get(me).stacks.get(key).cards.size() - 1; i >= 0; i--) {
                    Stack st = ops.state().players.get(me).stacks.get(key);
                    if (st == null || i >= st.cards.size()) continue;
                    CardInst c = st.cards.get(i);
                    if (!mine.test(c) || BernalStack.isBernalCard(c) != bernal) continue;
                    if (ops.exec(Cmd.of("actions.voluntaryDecommission", key, i).labeled("write-off: decommission to the Hand"))) did = true;
                    if (ops.state().pending != null) return did;
                }
            }
            Player q = ops.state().players.get(me);
            StateOps.CrewLoc loc = StateOps.crewLocation(ops.state(), q); // the stack may have been renamed (a dissolved Bernal Stack)
            if (withCrew && crew && loc != null && loc.pi() == me && StateOps.canFelony(ops.state(), q) && !StateOps.atBank(q, loc.node())) {
                if (ops.exec(Cmd.of("actions.murder", me, loc.key(), loc.idx()).labeled("write-off: Suicide of the Crew (it returns to the Bank)"))) did = true;
            } else if (colonist) {
                Stack st = ops.state().players.get(me).stacks.get(key);
                for (int i = 0; st != null && i < st.cards.size(); i++)
                    if (human.test(st.cards.get(i))) {
                        if (ops.exec(Cmd.of("actions.murder", me, key, i).labeled("write-off: Suicide of the Colonist (it returns to the Bank, 2C2b)"))) did = true;
                        break; // once per Turn
                    }
            }
            return did;
        }, null, Map.of(EVIDENCE, true, com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, ids));
    }

    /** The write-off actions of several stacks (the ones that exist). */
    public static List<MacroAction> actions(GameState g, int me, Goal source, String why, String... keys) {
        List<MacroAction> out = new ArrayList<>();
        for (String k : keys) {
            MacroAction a = action(g, me, k, source, why);
            if (a != null) out.add(a);
        }
        return out;
    }
}
