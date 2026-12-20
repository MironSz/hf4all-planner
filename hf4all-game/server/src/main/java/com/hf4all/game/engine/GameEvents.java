package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Typed game events, emitted where the rule happens (history store, 2026-12-15): one map per event, {@code {turnNo, year, seat, type, ...}}, appended
 * to {@link GameState#events} - a transient buffer that a recorder sets before a command and takes after it (a refused command's events are dropped
 * with its rollback). The buffer is null on every copy of a state (Gson skips transient fields), so the bots' dry simulations never emit, and an
 * emission never changes the state: a game with or without a recorder plays the same.
 *
 * <p>The types and their fields (every event also has {@code turnNo, year, seat, type}; the recorder adds {@code gameId, seq, cmd}):
 * <ul>
 * <li>{@code TurnStart}, {@code YearStart} (seat null), {@code GameOver} ({@code scores}).</li>
 * <li>{@code Op}: an Operation was done ({@code op}: the Operation id, as {@code Turn.op}).</li>
 * <li>{@code Fundraise}: {@code income, elect?}.</li>
 * <li>{@code Boost}: {@code cards} (card ids, "crew" / "water" / "isotope" for the others), {@code cost}, {@code figure?}.</li>
 * <li>{@code Industrialize}: {@code site, spec, free}; then {@code FactoryBuilt}: {@code site, spec, how} ("industrialize" / "mobile"); {@code FactoryLost}: {@code site, spec, why}.</li>
 * <li>{@code EtProduce}: {@code site, spec, card, deck, side} ("b": a Black-Side made), {@code stack}, {@code extra} (an Engineer's extra card ids).</li>
 * <li>{@code Promote}: {@code card, deck, from, to, cardKind, kind} ("tw": a TW Thruster, "bernal", "other"), {@code site, stack}.</li>
 * <li>{@code Anchor}: {@code bernal} (stack key), {@code card, node, home} (the player's first Anchored Bernal); {@code Unanchor}: {@code bernal, node}.</li>
 * <li>{@code Flight}: a Spacecraft takes off ({@code Movement.start}): {@code craft, node, thruster} (card id, "crew" for the Crew), {@code thrusterSide, crew}
 * (the Crew's engine), {@code net, fuelPerBurn, afterburn, cards} (the full stack, {@link #cards}), {@code blackSides}.</li>
 * <li>{@code Burn}: the move ended ({@code Movement.end}) or its craft was lost: {@code craft, thruster, crew, from, to, burns, landerBurns, fuelSteps,
 * landed} (it ended with a landing on a Site), {@code liftoff} (it started on a Site), {@code lost}.</li>
 * <li>{@code ColonistFreeAction}: {@code profession, what, node}.</li>
 * <li>{@code Contract} (Module 4): {@code what} ("won" with {@code bid, deadline, advance}; "late", "default", "fulfilled" with {@code vp, late}; "paidOff"), {@code card}.</li>
 * </ul>
 * The bot side adds its own types (the GW goal's stages) through the recorder.
 */
public final class GameEvents {

    private GameEvents() {}

    /** One event under construction; {@link #OFF} when nothing records (every put is then a no-op). */
    public static final class Ev {
        private final Map<String, Object> m;
        Ev(Map<String, Object> m) { this.m = m; }
        /** Add a field (null values are left out). */
        public Ev put(String k, Object v) { if (m != null && v != null) m.put(k, v); return this; }
        public boolean on() { return m != null; }
    }

    private static final Ev OFF = new Ev(null);

    /** Is a recorder listening on this state? Use it to skip building costly fields. */
    public static boolean on(GameState g) { return g.events != null; }

    /** Start an event of {@code type} for {@code seat} (null: no seat) at the current position. */
    public static Ev emit(GameState g, String type, Integer seat) {
        if (g.events == null || g.sim != null) return OFF;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("turnNo", g.turnNo);
        m.put("year", g.year);
        m.put("seat", seat);
        m.put("type", type);
        g.events.add(m);
        return new Ev(m);
    }

    /** The cards of a stack as {@code [{id, side, uid}]} ({@code crew} for the Crew card: its Crew id; {@code nonOp} when declared). */
    public static List<Map<String, Object>> cards(List<CardInst> cs) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CardInst c : cs) out.add(card(c));
        return out;
    }

    public static Map<String, Object> card(CardInst c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id);
        if (c.side != null) m.put("side", c.side);
        if (c.uid != null) m.put("uid", c.uid);
        if (c.crew != null) m.put("crew", c.crew);
        if (Boolean.TRUE.equals(c.nonOp)) m.put("nonOp", true);
        return m;
    }

    /** The patent deck of a card id ("gw", "freighter", "bernal", ...), null for the Crew or an unknown id. */
    public static String deck(String id) {
        if (id == null || "crew".equals(id)) return null;
        CardDb db = GameData.get().cards;
        return db.def(id) == null ? null : db.deckOf(id);
    }

    /** {@code FactoryLost}: the Factory on {@code site} is gone ({@code why}); the seat is its Claim's owner. */
    static void factoryLost(GameState g, String site, String why) {
        if (!on(g)) return;
        com.hf4all.game.model.Site s = g.sites.get(site);
        emit(g, "FactoryLost", s == null ? null : s.claim).put("site", site).put("spec", GameData.get().map.node(site).spec).put("why", why);
    }

    /**
     * {@code Burn}: the move of {@code m} ended ({@code lost}: its craft was destroyed on the way); {@code r} is its stack (null when lost),
     * {@code fuelSteps} the Fuel steps expended.
     */
    static void burn(GameState g, Player p, com.hf4all.game.model.MoveState m, Stack r, int fuelSteps, boolean lost) {
        if (!on(g) || m == null) return;
        CardInst t = byUid(r, m.thrusterUid);
        var map = GameData.get().map;
        double lander = 0;
        for (int i = 1; i < m.path.size(); i++) { var n = map.node(m.path.get(i)); if (n != null) lander += n.land; }
        emit(g, "Burn", p.idx).put("craft", m.craft == null ? "rocket" : m.craft).put("thruster", t == null ? null : t.id).put("crew", t == null ? null : t.isCrew())
                .put("thrusterSide", t == null ? null : t.side).put("thrusterDeck", t == null ? null : deck(t.id))
                .put("from", m.start).put("to", m.node).put("burns", m.burnsUsed).put("landerBurns", lander).put("fuelSteps", fuelSteps)
                .put("landed", m.landed).put("liftoff", m.start != null && map.isSite(m.start)).put("lost", lost ? Boolean.TRUE : null);
    }

    /** The card with this uid in the stack, or null. */
    static CardInst byUid(Stack s, Integer uid) {
        if (s == null || uid == null) return null;
        for (CardInst c : s.cards) if (uid.equals(c.uid)) return c;
        return null;
    }

    /** {@code Flight}: the Spacecraft on stack {@code ck} takes off with thruster {@code thrusterUid}. */
    static void flight(GameState g, Player p, String ck, Integer thrusterUid, int net, double fuelPerBurn, boolean afterburn) {
        if (!on(g)) return;
        Stack s = p.stacks.get(ck);
        CardInst t = byUid(s, thrusterUid);
        int black = 0;
        if (s != null) for (CardInst c : s.cards) if ("b".equals(c.side)) black++;
        emit(g, "Flight", p.idx).put("craft", ck).put("node", s == null ? null : s.node)
                .put("thruster", t == null ? null : t.id).put("thrusterSide", t == null ? null : t.side).put("thrusterDeck", t == null ? null : deck(t.id)).put("crew", t != null && t.isCrew())
                .put("net", net).put("fuelPerBurn", fuelPerBurn).put("afterburn", afterburn)
                .put("cards", s == null ? List.of() : cards(s.cards)).put("blackSides", black);
    }
}
