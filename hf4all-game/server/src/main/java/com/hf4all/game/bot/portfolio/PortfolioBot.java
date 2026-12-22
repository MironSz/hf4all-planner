package com.hf4all.game.bot.portfolio;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.BotPlayer;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.ContractEvaluator;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.GameChannel;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.Invariants;
import com.hf4all.game.bot.RoutePlanner;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.LogEntry;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Portfolio Executive MPC Bot for High Frontier 4 All (Core + Modules 0, 1, 2, 4 + Futures).
 *
 * <p>Architecture:
 * <ol>
 *   <li><b>Layer 0 ({@link Regime} + {@link ShadowPrices} + {@link OuterClusterPlanner})</b>: Macro phase, milestone
 *       tracking, outer-system 3-Factory Bernal Cluster selection, VP-equivalent prices, and Synergy Type 1 (demand-aggregated
 *       card/spectral-type valuation across all active projects).</li>
 *   <li><b>Layer 1 (Project Builders)</b>: Concrete multi-turn {@link MpcProject} proposals with Cost-of-Delay and exact
 *       resource reservations ({@link CoreBuilders}, {@link FactoryBuilders}, {@link BernalAndColonistBuilders}, {@link AdvancedBuilders}).</li>
 *   <li><b>Layer 2 ({@link PiggybackBundler})</b>: Synergy Type 2 — bundles compatible Colonist rides, Glory pickups,
 *       and held Contracts onto Rocket missions.</li>
 *   <li><b>Layer 3 ({@link PortfolioScheduler})</b>: Disjoint resource packing (1 Primary + compatible Parallels),
 *       Commitment + Hysteresis, Stall Guard, and unified {@link Reservations}.</li>
 *   <li><b>Layer 4 ({@link TurnComposer} &amp; {@link PortfolioOutOfTurn})</b>: Safe FreeActions (maximizing Colonist
 *       free actions), intra-turn execution, Synergy Type 3 Opportunistic Filler, Flare Shelter, and reservation-aware
 *       out-of-turn decisions.</li>
 * </ol>
 */
public final class PortfolioBot implements BotPlayer {

    private final int pi;
    private final PortfolioConfig cfg;
    private final BotParams params;
    private final RoutePlanner routes;
    private final DecisionLog log;
    private final Invariants invariants;
    private final ContractEvaluator contractEval;
    private final SpaceCraftHelper craft;
    private final PortfolioScheduler scheduler;
    private final PortfolioOutOfTurn outOfTurn;

    private GameChannel channel;
    private final SafeOps ops = new SafeOps();
    private TurnComposer.TurnSession session = new TurnComposer.TurnSession("");
    private Reservations lastReservations = Reservations.empty();
    private String preferredOuterAnchorage;
    private String preferredFactorySpec;
    private int totalColonistFreeActions;

    public PortfolioBot(int pi, BotParams params, RoutePlanner routes, DecisionLog log) {
        this(pi, params, PortfolioConfig.defaults(), routes, log);
    }

    public PortfolioBot(int pi, BotParams params, PortfolioConfig cfg, RoutePlanner routes, DecisionLog log) {
        this.pi = pi;
        this.params = params != null ? params : BotParams.defaults();
        this.cfg = cfg != null ? cfg : PortfolioConfig.defaults();
        this.routes = routes;
        this.log = log != null ? log : new DecisionLog(false);
        this.invariants = new Invariants(this.params);
        this.contractEval = new ContractEvaluator(this.params, routes);
        this.craft = new SpaceCraftHelper(routes, this.cfg);
        this.scheduler = new PortfolioScheduler(this.cfg);
        this.outOfTurn = new PortfolioOutOfTurn(this.cfg);
    }

    @Override
    public int seat() { return pi; }

    public int totalColonistFreeActions() { return totalColonistFreeActions; }

