package com.hf4all.game.bot;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.LogEntry;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.List;

/**
 * The goal-driven player (BOT-KONCEPCJA-2): every Turn it executes the first Turn of a plan from the {@link GoalPlanner}.
 * With {@code params.planner.planMemory} a stored plan is kept while its next Turn still validates (each action checked
 * and dry-run in order on a simulation copy, a hard invariant hit in the dry run dropping it: "stored plan dropped"), no new
 * card showed on top of a deck and the Turn is neither empty nor planned with another Hand ({@link #stale}); any failure re-plans. Decisions outside the Turn go through the stage-1
 * {@link OutOfTurn} tables, advised by the goals. Like {@link Bot}, {@link #act} does one unit of work and keeps a memo of
 * the Turn in progress, so a decision opened mid-Turn (an auction) resumes the Turn where it stopped.
 */
public final class GoalBot implements BotPlayer, OutOfTurn.Advisor {

    /** The real game as a {@link GameOps}: invariants, the channel, the decision log and the engine's log lines. */
    private final class RealOps implements GameOps {
        private String lastRefusal;

        @Override public GameState state() { return channel.state(); }

        @Override public int me() { return pi; }

        @Override public String lastRefusal() { return lastRefusal; }

        @Override public boolean exec(Cmd c) {
            GameState g = channel.state();
            if (g.pending != null && Pendings.seat(g) != pi) {
                lastRefusal = "a decision of seat " + Pendings.seat(g) + " (" + g.pending.type + ") is open";
                return false;
            }
            boolean hard = false;
            for (Invariants.Violation v : invariants.check(g, pi, c, c.evidence())) {
                log.violation(g, pi, v, c);
                if (v.hard()) { hard = true; lastRefusal = "invariant " + v.rule() + ": " + v.message(); }
            }
            if (hard) return false;
            LogEntry last = g.log.isEmpty() ? null : g.log.get(g.log.size() - 1);
            GameChannel.Result r = channel.send(pi, c);
            log.command(g, pi, c, r.refusal());
            lastRefusal = r.refusal();
            if (r.ok()) engineLines(channel.state(), last);
            return r.ok();
        }

        /** The engine's log entries after {@code last} (by identity; the log keeps its last 800 entries). */
        private void engineLines(GameState g, LogEntry last) {
            int from = 0;
            if (last != null) for (int i = g.log.size() - 1; i >= 0; i--) if (g.log.get(i) == last) { from = i + 1; break; }
            for (int i = from; i < g.log.size(); i++) log.engine(g.log.get(i).text);
        }
    }

    /** The Turn in progress: the stage it reached and the planned actions left. */
    private static final class TurnMemo {
        final String key;
        int stage;
        List<MacroAction> actions;
        int next;
        /** The Turn was planned anew after an action of it became invalid or failed (change 221: once a Turn). */
        boolean replanned;
        Currency.Purse purse;
        TurnMemo(String key) { this.key = key; }
    }

    final int pi;
    final BotParams params;
    final DecisionLog log;
    final RoutePlanner routes;
    final ContractEvaluator evaluator;
    final Invariants invariants;
    final OutOfTurn outOfTurn;
    final GoalPlanner planner;
    final List<Goal> goals;
    private final RealOps ops = new RealOps();
    /** Change 253 (HUB-05): the seat's ledger of real Turns with and without progress, and the scored actions this Turn executed. */
    private final ProgressWatch watch;
    private final List<GoalPlanner.Scored> executed = new ArrayList<>();
    /** The scored plan entries of the Turn's planned actions (a replanned Turn, change 221, adds its own). */
    private final java.util.Map<MacroAction, GoalPlanner.Scored> scoredOf = new java.util.IdentityHashMap<>();
    private GameChannel channel;
    private TurnMemo memo = new TurnMemo("");
    private GoalPlanner.Plan plan;
    private int planTurn;
    /** The ids of the goals active when the stored plan was made: a goal that woke up or went away since (the factory network after the Home Bernal) plans anew. */
    private java.util.Set<String> planActive = java.util.Set.of();
    /** The Aquas in the Bank and the Aquas the goals asked for when the stored plan was made: the money arriving plans anew. */
    private int planAquas, planDemand;
    /** FW-06b: the Rocket's engines (thruster uids, GW aboard) the stored plan was made with. */
    private String planEngines = "";
    private Goal lastGoal;
    /** Per goal: its distance at the start of the last Turn, the Turns it stood still, the year it got stuck. */
    private final java.util.Map<String, Double> lastDistance = new java.util.HashMap<>();
    private final java.util.Map<String, Integer> still = new java.util.HashMap<>();
    private final java.util.Map<String, Integer> stuckSince = new java.util.HashMap<>();
    /** The goals that proposed something in the first decision of the last Turn. */
    private final java.util.Set<String> proposedLastTurn = new java.util.HashSet<>();
    /** The goals whose actions the last Turn executed. */
    private final java.util.Set<String> actedLastTurn = new java.util.HashSet<>();
    private final java.util.Set<String> noOtherTarget = new java.util.HashSet<>();
    /** FW-07: the committed project plan (null: none), the year each project was last tried, the project whose step failed mid-Turn. */
    private ProjectPlan project;
    private final java.util.Map<String, Integer> projectTried = new java.util.HashMap<>();
    private String projectBroken;

    /** FW-07: a project's plan - the planner's plan of the project's goals alone, to the project's end - and the Turn of it next. */
    static final class ProjectPlan {
        final String id;
        final GoalPlanner.Plan plan;
        final java.util.function.Predicate<GameState> done;
        int turn;
        /** FW-10: the plan ends at its first dice step (a prospect): its end is that step played, then it is planned anew on the real roll. */
        boolean toDice;
        ProjectPlan(String id, GoalPlanner.Plan plan, java.util.function.Predicate<GameState> done) { this.id = id; this.plan = plan; this.done = done; }
    }

    /** Why this Turn's stuck check makes the stored plan stale (a strategic goal's stage completed or lost, a goal got stuck), or null. */
    private String replanWhy;

    /**
     * Stuck detection: a goal whose distance did not change and none of whose actions ran for {@code planner.stuckTurns} Turns
     * re-targets once; still stuck after as many Turns again, its write-off actions get {@code writeOff.stuckBonus}. A goal that is
     * {@linkplain Goal#waiting waiting} (short of the Aquas for the step it chose) is not stuck: its count starts over.
     */
    private void stuckCheck(GameState g) {
        java.util.Set<String> bonus = new java.util.HashSet<>(), stuckIds = new java.util.HashSet<>();
        int n = Math.max(1, params.planner.stuckTurns);
        replanWhy = null;
        for (Goal goal : goals) {
            String id = goal.id();
            if (!goal.active(g, pi)) { still.remove(id); stuckSince.remove(id); lastDistance.remove(id); continue; }
            double d = goal.distance(g, pi);
            Double prev = lastDistance.put(id, d);
            if (replanWhy == null) replanWhy = stageChanged(goal, prev, d);
            if (goal.waiting(g, pi)) { still.put(id, 0); stuckSince.remove(id); noOtherTarget.remove(id); continue; } // waiting is not stuck
            // Stuck only with proposals that all scored no more than "nothing" (a goal with nothing to do is not stuck).
            boolean same = prev != null && Math.abs(prev - d) < 1e-9 && !actedLastTurn.contains(id) && proposedLastTurn.contains(id) && d > 0;
            int k = same ? still.getOrDefault(id, 0) + 1 : 0;
            still.put(id, k);
            if (k == 0) { stuckSince.remove(id); noOtherTarget.remove(id); continue; }
            if (k == n) {
                stuckSince.put(id, g.year - n);
                boolean changed = goal.retarget(g, pi, planner.context());
                if (!changed) noOtherTarget.add(id);
                log.note(g, pi, "stuck: " + id + " since Y" + (g.year - n) + (changed ? " - re-targeted" : " - no other target: its write-off gets the stuck bonus"));
                if (replanWhy == null) replanWhy = id + " is stuck since Y" + (g.year - n) + " (the stored plan has no way out)";
            }
            if (k >= n) stuckIds.add(id);
            if (k >= 2 * n || (k >= n && noOtherTarget.contains(id))) {
                bonus.add(id);
                if (k == 2 * n) {
                    log.note(g, pi, "stuck: " + id + " since Y" + stuckSince.get(id) + " - its write-off gets the stuck bonus");
                    if (replanWhy == null) replanWhy = id + " is stuck since Y" + stuckSince.get(id) + ": its write-off gets the stuck bonus now";
                }
            }
        }
        planner.setStuck(stuckIds, bonus);
        actedLastTurn.clear();
        proposedLastTurn.clear();
    }

