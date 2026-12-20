package com.hf4all.game.bot.goals;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.engine.StateOps;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Q1 (docs/BOT-FUTURES-PLAN.md): the bot's own model of what a Future needs, one recipe per Future the bot plans for. The engine
 * ({@link Futures#evaluate}) stays the only judge of "ready"; it reports its requirement lines as text, so the bot keeps the structure
 * here: the kinds of requirement it can pull towards. {@code FutureRecipesTest} checks the recipes against the engine's verdict.
 *
 * <p>The general conditions of every Future (the card Operational, a Human at its Space, once per player) are not repeated in a recipe.
 * A Future without a recipe is only attempted when the engine reports it ready (as before).
 */
public final class FutureRecipes {
    private FutureRecipes() {}

    public enum Kind {
        /** A promoted Anchored Bernal of ours (a Lab) with a Dirtside Site matching {@link Need#dirtside}. */
        LAB_DIRTSIDE,
        /** The Future card (and a Human) at that Lab's Space (the Freighter Futures). */
        CARD_AT_LAB,
        /** {@link Need#amount} Aquas spent by the attempt. */
        AQUAS
    }

    /** One requirement: its kind, its words and, for a Lab, the Dirtside Sites that satisfy it. */
    public record Need(Kind kind, String text, Predicate<GameMap.Node> dirtside, int amount) {
        static Need lab(String text, Predicate<GameMap.Node> f) { return new Need(Kind.LAB_DIRTSIDE, text, f, 0); }
        static Need cardAtLab() { return new Need(Kind.CARD_AT_LAB, "the card and a Human at that Lab", null, 0); }
    }

    /** A Future the bot plans for: the engine's Future name, whether it is a Casus Belli, its requirements. */
    public record Recipe(String future, boolean casus, List<Need> needs) {
        /** The Lab requirement, or null. */
        public Need lab() {
            for (Need n : needs) if (n.kind() == Kind.LAB_DIRTSIDE) return n;
            return null;
        }
    }

    private static final Map<String, Recipe> BY_NAME = new LinkedHashMap<>();

    private static void add(String future, boolean casus, Need... needs) { BY_NAME.put(future, new Recipe(future, casus, List.of(needs))); }

    static boolean aerostat(GameMap.Node n) { return n.atmo && n.name != null && n.name.toLowerCase(Locale.ROOT).contains("aerostat"); }

    static {
        // Tier A (the Lab Futures): what the bot builds already (a Dirtside Lab), with one more condition on where it anchors.
        add("protium fusion", false, Need.lab("a Lab with an H Dirtside", n -> "H".equals(n.spec)));
        add("mass beam", false, Need.lab("a Lab with an Io or Triton Dirtside",
                n -> n.name != null && (n.name.startsWith("Io:") || n.name.startsWith("Triton:"))));
        add("aerostat", false, Need.lab("a Lab with an Aerostat Dirtside", FutureRecipes::aerostat));
        add("antimatter", false, Need.lab("a Lab with an S Dirtside", n -> "S".equals(n.spec)), Need.cardAtLab());
        add("terraform", false, Need.lab("a Lab with an atmospheric non-Mars Dirtside", n -> n.atmo && !"mars".equals(n.z)), Need.cardAtLab());
        add("uplift", true, Need.lab("a Lab of ours", n -> true), new Need(Kind.CARD_AT_LAB, "a Human at that Lab", null, 0),
                new Need(Kind.AQUAS, "20 Aquas", null, 20));
    }

    /** The recipe of a Future (by the engine's name), or null when the bot does not plan for it. */
    public static Recipe of(String future) { return future == null ? null : BY_NAME.get(future); }

    /** Every recipe (tests). */
    public static java.util.Collection<Recipe> all() { return BY_NAME.values(); }

    /** A Future card of ours on its Purple-Side, not done yet, with its recipe (null when the bot has none). */
    public record Held(String key, int idx, CardInst card, Futures.Def def, Recipe recipe) {}

    /** Our Future cards not done yet, read from the stacks (no state copy: cheap enough for every anchorage choice). */
    public static List<Held> held(GameState g, int me) {
        List<Held> out = new ArrayList<>();
        if (!Futures.enabled(g)) return out;
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                Futures.Def d = Futures.defOf(c);
                if (d == null || hasStar(p, d.name())) continue;
                out.add(new Held(k, i, c, d, of(d.name())));
            }
        }
        return out;
    }

    static boolean hasStar(Player p, String name) {
        if (p.stars != null) for (Player.Star s : p.stars) if (name.equals(s.future)) return true;
        return false;
    }

    /** How far our Bernals are from a Lab whose Dirtside matches {@code f}: 0 such a Lab, 1 an Anchored unpromoted Bernal with one, 2 neither. */
    public static int labStage(GameState g, int me, Predicate<GameMap.Node> f) {
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        int best = 2;
        for (String bk : BernalStack.KEYS) {
            Stack s = p.stacks.get(bk);
            if (!BernalStack.isAnchored(s)) continue;
            boolean match = false;
            for (BernalStack.Dirtside d : BernalStack.dirtsidesOf(g, me, bk)) if (f.test(map.node(d.site()))) { match = true; break; }
            if (!match) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            boolean promoted = bi >= 0 && "p".equals(s.cards.get(bi).side);
            best = Math.min(best, promoted ? 0 : 1);
        }
        return best;
    }

    /** Does any of {@code sites} (Dirtsides an anchorage would give) match {@code f}? */
    public static boolean anyMatch(List<String> sites, Predicate<GameMap.Node> f) {
        GameMap map = GameData.get().map;
        for (String s : sites) if (f.test(map.node(s))) return true;
        return false;
    }
}
