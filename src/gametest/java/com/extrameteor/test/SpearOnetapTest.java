package com.extrameteor.test;

import com.extrameteor.modules.SpearOnetap;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** A wooden spear against a zombie in Protection IV netherite, which has slightly more armor than a player. */
public class SpearOnetapTest implements FabricClientGameTest {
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
            server.runCommand("difficulty normal");
            server.runCommand("gamemode survival @p");
            server.runCommand("fill -4 99 -14 4 99 8 minecraft:bedrock");
            server.runCommand("fill -4 100 -14 4 104 8 minecraft:air");
            server.runCommand("item replace entity @p weapon.mainhand with minecraft:wooden_spear");

            toggle(false);
            report("survives with the module off", charge(), true);
            toggle(true);
            report("dies to one hit", charge(), false);

            // A netherite spear's charge is over after 8.75 s, so by now it must have been raised again.
            server.runCommand("item replace entity @p weapon.mainhand with minecraft:netherite_spear");
            report("dies after holding the charge for 10 s", charge(200), false);
            server.runCommand("item replace entity @p weapon.mainhand with minecraft:wooden_spear");

            // No room behind, so no lunge.
            server.runCommand("fill -4 100 -4 4 103 -4 minecraft:bedrock");
            report("survives against a wall", charge(), true);
            toggle(false);
        }

        if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
        LOG.info("All spear-onetap cases passed");
    }

    private boolean charge() {
        return charge(0);
    }

    /** Holds right click, for a while without a target, at a fresh zombie three blocks ahead and says whether it lived. */
    private boolean charge(int before) {
        server.runCommand("kill @e[type=!player]");
        server.runCommand("tp @p 0.5 100 0.5 0 0");
        context.waitTicks(10);
        context.runOnClient(mc -> mc.options.keyUse.setDown(true));
        context.waitTicks(before);
        String piece = "{id:\"minecraft:netherite_%s\",components:{\"minecraft:enchantments\":{\"minecraft:protection\":4}}}";
        server.runCommand("summon minecraft:husk 0.5 100 3.5 {NoAI:1b,PersistenceRequired:1b,equipment:{head:"
            + piece.formatted("helmet") + ",chest:" + piece.formatted("chestplate") + ",legs:"
            + piece.formatted("leggings") + ",feet:" + piece.formatted("boots") + "}}");
        context.waitTicks(40);
        context.runOnClient(mc -> mc.options.keyUse.setDown(false));
        context.waitTicks(30);

        return server.computeOnServer(s -> !s.overworld().getEntities(
            net.minecraft.world.entity.EntityTypes.HUSK, husk -> husk.isAlive()).isEmpty());
    }

    private void toggle(boolean on) {
        context.runOnClient(mc -> {
            SpearOnetap module = Modules.get().get(SpearOnetap.class);
            if (module.isActive() != on) module.toggle();
        });
    }

    private void report(String name, boolean alive, boolean expected) {
        if (alive == expected) LOG.info("spear-onetap {}: ok", name);
        else failures.add("spear-onetap " + name + ": husk " + (alive ? "lived" : "died"));
    }
}
