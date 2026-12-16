package com.hf4all.game.bot;

import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Events;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.StateCopy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Layer-3 forward beam search planner.
 * Performs bounded lookahead over macro-actions across {@code depthTurns} turns
 * using zero-Gson {@link Simulator.Snapshot} clones and heuristic {@link StateEvaluator}.
 */
public final class BeamPlanner {

    /** Planned first-turn macro-action sequence and search diagnostics. */
    public record Plan(List<MacroAction> firstTurnActions, double bestScore, int nodesExpanded, long elapsedMs) {}

    private static final class BeamNode {
        final Simulator.Snapshot snap;
        final List<MacroAction> firstTurnActions;
        final double guidanceAcc;
        final double score;

        BeamNode(Simulator.Snapshot snap, List<MacroAction> firstTurnActions, double guidanceAcc, double score) {
            this.snap = snap;
            this.firstTurnActions = firstTurnActions;
            this.guidanceAcc = guidanceAcc;
            this.score = score;
        }
    }

    private final BotParams params;
    private final StateEvaluator evaluator;
    private final MissionGenerator missionGenerator;
    private final int beamWidth;
    private final int depthTurns;
    private final int maxActionsPerTurn;
    private final int maxCandidatesPerStep;

    public BeamPlanner(BotParams params, StateEvaluator evaluator, MissionGenerator missionGenerator) {
        this(params, evaluator, missionGenerator, 2, 2, 3, 10);
    }

    public BeamPlanner(BotParams params, StateEvaluator evaluator, MissionGenerator missionGenerator,
                       int beamWidth, int depthTurns, int maxActionsPerTurn, int maxCandidatesPerStep) {
        this.params = params;
        this.evaluator = evaluator;
        this.missionGenerator = missionGenerator;
        this.beamWidth = Math.max(1, beamWidth);
        this.depthTurns = Math.max(1, depthTurns);
        this.maxActionsPerTurn = Math.max(1, maxActionsPerTurn);
        this.maxCandidatesPerStep = Math.max(1, maxCandidatesPerStep);
    }