    /**
     * Change 253 (HUB-05): the progress watchdog at the start of a real Turn - a stalled seat ({@link ProgressWatch}) plans anew every Turn
     * and its planner pushes progress on the first planned Turn ({@link GoalPlanner#setStall}).
     */
    private void progressCheck(GameState g) {
        watch.turnStart(g, pi);
        StringBuilder why = new StringBuilder();
        ProgressWatch.Stall st = watch.check(g, pi, planDemand > g.players.get(pi).aquas, ProgressWatch.plannedLater(plan, planTurn), why); // change 254: the steps the last plan put off
        planner.setStall(st);
        if (st == null) return;
        log.note(g, pi, "progress: " + why);
        if (replanWhy == null) replanWhy = "the seat is stalled (progress watch)";
    }

    /**
     * Why a stored plan made with {@code planAquas} in the Bank and {@code demand} asked for is stale now that {@code now} are held, or null:
     * the money the plan could not pay for has arrived (seed 19 P0 Y16-Y25, 2026-11-04: a plan of ten Fundraises made with 1 Aqua replayed to
     * its end while the Bernal's six tanks were affordable from year 22).
     */
    static String aquasArrived(int planAquas, int demand, int now) {
        if (demand <= planAquas || now < demand) return null;
        return "the " + demand + " Aquas asked for are in the Bank now (" + planAquas + " when planned)";
    }

    /**
     * Why a strategic goal's distance moving from {@code prev} (the last real Turn's; null on its first) to {@code d} makes the stored plan
     * stale, or null: a whole stage completed or lost (game D of 2026-11-04, P1: the plan of Y44 built the Factory as planned at Y46 and then
     * replayed seven Turns of sales and Fundraise with the Rocket idle at the Factory - the simulation's view of the position after the
     * milestone is the least reliable part of a plan, and a fresh one is a few seconds). Capability goals and leaves move by fractions.
     */
    static String stageChanged(Goal goal, Double prev, double d) {
        if (goal.layer() != Goal.STRATEGIC || prev == null || Math.abs(prev - d) < 1 - 1e-9) return null;
        return goal.id() + (d < prev ? " completed a stage" : " lost a stage") + String.format(java.util.Locale.ROOT, " (distance %.2f -> %.2f) since the last Turn", prev, d);
    }
    private int plans;

    /** A bot with the standard goals ({@link com.hf4all.game.bot.goals.Goals#standard}). */
    public GoalBot(int pi, BotParams params, RoutePlanner routes, DecisionLog log) {
        this(pi, params, routes, log, com.hf4all.game.bot.goals.Goals.standard(params));
    }

    public GoalBot(int pi, BotParams params, RoutePlanner routes, DecisionLog log, List<Goal> goals) {
        this.pi = pi;
        this.params = params;
        this.log = log;
        this.routes = routes;
        this.evaluator = new ContractEvaluator(params, routes);
        this.invariants = new Invariants(params);
        this.outOfTurn = new OutOfTurn(params);
        this.planner = new GoalPlanner(params, routes, evaluator, log);
        com.hf4all.game.bot.goals.Goals.registerFactories(planner, params);
        planner.setDecider((g, pv) -> outOfTurn.decide(g, pi, pv, this, new ArrayList<>())); // our decisions in the simulation as in the game
        this.goals = List.copyOf(goals);
        this.watch = new ProgressWatch(params.progress);
    }

    @Override public int seat() { return pi; }

    /** Plans made so far (a stored plan that keeps validating is not re-made). */
    public int plansMade() { return plans; }

    /** The stored plan (null when none is kept). */
    public GoalPlanner.Plan plan() { return plan; }

    /* ------------------------------------------------------------------ the entry point */

    @Override public boolean act(GameChannel channel) {
        this.channel = channel;
        GameState g = channel.state();
        if (g.gameOver != null) return false;
        if (g.pending != null) {
            if (Pendings.seat(g) != pi) return false;
            return decide();
        }
        if (g.current != pi) return false;
        if (g.move != null) { // a move of ours left open (never by design): close it
            if (g.move.path.size() == 1) return ops.exec(Cmd.of("movement.cancel").labeled("stray move"));
            if (Movement.canEnd(g).ok) return ops.exec(Cmd.of("movement.end").labeled("stray move"));
            log.note(g, pi, "a move is open and cannot end at " + g.move.node);
            return false;
        }
        return turn();
    }

    /* ------------------------------------------------------------------ decisions outside the Turn */

    private boolean decide() {
        GameState g = channel.state();
        Pendings.View pv = ViewModel.of(g).pending;
        if (pv == null || pv.cmd() == null) return false;
        List<DecisionLog.Candidate> why = new ArrayList<>();
        Cmd c = outOfTurn.decide(g, pi, pv, this, why);
        log.choice(g, pi, "decision " + pv.type(), why, c.label() == null ? c.cmd() : c.label());
        if (ops.exec(c)) return true;
        Pendings.Choice first = pv.choices().get(0);
        return ops.exec(new Cmd(first.cmd(), Json.GSON.toJsonTree(first.args()).getAsJsonArray(), "fallback: first valid choice", null));
    }

    /* ------------------------------------------------------------------ the Turn */

    private boolean turn() {
        GameState g = channel.state();
        String key = g.year + ":" + g.turnNo + ":" + g.current;
        if (!memo.key.equals(key)) {
            memo = new TurnMemo(key);
            executed.clear();
            scoredOf.clear();
            evaluator.reset();
            log.turn(g, pi, Features.of(g, pi).summary());
            planner.startRealTurn(g);
            planner.begin(goals);
            for (Goal goal : goals) {
                goal.realTurn(g, pi);
                if (!goal.active(g, pi)) continue;
                String st = goal.status(g, pi);
                if (st != null) log.note(g, pi, goal.id() + ": " + st);
            }
            stuckCheck(g); // at full prices: it compares distances across Turns, a moving purse would make every goal look alive
            progressCheck(g);
            memo.purse = planner.purse(g, pi);
        }
        Currency.freeze(memo.purse);
        try {
            return turnStages(g);
        } finally {
            Currency.freeze(null);
        }
    }

    private boolean turnStages(GameState g) {
        if (memo.stage == 0) { // contract steps first: they free the timepiece; Glitch repairs and the Prospectors' prospects (free, always)
            fulfilContract();
            FreeActions.glitchRepairs(ops);
            FreeActions.freeProspects(ops);
            FreeActions.isotopeFuel(ops);
            FreeActions.isotopeRefuel(ops);
            memo.stage = 1;
            if (channel.state().pending != null) return true;
        }
        if (memo.stage == 1) {
            if (memo.actions == null) {
                memo.actions = turnActions();
                log.turnChosen(pi, frozen(memo.actions));
            }
            while (memo.next < memo.actions.size()) {
                MacroAction a = memo.actions.get(memo.next++);
                // A decision of the rivals (an auction we lost) can change what the plan assumed: check before every action.
                String why = memo.next > 1 ? a.invalid(channel.state(), pi) : null;
                // An engine RuleError thrown while an action builds its commands (q3 seed 11485 Y76: a planned kit flight's fuelling read "Wet Mass
                // past 32 (F3a)" and ended the game) fails the action like a refusal: the plan is invalidated and the Turn planned anew.
                if (why == null) {
                    try {
                        if (!a.run(ops)) why = "failed (" + ops.lastRefusal() + ")";
                    } catch (com.hf4all.game.engine.RuleError e) {
                        why = "failed (" + e.getMessage() + ")";
                    }
                }
                if (why != null) {
                    log.note(channel.state(), pi, "plan invalidated: " + a.label() + ": " + why);
                    plan = null;
                    if (project != null) { projectBroken = project.id; project = null; } // FW-07: the committed plan is built anew from here
                    // Change 221 (sim-vs-real-05, B039): the rest of the Turn is planned anew from where the real Turn stands, once - the
                    // plan's dice were its best outcome. Seed 88803 g32 P0 Y43: the laser prospect from Lagrange #384 claimed three Sites,
                    // not Neckar, the shelter the plan flew to after it ("Neckar went Bust"); the Turn ended there, exposed before a red
                    // Event Roll, and the Solar Flare took the kit's refinery, reactor and radiator (the next Factory 25 years later).
                    if (memo.replanned || channel.state().pending != null) break;
                    memo.replanned = true;
                    memo.actions = turnActions();
                    memo.next = 0;
                    log.turnChosen(pi, frozen(memo.actions));
                    continue;
                }
                GoalPlanner.Scored done = scoredOf.get(a);
                if (done != null) executed.add(done);
                if (channel.state().pending != null) return true; // a decision opened: resume with the next action
            }
            memo.stage = 2;
        }
        if (memo.stage == 2) {
            fulfilContract(); // a flight this Turn may have reached the destination
            if (channel.state().pending != null) return true;
            GameState now = channel.state();
            if (!Events.endTurnProblems(now).isEmpty()) {
                log.note(now, pi, "cannot end the Turn: " + Events.endTurnProblems(now));
                return false;
            }
            watch.turnEnd(now, pi, executed);
            boolean ok = ops.exec(Cmd.of("events.endTurn"));
            memo.stage = 3;
            return ok;
        }
        return false;
    }

