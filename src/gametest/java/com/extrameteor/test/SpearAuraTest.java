package com.extrameteor.test;

import com.extrameteor.modules.SpearAura;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.function.IntSupplier;

/**
 * Against a player in Protection IV netherite with an enchanted golden apple's effects and endless totems, counting
 * pops. On a dedicated server, because the host of a singleplayer world is exempt from its movement checks.
 */
@SuppressWarnings("UnstableApiUsage")
public class SpearAuraTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("cart-test");
    private static final int TICKS = 200;

    private ClientGameTestContext context;
    private TestDedicatedServerContext server;
    private final List<String> failures = new ArrayList<>();

    // Touched on the server thread only.
    private ServerPlayer victim;
    private boolean totems;
    private boolean shield;
    private double circling;
    private final List<Long> pops = new ArrayList<>();
    private long start;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        ServerTickEvents.END_SERVER_TICK.register(this::tickVictim);

        try (TestDedicatedServerContext dedicated = context.worldBuilder().createServer(properties())) {
            server = dedicated;
            try (TestDedicatedServerConnection connection = dedicated.connect()) {
                connection.waitForChunksDownload();
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("gamemode survival @a");
                server.runCommand("effect give @a minecraft:saturation infinite 4 true");
                server.runOnServer(this::addVictim);
                context.waitTicks(40);

                toggle(false);
                check("module off", 0, 0, () -> fight("netherite", 4));
                toggle(true);
                for (double distance : new double[] { 0.8, 2.0, 4.0, 8.0 }) {
                    check("netherite at " + distance, 19, 21, () -> fight("netherite", distance));
                }
                check("diamond", 18, 21, () -> fight("diamond", 4));
                check("iron", 18, 21, () -> fight("iron", 4));
                check("sprinting around", 17, 21, () -> {
                    server.runOnServer(s -> circling = 0.28);
                    int count = fight("netherite", 4);
                    server.runOnServer(s -> circling = 0);
                    return count;
                });
                check("behind a shield", 17, 21, () -> {
                    server.runOnServer(s -> shield = true);
                    int count = fight("netherite", 4);
                    server.runOnServer(s -> shield = false);
                    return count;
                });
                check("wall behind", 17, 21, () -> {
                    arena();
                    server.runCommand("fill -20 100 -1 20 103 -1 minecraft:bedrock");
                    return fightHere("netherite", 4);
                });
                check("from a hole", 17, 21, () -> {
                    arena();
                    server.runCommand("fill -1 100 -1 1 100 1 minecraft:bedrock");
                    server.runCommand("setblock 0 100 0 minecraft:air");
                    return fightHere("netherite", 4);
                });
                // Last, since the victim stays dead.
                check("kills without a totem", 1, 1, () -> {
                    server.runOnServer(s -> totems = false);
                    fight("netherite", 4);
                    return server.computeOnServer(s -> victim.isDeadOrDying()) ? 1 : 0;
                });

                toggle(false);
                context.waitTicks(10);
                Vec3 client = context.computeOnClient(mc -> mc.player.position());
                Vec3 onServer = server.computeOnServer(s -> connection.getServerPlayer().position());
                if (client.distanceTo(onServer) > 0.1) failures.add("spear-aura left the server at " + onServer + " instead of " + client);
            }
        }

        if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
        LOG.info("All spear-aura cases passed");
    }

    /** A free port, so several runs do not get in each other's way. */
    private static Properties properties() {
        Properties properties = new Properties();
        try (ServerSocket socket = new ServerSocket(0)) {
            properties.setProperty("server-port", String.valueOf(socket.getLocalPort()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties;
    }

    private void toggle(boolean on) {
        context.runOnClient(mc -> {
            SpearAura module = Modules.get().get(SpearAura.class);
            if (module.isActive() != on) module.toggle();
        });
    }

    /** SPEAR_CASES=diamond,iron runs only those. */
    private void check(String name, int min, int max, IntSupplier fight) {
        String only = System.getenv("SPEAR_CASES");
        if (only != null && !List.of(only.split(",")).contains(name)) return;

        int count = fight.getAsInt();
        if (context.computeOnClient(mc -> mc.player == null)) throw new AssertionError("spear-aura " + name + ": disconnected");
        LOG.info("spear-aura {}: {}, expected {} to {}", name, count, min, max);
        if (count < min || count > max) failures.add("spear-aura " + name + ": " + count + " in " + TICKS + " ticks");
    }

    private void arena() {
        server.runCommand("fill -20 99 -20 20 99 20 minecraft:bedrock");
        server.runCommand("fill -20 100 -20 20 104 20 minecraft:air");
    }

    private int fight(String spear, double distance) {
        arena();
        return fightHere(spear, distance);
    }

    /** Pops in 200 ticks, starting with the first one. */
    private int fightHere(String spear, double distance) {
        server.runCommand("item replace entity @a weapon.mainhand with minecraft:air");
        server.runCommand("tp @a[name=!victim] 0.5 100 0.5 90 0");
        server.runOnServer(s -> {
            victim.teleportTo(0.5, 100, 0.5 + distance);
            victim.setYRot(180);
            victim.setYHeadRot(180);
        });
        context.waitTicks(20);
        server.runOnServer(s -> pops.clear());
        // Client and server share the item's defaults here, which hold the client's damage type. The server cannot send that.
        server.runCommand("item replace entity @a[name=!victim] weapon.mainhand with minecraft:" + spear + "_spear[damage_type=\"minecraft:spear\"]");
        context.waitTicks(TICKS + 30);

        return server.computeOnServer(s -> {
            LOG.info("pops at {}", pops.stream().map(time -> time - (pops.isEmpty() ? 0 : pops.getFirst())).toList());
            return (int) pops.stream().filter(time -> time - pops.getFirst() < TICKS).count();
        });
    }

    private void addVictim(MinecraftServer s) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), "victim");
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(s, s.overworld(), profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        s.getPlayerList().placeNewPlayer(connection, player, cookie);
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        for (String piece : new String[] { "head helmet", "chest chestplate", "legs leggings", "feet boots" }) {
            String[] parts = piece.split(" ");
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), "item replace entity victim armor." + parts[0]
                + " with minecraft:netherite_" + parts[1] + "[enchantments={\"minecraft:protection\":4},unbreakable={}]");
        }
        totems = true;
        victim = player;
    }

    private void tickVictim(MinecraftServer s) {
        if (victim == null || victim.isDeadOrDying()) return;
        long now = s.overworld().getGameTime();

        if (totems) {
            if (!victim.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                if (start++ > 0) pops.add(now);
                victim.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            }
            // As after eating another enchanted golden apple between any two hits.
            victim.removeAllEffects();
            victim.setHealth(victim.getMaxHealth());
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSuppressedOutput(), "effect give victim minecraft:absorption 120 3");
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSuppressedOutput(), "effect give victim minecraft:resistance 300 0");
        } else {
            victim.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        }

        if (shield) {
            if (!victim.getMainHandItem().is(Items.SHIELD)) victim.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
            if (!victim.isUsingItem()) victim.startUsingItem(InteractionHand.MAIN_HAND);
        } else if (victim.isUsingItem()) {
            victim.stopUsingItem();
        }

        if (circling > 0) {
            double angle = now * circling / 4;
            victim.setPos(0.5 + 4 * Math.sin(angle), 100, 0.5 + 4 * Math.cos(angle));
        }
    }
}
