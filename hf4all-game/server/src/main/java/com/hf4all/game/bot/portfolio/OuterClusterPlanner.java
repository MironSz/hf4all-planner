package com.hf4all.game.bot.portfolio;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Far-ahead planner for Outer-System Bernal Anchorages (Jupiter zone and beyond).
 *
 * <p>Identifies valid non-Home Bernal anchorage orbits in Jupiter, Saturn, Uranus, or Neptune
 * that are Adjacent to 3+ high-hydration Sites (target avg hydration >= 3), scoring them by:
 * <ul>
 *   <li>existing own Factories / Claims already at the cluster,</li>
 *   <li>number of viable high-hydration Sites (unbusted, non-Kreutz, accessible),</li>
 *   <li>spectral diversity contributed toward the 3+ distinct-types objective,</li>
 *   <li>match with our 2nd Bernal's Promotion Dome (so anchoring + colonizing one Dirtside promotes it to a Lab!).</li>
 * </ul>
 */
public final class OuterClusterPlanner {

    public static final Set<String> OUTER_ZONES = Set.of("jupiter", "saturn", "uranus", "neptune");

    public record Cluster(
            String anchorage,
            String zone,
            List<String> targetSites,      // ordered best sites to industrialize around this anchorage
            int ownFactoriesHere,
            int ownClaimsHere,
            double avgHydration,
            int totalTop3Hydration,
            Set<String> distinctSpecs,
            boolean matchesSecondBernalDome,
            double score) {}

    private OuterClusterPlanner() {}

    /** Returns the highest-value Outer-System Bernal Cluster for {@code seat} (with hysteresis toward {@code prevAnchorage}). */
    public static Cluster chooseCluster(GameState g, int seat, Regime regime, ShadowPrices prices, String prevAnchorage) {
        List<Cluster> all = rankClusters(g, seat, regime, prices, prevAnchorage);
        return all.isEmpty() ? null : all.get(0);
    }