    @Override
    public boolean act(GameChannel ch) {
        this.channel = ch;
        int cmdsBefore = ops.sentCount();
        GameState g = ch.state();
        if (g.gameOver != null) return false;

        // 1. Out-of-turn or mid-turn Pending decision
        if (g.pending != null) {
            if (Pendings.seat(g) != pi) return false;
            handlePending(g);
            return ops.sentCount() > cmdsBefore;
        }

        // 2. Our Turn
        if (g.current != pi) return false;

        contractEval.reset();
        String turnKey = g.year + ":" + g.turnNo + ":" + pi;
        boolean freshTurn = !turnKey.equals(session.key);
        if (freshTurn) {
            session = new TurnComposer.TurnSession(turnKey);
        }

        // 2a. Run start-of-turn Free Actions & Bank Colonist boarding BEFORE Layer 1 planning
        //     so RoutePlanner sees exact post-boarding dryMass and builders see post-free-prospect/industrialize state!
        if (!session.freeStartDone) {
            if (ops.state().move != null) {
                ops.exec(Cmd.of("movement.end").labeled("finish open movement"));
                if (ops.state().gameOver != null || ops.state().pending != null || ops.state().current != pi) {
                    return ops.sentCount() > cmdsBefore;
                }
            }
            int freeBeforeStart = session.colonistFreeActionsThisTurn;
            TurnComposer.runAllFreeActions(ops, session);
            totalColonistFreeActions += (session.colonistFreeActionsThisTurn - freeBeforeStart);
            if (ops.state().gameOver != null || ops.state().pending != null || ops.state().current != pi) {
                return ops.sentCount() > cmdsBefore;
            }
            Player curP = ops.state().players.get(pi);
            if (BernalStack.hasHome(curP) && curP.stacks.rocket != null
                    && com.hf4all.game.engine.StateOps.atBank(curP, curP.stacks.rocket.node)
                    && BernalStack.indexOfCard(curP.stacks.rocket.cards) < 0) {
                FactoryBuilders.boardHelpfulColonistsAtBank(ops, java.util.Set.of("prospector", "industrialist", "miner", "engineer"));
            }
            session.freeStartDone = true;
            if (ops.state().gameOver != null || ops.state().pending != null || ops.state().current != pi) {
                return ops.sentCount() > cmdsBefore;
            }
            g = ch.state();
        }

        Regime reg = Regime.analyze(g, pi, cfg);
        ShadowPrices sp = new ShadowPrices(g, pi, reg, cfg);
        OuterClusterPlanner.Cluster outerCluster = OuterClusterPlanner.chooseCluster(g, pi, reg, sp, preferredOuterAnchorage);
        if (outerCluster != null) preferredOuterAnchorage = outerCluster.anchorage();
        preferredFactorySpec = sp.preferredSpec(preferredFactorySpec);

        // Layer 1: Generate all concrete multi-turn projects
        List<MpcProject> candidates = new ArrayList<>();
        candidates.addAll(CoreBuilders.buildRecovery(g, pi, reg, sp, craft));
        MpcProject homeBernal = CoreBuilders.buildHomeBernal(g, pi, reg, sp, craft);
        if (homeBernal != null) candidates.add(homeBernal);
        candidates.addAll(CoreBuilders.buildShipUpgrades(g, pi, reg, sp, craft));
        candidates.addAll(FactoryBuilders.buildFactoryProjects(g, pi, reg, sp, craft, outerCluster, preferredFactorySpec));
        candidates.addAll(BernalAndColonistBuilders.buildAll(g, pi, reg, sp, craft, outerCluster));
        candidates.addAll(AdvancedBuilders.buildAll(g, pi, reg, sp, craft, contractEval));

        // Layer 2: Synergy Type 2 — Piggyback Bundler
        List<MpcProject> withBundles = PiggybackBundler.bundle(g, pi, reg, sp, cfg, contractEval, candidates);

        // Layer 3: Portfolio Scheduler
        int availableAquas = g.players.get(pi).aquas;
        PortfolioScheduler.Schedule schedule = scheduler.schedule(g, sp, availableAquas, reg.freeCubes, withBundles);
        lastReservations = schedule.reservations();

        if (freshTurn) {
            logTurnSummary(g, reg, sp, schedule, withBundles.size());
        }

        // Layer 4: Turn Composer
        int freeBefore = session.colonistFreeActionsThisTurn;
        TurnComposer.composeTurn(ops, session, reg, sp, cfg, craft, contractEval, scheduler, schedule);
        totalColonistFreeActions += (session.colonistFreeActionsThisTurn - freeBefore);

        // Progress guarantee: never stall if still our turn with no pending
        GameState after = ch.state();
        if (ops.sentCount() == cmdsBefore && after.gameOver == null && after.pending == null && after.current == pi) {
            if (after.move != null) ops.exec(Cmd.of("movement.end").labeled("fallback end movement"));
            if (ch.state().current == pi && ch.state().pending == null && ch.state().gameOver == null) {
                ops.exec(Cmd.of("events.endTurn").labeled("fallback end turn"));
            }
        }
        return ops.sentCount() > cmdsBefore;
    }