    /** Searches for the best first-turn macro-action sequence for {@code me} starting from {@code real}. */
    public Plan plan(GameState real, int me) {
        long t0 = System.currentTimeMillis();
        boolean thaw = Currency.frozen() == null;
        if (thaw) {
            Player p = real.players.get(me);
            Currency.freeze(Currency.purse(params, Math.max(0, p.aquas), BernalStack.hasHome(p), Currency.yearsLeft(real)));
        }
        int nodesExpanded = 0;
        try {
            Simulator sim = new Simulator(real, me, params);
            OutOfTurn.Advisor adv = missionGenerator.advisor(me);
            OutOfTurn oot = new OutOfTurn(params);
            sim.setDecider(pv -> oot.decide(sim.state(), me, pv, adv, new ArrayList<>()));

            long deadlineMs = t0 + 1500L;
            runFreeActions(sim);
            double rootScore = evaluator.eval(sim.state(), me);
            List<BeamNode> beam = List.of(new BeamNode(sim.snapshot(), List.of(), 0.0, rootScore));

            for (int t = 0; t < depthTurns; t++) {
                if (t > 0 && System.currentTimeMillis() > deadlineMs) break;
                List<BeamNode> startOfTurn = new ArrayList<>();
                if (t == 0) {
                    startOfTurn.addAll(beam);
                } else {
                    for (BeamNode node : beam) {
                        if (System.currentTimeMillis() > deadlineMs) break;
                        sim.restore(node.snap);
                        if (sim.state().gameOver != null) {
                            startOfTurn.add(node);
                            continue;
                        }
                        if (!Events.endTurnProblems(sim.state()).isEmpty()) continue;
                        try {
                            sim.endTurn();
                        } catch (RuntimeException e) {
                            continue;
                        }
                        if (sim.state().gameOver == null) runFreeActions(sim);
                        double s = evaluator.eval(sim.state(), me) + node.guidanceAcc;
                        startOfTurn.add(new BeamNode(sim.snapshot(), node.firstTurnActions, node.guidanceAcc, s));
                    }
                    if (startOfTurn.isEmpty()) break;
                }

                List<BeamNode> finishedTurn = new ArrayList<>();
                List<BeamNode> active = startOfTurn;
                boolean abortedTurn = false;

                for (int step = 0; step < maxActionsPerTurn && !active.isEmpty(); step++) {
                    if ((t > 0 || step > 0) && System.currentTimeMillis() > deadlineMs) {
                        abortedTurn = (t > 0 && step == 0);
                        break;
                    }
                    Map<String, BeamNode> nextByFp = new LinkedHashMap<>();
                    for (BeamNode node : active) {
                        if ((t > 0 || step > 0 || !nextByFp.isEmpty() || !finishedTurn.isEmpty())
                                && System.currentTimeMillis() > deadlineMs) {
                            abortedTurn = (t > 0 && step == 0);
                            break;
                        }
                        sim.restore(node.snap);
                        GameState st = sim.state();
                        if (st.gameOver != null || st.current != me) {
                            finishedTurn.add(node);
                            continue;
                        }
                        List<MissionGenerator.Proposal> cands = missionGenerator.proposeScored(st, me, t, step, maxCandidatesPerStep);
                        Simulator.Snapshot stepSnap = sim.snapshot();
                        boolean anyChild = false;
                        double wGuidance = t == 0 ? 1.8 : 0.6;
                        for (MissionGenerator.Proposal prop : cands) {
                            if ((t > 0 || step > 0) && System.currentTimeMillis() > deadlineMs) {
                                abortedTurn = (t > 0 && step == 0);
                                break;
                            }
                            MacroAction a = prop.action();
                            if (a.isNothing()) {
                                if (Events.endTurnProblems(stepSnap.state()).isEmpty()) {
                                    // Slightly disfavor empty Turn-0 pass when Operation is unused
                                    double passScore = node.score - (t == 0 && step == 0 && st.turn.op == null ? 0.25 : 0.0);
                                    finishedTurn.add(new BeamNode(stepSnap, node.firstTurnActions, node.guidanceAcc, passScore));
                                }
                                continue;
                            }
                            if (a.invalid(stepSnap.state(), me) != null) continue;
                            if (t == 0 && containsSameAction(node.firstTurnActions, a)) continue;
                            sim.restore(stepSnap);
                            int hardBefore = sim.hardViolations().size();
                            boolean ok;
                            try {
                                ok = a.run(sim);
                            } catch (RuntimeException e) {
                                ok = false;
                            }
                            nodesExpanded++;
                            if (!ok || sim.hardViolations().size() > hardBefore) continue;
                            try {
                                sim.resolvePending();
                                FreeActions.gloryPickup(sim);
                            } catch (RuntimeException e) {
                                continue;
                            }
                            if (sim.state().move != null) continue;

                            double riskPenalty = params.planner.riskWeight * Math.max(0.0, 1.0 - sim.pSuccess()) * 5.0;
                            double childGuidance = Math.min(node.guidanceAcc + prop.guidance() * wGuidance, (t + 1) * 5.0);
                            double score = evaluator.eval(sim.state(), me) + childGuidance - riskPenalty;
                            List<MacroAction> fta = t == 0 ? append(node.firstTurnActions, a) : node.firstTurnActions;
                            String fp = fingerprint(sim.state(), me, t);
                            BeamNode child = new BeamNode(sim.snapshot(), fta, childGuidance, score);
                            BeamNode prev = nextByFp.get(fp);
                            if (prev == null || child.score > prev.score) nextByFp.put(fp, child);
                            anyChild = true;
                        }
                        if (!anyChild && Events.endTurnProblems(stepSnap.state()).isEmpty()) {
                            finishedTurn.add(node);
                        }
                    }
                    active = topK(new ArrayList<>(nextByFp.values()), beamWidth);
                    if (abortedTurn) break;
                }

                if (abortedTurn) break;
                List<BeamNode> combined = new ArrayList<>(finishedTurn);
                for (BeamNode rem : active) {
                    if (rem.snap.state().gameOver != null || Events.endTurnProblems(rem.snap.state()).isEmpty()) {
                        combined.add(rem);
                    }
                }
                if (combined.isEmpty()) combined.addAll(startOfTurn);
                beam = dedupeAndTopK(combined, beamWidth, t, me);
            }

            BeamNode best = beam.isEmpty() ? null : beam.get(0);
            long elapsed = System.currentTimeMillis() - t0;
            return best == null
                    ? new Plan(List.of(), rootScore, nodesExpanded, elapsed)
                    : new Plan(best.firstTurnActions, best.score, nodesExpanded, elapsed);
        } finally {
            if (thaw) Currency.freeze(null);
        }
    }

    private static void runFreeActions(Simulator sim) {
        FreeActions.glitchRepairs(sim);
        FreeActions.freeProspects(sim);
        FreeActions.isotopeFuel(sim);
        FreeActions.isotopeRefuel(sim);
        FreeActions.gloryPickup(sim);
        if (sim.state().pending != null) sim.resolvePending();
    }

    private static List<MacroAction> append(List<MacroAction> base, MacroAction next) {
        List<MacroAction> out = new ArrayList<>(base.size() + 1);
        out.addAll(base);
        out.add(next);
        return List.copyOf(out);
    }

    private static boolean containsSameAction(List<MacroAction> prior, MacroAction next) {
        String lbl = next.label();
        if (lbl == null) return false;
        for (MacroAction p : prior) {
            if (lbl.equals(p.label())) return true;
        }
        return false;
    }

    private static String fingerprint(GameState g, int me, int turnDepth) {
        Player p = g.players.get(me);
        String op = g.turn != null && g.turn.op != null ? g.turn.op : "-";
        return turnDepth + "|" + g.year + "|" + op + "|" + p.aquas + "|" + p.hand.size() + "|" + StateCopy.fingerprint(p.stacks);
    }

    private static List<BeamNode> dedupeAndTopK(List<BeamNode> nodes, int k, int turnDepth, int me) {
        Map<String, BeamNode> uniq = new LinkedHashMap<>();
        for (BeamNode n : nodes) {
            String key = fingerprint(n.snap.state(), me, turnDepth) + "#" + n.firstTurnActions.size();
            BeamNode prev = uniq.get(key);
            if (prev == null || n.score > prev.score) uniq.put(key, n);
        }
        return topK(new ArrayList<>(uniq.values()), k);
    }

    private static List<BeamNode> topK(List<BeamNode> list, int k) {
        list.sort(Comparator.comparingDouble((BeamNode n) -> n.score).reversed());
        return list.size() <= k ? list : new ArrayList<>(list.subList(0, k));
    }
}
