package com.hf4all.game.bot;

import com.hf4all.game.Main;
import com.hf4all.game.api.Pendings;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Score;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A game of bots against each other, in process: {@code N} bots on one {@link GameState}, played to the end on a given
 * seed. The runner hands the game to the seat that may act (the open decision's seat, else the current player) until
 * {@code gameOver}, guarding against a bot that makes no progress. Usage from the command line:
 *
 * <pre>
 *   java -cp target/classes;... com.hf4all.game.bot.BotGame [seed] [log file] [params file]
 * </pre>
 *
 * Defaults: seed 7, log {@code target/bot-game-&lt;seed&gt;.log}, the bundled {@code bot/bot-params.json}; every bot plays with the same
 * parameters (a tuning harness gives each seat its own). The command line plays the v3 {@link GoalBot} ({@code -Dbot.kind=goal}, the
 * default; {@code -Dbot.kind=stage1} plays the stage-1 {@link Bot}).
 */
public final class BotGame {

    /**
     * The game's setup. The standard test game: 7 cycles, Modules 0-2 and Futures (1D), no Pad Explosions ({@code noPadExplosion}); no Module 4 (contracts, the isobank and
     * Isotope monetization are not modelled by the bots, decided 2026-10-28).
     */
    public record Config(long seed, int cycles, List<String> crews, List<String> modules, boolean futures, boolean noPadExplosion, boolean noIsobank, boolean noPromotionImplants) {
        /** A game with the isobank whenever Module 4 is in play ({@code noIsobank}: Module 4 without the isobank, {@code GameState.Config.noIsobank}). */
        public Config(long seed, int cycles, List<String> crews, List<String> modules, boolean futures, boolean noPadExplosion) { this(seed, cycles, crews, modules, futures, noPadExplosion, false, false); }

        /** {@code noPromotionImplants}: Module 4 Promotions need no augmentations ({@code GameState.Config.noPromotionImplants}). */
        public Config(long seed, int cycles, List<String> crews, List<String> modules, boolean futures, boolean noPadExplosion, boolean noIsobank) { this(seed, cycles, crews, modules, futures, noPadExplosion, noIsobank, false); }

        /** A test game without Pad Explosions (the house rule of the bots' training games, decided 2026-11-04). */
        public Config(long seed, int cycles, List<String> crews, List<String> modules, boolean futures) { this(seed, cycles, crews, modules, futures, true); }

        public static Config standard(long seed) { return new Config(seed, 7, List.of("CW", "CY", "CP"), List.of("m0", "m1", "m2"), true); }

        /** The bots' test game since 2026-11-04: the standard game with two seats. */
        public static Config twoSeats(long seed) { return new Config(seed, 7, List.of("CW", "CY"), List.of("m0", "m1", "m2"), true); }
    }

    /**
     * The outcome: the final state, the scores, the decision log and some counters; {@code truncated}: the act limit or the
     * deadline stopped the game before {@code gameOver} (no scores then).
     */
    public record Result(GameState state, List<Score> scores, DecisionLog log, int commands, int acts, long millis, boolean truncated) {
        public int winner() { return state.gameOver == null ? -1 : state.gameOver.ranking.get(0); }
    }

    private BotGame() {}

    /** Play one game of stage-1 bots (one per seat, in seat order). */
    public static Result play(Config cfg, List<BotParams> params, DecisionLog log, int maxActs) {
        return play(cfg, params, log, maxActs, Bot::new);
    }

    /** Play one game with the bots the factory builds (one per seat, in seat order). */
    public static Result play(Config cfg, List<BotParams> params, DecisionLog log, int maxActs, BotFactory factory) {
        return play(cfg, params, log, maxActs, Long.MAX_VALUE, factory);
    }

    /**
     * Play one game with the bots the factory builds, stopped (and marked truncated) after {@code maxActs} acts or once the
     * wall clock passes {@code deadlineMillis} ({@link System#currentTimeMillis}; checked between acts, so the game never
     * stops in the middle of a bot's unit of work).
     */
    public static Result play(Config cfg, List<BotParams> params, DecisionLog log, int maxActs, long deadlineMillis, BotFactory factory) {
        return play(cfg, params, log, maxActs, deadlineMillis, Integer.MAX_VALUE, factory);
    }

    /** {@link #play(Config, List, DecisionLog, int, long, BotFactory)}, stopped (and marked truncated) too once the year reaches {@code untilYear}. */
    public static Result play(Config cfg, List<BotParams> params, DecisionLog log, int maxActs, long deadlineMillis, int untilYear, BotFactory factory) {
        GameData.load(Main.gameRoot());
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : cfg.crews()) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(cfg.seed(), cfg.cycles(), ps, cfg.modules(), false, cfg.futures(), null, cfg.noPadExplosion(), cfg.noIsobank(), cfg.noPromotionImplants());
        return resume(g, params, log, maxActs, deadlineMillis, untilYear, factory);
    }

    /** {@link #play(Config, List, DecisionLog, int, long, int, BotFactory)} from a state already under way (game data loaded): new bots, with no memory of the game so far. */
    public static Result resume(GameState g, List<BotParams> params, DecisionLog log, int maxActs, long deadlineMillis, int untilYear, BotFactory factory) {
        return resume(g, params, log, maxActs, deadlineMillis, untilYear, factory, null);
    }

    /** {@link #resume(GameState, List, DecisionLog, int, long, int, BotFactory)} watched by {@code observer} (the history recorder; null: none). */
    public static Result resume(GameState g, List<BotParams> params, DecisionLog log, int maxActs, long deadlineMillis, int untilYear, BotFactory factory, GameObserver observer) {
        InProcessChannel channel = new InProcessChannel(g);
        channel.observe(observer);
        if (observer != null) observer.started(g);
        List<BotPlayer> bots = new ArrayList<>();
        for (int i = 0; i < g.players.size(); i++) {
            BotParams bp = params.get(Math.min(i, params.size() - 1));
            bots.add(factory.create(i, bp, new InProcessRoutePlanner(bp), log));
        }
        long t0 = System.currentTimeMillis();
        int acts = 0;
        int idle = 0;
        String error = null;
        try {
          while (channel.state().gameOver == null && channel.state().year < untilYear && acts < maxActs && System.currentTimeMillis() < deadlineMillis) {
            GameState s = channel.state();
            int seat = s.pending != null ? Pendings.seat(s) : s.current;
            int before = channel.commands();
            int year = s.year;
            bots.get(seat).act(channel);
            acts++;
            // The year before the act: an act that anchors may also end the Turn and the year.
            log.homeBernals(channel.state(), year);
            if (channel.commands() == before) {
                idle++;
                if (idle > 3) {
                    GameState now = channel.state();
                    throw new IllegalStateException("Bot " + seat + " makes no progress at " + DecisionLog.where(now) + (now.pending != null ? " pending " + now.pending.type : "")
                            + (now.move != null ? " move at " + now.move.node : "") + " op=" + now.turn.op);
                }
            } else idle = 0;
          }
        } catch (RuntimeException e) {
            error = e.toString();
            throw e;
        } finally {
            if (observer != null) observer.finished(channel.state(), error);
        }
        GameState end = channel.state();
        log.result(end);
        return new Result(end, end.gameOver == null ? List.of() : end.gameOver.scores, log, channel.commands(), acts, System.currentTimeMillis() - t0, end.gameOver == null);
    }

    public static Result play(long seed, BotParams params, DecisionLog log) {
        return play(Config.standard(seed), List.of(params), log, 200_000);
    }

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 7;
        Path out = Path.of(args.length > 1 ? args[1] : "target/bot-game-" + seed + ".log");
        BotParams params = args.length > 2 ? BotParams.load(Path.of(args[2])) : BotParams.defaults();
        DecisionLog log = new DecisionLog(false);
        // The Portfolio Executive MPC bot by default (-Dbot.kind=portfolio); -Dbot.kind=goal/hybrid/stage1 for legacy bots.
        String kind = System.getProperty("bot.kind", BotKinds.PORTFOLIO);
        BotFactory factory = switch (kind.toLowerCase(java.util.Locale.ROOT)) {
            case BotKinds.STAGE1 -> Bot::new;
            case BotKinds.HYBRID -> HybridBot::new;
            case BotKinds.GOAL -> GoalBot::new;
            default -> com.hf4all.game.bot.portfolio.PortfolioBot::new;
        };
        // -Dhistory.dir=DIR records the game's history there (history.GameRecorder; -Dhistory.id, default the directory's name, is its gameId).
        GameObserver rec = null;
        if (System.getProperty("history.dir") != null) {
            Path dir = Path.of(System.getProperty("history.dir"));
            rec = com.hf4all.game.history.GameRecorder.of(dir, System.getProperty("history.id", dir.toAbsolutePath().getFileName().toString()), seed,
                    kind.toLowerCase(java.util.Locale.ROOT), params, args.length > 2 ? args[2] : null, null);
        }
        GameData.load(Main.gameRoot());
        Config cfg = Config.standard(seed);
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : cfg.crews()) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g0 = StateOps.newGame(cfg.seed(), cfg.cycles(), ps, cfg.modules(), false, cfg.futures(), null, cfg.noPadExplosion(), cfg.noIsobank(), cfg.noPromotionImplants());
        Result r = resume(g0, List.of(params), log, 200_000, Long.MAX_VALUE, Integer.MAX_VALUE, factory, rec);
        log.writeTo(out);
        System.out.println("seed " + seed + ": " + r.commands() + " commands in " + r.millis() + " ms; log " + out.toAbsolutePath());
        for (Score s : r.scores()) System.out.println("  P" + s.player + " " + r.state().players.get(s.player).name + ": " + s.total + " VP");
    }
}
