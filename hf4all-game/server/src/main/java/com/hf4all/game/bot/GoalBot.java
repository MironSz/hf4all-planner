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
            String held = StackHolds.veto(g, pi, c);
            if (held != null) { lastRefusal = held; return false; }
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
    private final GoalPlanner planner;
    private boolean freePromotions;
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
    /** DP-05: the committed plan set aside for one Turn of the second Bernal's step, resumed after it while its rest still plays (null: none). */
    private ProjectPlan dirtsideSetAside;
    /** DP-05: the committed projects the second Bernal's waiting step may set aside - the Factory ones, never the GW / TW, the ship's trip or a contract. */
    private static final java.util.Set<String> SET_ASIDE = java.util.Set.of("factory", "factory-up");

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
        planner.context().setHolders(this.goals); // FW-29c: the holds of every goal, also in a project's plan
        this.watch = new ProgressWatch(params.progress);
    }

    /** Enables automatic free Colonist/Lab/TW promotions and glory pickups in real turns and project simulations (used by HybridBot). */
    void setFreePromotions(boolean on) {
        this.freePromotions = on;
        this.planner.setFreePromotions(on);
    }

    /** HomeLab: the commands of the bot's own Turn (invariants, logging), the route planner, and the Home Bernal goal's mute. */
    GameOps realOps(GameChannel channel) { this.channel = channel; return ops; }

    RoutePlanner routePlanner() { return routes; }

    void muteHomeBernal(java.util.function.BooleanSupplier m) {
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.HomeBernalGoal hb) hb.mute(m);
    }

    /** HomeLab: the second-Bernal goal stays out of the way while the Home Bernal rides in the Rocket (it would take it for its own). */
    void muteDirtsideBernal(java.util.function.BooleanSupplier m) {
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.DirtsideBernalGoal d) d.mute(m);
    }

    /** Wires a heuristic state evaluator shaper into the free planner ({@code evalWeight * (eval(s') - eval(s))}). */
    void setEvalBonus(java.util.function.BiFunction<GameState, Integer, Double> evalBonus, double evalWeight) {
        this.planner.setEvalBonus(evalBonus, evalWeight);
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
        Cmd c;
        valuingAllowed = true; // CT-03: a real decision may plan a contract (a simulation's decider only reads the values found)
        try {
            c = outOfTurn.decide(g, pi, pv, this, why);
        } finally {
            valuingAllowed = false;
        }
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
            offerContract(g); // CT-03: before the goals' Turn start (its plans set the planner's goals)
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
            FreeActions.isotopeRefuel(ops, params);
            if (freePromotions) {
                FreeActions.gloryPickup(ops);
                FreeActions.freePromotions(ops);
            }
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
            if (openContractAuction()) return true; // CT-01: the auction is pending - the bids, then this stage again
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
        List<MacroAction> out = turnActionsPlanned();
        return params.dirtside.pathEnabled ? withDirtsideCard(channel.state(), out) : out;
    }

    /** DP-01: our Turns in a row with the second Bernal's card step open - the card not yet ours ({@link #withDirtsideCard}). */
    private int dirtsideCardWait, dirtsideCardWaitYear = -1;
    /** DP-03: the stage {@link #dirtsideCardWait} counts the Turns of (the wait starts anew with each stage before the trip). */
    private String dirtsideWaitStage;

    /**
     * DP-01 (dirtside-path): the second Bernal's card step ({@code DirtsidePath}: the Bernal deck's top researched, the deck cycled, a Bernal no
     * Factory of ours promotes sold, a spare card sold for the Hand's room) takes the Turn's Operation where the Turn's actions leave it unused
     * or spend it on money alone - a plain Fundraise, a spare card's sale, a research to sell (a Bernal researched and sold raises as much).
     * The committed plan's rest must still play after it. Replay a1-s16148-y42 P1: with the card step a committed project step of its own
     * (Y42-Y48, seven Operations) the kit's ET production waited behind it every Turn and the seat ended a Factory short; replay a3 (a plain
     * Fundraise only): one card step in 14 years, the filler's spare sales took the Operation first. After {@code dirtside.pathCardWait} Turns
     * with the card still not ours the card step is committed as project dirtside's first step ({@link #buildProject}) - replay a4 (the wait
     * counted anew after every step taken here): P1 three card steps in 22 years, five Factories and no Bernal card.
     * <p>DP-03 ({@code dirtside.pathBuilt}): the same for the steps before the trip - the construction, a support boosted or moved in, its
     * research (the goal's own asks, {@link #dirtsideSteps}). Replay a7-s16148-y58 P0: one committed plan from the supports to the anchoring
     * (17 Turns, most of them waiting for the boosts' Aquas) held the Rocket - "fly the factory kit to Hygiea left out" every Turn from Y58,
     * two Factories at the end against five.
     */
    private List<MacroAction> withDirtsideCard(GameState g, List<MacroAction> out) {
        com.hf4all.game.bot.goals.DirtsideBernalGoal dg = null;
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.DirtsideBernalGoal d) dg = d;
        List<String> left = dg == null || planner.context() == null || g.current != pi || !dg.active(g, pi) ? List.of() : dg.stagesLeft(g, pi);
        boolean card = left.contains("card");
        if (!card && !(params.dirtside.pathBuilt && com.hf4all.game.bot.goals.DirtsidePath.beforeTrip(left))) { dirtsideCardWait = 0; dirtsideWaitStage = null; return out; }
        if (!left.get(0).equals(dirtsideWaitStage)) { dirtsideCardWait = 0; dirtsideWaitStage = left.get(0); }
        if (com.hf4all.game.bot.goals.ProjectDefs.factoryFirst(g, pi, goals, params)) { // the next Factory's kit is ready: its Operations first
            if (dirtsideCardWaitYear != g.year) log.note(g, pi, "dirtside path: no step this Turn (dirtside.factoryFirst: the next Factory's kit is made and paid for)");
            dirtsideCardWaitYear = g.year; // once a Turn; the wait does not grow (no DP-05 set-aside of the factory plan for it)
            return out;
        }
        if (card ? !com.hf4all.game.bot.goals.DirtsidePath.cardApplies(dg, g, pi, params) // nothing in the deck for us now, or too late
                 : !com.hf4all.game.bot.goals.ProjectDefs.applies("dirtside", g, pi, goals, params)) return out; // a GW on its way: its Aquas and Rocket first
        if (!card && dirtsideWaitsForCarrier(g, dg)) {
            if (dirtsideCardWaitYear != g.year) log.note(g, pi, "dirtside path: no step this Turn (no carrier in sight: the Rocket as it is does not lift the second Bernal on an engine of at most 2 fuel per Burn)");
            dirtsideCardWaitYear = g.year;
            return out;
        }
        if (out.stream().anyMatch(a -> a.label().startsWith(com.hf4all.game.bot.goals.DirtsidePath.CARD) || a.servedIds().contains(com.hf4all.game.bot.goals.DirtsideBernalGoal.ID))) { cardTurn(g); return out; }
        // the Turn as planned (its Operation unused?), then without each of its money-only actions
        List<List<MacroAction>> bases = new ArrayList<>();
        bases.add(out);
        for (MacroAction m : out) {
            if (!moneyOnly(m)) continue;
            List<MacroAction> b = new ArrayList<>(out);
            b.remove(m);
            bases.add(b);
        }
        // DP-07: after dirtside.pathFillerWait Turns, also without each action that is not the committed plan's own (nor the GW's / TW's / contract's)
        boolean fillerWait = params.dirtside.pathFillerWait > 0 && dirtsideCardWait + 1 >= params.dirtside.pathFillerWait && turnOwn != null;
        if (fillerWait)
            for (MacroAction m : out) {
                if (moneyOnly(m) || m.isNothing() || turnOwn.contains(m) || keepsOperation(m)) continue;
                List<MacroAction> b = new ArrayList<>(out);
                b.remove(m);
                bases.add(b);
            }
        String why = "the Operation is used";
        try {
            if (!card) planner.begin(dirtsideGoals()); // the asks' leaves are read from the project's DAG (the last plan may have been another's)
            for (List<MacroAction> b : bases) {
                Simulator sim = new Simulator(g, pi, params);
                sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
                String w = dryRun(sim, pi, b);
                if (w != null) { if (b != out) why = "without its money action: " + w; continue; }
                if (sim.state().current != pi || card && sim.state().turn.op != null) continue;
                List<MacroAction> steps;
                if (card) {
                    MacroAction a = com.hf4all.game.bot.goals.DirtsidePath.next(dg, sim.state(), pi, planner.context(), params);
                    if (a == null) { why = com.hf4all.game.bot.goals.DirtsidePath.whyNot(dg, sim.state(), pi, planner.context(), params); continue; }
                    steps = List.of(a);
                } else {
                    steps = dirtsideSteps(sim.state());
                    if (steps.isEmpty()) { why = "the second Bernal's asks propose no step"; continue; }
                }
                boolean dp07 = out.stream().anyMatch(m -> !b.contains(m) && !moneyOnly(m));
                for (MacroAction a : steps) {
                    if (dp07 && churnStep(a)) { why = a.label() + ": a cycle or a sale, not the Operation of another goal's action (DP-07)"; continue; }
                    Simulator trial = new Simulator(sim.state(), pi, params);
                    trial.setDecider(pv -> outOfTurn.decide(trial.state(), pi, pv, this, new ArrayList<>()));
                    w = dryRun(trial, pi, List.of(a));
                    if (w == null && project != null) w = restInvalid(trial.state());
                    if (w != null) { why = a.label() + ": " + w; continue; }
                    List<MacroAction> with = new ArrayList<>(b);
                    with.add(a);
                    scoredOf.put(a, new GoalPlanner.Scored(a, 0, java.util.Map.of()));
                    List<MacroAction> gone = out.stream().filter(m -> !b.contains(m)).toList();
                    log.note(g, pi, "dirtside path: " + a.label() + (b == out ? " (beside the Turn's actions)" : " instead of " + labels(gone)
                            + (gone.stream().anyMatch(m -> !moneyOnly(m)) ? " (DP-07: " + (dirtsideCardWait + 1) + " Turns at the stage)" : "")));
                    cardTurn(g);
                    return with;
                }
            }
        } catch (RuntimeException e) {
            why = "the card step threw " + e;
        }
        if (dirtsideCardWaitYear != g.year) log.note(g, pi, "dirtside path: no " + (card ? "card " : "") + "step this Turn (" + why + "), " + (dirtsideCardWait + 1) + " Turn(s) at " + (card ? "the card" : "\"" + left.get(0) + "\""));
        cardTurn(g);
        return out;
    }

    /**
     * DP-03: the steps of the second Bernal's way in position {@code s} - the proposals working for its goal ({@code GoalPlanner.proposalsFor}:
     * its asks down to their leaves), none of them for money; the first that plays is taken.
     */
    private List<MacroAction> dirtsideSteps(GameState s) {
        List<MacroAction> out = new ArrayList<>(), raise = new ArrayList<>();
        for (MacroAction a : planner.proposalsFor(s, pi, dirtsideGoals(), com.hf4all.game.bot.goals.DirtsideBernalGoal.ID)) {
            if (com.hf4all.game.bot.goals.DirtsidePath.isStep(a)) out.add(a);
            else if (GoalPlanner.fundraise(a)) raise.add(a);
        }
        // DP-06 (dirtside.pathFundraise): the way's paid step short of Aquas - the Fundraise is its step
        if (out.isEmpty() && !raise.isEmpty() && params.dirtside.pathFundraise && dirtsideGoal() != null && dirtsideGoal().aquasShort(s, pi) > 0) out.add(raise.get(0));
        return out;
    }

    /**
     * DP-03: the goals the second Bernal's steps are read from - project dirtside's own and the capabilities and leaves under them, not the
     * other strategic goals (every proposal of theirs costs its route searches: a trip of 9 Turns read from all the goals took 530 s
     * against 3.7 s in a probe from u1-s56607 Y48).
     */
    private List<Goal> dirtsideGoals() { return com.hf4all.game.bot.goals.ProjectDefs.goalsOf("dirtside", goals); }

    /**
     * DP-03: the second Bernal's supports - and the card as a committed step - wait for a carrier in sight
     * ({@code DirtsideBernalGoal.carrierInSight}); the card on a spare Operation and the construction do not.
     */
    private boolean dirtsideWaitsForCarrier(GameState g, com.hf4all.game.bot.goals.DirtsideBernalGoal dg) {
        if (!params.dirtside.pathBuilt || dg == null) return false;
        List<String> left = dg.stagesLeft(g, pi);
        return !left.isEmpty() && ("card".equals(left.get(0)) || "supported".equals(left.get(0))) && !dg.carrierInSight(g, pi);
    }

    /** DP-01: one more Turn of ours with the second Bernal's card step open (once a Turn: a Turn planned anew asks again). */
    private void cardTurn(GameState g) {
        if (dirtsideCardWaitYear == g.year) return;
        dirtsideCardWait++;
        dirtsideCardWaitYear = g.year;
    }

    /** DP-01: an action that only raises money - a plain Fundraise, a spare card's sale, a research to sell. */
    private static boolean moneyOnly(MacroAction a) {
        String l = a.label();
        return com.hf4all.game.bot.goals.leaf.AquasLeaf.FUNDRAISE.equals(l) || l.startsWith("sell hand ") && l.endsWith(", spare)") || l.startsWith("research ") && l.contains(" to sell");
    }

    /**
     * DP-07: an action for our GW / TW or the contract - the second Bernal's step never takes its Operation (the user's rule of 2026-11-17) -
     * nor for the Factories, their kit and the Rocket's upgrades, which the second Bernal comes after. Round d9-s84815 P0 Y40: "sell hand 0 ...
     * instead of ET-produce Nanobot into the Rocket: a better factory kit".
     */
    static boolean keepsOperation(MacroAction a) {
        java.util.Set<String> ids = a.servedIds();
        String l = a.label();
        return ids.contains(com.hf4all.game.bot.goals.GwRocketGoal.ID) || ids.stream().anyMatch(id -> id.startsWith("contract") || FACTORY_SIDE.contains(id))
                || l.contains(" GW ") || l.contains("GW thruster") || l.contains(" TW") || l.contains("factory kit") || l.contains("ET-produce")
                || l.contains("Factory");
    }

    /** DP-07b: the goals whose actions the second Bernal comes after - the Factories and the Rocket's upgrades. */
    private static final java.util.Set<String> FACTORY_SIDE = java.util.Set.of("factory-network", "good-rocket", "strong-engine", "lander-engine",
            "cruise-engine", "saturn-factories", "rocket-pickup", "freighter", "colonies");

    /**
     * DP-07b: a step of the second Bernal's that only turns the decks over - a deck cycled, a Bernal no Factory of ours promotes, a spare card
     * sold for the Hand's room. It takes a spare Operation, never another goal's action's: round d9-s95556 P1 Y47-Y60, nine Operations of
     * "research a Bernal to sell / sell it" instead of a boost to the Home Bernal, the Bernal built at Y83.
     */
    static boolean churnStep(MacroAction a) {
        String l = a.label();
        return l.startsWith("sell ") || l.contains("cycle") || l.contains("no Factory of ours promotes") || l.contains(" to sell");
    }

    /**
     * DP-07: this Turn's actions that are the committed plan's own (the filler's and the free plan's are not) - the actions a step of the
     * second Bernal never takes the Operation of ({@link #withDirtsideCard}); null when every action is (a contract's opening).
     */
    private java.util.Set<MacroAction> turnOwn;

    private List<MacroAction> turnActionsPlanned() {
        GameState g = channel.state();
        turnOwn = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        if (params.projects.enabled && params.projects.commit.enabled) {
            List<MacroAction> open = contractOpenFirst(g); // GT-05
            if (open != null) { turnOwn = null; return open; }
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
        plan = (!params.contractPlans.builtTwOnly && Currency.yearsLeft(g) <= 2)
                ? planner.plan(g, pi, goals, lastGoal, 1)
                : planner.plan(g, pi, goals, lastGoal);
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

    /**
     * GT-05: this Turn's actions when a contract offer worth {@code contractPlans.openFirstVp} or more stands and the Operation is free - the
     * Fundraise that opens its auction, and nothing else this Turn (the plan was made for this position). A committed project other than
     * the contract's and the TW's waits: it is set aside and planned anew next Turn (the contract's plan goes first once we hold it). Null
     * when no such offer.
     */
    /** The name of a Proposal Review's offer starts with this. */
    static final String REVIEW_OF = "a review of the ";

    private List<MacroAction> contractOpenFirst(GameState g) {
        BotParams.ContractPlans cp = params.contractPlans;
        if ((cp.openFirstVp <= 0 && cp.reviewFirstVp <= 0) || !cp.enabled || g.turn == null || g.turn.op != null || g.players.get(pi).contract != null) return null;
        if (project != null && ("contract".equals(project.id) || "tw".equals(project.id))) return null;
        com.hf4all.game.bot.goals.leaf.ContractOpenLeaf leaf = null;
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.leaf.ContractOpenLeaf l) leaf = l;
        if (leaf == null || leaf.offer() == null || !leaf.active(g, pi)) return null;
        // GT-08: a Proposal Review while Module 4 bars our TW goes first too (reviewFirstVp), with no factory kit aboard
        boolean review = leaf.offer().name().startsWith(REVIEW_OF);
        if (review) {
            if (cp.reviewFirstVp <= 0 || leaf.offer().value() < cp.reviewFirstVp || com.hf4all.game.bot.goals.FactoryNetworkGoal.kitAboard(g, pi)
                    || com.hf4all.game.bot.goals.GwRocketGoal.gwStack(g, pi) == null || com.hf4all.game.bot.goals.GwProject.twBar(g, pi) == null
                    // only once the GW has its promotion place: before it the next Factory's plan keeps its Operations (r9-s43769 P0: three
                    // reviews in Y51-Y55 and a 9-Turn contract put off the S Factory whose Colony promotes the GW)
                    || !com.hf4all.game.bot.goals.GwProject.twPlaceReady(g, pi)) return null;
        } else if (cp.openFirstVp <= 0 || leaf.offer().value() < cp.openFirstVp) return null;
        List<MacroAction> as;
        try {
            leaf.begin(planner.context());
            as = leaf.propose(g, pi, planner.context());
        } catch (RuntimeException e) {
            return null;
        }
        if (as == null || as.isEmpty()) return null;
        Simulator sim = new Simulator(g, pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        if (dryRun(sim, pi, List.of(as.get(0))) != null) return null;
        log.note(g, pi, String.format(java.util.Locale.ROOT, "contract offer %s worth %.2f VP: its auction is opened first", leaf.offer().name(), leaf.offer().value())
                + (project == null ? "" : " - project " + project.id + " waits (planned anew)"));
        if (project != null) { projectBroken = project.id; project = null; }
        plan = null;
        // The Fundraise alone: the offer was planned from this position - a move of the Rocket after it would open the auction on a plan
        // that no longer starts here (r10-s73047 P0 Y55: the free Turn flew the kit off, the 6-Turn contract was fulfilled late in Y67).
        List<MacroAction> out = new ArrayList<>(List.of(as.get(0)));
        lastGoal = as.get(0).source();
        for (MacroAction a : out) actedLastTurn.addAll(a.servedIds());
        return out;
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
        if (project == null && dirtsideSetAside != null) {
            // DP-05: the plan set aside for the second Bernal's step - resumed; the checks below play its rest from the real position
            project = dirtsideSetAside;
            dirtsideSetAside = null;
            log.note(g, pi, "project " + project.id + ": resumed after the second Bernal's step (DP-05), at its Turn " + (project.turn + 1) + " of " + project.plan.turns().size());
            if (project.done.test(g) || !com.hf4all.game.bot.goals.ProjectDefs.applies(project.id, g, pi, goals, params) || project.turn >= project.plan.turns().size()) {
                log.note(g, pi, "project " + project.id + ": done or no longer applies - not resumed");
                project = null;
            }
        }
        if (project != null && dirtsideSetsAside(g)) {
            // DP-05: the second Bernal waited dirtside.pathSetAside Turns with no Operation of its own - this Turn is its step's
            ProjectPlan was = project;
            project = null;
            ProjectPlan step = buildProject(g, List.of("dirtside"), "dirtside");
            if (step != null) {
                log.note(g, pi, "project " + was.id + ": set aside for one Turn (DP-05) - the second Bernal waited " + dirtsideCardWait + " Turns at \"" + dirtsideWaitStage + "\" with no Operation of its own");
                dirtsideSetAside = was;
                project = step;
            } else project = was;
        }
        if (project != null && !"contract".equals(project.id) && params.contractPlans.enabled && params.contractPlans.first
                && com.hf4all.game.bot.goals.ContractGoal.held(g, pi, params) != null) {
            // CT-01: a contract won while another plan runs - the contract's plan first (its deadline), the other planned again after it
            Integer last = projectTried.get("contract");
            if (last == null || g.year - last >= params.projects.commit.retryTurns) {
                log.note(g, pi, "project " + project.id + ": set aside - a contract is held, its plan is tried first");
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
            // CT-01: the contract we hold has a deadline - its plan is tried first (the user's rule: avoid defaulting)
            if (params.contractPlans.enabled && !order.contains("contract")) { if (params.contractPlans.first) order.add(0, "contract"); else order.add("contract"); }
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
            if (project != null && !"dirtside".equals(project.id)) dirtsideSetAside = null; // DP-05: another plan took over - the one set aside is stale
        }
        if (project == null) return null;
        if (params.idle.waitReplan && project.plan.turns().get(project.turn).macroActions().isEmpty()) {
            // IP-03 (idle.waitReplan): a Turn the committed plan waits through is a Turn to plan it anew - the plan ending sooner from here is
            // taken. j1-s94417 P0 Y40-Y44: factory-up committed Y36 with the kit flight to Vesta in its Turn 10 (Y45) and five empty Turns
            // before it; each of them "fly the factory kit to Vesta left out (the plan's Turn 10 ...)" though the flight was 3 Turns out then.
            int left = project.plan.turns().size() - project.turn;
            ProjectPlan was = project;
            ProjectPlan fresh = buildProject(g, List.of(was.id), was.id);
            if (fresh != null && fresh.plan.turns().size() < left) {
                log.note(g, pi, "project " + was.id + ": the plan waits this Turn - planned anew, " + fresh.plan.turns().size() + " Turns to its end instead of " + left);
                project = fresh;
            } else {
                log.note(g, pi, "project " + was.id + ": the plan waits this Turn - no sooner plan (" + (fresh == null ? "none" : fresh.plan.turns().size() + " Turns") + " against " + left + "), kept");
                project = was;
            }
        }
        GoalPlanner.TurnPlan next = project.plan.turns().get(project.turn++);
        plan = null; // the free planner plans anew once the project is done
        List<MacroAction> out = new ArrayList<>(next.macroActions());
        if (params.idle.etaFlare) out = shelteredStep(g, out);
        if (turnOwn != null) turnOwn.addAll(out);
        GoalPlanner.Scored best = null;
        for (GoalPlanner.Scored sc : next.actions()) { scoredOf.put(sc.action(), sc); if (best == null || sc.score() > best.score()) best = sc; }
        lastGoal = best == null ? null : best.action().source();
        for (MacroAction a : out) actedLastTurn.addAll(a.servedIds());
        log.note(g, pi, "project " + project.id + ": Turn " + project.turn + " of " + project.plan.turns().size() + " - " + labels(out));
        if (params.projects.commit.filler) {
            if (!params.contractPlans.builtTwOnly) {
                if (out.isEmpty()) out.addAll(filler(g, out));
            } else {
                List<MacroAction> before = fillerBefore(g, out);
                if (!before.isEmpty()) { before.addAll(out); out = before; }
                out.addAll(filler(g, out));
            }
        }
        return out;
    }

    /** The label suffix of a flight's flare-shelter variant ({@code FlightLeaf}). */
    private static final String FLARE_SHELTER = ", this Turn to the flare shelter ";

    /**
     * IP-09 (IP-B02, {@code idle.etaFlare}): a committed Turn that ends a stack of ours in open space before a red Event Roll flies its flight's
     * flare-shelter variant instead when the free planner scores that variant above the committed flight (the plan's rest is played again from
     * the shelter next Turn, {@link #restFrom}). j3-s63980 P0 Y69 (replay f9-s63980-y66, the flag's ETA part on): the free planner 0.154 for
     * "..., this Turn to the flare shelter Radiation Belt #36" against -0.076, the factory plan committed Y66 flew 71 -> 209, CME 6 took the ship.
     */
    private List<MacroAction> shelteredStep(GameState g, List<MacroAction> committed) {
        if (committed.isEmpty() || !Features.flareNextYear(g)) return committed;
        Simulator sim = new Simulator(g, pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        if (dryRun(sim, pi, committed) != null || GoalPlanner.flareLost(sim.state(), pi, 6).isEmpty()) return committed;
        GoalPlanner.Plan fp = planner.plan(g, pi, goals, lastGoal, 1);
        if (fp.turns().isEmpty()) return committed;
        List<MacroAction> out = new ArrayList<>(committed);
        for (int k = 0; k < out.size(); k++) {
            String own = out.get(k).label();
            GoalPlanner.Scored mine = null, shelter = null;
            for (GoalPlanner.Decision d : fp.turns().get(0).decisions())
                for (GoalPlanner.Scored c : d.candidates()) {
                    String l = c.action().label();
                    if (l.equals(own) && (mine == null || c.score() > mine.score())) mine = c;
                    if (l.startsWith(own + FLARE_SHELTER) && (shelter == null || c.score() > shelter.score())) shelter = c;
                }
            if (mine == null || shelter == null || shelter.score() <= mine.score()) continue;
            List<MacroAction> trial = new ArrayList<>(out);
            trial.set(k, shelter.action());
            Simulator t = new Simulator(g, pi, params);
            t.setDecider(pv -> outOfTurn.decide(t.state(), pi, pv, this, new ArrayList<>()));
            String why = dryRun(t, pi, trial);
            if (why != null) { log.note(g, pi, "project " + project.id + ": " + shelter.action().label() + " not played (" + why + ")"); continue; }
            log.note(g, pi, String.format(java.util.Locale.ROOT, "project %s: %s ends the Turn flare-exposed - %s instead (%.3f against %.3f)",
                    project.id, own, shelter.action().label(), shelter.score(), mine.score()));
            out = trial;
            scoredOf.put(shelter.action(), shelter);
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
            int retry = (!params.contractPlans.builtTwOnly && ("tw".equals(id) || "gw".equals(id) || "gw-op".equals(id) || "gw-made".equals(id)
                    || "dirtside-up".equals(id) || "dirtside".equals(id) || "ship-trip".equals(id) || "contract".equals(id)))
                    ? 1 : params.projects.commit.retryTurns;
            if (!id.equals(now) && last != null && g.year - last < retry) continue;
            if (!com.hf4all.game.bot.goals.ProjectDefs.applies(id, g, pi, goals, params)) continue;
            // DP-01: the card step is committed only once it found no spare Operation for dirtside.pathCardWait Turns (withDirtsideCard)
            if ("dirtside".equals(id) && params.dirtside.pathEnabled && dirtsideCardWait < params.dirtside.pathCardWait && dirtsideBeforeTrip(g)) continue;
            if ("dirtside".equals(id) && params.dirtside.pathEnabled && dirtsideWaitsForCarrier(g, dirtsideGoal())) continue; // DP-03: no committed step without a carrier in sight
            projectTried.put(id, g.year);
            java.util.function.Predicate<GameState> done = com.hf4all.game.bot.goals.ProjectDefs.done(id, g, pi, goals);
            // SQ-05: the ship's trip to its Factory upgrade is built from its set (ShipTripBuilder), the greedy search only where that finds none
            GoalPlanner.Plan p = null;
            if ("ship-trip".equals(id)) {
                shipDone = null;
                p = builtShipPlan(g, id);
                if (p != null) done = shipDone; // the chosen set's end (one card or more)
                else if (!params.contractPlans.builtTwOnly) continue;
            }
            // DP-01: the second Bernal's card is the dirtside project's first step, built from the deck (DirtsidePath), then planned anew
            if ("dirtside".equals(id) && params.dirtside.pathEnabled) {
                com.hf4all.game.bot.goals.DirtsideBernalGoal dg = null;
                for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.DirtsideBernalGoal d) dg = d;
                if (dg != null && dg.stagesLeft(g, pi).contains("card")) {
                    p = builtDirtsideCard(g, dg);
                    if (p == null) { log.note(g, pi, "project dirtside: no card step (" + com.hf4all.game.bot.goals.DirtsidePath.whyNot(dg, g, pi, planner.context(), params) + ")"); continue; }
                    com.hf4all.game.bot.goals.DirtsideBernalGoal d = dg;
                    done = s -> d.handIndex(s, pi) >= 0;
                } else if (dg != null && params.dirtside.pathBuilt) {
                    // DP-03: the way after the card built from the goal's own asks, never searched for by the greedy planner. Before the trip
                    // (the construction, the supports) one step at a time, as the card - a step that plays now, planned anew after it: no
                    // plan waits for Aquas with the Rocket held. Then the carrier's trip to the anchoring, of dirtside.pathTripTurns at most.
                    com.hf4all.game.bot.goals.DirtsideBernalGoal d = dg;
                    boolean before = com.hf4all.game.bot.goals.DirtsidePath.beforeTrip(dg.stagesLeft(g, pi));
                    if (before) done = s -> !com.hf4all.game.bot.goals.DirtsidePath.beforeTrip(d.stagesLeft(s, pi));
                    p = before ? builtDirtsideStep(g) : builtDirtsideTrip(g, id, done, dg);
                    if (p == null) continue;
                    // a committed step holds the Turn's Operation ahead of the other projects: the next one after half the wait again
                    if (before) dirtsideCardWait = params.dirtside.pathCardWait / 2;
                    log.note(g, pi, "project dirtside: " + (before ? "the next step of the second Bernal's asks" : "the trip built from the second Bernal's asks"));
                }
            }
            // DP-03: the anchored second Bernal's promotion (the Crew to its Factory, the Colony, the promotion) built from the goal's asks too -
            // game d1-s88282 P0: anchored Y62, "project dirtside-up: no concrete plan to its end within 14 Turns" after a search of 217 s
            if ("dirtside-up".equals(id) && params.dirtside.pathEnabled && params.dirtside.pathBuilt) {
                p = builtDirtsidePlan(g, id, done);
                if (p == null) continue;
                log.note(g, pi, "project dirtside-up: the plan built from the second Bernal's asks");
            }
            if (p == null && "contract".equals(id) && builtFor(g, g.players.get(pi).contract) && !params.contractPlans.builtTwOnly) {
                GoalPlanner.Plan built = g.players.get(pi).stacks.rocket != null ? builtContractPlan(g, done, horizonOf(id)) : null;
                if (built != null) { log.note(g, pi, "project contract: the plan built from the contract"); p = built; }
                else continue;
            }
            if (p == null && !params.contractPlans.builtTwOnly && ((id.startsWith("gw") && !"gw-card".equals(id)) || ("tw".equals(id) && params.projects.gw.twBuilt))) {
                GoalPlanner.Plan built = builtGwPlan(g, id, done);
                if (built != null) { log.note(g, pi, "project " + id + ": the plan built from the GW model"); p = built; }
                else continue;
            }
            if (p == null) p = planner.planProject(g, pi, com.hf4all.game.bot.goals.ProjectDefs.goalsOf(id, goals), com.hf4all.game.bot.goals.ProjectDefs.strategic(id), horizonOf(id), done);
            // GT-04: a contract project the greedy search found no plan for is built from the contract itself (ContractPlanBuilder)
            if ((!GoalPlanner.PROJECT_DONE.equals(p.stopped()) || p.turns().isEmpty()) && "contract".equals(id) && builtFor(g, g.players.get(pi).contract)) {
                GoalPlanner.Plan built = builtContractPlan(g, done, horizonOf(id));
                if (built != null) { log.note(g, pi, "project " + id + ": the greedy search found none, the plan built from the contract"); p = built; }
            }
            // FW-12: a GW project the greedy search found no plan for is built from the GW model itself (GwPlanBuilder)
            // GT-12: and the tw project from the GW model's way to the promotion (projects.gw.twBuilt)
            if ((!GoalPlanner.PROJECT_DONE.equals(p.stopped()) || p.turns().isEmpty()) && ((id.startsWith("gw") && !"gw-card".equals(id)) || ("tw".equals(id) && params.projects.gw.twBuilt))) {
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
            // UG-05 (ported from claude/unified-goals 5734f000): an end the clock brings is no plan (the Turns of the plan played empty reach it as well)
            if (params.projects.commit.idleGate && idleReaches(g, p.turns().size(), done)) {
                log.note(g, pi, "project " + id + ": its end comes by itself within the plan's " + p.turns().size() + " Turns (no step of it is needed) - not committed");
                continue;
            }
            p = pruned(g, p, done, id);
            // FW-21: no project that leaves our Operational GW / TW not Operational at its end. g84 P0 (FW-18 round, Y71): the GW
            // Operational (gw-rocket left []), the factory plan's industrialization at Hektor decommissioned its supports to the Hand; never
            // Operational again (12 years left).
            if (!id.startsWith("gw") && !"tw".equals(id) && breaksGw(g, p)) {
                StringBuilder steps = new StringBuilder();
                for (GoalPlanner.TurnPlan tp : p.turns()) steps.append(" | ").append(labels(tp.macroActions()));
                log.note(g, pi, "project " + id + ": its plan leaves our Operational GW not Operational - not committed (" + gwAtEnd(g, p) + ")" + steps);
                continue;
            }
            // GT-13: nor one whose rolls may take what our working GW / TW needs (the plan's risk record, the Rocket's Belt Rolls counted)
            String belt = !id.startsWith("gw") && !"tw".equals(id) ? rollTakesGw(g, p) : null;
            if (belt != null) {
                log.note(g, pi, "project " + id + ": a roll of its plan may take what our Operational GW needs - not committed (" + belt + ")");
                continue;
            }
            if ("factory".equals(id) && (params.projects.commit.typeSlack >= 0
                    || (!params.contractPlans.builtTwOnly && params.projects.commit.typeSlackGwDome > 0 && gwDomeType(g) != null))) {
                GoalPlanner.Plan typed = byTypePlan(g, id, p, done);
                if (typed == p && newTypeSlack(g) >= 0) typed = byNewType(g, id, p, done); // OT-15, OT-16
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
            pp.toDice = cut || (params.projects.commit.toDice && dice >= 0) || BUILT_TO_CYCLE.equals(p.timing());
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

    /**
     * UG-05 (unified-goals round u1): does {@code done} hold after {@code n} or fewer Turns of ours with no action at all (tested after each
     * Turn's end, as the planner's rollout does)? Then the plan's steps are not what reaches the project's end. u1-s80949 P0 Y66: project gw
     * committed 13 Fundraises - {@code gwDone} asks for {@code GwRocketGoal.isotopeTarget} isotope FTs and that target falls 3 -> 1 in Y79
     * (change 156); every Turn the plan's Operation barred "industrialize Mercury: North pole" (prospected Y65, built Y79). u1-s80920 P0:
     * 10 Turns Y69-Y78. A failed simulation reads as "not by itself" (the plan is judged as before).
     */
    private boolean idleReaches(GameState g, int n, java.util.function.Predicate<GameState> done) {
        Simulator s = new Simulator(g, pi, params);
        s.setDecider(pv -> outOfTurn.decide(s.state(), pi, pv, this, new ArrayList<>()));
        try {
            for (int i = 0; i < n; i++) {
                if (i > 0) turnStart(s);
                s.endTurn();
                if (s.state().gameOver != null) return false;
                if (done.test(s.state())) return true;
            }
        } catch (RuntimeException e) {
            return false;
        }
        return false;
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
            turns = com.hf4all.game.bot.goals.ShipTripBuilder.build(pk, target, pi, planner.context(), params, adapter, done, shipTripHorizon(g, id, pk));
        } catch (RuntimeException e) {
            log.note(g, pi, "project " + id + ": the builder threw " + e);
            return null;
        }
        if (turns == null) { log.note(g, pi, "project " + id + ": no built plan to " + target.text() + " within " + shipTripHorizon(g, id, pk) + " Turns"); return null; }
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

    /** DP-01: is the second Bernal's goal at its card stage - or (DP-03) at another stage before its trip, the steps taken one at a time as the card? */
    private boolean dirtsideBeforeTrip(GameState g) {
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.DirtsideBernalGoal d) {
            List<String> left = d.stagesLeft(g, pi);
            return left.contains("card") || params.dirtside.pathBuilt && com.hf4all.game.bot.goals.DirtsidePath.beforeTrip(left);
        }
        return false;
    }

    /**
     * DP-05 ({@code dirtside.pathSetAside}): the committed plan (a Factory one) gives this Turn to the second Bernal's step - its way before
     * the trip waited that many Turns with no Operation of its own, the project applies and its carrier is in sight.
     */
    private boolean dirtsideSetsAside(GameState g) {
        if (params.dirtside.pathSetAside <= 0 || !params.dirtside.pathEnabled || !params.dirtside.pathBuilt || dirtsideSetAside != null) return false;
        if (!SET_ASIDE.contains(project.id) || dirtsideCardWait < params.dirtside.pathSetAside || !dirtsideBeforeTrip(g)) return false;
        return com.hf4all.game.bot.goals.ProjectDefs.applies("dirtside", g, pi, goals, params) && !dirtsideWaitsForCarrier(g, dirtsideGoal());
    }

    private com.hf4all.game.bot.goals.DirtsideBernalGoal dirtsideGoal() {
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.DirtsideBernalGoal d) return d;
        return null;
    }

    /** DP-03: project dirtside's next step before the trip - the first of the second Bernal's steps that plays now, one Turn (planned anew after it), or null. */
    private GoalPlanner.Plan builtDirtsideStep(GameState g) {
        if (planner.context() == null) return null;
        long t0 = System.currentTimeMillis();
        String why = "the second Bernal's asks propose no step";
        try {
            planner.begin(dirtsideGoals());
            for (MacroAction a : dirtsideSteps(g)) {
                Simulator s = new Simulator(g, pi, params);
                s.setDecider(pv -> outOfTurn.decide(s.state(), pi, pv, this, new ArrayList<>()));
                String w = dryRun(s, pi, List.of(a));
                if (w != null) { why = a.label() + ": " + w; continue; }
                List<GoalPlanner.TurnPlan> tps = List.of(new GoalPlanner.TurnPlan(g.year, List.of(new GoalPlanner.Scored(a, 0, java.util.Map.of())), List.of(), null));
                return new GoalPlanner.Plan(tps, java.util.Map.of(), java.util.Map.of(), List.of(), System.currentTimeMillis() - t0, GoalPlanner.PROJECT_DONE,
                        Simulator.visibleTops(g), new java.util.TreeSet<>(), BUILT_TO_CYCLE);
            }
        } catch (RuntimeException e) {
            why = "the step threw " + e;
        }
        log.note(g, pi, "project dirtside: no step plays now (" + why + ")");
        return null;
    }

    /** DP-01: the dirtside project's card step built by DirtsidePath on a simulator (it ends with the research: planned anew after it), or null. */
    private GoalPlanner.Plan builtDirtsideCard(GameState g, com.hf4all.game.bot.goals.DirtsideBernalGoal dg) {
        if (planner.context() == null) return null;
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
            turns = com.hf4all.game.bot.goals.DirtsidePath.card(dg, pi, planner.context(), params, adapter);
        } catch (RuntimeException e) {
            log.note(g, pi, "project dirtside: the card step threw " + e);
            return null;
        }
        if (turns == null || turns.isEmpty()) return null;
        List<GoalPlanner.TurnPlan> tps = new ArrayList<>();
        int year = g.year;
        for (List<MacroAction> t : turns) {
            List<GoalPlanner.Scored> sc = new ArrayList<>();
            for (MacroAction a : t) sc.add(new GoalPlanner.Scored(a, 0, java.util.Map.of()));
            tps.add(new GoalPlanner.TurnPlan(year++, sc, List.of(), null));
        }
        return new GoalPlanner.Plan(tps, java.util.Map.of(), java.util.Map.of(), List.of(), System.currentTimeMillis() - t0, GoalPlanner.PROJECT_DONE,
                Simulator.visibleTops(g), new java.util.TreeSet<>(), BUILT_TO_CYCLE);
    }

    /** DP-03: the tanks tried on top of the way out's for the carrier's way back ({@link #builtDirtsideTrip}). */
    private static final int[] DIRTSIDE_SPARE_TANKS = {0, 3, 6, 10};

    /**
     * DP-03: the trip ({@link #builtDirtsidePlan}) that leaves the carrier a way home - as it is, else with 3, 6, 10 tanks more loaded at the
     * Bank; none when every one of them strands it at the anchorage (game d1-s94188 P1: anchored Y59, promoted Y60, "rocket no way home"
     * and the factory kit waiting for a ship until the game's end). The check is the contract plans' ({@link #contractStrands}).
     */
    private GoalPlanner.Plan builtDirtsideTrip(GameState g, String id, java.util.function.Predicate<GameState> done, com.hf4all.game.bot.goals.DirtsideBernalGoal dg) {
        try {
            for (int spare : DIRTSIDE_SPARE_TANKS) {
                dg.spareTanks(spare);
                GoalPlanner.Plan p = builtDirtsidePlan(g, id, done);
                if (p == null) { if (spare == 0) return null; continue; } // no trip at all; or too many tanks for the purse or the Wet Mass
                if (!contractStrands(g, p)) {
                    if (spare > 0) log.note(g, pi, "project dirtside: " + spare + " tanks more for the carrier's way back");
                    return p;
                }
                // under way with the Bernal aboard, away from the Bank: no tank can be added - the trip is flown to its end all the same (game
                // d1-s73312 P1 Y78: one leg flown, a card lost on the way, the plan built anew "leaves the Rocket with no way home" four
                // times and the Bernal stayed aboard)
                Player me = g.players.get(pi);
                if (com.hf4all.game.bot.goals.DirtsidePath.underWay(me)) {
                    log.note(g, pi, "project dirtside: the trip under way is flown to its end (no tanks to add away from the Bank)");
                    return p;
                }
                log.note(g, pi, "project dirtside: a trip of " + p.turns().size() + " Turns" + (spare > 0 ? " with " + spare + " tanks more" : "") + " leaves the Rocket with no way home - not taken");
            }
            return null;
        } finally {
            dg.spareTanks(0);
        }
    }

    /**
     * DP-03: the second Bernal's trip - the Rocket to it, the loading, the flight, the unloading, the anchoring - built by DirtsidePath on a
     * simulator from the goal's asks, or null when it does not reach {@code done} within {@code dirtside.pathTripTurns} Turns (the Rocket is
     * the plan's for that long: a trip that waits for its tank money is tried again later).
     */
    private GoalPlanner.Plan builtDirtsidePlan(GameState g, String id, java.util.function.Predicate<GameState> done) {
        if (planner.context() == null) return null;
        long t0 = System.currentTimeMillis();
        Simulator s = new Simulator(g, pi, params);
        s.setDecider(pv -> outOfTurn.decide(s.state(), pi, pv, this, new ArrayList<>()));
        com.hf4all.game.bot.goals.GwPlanBuilder.Sim adapter = new com.hf4all.game.bot.goals.GwPlanBuilder.Sim() {
            public GameOps ops() { return s; }
            public String run(MacroAction a) { // a refused step leaves the simulation as it was: the next candidate is tried from the same position
                Simulator.Snapshot snap = s.snapshot();
                String why = dryRun(s, pi, List.of(a));
                if (why != null) s.restore(snap);
                return why;
            }
            public boolean nextTurn() {
                try { s.endTurn(); turnStart(s); return s.state().current == pi && s.state().gameOver == null; }
                catch (RuntimeException e) { return false; }
            }
        };
        int horizon = Math.min(horizonOf(id), params.dirtside.pathTripTurns);
        List<List<MacroAction>> turns;
        try {
            List<Goal> mine = com.hf4all.game.bot.goals.ProjectDefs.goalsOf(id, goals);
            planner.begin(mine);
            turns = com.hf4all.game.bot.goals.DirtsidePath.build(pi, adapter, st -> planner.proposalsFor(st, pi, mine, com.hf4all.game.bot.goals.DirtsideBernalGoal.ID), done, horizon);
        } catch (RuntimeException e) {
            log.note(g, pi, "project " + id + ": the builder threw " + e);
            return null;
        }
        if (turns == null) { log.note(g, pi, "project " + id + ": no built plan to its end within " + horizon + " Turns (" + (System.currentTimeMillis() - t0) + " ms)"); return null; }
        List<GoalPlanner.TurnPlan> tps = new ArrayList<>();
        int year = g.year;
        for (List<MacroAction> t : turns) {
            List<GoalPlanner.Scored> sc = new ArrayList<>();
            for (MacroAction a : t) sc.add(new GoalPlanner.Scored(a, 0, java.util.Map.of()));
            tps.add(new GoalPlanner.TurnPlan(year++, sc, List.of(), null));
        }
        return new GoalPlanner.Plan(tps, java.util.Map.of(), java.util.Map.of(), List.of(), System.currentTimeMillis() - t0, GoalPlanner.PROJECT_DONE,
                Simulator.visibleTops(g), new java.util.TreeSet<>(), "built from the second Bernal's asks");
    }

    /** FW-12: the GW project's plan built by GwPlanBuilder on a simulator, or null when it does not reach {@code done} within the horizon. */
    private List<List<MacroAction>> builtGwTurns(com.hf4all.game.bot.goals.GwRocketGoal gw, GameState g, String id, java.util.function.Predicate<GameState> done, boolean preload) {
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
        try {
            return com.hf4all.game.bot.goals.GwPlanBuilder.build(gw, pi, planner.context(), params, adapter, done, horizonOf(id), preload, "tw".equals(id));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** FW-35: the timing note of a GW plan built to a support deck's cycle - its end is the cycle, then it is planned anew (as a dice step). */
    static final String BUILT_TO_CYCLE = "built from the GW model (to a support deck cycle)";

    private GoalPlanner.Plan builtGwPlan(GameState g, String id, java.util.function.Predicate<GameState> done) {
        com.hf4all.game.bot.goals.GwRocketGoal gw = null;
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.GwRocketGoal w) gw = w;
        if (gw == null || planner.context() == null) return null;
        long t0 = System.currentTimeMillis();
        List<List<MacroAction>> turns = builtGwTurns(gw, g, id, done, false);
        // FW-33: none - again with the GW's supports taken aboard before the Rocket fetches it from an Outpost
        if (turns == null && !"tw".equals(id)) turns = builtGwTurns(gw, g, id, done, true);
        if (turns == null) return null;
        List<GoalPlanner.TurnPlan> tps = new ArrayList<>();
        int year = g.year;
        for (List<MacroAction> t : turns) {
            List<GoalPlanner.Scored> sc = new ArrayList<>();
            for (MacroAction a : t) sc.add(new GoalPlanner.Scored(a, 0, java.util.Map.of()));
            tps.add(new GoalPlanner.TurnPlan(year++, sc, List.of(), null));
        }
        List<MacroAction> last = turns.isEmpty() ? List.of() : turns.get(turns.size() - 1);
        boolean cycled = !last.isEmpty() && last.get(last.size() - 1).label().startsWith(com.hf4all.game.bot.goals.GwPlanBuilder.CYCLED);
        return new GoalPlanner.Plan(tps, java.util.Map.of(), java.util.Map.of(), List.of(), System.currentTimeMillis() - t0, GoalPlanner.PROJECT_DONE,
                Simulator.visibleTops(g), new java.util.TreeSet<>(), cycled ? BUILT_TO_CYCLE : "built from the GW model");
    }

    /** GT-04: is the built plan tried for contract {@code r} ({@code contractPlans.built}; with {@code builtTwOnly} only one that lifts the bar on our TW)? */
    private boolean builtFor(GameState g, com.hf4all.game.model.ContractRec r) {
        BotParams.ContractPlans cp = params.contractPlans;
        if (!cp.built || r == null) return false;
        return !cp.builtTwOnly || com.hf4all.game.bot.goals.ContractGoal.twUnlock(g, pi, r.id, r.side, params) > 0;
    }

    /** GT-04: the contract project's plan built by ContractPlanBuilder on a simulator from {@code g}, or null when it does not reach {@code done} within {@code horizon} Turns. */
    private GoalPlanner.Plan builtContractPlan(GameState g, java.util.function.Predicate<GameState> done, int horizon) {
        com.hf4all.game.bot.goals.GwRocketGoal gw = null;
        com.hf4all.game.bot.goals.ContractGoal cg = null;
        for (Goal x : goals) {
            if (x instanceof com.hf4all.game.bot.goals.GwRocketGoal w) gw = w;
            if (x instanceof com.hf4all.game.bot.goals.ContractGoal c) cg = c;
        }
        if (gw == null || cg == null || planner.context() == null) return null;
        // the Rocket of an Operational GW with an iso Factory of ours: with no trip as it is, again with 3, then 6 isotope FTs taken on first
        com.hf4all.game.model.Stack r = g.players.get(pi).stacks.rocket;
        boolean iso = r != null && "rocket".equals(com.hf4all.game.bot.goals.GwRocketGoal.gwStack(g, pi)) && com.hf4all.game.bot.goals.GwRocketGoal.operational(g, pi)
                && !FuelPump.freeGw(r) && g.players.get(pi).isoStd != null;
        int[] isoTries = !params.contractPlans.builtTwOnly ? new int[] {0, 3} : new int[] {0, 3, 6};
        for (int first : iso ? isoTries : new int[] {0}) {
            com.hf4all.game.bot.goals.ContractPlanBuilder.Diag diag = new com.hf4all.game.bot.goals.ContractPlanBuilder.Diag();
            diag.spare = com.hf4all.game.bot.goals.ContractPlanBuilder.RETURN_SPARE; // the way back's fuel first; without it when that Rocket does not fly the route
            GoalPlanner.Plan p = builtContractPlan(g, done, horizon, gw, cg, first, diag);
            if (p == null && !diag.hopeless) {
                diag = new com.hf4all.game.bot.goals.ContractPlanBuilder.Diag();
                p = builtContractPlan(g, done, horizon, gw, cg, first, diag);
            }
            // a plan that leaves the Rocket with no way home from where the contract ends is none (r5-s73047 P0 Y59-Y62: dry at Icarus)
            if (p != null && !contractStrands(g, p)) return p;
            if (p != null) { log.note(g, pi, "project contract: a built plan of " + p.turns().size() + " Turns leaves the Rocket with no way home - not taken"); diag.fuelShort = true; }
            if (diag.hopeless || !diag.fuelShort) return null; // more isotopes open nothing
        }
        return null;
    }

    private GoalPlanner.Plan builtContractPlan(GameState g, java.util.function.Predicate<GameState> done, int horizon, com.hf4all.game.bot.goals.GwRocketGoal gw,
                                               com.hf4all.game.bot.goals.ContractGoal cg, int isoFirst, com.hf4all.game.bot.goals.ContractPlanBuilder.Diag diag) {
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
            gw.begin(planner.context());
            cg.begin(planner.context());
            turns = com.hf4all.game.bot.goals.ContractPlanBuilder.build(cg, gw, pi, planner.context(), params, adapter, done, horizon, isoFirst, diag);
        } catch (RuntimeException e) {
            log.note(g, pi, "project contract: the builder threw " + e);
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
        return new GoalPlanner.Plan(tps, java.util.Map.of(), java.util.Map.of(), new ArrayList<>(s.risks()), System.currentTimeMillis() - t0, GoalPlanner.PROJECT_DONE,
                Simulator.visibleTops(g), new java.util.TreeSet<>(), "built from the contract" + (isoFirst > 0 ? " (" + isoFirst + " isotope FTs first)" : ""));
    }

    /**
     * GT-04: contract plan {@code p}, played to its end, leaves our Rocket away from the Bank and from every Factory of ours, where it
     * cannot refuel, with no route to the Bank on the fuel it has then. False when the plan does not play (the build validated it) or there is no Rocket.
     */
    private boolean contractStrands(GameState g, GoalPlanner.Plan p) {
        GameState end = endState(g, p);
        if (end == null) return false;
        Player ep = end.players.get(pi);
        com.hf4all.game.model.Stack r = ep.stacks.rocket;
        if (r == null || r.cards.isEmpty() || com.hf4all.game.engine.StateOps.atBank(ep, r.node)) return false;
        com.hf4all.game.model.Site st = end.sites.get(r.node);
        if (st != null && st.factory && st.claim != null && st.claim == pi) return false; // it refuels there
        try {
            GameState mine = end.current == pi ? end : Sim.asCurrent(end, pi);
            GameState next = Sim.copy(mine);
            if (next.turn != null) next.turn.op = null; // a refuel there is next Turn's Operation
            if (com.hf4all.game.bot.goals.RocketKit.bestRefuel(next, pi, "rocket") != null) return false; // it refuels where it stands (an ISRU refuel on a Site)
            com.hf4all.game.bot.goals.RocketKit.Ship ship = com.hf4all.game.bot.goals.RocketKit.shipOf(mine, pi, "rocket", planner.context());
            return ship == null || com.hf4all.game.bot.goals.RocketKit.returnToBank(mine, pi, planner.context(), ship, 0) == null;
        } catch (RuntimeException e) {
            return true;
        }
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
                if (sk == null && sureDuplicate(g, s1, pk)) break; // OT-21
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

    /**
     * OT-21 ({@code projects.commit.etaKeepsNewType}): the plan with no prospect {@code pk} builds a type of ours while the first plan prospects
     * {@code s1}, of a type we lack, and our Factories have fewer than factoryNetwork.fewTypes types - not weighed (logged).
     */
    private boolean sureDuplicate(GameState g, String s1, GoalPlanner.Plan pk) {
        if (!params.projects.commit.etaKeepsNewType) return false;
        String nk = factoryNode(g, pk);
        if (!sureDuplicate(g, pi, s1, nk, params)) return false;
        var map = com.hf4all.game.data.GameData.get().map;
        log.note(g, pi, "project factory: the plan with no prospect builds on " + map.name(nk) + " (" + map.node(nk).spec + "), a type of ours - not weighed against "
                + map.name(s1) + " (" + map.node(s1).spec + ")");
        return true;
    }

    /**
     * OT-21: is a Factory on {@code nk} a type of ours while {@code s1} is of a type we lack, our Factories fewer than factoryNetwork.fewTypes types
     * (the flag on), and (OT-21b) the Claim chance at {@code s1} at least projects.commit.etaKeepsMinChance?
     */
    static boolean sureDuplicate(GameState g, int me, String s1, String nk, BotParams params) {
        if (!params.projects.commit.etaKeepsNewType || s1 == null || nk == null) return false;
        var map = com.hf4all.game.data.GameData.get().map;
        String t1 = map.node(s1) == null ? null : map.node(s1).spec, tk = map.node(nk) == null ? null : map.node(nk).spec;
        if (t1 == null || tk == null || t1.equals(tk)) return false;
        java.util.Set<String> owned = ownedTypes(g, me);
        return owned.size() < params.factoryNetwork.fewTypes && !owned.contains(t1) && owned.contains(tk)
                && com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, me, s1) >= params.projects.commit.etaKeepsMinChance - 1e-9; // OT-21b
    }

    /** SQ-03: the Turns a Factory of type {@code st} costs against the type plan's {@code pt} (projects.commit.typeTurns a point short). */
    private double typePenalty(com.hf4all.game.bot.goals.FactoryNetworkGoal net, GameState g, String pt, String st) {
        return params.projects.commit.typeTurns * net.firstSiteShare(g, pi) * Math.max(0, net.typeScore(g, pi, pt) - net.typeScore(g, pi, st)); // OT-05: the first Factory's type weighs less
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
        double slack = Math.max(0, params.projects.commit.typeSlack);
        // OT-15b: a first plan to a type we own gives the type plan's Site the slack a type we lack has (x2-s43147 P0 Y62: Hertha, M, E 14.0 vs
        // Ceres, C, E 6.0 "too far" under typeSlack 6; OT-15's own plan went to Phaethon, H, and stranded the Rocket - a third C Factory came)
        if (newTypeSlack(g, nk) > slack && com.hf4all.game.bot.goals.FactoryNetworkGoal.ownsFactory(g, pi, map.node(n1).spec) != null) slack = newTypeSlack(g, nk);
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.FactoryNetworkGoal n) slack *= n.firstSiteShare(g, pi); // OT-05: the first Factory's type weighs less
        boolean dome = params.projects.commit.typeSlackGwDome > 0 && want.equals(gwDomeType(g)); // GT-17: the Factory that brings the TW
        if (dome) slack += params.projects.commit.typeSlackGwDome;
        boolean take = ek <= e1 + slack;
        // FW-18b: never a type that strands the Rocket the first plan keeps. g110 P0 (FW-18 round, Y57): Titan: Ontario Lacus (D, E 5.0) over
        // Lutetia (M, 8.5); the solar Re Solar Moth landed there with no fuel and no lift-off at Saturn, written off Y64 - no ship for the
        // GW its Factory would make (the D card came Y69).
        String strands = null;
        if (take && strandedAtEnd(g, pk) && !strandedAtEnd(g, first)) { take = false; strands = "the Rocket stranded at its end, the first kept"; }
        if (take && breaksGw(g, pk)) { take = false; strands = "our Operational GW not Operational at its end, the first kept"; }
        // OT-05: the first Factory never leaves a sure Site for a Size Roll (the a1 probe of seed 60918 P0, Y24: Comet Encke, V, p 0.17, E 13.2
        // against Mars: north pole, C, sure, E 14.0 - a 14-Turn rollout padded with Fundraises - taken, missed, the Factory 13 years later)
        if (take) for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.FactoryNetworkGoal n && n.firstFactorySure(g, pi)
                && com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, pi, nk) < com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, pi, n1) - 1e-9) {
            take = false;
            strands = "the first Factory keeps the surer Site";
        }
        log.note(g, pi, String.format(java.util.Locale.ROOT, "project %s: the type plan's %s - %s (%s) E %.1f vs %s (%s) E %.1f: %s%s", id, want, map.name(nk), want, ek,
                map.name(n1), map.node(n1).spec, e1, strands != null ? strands : take ? "the type plan's Site taken" : "too far, the first kept", dome ? " (our GW's dome, slack " + slack + ")" : ""));
        return take ? pk : first;
    }

    /**
     * GT-17: the spectral type of our GW's dome - the GW card in space on its Black-Side - while no Factory of ours is of it; null when none
     * or when such a Factory stands.
     */
    private String gwDomeType(GameState g) {
        com.hf4all.game.model.CardInst c = com.hf4all.game.bot.goals.GwRocketGoal.gwCard(g, pi);
        com.hf4all.game.data.CardDb.Dome dome = c == null ? null : com.hf4all.game.engine.Promotion.domeOf(c);
        if (dome == null || !"spectral".equals(dome.k) || dome.spec == null) return null;
        var map = com.hf4all.game.data.GameData.get().map;
        for (var e : g.sites.entrySet()) {
            com.hf4all.game.model.Site s = e.getValue();
            if (s != null && s.factory && s.claim != null && s.claim == pi && map.node(e.getKey()) != null && dome.spec.equals(map.node(e.getKey()).spec)) return null;
        }
        return dome.spec;
    }

    /**
     * OT-15 ({@code projects.commit.newTypeSlack}, the hub's bug of 2026-11-18): a Factory plan to a type we own yields to a plan to any type we
     * lack when its expected Turns are at most newTypeSlack more (the Bust chance weighed as in {@link #byExpectedEta}), after the type plan's
     * own type found no plan or was too far ({@link #byTypePlan}). Joint round j2: 18 of 51 Factories repeated a type of the seat, 26 of 51
     * were C - "no plan to a S Site within the horizon; Mars: north pole (C) kept" (j2-s91978 P0 Y45, its Factories C C C C D).
     */
    private GoalPlanner.Plan byNewType(GameState g, String id, GoalPlanner.Plan first, java.util.function.Predicate<GameState> done) {
        String n1 = factoryNode(g, first);
        var map = com.hf4all.game.data.GameData.get().map;
        if (n1 == null || map.node(n1) == null || map.node(n1).spec == null) return first;
        String t1 = map.node(n1).spec;
        if (com.hf4all.game.bot.goals.FactoryNetworkGoal.ownsFactory(g, pi, t1) == null) return first; // a type we lack already
        java.util.Set<String> owned = ownedTypes(g, pi);
        java.util.Set<String> other = ownedTypeSites(g, pi);
        GoalPlanner.Plan pk;
        try {
            com.hf4all.game.bot.goals.FactoryNetworkGoal.EXCLUDED.set(other);
            planner.clearMemo();
            int horizon = params.projects.commit.newTypeHorizon > 0 ? params.projects.commit.newTypeHorizon : horizonOf(id); // OT-15b
            pk = planner.planProject(g, pi, com.hf4all.game.bot.goals.ProjectDefs.goalsOf(id, goals), com.hf4all.game.bot.goals.ProjectDefs.strategic(id), horizon, done);
        } finally {
            com.hf4all.game.bot.goals.FactoryNetworkGoal.EXCLUDED.remove();
            planner.clearMemo();
        }
        String nk = !GoalPlanner.PROJECT_DONE.equals(pk.stopped()) || pk.turns().isEmpty() ? null : factoryNode(g, pk);
        String tk = nk == null || map.node(nk) == null ? null : map.node(nk).spec;
        if (tk == null || owned.contains(tk)) {
            log.note(g, pi, "project " + id + ": " + map.name(n1) + " (" + t1 + ") is a type of ours - no plan to a type we lack within the horizon; kept");
            return first;
        }
        double e1 = expectedTurns(g, first, n1), ek = expectedTurns(g, pk, nk);
        boolean take = ek <= e1 + newTypeSlack(g, nk);
        String why = null;
        if (take && strandedAtEnd(g, pk) && !strandedAtEnd(g, first)) { take = false; why = "the Rocket stranded at its end, the first kept"; }
        if (take && breaksGw(g, pk)) { take = false; why = "our Operational GW not Operational at its end, the first kept"; }
        log.note(g, pi, String.format(java.util.Locale.ROOT, "project %s: %s (%s) is a type of ours - %s (%s) E %.1f vs E %.1f: %s", id, map.name(n1), t1, map.name(nk), tk, ek, e1,
                why != null ? why : take ? "the new type's Site taken" : "too far, the first kept"));
        return take ? pk : first;
    }

    /**
     * OT-15 / OT-16: the slack a plan to a type we lack has over a first plan to a type we own - newTypeSlack, or fewTypesSlack while our
     * Factories have fewer than factoryNetwork.fewTypes types (the user's rule of 2026-11-19), the larger; -1 when both are off.
     */
    private int newTypeSlack(GameState g) {
        int s = params.projects.commit.newTypeSlack;
        if (params.projects.commit.fewTypesSlack > s && com.hf4all.game.bot.goals.FactoryNetworkGoal.ownedTypes(g, pi) < params.factoryNetwork.fewTypes) s = params.projects.commit.fewTypesSlack;
        return s;
    }

    /**
     * OT-18 ({@code factoryNetwork.fewTypesByChance}): {@link #newTypeSlack(GameState)} for the plan whose Factory is made at {@code nk},
     * times that Site's claim chance - a sure Site has the whole slack, a comet at p 0.17 a sixth of it (z1-s57778 P1 Y42-Y51).
     */
    private double newTypeSlack(GameState g, String nk) {
        int s = newTypeSlack(g);
        if (s <= 0 || !params.factoryNetwork.fewTypesByChance) return s;
        return s * com.hf4all.game.bot.goals.FactoryNetworkGoal.claimChanceAt(g, pi, nk);
    }

    /** OT-15: the spectral types of our Factories. */
    static java.util.Set<String> ownedTypes(GameState g, int me) {
        java.util.Set<String> owned = new java.util.HashSet<>();
        for (String t : com.hf4all.game.bot.goals.TypePlan.TYPES) if (com.hf4all.game.bot.goals.FactoryNetworkGoal.ownsFactory(g, me, t) != null) owned.add(t);
        return owned;
    }

    /** OT-15: the Sites left out of the plan to a type we lack - every Site of a type of ours (or of no type). */
    static java.util.Set<String> ownedTypeSites(GameState g, int me) {
        java.util.Set<String> owned = ownedTypes(g, me), out = new java.util.HashSet<>();
        for (var nd : com.hf4all.game.data.GameData.get().map.nodes().values()) if (nd.isSite() && (nd.spec == null || owned.contains(nd.spec))) out.add(nd.id);
        return out;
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

    /**
     * GT-13 ({@code projects.gw.beltGuard} with {@code planner.rocketBeltRisk}): the first roll of plan {@code p} that may take a card our
     * Operational GW / TW needs - the GW itself or a card without which it lacks more ({@code GwRocketGoal.lack}) - with at least beltGuard
     * probability, as "label p=..: card"; null when none (or off).
     */
    private String rollTakesGw(GameState g, GoalPlanner.Plan p) {
        double limit = params.projects.gw.beltGuard;
        if (limit <= 0 || !params.planner.rocketBeltRisk || p.risks() == null) return null;
        return com.hf4all.game.bot.goals.GwRocketGoal.beltTakes(g, pi, p.risks(), 0, limit);
    }

    /** GT-03: for the log - where our GW stands at the end of plan {@code p} and what it lacks there. */
    private String gwAtEnd(GameState g, GoalPlanner.Plan p) {
        GameState end = endState(g, p);
        if (end == null) return "the plan does not play";
        String key = com.hf4all.game.bot.goals.GwRocketGoal.gwStack(end, pi);
        if (key == null) return "the GW is in no stack at its end";
        com.hf4all.game.model.Stack s = end.players.get(pi).stacks.get(key);
        StringBuilder b = new StringBuilder("at its end the GW in the " + key + " at " + s.node + " with [");
        for (com.hf4all.game.model.CardInst c : s.cards) if (c.crew == null) b.append(com.hf4all.game.engine.Cards.stats(c).name).append(", ");
        return b + "] lacks " + com.hf4all.game.bot.goals.GwRocketGoal.lack(s.cards, com.hf4all.game.data.GameData.get().map.zoneOf(s.node));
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

    /** SU-04: the ship-trip's horizon - at most {@code goodRocket.upKitWaitTurns} while the factory kit waits on the map for the Rocket. */
    private int shipTripHorizon(GameState g, String id, com.hf4all.game.bot.goals.RocketPickupGoal pk) {
        int h = horizonOf(id), k = params.goodRocket.upKitWaitTurns;
        if (k > 0 && pk.kitWaits(g, pi)) h = Math.min(h, k);
        return h;
    }

    /** FW-09: the Turns project {@code id} may take (the second Bernal's whole way is longer). */
    private int horizonOf(String id) {
        if ("contract".equals(id)) return params.contractPlans.horizon;
        if (!params.contractPlans.builtTwOnly && ("tw".equals(id) || (id.startsWith("gw") && !"gw-card".equals(id))))
            return Math.max(14, params.projects.commit.horizon);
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
    private void turnStart(Simulator sim) {
        FreeActions.glitchRepairs(sim);
        FreeActions.freeProspects(sim);
        FreeActions.isotopeFuel(sim);
        FreeActions.isotopeRefuel(sim, params);
        if (freePromotions) {
            FreeActions.gloryPickup(sim);
            FreeActions.freePromotions(sim);
        }
        if (sim.state().pending != null) sim.resolvePending();
    }

    /**
     * The other goals' actions for the part of the committed Turn {@code committed} leaves: the free planner's first Turn from the
     * position after it, each action kept only when the plan's later Turns still validate after it and the plan still reaches its end.
     */
    /** FW-26: the decision's next candidates a left-out choice of the filler gives way to (each costs a dry run of the plan's rest). */
    private static final int FILLER_ALTERNATIVES = 3;

    private List<MacroAction> filler(GameState g, List<MacroAction> committed) {
        Simulator sim = new Simulator(g, pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        if (dryRun(sim, pi, committed) != null) return List.of();
        GoalPlanner.Plan fp = planner.plan(sim.state(), pi, goals, lastGoal, 1); // FW-31: its first Turn only
        if (fp.turns().isEmpty()) return List.of();
        List<MacroAction> out = new ArrayList<>();
        GameState at = sim.state();
        GoalPlanner.TurnPlan first = fp.turns().get(0);
        for (int k = 0; k < first.actions().size(); k++) {
            // FW-26: a choice the plan's rest shuts out gives way to the decision's next candidate still better than "nothing" - before, the
            // Operation was lost with it. g114 P0 (FW-24 round, Y45-Y46): 8 patents in the Hand, our GW on the deck top 4 sales away; the boost
            // of two spare cards left out (a card of the plan's kit boost) and no Operation in two Turns, the sale next in line never tried.
            GoalPlanner.Scored chosen = first.actions().get(k);
            List<GoalPlanner.Scored> tries = new ArrayList<>(List.of(chosen));
            if (k < first.decisions().size()) {
                List<GoalPlanner.Scored> cs = first.decisions().get(k).candidates();
                int at0 = cs.indexOf(chosen);
                for (int j = at0 < 0 ? 0 : at0 + 1; j < cs.size() && tries.size() < 1 + FILLER_ALTERNATIVES; j++) {
                    GoalPlanner.Scored c = cs.get(j);
                    if (c.action().isNothing() || c.score() == Double.NEGATIVE_INFINITY) break; // worse than waiting
                    if (c.action().label().equals(chosen.action().label())) continue;
                    if (first.actions().subList(k + 1, first.actions().size()).stream().anyMatch(s -> s.action().label().equals(c.action().label()))) continue; // a later decision's own
                    tries.add(c);
                }
            }
            for (int j = 0; j < tries.size(); j++) {
                GoalPlanner.Scored sc = tries.get(j);
                MacroAction a = sc.action();
                if (out.stream().anyMatch(o -> o.label().equals(a.label()))) continue;
                Simulator trial = new Simulator(at, pi, params);
                trial.setDecider(pv -> outOfTurn.decide(trial.state(), pi, pv, this, new ArrayList<>()));
                String why = dryRun(trial, pi, List.of(a));
                if (why == null) why = restInvalid(trial.state());
                if (why != null) { log.note(g, pi, "project " + project.id + ": " + a.label() + " left out (" + why + ")"); continue; }
                if (j > 0) log.note(g, pi, "project " + project.id + ": " + a.label() + " instead (the decision's next candidate)");
                out.add(a);
                scoredOf.put(a, sc);
                at = trial.state();
                break;
            }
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
        GoalPlanner.Plan fp = planner.plan(g, pi, goals, lastGoal, 1); // FW-31: its first Turn only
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

    /** What a planned card adds to its value for Budget Cuts ({@code hand.cutsKeepPlanned}): above any card value. */
    static final double CUT_KEEP = 1000;

    /**
     * Budget Cuts (K2f) with {@code hand.cutsKeepPlanned}: a card of our plans ({@link #planned}) is worth {@link #CUT_KEEP} more, so the cut
     * takes the least valued card outside them first. h3-s96047 P0 Y28: every card of the Hand valued 0.00, the first one went - Ablative Plate,
     * the cruise-engine's target ship "Ablative Plate in the Hand + D-D Fusion Magneto-Inertial at depth 1 of the reactor deck".
     */
    @Override public double budgetCutValue(GameState g, String cardId) {
        double v = cardValue(g, cardId);
        return params.hand.cutsKeepPlanned && planned(g, cardId) ? CUT_KEEP + v : v;
    }

    /**
     * A Hand card of our plans: of the ship a rocket goal pursues, of the factory kit, of the Home Bernal's kit, or - with the Home Bernal
     * anchored and a Factory of ours - one our GW needs (the user's rule, 2026-11-18).
     */
    boolean planned(GameState g, String cardId) {
        if (Contracts.isContract(cardId)) return false;
        boolean gwTime = com.hf4all.game.engine.BernalStack.hasHome(g.players.get(pi)) && com.hf4all.game.bot.goals.FactoryNetworkGoal.factories(g, pi) > 0;
        for (Goal x : goals) {
            if (x instanceof com.hf4all.game.bot.goals.GoodRocketGoal r && r.planned(g, pi, cardId)) return true;
            if ((x instanceof com.hf4all.game.bot.goals.HomeBernalGoal || x instanceof com.hf4all.game.bot.goals.FactoryNetworkGoal) && x.cardValue(g, pi, cardId) > 0) return true;
            if (gwTime && x instanceof com.hf4all.game.bot.goals.GwRocketGoal && x.cardValue(g, pi, cardId) > 0) return true;
        }
        return false;
    }

    @Override public boolean wantsCard(GameState g, String cardId, String deck) { return cardValue(g, cardId) > 0; }

    /** Change 177: the Aquas no goal asked for at the last plan ({@link com.hf4all.game.bot.goals.leaf.AquasLeaf#free}). */
    @Override public int freeAquas(GameState g, int seat) {
        return com.hf4all.game.bot.goals.leaf.AquasLeaf.free(g, seat, planner.context(), null);
    }

    @Override public String wantedIdeology(GameState g) { return Politics.factionIdeology(g.players.get(pi)); }

    @Override public boolean timepieceBusy(GameState g, int seat) { return g.contracts != null && g.players.get(seat).contract != null; }

    @Override public ContractEvaluator.Eval contractEval(GameState g, String cardId, String side, int maxYears) {
        if (params.contractPlans.enabled) return contractValue(g, cardId, side, maxYears);
        return evaluator.evaluate(g, pi, cardId, side, maxYears, 0, 0);
    }

    /* ---------------------------------------------------------------- CT-01: contracts as plans */

    /** A contract valued inside a simulation (the planner's decider): never planned again there (no nested plans). */
    private static final ThreadLocal<Boolean> VALUING = ThreadLocal.withInitial(() -> false);
    /** The contracts valued in this position (year, card, side, years), so the auction's bid rounds do not plan again. */
    private final java.util.Map<String, ContractEvaluator.Eval> valued = new java.util.HashMap<>();
    /** The year and fundraise of the last own auction tried (one try per Fundraise). */
    private String openedAt;
    /** CT-03: a contract may be planned now (a real decision, the Turn's offer, the own auction), never from a simulation's decider. */
    boolean valuingAllowed;
    /** CT-07: the year of our last Proposal Review (a Fundraise only for a review at most every contractPlans.reviewEveryYears). */
    private Integer lastReview;
    /** The cards found worth nothing and the year (not planned again for contractPlans.revalueYears). */
    private final java.util.Map<String, ContractEvaluator.Eval> valuedNo = new java.util.HashMap<>();
    private final java.util.Map<String, Integer> valuedNoYear = new java.util.HashMap<>();

    /**
     * CT-03: the best top card of the decks we may choose under the Law in force, valued at the start of the real Turn and handed to the
     * standing leaf {@code contract-open} (a Fundraise to open its auction is worth the plan's value).
     */
    private void offerContract(GameState g) {
        com.hf4all.game.bot.goals.leaf.ContractOpenLeaf leaf = null;
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.leaf.ContractOpenLeaf l) leaf = l;
        if (leaf == null) return;
        leaf.offer(null);
        BotParams.ContractPlans cp = params.contractPlans;
        Player p = g.players.get(pi);
        if (!cp.enabled || cp.never || !cp.open || g.contracts == null || p.contract != null || g.anarchy || g.war != null || g.pending != null) return;
        if (System.getProperty("bot.contractProbe") != null) probeContracts(g); // a debug run: every card of every deck (or the ids listed) valued as if it were on top
        if (homeBernalFirst(g) && !params.opening.contractLoan) return; // OT-01: no offer and no Proposal Review before the Home Bernal
        List<String> order = new ArrayList<>(Contracts.PAIRS);
        order.add(Contracts.EXODUS);
        com.hf4all.game.bot.goals.leaf.ContractOpenLeaf.Offer best = null;
        valuingAllowed = true;
        try {
            for (String deck : order) {
                List<String> d = g.contracts.decks.get(deck);
                if (d == null || d.isEmpty() || Contracts.deckBlock(g, p, deck) != null) continue;
                String top = d.get(0), side = Contracts.deckSide(g, deck, top);
                if (Boolean.TRUE.equals(Contracts.side(top, side).human) && Contracts.holdsChit(g, pi)) continue;
                ContractEvaluator.Eval ev = contractValue(g, top, side, Contracts.startBid(g));
                if (ev.ok() && (best == null || ev.utility() > best.value()))
                    best = new com.hf4all.game.bot.goals.leaf.ContractOpenLeaf.Offer(g.year, deck, top, side, ev.name(), ev.utility());
            }
        } finally {
            valuingAllowed = false;
        }
        // GT-06: while Module 4 bars our TW the decks are reviewed more often (reviewEveryYearsTw)
        int every = cp.reviewEveryYearsTw > 0 && cp.twUnlockVp > 0 && com.hf4all.game.bot.goals.GwRocketGoal.gwStack(g, pi) != null && com.hf4all.game.bot.goals.GwProject.twBar(g, pi) != null
                ? cp.reviewEveryYearsTw : cp.reviewEveryYears;
        if (best == null && cp.review && !homeBernalFirst(g) && (lastReview == null || g.year - lastReview >= every)) best = reviewOffer(g, p);
        leaf.offer(best);
        if (best != null) log.note(g, pi, "contract offer: " + best.name() + String.format(java.util.Locale.ROOT, " (%s deck) worth %.2f VP: a Fundraise opens its auction", best.deck(), best.value()));
    }

    /**
     * A debug run ({@code -Dbot.contractProbe=true}, ResumeGame for a year): every card of every contract deck planned as if we had won it now,
     * on the side its deck shows - which contracts the plan framework can fulfil from this position at all (the deck's Law block ignored).
     */
    private void probeContracts(GameState g) {
        List<String> order = new ArrayList<>(Contracts.PAIRS);
        order.add(Contracts.EXODUS);
        for (String deck : order) {
            List<String> d = g.contracts.decks.get(deck);
            if (d == null) continue;
            String only = System.getProperty("bot.contractProbe");
            for (String id : new ArrayList<>(d)) {
                if (!"true".equals(only) && !java.util.Arrays.asList(only.split(",")).contains(id)) continue;
                String side = Contracts.deckSide(g, deck, id);
                ContractEvaluator.Eval ev = contractPlanValue(g, id, side, Contracts.startBid(g));
                log.note(g, pi, "contract probe " + deck + " " + id + " (" + side + "): " + ev.summary() + " | dest: " + Contracts.side(id, side).dest
                        + " | block " + Contracts.deckBlock(g, g.players.get(pi), deck));
            }
        }
    }

    /**
     * OT-01 (opening-tempo): no contract before the Home Bernal is anchored ({@code opening.contractAfterHome}, Module 2 games). Rounds m1 + m2:
     * 10 of 24 seats took Hexapod Explorer / Mosquito in Y3-Y8 (advance 8-9) and at once paid its boost (3) and 15 tanks for the Crew's trip to
     * Luna - the Aquas the Bernal's boost waited for (m1-s47360 P0 Y4: 18 Aquas against a bundle of 14 + 4, Y8: 1 Aqua; the Home anchored in
     * Y23). Those seats anchored in Y26 on average, the 14 others in Y18.
     */
    private boolean homeBernalFirst(GameState g) {
        if (!com.hf4all.game.engine.StateOps.hasModule(g, "m2")) return false;
        if (params.opening.contractAfterHome && !com.hf4all.game.engine.BernalStack.hasHome(g.players.get(pi))) return true;
        // the first Factory too (opening.contractAfterFactory): after the anchoring the kit's boost (double to the Home Bernal) and its tanks are
        // 18-23 Aquas at 2 a Turn; the a1 probe of seed 47360 P1 took Hexapod Explorer in Y15 (Home Y12), paid 5 + 12 for it by Y20 and
        // boosted its kit in Y26, seed 60918 P1 paid 23 Aquas in Y24 with its refinery still to research.
        return params.opening.contractAfterFactory && com.hf4all.game.bot.goals.NextFactory.factories(g, pi) == 0;
    }

    /** OT-01: the Turns the Home Bernal takes before a contract won for its advance is flown (the boost, the flight, the anchoring, a Turn of slack). */
    static final int HOME_TURNS = 5;
    /** OT-01: the Aquas the Bernal's bundle may still be short of after the advance (the Fundraise that opens the auction, a sale: two Turns at most). */
    static final int LOAN_SLACK = 4;

    /**
     * OT-01 ({@code opening.contractLoan}): before the Home Bernal a contract is taken only as a loan with a concrete plan - the Bernal's bundle
     * is whole in the Hand, short of its boost and tanks, and the advance pays for them (the boost next Turn, the Home 2-3 Turns later). The
     * contract's own plan (valued as ever on the position as if won) is flown after the anchoring ({@code ContractGoal.waitsForHome}); its bid
     * keeps {@link #HOME_TURNS} years for the Bernal. m1-s47360 P0 Y4: 18 Aquas with the advance against a bundle of 14 + 4.
     */
    private boolean loanForTheBernal(GameState g, String id, String side) {
        if (!params.opening.contractLoan || com.hf4all.game.engine.BernalStack.hasHome(g.players.get(pi))) return false;
        int adv = Contracts.side(id, side).adv;
        for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.HomeBernalGoal hb) {
            int shortBy = hb.moneyShort(g, pi);
            return shortBy > 0 && shortBy <= adv + LOAN_SLACK; // + the Fundraise that opens the auction and a sale or two
        }
        return false;
    }

    private static ContractEvaluator.Eval contractNo(String id, String side, String why) {
        com.hf4all.game.data.CardDb.ContractSide cs = Contracts.side(id, side);
        return new ContractEvaluator.Eval(id, side, cs.name, cs.vp, cs.adv, cs.mass == null ? 0 : cs.mass, cs.late, false, why, 0, 0, 0, 0, 0, 0, 0, -1e9, List.of(), List.of(), null, 0, 0, null);
    }

    /** Aquas a "When Fulfilling" effect gives ("Gain 20 Aquas"). */
    static int whenAquas(com.hf4all.game.data.CardDb.ContractSide cs) {
        if (cs.when == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Gain (\\d+) Aquas").matcher(cs.when);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /**
     * CT-01 (the user's rules of 2026-11-14): the contract {@code id} on {@code side} valued for a bid of at most {@code maxYears} years. The plan
     * framework plans the project {@code contract} on the position as if we had won it now (the card in the Hand, the advance paid, the timepiece at
     * {@code maxYears}); with a plan to its end in {@code T} Turns the bid may go down to {@code T + slackYears} and the plan's value is the
     * contract's VP + implantVp x new implant kinds + the advance and the When Fulfilling Aquas at our price - defaultVp x P(default) - the
     * plan's Turns at our price of a Turn. Without a plan only the loan case (b): the advance at our price - the repayment - defaultVp, which
     * never passes {@code loanMarginVp} as it stands (strict, as the user asked).
     */
    ContractEvaluator.Eval contractValue(GameState g, String id, String side, int maxYears) {
        BotParams.ContractPlans cp = params.contractPlans;
        if (cp.never) return contractNo(id, side, "contracts off");
        if (homeBernalFirst(g) && !loanForTheBernal(g, id, side)) return contractNo(id, side, "the Home Bernal and the first Factory first (opening.contractAfterHome / contractAfterFactory)");
        com.hf4all.game.model.Stack rk0 = g.players.get(pi).stacks.rocket;
        // GT-04: with the built plan the value stands for where the Rocket is - a flight earlier this Turn asks for the plan again
        String key = g.year + ":" + id + ":" + side + ":" + maxYears + (cp.built ? "@" + (rk0 == null ? "-" : rk0.node) : "");
        if (valued.size() > 64) valued.clear();
        ContractEvaluator.Eval known = valued.get(key);
        if (known != null) return known;
        for (String k : valued.keySet()) if (k.startsWith(g.year + ":" + id + ":" + side + ":") && (!cp.built || k.endsWith("@" + (rk0 == null ? "-" : rk0.node)))) { // another bid round of the same auction: the plan's Turns stand
            ContractEvaluator.Eval e = valued.get(k);
            if (e.ok() && e.turnsTotal() <= maxYears) { valued.put(key, e); return e; }
        }
        if (VALUING.get() || !valuingAllowed) return contractNo(id, side, "not valued (only a real decision plans a contract)");
        // a card found worth nothing lately is not planned again for revalueYears (the plans cost seconds each)
        // GT-04: a contract that lifts the bar on our TW is planned again where the Rocket stands elsewhere (r6-s73047 P0: Goldilocks Luna
        // Terraform found without a plan in Y56 with the Rocket at #479, not valued again in Y57 with the Rocket home, reviewed away)
        com.hf4all.game.model.Stack rk = g.players.get(pi).stacks.rocket;
        String noKey = id + ":" + side + (cp.built && com.hf4all.game.bot.goals.ContractGoal.twUnlock(g, pi, id, side, params) > 0 ? "@" + (rk == null ? "-" : rk.node) : "");
        ContractEvaluator.Eval lately = valuedNo.get(noKey);
        Integer at = valuedNoYear.get(noKey);
        if (lately != null && at != null && g.year - at < cp.revalueYears) return lately;
        ContractEvaluator.Eval out = contractPlanValue(g, id, side, maxYears);
        if (!out.ok()) { valuedNo.put(noKey, out); valuedNoYear.put(noKey, g.year); }
        valued.put(key, out);
        log.note(g, pi, "contract " + out.summary() + " (bid up to " + maxYears + " years)");
        return out;
    }

    private ContractEvaluator.Eval contractPlanValue(GameState g, String id, String side, int maxYears) {
        BotParams.ContractPlans cp = params.contractPlans;
        com.hf4all.game.data.CardDb.ContractSide cs = Contracts.side(id, side);
        Player me = g.players.get(pi);
        if (me.contract != null) return contractNo(id, side, "our timepiece is busy");
        // CT-06: the Rocket flies a factory kit - the next Factory is not broken off for a contract (its cost is no part of the contract's plan)
        if (com.hf4all.game.bot.goals.FactoryNetworkGoal.kitAboard(g, pi)) return contractNo(id, side, "the Rocket carries a factory kit");
        if (Contracts.bidBlock(g, me, id, side) != null) return contractNo(id, side, Contracts.bidBlock(g, me, id, side));
        // GT-04: Daedalus Starship Research decommissions the GW/TW it is flown with and its supports - never while a GW/TW of ours is in space
        // (r3-s73047 P0 Y66-Y71: the built plan flew the Operational Mini-Mag Orion to Comet Neujmin 1 for 2 VP and 12 Aquas)
        if ("M4N232".equals(id) && "r".equals(side) && com.hf4all.game.bot.goals.GwRocketGoal.gwStack(g, pi) != null) return contractNo(id, side, "it scraps the GW/TW it is flown with");
        GameState h = Sim.asCurrent(g, pi);
        Player hp = h.players.get(pi);
        com.hf4all.game.model.ContractRec rec = new com.hf4all.game.model.ContractRec();
        rec.id = id;
        rec.side = side;
        rec.deadline = h.year + maxYears;
        hp.contract = rec;
        hp.hand.add(id);
        hp.aquas += cs.adv;
        if (h.contracts != null) for (List<String> d : h.contracts.decks.values()) d.remove(id);
        int kinds = com.hf4all.game.bot.goals.ContractGoal.newKinds(g, pi, id, side);
        boolean thaw = Currency.frozen() == null;
        if (thaw) Currency.freeze(planner.purse(g, pi));
        GoalPlanner.Plan plan;
        long t0 = System.currentTimeMillis();
        VALUING.set(true);
        com.hf4all.game.bot.goals.ContractGoal.AS_WON.set(true); // OT-01: planned as after the Home Bernal
        try {
            planner.clearMemo();
            int hLim = Math.min(cp.horizon, maxYears);
            if (builtFor(g, rec) && !cp.builtTwOnly) {
                if (hp.stacks.rocket == null) {
                    plan = null;
                } else {
                    plan = builtContractPlan(h, com.hf4all.game.bot.goals.ContractGoal.done(h, pi), hLim);
                    if (plan != null) {
                        StringBuilder steps = new StringBuilder();
                        for (GoalPlanner.TurnPlan tp : plan.turns()) steps.append(" | ").append(labels(tp.macroActions()));
                        log.note(g, pi, "contract " + cs.name + ": built from the contract" + steps);
                    }
                }
            } else {
                plan = planner.planProject(h, pi, com.hf4all.game.bot.goals.ProjectDefs.goalsOf("contract", goals), com.hf4all.game.bot.goals.ProjectDefs.strategic("contract"),
                        hLim, com.hf4all.game.bot.goals.ContractGoal.done(h, pi));
                if (builtFor(g, rec) && (!GoalPlanner.PROJECT_DONE.equals(plan.stopped()) || plan.turns().isEmpty())) { // GT-04: built from the contract itself
                    GoalPlanner.Plan built = builtContractPlan(h, com.hf4all.game.bot.goals.ContractGoal.done(h, pi), hLim);
                    if (built != null) {
                        StringBuilder steps = new StringBuilder();
                        for (GoalPlanner.TurnPlan tp : built.turns()) steps.append(" | ").append(labels(tp.macroActions()));
                        log.note(g, pi, "contract " + cs.name + ": the search found no plan, built from the contract" + steps);
                        plan = built;
                    }
                }
            }
        } catch (RuntimeException e) {
            plan = null;
            java.io.StringWriter sw = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(sw));
            log.note(g, pi, "contract " + cs.name + ": the plan failed (" + e + ") " + sw.toString().lines().limit(8).reduce("", (a, b) -> a + " | " + b));
        } finally {
            VALUING.set(false);
            com.hf4all.game.bot.goals.ContractGoal.AS_WON.set(false);
            planner.clearMemo();
        }
        try {
            Currency c = new Currency(params);
            boolean home = com.hf4all.game.engine.BernalStack.hasHome(me);
            double advVp = c.worth(me.aquas + cs.adv, home) - c.worth(me.aquas, home);
            if (plan != null && (!GoalPlanner.PROJECT_DONE.equals(plan.stopped()) || plan.turns().isEmpty())) {
                StringBuilder steps = new StringBuilder();
                for (GoalPlanner.TurnPlan tp : plan.turns()) steps.append(" | ").append(labels(tp.macroActions()));
                for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.ContractGoal cg) { cg.begin(planner.context()); log.note(g, pi, "contract " + cs.name + " as won: " + cg.status(h, pi)); }
                log.note(g, pi, "contract " + cs.name + ": no plan (" + plan.stopped() + String.format(java.util.Locale.ROOT, ", contract distance %.2f -> %.2f)",
                        plan.initialDistances().getOrDefault("contract", -1.0), plan.finalDistances().getOrDefault("contract", -1.0)) + steps);
            }
            if (plan == null || !GoalPlanner.PROJECT_DONE.equals(plan.stopped()) || plan.turns().isEmpty()) {
                // (b): no plan - the advance is a loan repaid by the late fees (twice it if never boosted), and the default is sure
                double loan = advVp - c.fullAquas(cs.adv) - cp.defaultVp;
                String why = "no plan to its end within " + Math.min(cp.horizon, maxYears) + " Turns" + (plan == null ? "" : " (" + plan.stopped() + ", " + plan.millis() + " ms)")
                        + String.format(java.util.Locale.ROOT, "; loan value %.2f VP", loan);
                if (loan > cp.loanMarginVp) return new ContractEvaluator.Eval(id, side, cs.name, cs.vp, cs.adv, cs.mass == null ? 0 : cs.mass, cs.late, true, "loan: " + why, 0, maxYears, maxYears,
                        0, 0, 0, 0, loan, List.of(), List.of(), null, 0, 0, null);
                return contractNo(id, side, why);
            }
            int turns = plan.turns().size();
            // P(default): the plan's rolls that may fail (Hazards without FINAO, belts, flares; not the prospects - no contract needs a Claim)
            int hazards = 0;
            double pOk = 1;
            if (plan.risks() != null) for (com.hf4all.game.model.SimHooks.RiskEntry re : plan.risks())
                if (!"prospect".equals(re.what()) && re.pFail() > 0) { hazards++; pOk *= 1 - Math.min(1, re.pFail()); }
            int homeTurns = homeBernalFirst(g) && !com.hf4all.game.engine.BernalStack.hasHome(me) ? HOME_TURNS : 0; // OT-01: the Bernal first, the contract's plan after its anchoring
            int bid = Math.min(maxYears, turns + cp.slackYears + homeTurns);
            double pDef = Math.min(1, cp.pDefaultBase + cp.pDefaultPerHazard * (1 - pOk) + (bid - turns < cp.slackYears ? cp.pDefaultShortSlack : 0));
            double whenVp = c.worth(me.aquas + cs.adv + whenAquas(cs), home) - c.worth(me.aquas + cs.adv, home);
            double twVp = com.hf4all.game.bot.goals.ContractGoal.twUnlock(g, pi, id, side, params) * (1 - pDef); // GT-01: it lifts Module 4's bar on our TW
            if (twVp > 0) twVp -= cp.twTurnVp * turns; // the Rocket's time (the next Factory waits for it)
            double value = cs.vp + cp.implantVp * kinds + advVp + whenVp - cp.defaultVp * pDef - c.turns(turns) + twVp;
            String why = String.format(java.util.Locale.ROOT, "plan %d Turns (%d ms), risky rolls %d, new implant kinds %d, adv %.2f + when %.2f VP, P(default) %.2f%s: value %.2f VP",
                    turns, plan.millis(), hazards, kinds, advVp, whenVp, pDef, twVp != 0 ? String.format(java.util.Locale.ROOT, ", unlocks our TW %+.2f", twVp) : "", value);
            boolean fitsGame = cp.builtTwOnly || turns + homeTurns + cp.slackYears + 2 <= Currency.yearsLeft(g);
            boolean ok = value > cp.minValueVp && turns + homeTurns <= maxYears && fitsGame;
            if (!ok) return contractNo(id, side, why + " (needs > " + cp.minValueVp + ")");
            return new ContractEvaluator.Eval(id, side, cs.name, cs.vp, cs.adv, cs.mass == null ? 0 : cs.mass, cs.late, true, why, turns, turns, bid, hazards, 0, 0, 0, value,
                    List.of(), List.of(), null, 0, 0, null);
        } finally {
            if (thaw) Currency.freeze(null);
            log.note(g, pi, "contract " + cs.name + " valued in " + (System.currentTimeMillis() - t0) + " ms");
        }
    }

    /**
     * CT-05: no top card worth opening - a Fundraise for the Proposal Review of a deck we may choose (its top to the bottom, the next card
     * auctioned if its plan passes) is worth the deck's expected card: the share of its other cards (its make-up, never its hidden order) the
     * route evaluator finds a way for now, times their value (VP + implants + the advance at our price - defaultVp x pDefaultBase - their
     * Turns). Offered when above {@code reviewMinVp}.
     */
    private com.hf4all.game.bot.goals.leaf.ContractOpenLeaf.Offer reviewOffer(GameState g, Player p) {
        BotParams.ContractPlans cp = params.contractPlans;
        Currency c = new Currency(params);
        boolean home = com.hf4all.game.engine.BernalStack.hasHome(p);
        com.hf4all.game.bot.goals.leaf.ContractOpenLeaf.Offer best = null;
        List<String> reviewed = new ArrayList<>(Contracts.PAIRS);
        if (cp.reviewTwShare > 0 && cp.twUnlockVp > 0) reviewed.add(Contracts.EXODUS); // GT-06: an Exodus contract lifts the TW's bar too
        for (String deck : reviewed) {
            List<String> d = g.contracts.decks.get(deck);
            if (d == null || d.size() < 2 || Contracts.deckBlock(g, p, deck) != null) continue;
            double sum = 0;
            int n = 0, ok = 0;
            for (String id : new java.util.TreeSet<>(d.subList(1, d.size()))) { // the make-up, in no particular order
                String side = Contracts.deckSide(g, deck, id);
                com.hf4all.game.data.CardDb.ContractSide cs = Contracts.side(id, side);
                n++;
                if (Boolean.TRUE.equals(cs.human) && Contracts.holdsChit(g, pi)) continue;
                ContractEvaluator.Eval ev;
                try {
                    ev = evaluator.evaluate(g, pi, id, side, Contracts.startBid(g), 0, 0);
                } catch (RuntimeException e) {
                    continue;
                }
                if (!ev.ok()) {
                    // GT-06: no way for the Crew's Rocket on water - the built plan may still fly it, and it would lift the bar on our TW
                    double tw = cp.reviewTwShare * com.hf4all.game.bot.goals.ContractGoal.twUnlock(g, pi, id, side, params);
                    if (tw > 0 && promising(g, id, side)) { ok++; sum += tw; }
                    continue;
                }
                double adv = c.worth(p.aquas + cs.adv, home) - c.worth(p.aquas, home);
                double v = cs.vp + cp.implantVp * com.hf4all.game.bot.goals.ContractGoal.newKinds(g, pi, id, side) + adv - cp.defaultVp * cp.pDefaultBase - c.turns(ev.turnsTotal() + 1)
                        + com.hf4all.game.bot.goals.ContractGoal.twUnlock(g, pi, id, side, params); // GT-01
                if (v > 0) { ok++; sum += v; }
            }
            if (n == 0) continue;
            double value = sum / n;
            log.note(g, pi, String.format(java.util.Locale.ROOT, "contract review of the %s deck: %d of %d cards routable now, expected %.2f VP", deck, ok, n, value));
            if (value > cp.reviewMinVp && (best == null || value > best.value()))
                best = new com.hf4all.game.bot.goals.leaf.ContractOpenLeaf.Offer(g.year, deck, d.get(0), Contracts.deckSide(g, deck, d.get(0)), REVIEW_OF + deck + " deck", value);
        }
        return best;
    }

    /**
     * GT-06: could our Rocket, at the Bank with contract {@code id} aboard and the fuel it has (the Bank's tanks for a water ship), reach a
     * Space that meets the contract's first destination step? A cheap sign that the built plan may fly it (one route search a decision,
     * no plan). False without a Rocket.
     */
    private boolean promising(GameState g, String id, String side) {
        try {
            com.hf4all.game.model.Stack r = g.players.get(pi).stacks.rocket;
            if (r == null || r.cards.isEmpty() || planner.context() == null) return false;
            GameState c = Sim.asCurrent(g, pi);
            Player cp = c.players.get(pi);
            cp.stacks.rocket.node = com.hf4all.game.engine.StateOps.bankNode(cp);
            com.hf4all.game.model.ContractRec rec = new com.hf4all.game.model.ContractRec();
            rec.id = id;
            rec.side = side;
            cp.stacks.rocket.cards.add(com.hf4all.game.model.CardInst.patent(id, side, 728541));
            com.hf4all.game.bot.goals.RocketKit.syncDryJettison(cp);
            List<String> sites = com.hf4all.game.bot.goals.ContractPlanBuilder.stepSites(c, pi, rec);
            if (sites.isEmpty()) return false;
            com.hf4all.game.bot.goals.RocketKit.Ship ship = com.hf4all.game.bot.goals.RocketKit.shipOf(c, pi, "rocket", planner.context());
            if (ship == null) return false;
            int fuel = ship.atBank() && com.hf4all.game.bot.goals.RocketKit.takesFuel(ship)
                    ? com.hf4all.game.bot.goals.RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), Math.max(0, Math.min(params.factoryNetwork.maxFuelTanks, cp.aquas - params.economy.reserveAquas)))
                    : ship.fuelSteps();
            Routes rt = com.hf4all.game.bot.goals.RocketKit.routes(planner.context(), ship, ship.node(), fuel, g.cyclePos);
            if (rt == null) return false;
            for (String site : sites) if (rt.best(site) != null) return true;
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * CT-01: after our Fundraise (its last step, 4B3), open the auction of the best top card we may choose when its plan's value passes
     * ({@link #contractValue}); else, once per Fundraise, the Proposal Review of the deck whose next card may be better is not tried (strict).
     * Returns true when an auction is pending.
     */
    private boolean openContractAuction() {
        GameState g = channel.state();
        BotParams.ContractPlans cp = params.contractPlans;
        if (!cp.enabled || cp.never || !cp.open || g.contracts == null || g.pending != null || g.move != null) return false;
        if (homeBernalFirst(g) && !params.opening.contractLoan) return false; // OT-01
        Contracts.StepView st = Contracts.step(g);
        if (st == null || !st.ok()) return false;
        String at = g.year + ":" + g.turnNo;
        if (at.equals(openedAt)) return false;
        openedAt = at;
        ContractEvaluator.Eval best = null;
        String bestDeck = null;
        valuingAllowed = true;
        try {
            for (Contracts.DeckView d : st.decks()) {
                if (!d.ok() || d.auctionBlock() != null || d.top() == null) continue;
                ContractEvaluator.Eval ev = contractValue(g, d.top(), d.side(), st.startBid());
                if (ev.ok() && (best == null || ev.utility() > best.utility())) { best = ev; bestDeck = d.deck(); }
            }
        } finally {
            valuingAllowed = false;
        }
        if (best == null && params.contractPlans.review && !homeBernalFirst(g)) {
            // CT-04: Proposal Review (4B3d) - the top card of the first deck we may choose goes to the bottom, the next one is valued
            String deck = null;
            com.hf4all.game.bot.goals.leaf.ContractOpenLeaf.Offer offered = null;
            for (Goal x : goals) if (x instanceof com.hf4all.game.bot.goals.leaf.ContractOpenLeaf l) offered = l.offer();
            if (offered != null) for (Contracts.DeckView d : st.decks()) if (d.ok() && d.count() > 1 && d.deck().equals(offered.deck())) deck = d.deck();
            if (deck == null) for (Contracts.DeckView d : st.decks()) if (d.ok() && d.count() > 1 && !Contracts.EXODUS.equals(d.deck())) { deck = d.deck(); break; }
            if (deck == null) for (Contracts.DeckView d : st.decks()) if (d.ok() && d.count() > 1) { deck = d.deck(); break; }
            if (deck != null && ops.exec(Cmd.of("contracts.discardTop", deck).labeled("Proposal Review: no top card worth opening"))) {
                lastReview = g.year;
                GameState now = channel.state();
                Contracts.StepView st2 = Contracts.step(now);
                if (st2 != null && st2.ok()) for (Contracts.DeckView d : st2.decks()) {
                    if (!deck.equals(d.deck()) || !d.ok() || d.auctionBlock() != null || d.top() == null) continue;
                    valuingAllowed = true;
                    try {
                        ContractEvaluator.Eval ev = contractValue(now, d.top(), d.side(), st2.startBid());
                        if (ev.ok()) { best = ev; bestDeck = deck; }
                    } finally {
                        valuingAllowed = false;
                    }
                }
            }
        }
        if (best == null) { log.note(g, pi, "contract auction: no top card worth opening"); return false; }
        boolean ok = ops.exec(Cmd.of("contracts.startAuction", bestDeck).labeled("contract auction: " + best.summary()).withEvidence(best));
        return ok && channel.state().pending != null;
    }
}
