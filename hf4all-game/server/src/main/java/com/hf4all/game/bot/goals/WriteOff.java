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
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null) return null;
        java.util.function.Predicate<CardInst> mine = c -> c.crew == null && (uids == null || (c.uid != null && uids.contains(c.uid)));
        boolean cards = s.cards.stream().anyMatch(mine);
        boolean crew = withCrew && s.cards.stream().anyMatch(c -> c.crew != null && c.crew.equals(p.crew)) && StateOps.canFelony(g, p);
        if (!cards && !crew) return null;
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
                }
            }
            Player q = ops.state().players.get(me);
            StateOps.CrewLoc loc = StateOps.crewLocation(ops.state(), q); // the stack may have been renamed (a dissolved Bernal Stack)
            if (withCrew && crew && loc != null && loc.pi() == me && StateOps.canFelony(ops.state(), q) && !StateOps.atBank(q, loc.node())) {
                if (ops.exec(Cmd.of("actions.murder", me, loc.key(), loc.idx()).labeled("write-off: Suicide of the Crew (it returns to the Bank)"))) did = true;
            }
            return did;
        }, null, Map.of(EVIDENCE, true));
    }

    /**
     * Write off the Crew alone: Murder/Suicide of our Crew where it stands (a Felony, E7c: it returns to the Bank; a glory chit
     * aboard scores its low side). Null when no Felony is possible or the Crew is at the Bank.
     */
    public static MacroAction crewAction(GameState g, int me, Goal source, String why) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        if (loc == null || loc.pi() != me || StateOps.atBank(p, loc.node()) || !StateOps.canFelony(g, p)) return null;
        return new MacroAction("write off the Crew (" + why + ")", source, ops -> {
            Player q = ops.state().players.get(me);
            StateOps.CrewLoc l = StateOps.crewLocation(ops.state(), q);
            if (l == null || l.pi() != me || StateOps.atBank(q, l.node())) return false;
            return ops.exec(Cmd.of("actions.murder", me, l.key(), l.idx()).labeled("write-off: Suicide of the Crew (it returns to the Bank)"));
        }, null, Map.of(EVIDENCE, true));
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
