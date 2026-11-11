package com.hf4all.game.bot;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * One deterministic player. {@link #act} does one unit of work on the game it is handed: resolves the decision that waits
 * for its seat, or plays the next part of its Turn (contract steps, the chosen project's step, the income Operation, the
 * end of the Turn). It keeps no reference to the game between calls; its memory is the projects' state and a memo of
 * the Turn in progress, so a decision opened in the middle of a Turn (an auction) resumes where it left off.
 */
public final class Bot implements BotPlayer, OutOfTurn.Advisor {

    /** What a project step sees and uses: the position, the features, the executor with the invariants and the log. */
    final class Ctx {
        final int pi = Bot.this.pi;
        final BotParams params = Bot.this.params;
        final DecisionLog log = Bot.this.log;
        final ContractEvaluator evaluator = Bot.this.evaluator;
        final RoutePlanner planner = Bot.this.planner;
        Features f;
        /** Set by a project step: the Aquas it is short of (the Bot then sells spare cards / fundraises). */
        int needAquas;

        GameState g() { return channel.state(); }

        Player me() { return g().players.get(pi); }

        void refresh() { f = Features.of(g(), pi); }

        /** A decision opened during the last command: the step must stop and resume later. */
        boolean interrupted() { return g().pending != null; }

        boolean opFree() { return g().turn.op == null; }

        /** Turns the Home Bernal project still needs before the Crew is free to fly (0 when done). */
        int homeBernalTurns() { return homeBernal.turnsBeforeFree(g(), pi); }

        /** Aquas the Home Bernal project keeps aside for its boost. */
        int homeBernalAquas() { return homeBernal.reservedAquas(g(), pi); }

        /** How much any project values keeping this Hand card (0 = spare, may be sold). */
        double cardValue(String cardId) { return Bot.this.cardValue(g(), cardId); }

        /** Send a command after the invariants; false when an invariant or the engine refused it (the game is unchanged). */
        boolean exec(Cmd c) {
            GameState g = g();
            boolean hard = false;
            for (Invariants.Violation v : invariants.check(g, pi, c, c.evidence())) {
                log.violation(g, pi, v, c);
                if (v.hard()) hard = true;
            }
            if (hard) return false;
            GameChannel.Result r = channel.send(pi, c);
            log.command(g, pi, c, r.refusal());
            return r.ok();
        }
    }

    /** The Turn in progress: which stage it reached, so a resumed Turn continues instead of starting over. */
    private static final class TurnMemo {
        final String key;
        int stage;
        int projectSteps;
        Project chosen;
        boolean hygieneDone;
        TurnMemo(String key) { this.key = key; }
    }

    final int pi;
    final BotParams params;
    final DecisionLog log;
    final RoutePlanner planner;
    final ContractEvaluator evaluator;
    final Invariants invariants;
    final OutOfTurn outOfTurn;
    final List<Project> projects = new ArrayList<>();
    final HomeBernalProject homeBernal;
    final ContractLoopProject contractLoop;
    private GameChannel channel;
    private TurnMemo memo = new TurnMemo("");
    private Project current;
    private final Ctx ctx;

    public Bot(int pi, BotParams params, RoutePlanner planner, DecisionLog log) {
        this.pi = pi;
        this.params = params;
        this.log = log;
        this.planner = planner;
        this.evaluator = new ContractEvaluator(params, planner);
        this.invariants = new Invariants(params);
        this.outOfTurn = new OutOfTurn(params);
        homeBernal = new HomeBernalProject();
        contractLoop = new ContractLoopProject();
        projects.add(homeBernal);
        projects.add(contractLoop);
        projects.add(new SafeTurnProject());
        ctx = new Ctx(); // after the fields it copies
    }

    @Override public int seat() { return pi; }

    /** The project chosen in the current or last Turn (for tests and the log). */
    public Project current() { return current; }

    /* ------------------------------------------------------------------ the entry point */

    /** One unit of work: a decision for this seat, or the next part of this player's Turn. Returns whether anything was sent. */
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
            if (g.move.path.size() == 1) return ctx.exec(Cmd.of("movement.cancel").labeled("stray move"));
            if (Movement.canEnd(g).ok) return ctx.exec(Cmd.of("movement.end").labeled("stray move"));
            return Flight.fly(ctx, Movement.craftKey(g.move), new RoutePlan.Leg(0, g.move.node, 0, false, 0, List.of(), g.move.node, 0, 0), null) != Flight.Outcome.NOT_STARTED;
        }
        return turn();
    }

    /* ------------------------------------------------------------------ decisions outside the Turn (layer 4) */

    private boolean decide() {
        GameState g = channel.state();
        Pendings.View pv = ViewModel.of(g).pending;
        if (pv == null || pv.cmd() == null) return false;
        List<DecisionLog.Candidate> why = new ArrayList<>();
        Cmd c = outOfTurn.decide(g, pi, pv, this, why);
        log.choice(g, pi, "decision " + pv.type(), why, c.label() == null ? c.cmd() : c.label());
        if (ctx.exec(c)) return true;
        // Never leave a decision open: the first valid choice is always accepted.
        Pendings.Choice first = pv.choices().get(0);
        Cmd fallback = new Cmd(first.cmd(), com.hf4all.game.util.Json.GSON.toJsonTree(first.args()).getAsJsonArray(), "fallback: first valid choice", null);
        return ctx.exec(fallback);
    }

    /* ------------------------------------------------------------------ the Turn */

    private boolean turn() {
        GameState g = channel.state();
        String key = g.year + ":" + g.turnNo + ":" + g.current;
        if (!memo.key.equals(key)) {
            memo = new TurnMemo(key);
            evaluator.reset();
            ctx.refresh();
            log.turn(g, pi, ctx.f.summary());
        }
        ctx.refresh();
        ctx.needAquas = 0;
        if (memo.stage == 0) { // contract steps first: they free the timepiece (WNIOSKI 4)
            fulfilContract();
            memo.stage = 1;
            if (ctx.interrupted()) return true;
        }
        if (memo.stage == 1) {
            if (memo.projectSteps >= 6) memo.stage = 2;
            else {
                memo.projectSteps++;
                Project.Step r = projectStep();
                if (r == Project.Step.WAITING && ctx.interrupted()) return true;
                if (ctx.interrupted()) return true; // the step ended with a decision open (a tally): resume at the same stage
                if (r == Project.Step.ACTED || r == Project.Step.WAITING) { ctx.refresh(); if (!ctx.opFree() && ctx.f.ship("rocket") == null) { /* keep going: free actions may follow */ } }
                memo.stage = 2;
            }
        }
        if (memo.stage == 2) {
            hygiene();
            memo.stage = 3;
            if (ctx.interrupted()) return true;
        }
        if (memo.stage == 3) {
            fulfilContract(); // a flight this Turn may have reached the destination
            if (ctx.interrupted()) return true;
            GameState now = channel.state();
            if (!Events.endTurnProblems(now).isEmpty()) {
                log.note(now, pi, "cannot end the Turn: " + Events.endTurnProblems(now));
                return false;
            }
            boolean ok = ctx.exec(Cmd.of("events.endTurn"));
            memo.stage = 4;
            return ok;
        }
        return false;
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
                if (ctx.exec(Cmd.of("contracts.fulfill", f.key(), f.idx()).labeled("announce step " + (f.step() + 1) + "/" + f.steps() + (f.reached() ? " (back at the Bank)" : "")))) did = true;
                break;
            }
            if (!did) return;
        }
    }

    /** Choose the project by utility (with the continuation bonus) and perform its step; a project with nothing to do passes to the next. */
    private Project.Step projectStep() {
        GameState g = channel.state();
        List<DecisionLog.Candidate> cands = new ArrayList<>();
        List<Project> order = new ArrayList<>();
        for (Project p : projects) {
            DecisionLog.Candidate c = p.evaluate(ctx);
            double score = c.score() + (p == current && c.score() > Double.NEGATIVE_INFINITY ? params.weights.continuation : 0);
            cands.add(new DecisionLog.Candidate(c.name(), score, c.detail()));
            order.add(p);
        }
        order.sort((a, b) -> Double.compare(scoreOf(cands, b.id()), scoreOf(cands, a.id())));
        Project.Step result = Project.Step.NOTHING;
        for (Project p : order) {
            if (scoreOf(cands, p.id()) == Double.NEGATIVE_INFINITY) continue;
            log.choice(g, pi, "project", cands, p.id());
            current = p;
            memo.chosen = p;
            result = p.step(ctx);
            if (result != Project.Step.NOTHING) break;
            if (p != projects.get(projects.size() - 1) || ctx.opFree()) log.note(channel.state(), pi, p.id() + ": nothing to do now" + (ctx.needAquas > 0 ? " (short of " + ctx.needAquas + " Aquas)" : ""));
            if (ctx.interrupted()) break;
        }
        return result;
    }

    private static double scoreOf(List<DecisionLog.Candidate> cands, String id) {
        for (DecisionLog.Candidate c : cands) if (c.name().equals(id)) return c.score();
        return Double.NEGATIVE_INFINITY;
    }

    /** The Turn's housekeeping: sell a spare card when money or the Hand limit asks for it; otherwise the income Operation. */
    private void hygiene() {
        if (memo.hygieneDone) return;
        memo.hygieneDone = true;
        ctx.refresh();
        GameState g = channel.state();
        if (!ctx.opFree() || g.pending != null || g.move != null) return;
        Player p = g.players.get(pi);
        boolean trim = ctx.f.budgetCutsNextYear && ctx.f.patentHand > params.hand.maxCardsYellowEven;
        boolean money = ctx.needAquas > 0 || ctx.f.patentHand >= 2 || com.hf4all.game.engine.Politics.fundraiseIncome(g, pi) < 3;
        if (params.economy.sellSpareCards && (trim || money)) {
            int best = -1;
            double bestValue = 0.5;
            List<Integer> spare = new java.util.ArrayList<>();
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (Contracts.isContract(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
                double v = cardValue(g, id);
                if (v <= 0) spare.add(i);
                if (v < bestValue) { bestValue = v; best = i; }
            }
            // Change 233 (opening-04): no sale right before a yellow Event Roll that leaves Budget Cuts a kept card to take.
            if (best >= 0 && com.hf4all.game.bot.goals.leaf.AquasLeaf.budgetCutsShield(g, pi, spare, best)) best = -1;
            if (best >= 0 && ctx.exec(Cmd.of("ops.sellHand", best).labeled("sell a spare card (" + (trim ? "Hand limit before Budget Cuts" : "money") + ")"))) return;
        }
        if (ctx.opFree()) new SafeTurnProject().step(ctx);
    }

    /* ------------------------------------------------------------------ what the decision tables ask the projects */

    @Override public boolean wantsCard(GameState g, String cardId, String deck) {
        for (Project p : projects) if (p.wantsCard(g, cardId, deck)) return true;
        return false;
    }

    @Override public String wantedIdeology(GameState g) {
        for (Project p : projects) { String w = p.wantedIdeology(g); if (w != null) return w; }
        return com.hf4all.game.engine.Politics.factionIdeology(g.players.get(pi));
    }

    @Override public double cardValue(GameState g, String cardId) {
        double v = 0;
        for (Project p : projects) v = Math.max(v, p.cardValue(g, cardId));
        return v;
    }

    @Override public boolean timepieceBusy(GameState g, int seat) { return g.contracts != null && g.players.get(seat).contract != null; }

    /** Price a contract seen in an auction for this seat (the home Bernal still to anchor delays the flight). */
    @Override public ContractEvaluator.Eval contractEval(GameState g, String cardId, String side, int maxYears) {
        return evaluator.evaluate(g, pi, cardId, side, maxYears, homeBernal.turnsBeforeFree(g, pi), homeBernal.reservedAquas(g, pi));
    }
}