    public static List<Cluster> rankClusters(GameState g, int seat, Regime regime, ShadowPrices prices, String prevAnchorage) {
        GameMap map = GameData.get().map;
        Player p = g.players.get(seat);
        CardDb.Dome secondDome = secondBernalDome(p);
        List<Cluster> out = new ArrayList<>();

        for (GameMap.Node n : map.nodes().values()) {
            if (!OUTER_ZONES.contains(n.z)) continue;
            if (n.isSite() || "decorative".equals(n.t) || n.haz != null || n.land > 0) continue;
            if (BernalStack.isHomeOrbit(n.id)) continue;
            if (SpaceCraftHelper.bernalOccupied(g, n.id) && !ownBernalAt(p, n.id)) continue;

            List<String> adj = map.adjacentSites(n.id);
            if (adj.size() < 3) continue;

            List<GameMap.Node> viable = new ArrayList<>();
            int ownFac = 0, ownClaims = 0;
            boolean domeMatch = false;

            for (String sid : adj) {
                GameMap.Node sn = map.node(sid);
                if (sn == null || !sn.isSite() || Operations.isLuna(sid)) continue;
                if ("Kreutz Sungrazer".equals(sn.name)) continue;
                Site st = g.sites.get(sid);
                if (st != null && st.busted) continue;
                if (st != null && st.claim != null && st.claim != seat) continue;
                if (st != null && st.claim != null && st.claim == seat) {
                    ownClaims++;
                    if (st.factory) ownFac++;
                }
                viable.add(sn);
                if (secondDome != null && matchesDome(sn, secondDome)) domeMatch = true;
            }
            if (viable.size() < 3) continue;

            // Sort viable sites: own factories first, own claims next, then highest water + landable size (<=7 strongly preferred!) + new spec
            viable.sort(Comparator.comparingInt((GameMap.Node sn) -> {
                Site st = g.sites.get(sn.id);
                if (st != null && st.factory && st.claim != null && st.claim == seat) return 0;
                if (st != null && st.claim != null && st.claim == seat) return 1;
                return 2;
            }).thenComparing(Comparator.comparingInt((GameMap.Node sn) -> sn.water * 12
                    + (sn.size <= 5 ? 10 : sn.size <= 7 ? 6 : sn.size == 8 ? 0 : -12)
                    + (secondDome != null && matchesDome(sn, secondDome) ? 8 : 0)
                    + (regime.factorySpecs.contains(sn.spec) ? 0 : 5)).reversed()));

            int count = Math.min(4, viable.size());
            List<String> targetSites = new ArrayList<>(count);
            Set<String> specs = new HashSet<>();
            int hydSum = 0;
            int top3Hyd = 0;
            int easyCount = 0;
            for (int i = 0; i < count; i++) {
                GameMap.Node sn = viable.get(i);
                targetSites.add(sn.id);
                if (sn.spec != null) specs.add(sn.spec);
                hydSum += sn.water;
                if (i < 3) top3Hyd += sn.water;
                if (sn.size <= 6) easyCount++;
            }
            double avgHyd = count > 0 ? (double) hydSum / count : 0.0;
            double top3Avg = top3Hyd / 3.0;
            if (top3Avg < 2.95) continue; // Strictly require avg Hydration >= 3.0 across top 3 sites!

            // Score: STRONGLY prefer Saturn (623/1197: 5+ size 1-5, hyd-4 moons, ZERO Jupiter radiation belt, sub+astro+atmo domes!) and Jupiter!
            double zoneEase = switch (n.z) {
                case "saturn" -> 22.0;
                case "jupiter" -> 16.0;
                case "uranus" -> 3.0;
                default -> 0.0;
            };
            int newSpecs = 0;
            for (String sp : specs) if (!regime.factorySpecs.contains(sp)) newSpecs++;

            double score = top3Hyd * 2.5
                    + 8.0
                    + ownFac * 16.0
                    + ownClaims * 7.0
                    + newSpecs * 4.0
                    + easyCount * 5.0
                    + zoneEase
                    + (domeMatch ? 24.0 : 0.0)
                    + (n.id.equals(prevAnchorage) ? 6.0 : 0.0);

            out.add(new Cluster(n.id, n.z, List.copyOf(targetSites), ownFac, ownClaims, avgHyd, top3Hyd, Set.copyOf(specs), domeMatch, score));
        }
        out.sort(Comparator.comparingDouble(Cluster::score).reversed());
        return out;
    }

    /** Promotion dome of our 2nd (unanchored or non-Home) Bernal if we own one, else null. */
    public static CardDb.Dome secondBernalDome(Player p) {
        String homeKey = BernalStack.homeKey(p);
        for (String bk : BernalStack.KEYS) {
            if (bk.equals(homeKey)) continue;
            Stack s = p.stacks.get(bk);
            if (s == null) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            if (bi >= 0) {
                CardStats st = Cards.stats(s.cards.get(bi));
                if (st != null && st.dome != null) return st.dome;
            }
        }
        // Check Hand or Rocket/Outpost for a second Bernal card
        CardDb db = GameData.get().cards;
        for (String id : p.hand) {
            if ("bernal".equals(db.deckOf(id))) {
                CardStats st = Cards.sideStats(id, "w");
                if (st != null && st.dome != null) return st.dome;
            }
        }
        for (String k : List.of("rocket", "out1", "out2", "leo")) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if (BernalStack.isBernalCard(c)) {
                    CardStats st = Cards.stats(c);
                    if (st != null && st.dome != null) return st.dome;
                }
            }
        }
        return null;
    }

    /** True if {@code siteNode} satisfies promotion dome {@code dome} (spectral, sub, astro, atmo, push). */
    public static boolean matchesDome(GameMap.Node siteNode, CardDb.Dome dome) {
        return com.hf4all.game.engine.Promotion.colonyKind(dome, siteNode) != null;
    }

    private static boolean ownBernalAt(Player p, String node) {
        for (String bk : BernalStack.KEYS) {
            Stack s = p.stacks.get(bk);
            if (s != null && node.equals(s.node) && BernalStack.isAnchored(s)) return true;
        }
        return false;
    }
}
