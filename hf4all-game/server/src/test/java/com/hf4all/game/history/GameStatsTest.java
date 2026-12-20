package com.hf4all.game.history;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hf4all.game.bot.BotParams;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The stats of a seat from hand-made events. */
class GameStatsTest {

    static JsonObject ev(int seq, int year, int turn, Integer seat, String type, String extra) {
        return JsonParser.parseString("{\"gameId\":\"g\",\"seq\":" + seq + ",\"cmd\":0,\"turnNo\":" + turn + ",\"year\":" + year + ",\"seat\":" + seat
                + ",\"type\":\"" + type + "\"" + (extra.isEmpty() ? "" : "," + extra) + "}").getAsJsonObject();
    }

    static JsonObject meta() {
        JsonObject m = JsonParser.parseString("{\"gameId\":\"g\",\"seed\":1,\"config\":{\"cycles\":7},\"seats\":[{\"seat\":0,\"crew\":\"CW\"},{\"seat\":1,\"crew\":\"CY\"}]}").getAsJsonObject();
        m.getAsJsonArray("seats").get(0).getAsJsonObject().add("params", JsonParser.parseString(BotParams.defaults().toJson()));
        return m;
    }

    @Test
    void seatStats() {
        List<JsonObject> e = new ArrayList<>();
        int s = 0;
        e.add(ev(++s, 1, 1, 0, "TurnStart", ""));
        e.add(ev(++s, 3, 5, 0, "FactoryBuilt", "\"site\":\"114\",\"spec\":\"C\",\"how\":\"industrialize\""));
        e.add(ev(++s, 9, 17, 0, "FactoryBuilt", "\"site\":\"200\",\"spec\":\"C\",\"how\":\"industrialize\""));
        e.add(ev(++s, 9, 17, 1, "FactoryBuilt", "\"site\":\"300\",\"spec\":\"S\",\"how\":\"industrialize\""));
        e.add(ev(++s, 12, 23, 0, "Burn", "\"crew\":true,\"burns\":3,\"landed\":true,\"landerBurns\":2.0"));
        e.add(ev(++s, 12, 23, 0, "Burn", "\"crew\":true,\"burns\":2,\"landed\":false,\"landerBurns\":0.0"));
        e.add(ev(++s, 12, 23, 0, "Burn", "\"crew\":false,\"burns\":4,\"landed\":true,\"landerBurns\":0.0,\"fuelSteps\":6,\"thrusterDeck\":\"gw\",\"thrusterSide\":\"w\""));
        e.add(ev(++s, 12, 24, 0, "Burn", "\"crew\":false,\"burns\":1,\"landed\":false,\"landerBurns\":0.0,\"fuelSteps\":2,\"thrusterDeck\":\"gw\",\"thrusterSide\":\"p\",\"craft\":\"gw\""));
        e.add(ev(++s, 13, 25, 0, "ColonistFreeAction", "\"profession\":\"prospector\",\"what\":\"a prospect\""));
        e.add(ev(++s, 13, 25, 0, "ColonistFreeAction", "\"profession\":\"industrialist\",\"what\":\"an industrialization\""));
        e.add(ev(++s, 14, 27, 0, "Fundraise", "\"income\":3"));
        e.add(ev(++s, 50, 99, 0, "EtProduce", "\"site\":\"114\",\"spec\":\"C\",\"card\":\"x\",\"side\":\"b\""));
        e.add(ev(++s, 20, 39, 0, "EtProduce", "\"site\":\"114\",\"spec\":\"C\",\"card\":\"y\",\"side\":\"b\",\"extra\":[\"z\"]"));
        e.add(ev(++s, 21, 41, 0, "Anchor", "\"bernal\":\"kalpana\",\"node\":\"1\""));
        e.add(ev(++s, 30, 59, 0, "Anchor", "\"bernal\":\"stanford\",\"node\":\"2\""));
        e.add(ev(++s, 33, 65, 0, "Promote", "\"kind\":\"bernal\""));
        e.add(ev(++s, 40, 79, 0, "Gw", "\"made\":true,\"operational\":false,\"isotopes\":false,\"tw\":false,\"twOperational\":false,\"changes\":[\"+made\"]"));
        e.add(ev(++s, 41, 81, 0, "Gw", "\"made\":true,\"operational\":true,\"isotopes\":false,\"tw\":false,\"twOperational\":false,\"changes\":[\"+operational\"]"));
        e.add(ev(++s, 42, 83, 0, "TurnStart", ""));
        e.add(ev(++s, 44, 87, 0, "Gw", "\"made\":true,\"operational\":false,\"isotopes\":false,\"tw\":false,\"twOperational\":false,\"changes\":[\"-operational\"]"));
        JsonObject st = GameStats.of(e, meta()).toJson();
        JsonObject p0 = st.getAsJsonArray("seats").get(0).getAsJsonObject();
        JsonObject f = p0.getAsJsonObject("factories");
        assertEquals(2, f.get("built").getAsInt());
        assertEquals("C C", f.get("types").getAsString());
        assertEquals(1, f.get("duplicateBefore4Types").getAsInt(), "C then C with one type held");
        assertEquals(1, st.getAsJsonArray("seats").get(1).getAsJsonObject().getAsJsonObject("factories").get("built").getAsInt(), "seat 1 sees its own");
        JsonObject cb = p0.getAsJsonObject("crewBurns");
        assertEquals(3, cb.get("burnsLanding").getAsInt());
        assertEquals(2, cb.get("burnsNotLanding").getAsInt());
        assertEquals(10, cb.get("allBurns").getAsInt());
        assertEquals(2, p0.getAsJsonObject("colonistFree").get("turns").getAsInt(), "Turn 25 and the Engineer's extra ET on Turn 39");
        assertEquals(3, p0.getAsJsonObject("colonistFree").get("actions").getAsInt(), "a prospect, an industrialization, one extra ET");
        assertEquals(1, p0.getAsJsonObject("fundraise").get("turns").getAsInt());
        JsonObject bu = p0.getAsJsonObject("burns");
        assertEquals(4, bu.get("gwBurns").getAsInt(), "the white side of a gw-deck thruster");
        assertEquals(1, bu.get("twBurns").getAsInt(), "the purple side");
        assertEquals(10, bu.get("burns").getAsInt());
        assertEquals(0.8, bu.get("fuelPerBurn").getAsDouble(), 1e-9, "8 Fuel steps over 10 Burns");
        JsonObject b = p0.getAsJsonObject("blackSides");
        assertEquals(2, b.get("madeFirstHalf").getAsInt());
        assertEquals(1, b.get("madeSecondHalf").getAsInt());
        JsonObject d = p0.getAsJsonObject("dirtside");
        assertEquals(21, d.get("homeAnchoredYear").getAsInt());
        assertEquals(30, d.get("anchoredYear").getAsInt());
        assertEquals(33, d.get("promotedYear").getAsInt());
        JsonObject gw = p0.getAsJsonObject("gw");
        assertEquals(40, gw.get("madeYear").getAsInt());
        assertEquals(41, gw.get("operationalYear").getAsInt());
        JsonArray lost = gw.getAsJsonArray("lost");
        assertEquals(1, lost.size());
        assertEquals("operational", lost.get(0).getAsJsonObject().get("stage").getAsString());
        assertEquals(1, gw.getAsJsonObject("ownTurnsWith").get("operational").getAsInt());
        assertTrue(p0.getAsJsonObject("ship").get("bestQ").isJsonNull());
    }
}
