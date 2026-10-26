package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The printed descriptions of the Crash Hazards on the board (the small labels next to each skull: "rapid spin", "ring crossing", "outburst"...).
 * The map data has no text, so they were read off the board picture, one per hazard Space (node id). A Hazard Space of the map that is not listed here
 * is an Aerobrake Hazard (the triangle without a skull). A contract's Hazard Ignore ability names its hazards by words in quotes (4B2f):
 * "ring" matches every description that has a word starting with "ring" ("rings", "ring crossing", "dust ring", "Rhea debris ring"...).
 */
public final class Hazards {

    private Hazards() {}

    private static final Map<String, String> LABEL = Map.ofEntries(
            Map.entry("3", "SJ2011 moonlet"), Map.entry("83", "rubble pile"), Map.entry("226", "rapid spin"), Map.entry("240", "rapid spin"), Map.entry("288", "debris field"),
            Map.entry("306", "rapid spin"), Map.entry("336", "dust storm"), Map.entry("376", "rapid spin"), Map.entry("387", "rapid spin"), Map.entry("388", "yarkovsky swarm"),
            Map.entry("402", "runaway ice crystallization"), Map.entry("415", "rapid spin"), Map.entry("425", "contact binary"), Map.entry("436", "unstable"),
            Map.entry("449", "rapid spin"), Map.entry("456", "contact binary"), Map.entry("460", "rapid spin"), Map.entry("462", "methuselah comet"), Map.entry("473", "outburst"),
            Map.entry("492", "rings"), Map.entry("509", "trojan gegenschein"), Map.entry("527", "lightning"), Map.entry("530", "lightning"), Map.entry("553", "sulfur geyser"),
            Map.entry("559", "penitentes"), Map.entry("566", "geyser"), Map.entry("567", "runaway ice crystallization"), Map.entry("630", "CUDOS"), Map.entry("652", "Rhea debris ring"),
            Map.entry("656", "ring crossing"), Map.entry("659", "electric geysers"), Map.entry("663", "ring crossing"), Map.entry("681", "dust ring"), Map.entry("689", "ring crossing"),
            Map.entry("690", "ring crossing"), Map.entry("719", "rapid spin"), Map.entry("751", "nitrogen geyser"), Map.entry("761", "fraternite arc"), Map.entry("762", "rubble pile"),
            Map.entry("767", "winds"), Map.entry("776", "ring crossing"), Map.entry("780", "chaotic spin"), Map.entry("781", "kozai resonance"), Map.entry("790", "Kuiper debris"),
            Map.entry("796", "chaotic styx arc"), Map.entry("797", "chaotic kerberos arc"), Map.entry("819", "runaway ice crystallization"), Map.entry("876", "ring"),
            Map.entry("915", "outburst"), Map.entry("920", "outburst"), Map.entry("927", "outburst"), Map.entry("969", "rapid spin"), Map.entry("1008", "rapid spin"),
            Map.entry("1015", "rubble pile"), Map.entry("1025", "contact binary"), Map.entry("1026", "contact binary"), Map.entry("1031", "runaway ice crystallization"),
            Map.entry("1048", "chunk"), Map.entry("1057", "rapid spin"), Map.entry("1062", "Sol oberth"), Map.entry("1066", "Jupiter oberth"),
            Map.entry("1083", "runaway ice crystallization"), Map.entry("1097", "outburst"), Map.entry("1104", "outburst"), Map.entry("1128", "outburst"),
            Map.entry("1145", "chaotic spin"), Map.entry("1151", "ring crossing"), Map.entry("1172", "storm"), Map.entry("1184", "ring crossing"), Map.entry("1189", "ring rain"),
            Map.entry("1195", "ring rain"), Map.entry("1200", "F ring spokes"), Map.entry("1202", "chaotic spin"), Map.entry("1250", "outburst"), Map.entry("1323", "nitrogen geyser"),
            Map.entry("1327", "nitrogen geyser"), Map.entry("1344", "air freeze"), Map.entry("1351", "unstable"), Map.entry("1373", "rapid spin rubble pile"),
            Map.entry("1379", "rapid spin"), Map.entry("1429", "rapid spin"), Map.entry("1437", "outburst"), Map.entry("1482", "acid clouds"), Map.entry("1486", "Solar Oberth flyby"));

    /** The description printed next to the Crash Hazard at {@code node}, or null (no Hazard there, or an Aerobrake Hazard). */
    public static String label(String node) { return LABEL.get(node); }

    /** Is the Space an Aerobrake Hazard (a hazard without a crash description)? */
    public static boolean aerobrake(GameMap.Node n) { return n != null && n.haz != null && !LABEL.containsKey(n.id); }

    /** Is the Space a Crash Hazard with a printed description? */
    public static boolean crash(GameMap.Node n) { return n != null && n.haz != null && LABEL.containsKey(n.id); }

    /** Does the description at {@code node} contain a word starting with {@code word} ("ring" matches "rings" and "ring crossing", not "string")? */
    public static boolean matches(String node, String word) {
        String l = LABEL.get(node);
        return l != null && Pattern.compile("\\b" + Pattern.quote(word.toLowerCase(Locale.ROOT)), Pattern.CASE_INSENSITIVE).matcher(l).find();
    }

    private static GameMap map() { return GameData.get().map; }

    /** Does an aerobrake path from this Aerobrake Hazard lead to LEO (Inner Tour): following one-way routes reaches LEO within a few Spaces? */
    public static boolean leadsToLeo(String node) {
        return leads(node, 0, new java.util.HashSet<>());
    }

    private static boolean leads(String node, int depth, java.util.Set<String> seen) {
        if (depth > 4 || !seen.add(node)) return false;
        for (GameMap.Route r : map().routes(node)) {
            if (!r.oneWay) continue;
            if (r.to.equals(map().leo)) return true;
            GameMap.Node t = map().node(r.to);
            if (t != null && t.haz != null && leads(r.to, depth + 1, seen)) return true;
        }
        return false;
    }
}
