package com.hf4all.game.bot.tune;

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
 */
public record GameMetrics(
        long seed, int cycles, List<String> modules, boolean futures, int candidateSeat, String commit, String poolHash,
        List<String> paramsHash, List<Integer> vp,
        List<Integer> homeBernalYear, List<Integer> frozenTurns, List<Integer> turns, List<Integer> aquas,
        List<Integer> factories, List<Integer> colonies, List<Integer> parades, List<Integer> claims,
        List<Integer> refusals, List<Integer> hardViolations, List<Integer> softViolations, List<Long> routeSearches, List<Long> routeMillis,
        int commands, long millis, boolean truncated, String error) {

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
                factories, colonies, parades, claims, refusals, hardViolations, softViolations, routeSearches, routeMillis, commands, millis, truncated, error);
    }

    public String toJson() { return Json.GSON.toJson(this); }

    public static GameMetrics fromJson(String json) { return Json.GSON.fromJson(json, GameMetrics.class); }
}