    /** This Turn's actions: the stored plan's next Turn while it validates, else a new plan's first Turn. */
    private List<MacroAction> turnActions() {
        // CT-08: an engine RuleError thrown out of a goal's reading on a copy (a2-off-s80920 Y58: RocketKit.bestEngine's Dry Mass sync, "Wet
        // Mass past 32") cost the whole game - the Turn is lost instead, the plans dropped and made anew next Turn.
        try {
            return turnActionsOrThrow();
        } catch (com.hf4all.game.engine.RuleError e) {
            log.note(channel.state(), pi, "planning failed (" + e.getMessage() + "): the Turn does nothing, the plans are made anew");
            plan = null;
            project = null;
            planner.clearMemo();
            return List.of();
        }
    }

    private List<MacroAction> turnActionsOrThrow() {
        GameState g = channel.state();
        if (params.projects.enabled && params.projects.commit.enabled) {
            List<MacroAction> pa = projectTurn(g);
            if (pa != null) return pa;
        }
        if (plan != null && planTurn < plan.turns().size() && params.planner.planMemory) {
            java.util.Set<String> changed = changedDecks(plan.visibleTops(), Simulator.visibleTops(g));
            changed.retainAll(plan.usedDecks());
            GoalPlanner.TurnPlan next = plan.turns().get(planTurn);
            String why = !changed.isEmpty() ? "new cards are visible on the decks " + changed + " (planned without them)" : changedGoals(planActive, activeIds(g));
            if (why == null) why = replanWhy;
            // FW-06b: a stored plan made for another ship (a ship-swap, a lost or added thruster) flies no further on its routes - g82 FW-06 P1
            // Y59-Y63: the route to the Bank planned on the old engine was flown on the GW ship and it stood empty at #423 to the end.
            if (why == null && params.projects.enabled && !planEngines.equals(engines(g))) why = "the Rocket's engines changed since the plan";
            if (why == null) why = aquasArrived(planAquas, planDemand, g.players.get(pi).aquas);
            if (why == null) why = stale(next, g, pi, params.aquas.fadeYears);
            if (why == null) why = invalid(next);
            if (why == null) {
                log.note(g, pi, "plan memory: Turn " + (planTurn + 1) + " of the stored plan is still valid");
                return take();
            }
            log.note(g, pi, (why.startsWith(INVARIANT) ? "stored plan dropped: " : "plan invalidated: ") + why);
        }
        plan = planner.plan(g, pi, goals, lastGoal);
        planActive = activeIds(g);
        planEngines = engines(g);
        planAquas = g.players.get(pi).aquas;
        planDemand = 0;
        // The leaves hold the asks of the plan's last simulated Turn: the real position's asks again, for the Aquas demanded now.
        planner.importances(g, pi, goals.stream().filter(x -> x.active(g, pi)).toList(), lastGoal);
        for (Goal goal : goals) if (goal instanceof com.hf4all.game.bot.goals.leaf.AquasLeaf a) planDemand = Math.max(planDemand, a.demand());
        if (planDemand > planAquas) log.note(g, pi, "plan memory: " + planDemand + " Aquas asked for, " + planAquas + " in the Bank - the plan ends when they arrive");
        replanWhy = null;
        plans++;
        planTurn = 0;
        return take();
    }

    /** The ids of the listed strategic and capability goals active in {@code g} (a leaf such as hand-hygiene comes and goes with the Hand: not a reason to plan anew). */
    private java.util.Set<String> activeIds(GameState g) {
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (Goal goal : goals) if (!goal.isLeaf() && goal.active(g, pi)) out.add(goal.id());
        return out;
    }

    /**
     * Why a stored plan made with the goals {@code planned} active is stale now that {@code now} are, or null: a goal woke up or went away
     * (game D of 2026-11-04, P1: a plan made before the Home Bernal was anchored - the factory network inactive - replayed nine Turns of
     * Fundraise after it, with the kit's research never planned).
     */
    static String changedGoals(java.util.Set<String> planned, java.util.Set<String> now) {
        if (planned.equals(now)) return null;
        java.util.Set<String> woke = new java.util.TreeSet<>(now), gone = new java.util.TreeSet<>(planned);
        woke.removeAll(planned);
        gone.removeAll(now);
        return "the active goals changed since the plan" + (woke.isEmpty() ? "" : ": " + woke + " woke up") + (gone.isEmpty() ? "" : "; " + gone + " went away");
    }

    /**
     * Why a stored Turn is not worth keeping though it could be executed, or null: an empty Turn is looked at again (seed 7 P0 Y28-Y36
     * replayed nine of them with the money for a research), and a Hand the plan did not expect (an auction won or lost) is planned anew.
     */
    static String stale(GoalPlanner.TurnPlan next, GameState g, int me) { return stale(next, g, me, 0); }

    /**
     * As {@link #stale(GoalPlanner.TurnPlan, GameState, int)}; change 176 (economy-01): in the last {@code fadeYears} years (the Aquas fading,
     * {@link Currency#fade}) a stored Turn that only fundraises ({@link #frozen}) is looked at again too. Replay g24 (seed 92919) from Y60: P1's
     * plan of Y73 held four Fundraises Y76-Y79 that stayed valid, the Colony trip a fresh plan takes (+0.008 against 0.000) waited until Y80 -
     * one Colony at the end instead of three.
     */
    static String stale(GoalPlanner.TurnPlan next, GameState g, int me, int fadeYears) {
        if (next.actions().isEmpty()) return "the stored Turn does nothing";
        if (fadeYears > 0 && Currency.yearsLeft(g) <= fadeYears && frozen(next.macroActions())) return "the stored Turn only fundraises (the Aquas fade)";
        return next.hand() != null && !next.hand().equals(GoalPlanner.sortedHand(g, me)) ? "the Hand is not the one planned with" : null;
    }

    /** A "frozen" Turn (BOT-TUNING section 1): nothing but a plain Fundraise, or nothing at all, was chosen. */
    static boolean frozen(List<MacroAction> actions) {
        for (MacroAction a : actions) if (!a.isNothing() && !com.hf4all.game.bot.goals.leaf.AquasLeaf.FUNDRAISE.equals(a.label())) return false;
        return true;
    }

    /** The decks whose visible top differs between two readings of {@link Simulator#visibleTops}. */
    static java.util.Set<String> changedDecks(java.util.Set<String> before, java.util.Set<String> now) {
        java.util.Set<String> out = new java.util.TreeSet<>();
        java.util.Set<String> diff = new java.util.HashSet<>(before);
        diff.addAll(now);
        java.util.Set<String> both = new java.util.HashSet<>(before);
        both.retainAll(now);
        diff.removeAll(both);
        for (String id : diff) {
            String deck = com.hf4all.game.data.GameData.get().cards.deckOf(id);
            out.add(deck == null ? "contract" : deck);
        }
        return out;
    }

    /** FW-06b: the Rocket's thrusters (uids) and whether a GW is aboard, as a key. */
    private String engines(GameState g) {
        com.hf4all.game.model.Stack r = g.players.get(pi).stacks.rocket;
        if (r == null) return "-";
        StringBuilder b = new StringBuilder();
        for (com.hf4all.game.model.CardInst c : r.cards)
            if (c.uid != null && ("thruster".equals(com.hf4all.game.data.GameData.get().cards.deckOf(c.id)) || com.hf4all.game.engine.Isotope.isGw(c))) b.append(c.uid).append(',');
        return b.toString();
    }

    /* ---------------------------------------------------------------- FW-07: committed project plans */