    private void handlePending(GameState g) {
        Pendings.View pv = Pendings.of(g);
        if (pv == null || pv.options().isEmpty()) return;

        Regime reg = Regime.analyze(g, pi, cfg);
        ShadowPrices sp = new ShadowPrices(g, pi, reg, cfg);

        List<DecisionLog.Candidate> why = new ArrayList<>();
        Cmd cmd = outOfTurn.decide(g, pi, pv, reg, sp, lastReservations, contractEval, why);
        log.choice(g, pi, "pending:" + pv.type(), why, cmd.label() != null ? cmd.label() : cmd.cmd());

        if (!ops.exec(cmd)) {
            List<Object> first = pv.options().get(0);
            Cmd fb = new Cmd(pv.cmd(), com.hf4all.game.util.Json.GSON.toJsonTree(first).getAsJsonArray(), "emergency pending fallback", null);
            if (channel.send(pi, fb).ok()) ops.bumpSent();
        }
    }

    private void logTurnSummary(GameState g, Regime reg, ShadowPrices sp,
                                PortfolioScheduler.Schedule schedule, int totalCandidates) {
        Player p = g.players.get(pi);
        int anchored = 0, promoted = 0;
        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (BernalStack.isAnchored(bs)) {
                anchored++;
                if (bs.cards.stream().anyMatch(c -> BernalStack.isBernalCard(c) && "p".equals(c.side))) promoted++;
            }
        }
        String prim = schedule.primary() == null ? "none"
                : String.format(Locale.ROOT, "%s (roi=%.2f, T=%d)", schedule.primary().label(),
                schedule.primary().roi(sp), schedule.primary().etaTurns());
        StringBuilder par = new StringBuilder();
        for (MpcProject mp : schedule.parallels()) {
            if (par.length() > 0) par.append(", ");
            par.append(mp.id());
        }
        String summary = String.format(Locale.ROOT,
                "[%s] Aq=%d Fac=%d(types=%d) Bern=%d(lab=%d) Col=%d | P=%s | Par=[%s] | %s (%d cand)",
                reg.phase, p.aquas, reg.factoryCount, reg.factorySpecs.size(),
                anchored, promoted, reg.colonistCount,
                prim, par, schedule.reason(), totalCandidates);
        log.turn(g, pi, summary);
    }

    private final class SafeOps implements GameOps {
        private String lastRefusal;
        private int sent;

        int sentCount() { return sent; }
        void bumpSent() { sent++; }

        @Override public GameState state() { return channel.state(); }
        @Override public int me() { return pi; }
        @Override public String lastRefusal() { return lastRefusal; }
        @Override public void refuse(String why) { lastRefusal = why; }

        @Override
        public boolean exec(Cmd c) {
            GameState g = channel.state();
            if (g.pending != null && Pendings.seat(g) != pi) {
                lastRefusal = "pending open for seat " + Pendings.seat(g);
                return false;
            }
            boolean hard = false;
            for (Invariants.Violation v : invariants.check(g, pi, c, c.evidence())) {
                log.violation(g, pi, v, c);
                if (v.hard()) {
                    hard = true;
                    lastRefusal = "invariant " + v.rule() + ": " + v.message();
                }
            }
            if (hard) return false;

            LogEntry last = g.log.isEmpty() ? null : g.log.get(g.log.size() - 1);
            GameChannel.Result r = channel.send(pi, c);
            log.command(g, pi, c, r.refusal());
            lastRefusal = r.refusal();
            if (r.ok()) {
                sent++;
                GameState after = channel.state();
                int from = 0;
                if (last != null) {
                    for (int i = after.log.size() - 1; i >= 0; i--) {
                        if (after.log.get(i) == last) { from = i + 1; break; }
                    }
                }
                for (int i = from; i < after.log.size(); i++) log.engine(after.log.get(i).text);
            }
            return r.ok();
        }
    }
}
