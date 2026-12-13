package com.extrameteor.test;

import com.extrameteor.modules.InvulnStretcher;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import com.mojang.blaze3d.platform.InputConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** A real nether portal, with damage dealt by command before and after the release key. */
public class InvulnStretcherTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("cart-test");

    private ClientGameTestContext context;
    private TestServerContext server;
    private final List<String> failures = new ArrayList<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;

        TestWorldSave save;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            server = world.getServer();
            context.waitTicks(100);
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamemode survival @p");
            context.runOnClient(mc -> {
                InvulnStretcher module = Modules.get().get(InvulnStretcher.class);
                @SuppressWarnings("unchecked")
                var key = (meteordevelopment.meteorclient.settings.Setting<Keybind>) module.settings.get("release-key");
                key.set(Keybind.fromKey(InputConstants.KEY_K));
                if (!module.isActive()) module.toggle();
            });

            server.runCommand("fill -3 99 -3 3 99 3 minecraft:bedrock");
            server.runCommand("fill -1 100 2 2 104 2 minecraft:obsidian");
            server.runCommand("fill 0 101 2 1 103 2 minecraft:nether_portal");
            server.runCommand("tp @p 0.5 101 2.5 0 0");
            context.waitTicks(200);

            report("went through the portal", serverPlayer(p -> p.level().dimension() == Level.NETHER), "in the nether");
            // Long enough for any timeout on the server to have passed.
            context.waitTicks(200);
            report("still unconfirmed", serverPlayer(ServerPlayer::isChangingDimension), "server is waiting");
            report("no damage while held", damage() == 0, "health after /damage");

            Vec3 before = clientPosition();
            walk();
            report("kept still", clientPosition().distanceTo(before) < 0.1, "walking did nothing");

            context.getInput().pressKey(InputConstants.KEY_K);
            context.waitTicks(20);
            report("confirmed on the key", !serverPlayer(ServerPlayer::isChangingDimension), "server got it");
            report("damage after release", damage() > 0, "health after /damage");

            server.runCommand("execute at @p run fill ~-2 ~-1 ~-2 ~2 ~-1 ~8 minecraft:bedrock");
            server.runCommand("execute at @p run fill ~-2 ~ ~-2 ~2 ~2 ~8 minecraft:air");
            context.waitTicks(20);
            before = clientPosition();
            walk();
            Vec3 after = clientPosition();
            Vec3 onServer = serverPlayer(ServerPlayer::position);
            report("moves after release", after.distanceTo(before) > 1 && onServer.distanceTo(after) < 0.5,
                String.format("walked %.1f, server %.1f off", after.distanceTo(before), onServer.distanceTo(after)));

            server.runCommand("execute in minecraft:overworld run tp @p 0.5 100 -1.5");
            context.waitTicks(100);
            report("held after a second change", serverPlayer(ServerPlayer::isChangingDimension), "server is waiting");
            context.runOnClient(mc -> Modules.get().get(InvulnStretcher.class).toggle());
            context.waitTicks(20);
            report("switching off releases", !serverPlayer(ServerPlayer::isChangingDimension), "server got it");
            context.runOnClient(mc -> Modules.get().get(InvulnStretcher.class).toggle());

            server.runCommand("tp @p 1.5 100 -1.5");
            context.waitTicks(20);
            before = clientPosition();
            context.runOnClient(mc -> mc.options.keyDown.setDown(true));
            context.waitTicks(10);
            context.runOnClient(mc -> mc.options.keyDown.setDown(false));
            report("same-dimension teleport not held", clientPosition().distanceTo(before) > 0.5, "can walk");

            // Leave while invulnerable.
            server.runCommand("execute in minecraft:the_nether run tp @p 0.5 100 0.5");
            context.waitTicks(100);
            report("held before leaving", serverPlayer(ServerPlayer::isChangingDimension), "server is waiting");
        }

        try (TestSingleplayerContext world = save.open()) {
            server = world.getServer();
            float joined = damage();
            report("protected on joining", joined == 0, "lost " + joined + " health");
            context.waitTicks(100);
            report("leaving ends the portal hold", !serverPlayer(ServerPlayer::isChangingDimension)
                && serverPlayer(p -> p.level().dimension() == Level.NETHER), "in the nether, not waiting");
            report("join protection times out", damage() > 0, "health after /damage");
        }

        try (TestSingleplayerContext world = save.open()) {
            server = world.getServer();
            context.getInput().pressKey(InputConstants.KEY_K);
            context.waitTicks(5);
            float released = damage();
            report("key ends join protection", released > 0, "lost " + released + " health");
        }

        set("logging-on", false);
        set("dimension-switch", false);
        try (TestSingleplayerContext world = save.open()) {
            server = world.getServer();
            float joined = damage();
            report("logging-on off", joined > 0, "lost " + joined + " health");
            server.runCommand("execute in minecraft:overworld run tp @p 0.5 100 0.5");
            context.waitTicks(100);
            report("dimension-switch off", !serverPlayer(ServerPlayer::isChangingDimension)
                && serverPlayer(p -> p.level().dimension() == Level.OVERWORLD), "in the overworld, not waiting");
        }
        set("logging-on", true);
        set("dimension-switch", true);

        context.runOnClient(mc -> {
            InvulnStretcher module = Modules.get().get(InvulnStretcher.class);
            if (module.isActive()) module.toggle();
        });
        if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
        LOG.info("All invuln-stretcher cases passed");
    }

    @SuppressWarnings("unchecked")
    private void set(String setting, boolean value) {
        context.runOnClient(mc -> ((meteordevelopment.meteorclient.settings.Setting<Boolean>) Modules.get()
            .get(InvulnStretcher.class).settings.get(setting)).set(value));
    }

    private <T> T serverPlayer(Function<ServerPlayer, T> read) {
        return server.computeOnServer(s -> read.apply(s.getPlayerList().getPlayers().get(0)));
    }

    private float damage() {
        // Full health first, so the cases do not add up to a death.
        server.runCommand("effect give @p minecraft:instant_health 1 4");
        context.waitTicks(5);
        float before = serverPlayer(ServerPlayer::getHealth);
        server.runCommand("damage @p 5");
        context.waitTicks(5);
        return before - serverPlayer(ServerPlayer::getHealth);
    }

    private Vec3 clientPosition() {
        return context.computeOnClient(mc -> mc.player.position());
    }

    private void walk() {
        context.runOnClient(mc -> mc.options.keyUp.setDown(true));
        context.waitTicks(20);
        context.runOnClient(mc -> mc.options.keyUp.setDown(false));
        context.waitTicks(10);
    }

    private void report(String name, boolean ok, String detail) {
        if (ok) LOG.info("invuln-stretcher {}: ok, {}", name, detail);
        else failures.add("invuln-stretcher " + name + ": " + detail);
    }
}
