package com.hf4all.game.bot.tune;

import com.hf4all.game.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The loop state of a running optimiser command ({@code tuning/state.json}), written after every step so a killed run
 * continues where it stopped: the games themselves come back free from {@code results.csv}, this file says which step
 * comes next. A state is resumed only by the same command with the same arguments ({@code signature}). Every command keeps its
 * own file ({@code state-<command>.json}), so the next phase of a night does not erase what a restart must know of the last.
 *
 * @param finished   the command ran to its end: the same command with the same arguments does nothing, even after a later
 *                   phase moved {@code best.json}
 * @param index      screen / ascent: the next key's index
 * @param pass       ascent: the current pass (0-based)
 * @param generation es: the next generation
 * @param parentHash the parent's {@link ParamSpace#hash} (the parent is {@code best.json}, else the defaults)
 * @param stall      es: generations since the last improvement of at least {@code Optimizer.ES_MIN_GAIN}
 * @param stallRefJ  es: the parent's {@code J} at the last such improvement
 */
public record TuneState(String command, String signature, int index, int pass, int generation, double sigma,
                        String parentHash, double parentJ, double parentSe, int stall, double stallRefJ, boolean finished) {

    public static TuneState fresh(String command, String signature, String parentHash, double parentJ, double parentSe, double sigma) {
        return new TuneState(command, signature, 0, 0, 0, sigma, parentHash, parentJ, parentSe, 0, parentJ, false);
    }

    public TuneState withStep(int index, int pass) {
        return new TuneState(command, signature, index, pass, generation, sigma, parentHash, parentJ, parentSe, stall, stallRefJ, finished);
    }

    public TuneState withParent(String hash, double j, double se) {
        return new TuneState(command, signature, index, pass, generation, sigma, hash, j, se, stall, stallRefJ, finished);
    }

    public TuneState withGeneration(int generation, double sigma, int stall, double stallRefJ) {
        return new TuneState(command, signature, index, pass, generation, sigma, parentHash, parentJ, parentSe, stall, stallRefJ, finished);
    }

    public TuneState done() {
        return new TuneState(command, signature, index, pass, generation, sigma, parentHash, parentJ, parentSe, stall, stallRefJ, true);
    }

    /** Is this the state of {@code command} run with the same arguments? */
    public boolean resumes(String command, String signature) { return this.command.equals(command) && this.signature.equals(signature); }

    public void save(Path file) {
        try {
            if (file.toAbsolutePath().getParent() != null) Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, Json.GSON.toJson(this), StandardCharsets.UTF_8);
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The saved state, or null when there is none. */
    public static TuneState load(Path file) {
        if (!Files.exists(file)) return null;
        try {
            return Json.GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), TuneState.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
