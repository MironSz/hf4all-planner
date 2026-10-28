package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The abilities of the 10 Bernals (Module 2, 2B4). All of them need the Bernal to be Anchored (its supports are gone by then). The White-Side
 * ability is labelled "HOME": it works only while the Bernal is the player's Home Bernal. The Purple-Side ability works while the Bernal is promoted
 * and anchored, anywhere (2B3i: a promoted Home Bernal keeps its Home attributes but loses the "HOME" ability, which is on the White-Side).
 *
 * <p>The printed card texts rule (they are in {@code data/cards.js}); the keys below are what the rules code asks for with {@link #has}:
 * <ul>
 *   <li>{@code crewReactorX} / {@code crewReactorAny} (Antimatter): the Crew has an On-Board Nuclear X / "ANY" reactor ({@code CardInst.onboard}, {@link #sync});</li>
 *   <li>{@code budgetImmune} (Cancer Hospital, Home) / {@code domeVp}, {@code radHard7} (its Purple-Side);</li>
 *   <li>{@code alwaysFirst} (Climate Control, Home, only at the L1 Home Orbit) / {@code dirtsideVp} (+2 VP per Dirtside; also Tourism Hotel);</li>
 *   <li>{@code powersat} (Collimator) with {@code powersatPivot} (Purple); {@code skunkworks} (Pharmaceutics) with {@code academiaLimit} (Purple);</li>
 *   <li>{@code homeBoost} (Lofstrom Loop, Home) and {@code geoBoost} (GEO Elevator, Home, only in GEO): boost to the Home Bernal at no doubling;</li>
 *   <li>{@code landerNormal} (both promoted Lofstrom / GEO): lander burns are normal Burn Spaces for factory-assisted landings and liftoffs;</li>
 *   <li>{@code solarThrust1} / {@code solarThrust2} (Solar Cell Factory): +1 / +2 net thrust for Spacecraft using Solar-Power;</li>
 *   <li>{@code beltSkip} (Tourism Cycler, Home): designate Spacecraft to forgo Belt Rolls in the Earth-zone Radiation Belts;</li>
 *   <li>{@code module0} (Diplomatic): +1 VP per delegate (HOME: in the Ideology of the player colour; Purple-Side: in the whole Assembly), only with Module 0 ({@link #bonusVp}).</li>
 * </ul>
 */
public final class BernalAbilities {

    private BernalAbilities() {}

    /** Node of the L1 Home Orbit (Sun-Earth L1) and of GEO. */
    static final String L1 = "80", GEO = "96";

    /** White-Side ("HOME") abilities by card id. */
    private static final Map<String, List<String>> WHITE = Map.of(
            "M2B170", List.of("crewReactorX"),
            "M2B171", List.of("budgetImmune"),
            "M2B172", List.of("alwaysFirst"),
            "M2B173", List.of("powersat"),
            "M2B174", List.of("module0"),
            "M2B175", List.of("homeBoost"),
            "M2B176", List.of("skunkworks"),
            "M2B177", List.of("solarThrust1"),
            "M2B178", List.of("geoBoost"),
            "M2B179", List.of("beltSkip"));

    /** Purple-Side abilities by card id. */
    private static final Map<String, List<String>> PURPLE = Map.of(
            "M2B170", List.of("crewReactorAny"),
            "M2B171", List.of("domeVp", "radHard7"),
            "M2B172", List.of("dirtsideVp"),
            "M2B173", List.of("powersat", "powersatPivot"),
            "M2B174", List.of("module0"),
            "M2B175", List.of("landerNormal"),
            "M2B176", List.of("skunkworks", "academiaLimit"),
            "M2B177", List.of("solarThrust2"),
            "M2B178", List.of("landerNormal"),
            "M2B179", List.of("dirtsideVp"));

    /** Abilities of a Bernal card on the side it shows, active or not. */
    private static List<String> listed(CardInst c) {
        return ("p".equals(c.side) ? PURPLE : WHITE).getOrDefault(c.id, List.of());
    }

    /** Why the ability {@code key} of Bernal stack {@code bk} is not active, or null when it is. */
    static String inactiveReason(GameState g, Player p, String bk, CardInst card, String key) {
        Stack s = p.stacks.get(bk);
        if (!BernalStack.isAnchored(s)) return "the Bernal is not Anchored";
        boolean white = !"p".equals(card.side);
        boolean home = BernalStack.isHomeOrbit(s.node);
        if (white && !home) return "HOME: it works only as your Home Bernal (anchored in a Home Orbit)";
        if (key.equals("alwaysFirst") && !L1.equals(s.node)) return "only at the L1 Home Orbit";
        if (key.equals("geoBoost") && !GEO.equals(s.node)) return "only in GEO";
        if (key.equals("module0") && g.assembly == null) return "Module 0 is not played";
        return null;
    }

    /** Does the player have the ability {@code key} (an Anchored Bernal of theirs shows it and its conditions hold)? */
    public static boolean has(GameState g, Player p, String key) {
        if (!StateOps.hasModule(g, "m2")) return false;
        for (String bk : BernalStack.KEYS) {
            Stack s = p.stacks.get(bk);
            if (s == null) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            if (bi < 0) continue;
            CardInst c = s.cards.get(bi);
            if (listed(c).contains(key) && inactiveReason(g, p, bk, c, key) == null) return true;
        }
        return false;
    }

    /** Does any player other than {@code p} have the ability? */
    public static boolean hasOpponent(GameState g, Player p, String key) {
        for (Player q : g.players) if (q != p && has(g, q, key)) return true;
        return false;
    }

    /** One ability line of a Bernal for the client: the printed text, whether it works now and, if not, why. */
    public record Line(String bernal, String card, String name, String text, String side, boolean active, String why) {}

    /** The ability of each of the player's Bernal cards, as the client shows it (active / inactive with the reason). */
    public static List<Line> lines(GameState g, Player p) {
        List<Line> out = new ArrayList<>();
        if (!StateOps.hasModule(g, "m2")) return out;
        for (String bk : BernalStack.KEYS) {
            Stack s = p.stacks.get(bk);
            if (s == null) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            if (bi < 0) continue;
            CardInst c = s.cards.get(bi);
            CardStats st = Cards.stats(c);
            List<String> keys = listed(c);
            String why = null;
            boolean active = !keys.isEmpty();
            for (String k : keys) {
                String w = inactiveReason(g, p, bk, c, k);
                if (w != null) { active = false; why = w; break; }
            }
            if (keys.isEmpty()) { active = false; why = "no ability"; }
            out.add(new Line(bk, c.id, st.name, st.text, "p".equals(c.side) ? "p" : "w", active, why));
        }
        return out;
    }

    /** The active ability keys of every player (for the client's own checks of privileges and limits). */
    public static List<String> activeKeys(GameState g, Player p) {
        List<String> out = new ArrayList<>();
        if (!StateOps.hasModule(g, "m2")) return out;
        for (String bk : BernalStack.KEYS) {
            Stack s = p.stacks.get(bk);
            if (s == null) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            if (bi < 0) continue;
            CardInst c = s.cards.get(bi);
            for (String k : listed(c)) if (inactiveReason(g, p, bk, c, k) == null && !out.contains(k)) out.add(k);
        }
        return out;
    }

    /**
     * Bring the derived card properties in line with the abilities (called from {@link StateOps#cleanupStacks}): the Crew's On-Board reactor
     * (Antimatter Factory / Lab), rad-hard 7 of the Crew and Human Colonists (Cancer Lab), and the 1st Player (Climate Control at L1).
     */
    public static void sync(GameState g) {
        if (!StateOps.hasModule(g, "m2")) return;
        for (Player p : g.players) {
            String reactor = has(g, p, "crewReactorAny") ? "any" : has(g, p, "crewReactorX") ? "x" : null;
            Integer rad = has(g, p, "radHard7") ? 7 : null;
            for (Player q : g.players) {
                for (String k : StateOps.STACKS) {
                    Stack s = q.stacks.get(k);
                    if (s == null) continue;
                    for (CardInst c : s.cards) {
                        if (c.crew != null && c.crew.equals(p.crew)) { c.onboard = reactor; c.radMin = rad; }
                        else if (Colonists.isColonist(c) && q == p && Colonists.isHuman(g, c)) c.radMin = rad;
                        else if (Colonists.isColonist(c) && q == p) c.radMin = null;
                    }
                }
            }
        }
        // The 1st Player (2B4c): the Climate Control Bernal's owner at L1 supersedes all claimants.
        Integer first = null;
        for (int pi : StateOps.order(g)) if (has(g, g.players.get(pi), "alwaysFirst")) { first = pi; break; }
        if (first != null) {
            if (g.firstBase == null) g.firstBase = g.firstPlayer;
            if (g.yearFirst == null && first != g.firstPlayer) g.yearFirst = g.firstPlayer; // the year's Turn order stays (D)
            g.firstPlayer = first;
        } else if (g.firstBase != null) {
            if (g.yearFirst == null && !g.firstBase.equals(g.firstPlayer)) g.yearFirst = g.firstPlayer;
            g.firstPlayer = g.firstBase;
            g.firstBase = null;
        }
    }

    /** VP the player's promoted Bernals give at the end (2B4c, 2B4j): +2 per Dirtside for this Bernal, and the Cancer Lab's +1 per Colony dome (2B4b). */
    public static int bonusVp(GameState g, Player p) {
        if (!StateOps.hasModule(g, "m2")) return 0;
        int vp = 0;
        for (String bk : BernalStack.KEYS) {
            Stack s = p.stacks.get(bk);
            if (s == null) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            if (bi < 0) continue;
            CardInst c = s.cards.get(bi);
            if (g.assembly != null && listed(c).contains("module0") && inactiveReason(g, p, bk, c, "module0") == null) {
                // Diplomatic (Module 0, M2d): HOME - delegates in the Ideology of your player colour; Purple-Side - all your delegates in the Assembly
                vp += "p".equals(c.side) ? Politics.delegates(g, p.idx) : Politics.count(g, Politics.factionIdeology(p), p.idx);
            }
            if (listed(c).contains("dirtsideVp") && inactiveReason(g, p, bk, c, "dirtsideVp") == null) vp += 2 * BernalStack.dirtsidesOf(g, p.idx, bk).size();
            if (listed(c).contains("domeVp") && inactiveReason(g, p, bk, c, "domeVp") == null) {
                for (String id : StateOps.siteIds(g)) {
                    var site = g.sites.get(id);
                    if (site.colony && site.claim != null && site.claim == p.idx) vp++;
                }
                for (String k2 : BernalStack.KEYS) if (BernalStack.isAnchored(p.stacks.get(k2))) vp++;
            }
        }
        return vp;
    }

    /** Extra net thrust a Spacecraft that uses Solar-Power gets (Solar Cell Factory: +1 Home, +2 Purple; the Purple-Side wins when both are shown). */
    public static int solarThrust(GameState g, Player p) {
        return has(g, p, "solarThrust2") ? 2 : has(g, p, "solarThrust1") ? 1 : 0;
    }

    /** The Epic Hazard that anchoring in a Home Orbit needs (Lofstrom Loop Microgravity, GEO Elevator Bernal; 2B4f, 2B4i). */
    public static boolean anchoringNeedsEpicHazard(GameState g, Player p, String bk) {
        Stack s = p.stacks.get(bk);
        if (s == null || !BernalStack.isHomeOrbit(s.node)) return false;
        int bi = BernalStack.indexOfCard(s.cards);
        if (bi < 0) return false;
        String id = s.cards.get(bi).id;
        return "M2B175".equals(id) || "M2B178".equals(id);
    }

    /** Is the GEO Elevator Bernal being anchored in GEO (it builds the GEO Space Elevator, 1B9e)? HOOK for the shared Modules 1+2 part. */
    public static boolean buildsGeoElevator(GameState g, Player p, String bk) {
        Stack s = p.stacks.get(bk);
        int bi = s == null ? -1 : BernalStack.indexOfCard(s.cards);
        return bi >= 0 && "M2B178".equals(s.cards.get(bi).id) && GEO.equals(s.node);
    }

    static com.hf4all.game.data.CardDb db() { return GameData.get().cards; }
}
