package com.hf4all.game.data;

import com.hf4all.game.TestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The laser hubs of the map: every Space a raygun prospects more than one Site from, a fixed table ({@link GameMap#raygunHubs}) that must match the map. */
class RaygunHubsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void everyHubReachesMoreThanOneSiteByTheRaygunsRule() {
        GameMap map = GameData.get().map;
        Map<String, List<String>> hubs = map.raygunHubs();
        assertFalse(hubs.isEmpty());
        for (Map.Entry<String, List<String>> e : hubs.entrySet()) {
            GameMap.Node hub = map.node(e.getKey());
            assertTrue(e.getValue().size() > 1, e.getKey());
            assertFalse(hub.t.equals("decorative") || hub.land > 0 || "crash".equals(hub.haz), "a Space: " + e.getKey());
            for (String id : e.getValue()) {
                assertTrue(map.node(id).isSite(), id);
                assertTrue(id.equals(e.getKey()) || !map.node(id).atmo, "an Atmospheric Site at range zero only: " + id + " from " + e.getKey());
            }
        }
        assertEquals(10, hubs.get("384").size(), "the Koronis cluster: " + hubs.get("384"));
    }

    @Test
    void theTableIsWhatTheMapGives() {
        GameMap map = GameData.get().map;
        for (GameMap.Node n : map.nodes().values()) {
            if (n.t.equals("decorative") || n.land > 0 || "crash".equals(n.haz)) continue;
            Set<String> reach = new TreeSet<>();
            if (n.isSite()) reach.add(n.id);
            for (String id : map.adjacentSites(n.id)) if (!map.node(id).atmo) reach.add(id);
            List<String> hub = map.raygunHubs().get(n.id);
            assertEquals(reach.size() > 1 ? reach : null, hub == null ? null : new TreeSet<>(hub), n.id);
        }
    }

    @Test
    void theTableHasEveryHubOfTheBoard() {
        assertEquals(88, GameData.get().map.raygunHubs().size());
    }
}
