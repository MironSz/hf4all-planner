package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Currency;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What one prospect of the kit is worth from a Space (the user's formula of 2026-11-04). Only the Sites the engine offers enter it:
 * {@code Operations.prospectOptions} on the kit's stack standing there, so the ISRU, the Hydration, the Size Roll modifiers and the rerolls are
 * the engine's, with what flies along counted as Colocated.
 * <pre>
 *   s(i) = clamp((Size - mod) / 6, 0, 1), 1 when the Site cannot fail       the Size Roll: d6 + mod <= Size
 *   P(i) = 1 - (1 - s)^(1 + r)                                              r: rerolls of this roll
 *   S    = 1 + (6 - Size) / 5 up to Size 6, else 1                          Size 1 = 2: a small Site needs no big landing engine
 *   T    = (1 + our cards of the Site's type) / (1 + our cards of the most numerous type)
 *   V(i) = S x T, 0 when no engine of the ship can land there
 *   Q    = sum over V descending of V(k) x P(k) x product(j before k)(1 - P(j))    the value of the best Claim
 *   X    = sum(P) - P(at least one Claim)                                   the Claims beyond the first
 *   price = vp(prospectStake x (1 - Q)) - vp(X)                             lower is better
 * </pre>
 * Rerolls: a buggy (I6b) one on every roll; a card with {@code reroll} (I6a, chosen after all rolls) and the Blink Telescope (the first
 * Site of the Operation) one on the target of the highest V that can fail, which is where {@link #order} sends them. A Size 1 Site at a chance
 * of one half gives Q = 1, as a Size 6 does: that is the calibration.
 */
public final class ProspectOdds {

    /** One Size Roll of an Operation: its base chance, the rerolls it has of its own (a buggy's), its value V. */
    record Roll(String id, double s, int rerolls, double value) {
        double p(int extra) { return 1 - Math.pow(1 - s, 1 + rerolls + extra); }
    }

    /** One Operation read: the Sites it rolls for, Q, X, the chances of a Claim and of a Claim we can land on, the target of the highest V. */
    public record Reading(List<String> targets, double q, double x, double pAny, double pLand, String best) {
        static final Reading NONE = new Reading(List.of(), 0, 0, 0, 0, null);

        /** The Operations until the first Claim, the Size Rolls of the stage reading. */
        public double tries() { return pAny <= 1e-9 ? 6 : Math.min(6, 1 / pAny); }

        /** The term of the Site's rank: {@code vp(stake x (1 - Q)) - vp(X)}. */
        public double price(Currency cur, double stake) { return cur.vp(stake * (1 - q)) - cur.vp(x); }
    }

    private final GameState g;
    private final Player player;
    private final Stack stack;
    private final String robonaut;
    private final boolean luna;
    private final Map<String, Integer> types;
    private final int topType;

    private ProspectOdds(GameState g, int me, Player player, Stack stack, String robonaut, boolean luna) {
        this.g = g;
        this.player = player;
        this.stack = stack;
        this.robonaut = robonaut;
        this.luna = luna;
        this.types = typeCounts(g, me);
        this.topType = top(types);
    }

    /**
     * The kit as it will fly: a copy of the player whose Rocket holds {@code aboard} and what the Rocket holds now, moved from Space to Space by
     * {@link #read}. No trip is planned for Luna (the baton moves every year).
     */
    static ProspectOdds planned(GameState g, int me, FactoryKitGoal.Kit kit, List<CardInst> aboard) {
        Player p = g.players.get(me);
        Player probe = com.hf4all.game.model.StateCopy.copy(p);
        Stack s = Stack.at(p.stacks.rocket == null ? StateOps.bankNode(p) : p.stacks.rocket.node);
        Set<Integer> seen = new HashSet<>();
        List<CardInst> all = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) all.add(o.card());
        all.addAll(aboard);
        if (p.stacks.rocket != null) all.addAll(p.stacks.rocket.cards);
        for (CardInst c : all) if (c.uid == null || seen.add(c.uid)) s.cards.add(c);
        probe.stacks.rocket = s;
        return new ProspectOdds(g, me, probe, s, robonautOf(kit), false);
    }

    /**
     * The Rocket where it stands: the real position, Luna as the 1st Player. On a copy of the player and its Rocket: {@link #read} moves the
     * probe's stack to the Space it reads (sim-vs-real 01: {@code GwRocketGoal.certainTarget} read the kit's Site with the live Rocket, the
     * Rocket of the planner's position stood on Hygiea #480 one leg early and the real Turn sent a prospect from Hohmann #86, refused).
     */
    static ProspectOdds now(GameState g, int me, Stack rocket, FactoryKitGoal.Kit kit) {
        Player p = g.players.get(me);
        Player probe = com.hf4all.game.model.StateCopy.copy(p);
        Stack s = com.hf4all.game.model.StateCopy.copy(rocket);
        probe.stacks.rocket = s;
        return new ProspectOdds(g, me, probe, s, robonautOf(kit), g.firstPlayer == me);
    }

    private static String robonautOf(FactoryKitGoal.Kit kit) {
        for (GoodRocketGoal.Owned o : kit.cards()) if ("robonaut".equals(o.deck())) return o.card().id;
        return null;
    }

    /** The kit's robonaut prospecting from {@code node}: the engine's option, null when it has none there. */
    private Operations.ProspectOpt option(String node) {
        stack.node = node;
        for (Operations.ProspectOpt o : Operations.prospectOptions(g, player, "rocket"))
            if (stack.cards.get(o.idx).id.equals(robonaut)) return o;
        return null;
    }

    /** The kit's stack landed on {@code node}: can it do without a liftoff reserve ({@link RocketKit#needsNoReserve})? */
    boolean needsNoReserve(String node) {
        stack.node = node;
        return RocketKit.needsNoReserve(g, player, stack, node);
    }

    /** The Operation from {@code node}, with {@code lands} saying which Sites the ship can land on (V = 0 for the others). */
    public Reading read(String node, Predicate<GameMap.Node> lands) {
        Operations.ProspectOpt opt = option(node);
        if (opt == null) return Reading.NONE;
        boolean buggy = opt.kinds != null && opt.kinds.contains("buggy");
        List<Roll> rolls = new ArrayList<>();
        for (String id : opt.targets) {
            if (luna || !Operations.isLuna(id)) rolls.add(roll(g, player, types, topType, node, id, opt.raygun, buggy ? 1 : 0, lands));
        }
        return read(rolls, Boolean.TRUE.equals(opt.reroll), opt.raygun && StateOps.privilegeActive(g, player, "blinkTelescope"));
    }

    private static Roll roll(GameState g, Player p, Map<String, Integer> types, int top, String node, String id, boolean raygun, int rerolls, Predicate<GameMap.Node> lands) {
        GameMap.Node t = GameData.get().map.node(id);
        double s = Operations.sureProspect(t) ? 1 : chance(t.size, Operations.sizeRollMod(g, p, node, id, raygun));
        return new Roll(id, s, rerolls, lands.test(t) ? sizeWorth(t.size) * typeWorth(t, types, top) : 0);
    }

    /** The formula on the rolls of one Operation. */
    static Reading read(List<Roll> rolls, boolean cardReroll, boolean blink) {
        List<Roll> sorted = sorted(rolls);
        int extra = (cardReroll ? 1 : 0) + (blink ? 1 : 0);
        double q = 0, none = 1, noLanding = 1, sum = 0;
        String best = null;
        List<String> targets = new ArrayList<>();
        for (Roll r : sorted) {
            double p = r.p(extra > 0 && r.s() < 1 ? extra : 0);
            if (r.s() < 1) extra = 0;
            q += r.value() * p * none;
            none *= 1 - p;
            sum += p;
            if (r.value() > 0) {
                noLanding *= 1 - p;
                if (best == null) best = r.id();
            }
            targets.add(r.id());
        }
        return new Reading(targets, q, sum - (1 - none), 1 - none, 1 - noLanding, best);
    }

    /** By V, highest first; of equal V the better chance first, so a reroll goes to the first that can fail. */
    private static List<Roll> sorted(List<Roll> rolls) {
        List<Roll> out = new ArrayList<>(rolls);
        out.sort(Comparator.comparingDouble((Roll r) -> -r.value()).thenComparingDouble(r -> -r.s()));
        return out;
    }

    /**
     * The targets of the Operation in the order the rerolls should take them, the highest V that can fail first: the Blink Telescope rerolls
     * the first Site of the Operation and the engine takes this list as its Nanites' preference. {@code ClaimLeaf} sends them so.
     */
    public static List<String> order(GameState g, int me, String node, List<String> ids, boolean raygun, Predicate<GameMap.Node> lands) {
        Map<String, Integer> types = typeCounts(g, me);
        int top = top(types);
        List<Roll> rolls = new ArrayList<>();
        for (String id : ids) rolls.add(roll(g, g.players.get(me), types, top, node, id, raygun, 0, lands));
        List<Roll> sorted = sorted(rolls);
        List<String> out = new ArrayList<>();
        for (Roll r : sorted) if (r.s() < 1) out.add(r.id());
        for (Roll r : sorted) if (r.s() >= 1) out.add(r.id());
        return out;
    }

    /** The chance of each target's own Size Roll from {@code node} (1 for a Site that cannot fail), without rerolls, in the order of {@code ids}. */
    public static java.util.LinkedHashMap<String, Double> chances(GameState g, int me, String node, List<String> ids, boolean raygun) {
        java.util.LinkedHashMap<String, Double> out = new java.util.LinkedHashMap<>();
        Player p = g.players.get(me);
        for (String id : ids) {
            GameMap.Node t = GameData.get().map.node(id);
            out.put(id, Operations.sureProspect(t) ? 1.0 : chance(t.size, Operations.sizeRollMod(g, p, node, id, raygun)));
        }
        return out;
    }

    /** A Claim of ours: nothing left to roll, its Size still spares the landing engine; its type is no longer a reason to fly elsewhere. */
    public static Reading ownClaim(GameMap.Node n) {
        return new Reading(List.of(n.id), sizeWorth(n.size), 0, 1, 1, n.id);
    }

    /** The chance of one Size Roll of {@code mod} on a Site of {@code size}: the engine succeeds on d6 + mod <= size, so a minus helps. */
    static double chance(int size, int mod) {
        return Math.max(0, Math.min(1, (size - mod) / 6.0));
    }

    /** S: what the Size spares of the landing engine, 2 for Size 1 down to 1 for Size 6 and above. */
    static double sizeWorth(int size) {
        return size >= 6 ? 1 : 1 + (6 - size) / 5.0;
    }

    /** T: a Factory is worth what it can make of the cards we hold. */
    static double typeWorth(GameMap.Node t, Map<String, Integer> types, int top) {
        return (1.0 + types.getOrDefault(t.spec, 0)) / (1.0 + top);
    }

    private static int top(Map<String, Integer> types) {
        int top = 0;
        for (int n : types.values()) top = Math.max(top, n);
        return top;
    }

    /** Our cards by the spectral type of their Black-Side, in the Hand and in our stacks. */
    static Map<String, Integer> typeCounts(GameState g, int me) {
        Player p = g.players.get(me);
        List<String> ours = new ArrayList<>(p.hand);
        for (String k : StateOps.STACKS) {
            Stack st = p.stacks.get(k);
            if (st != null) for (CardInst c : st.cards) if (c.crew == null) ours.add(c.id);
        }
        Map<String, Integer> out = new HashMap<>();
        for (String id : ours) {
            CardDb.CardDef def = GameData.get().cards.def(id);
            if (def != null && def.b != null && def.b.spec != null && !Contracts.isContract(id)) out.merge(def.b.spec, 1, Integer::sum);
        }
        return out;
    }
}
