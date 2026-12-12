package com.extrameteor.commands;

import com.extrameteor.chests.ChestStore;
import com.extrameteor.modules.ChestMemory;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import meteordevelopment.meteorclient.commands.Command;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class FindCommand extends Command {
    private static final int MAX_LINES = 8;

    private record Match(ChestStore.Chest chest, int count, String example) {
    }

    public FindCommand() {
        super("find", "Searches the containers remembered by chest-memory.");
    }

    @Override
    public void build(LiteralArgumentBuilder<ClientSuggestionProvider> builder) {
        builder.executes(context -> {
            Modules.get().get(ChestMemory.class).clearHighlight();
            info("Cleared highlights. Use .find <item or enchantment> to search.");
            return SINGLE_SUCCESS;
        });

        builder.then(argument("query", StringArgumentType.greedyString()).executes(context -> {
            find(StringArgumentType.getString(context, "query"));
            return SINGLE_SUCCESS;
        }));
    }

    private void find(String query) {
        ChestMemory module = Modules.get().get(ChestMemory.class);
        String needle = query.toLowerCase(Locale.ROOT);
        String idNeedle = needle.replace(' ', '_');

        forgetRemoved();

        List<Match> matches = new ArrayList<>();
        for (ChestStore.Chest chest : ChestStore.current().values()) {
            int count = 0;
            String example = null;
            for (ChestStore.Stack stack : chest.items) {
                if (!stack.id.contains(idNeedle) && !stack.name.toLowerCase(Locale.ROOT).contains(needle)) continue;
                count += stack.count;
                if (example == null) example = stack.name;
            }
            if (count > 0) matches.add(new Match(chest, count, example));
        }

        if (matches.isEmpty()) {
            warning("No remembered container holds '%s'.", query);
            if (!module.isActive()) warning("chest-memory is off, so new containers are not recorded.");
            return;
        }

        matches.sort(Comparator.comparingDouble(match -> PlayerUtils.squaredDistanceTo(match.chest().pos())));
        info("Found '%s' in %d container(s):", query, matches.size());

        for (Match match : matches.subList(0, Math.min(MAX_LINES, matches.size()))) {
            BlockPos pos = match.chest().pos();
            info("%dx %s at %s (%.0f m)%s", match.count(), match.example(), pos.toShortString(),
                PlayerUtils.distanceTo(pos), match.chest().ender ? " (ender chest)" : "");
        }

        if (module.isActive()) module.highlight(matches.stream().map(match -> match.chest().pos()).toList());
    }

    /** Drops entries whose container is gone, as far as the loaded chunks can tell. */
    private void forgetRemoved() {
        boolean changed = ChestStore.current().values().removeIf(chest -> {
            if (chest.ender || !mc.level.isLoaded(chest.pos())) return false;
            BlockEntity entity = mc.level.getBlockEntity(chest.pos());
            return !(entity instanceof BaseContainerBlockEntity || entity instanceof EnderChestBlockEntity);
        });

        if (changed) ChestStore.save();
    }
}
