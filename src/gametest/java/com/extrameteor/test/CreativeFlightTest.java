package com.extrameteor.test;

import com.extrameteor.modules.CreativeFlight;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** Flying in survival: up, hovering, and down again without damage. */
public class CreativeFlightTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("cart-test");

    private ClientGameTestContext context;
    private TestServerContext server;
    private final List<String> failures = new ArrayList<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;

        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            server = world.getServer();
            context.waitTicks(100);
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamemode survival @p");
            server.runCommand("fill -5 99 -5 5 99 5 minecraft:bedrock");
            server.runCommand("fill -5 100 -5 5 130 5 minecraft:air");
            server.runCommand("tp @p 0.5 100 0.5 0 0");
            context.waitTicks(20);
            context.runOnClient(mc -> Modules.get().get(CreativeFlight.class).toggle());

            takeOff();
            hold(true, false, 40);
            double top = y();
            context.waitTicks(100);
            report("rises and hovers", top > 106 && Math.abs(y() - top) < 1.5, String.format("at %.1f, then %.1f", top, y()));

            hold(false, true, 100);
            context.waitTicks(10);
            report("flies down unhurt", y() < 100.5 && health() == 20, String.format("at %.1f with %.1f health", y(), health()));

            takeOff();
            hold(true, false, 50);
            double high = y();
            context.waitTicks(10);
            doubleTap();
            boolean flying = context.computeOnClient(mc -> mc.player.getAbilities().flying);
            context.waitTicks(80);
            report("drops unhurt", high > 108 && !flying && y() < 100.5 && health() == 20,
                String.format("from %.1f to %.1f with %.1f health", high, y(), health()));

            context.runOnClient(mc -> Modules.get().get(CreativeFlight.class).toggle());
            report("off means off", !context.computeOnClient(mc -> mc.player.getAbilities().mayfly), "may not fly");
        }

        if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
        LOG.info("All creative-flight cases passed");
    }

    private void takeOff() {
        doubleTap();
        context.waitTicks(10);
    }

    private void doubleTap() {
        for (int i = 0; i < 2; i++) {
            hold(true, false, 2);
            context.waitTicks(2);
        }
    }

    private void hold(boolean jump, boolean sneak, int ticks) {
        context.runOnClient(mc -> {
            mc.options.keyJump.setDown(jump);
            mc.options.keyShift.setDown(sneak);
        });
        context.waitTicks(ticks);
        context.runOnClient(mc -> {
            mc.options.keyJump.setDown(false);
            mc.options.keyShift.setDown(false);
        });
    }

    private double y() {
        return context.computeOnClient(mc -> mc.player.getY());
    }

    private float health() {
        return server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getHealth());
    }

    private void report(String name, boolean ok, String detail) {
        if (ok) LOG.info("creative-flight {}: ok, {}", name, detail);
        else failures.add("creative-flight " + name + ": " + detail);
    }
}
