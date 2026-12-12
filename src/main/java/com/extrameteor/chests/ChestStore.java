package com.extrameteor.chests;

import com.extrameteor.ExtraMeteor;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Remembered container contents, one file per world and dimension. */
public final class ChestStore {
    public static final class Stack {
        public String id;
        /** Display name, plus enchantments, so both can be searched. */
        public String name;
        public int count;

        public Stack(String id, String name, int count) {
            this.id = id;
            this.name = name;
            this.count = count;
        }
    }

    public static final class Chest {
        public int x, y, z;
        public boolean ender;
        public List<Stack> items = new ArrayList<>();

        public BlockPos pos() {
            return new BlockPos(x, y, z);
        }
    }

    private static final Gson GSON = new Gson();
    private static final Map<String, Chest> CHESTS = new LinkedHashMap<>();
    private static Path loaded;

    private ChestStore() {
    }

    /** The containers of the current world and dimension. */
    public static Map<String, Chest> current() {
        Path file = file();
        if (!file.equals(loaded)) load(file);
        return CHESTS;
    }

    public static void save() {
        if (loaded == null) return;

        try {
            Files.createDirectories(loaded.getParent());
            Files.writeString(loaded, GSON.toJson(CHESTS), StandardCharsets.UTF_8);
        } catch (IOException e) {
            ExtraMeteor.LOG.error("Could not save chest memory to {}", loaded, e);
        }
    }

    private static Path file() {
        String world = Utils.getWorldName().replaceAll("[^A-Za-z0-9._-]", "_");
        String dimension = PlayerUtils.getDimension().name().toLowerCase(Locale.ROOT);
        return MeteorClient.FOLDER.toPath().resolve("extra-meteor/chests/" + world + "_" + dimension + ".json");
    }

    private static void load(Path file) {
        CHESTS.clear();
        loaded = file;
        if (!Files.exists(file)) return;

        try {
            Map<String, Chest> read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<Map<String, Chest>>() {}.getType());
            if (read != null) CHESTS.putAll(read);
        } catch (IOException | RuntimeException e) {
            ExtraMeteor.LOG.error("Could not read chest memory from {}", file, e);
        }
    }
}