    /**
     * FW-07 (the user's order of 2026-11-13): this Turn's actions from the committed project plan, or null when none applies. A plan is
     * committed only when the planner, with the project's goals alone, reaches the project's end within {@code projects.commit.horizon}
     * Turns (a concrete sequence: the exact flights, the exact cards). It is followed Turn by Turn while its next Turn validates on the real
     * position ({@link #invalid}); a Turn that fails builds it anew. The part of a Turn it leaves free goes to the other goals only when the
     * plan's later Turns still validate after it and it still reaches its end ({@link #filler}).
     */
    private List<MacroAction> projectTurn(GameState g) {
        if (project != null) {
            // SQ-06 (review, minor): a committed ship-trip runs to its set's end - its start (the worth of the set left) changes as the cards are made
            String why = project.done.test(g) ? "done" : !"ship-trip".equals(project.id) && !com.hf4all.game.bot.goals.ProjectDefs.applies(project.id, g, pi, goals, params) ? "no longer applies"
                    : project.turn >= project.plan.turns().size() ? (project.toDice ? "its dice step played - planned anew on the roll" : "its Turns ran out short of its end") : null;
            if (why != null) {
                log.note(g, pi, "project " + project.id + ": " + why + (why.equals("done") ? " (Y" + g.year + ")" : ""));
                project = null;
            }
        }
        if (project != null) {
            String why = invalid(project.plan.turns().get(project.turn));
            // The user's list of 2026-11-13 (a Radiation Belt or a Flare that damaged the ship, a Budget Cut that took a Hand card, a rival's
            // Claim on our Site, the Rocket's engine changed by a swap...): whatever happened since the plan was made, its rest is played again
            // from the real position - it must still validate Turn by Turn and reach the project's end, else it is planned anew.
            if (why == null) why = restFrom(g, project.turn);
            if (why != null) {
                log.note(g, pi, "project " + project.id + ": Turn " + (project.turn + 1) + " no longer valid (" + why + ") - planned anew");
                projectBroken = project.id;
                project = null;
            }
        }
        if (project == null) {
            List<String> order = new ArrayList<>(params.projects.commit.order);
            if (projectBroken != null) { order.remove(projectBroken); order.add(0, projectBroken); }
            // FW-14b: the user's priority (the whole way to an Operational GW / TW seen) is for the way to Operational; a GW that only lacks its
            // isotopes waits behind the Factory project. g24 P0 Y55 (FW-14 round): Operational, isotopes short, the Factory at Friederike one
            // industrialization away - the GW plan took the Operation (an ISRU refuel), then flew the kit off; the Factory came at Y62.
            if (gwOnlyIsotopes(g) && order.contains("gw") && order.contains("factory") && order.indexOf("gw") < order.indexOf("factory")) {
                order.remove("gw");
                order.add(order.indexOf("factory") + 1, "gw");
            }
            project = buildProject(g, order, projectBroken);
            projectBroken = null;
        }
        if (project == null) return null;
        GoalPlanner.TurnPlan next = project.plan.turns().get(project.turn++);
        plan = null; // the free planner plans anew once the project is done
        List<MacroAction> out = new ArrayList<>(next.macroActions());
        GoalPlanner.Scored best = null;
        for (GoalPlanner.Scored sc : next.actions()) { scoredOf.put(sc.action(), sc); if (best == null || sc.score() > best.score()) best = sc; }
        lastGoal = best == null ? null : best.action().source();
        for (MacroAction a : out) actedLastTurn.addAll(a.servedIds());
        log.note(g, pi, "project " + project.id + ": Turn " + project.turn + " of " + project.plan.turns().size() + " - " + labels(out));
        if (params.projects.commit.filler) {
            List<MacroAction> before = fillerBefore(g, out);
            if (!before.isEmpty()) { before.addAll(out); out = before; }
            out.addAll(filler(g, out));
        }
        return out;
    }

    private static String labels(List<MacroAction> as) {
        if (as.isEmpty()) return "(nothing: the plan waits)";
        StringBuilder b = new StringBuilder();
        for (MacroAction a : as) b.append(b.length() == 0 ? "" : " -> ").append(a.label());
        return b.toString();
    }

    /** The first project of {@code order} with a concrete plan to its end; {@code now}: tried now whatever its last try. */
    private ProjectPlan buildProject(GameState g, List<String> order, String now) {
        for (String id : order) {
            Integer last = projectTried.get(id);
            if (!id.equals(now) && last != null && g.year - last < params.projects.commit.retryTurns) continue;
            if (!com.hf4all.game.bot.goals.ProjectDefs.applies(id, g, pi, goals, params)) continue;
            projectTried.put(id, g.year);
            java.util.function.Predicate<GameState> done = com.hf4all.game.bot.goals.ProjectDefs.done(id, g, pi, goals);
            // SQ-05: the ship's trip to its Factory upgrade is built from its set (ShipTripBuilder), the greedy search only where that finds none
            GoalPlanner.Plan p = null;
            if ("ship-trip".equals(id)) {
                shipDone = null;
                p = builtShipPlan(g, id);
                if (p != null) done = shipDone; // the chosen set's end (one card or more)
            }
            if (p == null) p = planner.planProject(g, pi, com.hf4all.game.bot.goals.ProjectDefs.goalsOf(id, goals), com.hf4all.game.bot.goals.ProjectDefs.strategic(id), horizonOf(id), done);
            // FW-12: a GW project the greedy search found no plan for is built from the GW model itself (GwPlanBuilder)
            if ((!GoalPlanner.PROJECT_DONE.equals(p.stopped()) || p.turns().isEmpty()) && id.startsWith("gw") && !"gw-card".equals(id)) {
                GoalPlanner.Plan built = builtGwPlan(g, id, done);
                if (built != null) { log.note(g, pi, "project " + id + ": the greedy search found none, the plan built from the GW model"); p = built; }
            }
            if (!GoalPlanner.PROJECT_DONE.equals(p.stopped()) || p.turns().isEmpty()) {
                StringBuilder dist = new StringBuilder();
                for (String sid : com.hf4all.game.bot.goals.ProjectDefs.strategic(id))
                    dist.append(String.format(java.util.Locale.ROOT, " %s %.2f -> %.2f", sid, p.initialDistances().getOrDefault(sid, -1.0), p.finalDistances().getOrDefault(sid, -1.0)));
                StringBuilder steps = new StringBuilder();
                for (GoalPlanner.TurnPlan tp : p.turns()) steps.append(" | ").append(labels(tp.macroActions()));
                log.note(g, pi, "project " + id + ": no concrete plan to its end within " + horizonOf(id) + " Turns (" + p.stopped() + ", " + p.millis() + " ms;" + dist + ")" + steps);
                continue;
            }
            p = pruned(g, p, done, id);
            // FW-21: no project that leaves our Operational GW / TW not Operational at its end. g84 P0 (FW-18 round, Y71): the GW
            // Operational (gw-rocket left []), the factory plan's industrialization at Hektor decommissioned its supports to the Hand; never
            // Operational again (12 years left).
            if (!id.startsWith("gw") && !"tw".equals(id) && breaksGw(g, p)) {
                log.note(g, pi, "project " + id + ": its plan leaves our Operational GW not Operational - not committed");
                continue;
            }
            if ("factory".equals(id) && params.projects.commit.typeSlack >= 0) {
                GoalPlanner.Plan typed = byTypePlan(g, id, p, done);
                if (typed != p) p = pruned(g, typed, done, id);
            }
            if ("factory".equals(id) && params.projects.commit.riskSites > 1) {
                GoalPlanner.Plan chosen = byExpectedEta(g, id, p, done);
                if (chosen != p) p = pruned(g, chosen, done, id);
            }
            int dice = diceTurn(p);
            boolean cut = params.projects.commit.toDice && dice >= 0 && dice < p.turns().size() - 1;
            if (cut) {
                p = new GoalPlanner.Plan(new ArrayList<>(p.turns().subList(0, dice + 1)), p.initialDistances(), p.finalDistances(), p.risks(), p.millis(), p.stopped(), p.visibleTops(), p.usedDecks(), p.timing());
                log.note(g, pi, "project " + id + ": committed up to its first dice step (Turn " + (dice + 1) + "): planned anew on the roll");
            }
            ProjectPlan pp = new ProjectPlan(id, p, done);
            pp.toDice = cut || (params.projects.commit.toDice && dice >= 0);
            log.note(g, pi, "project " + id + " committed: " + p.turns().size() + " Turns to its end (" + p.millis() + " ms)");
            for (String line : describe(g, p)) log.note(g, pi, "   " + line);
            projectTried.remove(id);
            return pp;
        }
        return null;
    }

    /**
     * FW-07c (the user's rule of 2026-11-13): the committed plan is pruned before it is kept - every action whose removal still lets the plan
     * play to its end is no part of it (the planner fills a Turn with a Fundraise when nothing serves the project, "never worse than an empty
     * Turn"; g84 P0 Y49: 5 such Fundraises in a row held every Turn's Operation of the Factory plan), and every Turn whose removal (its actions
     * moved a Turn earlier with all later Turns) still plays is cut, so the plan ends sooner. What is left are the plan's necessary actions;
     * the Turns' freed Operations and moves go to the other goals ({@link #filler}). Latest first, so an earlier removal is tried on the leaner plan.
     */
    private GoalPlanner.Plan pruned(GameState g, GoalPlanner.Plan p, java.util.function.Predicate<GameState> done, String id) {
        List<List<GoalPlanner.Scored>> turns = new ArrayList<>();
        for (GoalPlanner.TurnPlan tp : p.turns()) turns.add(new ArrayList<>(tp.actions()));
        int removed = 0, cut = 0;
        for (int t = turns.size() - 1; t >= 0; t--)
            for (int a = turns.get(t).size() - 1; a >= 0; a--) {
                GoalPlanner.Scored sc = turns.get(t).remove(a);
                if (plays(g, turns, done) >= 0) removed++;
                else turns.get(t).add(a, sc);
            }
        for (int t = turns.size() - 2; t >= 0; t--) { // the last Turn ends the plan: never cut
            if (!turns.get(t).isEmpty()) continue; // only a Turn left empty by the pruning is cut (its later Turns a Turn earlier)
            List<GoalPlanner.Scored> was = turns.remove(t);
            if (plays(g, turns, done) >= 0) { cut++; continue; }
            turns.add(t, was);
        }
        int end = plays(g, turns, done); // the plan may end sooner now: the Turns after its end go
        while (end >= 0 && turns.size() > end + 1) { turns.remove(turns.size() - 1); cut++; }
        if (removed == 0 && cut == 0) return p;
        List<GoalPlanner.TurnPlan> out = new ArrayList<>();
        for (int t = 0; t < turns.size(); t++) {
            GoalPlanner.TurnPlan src = p.turns().get(Math.min(t, p.turns().size() - 1));
            out.add(new GoalPlanner.TurnPlan(src.year(), turns.get(t), src.decisions(), src.hand()));
        }
        log.note(g, pi, "project " + id + ": pruned - " + removed + " action(s) no part of the plan (free for the other goals), " + cut + " empty Turn(s) cut: "
                + out.size() + " Turns to its end");
        return new GoalPlanner.Plan(out, p.initialDistances(), p.finalDistances(), p.risks(), p.millis(), p.stopped(), p.visibleTops(), p.usedDecks(), p.timing());
    }

