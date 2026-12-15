package com.hf4all.game.history;

import com.hf4all.game.model.GameState;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which code played: the git commit and whether the tree was dirty. Found, in order, from {@code -Dbot.version="commit SHA dirty N"}, a
 * {@code COMMIT} file at the root of the classes directory (the loop's class copies carry one: {@code commit 3c993b8d dirty 0}), or git run in
 * the classes directory ({@code rev-parse HEAD}, {@code status --porcelain --untracked-files=no}). {@code source} says which.
 */
public record BotVersion(String sha, Boolean dirty, String source) {

    private static final Pattern COMMIT = Pattern.compile("commit\\s+(\\S+)(?:\\s+dirty\\s+(\\S+))?");
    private static BotVersion cached;

    public static synchronized BotVersion detect() {
        if (cached == null) cached = find();
        return cached;
    }

    private static BotVersion find() {
        String prop = System.getProperty("bot.version");
        if (prop != null) {
            BotVersion v = parse(prop, "property");
            return v != null ? v : new BotVersion(prop.strip(), null, "property");
        }
        Path classes = classesDir();
        if (classes != null) {
            Path f = classes.resolve("COMMIT");
            if (Files.isRegularFile(f)) {
                try {
                    BotVersion v = parse(Files.readString(f, StandardCharsets.UTF_8), "COMMIT");
                    if (v != null) return v;
                } catch (IOException ignored) {
                    // fall through to git
                }
            }
            String sha = git(classes, "rev-parse", "HEAD");
            if (sha != null && !sha.isBlank()) {
                String st = git(classes, "status", "--porcelain", "--untracked-files=no");
                return new BotVersion(sha.strip(), st == null ? null : !st.isBlank(), "git");
            }
        }
        return new BotVersion(null, null, "unknown");
    }

    static BotVersion parse(String text, String source) {
        Matcher m = COMMIT.matcher(text);
        if (!m.find()) return null;
        Boolean dirty = m.group(2) == null ? null : !("0".equals(m.group(2)) || "false".equalsIgnoreCase(m.group(2)));
        return new BotVersion(m.group(1), dirty, source);
    }

    /** The directory the game classes are loaded from (null when they come from a jar or cannot be found). */
    static Path classesDir() {
        try {
            var src = GameState.class.getProtectionDomain().getCodeSource();
            if (src == null) return null;
            Path p = Path.of(src.getLocation().toURI());
            return Files.isDirectory(p) ? p : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String git(Path dir, String... args) {
        try {
            String[] cmd = new String[args.length + 3];
            cmd[0] = "git";
            cmd[1] = "-C";
            cmd[2] = dir.toString();
            System.arraycopy(args, 0, cmd, 3, args.length);
            Process p = new ProcessBuilder(cmd).redirectErrorStream(false).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(20, TimeUnit.SECONDS) || p.exitValue() != 0) return null;
            return out;
        } catch (Exception e) {
            return null;
        }
    }
}
