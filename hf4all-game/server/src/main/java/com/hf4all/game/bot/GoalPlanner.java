package com.hf4all.game.bot;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * The greedy goal planner (BOT-KONCEPCJA-2, section 2). On a {@link Simulator} copy of the game, Turn after Turn up to
 * {@code params.planner.horizon}: every active goal proposes macro-actions, each is tried on the simulation and scored,
 * the best is kept and the Turn goes on until "nothing" wins; then the simulation ends the Turn (rivals frozen) and the
 * next Turn is planned. The real game executes the first Turn of the plan.
 *
 * <p>The score of a macro-action {@code a} in the position {@code s} (the result {@code s'}):
 * <pre>
 *   score(a) = Σ_g∈counted imp_g × (dist_g(s) − dist_g(s'))    the distance the goals that count gained or lost
 *            + Σ_g imp_g × manual_g(s, s', a)                  hand scores of goals without a distance
 *            − riskWeight × (P(s) − P(s')) × stake              P = Π(1 − pFail) of the simulated rolls so far
 *            − turns(route change) × max imp_g                  a flight off its remembered route ({@link #EV_ROUTE_SWITCH})
 *   counted  = a gain: the goals the action serves ({@link MacroAction#servedIds}), the goals above them in this decision's DAG and
 *              the {@linkplain Goal#resource resources};
 *              a loss: the goals it serves and the resources, every goal once the action loses a card we own ({@link #losesCard})
 *              or takes a stack of ours away from our Factory ({@link #leavesFactory}, change 115)
 *   stake    = Σ imp_g × dist_g(s) over the counted goals whose distance dropped (what the risky path is worth, weighted like the gains);
 *              Σ imp_g × (dist_g(s) − dist_g(s')) for an action marked {@link #EV_GAIN_AT_STAKE}, whose failed roll costs the
 *              attempt only (a prospect: the Bust leaves the kit and the Crew where they are), so it scores P(success) × its gain;
 *              a Glitch Roll's share of the drop is always priced on that gain: a glitch sends one card to the Hand (change 134)
 *   imp_g    = the propagation over the goal DAG ({@link Importances}, BOT-KONCEPCJA-3 section 2):
 *              own importance_g(s) + the boosts of the goals above it (capped)
 *            + continuationBonus x imp_g for the goal the last real Turn served, on the first planned Turn only
 * </pre>
 * Moving away from a goal the action does not work for is what the Turn was not spent on, not a loss: taxing it made "nothing", the one
 * candidate no goal could tax, win with money and a kit in hand (7 P1 Y42-Y71). What the action really uses up is paid once: the
 * money by the resource {@code aquas}, a card by the goals that lose it.
 * The goals of a decision are the active goals of the list and the parameterized instances ({@link GoalRegistry}) the
 * propagation boosted. An executor ({@link Importances#executor}: a leaf of no own importance boosted by a capability goal) adds no
 * distance gain: the capability that boosts it prices the same step (one owner per cost). Of the instances that are alternatives to
 * one another ({@link Goal#alternatives}) only the largest gain counts: a leg toward three possible destinations is one leg.
 * An infinite distance counts as {@link Currency#UNREACHABLE}; an action that does nothing or throws scores −∞, and so does one
 * that hits a hard {@link Invariants} rule on the way and carries on (as {@link GoalBot}'s dry run of a stored plan rejects it:
 * a flight stopped short of a landing below the liftoff reserve, then the Crew written off, 7 P2 Y26-Y74).
 * The candidate "nothing" scores 0 once the Operation is taken; while it is free it costs the Turn it wastes,
 * {@code planner.idleTurns x turns(1) x the decision's largest importance}. An action wins over it with a score above that (negative
 * then) only when some goal gains from it ({@link #progress}) or it is the Fundraise ({@link #isFundraise}), so the Turn ends when no action helps any goal - with one exception, "a player never
 * waits while they can buy cards" ({@code planner.neverWait}): when "nothing" wins with the Operation free and at least
 * {@code aquas.reserveForResearch} Aquas (or a Fundraise wins with {@code aquas.high} Aquas or more), the best research candidate ({@link #EV_RESEARCH}) scored above
 * {@code planner.neverWaitFloor} is taken instead (contribution {@link #NEVER_WAIT}).
 */
public final class GoalPlanner {

    /** The evidence key that marks a research macro-action (the never-wait rule looks for it). */
    public static final String EV_RESEARCH = "research";

    /**
     * The evidence key of a flight that leaves its remembered route ({@code goals.leaf.FlightLeaf}): the Turns the change throws away
     * (at least {@code planner.routeSwitchTurns}), charged as {@code turns(n) x} the decision's largest importance.
     */
    public static final String EV_ROUTE_SWITCH = "routeSwitch";

    /** Evidence of what an action does, for {@link PlanPruning}: the card ids it boosts from the Hand. */
    public static final String EV_BOOSTS = "boosts";
    /** The card ids it sells, discards or decommissions to the Hand. */
    public static final String EV_DISCARDS = "discards";
    /**
     * Change 178: an action that takes a card's Black-Side away though the card stays ours (the Black-Side sale, I3b: the card returns to the
     * Hand on its White-Side), so {@link #losesCard} cannot see it: every goal's loss counts, as for a card sold.
     */
    public static final String EV_LOSES = "losesBlackSide";
    /** The stack a flight moves and the Space its leg ends at. */
    public static final String EV_FLIGHT_STACK = "flightStack", EV_FLIGHT_TO = "flightTo";

    /**
     * The evidence key of an action whose failed roll loses only what it would gain (a prospect's Size Roll, I6): its risk is
     * {@code ΔP × the gain}, not {@code ΔP × the whole distance} of the goals served - else a Size 3 Site at P(fail) 1/2 scores no
     * better than waiting forever on it (7 P1 Y33-Y50 on Hertha).
     */
    public static final String EV_GAIN_AT_STAKE = "gainAtStake";

    /** The contribution that marks a research the never-wait rule took although it scored no more than "nothing". */
    public static final String NEVER_WAIT = "no better move: research instead of waiting";

    /**
     * Change 223 (sim-vs-real-07, EXP-05): the contribution of an action that moves a stack of ours which would otherwise stand in open space
     * through this year's red Event Roll - "nothing" ends the Turn and the Simulator skips the Event Roll, so the Solar Flare that finds a
     * stack where it stands had no price while a leg ending exposed pays it ({@code RoutePrice.flareNow}, sim-vs-real-04); a leg to a flare
     * shelter read as its detour alone. Seed 98113 g30 replay (22a430e) P0 Y31: the crewless kit Rocket at Hohmann #229 (red year), "nothing"
     * 0 vs the leg to the shelter Didymos -0.021; the flare took Bubble Membrane and Metallic Hydrogen, the first Factory came Y45.
     */
    public static final String FLARE_STANDING = "flare where it stands";

    /** Actions one planned Turn may take before the Turn is ended anyway (a guard against an action that keeps scoring). */
    static final int MAX_ACTIONS_PER_TURN = 8;

    /** One scored candidate: the action, its score, the contribution of every goal (and "risk"). */
    public record Scored(MacroAction action, double score, Map<String, Double> contributions) {}

    /** One decision inside a planned Turn: every candidate, best first, the chosen one and the goals' importances. */
    public record Decision(List<Scored> candidates, Scored chosen, Importances importances) {}

    /** One planned Turn: the year, the actions chosen in order, the decisions behind them and the Hand they were planned with ({@link #sortedHand}, null: unknown). */
    public record TurnPlan(int year, List<Scored> actions, List<Decision> decisions, List<String> hand) {
        public TurnPlan(int year, List<Scored> actions, List<Decision> decisions) { this(year, actions, decisions, null); }

        public List<MacroAction> macroActions() {
            List<MacroAction> out = new ArrayList<>();
            for (Scored s : actions) out.add(s.action());
            return out;
        }
    }

    /** A plan: the Turns, the goals' distances at the start and at the end, the risks taken and the time it took. */
    /**
     * {@code visibleTops}: the deck tops the plan was made with; {@code usedDecks}: the decks its actions research (with the support
     * decks their bonus cards come from) - a new top on one of them makes the plan stale.
     */
    public record Plan(List<TurnPlan> turns, Map<String, Double> initialDistances, Map<String, Double> finalDistances,
                       List<SimHooks.RiskEntry> risks, long millis, String stopped, java.util.Set<String> visibleTops,
                       java.util.Set<String> usedDecks, String timing) {}

    private final BotParams params;
    private final Currency currency;
    private final GoalContext ctx;
    private final DecisionLog log;
    private BiFunction<GameState, Pendings.View, Cmd> decider;
    private java.util.function.BiPredicate<GameState, String> goalFilter;
    private java.util.function.BiFunction<GameState, Integer, Double> evalBonus;
    private double evalWeight;
    private boolean freePromotions;
    private final GoalRegistry registry;
    /** The goal DAG of the last {@link #begin} (null before: built from the goals at hand). */
    private BoostGraph graph;

    public GoalPlanner(BotParams params, RoutePlanner routes, ContractEvaluator evaluator, DecisionLog log) {
        this.params = params;
        this.currency = new Currency(params);
        this.log = log;
        this.ctx = new GoalContext(this, params, currency, routes, evaluator, log);
        this.registry = new GoalRegistry(params.dag.instanceTtlTurns);
    }

    /** The parameterized goal instances and their factories. */
    public GoalRegistry registry() { return registry; }

    /** A real Turn of the bot begins: instances not boosted for {@code dag.instanceTtlTurns} Turns are dropped. */
    public void startRealTurn(GameState real) { registry.startTurn(real.year + ":" + real.turnNo + ":" + real.current); }

    public GoalContext context() { return ctx; }

    /** The ids of the goals whose write-off macro-actions get {@code writeOff.stuckBonus}. */
    private final java.util.Set<String> stuck = new java.util.HashSet<>();
    /** The ids of the goals the bot found stuck ({@code planner.stuckTurns} Turns): they may propose their escapes. */
    private final java.util.Set<String> stuckGoals = new java.util.HashSet<>();

    public void setStuck(java.util.Set<String> bonus) { setStuck(bonus, bonus); }

    public void setStuck(java.util.Set<String> stuckIds, java.util.Set<String> bonus) {
        stuckGoals.clear();
        stuckGoals.addAll(stuckIds);
        stuck.clear();
        stuck.addAll(bonus);
    }

    /** Change 253 (HUB-05): the seat's stall ({@link ProgressWatch}), or null; read on the first planned Turn only. */
    private ProgressWatch.Stall stall;

    /** The contribution of the stall push in a candidate's score. */
    public static final String STALL = ProgressWatch.STALL_KEY;

    public void setStall(ProgressWatch.Stall stall) { this.stall = stall; }

    /** Is goal {@code id} stuck (its distance unchanged with proposals that all scored no more than "nothing")? */
    public boolean isStuck(String id) { return stuckGoals.contains(id); }

    /**
     * A fresh memo, the goal DAG checked ({@link BoostGraph}: throws on an upward edge or a cycle), the goals known to the
     * context and every goal bound to it.
     */
    /** FW-10: the shared memo dropped (a position read under another Site exclusion must not be reused). */
    public void clearMemo() { ctx.memo().clear(); }

    public void begin(List<Goal> goals) {
        graph = BoostGraph.of(goals, registry.factories());
        ctx.memo().clear();
        List<Goal> known = new ArrayList<>(goals);
        for (Goal h : helpers) if (goals.stream().noneMatch(x -> x.name().equals(h.name()))) known.add(h);
        ctx.setGoals(known);
        for (Goal g : known) g.begin(ctx);
    }

    /**
     * Standing capability goals the context knows without listing them as goals ({@link GoalContext#goals}: what they value, the
     * good rocket's reach and type for the site map): they take part in a decision only when a goal boosts them.
     */
    private List<Goal> helpers = List.of();

    public void setHelpers(List<Goal> helpers) { this.helpers = List.copyOf(helpers); }

    /** Who answers our own decisions inside the simulation (the bot's decision tables); null = the Simulator's default. */
    public void setDecider(BiFunction<GameState, Pendings.View, Cmd> decider) { this.decider = decider; }

    /** Optional per-state goal activation filter (null = all active goals run). */
    public void setGoalFilter(java.util.function.BiPredicate<GameState, String> goalFilter) { this.goalFilter = goalFilter; }

    /** Optional heuristic state evaluation shaper {@code evalWeight * (eval(s') - eval(s))} added to action scores. */
    public void setEvalBonus(java.util.function.BiFunction<GameState, Integer, Double> evalBonus, double evalWeight) {
        this.evalBonus = evalBonus;
        this.evalWeight = evalWeight;
    }

    /** Enables free Prospector promotions (2C1b) inside planning simulations. */
    public void setFreePromotions(boolean on) { this.freePromotions = on; }

    public Currency currency() { return currency; }

    /** The Aquas the goals asked for at the start of the last plan: the demand is known only once they have been asked, and asking takes prices. */
    private int openDemand;

    /** The purse the prices of seat {@code me} are read from in the position {@code g}. */
    public Currency.Purse purse(GameState g, int me) {
        Player p = g.players.get(me);
        return Currency.purse(params, p.aquas - openDemand, com.hf4all.game.engine.BernalStack.hasHome(p), Currency.yearsLeft(g));
    }

    /** Plan {@code params.planner.horizon} Turns for seat {@code me} from the real position (never changed). */
    public Plan plan(GameState real, int me, List<Goal> goals, Goal lastGoal) { return plan(real, me, goals, lastGoal, params.planner.horizon); }

    /**
     * FW-31: {@link #plan} over {@code horizon} Turns. The search is greedy - a Turn's choices read only the position it starts from - so a
     * caller that takes the first Turn alone (the committed project's filler) plans one Turn: the same first Turn at a tenth of the cost.
     * g114 fw25 (from Y30): 156 plans of 10 Turns, 210 of the game's 250 minutes, two of them each Turn a project was committed.
     */
    public Plan plan(GameState real, int me, List<Goal> goals, Goal lastGoal, int horizon) {
        boolean thaw = Currency.frozen() == null; // a bot's Turn holds its purse for the Turn; a plan on its own holds it for itself
        if (thaw) Currency.freeze(purse(real, me));
        try {
            return planFrozen(real, me, goals, lastGoal, horizon, null, true);
        } finally {
            if (thaw) Currency.freeze(null);
        }
    }

    /**
     * FW-07: a plan of {@code goals} alone (one project's goals) over at most {@code horizon} Turns, cut at the end of the first Turn
     * whose position satisfies {@code done} (its {@link Plan#stopped} then reads {@link #PROJECT_DONE}). Not written to the log.
     */
    public Plan planProject(GameState real, int me, List<Goal> goals, java.util.Set<String> projectGoals, int horizon, java.util.function.Predicate<GameState> done) {
        boolean thaw = Currency.frozen() == null;
        if (thaw) Currency.freeze(purse(real, me));
        // Only the project's goals weigh on their own (the leaves - the Hand's hygiene, the Aquas - only for what the project asks), and no
        // research to fill an empty Turn (planner.neverWait): a step that does not serve the project is no part of its plan.
        Importances.OWN_ONLY.set(projectGoals);
        projectMode = true;
        try {
            return planFrozen(real, me, goals, null, horizon, done, Boolean.getBoolean("fw.projectLog")); // -Dfw.projectLog=true: the project plans in the log
        } finally {
            Importances.OWN_ONLY.remove();
            projectMode = false;
            if (thaw) Currency.freeze(null);
        }
    }

    /** FW-07: a project plan is being built ({@link #planProject}). */
    private boolean projectMode;

    /** The {@link Plan#stopped} of a project plan that reached its end. */
    public static final String PROJECT_DONE = "project done";

    private Plan planFrozen(GameState real, int me, List<Goal> goals, Goal lastGoal) {
        return planFrozen(real, me, goals, lastGoal, params.planner.horizon, null, true);
    }

    private Plan planFrozen(GameState real, int me, List<Goal> goals, Goal lastGoal, int horizon, java.util.function.Predicate<GameState> done, boolean logIt) {
        long t0 = System.currentTimeMillis();
        Profile.reset();
        begin(goals);
        Simulator sim = new Simulator(real, me, params);
        if (decider != null) sim.setDecider(pv -> decider.apply(sim.state(), pv));
        Map<String, Double> initial = distances(sim.state(), me, goals);
        PlanPruning pruning = new PlanPruning(params.planner, me);
        pruning.gwCycleDiscard = params.projects.gw.freeDiscard || params.projects.gw.cycleRoom; // GT-21, GT-25
        pruning.gwCycleRoom = params.projects.gw.cycleRoom; // GT-25
        pruning.turnStart(sim.state(), 0, initial);
        List<TurnPlan> turns = new ArrayList<>();
        String stopped = null;
        java.util.Set<String> used = new java.util.TreeSet<>();
        for (int t = 0; t < horizon && stopped == null; t++) {
            GameState start = sim.state();
            if (start.gameOver != null) { stopped = "game over"; break; }
            List<Scored> chosen = new ArrayList<>();
            List<Decision> decisions = new ArrayList<>();
            int year = start.year;
            FreeActions.glitchRepairs(sim); // free and always taken, as in the real Turn
            FreeActions.freeProspects(sim);
            FreeActions.isotopeFuel(sim);
            FreeActions.isotopeRefuel(sim, params);
            FreeActions.gloryPickup(sim);
            if (freePromotions || evalBonus != null) FreeActions.freePromotions(sim);
            if (sim.state().pending != null) sim.resolvePending();
            List<String> hand = sortedHand(sim.state(), me);
            for (int k = 0; k < MAX_ACTIONS_PER_TURN; k++) {
                Decision d = decide(sim, me, goals, t == 0 ? lastGoal : null, pruning, t);
                decisions.add(d);
                if (t == 0 && k == 0) for (Goal goal : goals) if (goal instanceof com.hf4all.game.bot.goals.leaf.AquasLeaf money) openDemand = money.demand();
                if (d.chosen().action().isNothing()) break;
                int mark = sim.executed().size();
                Map<String, String> ownedBefore = PlanPruning.owned(sim.state(), me);
                if (!apply(sim, d.chosen().action())) { stopped = "the chosen action " + d.chosen().action().label() + " failed on its re-run"; break; }
                FreeActions.gloryPickup(sim);
                if (freePromotions || evalBonus != null) FreeActions.freePromotions(sim);
                pruning.applied(ownedBefore, PlanPruning.owned(sim.state(), me), t + 1);
                for (java.util.Set<String> ds : sim.executed().subList(mark, sim.executed().size())) used.addAll(ds);
                chosen.add(d.chosen());
            }
            turns.add(new TurnPlan(year, chosen, decisions, hand));
            if (stopped != null) break;
            try {
                sim.endTurn();
            } catch (IllegalStateException e) {
                stopped = "the simulation cannot end the Turn: " + e.getMessage();
            }
            if (sim.state().gameOver != null) stopped = "game over";
            if (stopped == null && done != null && done.test(sim.state())) stopped = PROJECT_DONE;
            if (stopped == null && t + 1 < horizon) pruning.turnStart(sim.state(), t + 1, distances(sim.state(), me, goals)); // FW-31: none for a Turn not planned
        }
        if (logIt && log != null && !turns.isEmpty() && !turns.get(0).decisions().isEmpty()) log.importances(real, me, turns.get(0).decisions().get(0).importances());
        Plan plan = new Plan(turns, initial, distances(finalView(sim.state()), me, goals), new ArrayList<>(sim.risks()), System.currentTimeMillis() - t0, stopped, Simulator.visibleTops(real), used, Profile.line());
        if (logIt && log != null) log.plan(real, me, plan, params.planner.logCandidates);
        return plan;
    }

    /** {@link #decide(Simulator, int, List, Goal, PlanPruning, int)} without pruning (outside a plan). */
    Decision decide(Simulator sim, int me, List<Goal> goals, Goal lastGoal) { return decide(sim, me, goals, lastGoal, PlanPruning.off(me), 0); }

    /**
     * Score every proposal of the active goals (and "nothing") in the simulation's position; the best first. {@code pruning}: the plan's
     * record for {@link PlanPruning} ({@code turn}: the plan's Turn, 0-based) - a proposal that undoes a step of the plan is not tried, a
     * trial that ends no better than an earlier Turn scores −∞.
     */
    Decision decide(Simulator sim, int me, List<Goal> goals, Goal lastGoal, PlanPruning pruning, int turn) {
        GameState before = sim.state();
        List<Goal> listed = new ArrayList<>();
        for (Goal g : goals) if ((goalFilter == null || goalFilter.test(before, g.id())) && g.active(before, me)) listed.add(g);
        Importances imps = propagate(before, me, listed, lastGoal);
        List<Goal> active = imps.goals();
        Map<String, Double> imp = imps.values();
        Map<String, Double> distBefore = distances(before, me, active);
        double pBefore = sim.pSuccess();
        Map<String, Double> standing = standingFlares(before, me, active, imps);
        List<MacroAction> proposals = new ArrayList<>();
        for (Goal g : active) {
            List<MacroAction> mine = proposalsOf(g, before, me);
            for (int i = 0; i < mine.size() && i < params.goals.maxProposals; i++) proposals.add(mine.get(i));
        }
        List<Scored> scored = new ArrayList<>();
        // Read before the trials: a trial changes the live copy.
        boolean opFree = before.turn.op == null;
        boolean mayResearch = !projectMode && params.planner.neverWait && opFree && before.players.get(me).aquas >= params.aquas.reserveForResearch;
        double idle = opFree ? params.planner.idleTurns * currency.turns(1) * maxImportance(imps) : 0; // what "nothing" wastes: the free Operation's Turn
        Simulator.Snapshot snap = sim.snapshot();
        GameState frozen = Sim.copy(before); // a trial changes the live copy: the goals' hand scores compare with this one
        double evalBefore = (evalBonus != null && evalWeight != 0.0) ? evalBonus.apply(frozen, me) : 0.0;
        Map<String, Double> nothingProjects = projectTermsOfNothing(frozen, me, active, imp);
        double nothingProject = 0;
        for (double v : nothingProjects.values()) nothingProject += v;
        scored.add(new Scored(MacroAction.NOTHING, -idle + nothingProject, nothingProjects));
        // Change 253 (HUB-05): a stalled seat's first planned Turn pushes progress until one of its actions made some.
        ProgressWatch.Marks stallFrom = null;
        if (stall != null && turn == 0) {
            ProgressWatch.Marks now = ProgressWatch.Marks.of(before, me);
            if (!now.progressedFrom(stall.start())) stallFrom = now;
        }
        for (MacroAction a : proposals) {
            String undo = pruning.undoes(a, before);
            if (undo != null) { // mechanism 2: not even tried
                Profile.add(Profile.SKIPPED, 1);
                scored.add(new Scored(a, Double.NEGATIVE_INFINITY, Map.of(undo, 0.0)));
                continue;
            }
            Profile.add(Profile.TRIALS, 1);
            int hits = sim.hardViolations().size();
            int rolls = sim.risks().size();
            String belt;
            if (!apply(sim, a)) {
                String why = sim.lastRefusal(); // the engine's reason in the log (2026-11-08: a kit flight to Titan refused for 6 years with no reason shown)
                scored.add(new Scored(a, Double.NEGATIVE_INFINITY, Map.of(why == null ? "refused" : "refused (" + (why.length() > 160 ? why.substring(0, 160) : why) + ")", 0.0)));
            } else if (sim.hardViolations().size() > hits) { // it carried on past a hard invariant (a landing below the liftoff reserve)
                String v = sim.hardViolations().get(sim.hardViolations().size() - 1); // which one, in the log (2026-11-08)
                scored.add(new Scored(a, Double.NEGATIVE_INFINITY, Map.of("invariant (" + (v.length() > 160 ? v.substring(0, 160) : v) + ")", 0.0)));
            } else if ((belt = beltTakesGw(a, frozen, me, sim.risks(), rolls)) != null) { // GT-15
                scored.add(new Scored(a, Double.NEGATIVE_INFINITY, Map.of("a Belt Roll may take what our Operational GW needs (" + belt + ")", 0.0)));
            } else {
                Scored s = score(a, frozen, sim.state(), me, active, imps, distBefore, pBefore, sim.pSuccess(), pBefore * restSuccess(sim.risks(), rolls), standing);
                double gwRisk = beltGwRisk(frozen, sim.state(), me, sim.risks(), rolls, active, imps); // GT-15b
                if (gwRisk > 0) {
                    Map<String, Double> c = new LinkedHashMap<>(s.contributions());
                    c.put("risk:gw", -gwRisk);
                    s = new Scored(s.action(), s.score() - gwRisk, c);
                }
                if (stallFrom != null) s = stallPush(s, stallFrom, ProgressWatch.Marks.of(sim.state(), me), stall, maxImportance(imps));
                if (evalBonus != null && evalWeight != 0.0 && Double.isFinite(s.score())) {
                    double dEval = evalWeight * (evalBonus.apply(sim.state(), me) - evalBefore);
                    if (Math.abs(dEval) > 1e-9) {
                        Map<String, Double> c = new LinkedHashMap<>(s.contributions());
                        c.put("hybridEval", dEval);
                        s = new Scored(s.action(), s.score() + dEval, c);
                    }
                }
                String why = pruning.pruned(sim.state(), lastDistAfter, turn); // mechanisms 1 and 3
                if (why != null) { Profile.add(Profile.PRUNED, 1); s = new Scored(a, Double.NEGATIVE_INFINITY, Map.of(why, 0.0)); }
                scored.add(s);
            }
            sim.restore(snap);
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        Scored best = scored.get(0);
        for (Scored s : scored) { // the best candidate that may end the search: a positive score, what beats wasting the Turn by helping some goal, or a Fundraise (never worse than an empty Turn)
            best = s;
            if (s.action().isNothing() || s.score() > 0 || progress(s) || isFundraise(s.action())) break;
        }
        // Above aquas.high a research (its cards sell later, or serve) beats a Fundraise: no hoarding.
        boolean rich = before.players.get(me).aquas >= params.aquas.high(com.hf4all.game.engine.BernalStack.hasHome(before.players.get(me))) && "fundraise".equals(best.action().label());
        if (mayResearch && (best.action().isNothing() || rich)) {
            for (Scored s : scored) {
                if (!isResearch(s.action()) || !(s.score() > params.planner.neverWaitFloor * maxImportance(imps))) continue;
                Map<String, Double> c = new LinkedHashMap<>(s.contributions());
                c.put(NEVER_WAIT, 0.0);
                Scored forced = new Scored(s.action(), s.score(), c);
                scored.set(scored.indexOf(s), forced);
                return new Decision(scored, forced, imps);
            }
        }
        return new Decision(scored, best, imps);
    }

    /**
     * Every proposal in the position {@code g} (of the active goals of {@code goals} and the instances their boosts create), as
     * {@link #decide} gathers them; for tests and the log.
     */
    public List<MacroAction> proposals(GameState g, int me, List<Goal> goals) {
        List<Goal> listed = new ArrayList<>();
        for (Goal goal : goals) if (goal.active(g, me)) listed.add(goal);
        List<MacroAction> out = new ArrayList<>();
        for (Goal goal : propagate(g, me, listed, null).goals()) {
            List<MacroAction> mine = proposalsOf(goal, g, me);
            for (int i = 0; i < mine.size() && i < params.goals.maxProposals; i++) out.add(mine.get(i));
        }
        return out;
    }

    /**
     * DP-03: the proposals in position {@code g} that work for goal {@code id} - those of the leaves it boosts and of the goals between
     * (the action's served goals and every goal above them in this position's DAG, {@link Importances#withSources}), in the DAG's order,
     * and the money leaf's Fundraise (a Turn's free Operation while the way waits for Aquas). Nothing is scored: a plan builder takes the
     * first that plays ({@code DirtsidePath.build}).
     */
    public List<MacroAction> proposalsFor(GameState g, int me, List<Goal> goals, String id) {
        boolean thaw = Currency.frozen() == null;
        if (thaw) Currency.freeze(purse(g, me));
        try {
            List<Goal> listed = new ArrayList<>();
            for (Goal goal : goals) if (goal.active(g, me)) listed.add(goal);
            Importances imps = propagate(g, me, listed, null);
            List<MacroAction> out = new ArrayList<>();
            for (Goal goal : imps.goals()) {
                List<MacroAction> mine = proposalsOf(goal, g, me);
                for (int i = 0; i < mine.size() && i < params.goals.maxProposals; i++)
                    if (isFundraise(mine.get(i)) || imps.withSources(mine.get(i).servedIds()).contains(id)) out.add(mine.get(i));
            }
            return out;
        } finally {
            if (thaw) Currency.freeze(null);
        }
    }

    /** A goal's proposals: only the leaves of the DAG propose (BOT-KONCEPCJA-3, section 1); any other that does is a bug. */
    private List<MacroAction> proposalsOf(Goal goal, GameState g, int me) {
        List<MacroAction> mine = goal.propose(g, me, ctx);
        if (!mine.isEmpty() && !goal.isLeaf()) throw new IllegalStateException("The goal " + goal.id() + " of layer " + goal.layer() + " proposes " + mine + ": only leaves propose");
        return mine;
    }

    /** A research macro-action (marked with {@link #EV_RESEARCH}). */
    static boolean isResearch(MacroAction a) { return a.evidence() != null && Boolean.TRUE.equals(a.evidence().get(EV_RESEARCH)); }

    /** The Fundraise of the {@link com.hf4all.game.bot.goals.leaf.AquasLeaf money leaf}: with the purse at its target it helps no goal, yet a Turn on it is not wasted. */
    /** FW-07c: a Fundraise (public: the committed plan leaves the Turns it only fills free for the other goals). */
    public static boolean fundraise(MacroAction a) { return isFundraise(a); }

    private static boolean isFundraise(MacroAction a) {
        return a.source() instanceof com.hf4all.game.bot.goals.leaf.AquasLeaf && com.hf4all.game.bot.goals.leaf.AquasLeaf.FUNDRAISE.equals(a.label());
    }

    /** The Hand of seat {@code me}, sorted: what a stored Turn of a plan is compared with. */
    static List<String> sortedHand(GameState g, int me) {
        List<String> out = new ArrayList<>(g.players.get(me).hand);
        java.util.Collections.sort(out);
        return out;
    }

    /** Some goal gains from the candidate. */
    private static boolean progress(Scored s) {
        for (Map.Entry<String, Double> e : s.contributions().entrySet()) {
            if (!"hybridEval".equals(e.getKey()) && e.getValue() > 0) return true;
        }
        return false;
    }

    /** The cards of ours (Crews aside: they respawn, B6a) in the Hand and the stacks, by id. */
    private static Map<String, Integer> ownedCards(GameState g, int me) {
        Map<String, Integer> out = new HashMap<>();
        Player p = g.players.get(me);
        for (String id : p.hand) out.merge(id, 1, Integer::sum);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.crew == null) out.merge(c.id, 1, Integer::sum);
        }
        return out;
    }

    /** The action leaves us without a card we owned (sold, discarded, written off): the one thing all the goals counting on it really lose. */
    private static boolean losesCard(GameState before, GameState after, int me) {
        Map<String, Integer> now = ownedCards(after, me);
        for (Map.Entry<String, Integer> e : ownedCards(before, me).entrySet()) if (now.getOrDefault(e.getKey(), 0) < e.getValue()) return true;
        return false;
    }

    /**
     * Change 115: the action takes a stack of ours away from a Site with our Factory - what every goal whose next step is an Operation there
     * (an ET production, a factory refuel) really loses. Seed 109 fix113 P1 Y71: the Rocket on the D Factory that makes its GW refuelled and flew
     * home for the network (+0.379), the GW's ET production (+0.111) left behind at no loss; the GW was never made in the 13 years left.
     */
    public static boolean leavesFactory(GameState before, GameState after, int me) {
        com.hf4all.game.model.Player b = before.players.get(me), a = after.players.get(me);
        for (String k : StateOps.STACKS) {
            com.hf4all.game.model.Stack s = b.stacks.get(k);
            if (s == null || s.node == null) continue;
            com.hf4all.game.model.Site site = before.sites.get(s.node);
            if (site == null || !site.factory || site.claim == null || site.claim != me) continue;
            com.hf4all.game.model.Stack t = a.stacks.get(k);
            if ((t == null || !s.node.equals(t.node)) && !staysAt(s, a)) return true;
        }
        return false;
    }

    /**
     * Change 238: stack {@code s}'s cards stand on its Space in another stack of ours after the action (some of them: the rest may go to the
     * Hand) - the Rocket swapped in place into an Outpost (G1e, {@code actions.swapRocket}) leaves no Factory. Seed 1451 g69 P1 Y60: the park of the dead GW Rocket on our Factory at
     * Titan read as leaving it, so every rocket goal's loss counted against the park and the kit waited for the Rocket slot.
     */
    private static boolean staysAt(com.hf4all.game.model.Stack s, com.hf4all.game.model.Player a) {
        java.util.Set<Integer> uids = new java.util.HashSet<>();
        for (CardInst c : s.cards) if (c.uid != null) uids.add(c.uid);
        if (uids.isEmpty()) return false;
        for (String k : StateOps.STACKS) {
            com.hf4all.game.model.Stack t = a.stacks.get(k);
            if (t == null || !s.node.equals(t.node)) continue;
            java.util.Set<Integer> there = new java.util.HashSet<>();
            for (CardInst c : t.cards) if (c.uid != null) there.add(c.uid);
            there.retainAll(uids);
            if (!there.isEmpty()) return true;
        }
        return false;
    }

    /**
     * Change 224 (sim-vs-real-08, HUB-08): the position the plan's final distances are read on. When the simulated Turns ran into the end of
     * the game the goals' distances still measure the position, but a goal that asks the engine on a copy of it (FactoryNetworkGoal's dead
     * Rocket view swaps the GW Rocket into an Outpost, {@code Actions.requireFree}) met "The game is over." and the RuleError ended the real
     * game. Seed 13156 g75 (bot-loop 6adcc01) P1 Y76 t151: the 10-Turn plan ran past Y84, the distances of the state after the last
     * seniority threshold threw, and the loop stopped at Y76 of 84 with no score. The ended game is read as if it went on.
     */
    static GameState finalView(GameState g) {
        if (g.gameOver == null) return g;
        GameState c = Sim.copy(g);
        c.gameOver = null;
        return c;
    }

    /** Run the action on the simulation and answer the decisions it opened; false when it did nothing or failed. */
    private static boolean apply(Simulator sim, MacroAction a) {
        try {
            if (!a.run(sim)) return false;
            sim.resolvePending();
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /**
     * GT-15 ({@code projects.gw.beltGuardPlan} with {@code beltGuard} and {@code planner.rocketBeltRisk}): the trial's first Belt Roll (its
     * rolls from index {@code from} on) that may take what our Operational GW / TW needs in {@code before}, or null - always null for an
     * action that serves the GW (gw-rocket, promotions) and while a gw* / tw project's plan is built.
     */
    private String beltTakesGw(MacroAction a, GameState before, int me, List<SimHooks.RiskEntry> risks, int from) {
        BotParams.Projects.Gw gw = params.projects.gw;
        if (!gw.beltGuardPlan || gw.beltGuard <= 0 || !params.planner.rocketBeltRisk || risks.size() <= from) return null;
        Set<String> serves = a.servedIds();
        if (serves.contains(com.hf4all.game.bot.goals.GwRocketGoal.ID) || serves.contains(com.hf4all.game.bot.goals.PromotionsGoal.ID)) return null;
        Set<String> only = projectMode ? Importances.OWN_ONLY.get() : null;
        if (only != null && only.contains(com.hf4all.game.bot.goals.GwRocketGoal.ID)) return null;
        return com.hf4all.game.bot.goals.GwRocketGoal.beltTakes(before, me, risks, from, gw.beltGuard);
    }

    /**
     * GT-15b ({@code projects.gw.beltStake} with {@code planner.rocketBeltRisk}): what the trial's Belt Rolls (its rolls from index
     * {@code from} on) put at stake of our Operational GW / TW - beltStake x P(one of them fails) x what the needed cards they may take are
     * worth to the GW where it stands before the action: the GW project's term (eta:gw) from the position without them back to the position,
     * or gw-rocket's importance x the rise of its distance (projects off). The planner's risk term prices only the gains of the goals
     * an action serves; a failed roll that ablates the working GW's support costs the GW's own goal. bg3-s94417-y54 (GT-15's skip):
     * P1's Rocket at Kalpana Bernal, every flight out crossing Radiation Belt #93 - no flight for four years. 0: off.
     */
    private double beltGwRisk(GameState before, GameState after, int me, List<SimHooks.RiskEntry> risks, int from, List<Goal> active, Importances imps) {
        double w = params.projects.gw.beltStake;
        if (w <= 0 || !params.planner.rocketBeltRisk || risks.size() <= from) return 0;
        Goal gw = null;
        for (Goal g : active) if (com.hf4all.game.bot.goals.GwRocketGoal.ID.equals(g.id())) gw = g;
        if (gw == null) return 0;
        Set<String> needed = com.hf4all.game.bot.goals.GwRocketGoal.neededNames(before, me);
        if (needed.isEmpty()) return 0;
        Set<String> hit = new java.util.HashSet<>();
        double ok = 1;
        for (int i = from; i < risks.size(); i++) {
            SimHooks.RiskEntry r = risks.get(i);
            if (r.label() == null || !r.label().startsWith("Belt Roll") || r.what() == null || r.pFail() <= 0) continue;
            boolean takes = false;
            for (String name : r.what().split(", ")) if (needed.contains(name)) { hit.add(name); takes = true; }
            if (takes) ok *= 1 - r.pFail();
        }
        if (hit.isEmpty()) return 0;
        // What losing those cards costs the GW, read where the trial ends and where it starts, the larger: at the start the Bernal beside it
        // may refit the GW at once (dbg8-s94417-y54 Y54 at Kalpana: 0.0), at the end it may stand in the belt itself, where the GW reads the
        // same with or without them (dbg6 Y55, the flight 91 -> 95: 0.0).
        double stake = Math.max(cardsWorth(after, me, hit, gw, active, imps), cardsWorth(before, me, hit, gw, active, imps));
        return w * (1 - ok) * stake;
    }

    /**
     * GT-15b: what the cards named {@code hit} are worth to our GW in {@code s} - with the projects on, the GW project's term (FW-02 eta:gw)
     * from {@code s} without them back to {@code s} (a GW done has no cost of delay: dbg7 read 0.0 the other way; gw-rocket's distance is 0.0
     * either way once it is Operational: dbg5), else gw-rocket's importance x the rise of its distance without them.
     */
    private double cardsWorth(GameState s, int me, Set<String> hit, Goal gw, List<Goal> active, Importances imps) {
        String key = com.hf4all.game.bot.goals.GwRocketGoal.gwStack(s, me);
        if (key == null) return 0;
        GameState lost = com.hf4all.game.bot.Sim.copy(s);
        Player p = lost.players.get(me);
        p.stacks.get(key).cards.removeIf(c -> c.crew == null && hit.contains(com.hf4all.game.engine.Cards.stats(c).name));
        StateOps.syncFuelDry(p, key);
        double rise = Currency.capped(gw.distance(lost, me)) - Currency.capped(gw.distance(s, me));
        double worth = Math.max(0, imps.values().getOrDefault(gw.id(), 0.0) * rise);
        if (params.projects.enabled) worth = Math.max(worth, projectTerms(lost, s, me, active, imps.values()).getOrDefault(PROJECT_GW, 0.0));
        return worth;
    }

    /** The goals' distances after the last scored trial ({@link #score}), for the pruning. */
    private Map<String, Double> lastDistAfter = Map.of();

    /**
     * Π(1 − pFail) of the trial's rolls (from index {@code from} on) but its Glitch Rolls: a glitch sends a card to the Hand, the
     * stack and the rest of what the action did stay (change 134).
     */
    static double restSuccess(List<SimHooks.RiskEntry> risks, int from) {
        double q = 1;
        for (int i = Math.max(0, from); i < risks.size(); i++) if (!isGlitch(risks.get(i))) q *= 1 - risks.get(i).pFail();
        return q;
    }

    /**
     * The risk penalty: riskWeight × (the drop of P(all rolls succeed) by the rolls but the glitches × {@code stake} + the drop by
     * the Glitch Rolls × {@code gainStake}). {@code pRest} is P(s') without the trial's Glitch Rolls (change 134).
     */
    static double risk(double weight, double pBefore, double pAfter, double pRest, double stake, double gainStake) {
        return weight * (Math.max(0, pBefore - pRest) * stake + Math.max(0, pRest - pAfter) * gainStake);
    }

    static boolean isGlitch(SimHooks.RiskEntry r) { return r.label() != null && r.label().startsWith("Glitch Roll"); }

    private Scored score(MacroAction a, GameState before, GameState after, int me, List<Goal> active, Importances imps,
                         Map<String, Double> distBefore, double pBefore, double pAfter, double pRest, Map<String, Double> standing) {
        Map<String, Double> imp = imps.values();
        Map<String, Double> contrib = new LinkedHashMap<>();
        double total = 0, stake = 0, gainStake = 0;
        boolean gainAtStake = a.evidence() != null && Boolean.TRUE.equals(a.evidence().get(EV_GAIN_AT_STAKE));
        Map<String, Double> distAfter = new HashMap<>();
        lastDistAfter = distAfter;
        Map<String, Goal> counted = new HashMap<>(); // per group of alternatives, the one with the largest gain
        Set<String> serves = a.servedIds();
        Set<String> above = imps.withSources(serves);
        boolean loses = losesCard(before, after, me) || leavesFactory(before, after, me) || a.evidence() != null && Boolean.TRUE.equals(a.evidence().get(EV_LOSES));
        long tDist = System.nanoTime();
        for (Goal g : active) {
            double af = Currency.capped(g.distanceAfter(before, after, me, above));
            distAfter.put(g.id(), af);
            if (imps.executor(g.id())) continue; // an executor's step is priced by the capability that boosts it (one owner per cost)
            double change = Currency.capped(distBefore.get(g.id())) - af;
            if (change < -1e-3 && serves.contains(g.id()) && MiscountDump.on()) MiscountDump.record(a, g, before, me, distBefore.get(g.id()), af);
            if (!(change > 0 ? above.contains(g.id()) || g.resource() : serves.contains(g.id()) || g.resource() || loses)) continue;
            double gain = imp.get(g.id()) * change;
            Goal top = counted.get(g.alternatives());
            if (top == null || gain > imp.get(top.id()) * (Currency.capped(distBefore.get(top.id())) - distAfter.get(top.id()))) counted.put(g.alternatives(), g);
        }
        Profile.add(Profile.DISTANCES, System.nanoTime() - tDist);
        for (Goal g : active) {
            double b = Currency.capped(distBefore.get(g.id()));
            double af = distAfter.get(g.id());
            double i = imp.get(g.id());
            boolean gains = counted.get(g.alternatives()) == g;
            double c = (gains ? i * (b - af) : 0) + i * g.manualScore(before, after, a, me);
            if (af < b && gains) { stake += i * (gainAtStake ? b - af : b); gainStake += i * (b - af); } // what the risky path is worth to the goals it serves, weighted as their gains are
            if (c != 0) contrib.put(g.id(), c);
            total += c;
        }
        // A Glitch Roll costs one card to the Hand, not the path: its share of the drop is priced on the gain (change 134; seed 131 P1
        // Y47-Y59: a refuel at a watered Site refused for 13 years, a 1/3 glitch priced on the whole factory-network distance).
        // pRest: P(s') without the glitches of this trial.
        double risk = risk(params.planner.riskWeight, pBefore, pAfter, pRest, stake, gainStake);
        if (risk != 0) contrib.put("risk", -risk);
        // FW-01 (framework A): the next Factory's cost of delay - the Turns its ETA gains or loses, whatever goal the action serves.
        // FW-02: the GW project's, once its gate is open.
        for (Map.Entry<String, Double> e : projectTerms(before, after, me, active, imp).entrySet()) { contrib.put(e.getKey(), e.getValue()); total += e.getValue(); }
        String dbg = System.getProperty("fw.debug");
        if (dbg != null && a.label().contains(dbg)) debugProjects(before, after, me, active, a.label());
        // A route change throws the trip so far away: a flight off the remembered route pays its Turns (the out-and-back trips, 2026-11-04).
        Object sw = a.evidence() == null ? null : a.evidence().get(EV_ROUTE_SWITCH);
        if (sw instanceof Number n && n.doubleValue() > 0) {
            double pen = currency.turns(n.doubleValue()) * maxImportance(imps);
            contrib.put("route-switch", -pen);
            total -= pen;
        }
        // A stuck goal's write-off: the bonus that frees the asset instead of freezing it.
        if (a.evidence() != null && a.evidence().containsKey(com.hf4all.game.bot.goals.WriteOff.EVIDENCE) && a.servedIds().stream().anyMatch(stuck::contains)) {
            double served = 0; // the bonus is a share of the stuck goal's importance (fragment 8b)
            for (String id : a.servedIds()) if (stuck.contains(id)) served = Math.max(served, imp.getOrDefault(id, 0.0));
            double bonus = params.writeOff.stuckBonus * served;
            contrib.put("stuck", bonus);
            total += bonus;
        }
        // Change 223: a stack this action moves no longer stands where the red Event Roll would find it; where it ends is in its route price.
        double sheltered = 0;
        for (Map.Entry<String, Double> e : standing.entrySet()) {
            Stack s = after.players.get(me).stacks.get(e.getKey());
            if (s != null && StateOps.hasMoved(after, e.getKey())) sheltered += e.getValue();
        }
        if (sheltered > 0) {
            contrib.put(FLARE_STANDING, sheltered);
            total += sheltered;
        }
        return new Scored(a, total - risk, contrib);
    }

    /** The contribution key of the next Factory's cost of delay (FW-01). */
    public static final String PROJECT_NEXT_FACTORY = "eta:next-factory";
    /** The contribution key of the GW project's cost of delay (FW-02). */
    public static final String PROJECT_GW = "eta:gw";

    /**
     * FW-01/FW-02 (framework A): per project, {@code costOfDelay x (potential before - potential after)} - the next Factory
     * ({@link com.hf4all.game.bot.goals.NextFactory}) while the factory network is active, the GW ({@link com.hf4all.game.bot.goals.GwProject})
     * while gw-rocket is active and its gate is open in {@code before}. Empty while {@code projects.enabled} is off.
     */
    Map<String, Double> projectTerms(GameState before, GameState after, int me, List<Goal> active, Map<String, Double> imp) {
        if (!params.projects.enabled) return Map.of();
        // FW-22 (bugs.txt FW-06): an ETA reading the engine refuses on a hypothetical copy (RocketKit.bestEngine's fountain copy: Wet Mass
        // past 32, F3a) prices nothing for this candidate - it never ends the game.
        try {
            return projectTermsOf(before, after, me, active, imp);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private Map<String, Double> projectTermsOf(GameState before, GameState after, int me, List<Goal> active, Map<String, Double> imp) {
        Map<String, Double> out = new LinkedHashMap<>();
        com.hf4all.game.bot.goals.FactoryNetworkGoal net = null;
        com.hf4all.game.bot.goals.GwRocketGoal gw = null;
        for (Goal g : active) {
            if (imp.getOrDefault(g.id(), 0.0) <= 0) continue;
            if (g instanceof com.hf4all.game.bot.goals.FactoryNetworkGoal n) net = n;
            else if (params.projects.gw.enabled && g instanceof com.hf4all.game.bot.goals.GwRocketGoal w) gw = w;
        }
        com.hf4all.game.bot.goals.GwProject.Eta eb = gw == null ? null : gw.eta(before, me);
        if (eb != null && !eb.open()) eb = null; // the gate: the GW priced only once it can be done
        // FW-04 (framework B, the Rocket as a held resource): with both projects needing the Rocket, the one holding it is priced as it stands
        // and the other from where and when the holder releases it - the GW when its whole way is seen (the user's rule of 2026-11-12), else
        // the next Factory. g82 P1 Y54-Y58 (FW-02 v3): each project's ETA read from the Rocket's place now, the kit's flight to Fortuna cost
        // the GW 0.2-0.6 and the flight to Hertha cost the kit 0.14-0.36: the Rocket stood at the Bank five years.
        boolean both = net != null && eb != null;
        // The hold is capped (projects.gw.maxHoldTurns): a GW further off does not stop the Factories (the user: 4-5 Factories a seat is fine;
        // g82 FW-04 the next Factory of P1 came in Y83 instead of Y56).
        boolean gwHolds = both && eb.full() && eb.turns() > 0 && eb.turns() <= params.projects.gw.maxHoldTurns; // a GW done holds nothing
        if (net != null) {
            double i = imp.get(net.id());
            final com.hf4all.game.bot.goals.FactoryNetworkGoal fn = net; final com.hf4all.game.bot.goals.GwRocketGoal fg = gw; final boolean holds = gwHolds;
            double pb = flareExpected(before, me, "net" + holds, s -> netPotential(fn, fg, s, me, holds)), pa = flareExpected(after, me, "net" + holds, s -> netPotential(fn, fg, s, me, holds));
            // FW-07b: a Factory built by this step gains the whole ETA it had left, whatever the next one's ETA - with ETA - turnsPerFactory x
            // Factories a build read as a loss once the next Factory was more than turnsPerFactory + 1 Turns off, and the committed plan (g84
            // P0 Y49, the kit on Unitas) fundraised 5 Turns before it industrialized (the base industrialized at once).
            if (com.hf4all.game.bot.goals.NextFactory.factories(after, me) > com.hf4all.game.bot.goals.NextFactory.factories(before, me))
                pa = pb - Math.max(1, net.eta(before, me).turns());
            double c = com.hf4all.game.bot.goals.NextFactory.costOfDelay(i, params, currency) * (pb - pa);
            if (Math.abs(c) >= 1e-9) out.put(PROJECT_NEXT_FACTORY, c);
        }
        if (eb != null) {
            double i = imp.get(gw.id());
            final com.hf4all.game.bot.goals.FactoryNetworkGoal fn = net; final com.hf4all.game.bot.goals.GwRocketGoal fg = gw; final boolean behind = both && !gwHolds;
            double pb = flareExpected(before, me, "gw" + behind, s -> gwPotential(fn, fg, s, me, behind)), pa = flareExpected(after, me, "gw" + behind, s -> gwPotential(fn, fg, s, me, behind));
            double cod = com.hf4all.game.bot.goals.GwProject.costOfDelay(eb, i, params, currency, before, me);
            // The user's rule of 2026-11-12: the whole way to an Operational GW/TW seen, it has priority - it holds the Rocket (above) and a
            // Turn of it is worth at least projects.gw.priorityFactor x a Turn of the next Factory.
            // (No exemption at industrialize: bot-loop 311/312 keep a working GW/TW's chain whole - the g82 Y61 probe reads the same without it.)
            if (eb.full() && net != null) cod = Math.max(cod, params.projects.gw.priorityFactor * com.hf4all.game.bot.goals.NextFactory.costOfDelay(imp.get(net.id()), params, currency));
            double c = cod * (pb - pa);
            if (Math.abs(c) >= 1e-9) out.put(PROJECT_GW, c);
        }
        return out;
    }

    private void debugProjects(GameState before, GameState after, int me, List<Goal> active, String label) {
        com.hf4all.game.bot.goals.FactoryNetworkGoal net = null; com.hf4all.game.bot.goals.GwRocketGoal gw = null;
        for (Goal g : active) { if (g instanceof com.hf4all.game.bot.goals.FactoryNetworkGoal n) net = n; if (g instanceof com.hf4all.game.bot.goals.GwRocketGoal w) gw = w; }
        if (net != null && gw == null) { // opening-tempo: the next Factory alone (no GW goal active yet)
            for (GameState s : List.of(before, after)) System.err.println("FWDBG " + label + (s == before ? " BEFORE " : " AFTER ") + "net " + net.eta(s, me).line() + " | " + net.status(s, me)
                    + " | hand " + s.players.get(me).hand + " aquas " + s.players.get(me).aquas);
            return;
        }
        if (net == null || gw == null) return;
        for (GameState s : List.of(before, after)) {
            com.hf4all.game.bot.goals.GwProject.Eta e = gw.eta(s, me);
            System.err.println("FWDBG " + label + (s == before ? " BEFORE " : " AFTER ") + e.line() + " card " + e.card() + " | net " + net.eta(s, me).line()
                    + " | gwPot behind " + gwPotential(net, gw, s, me, true) + " free " + gwPotential(net, gw, s, me, false));
            String at = com.hf4all.game.bot.goals.NextFactory.release(net, s, me);
            if (at != null) {
                com.hf4all.game.bot.goals.GwProject.Eta later = gw.eta(com.hf4all.game.bot.goals.GwProject.releasedAt(s, me, at), me);
                System.err.println("FWDBG    later@" + at + " " + later.line() + " card " + later.card());
            }
            if (e.open() && e.release() != null) {
                GameState rel = com.hf4all.game.bot.goals.GwProject.releasedAt(com.hf4all.game.bot.goals.GwProject.completed(s, me), me, e.release());
                System.err.println("FWDBG    rel@" + e.release() + " net " + net.eta(rel, me).line() + " pot " + com.hf4all.game.bot.goals.NextFactory.potential(net.eta(rel, me), rel, me, params));
            }
        }
    }

    /**
     * IP-09 (IP-B02, {@code idle.etaFlare}): a project's potential in {@code s} as its expected value over this year's Solar Flare - each
     * stack of ours in open space before a red Event Roll (flown this Turn or standing: both ends of an action are read alike, so an action
     * that moves nothing changes nothing and a leg gains or pays the change of exposure) loses, per CME severity (d6 + the zone's flare
     * modifier - the shield, as {@code Events.solarFlare}), the cards that roll fails; the potential of that copy weighted by the flare chance
     * ({@code RoutePrice.FLARE_CHANCE}) and 1/6 per severity; {@code tag} names {@code pot} in the memo. Read deterministically, the shelter detour paid its Turns in the ETA terms while
     * the exposed leg kept its ETA: j3-s63980-y66 P0 Y69 (replay of j2-s63980 on 50b7a7a1) "fly the factory kit to Mercury" -0.113 against
     * "..., this Turn to the flare shelter Radiation Belt #36" -0.173 (eta:next-factory -0.342); CME 6 took the whole kit ship at Lagrange #209,
     * no Factory by Y78. Off: {@code pot(s)}.
     */
    public double flareExpected(GameState s, int me, String tag, java.util.function.ToDoubleFunction<GameState> pot) {
        double p0 = pot.applyAsDouble(s);
        if (!params.idle.etaFlare || !Features.flareNextYear(s)) return p0;
        Player p = s.players.get(me);
        Map<List<String>, Double> seen = new HashMap<>();
        double sum = 0;
        for (int sev = 1; sev <= 6; sev++) {
            List<String> lost = flareLost(s, me, sev);
            if (lost.isEmpty()) { sum += p0; continue; }
            Double v = seen.get(lost);
            if (v == null) {
                Object mk = List.of("flareExpected", tag, com.hf4all.game.bot.goals.RocketKit.stateKey(s, me), p.hand.hashCode(), lost);
                v = (Double) ctx.memo().get(mk);
                if (v == null) {
                    GameState c = flaredCopy(s, me, lost);
                    v = c == null ? p0 : pot.applyAsDouble(c);
                    ctx.memo().put(mk, v);
                }
                seen.put(lost, v);
            }
            sum += v;
        }
        if (seen.isEmpty()) return p0;
        double fc = com.hf4all.game.bot.goals.RoutePrice.FLARE_CHANCE;
        return (1 - fc) * p0 + fc * sum / 6;
    }

    /**
     * IP-09: the cards ("stack:index", high to low per stack) a Solar Flare of CME severity {@code sev} would take from our stacks in open space
     * in {@code s} - the rule of {@code Events.solarFlare} (the zone's flare modifier, the shield, an Operational flare-immune card; the Freighter
     * stack left out); empty under Golden Apples.
     */
    public static List<String> flareLost(GameState s, int me, int sev) {
        Player p = s.players.get(me);
        List<String> lost = new ArrayList<>();
        if (com.hf4all.game.engine.Futures.has(s, p, "ignoreFlares")) return lost;
        int shield = com.hf4all.game.engine.Contracts.shieldedBy(s, p);
        var data = com.hf4all.game.data.GameData.get();
        for (String k : StateOps.STACKS) {
            if (k.equals(com.hf4all.game.engine.FreighterStack.KEY)) continue;
            Stack st = p.stacks.get(k);
            if (st == null || st.cards.isEmpty()) continue;
            String node = StateOps.stackNode(p, k);
            if (node == null || com.hf4all.game.bot.goals.FlareShelter.sheltered(p, node)) continue;
            var n = data.map.node(node);
            if (n == null) continue;
            int eff = sev + data.rules.zone(n.z).flare() - shield;
            var an = com.hf4all.game.engine.Cards.analyze(st.cards, n.z);
            for (int i = st.cards.size() - 1; i >= 0; i--) {
                var cs = com.hf4all.game.engine.Cards.stats(st.cards.get(i));
                if (cs.ab("flareImmune") && com.hf4all.game.engine.Cards.operational(an, i)) continue;
                if (cs.radOr0() < eff) lost.add(k + ":" + i);
            }
        }
        return lost;
    }

    /** IP-09: a copy of {@code s} with the cards {@code lost} ("stack:index") decommissioned by a Solar Flare; null when the engine refuses. */
    static GameState flaredCopy(GameState s, int me, List<String> lost) {
        try {
            GameState c = Sim.copy(s);
            for (String l : lost) {
                int at = l.lastIndexOf(':');
                String k = l.substring(0, at);
                int i = Integer.parseInt(l.substring(at + 1));
                Stack st = c.players.get(me).stacks.get(k);
                if (st == null || i >= st.cards.size()) continue;
                com.hf4all.game.engine.Actions.decommission(c, me, k, i, com.hf4all.game.engine.Actions.Decom.of(true, false, "solar flare"));
            }
            StateOps.cleanupStacks(c, c.players.get(me));
            return c;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The next Factory's potential; behind the GW holding the Rocket: the GW's Turns + the next Factory's ETA from where the GW releases it. */
    private double netPotential(com.hf4all.game.bot.goals.FactoryNetworkGoal net, com.hf4all.game.bot.goals.GwRocketGoal gw, GameState s, int me, boolean behindGw) {
        if (behindGw) {
            com.hf4all.game.bot.goals.GwProject.Eta e = gw.eta(s, me);
            if (e.open() && e.release() != null) {
                GameState rel = com.hf4all.game.bot.goals.GwProject.releasedAt(com.hf4all.game.bot.goals.GwProject.completed(s, me), me, e.release());
                return Math.min(e.turns(), params.projects.gw.capTurns) + com.hf4all.game.bot.goals.NextFactory.potential(net.eta(rel, me), rel, me, params);
            }
        }
        return com.hf4all.game.bot.goals.NextFactory.potential(net.eta(s, me), s, me, params);
    }

    /** The GW's potential; behind the next Factory holding the Rocket: the Factory's Turns + the GW's ETA from the Site it releases the Rocket on. */
    private double gwPotential(com.hf4all.game.bot.goals.FactoryNetworkGoal net, com.hf4all.game.bot.goals.GwRocketGoal gw, GameState s, int me, boolean behindNet) {
        com.hf4all.game.bot.goals.GwProject.Eta e = gw.eta(s, me);
        if (behindNet && e.open()) {
            String at = com.hf4all.game.bot.goals.NextFactory.release(net, s, me);
            if (at != null) {
                double f = net.eta(s, me).turns();
                com.hf4all.game.bot.goals.GwProject.Eta later = gw.eta(com.hf4all.game.bot.goals.GwProject.releasedAt(s, me, at), me);
                if (Double.isFinite(f) && later.open()) {
                    // FW-23: the GW card's research / the deck's cycle needs no Rocket - it runs while the Factory holds it: the Rocket's part of
                    // the way starts when both are done, max(f, card) + (later - its card). The Factory's Turns hide the card's only in part
                    // (projects.gw.cardShare): the Operations they leave free are not sure. g113 P0 (FW-20b round, Y59-Y78): Factory plans in a row,
                    // the deck's cycle priced ~0 against a freighter's research, no GW card all game.
                    double c = e.card(), rocket = Math.max(0, later.turns() - later.card());
                    double t = Math.max(f, c) + rocket + params.projects.gw.cardShare * Math.min(f, c);
                    return Math.min(t, params.projects.gw.capTurns);
                }
            }
        }
        return com.hf4all.game.bot.goals.GwProject.potential(e, params);
    }

    /** The next Factory's cost of delay in this decision (0 without an active factory network). */
    private double nextFactoryCod(List<Goal> active, Map<String, Double> imp) {
        for (Goal g : active)
            if (g instanceof com.hf4all.game.bot.goals.FactoryNetworkGoal) return com.hf4all.game.bot.goals.NextFactory.costOfDelay(imp.getOrDefault(g.id(), 0.0), params, currency);
        return 0;
    }

    /** FW-01: "nothing" leaves the Operation and the Rocket's move of this Turn unused: the projects' ETAs as after a Turn spent on nothing. */
    Map<String, Double> projectTermsOfNothing(GameState before, int me, List<Goal> active, Map<String, Double> imp) {
        if (!params.projects.enabled || before.current != me) return Map.of();
        GameState spent = Sim.copy(before);
        if (spent.turn.op == null) spent.turn.op = "nothing";
        spent.turn.moved = true;
        return projectTerms(before, spent, me, active, imp);
    }

    /**
     * Change 253 (HUB-05): the stall push on a scored candidate that would make progress ({@link ProgressWatch#progress}) -
     * {@code stall.shipShare() x maxImp} when it moves or changes a stack the stalled run watered, {@code stall.otherShare() x maxImp} otherwise.
     * Change 254: a step serving progress that the last plan put off ({@link ProgressWatch.Stall#planned}, g67: a refuel the trip home
     * needs) gets the same push - in full when it waters a stack the run watered; a research never does. Change 287: a put-off step that
     * waters no stack gets none (g81-s24236 P1 Y20: a sale and a Fundraise the plan put off, both crediting factory-network with money
     * for the kit, took the full push of a stall with no water and the sale won).
     */
    static Scored stallPush(Scored s, ProgressWatch.Marks from, ProgressWatch.Marks after, ProgressWatch.Stall stall, double maxImp) {
        if (!Double.isFinite(s.score()) || isResearch(s.action())) return s;
        Set<String> changed;
        if (ProgressWatch.progress(s, from, after)) changed = after.changedStacks(from);
        else if (stall.planned().contains(s.action().label()) && ProgressWatch.servesProgress(s)) { // change 254: a step the last plan put off, pulled forward
            changed = after.wateredFrom(from);
            if (changed.isEmpty()) return s; // change 287 (g81 P1 Y20): only when it waters a stack - a sale or a Fundraise for the kit is money, not progress
        }
        else return s;
        changed.retainAll(stall.watered());
        double push = (changed.isEmpty() ? stall.otherShare() : stall.shipShare()) * maxImp;
        if (push <= 0) return s;
        Map<String, Double> c = new LinkedHashMap<>(s.contributions());
        c.put(STALL, push);
        return new Scored(s.action(), s.score() + push, c);
    }

    /**
     * Change 223 ({@link #FLARE_STANDING}): per stack of ours that has not moved this Turn, the price of leaving it where it stands through
     * this year's Event Roll - {@code RoutePrice.standing} in Turns, weighted as a moved stack's flare is: by the importance of the goals that
     * fly it (the largest of the goals with that {@code stack} parameter, the continuation bonus aside). Empty unless a red Event Roll comes.
     */
    private Map<String, Double> standingFlares(GameState g, int me, List<Goal> active, Importances imps) {
        if (!params.planner.flareStanding || g.current != me || !com.hf4all.game.bot.goals.FlareShelter.flareComing(g, me)) return Map.of();
        Map<String, Double> out = new HashMap<>();
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null || s.node == null || StateOps.hasMoved(g, k)) continue;
            // FW-01 (hub, 2026-11-13): an Outpost or LEO cannot move, so no leg can shelter it and its standing flare decides nothing. Asking
            // its engine threw "No such Spacecraft: out1." out of Movement.resolveCraft and ended the game (seed 36509 g87 from state-y48,
            // bot-loop 961b370, Y62 t122 P0: a goal with stack=out1 after stuck-ship read the GW Rocket stuck).
            if (!com.hf4all.game.engine.Movement.isCraft(k)) continue;
            double imp = 0;
            for (Goal goal : active) {
                if (!k.equals(goal.params().get("stack"))) continue;
                Importances.Entry e = imps.entry(goal.id());
                if (e != null) imp = Math.max(imp, e.total() - e.continuation());
            }
            if (imp <= 0) continue;
            com.hf4all.game.bot.goals.RocketKit.Ship ship = com.hf4all.game.bot.goals.RocketKit.shipOf(g, me, k, ctx);
            if (ship == null) continue;
            double turns = com.hf4all.game.bot.goals.RoutePrice.of(g, me, ctx, ship, params).standing(s.node);
            if (turns > 0) out.put(k, imp * currency.turns(turns));
        }
        return out;
    }

    /** The largest importance of a decision (the never-wait floor is a share of it). */
    static double maxImportance(Importances imps) {
        double m = 0;
        for (double v : imps.values().values()) m = Math.max(m, v);
        return m;
    }

    /** The importances of {@code active} and the instances they boost, by id ({@link #propagate}). */
    Map<String, Double> importances(GameState g, int me, List<Goal> active, Goal lastGoal) { return propagate(g, me, active, lastGoal).values(); }

    /** One propagation over the goal DAG ({@link Importances}) with the continuation bonus for {@code lastGoal}. */
    Importances propagate(GameState g, int me, List<Goal> active, Goal lastGoal) {
        BoostGraph dag = graph != null ? graph : BoostGraph.of(active, registry.factories());
        return Importances.propagate(g, me, active, lastGoal, params.planner.continuationBonus, dag, registry, params.dag, ctx);
    }

    private Map<String, Double> distances(GameState g, int me, List<Goal> goals) {
        long t0 = System.nanoTime();
        Map<String, Double> out = new LinkedHashMap<>();
        for (Goal goal : goals) {
            if (goalFilter != null && !goalFilter.test(g, goal.id())) out.put(goal.id(), 0.0);
            else out.put(goal.id(), goal.distance(g, me));
        }
        Profile.add(Profile.DISTANCES, System.nanoTime() - t0);
        return out;
    }
}