    /** The index of the Turn in which {@code turns}, played from {@code g} (each validating in the simulation), reach {@code done}; -1 when they do not. */
    private int plays(GameState g, List<List<GoalPlanner.Scored>> turns, java.util.function.Predicate<GameState> done) {
        Simulator s = new Simulator(g, pi, params);
        s.setDecider(pv -> outOfTurn.decide(s.state(), pi, pv, this, new ArrayList<>()));
        try {
            for (int i = 0; i < turns.size(); i++) {
                if (i > 0) turnStart(s);
                List<MacroAction> as = new ArrayList<>();
                for (GoalPlanner.Scored sc : turns.get(i)) as.add(sc.action());
                if (dryRun(s, pi, as) != null) return -1;
                if (done.test(s.state())) return i; // reached here: the later Turns are not needed
                if (i < turns.size() - 1) s.endTurn();
            }
        } catch (RuntimeException e) {
            return -1;
        }
        return -1;
    }

    /** SQ-05: the ship-trip project's plan built by ShipTripBuilder on a simulator, or null when it does not reach {@code done} within the horizon. */
    private GoalPlanner.Plan builtShipPlan(GameState g, String id) {
        com.hf4all.game.bot.goals.RocketPickupGoal pk = null;
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.RocketPickupGoal r) pk = r;
        if (pk == null || planner.context() == null) return null;
        List<com.hf4all.game.bot.goals.ShipTripBuilder.Target> all = com.hf4all.game.bot.goals.ShipTripBuilder.targets(g, pi, pk);
        // the most gain first; the first set whose plan ends within the horizon (a set of one card is a plan of the same kind)
        for (int i = 0; i < Math.min(all.size(), params.projects.commit.shipTripTries); i++) {
            com.hf4all.game.bot.goals.ShipTripBuilder.Target target = all.get(i);
            java.util.function.Predicate<GameState> d = com.hf4all.game.bot.goals.ShipTripBuilder.done(g, pi, target); // SQ-06: the set's own cards
            GoalPlanner.Plan p = builtShipPlan(g, id, pk, target, d);
            if (p != null) { shipDone = d; return p; }
        }
        return null;
    }

    /** SQ-05: the done of the set {@link #builtShipPlan(GameState, String)} chose. */
    private java.util.function.Predicate<GameState> shipDone;

    private GoalPlanner.Plan builtShipPlan(GameState g, String id, com.hf4all.game.bot.goals.RocketPickupGoal pk, com.hf4all.game.bot.goals.ShipTripBuilder.Target target, java.util.function.Predicate<GameState> done) {
        long t0 = System.currentTimeMillis();
        Simulator s = new Simulator(g, pi, params);
        s.setDecider(pv -> outOfTurn.decide(s.state(), pi, pv, this, new ArrayList<>()));
        com.hf4all.game.bot.goals.GwPlanBuilder.Sim adapter = new com.hf4all.game.bot.goals.GwPlanBuilder.Sim() {
            public GameOps ops() { return s; }
            public String run(MacroAction a) { return dryRun(s, pi, List.of(a)); }
            public boolean nextTurn() {
                try { s.endTurn(); turnStart(s); return s.state().current == pi && s.state().gameOver == null; }
                catch (RuntimeException e) { return false; }
            }
        };
        List<List<MacroAction>> turns;
        try {
            turns = com.hf4all.game.bot.goals.ShipTripBuilder.build(pk, target, pi, planner.context(), params, adapter, done, horizonOf(id));
        } catch (RuntimeException e) {
            log.note(g, pi, "project " + id + ": the builder threw " + e);
            return null;
        }
        if (turns == null) { log.note(g, pi, "project " + id + ": no built plan to " + target.text() + " within " + horizonOf(id) + " Turns"); return null; }
        log.note(g, pi, "project " + id + ": the set " + target.text());
        List<GoalPlanner.TurnPlan> tps = new ArrayList<>();
        int year = g.year;
        for (List<MacroAction> t : turns) {
            List<GoalPlanner.Scored> sc = new ArrayList<>();
            for (MacroAction a : t) sc.add(new GoalPlanner.Scored(a, 0, java.util.Map.of()));
            tps.add(new GoalPlanner.TurnPlan(year++, sc, List.of(), null));
        }
        return new GoalPlanner.Plan(tps, java.util.Map.of(), java.util.Map.of(), List.of(), System.currentTimeMillis() - t0, GoalPlanner.PROJECT_DONE,
                Simulator.visibleTops(g), new java.util.TreeSet<>(), "built from the upgrade set");
    }

    /** FW-12: the GW project's plan built by GwPlanBuilder on a simulator, or null when it does not reach {@code done} within the horizon. */
    private GoalPlanner.Plan builtGwPlan(GameState g, String id, java.util.function.Predicate<GameState> done) {
        com.hf4all.game.bot.goals.GwRocketGoal gw = null;
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.GwRocketGoal w) gw = w;
        if (gw == null || planner.context() == null) return null;
        long t0 = System.currentTimeMillis();
        Simulator s = new Simulator(g, pi, params);
        s.setDecider(pv -> outOfTurn.decide(s.state(), pi, pv, this, new ArrayList<>()));
        com.hf4all.game.bot.goals.GwPlanBuilder.Sim adapter = new com.hf4all.game.bot.goals.GwPlanBuilder.Sim() {
            public GameOps ops() { return s; }
            public String run(MacroAction a) { return dryRun(s, pi, List.of(a)); }
            public boolean nextTurn() {
                try { s.endTurn(); turnStart(s); return s.state().current == pi && s.state().gameOver == null; }
                catch (RuntimeException e) { return false; }
            }
        };
        List<List<MacroAction>> turns;
        try {
            turns = com.hf4all.game.bot.goals.GwPlanBuilder.build(gw, pi, planner.context(), params, adapter, done, horizonOf(id));
        } catch (RuntimeException e) {
            return null;
        }
        if (turns == null) return null;
        List<GoalPlanner.TurnPlan> tps = new ArrayList<>();
        int year = g.year;
        for (List<MacroAction> t : turns) {
            List<GoalPlanner.Scored> sc = new ArrayList<>();
            for (MacroAction a : t) sc.add(new GoalPlanner.Scored(a, 0, java.util.Map.of()));
            tps.add(new GoalPlanner.TurnPlan(year++, sc, List.of(), null));
        }
        return new GoalPlanner.Plan(tps, java.util.Map.of(), java.util.Map.of(), List.of(), System.currentTimeMillis() - t0, GoalPlanner.PROJECT_DONE,
                Simulator.visibleTops(g), new java.util.TreeSet<>(), "built from the GW model");
    }

    /** FW-10: the index of the plan's first Turn with a dice step (a prospect), or -1. */
    private static int diceTurn(GoalPlanner.Plan p) {
        for (int t = 0; t < p.turns().size(); t++)
            for (MacroAction a : p.turns().get(t).macroActions()) if (a.label().startsWith("prospect")) return t;
        return -1;
    }

    /**
     * FW-10 (the user's approval of 2026-11-13): the Factory plan chosen by its expected ETA among the network's best Sites - the planner plays
     * the best dice, so a plan to a far Site whose prospect may go Bust read as good as a sure one (g84 P0 Y66: a 9-Turn plan to Helene, Bust in
     * Y74; the base had its Factory in Y73). {@code E = p T + (1 - p)(T_prospect + T_fallback)}: {@code p} the claim chance of the Site
     * (FactoryNetworkGoal.claimChanceOf), {@code T} the plan's Turns, {@code T_prospect} the Turns to its prospect, {@code T_fallback} the next
     * Factory's ETA with that Site gone. Up to {@code projects.commit.riskSites} Sites; the first Site is banned when another wins.
     */
    private GoalPlanner.Plan byExpectedEta(GameState g, String id, GoalPlanner.Plan first, java.util.function.Predicate<GameState> done) {
        com.hf4all.game.bot.goals.FactoryNetworkGoal net = null;
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.FactoryNetworkGoal n) net = n;
        if (net == null) return first;
        // FW-10c: the Site is the one the plan prospects (played on the simulator), not the network's present choice - a plan committed at
        // stage 2 (the kit at the Bank, no Site chosen yet) had none, and its prospect went unweighed.
        String s1 = prospectNode(g, first);
        if (s1 == null || com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, pi, s1) >= 1 - 1e-9) return first; // a sure Claim: nothing to weigh
        List<GoalPlanner.Plan> plans = new ArrayList<>(List.of(first));
        List<String> sites = new ArrayList<>(List.of(s1));
        java.util.Set<String> ex = new java.util.HashSet<>();
        try {
            ex.add(s1);
            for (int k = 1; k < params.projects.commit.riskSites; k++) {
                com.hf4all.game.bot.goals.FactoryNetworkGoal.EXCLUDED.set(java.util.Set.copyOf(ex));
                planner.clearMemo();
                GoalPlanner.Plan pk = planner.planProject(g, pi, com.hf4all.game.bot.goals.ProjectDefs.goalsOf(id, goals), com.hf4all.game.bot.goals.ProjectDefs.strategic(id), horizonOf(id), done);
                if (!GoalPlanner.PROJECT_DONE.equals(pk.stopped()) || pk.turns().isEmpty()) break;
                String sk = prospectNode(g, pk);
                if (sk == null || ex.contains(sk)) { if (sk == null) { plans.add(pk); sites.add(null); } break; } // a plan with no prospect (a sure Site) ends the list
                ex.add(sk);
                // FW-10d: only a Site of the same spectral type is the same Factory sooner or later - another type is another plan (the type plan's
                // choice, a TW's Colony). g24 P0 Y52 (FW-13 round): Hygiea (C, p 0.83) taken over Friederike (D, p 0.33); the D Colony that
                // promoted the TW at Y56 in the FW-10b run never came, no TW to Y84.
                if (!sameType(s1, sk)) { log.note(g, pi, "project " + id + ": " + com.hf4all.game.data.GameData.get().map.name(sk) + " is of another type - not weighed"); continue; }
                plans.add(pk);
                sites.add(sk);
            }
            double bestE = Double.POSITIVE_INFINITY;
            int best = 0;
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < plans.size(); i++) {
                GoalPlanner.Plan p = plans.get(i);
                String sc = sites.get(i);
                double pc = sc == null ? 1 : com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, pi, sc);
                int t = p.turns().size(), dice = diceTurn(p);
                int tp = dice < 0 ? t : dice + 1;
                double fb = 0;
                com.hf4all.game.bot.goals.FactoryNetworkGoal.SiteChoice fs = null;
                if (pc < 1 - 1e-9) {
                    com.hf4all.game.bot.goals.FactoryNetworkGoal.EXCLUDED.set(java.util.Set.of(sc));
                    planner.clearMemo();
                    fb = net.eta(g, pi).turns();
                    if (!Double.isFinite(fb)) fb = params.projects.turnsPerFactory;
                    if (params.projects.commit.typeTurns > 0) fs = net.assess(g, pi).site();
                }
                double pen = 0, fpen = 0;
                // SQ-03: a Site of a type the type plan rates lower costs projects.commit.typeTurns a point short of the best type (the D
                // scenario: Lutetia (M, the plan's type) lost to the sure Claim on Mars: Arsia Mons caves (C) and the M Factory never came).
                // SQ-04: only a Claim gives this Site's type; on a Bust the fallback Site's type counts (the D scenario Y33: Comet
                // Elst-Pizarro, D, p 0.17, beat Hygiea, C, p 0.83, by its fallback - Hygiea itself, whose type was never priced there - and Busted).
                if (params.projects.commit.typeTurns > 0 && sc != null) {
                    String pt = net.planType(g, pi);
                    pen = typePenalty(net, g, pt, com.hf4all.game.data.GameData.get().map.node(sc).spec);
                    if (fs != null) fpen = typePenalty(net, g, pt, com.hf4all.game.data.GameData.get().map.node(fs.node()).spec);
                }
                double e = pc * (t + pen) + (1 - pc) * (tp + fb + fpen);
                b.append(String.format(java.util.Locale.ROOT, " | %s p %.2f T %d to prospect %d fallback %.1f (%s) type +%.1f/+%.1f: E %.1f", sc == null ? "(no prospect)" : com.hf4all.game.data.GameData.get().map.name(sc), pc, t, tp, fb,
                        fs == null ? "-" : com.hf4all.game.data.GameData.get().map.name(fs.node()), pen, fpen, e));
                if (e < bestE) { bestE = e; best = i; }
            }
            log.note(g, pi, "project " + id + ": by expected ETA, " + (sites.get(best) == null ? "the plan with no prospect" : com.hf4all.game.data.GameData.get().map.name(sites.get(best))) + b);
            for (int i = 0; i < best; i++) if (sites.get(i) != null) net.ban(g, sites.get(i)); // the network's asks follow the committed Site
            return plans.get(best);
        } finally {
            com.hf4all.game.bot.goals.FactoryNetworkGoal.EXCLUDED.remove();
            planner.clearMemo();
        }
    }

    /** FW-14b: our GW is made and Operational, only its isotopes left. */
    private boolean gwOnlyIsotopes(GameState g) {
        for (Goal x : goals)
            if (x instanceof com.hf4all.game.bot.goals.GwRocketGoal gw)
                return com.hf4all.game.bot.goals.GwRocketGoal.gwStack(g, pi) != null && gw.stagesLeft(g, pi).stream().allMatch("isotopes"::equals);
        return false;
    }

    /** FW-10d: are Sites {@code a} and {@code b} of the same spectral type? */
    private static boolean sameType(String a, String b) {
        var m = com.hf4all.game.data.GameData.get().map;
        var na = m.node(a);
        var nb = m.node(b);
        return na != null && nb != null && java.util.Objects.equals(na.spec, nb.spec);
    }

    /**
     * FW-18 (ship-quality's finding via the hub, 2026-11-14): the committed Factory plan follows the type plan. The planner's plan goes to the
     * Site its greedy rollout reaches first; the type plan prices the types (the ship's Black-Side upgrades, the GW) and its type was never
     * built (seed 11485 P0: C C C M V, the D Factory that makes Colliding Beam never came; r7 Y42 the type plan said D, the plan went to the
     * M Hertha). When the plan builds another type, a plan with only the type plan's Sites is made and taken when its expected Turns are at
     * most {@code projects.commit.typeSlack} more (the Bust chance weighed as in {@link #byExpectedEta}).
     */
    private GoalPlanner.Plan byTypePlan(GameState g, String id, GoalPlanner.Plan first, java.util.function.Predicate<GameState> done) {
        String want = com.hf4all.game.bot.goals.TypePlan.target(g, pi, planner.context());
        if (want == null) return first;
        String n1 = factoryNode(g, first);
        var map = com.hf4all.game.data.GameData.get().map;
        if (n1 == null || map.node(n1) == null || want.equals(map.node(n1).spec)) return first;
        java.util.Set<String> other = new java.util.HashSet<>();
        for (var nd : map.nodes().values()) if (nd.isSite() && !want.equals(nd.spec)) other.add(nd.id);
        GoalPlanner.Plan pk;
        try {
            com.hf4all.game.bot.goals.FactoryNetworkGoal.EXCLUDED.set(other);
            planner.clearMemo();
            pk = planner.planProject(g, pi, com.hf4all.game.bot.goals.ProjectDefs.goalsOf(id, goals), com.hf4all.game.bot.goals.ProjectDefs.strategic(id), horizonOf(id), done);
        } finally {
            com.hf4all.game.bot.goals.FactoryNetworkGoal.EXCLUDED.remove();
            planner.clearMemo();
        }
        String nk = !GoalPlanner.PROJECT_DONE.equals(pk.stopped()) || pk.turns().isEmpty() ? null : factoryNode(g, pk);
        if (nk == null || map.node(nk) == null || !want.equals(map.node(nk).spec)) {
            log.note(g, pi, "project " + id + ": the type plan's " + want + " - no plan to a " + want + " Site within the horizon; " + map.name(n1) + " (" + map.node(n1).spec + ") kept");
            return first;
        }
        double e1 = expectedTurns(g, first, n1), ek = expectedTurns(g, pk, nk);
        boolean take = ek <= e1 + params.projects.commit.typeSlack;
        // FW-18b: never a type that strands the Rocket the first plan keeps. g110 P0 (FW-18 round, Y57): Titan: Ontario Lacus (D, E 5.0) over
        // Lutetia (M, 8.5); the solar Re Solar Moth landed there with no fuel and no lift-off at Saturn, written off Y64 - no ship for the
        // GW its Factory would make (the D card came Y69).
        String strands = null;
        if (take && strandedAtEnd(g, pk) && !strandedAtEnd(g, first)) { take = false; strands = "the Rocket stranded at its end, the first kept"; }
        if (take && breaksGw(g, pk)) { take = false; strands = "our Operational GW not Operational at its end, the first kept"; }
        log.note(g, pi, String.format(java.util.Locale.ROOT, "project %s: the type plan's %s - %s (%s) E %.1f vs %s (%s) E %.1f: %s", id, want, map.name(nk), want, ek,
                map.name(n1), map.node(n1).spec, e1, strands != null ? strands : take ? "the type plan's Site taken" : "too far, the first kept"));
        return take ? pk : first;
    }

    /** FW-18b: plan {@code p} played to its end on the simulator leaves our Rocket stuck (StuckShipGoal); false when it does not play. */
    private boolean strandedAtEnd(GameState g, GoalPlanner.Plan p) {
        GameState end = endState(g, p);
        return end != null && com.hf4all.game.bot.goals.StuckShipGoal.stuck(end, pi, planner.context(), "rocket", params);
    }

    /** FW-21: our GW is Operational now and plan {@code p} played to its end leaves it not Operational (or not in space). */
    private boolean breaksGw(GameState g, GoalPlanner.Plan p) {
        if (com.hf4all.game.bot.goals.GwRocketGoal.gwStack(g, pi) == null || !com.hf4all.game.bot.goals.GwRocketGoal.operational(g, pi)) return false;
        GameState end = endState(g, p);
        return end != null && (com.hf4all.game.bot.goals.GwRocketGoal.gwStack(end, pi) == null || !com.hf4all.game.bot.goals.GwRocketGoal.operational(end, pi));
    }

    /** Plan {@code p} played to its end on the simulator (each Turn validating); null when it does not play. */
    private GameState endState(GameState g, GoalPlanner.Plan p) {
        Simulator sim = new Simulator(g, pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        try {
            for (int k = 0; k < p.turns().size(); k++) {
                if (k > 0) turnStart(sim);
                if (dryRun(sim, pi, p.turns().get(k).macroActions()) != null) return null;
                if (k < p.turns().size() - 1) sim.endTurn();
            }
            return sim.state();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** FW-18: the plan's expected Turns to its Factory at {@code node} with its Bust chance (a failed prospect: a Factory's usual Turns more). */
    private double expectedTurns(GameState g, GoalPlanner.Plan p, String node) {
        double pc = com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, pi, node);
        int t = p.turns().size(), dice = diceTurn(p);
        int tp = dice < 0 ? t : dice + 1;
        return pc * t + (1 - pc) * (tp + params.projects.turnsPerFactory);
    }

    /** FW-18: where plan {@code p} makes its Factory - its first prospect's Space, else its industrialization's; null when neither. */
    private String factoryNode(GameState g, GoalPlanner.Plan p) {
        String at = prospectNode(g, p);
        return at != null ? at : actionNode(g, p, "industrialize");
    }

    /** SQ-03: the Turns a Factory of type {@code st} costs against the type plan's {@code pt} (projects.commit.typeTurns a point short). */
    private double typePenalty(com.hf4all.game.bot.goals.FactoryNetworkGoal net, GameState g, String pt, String st) {
        return params.projects.commit.typeTurns * Math.max(0, net.typeScore(g, pi, pt) - net.typeScore(g, pi, st));
    }

    /** FW-10c: where plan {@code p}'s first prospect is made (the Rocket's Space then, on the simulator), or null when it has none. */
    private String prospectNode(GameState g, GoalPlanner.Plan p) { return actionNode(g, p, "prospect"); }

    /** The Rocket's Space at plan {@code p}'s first action labelled {@code prefix}..., on the simulator; null when it has none. */
    private String actionNode(GameState g, GoalPlanner.Plan p, String prefix) {
        Simulator sim = new Simulator(g, pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        try {
            for (int k = 0; k < p.turns().size(); k++) {
                if (k > 0) turnStart(sim);
                for (MacroAction a : p.turns().get(k).macroActions()) {
                    if (a.label().startsWith(prefix)) return rocketNode(sim.state());
                    if (!a.run(sim)) return null;
                    sim.resolvePending();
                }
                sim.endTurn();
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    /** FW-09: the Turns project {@code id} may take (the second Bernal's whole way is longer). */
    private int horizonOf(String id) {
        return "dirtside".equals(id) ? params.projects.commit.horizonDirtside : "ship-up".equals(id) ? params.projects.commit.horizonShipUp
                : "ship-trip".equals(id) ? params.projects.commit.horizonShipTrip : params.projects.commit.horizon;
    }

    /** The plan's Turns with each action's flight and card moves, dry-run from {@code g} (the record of where each card goes). */
    private List<String> describe(GameState g, GoalPlanner.Plan p) {
        List<String> out = new ArrayList<>();
        Simulator sim = new Simulator(g, pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        for (int k = 0; k < p.turns().size(); k++) {
            GoalPlanner.TurnPlan tp = p.turns().get(k);
            if (k > 0) turnStart(sim);
            out.add("T" + (k + 1) + " Y" + sim.state().year + ": " + labels(tp.macroActions()));
            for (MacroAction a : tp.macroActions()) {
                java.util.Map<Integer, String> before = places(sim.state());
                String node = rocketNode(sim.state());
                try {
                    if (!a.run(sim)) { out.add("     (refused in the record: " + sim.lastRefusal() + ")"); break; }
                    sim.resolvePending();
                } catch (RuntimeException e) { out.add("     (refused in the record: " + e.getMessage() + ")"); break; }
                java.util.Map<Integer, String> after = places(sim.state());
                String now = rocketNode(sim.state());
                if (node != null && !node.equals(now)) out.add("     Rocket " + node + " -> " + now);
                for (java.util.Map.Entry<Integer, String> e : after.entrySet()) {
                    String was = before.get(e.getKey());
                    if (was != null && was.split("\\t")[1].split("@")[0].equals(e.getValue().split("\\t")[1].split("@")[0])) continue; // flown with its stack
                    if (!e.getValue().equals(was)) out.add("     " + e.getValue().split("\t")[0] + ": " + (was == null ? "(new)" : was.split("\t")[1]) + " -> " + e.getValue().split("\t")[1]);
                }
                for (java.util.Map.Entry<Integer, String> e : before.entrySet())
                    if (!after.containsKey(e.getKey())) out.add("     " + e.getValue().split("\t")[0] + ": " + e.getValue().split("\t")[1] + " -> (gone)");
            }
            if (k < p.turns().size() - 1) try { sim.endTurn(); } catch (RuntimeException e) { out.add("     (the record cannot end the Turn)"); break; }
        }
        return out;
    }

    /** Our cards on the map by uid: "name\tstack@node". */
    private java.util.Map<Integer, String> places(GameState g) {
        java.util.Map<Integer, String> out = new java.util.HashMap<>();
        com.hf4all.game.model.Player p = g.players.get(pi);
        for (String k : com.hf4all.game.engine.StateOps.STACKS) {
            com.hf4all.game.model.Stack st = p.stacks.get(k);
            if (st != null) for (com.hf4all.game.model.CardInst c : st.cards)
                if (c.uid != null) out.put(c.uid, (c.crew != null ? "the Crew" : com.hf4all.game.engine.Cards.stats(c).name + " (" + c.side + ")") + "\t" + k + "@" + st.node);
        }
        return out;
    }

    private String rocketNode(GameState g) {
        com.hf4all.game.model.Stack r = g.players.get(pi).stacks.rocket;
        return r == null ? null : r.node;
    }

    /** The free actions a Turn starts with, as the planner and the real Turn take them. */
    private static void turnStart(Simulator sim) {
        FreeActions.glitchRepairs(sim);
        FreeActions.freeProspects(sim);
        FreeActions.isotopeFuel(sim);
        FreeActions.isotopeRefuel(sim);
        if (sim.state().pending != null) sim.resolvePending();
    }

    /**
     * The other goals' actions for the part of the committed Turn {@code committed} leaves: the free planner's first Turn from the
     * position after it, each action kept only when the plan's later Turns still validate after it and the plan still reaches its end.
     */
    private List<MacroAction> filler(GameState g, List<MacroAction> committed) {
        Simulator sim = new Simulator(g, pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        if (dryRun(sim, pi, committed) != null) return List.of();
        GoalPlanner.Plan fp = planner.plan(sim.state(), pi, goals, lastGoal);
        if (fp.turns().isEmpty()) return List.of();
        List<MacroAction> out = new ArrayList<>();
        GameState at = sim.state();
        for (GoalPlanner.Scored sc : fp.turns().get(0).actions()) {
            MacroAction a = sc.action();
            Simulator trial = new Simulator(at, pi, params);
            trial.setDecider(pv -> outOfTurn.decide(trial.state(), pi, pv, this, new ArrayList<>()));
            String why = dryRun(trial, pi, List.of(a));
            if (why == null) why = restInvalid(trial.state());
            if (why != null) { log.note(g, pi, "project " + project.id + ": " + a.label() + " left out (" + why + ")"); continue; }
            out.add(a);
            scoredOf.put(a, sc);
            at = trial.state();
        }
        if (!out.isEmpty()) log.note(g, pi, "project " + project.id + ": with it this Turn - " + labels(out));
        return out;
    }

    /**
     * FW-14: the other goals' actions this Turn that the committed step would shut out, played before it when the step and the plan's rest still
     * play after them. g24 P0 Y55 (FW-13 round): our Claim at Hygiea with the kit there, the Factory one Operation away; the committed GW plan's
     * Turn 1 (a flight for isotopes, no Operation) took the kit along - the industrialization came 8 years later. An action the step leaves
     * possible stays for {@link #filler}, after it.
     */
    private List<MacroAction> fillerBefore(GameState g, List<MacroAction> committed) {
        if (committed.isEmpty()) return new ArrayList<>();
        GoalPlanner.Plan fp = planner.plan(g, pi, goals, lastGoal);
        if (fp.turns().isEmpty()) return new ArrayList<>();
        Simulator after = new Simulator(g, pi, params);
        after.setDecider(pv -> outOfTurn.decide(after.state(), pi, pv, this, new ArrayList<>()));
        if (dryRun(after, pi, committed) != null) return new ArrayList<>();
        List<MacroAction> out = new ArrayList<>();
        GameState at = g;
        for (GoalPlanner.Scored sc : fp.turns().get(0).actions()) {
            MacroAction a = sc.action();
            if (committed.contains(a)) continue;
            Simulator late = new Simulator(after.state(), pi, params);
            late.setDecider(pv -> outOfTurn.decide(late.state(), pi, pv, this, new ArrayList<>()));
            if (dryRun(late, pi, List.of(a)) == null) continue; // still possible after the step: the filler's
            Simulator trial = new Simulator(at, pi, params);
            trial.setDecider(pv -> outOfTurn.decide(trial.state(), pi, pv, this, new ArrayList<>()));
            if (dryRun(trial, pi, List.of(a)) != null) continue; // not possible now either
            String why = null;
            GameState pre = trial.state();
            {
                Simulator then = new Simulator(pre, pi, params);
                then.setDecider(pv -> outOfTurn.decide(then.state(), pi, pv, this, new ArrayList<>()));
                why = dryRun(then, pi, committed);
                if (why == null) why = restInvalid(then.state());
            }
            if (why != null) { log.note(g, pi, "project " + project.id + ": " + a.label() + " not before it (" + why + ")"); continue; }
            out.add(a);
            scoredOf.put(a, sc);
            at = pre;
        }
        if (!out.isEmpty()) log.note(g, pi, "project " + project.id + ": before it this Turn - " + labels(out));
        return out;
    }

    /** Why the committed plan's Turns from {@code k} on no longer play from the real position {@code g} (each validates, the end reached); null when they do. */
    private String restFrom(GameState g, int k) {
        Simulator s = new Simulator(g, pi, params);
        s.setDecider(pv -> outOfTurn.decide(s.state(), pi, pv, this, new ArrayList<>()));
        List<GoalPlanner.TurnPlan> turns = project.plan.turns();
        try {
            for (int i = k; i < turns.size(); i++) {
                if (i > k) turnStart(s);
                String why = dryRun(s, pi, turns.get(i).macroActions());
                if (why != null) return "the plan's Turn " + (i + 1) + " no longer plays: " + why;
                if (i < turns.size() - 1) s.endTurn();
            }
        } catch (RuntimeException e) {
            return "the simulation cannot end the Turn (" + e.getMessage() + ")";
        }
        return project.toDice || project.done.test(s.state()) ? null : "the plan no longer reaches its end";
    }

    /** Why the committed plan's later Turns no longer validate from {@code at} (this Turn done), or no longer reach its end; null when they do. */
    private String restInvalid(GameState at) {
        Simulator s = new Simulator(at, pi, params);
        s.setDecider(pv -> outOfTurn.decide(s.state(), pi, pv, this, new ArrayList<>()));
        List<GoalPlanner.TurnPlan> turns = project.plan.turns();
        try {
            s.endTurn();
            for (int k = project.turn; k < turns.size(); k++) {
                turnStart(s);
                String why = dryRun(s, pi, turns.get(k).macroActions());
                if (why != null) return "the plan's Turn " + (k + 1) + ": " + why;
                s.endTurn();
            }
        } catch (RuntimeException e) {
            return "the simulation cannot end the Turn (" + e.getMessage() + ")";
        }
        return project.toDice || project.done.test(s.state()) ? null : "the plan no longer reaches its end";
    }

    /** The stored plan's next Turn; remembers the goal it served most for the continuation bonus. */
    private List<MacroAction> take() {
        if (plan.turns().isEmpty()) { plan = null; return List.of(); }
        GoalPlanner.TurnPlan tp = plan.turns().get(planTurn++);
        GoalPlanner.Scored best = null;
        for (GoalPlanner.Scored s : tp.actions()) if (best == null || s.score() > best.score()) best = s;
        lastGoal = best == null ? null : best.action().source();
        for (GoalPlanner.Scored s : tp.actions()) scoredOf.put(s.action(), s);
        List<MacroAction> out = tp.macroActions();
        for (MacroAction a : out) actedLastTurn.addAll(a.servedIds());
        if (!tp.decisions().isEmpty()) for (GoalPlanner.Scored s : tp.decisions().get(0).candidates()) proposedLastTurn.addAll(s.action().servedIds());
        if (!params.planner.planMemory || planTurn >= plan.turns().size()) plan = null;
        return out;
    }

    /** Why the planned Turn cannot be executed now ({@link #dryRun} on the real state), or null. */
    private String invalid(GoalPlanner.TurnPlan tp) {
        Simulator sim = new Simulator(channel.state(), pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        return dryRun(sim, pi, tp.macroActions());
    }

    /** The prefix of {@link #dryRun}'s answer when a stored action hit a hard invariant. */
    static final String INVARIANT = "invariant ";

    /**
     * Why a stored plan's Turn cannot be executed on the simulation's position, or null: each action re-validated and dry-run in
     * order; an action that hits a hard {@link Invariants} rule fails the Turn even when it carries on (a flight that would land
     * below the liftoff reserve stops early in the dry run) - the answer then starts with {@link #INVARIANT}.
     */
    static String dryRun(Simulator sim, int pi, List<MacroAction> actions) {
        for (MacroAction a : actions) {
            String why = a.invalid(sim.state(), pi);
            if (why != null) return a.label() + ": " + why;
            int hit = sim.hardViolations().size();
            try {
                boolean ok = a.run(sim);
                if (sim.hardViolations().size() > hit) return sim.hardViolations().get(hit) + " (" + a.label() + ")";
                if (!ok) return a.label() + " refused in the dry run: " + sim.lastRefusal();
                sim.resolvePending();
            } catch (RuntimeException e) { // a RuleError of the engine too (g82 FW-07b Y54: "Wet Mass past 32" ended the game): the dry run says no
                return a.label() + ": " + e.getMessage();
            }
        }
        return null;
    }

    /** Announce / fulfil the contract whenever the engine says the step is reached (a free action). */
    private void fulfilContract() {
        for (int guard = 0; guard < 4; guard++) {
            GameState g = channel.state();
            if (g.contracts == null || g.pending != null || g.move != null) return;
            Player p = g.players.get(pi);
            boolean did = false;
            for (Contracts.FulfillOpt f : Contracts.fulfillOptions(g, p)) {
                if (!f.ok()) continue;
                if (ops.exec(Cmd.of("contracts.fulfill", f.key(), f.idx()).labeled("announce step " + (f.step() + 1) + "/" + f.steps() + (f.reached() ? " (back at the Bank)" : "")))) did = true;
                break;
            }
            if (!did) return;
        }
    }

    /* ------------------------------------------------------------------ what the decision tables ask the goals */

    @Override public double cardValue(GameState g, String cardId) {
        double v = 0;
        for (Goal goal : goals) v = Math.max(v, goal.cardValue(g, pi, cardId));
        return v;
    }

    @Override public boolean wantsCard(GameState g, String cardId, String deck) { return cardValue(g, cardId) > 0; }

    /** Change 177: the Aquas no goal asked for at the last plan ({@link com.hf4all.game.bot.goals.leaf.AquasLeaf#free}). */
    @Override public int freeAquas(GameState g, int seat) {
        return com.hf4all.game.bot.goals.leaf.AquasLeaf.free(g, seat, planner.context(), null);
    }

    @Override public String wantedIdeology(GameState g) { return Politics.factionIdeology(g.players.get(pi)); }

    @Override public boolean timepieceBusy(GameState g, int seat) { return g.contracts != null && g.players.get(seat).contract != null; }

    @Override public ContractEvaluator.Eval contractEval(GameState g, String cardId, String side, int maxYears) {
        return evaluator.evaluate(g, pi, cardId, side, maxYears, 0, 0);
    }
}
