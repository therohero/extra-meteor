package com.extrameteor.test;

import com.extrameteor.modules.AntiDebuff;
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

/** Effects handed out by command, with the module on. */
public class AntiDebuffTest implements FabricClientGameTest {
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

            // Milk from the inventory, with something else in both hands.
            reset();
            server.runCommand("item replace entity @p inventory.3 with minecraft:milk_bucket");
            server.runCommand("item replace entity @p weapon.offhand with minecraft:totem_of_undying");
            server.runCommand("item replace entity @p hotbar.0 with minecraft:bread 5");
            toggle(true);
            for (String effect : new String[] { "poison", "weakness", "mining_fatigue", "slowness" }) {
                server.runCommand("effect give @p minecraft:" + effect + " 60 0");
            }
            context.waitTicks(60);
            report("milk removes everything", serverEffects() == 0, serverEffects() + " effects left on the server");
            report("hands as before", context.computeOnClient(mc -> mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)
                && mc.player.getMainHandItem().getCount() == 5 && mc.player.getInventory().getItem(12).is(Items.BUCKET)
                && !mc.player.isUsingItem() && !mc.options.keyUse.isDown()), "offhand, main hand and bucket");

            // What the module can ignore is not worth a bucket.
            reset();
            server.runCommand("item replace entity @p inventory.3 with minecraft:milk_bucket");
            toggle(true);
            for (String effect : new String[] { "slowness", "levitation", "blindness", "darkness", "nausea" }) {
                server.runCommand("effect give @p minecraft:" + effect + " 60 0");
            }
            context.waitTicks(60);
            report("no milk for ignored effects", context.computeOnClient(mc -> mc.player.getInventory().countItem(Items.MILK_BUCKET) == 1),
                "bucket still full");

            reset();
            server.runCommand("item replace entity @p inventory.3 with minecraft:honey_bottle");
            toggle(true);
            // Slowness alongside does not rule out the honey.
            server.runCommand("effect give @p minecraft:slowness 60 0");
            server.runCommand("effect give @p minecraft:poison 60 0");
            context.waitTicks(70);
            report("honey against poison", serverEffects() == 1, serverEffects() + " effects left, slowness expected");

            double normal = walk(false, false);
            double slowed = walk(false, true);
            double ignored = walk(true, true);
            report("slowness ignored", slowed < normal * 0.6 && ignored > normal * 0.9,
                String.format("walked %.1f normally, %.1f slowed, %.1f with the module", normal, slowed, ignored));

            double risen = rise(false);
            double held = rise(true);
            report("levitation ignored", risen > 1 && held < 0.2, String.format("rose %.1f without, %.1f with", risen, held));
        }

        if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
        LOG.info("All anti-debuff cases passed");
    }

    private void reset() {
        toggle(false);
        server.runCommand("gamemode survival @p");
        server.runCommand("effect clear @p");
        server.runCommand("clear @p");
        server.runCommand("fill -5 99 -5 5 99 30 minecraft:bedrock");
        server.runCommand("fill -5 100 -5 5 112 30 minecraft:air");
        server.runCommand("tp @p 0.5 100 0.5 0 0");
        context.waitTicks(20);
    }

    private void toggle(boolean on) {
        context.runOnClient(mc -> {
            AntiDebuff module = Modules.get().get(AntiDebuff.class);
            if (module.isActive() != on) module.toggle();
        });
    }

    private int serverEffects() {
        return server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getActiveEffects().size());
    }

    private double walk(boolean module, boolean slow) {
        reset();
        toggle(module);
        if (slow) server.runCommand("effect give @p minecraft:slowness 60 3");
        context.waitTicks(10);
        double start = context.computeOnClient(mc -> mc.player.getZ());
        context.runOnClient(mc -> mc.options.keyUp.setDown(true));
        context.waitTicks(30);
        context.runOnClient(mc -> mc.options.keyUp.setDown(false));
        return context.computeOnClient(mc -> mc.player.getZ()) - start;
    }

    private double rise(boolean module) {
        reset();
        toggle(module);
        server.runCommand("effect give @p minecraft:levitation 60 1");
        context.waitTicks(60);
        return context.computeOnClient(mc -> mc.player.getY()) - 100;
    }

    private void report(String name, boolean ok, String detail) {
        if (ok) LOG.info("anti-debuff {}: ok, {}", name, detail);
        else failures.add("anti-debuff " + name + ": " + detail);
    }
}
