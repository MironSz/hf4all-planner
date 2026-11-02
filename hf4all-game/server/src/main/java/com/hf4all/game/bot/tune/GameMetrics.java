package com.hf4all.game.bot.tune;

import com.hf4all.game.bot.BotGame;
import com.hf4all.game.util.Json;

import java.util.List;

/**
 * What the tuning harness keeps of one game (BOT-TUNING section 1): the setup, the VP and the auxiliary metrics of every
 * seat (lists indexed by seat), and the costs. Read from the {@link com.hf4all.game.bot.DecisionLog} counters and the final
 * state, never from the log text. {@code truncated}: the time or act limit stopped the game (VP are then the live preview
 * of {@code Events.score}); {@code error}: the game threw (VP 0), else null.
 *
 * @param homeBernalYear the year each seat anchored its first Home Bernal, -1 if never
 * @param frozenTurns    real Turns whose chosen actions were only a plain Fundraise or nothing
 * @param turns          real Turns the seat's bot decided
 * @param parades        glory chits brought home (ticker tape parades)
 * @param crashSeat      the seat whose act threw or made no progress (with {@code error}), -1 when no seat is to blame
 * @param interrupted    the wall clock stopped the game, or its process was killed or failed: as likely the machine (it slept, it
 *                       ran out of memory) as the parameters, so the game is played once more and never kept in the results
 */
public record GameMetrics(
        long seed, int cycles, List<String> modules, boolean futures, int candidateSeat, String commit, String poolHash,
        List<String> paramsHash, List<Integer> vp,
        List<Integer> homeBernalYear, List<Integer> frozenTurns, List<Integer> turns, List<Integer> aquas,
        List<Integer> factories, List<Integer> colonies, List<Integer> parades, List<Integer> claims,
        List<Integer> refusals, List<Integer> hardViolations, List<Integer> softViolations, List<Long> routeSearches, List<Long> routeMillis,
        int commands, long millis, boolean truncated, String error, int crashSeat, boolean interrupted) {

    /** A game no seat crashed and nothing interrupted. */
    public GameMetrics(long seed, int cycles, List<String> modules, boolean futures, int candidateSeat, String commit, String poolHash,
                       List<String> paramsHash, List<Integer> vp,
                       List<Integer> homeBernalYear, List<Integer> frozenTurns, List<Integer> turns, List<Integer> aquas,
                       List<Integer> factories, List<Integer> colonies, List<Integer> parades, List<Integer> claims,
                       List<Integer> refusals, List<Integer> hardViolations, List<Integer> softViolations, List<Long> routeSearches, List<Long> routeMillis,
                       int commands, long millis, boolean truncated, String error) {
        this(seed, cycles, modules, futures, candidateSeat, commit, poolHash, paramsHash, vp, homeBernalYear, frozenTurns, turns, aquas, factories, colonies, parades, claims,
                refusals, hardViolations, softViolations, routeSearches, routeMillis, commands, millis, truncated, error, -1, false);
    }

    public int seats() { return vp.size(); }

    public int candidateVp() { return vp.get(candidateSeat); }

    /** The mean VP of the seats other than the candidate's. */
    public double opponentsMeanVp() {
        double s = 0;
        for (int i = 0; i < vp.size(); i++) if (i != candidateSeat) s += vp.get(i);
        return vp.size() > 1 ? s / (vp.size() - 1) : 0;
    }

    public String candidateHash() { return paramsHash.get(candidateSeat); }

    /** The same game with the run-specific fields set (the child process does not know the pool's or the commit's id). */
    public GameMetrics withRun(String commit, String poolHash) {
        return new GameMetrics(seed, cycles, modules, futures, candidateSeat, commit, poolHash, paramsHash, vp, homeBernalYear, frozenTurns, turns, aquas,
                factories, colonies, parades, claims, refusals, hardViolations, softViolations, routeSearches, routeMillis, commands, millis, truncated, error, crashSeat, interrupted);
    }

    /**
     * A game that left no metrics (its process was killed or failed): every seat 0 VP, {@code truncated}, {@code interrupted}, the
     * {@code error}; the candidate's fault penalty prices it like any truncated game.
     */
    public static GameMetrics failed(long seed, BotGame.Config base, int candidateSeat, List<String> paramsHash, long millis, String error) {
        int n = paramsHash.size();
        List<Integer> zeros = java.util.Collections.nCopies(n, 0), never = java.util.Collections.nCopies(n, -1);
        List<Long> none = java.util.Collections.nCopies(n, 0L);
        return new GameMetrics(seed, base.cycles(), base.modules(), base.futures(), candidateSeat, "", "", List.copyOf(paramsHash), zeros, never, zeros, zeros,
                zeros, zeros, zeros, zeros, zeros, zeros, zeros, zeros, none, none, 0, millis, true, error, -1, true);
    }

    public String toJson() { return Json.GSON.toJson(this); }

    public static GameMetrics fromJson(String json) { return Json.GSON.fromJson(json, GameMetrics.class); }
}
