package com.extrameteor.test;

import com.extrameteor.modules.AntiDebuff;
import com.extrameteor.modules.CreativeFlight;
import com.extrameteor.modules.SprintReset;
import com.extrameteor.modules.Stop;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** Modules stay switched on under stop, do nothing, and come back when it goes off. */
public class StopTest implements FabricClientGameTest {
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

            toggle(AntiDebuff.class);
            toggle(CreativeFlight.class);
            context.waitTicks(5);
            toggle(Stop.class);
            context.waitTicks(5);
            report("still switched on", switchedOn(AntiDebuff.class) && switchedOn(CreativeFlight.class), "in the active list");
            report("not running", !running(AntiDebuff.class) && !running(CreativeFlight.class) && running(Stop.class)
                && !mayFly(), "inactive, may not fly");

            double risen = rise();
            report("levitation works", risen > 1, String.format("rose %.1f", risen));

            toggle(SprintReset.class);
            report("switches on while stopped", switchedOn(SprintReset.class) && !running(SprintReset.class), "on, not running");
            context.runOnClient(mc -> Modules.get().get(AntiDebuff.class).enable());
            report("enable leaves it on", switchedOn(AntiDebuff.class), "not flipped off");
            toggle(CreativeFlight.class);
            report("switches off while stopped", !switchedOn(CreativeFlight.class), "off");
            toggle(CreativeFlight.class);

            toggle(Stop.class);
            context.waitTicks(5);
            report("running again", running(AntiDebuff.class) && running(CreativeFlight.class) && running(SprintReset.class)
                && mayFly(), "active, may fly");

            double held = rise();
            report("levitation ignored again", held < 0.2, String.format("rose %.1f", held));

            toggle(AntiDebuff.class);
            toggle(CreativeFlight.class);
            toggle(SprintReset.class);
        }

        if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
        LOG.info("All stop cases passed");
    }

    private void toggle(Class<? extends Module> module) {
        context.runOnClient(mc -> Modules.get().get(module).toggle());
    }

    private boolean switchedOn(Class<? extends Module> module) {
        return context.computeOnClient(mc -> Modules.get().getActive().contains(Modules.get().get(module)));
    }

    private boolean running(Class<? extends Module> module) {
        return context.computeOnClient(mc -> Modules.get().isActive(module));
    }

    private boolean mayFly() {
        return context.computeOnClient(mc -> mc.player.getAbilities().mayfly);
    }

    private double rise() {
        server.runCommand("effect clear @p");
        server.runCommand("fill -5 99 -5 5 99 5 minecraft:bedrock");
        server.runCommand("fill -5 100 -5 5 112 5 minecraft:air");
        server.runCommand("tp @p 0.5 100 0.5 0 0");
        context.waitTicks(20);
        server.runCommand("effect give @p minecraft:levitation 60 1");
        context.waitTicks(60);
        return context.computeOnClient(mc -> mc.player.getY()) - 100;
    }

    private void report(String name, boolean ok, String detail) {
        if (ok) LOG.info("stop {}: ok, {}", name, detail);
        else failures.add("stop " + name + ": " + detail);
    }
}
