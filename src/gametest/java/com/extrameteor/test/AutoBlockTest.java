package com.extrameteor.test;

import com.extrameteor.modules.AutoBlockExplosives;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** Sets off each kind of explosive next to the player, with and without the module. */
public class AutoBlockTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("cart-test");

    private ClientGameTestContext context;
    private TestServerContext server;
    private final List<String> failures = new ArrayList<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;

        try (TestSingleplayerContext game = context.worldBuilder().create()) {
            server = game.getServer();
            context.waitTicks(100);
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamerule natural_health_regeneration false");
            server.runCommand("difficulty normal");

            String[] kinds = { "crystal", "cart", "tnt", "anchor", "creeper" };
            for (String kind : kinds) {
                for (String offset : new String[] { "3 100 0", "0 100 -3", "2 100 2" }) {
                    float without = damageTaken(kind, offset, false);
                    float with = damageTaken(kind, offset, true);
                    boolean ok = without > 3 && with < without * 0.35f;
                    String line = String.format("block %s at %s: %.1f damage without, %.1f with", kind, offset, without, with);
                    if (ok) LOG.info("{}: ok", line);
                    else failures.add(line);
                }
            }
        }

        if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
        LOG.info("All auto-block cases passed");
    }

    private float damageTaken(String kind, String offset, boolean module) {
        server.runCommand("gamemode creative @p");
        server.runCommand("kill @e[type=!minecraft:player]");
        server.runCommand("fill -8 99 -8 8 99 8 minecraft:bedrock");
        server.runCommand("fill -8 100 -8 8 106 8 minecraft:air");
        server.runCommand("tp @p 0.5 100 0.5 0 0");
        server.runCommand("clear @p");
        server.runCommand("gamemode survival @p");
        // Plenty of health, so even an unblocked explosion can be measured.
        server.runCommand("effect clear @p");
        server.runCommand("effect give @p minecraft:health_boost infinite 49 true");
        server.runCommand("effect give @p minecraft:instant_health 1 10 true");
        // Obsidian deep in the inventory, with something weaker in the hotbar.
        server.runCommand("item replace entity @p hotbar.0 with minecraft:dirt 64");
        server.runCommand("item replace entity @p inventory.4 with minecraft:obsidian 64");
        context.waitTicks(10);
        float before = context.computeOnClient(mc -> mc.player.getHealth());
        context.runOnClient(mc -> {
            AutoBlockExplosives blocker = Modules.get().get(AutoBlockExplosives.class);
            if (blocker.isActive() != module) blocker.toggle();
        });

        String[] p = offset.split(" ");
        String center = (Integer.parseInt(p[0]) + 0.5) + " " + p[1] + " " + (Integer.parseInt(p[2]) + 0.5);
        switch (kind) {
            case "crystal" -> server.runCommand("summon minecraft:end_crystal " + center);
            case "cart" -> server.runCommand("summon minecraft:tnt_minecart " + center + " {fuse:20}");
            case "tnt" -> server.runCommand("summon minecraft:tnt " + center + " {fuse:20}");
            case "creeper" -> server.runCommand("summon minecraft:creeper " + center + " {ignited:1b,Fuse:20s,NoAI:1b}");
            case "anchor" -> server.runCommand("setblock " + offset + " minecraft:respawn_anchor[charges=4]");
        }
        context.waitTicks(5);

        if (module) {
            boolean usedObsidian = context.computeOnClient(mc -> mc.player.getInventory().countItem(Items.OBSIDIAN) < 64
                && mc.player.getInventory().countItem(Items.DIRT) == 64);
            if (!usedObsidian) failures.add(kind + " at " + offset + ": obsidian was not used");
        }

        if (kind.equals("crystal")) server.runCommand("damage @e[type=minecraft:end_crystal,limit=1] 1");
        if (kind.equals("anchor")) {
            // An empty hand on a charged anchor sets it off.
            context.runOnClient(mc -> {
                mc.player.getInventory().setSelectedSlot(8);
                net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
                mc.gameMode.useItemOn(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND,
                    new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.core.Direction.UP, pos, false));
            });
        }
        context.waitTicks(30);

        float health = context.computeOnClient(mc -> mc.player.getHealth());
        context.runOnClient(mc -> {
            AutoBlockExplosives blocker = Modules.get().get(AutoBlockExplosives.class);
            if (blocker.isActive()) blocker.toggle();
        });
        return before - health;
    }
}
