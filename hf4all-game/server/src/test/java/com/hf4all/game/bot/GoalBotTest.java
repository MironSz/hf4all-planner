package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

/** Three goal bots with one trivial goal (hold 30 Aquas) play the standard game to the end through the factory overload. */
class GoalBotTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void threeGoalBotsPlayAFullGame() {
        DecisionLog log = new DecisionLog();
        BotGame.Result r;
        try {
            r = BotGame.play(BotGame.Config.standard(7), List.of(BotParams.defaults()), log, 200_000,
                    (seat, params, routes, l) -> new GoalBot(seat, params, routes, l, List.of(new com.hf4all.game.bot.goals.leaf.AquasLeaf(30, params))));
        } finally {
            log.writeTo(Path.of("target", "goal-bot-game-7.log"));
        }
        GameState g = r.state();
        assertNotNull(g.gameOver, "the game ended");
        assertEquals(3, r.scores().size());
        assertEquals(0, log.refusals(), "no command was refused by the engine (see target/goal-bot-game-7.log)");
        assertEquals(0, log.hardViolations(), "no hard invariant was hit");
        String text = log.text();
        assertTrue(text.contains(" plan: "), "the plans are logged");
        assertTrue(text.contains("      ~ "), "the engine's log lines follow the commands");
        assertTrue(text.contains("plan memory"), "a stored plan is reused");
        assertTrue(g.year >= 84, "7 cycles were played: year " + g.year);
    }

    /** The year each seat anchored its Home Bernal, read from the accepted ops.anchor commands of the log ("Y12 t3 P1 P1 > ops.anchor"). */
    static java.util.Map<Integer, Integer> anchoringYears(DecisionLog log) {
        java.util.Map<Integer, Integer> out = new java.util.TreeMap<>();
        java.util.regex.Pattern pat = java.util.regex.Pattern.compile("^\\s+Y(\\d+) t\\d+ P\\d+ P(\\d+) > ops\\.anchor ");
        List<String> lines = log.lines();
        for (int i = 0; i < lines.size(); i++) {
            java.util.regex.Matcher m = pat.matcher(lines.get(i));
            if (!m.find() || lines.get(i).contains("REFUSED")) continue;
            out.putIfAbsent(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
        }
        return out;
    }

    /** The opening of the standard game; the whole of it takes a quarter of an hour: {@link GoalBotFullGameChecks}. */
    @Test
    void standardGoalsAnchorHomeBernals() {
        Standard s = standardGame(30);
        assertTrue(s.result().truncated() && s.result().state().year >= 30, "stopped at year 30: " + s.result().state().year);
    }

    /** A standard game with the standard goals, played until {@code untilYear}, and what any part of it must show. */
    record Standard(BotGame.Result result, DecisionLog log) {}

    static Standard standardGame(int untilYear) {
        DecisionLog log = new DecisionLog();
        BotGame.Result r;
        List<RoutePlanner> planners = new java.util.ArrayList<>();
        try {
            r = BotGame.play(BotGame.Config.standard(7), List.of(BotParams.defaults()), log, 200_000, Long.MAX_VALUE, untilYear, (seat, params, routes, l) -> {
                planners.add(routes);
                List<Goal> goals = new java.util.ArrayList<>(com.hf4all.game.bot.goals.Goals.standard(params));
                return new GoalBot(seat, params, routes, l, goals);
            });
        } finally {
            log.writeTo(Path.of("target", "goal-bot-standard-7.log"));
        }
        assertEquals(0, log.refusals(), "no command was refused by the engine (see target/goal-bot-standard-7.log)");
        assertEquals(0, log.hardViolations(), "no hard invariant was hit");
        java.util.Map<Integer, Integer> years = anchoringYears(log);
        System.out.println("Home Bernals anchored (seat -> year): " + years);
        long early = years.values().stream().filter(y -> y <= 30).count();
        for (RoutePlanner rp : planners) if (rp instanceof InProcessRoutePlanner ip) System.out.println("route searches " + ip.searches() + " in " + ip.millis() + " ms");
        System.out.println("game " + r.millis() + " ms, " + r.commands() + " commands");
        vpEvents(log).forEach(System.out::println);
        assertTrue(early >= 2, "at least two Home Bernals anchored by year 30: " + years);
        return new Standard(r, log);
    }

    /** The glory chits taken and the Claims placed, with the year ("Y26 P0: ... takes the Jupiter glory chit!"). */
    static List<String> vpEvents(DecisionLog log) {
        List<String> out = new java.util.ArrayList<>();
        String where = "";
        for (String line : log.lines()) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s+(Y\\d+) t\\d+ P\\d+ (P\\d+) > ").matcher(line);
            if (m.find()) where = m.group(1) + " " + m.group(2);
            String t = line.trim();
            if (t.startsWith("~ ") && (t.contains("glory chit!") || t.contains("Ticker tape parade") || (t.contains(" claims ") && t.endsWith("!")) || t.contains("builds a Factory"))) out.add(where + ": " + t.substring(2));
        }
        return out;
    }
}
