package com.extrameteor.test;

import com.extrameteor.modules.InstantReload;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Plays instant-reload with real key presses: load once, then click. */
@SuppressWarnings("UnstableApiUsage")
public class InstantReloadTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("cart-test");
    private static final int CLICKS = 10;
    private static final int TICKS_PER_CLICK = 6;

    private final List<String> failures = new ArrayList<>();
    private ClientGameTestContext context;
    private TestServerContext server;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        if ("cart".equals(System.getenv("ONLY_TEST"))) return;

        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            server = world.getServer();
            context.waitTicks(40);
            server.runCommand("gamemode survival @p");
            server.runCommand("fill -9 99 -9 9 99 9 minecraft:obsidian");
            server.runCommand("tp @p 0.5 100 0.5 0 0");
            context.waitTicks(10);

            // Without the module a click right after a shot only starts a reload.
            give("weapon.mainhand", false);
            load();
            int normal = shotsFired();
            check("without the module, " + normal + " shots from " + CLICKS + " clicks", normal <= 1);

            for (String hand : new String[] { "weapon.mainhand", "weapon.offhand" }) {
                give(hand, false);
                setModule(true);
                load();
                check(hand + ": not slowed down after loading", client(mc -> !mc.player.isUsingItem()));
                int shots = shotsFired();
                check(hand + ": " + shots + " shots from " + CLICKS + " clicks", shots == CLICKS);
                check(hand + ": loaded again after the last shot", client(mc -> isCharged(mc.player.getInventory().getItem(0))
                    || isCharged(mc.player.getOffhandItem())));
                setModule(false);
                context.waitTicks(5);
            }

            checkAttackAndSwitching();
            checkEating();
        }

        if (!failures.isEmpty()) throw new AssertionError(failures.size() + " reload cases failed:\n" + String.join("\n", failures));
        LOG.info("All instant-reload cases passed");
    }

    private void checkAttackAndSwitching() {
        give("weapon.mainhand", true);
        setModule(true);
        load();

        // Hitting something still works while the server thinks you are loading.
        server.runCommand("summon minecraft:villager 0.5 100 2.5 {NoAI:1b}");
        context.waitTicks(10);
        context.getInput().pressKey(options -> options.keyAttack);
        context.waitTicks(5);
        check("attacking still works", server.computeOnServer(minecraft -> {
            for (var entity : minecraft.overworld().getAllEntities()) {
                if (entity instanceof Villager villager) return villager.getHealth() < villager.getMaxHealth();
            }
            return false;
        }));
        server.runCommand("kill @e[type=!minecraft:player]");
        context.waitTicks(5);

        // Leaving the slot ends the charge; one normal load brings it back.
        select(3);
        context.waitTicks(5);
        select(0);
        context.waitTicks(5);
        click();
        context.waitTicks(3);
        load();
        int shots = shotsFired();
        check("after switching slots and loading once, " + shots + " shots", shots == CLICKS);
        setModule(false);
        context.waitTicks(5);
    }

    private void checkEating() {
        give("weapon.offhand", false);
        server.runCommand("item replace entity @p hotbar.1 with minecraft:golden_apple 3");
        setModule(true);
        load();
        select(1);
        context.waitTicks(3);
        context.getInput().holdKeyFor(options -> options.keyUse, 45);
        context.waitTicks(10);
        int apples = context.computeOnClient(mc -> mc.player.getInventory().countItem(Items.GOLDEN_APPLE));
        check("eating with a loaded offhand crossbow, " + apples + " of 3 apples left", apples == 2);
        setModule(false);
    }

    private void give(String hand, boolean keepWorld) {
        server.runCommand("clear @p");
        server.runCommand("effect clear @p");
        server.runCommand("item replace entity @p " + hand + " with minecraft:crossbow");
        server.runCommand("item replace entity @p inventory.0 with minecraft:arrow 64");
        // A golden apple can only be eaten when something can use it.
        server.runCommand("kill @e[type=!minecraft:player]");
        context.waitTicks(5);
        select(0);
        context.waitTicks(5);
    }

    /** Loads the way a player does: hold right click until it is charged, then let go. */
    private void load() {
        context.getInput().holdKeyFor(options -> options.keyUse, 32);
        context.waitTicks(3);
    }

    private void click() {
        context.getInput().holdKeyFor(options -> options.keyUse, 1);
    }

    private int shotsFired() {
        int before = arrows();
        boolean chargedBefore = client(mc -> isCharged(mc.player.getInventory().getItem(0)) || isCharged(mc.player.getOffhandItem()));
        for (int i = 0; i < CLICKS; i++) {
            click();
            context.waitTicks(TICKS_PER_CLICK - 1);
        }
        context.waitTicks(5);
        boolean chargedAfter = client(mc -> isCharged(mc.player.getInventory().getItem(0)) || isCharged(mc.player.getOffhandItem()));
        // Arrows leave the inventory when loading, so correct for what was and is in the crossbow.
        return before - arrows() + (chargedBefore ? 1 : 0) - (chargedAfter ? 1 : 0);
    }

    private int arrows() {
        return context.computeOnClient(mc -> mc.player.getInventory().countItem(Items.ARROW));
    }

    private void select(int slot) {
        context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(slot));
    }

    private void setModule(boolean on) {
        context.runOnClient(mc -> {
            InstantReload module = Modules.get().get(InstantReload.class);
            if (module.isActive() != on) module.toggle();
        });
    }

    private boolean client(Predicate<Minecraft> condition) {
        return context.computeOnClient(condition::test);
    }

    private void check(String what, boolean passed) {
        if (passed) LOG.info("reload {}: ok", what);
        else {
            LOG.info("reload {}: FAILED", what);
            failures.add(what);
        }
    }

    private static boolean isCharged(ItemStack stack) {
        ChargedProjectiles loaded = stack.get(DataComponents.CHARGED_PROJECTILES);
        return loaded != null && !loaded.isEmpty();
    }
}
