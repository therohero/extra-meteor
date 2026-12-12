package com.extrameteor.test;

import com.extrameteor.modules.CartAura;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Runs cart-aura in a real singleplayer world and checks that villagers actually get blown up. */
@SuppressWarnings("UnstableApiUsage")
public class CartAuraTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("cart-test");
    private static final int GIVE_UP = 100;

    private final List<String> failures = new ArrayList<>();
    private ClientGameTestContext context;
    private TestServerContext server;
    private boolean tracing;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        if ("reload".equals(System.getenv("ONLY_TEST"))) return;

        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            server = world.getServer();
            context.waitTicks(40);
            server.runCommand("gamemode survival @p");
            server.runCommand("effect give @p minecraft:resistance infinite 4 true");

            String trace = System.getenv("CART_TRACE");
            if (trace != null) {
                String[] parts = trace.split(",");
                tracing = true;
                int angle = Integer.parseInt(parts[2]);
                strike(CartAura.Mode.valueOf(parts[0]), Double.parseDouble(parts[1]), angle, angle + 135, false);
                return;
            }

            checkLoadingCannotBeSkipped();

            // Every direction, several distances, while looking somewhere else entirely.
            for (CartAura.Mode mode : new CartAura.Mode[] { CartAura.Mode.Crossbow, CartAura.Mode.FlameBow }) {
                for (double distance : new double[] { 3.2, 4.0, 4.8 }) {
                    for (int angle = 0; angle < 360; angle += 45) {
                        strike(mode, distance, angle, angle + 135, false);
                    }
                }
            }

            // With a totem in the offhand the weapon stays in the main hand.
            for (int angle = 0; angle < 360; angle += 90) {
                strike(CartAura.Mode.Crossbow, 4.0, angle, angle + 135, true);
                strike(CartAura.Mode.FlameBow, 4.8, angle, angle + 135, true);
            }

            rapidFire(CartAura.Mode.Crossbow);
            rapidFire(CartAura.Mode.FlameBow);
            noStrayShots(CartAura.Mode.Crossbow);
            noStrayShots(CartAura.Mode.FlameBow);
            interruptions();

            // Both modules at once must not get in each other's way.
            context.runOnClient(mc -> Modules.get().get(com.extrameteor.modules.InstantReload.class).toggle());
            rapidFire(CartAura.Mode.Crossbow);
            rapidFire(CartAura.Mode.FlameBow);
            noStrayShots(CartAura.Mode.Crossbow);
            context.runOnClient(mc -> Modules.get().get(com.extrameteor.modules.InstantReload.class).toggle());
        }

        if (!failures.isEmpty()) throw new AssertionError(failures.size() + " cases failed:\n" + String.join("\n", failures));
        LOG.info("All cart-aura cases passed");
    }

    private void strike(CartAura.Mode mode, double distance, int angle, int yaw, boolean totem) {
        String name = String.format(Locale.ROOT, "%s distance=%.1f angle=%d%s", mode, distance, angle, totem ? " totem" : "");

        reset(yaw);
        give(mode);
        if (totem) server.runCommand("item replace entity @p weapon.offhand with minecraft:totem_of_undying");
        context.waitTicks(5);
        enable(mode);
        // The crossbow is loaded ahead of time, before anyone shows up.
        context.waitTicks(mode == CartAura.Mode.Crossbow ? 35 : 2);
        if (mode == CartAura.Mode.Crossbow && !context.computeOnClient(mc ->
            isCharged(mc.player.getInventory().getItem(0)) || isCharged(mc.player.getOffhandItem()))) {
            failures.add(name + ": the crossbow was not loaded in advance");
        }

        int ticks = killOne(distance, angle);
        int arrows = 64 - arrows();
        disable();
        context.waitTicks(3);

        int allowed = mode == CartAura.Mode.Crossbow ? 10 : totem ? 30 : 18;
        if (ticks >= GIVE_UP) failures.add(name + ": villager survived");
        else {
            LOG.info("{}: blown up after {} ticks, {} arrows used", name, ticks, arrows);
            if (ticks > allowed) failures.add(name + ": too slow, " + ticks + " ticks");
            if (arrows != 1) failures.add(name + ": used " + arrows + " arrows");
        }
        checkPutBack(name, totem);
    }

    /** Summons a villager and returns how many ticks it lived. */
    private int killOne(double distance, int angle) {
        double x = 0.5 + distance * Math.cos(Math.toRadians(angle));
        double z = 0.5 + distance * Math.sin(Math.toRadians(angle));
        server.runCommand(String.format(Locale.ROOT, "summon minecraft:villager %.2f 100 %.2f {NoAI:1b}", x, z));

        int ticks = 0;
        while (ticks < GIVE_UP && villagerAlive()) {
            context.waitTick();
            ticks++;
            if (tracing && ticks < 25) describe("tick " + ticks);
        }
        return ticks;
    }

    /** Left on, every kill after the first should be instant: no 25 tick reload between shots. */
    private void rapidFire(CartAura.Mode mode) {
        reset(0);
        give(mode);
        for (int slot = 2; slot < 9; slot++) server.runCommand("item replace entity @p inventory." + slot + " with minecraft:tnt_minecart");
        context.waitTicks(5);
        enable(mode);
        context.waitTicks(35);

        List<Integer> times = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            int angle = i * 90;
            // Explosions push the player around.
            server.runCommand("tp @p 0.5 100 0.5 0 0");
            context.waitTicks(2);
            times.add(killOne(4.0, angle));
            server.runCommand("kill @e[type=!minecraft:player]");
            server.runCommand("fill -9 99 -9 9 99 9 minecraft:obsidian");
            server.runCommand("fill -9 100 -9 9 104 9 minecraft:air");
            // The first shot was loaded the normal way and needs one more full charge. After that the charge is held,
            // so a pause far shorter than the 25 ticks a reload takes must be enough.
            context.waitTicks(i == 0 ? 30 : 4);
        }
        int cartsInHotbar = context.computeOnClient(mc -> mc.player.getInventory().countItem(Items.TNT_MINECART));
        disable();
        context.waitTicks(3);

        LOG.info("rapid {}: ticks per kill {}, {} carts left", mode, times, cartsInHotbar);
        // A bow has to be drawn again after every shot.
        int allowed = mode == CartAura.Mode.Crossbow ? 12 : 17;
        for (int i = 1; i < times.size(); i++) {
            if (times.get(i) > allowed) failures.add("rapid " + mode + ": kill " + (i + 1) + " took " + times.get(i) + " ticks");
        }
    }

    /** A target that comes and goes, and turning the module off, must not loose an arrow. */
    private void noStrayShots(CartAura.Mode mode) {
        reset(0);
        give(mode);
        server.runCommand("item replace entity @p hotbar.3 with minecraft:air");
        server.runCommand("item replace entity @p inventory.0 with minecraft:air");
        context.waitTicks(5);
        // No carts: nothing may ever be shot.
        enable(mode);
        context.waitTicks(30);
        server.runCommand("item replace entity @p hotbar.3 with minecraft:tnt_minecart");
        // Too far to place anything, close enough to draw.
        server.runCommand("summon minecraft:villager 7.5 100 0.5 {NoAI:1b}");
        context.waitTicks(30);
        server.runCommand("tp @e[type=minecraft:villager] 40 100 40");
        context.waitTicks(30);
        disable();
        context.waitTicks(10);

        int used = 64 - arrows();
        int loaded = context.computeOnClient(mc -> isCharged(mc.player.getInventory().getItem(0)) ? 1 : 0);
        if (used > loaded) failures.add("stray " + mode + ": " + used + " arrows left the inventory");
        else LOG.info("stray {}: no arrow was fired", mode);
        checkPutBack("stray " + mode, false);
    }

    /** Attacking and eating must still work while a draw is held, and a screen must not end it with a shot. */
    private void interruptions() {
        reset(0);
        give(CartAura.Mode.FlameBow);
        server.runCommand("item replace entity @p hotbar.5 with minecraft:golden_apple");
        context.waitTicks(5);
        enable(CartAura.Mode.FlameBow);
        // Too far to place anything, so the draw is simply held.
        server.runCommand("summon minecraft:villager 7.5 100 0.5 {NoAI:1b}");
        context.waitTicks(20);
        expect("interrupt: the draw is held near a target", mc -> mc.player.isUsingItem());

        context.runOnClient(mc -> mc.options.keyAttack.setDown(true));
        context.waitTicks(3);
        expect("interrupt: attacking lets go of the draw", mc -> !mc.player.isUsingItem());
        context.runOnClient(mc -> mc.options.keyAttack.setDown(false));
        context.waitTicks(5);

        context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(5));
        context.waitTicks(3);
        expect("interrupt: holding food lets go of the draw", mc -> !mc.player.isUsingItem());
        context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(4));
        context.waitTicks(5);

        context.setScreen(() -> new net.minecraft.client.gui.screens.inventory.InventoryScreen(net.minecraft.client.Minecraft.getInstance().player));
        context.waitTicks(30);
        context.setScreen(() -> null);
        context.waitTicks(10);
        expect("interrupt: the draw is held again after the inventory", mc -> mc.player.isUsingItem());

        disable();
        context.waitTicks(10);
        expect("interrupt: no arrow was fired", mc -> mc.player.getInventory().countItem(Items.ARROW) == 64);
        checkPutBack("interrupt", false);
    }

    private void expect(String what, java.util.function.Predicate<net.minecraft.client.Minecraft> condition) {
        if (context.computeOnClient(condition::test)) LOG.info("{}: ok", what);
        else failures.add(what + ": failed");
    }

    private void checkPutBack(String name, boolean totem) {
        String problem = context.computeOnClient(mc -> {
            if (mc.player.isUsingItem()) return "still using an item";
            if (mc.options.keyUse.isDown()) return "use key left down";
            ItemStack offhand = mc.player.getOffhandItem();
            if (totem ? !offhand.is(Items.TOTEM_OF_UNDYING) : !offhand.isEmpty()) return "offhand not restored: " + offhand;
            ItemStack first = mc.player.getInventory().getItem(0);
            if (!first.is(Items.CROSSBOW) && !first.is(Items.BOW)) return "weapon not back in its slot: " + first;
            return null;
        });
        if (problem != null) failures.add(name + ": " + problem);
    }

    private int arrows() {
        return context.computeOnClient(mc -> mc.player.getInventory().countItem(Items.ARROW));
    }

    /** Vanilla counts the charge on the server. Neither spamming use nor creative mode may shorten it. */
    private void checkLoadingCannotBeSkipped() {
        for (String gameMode : new String[] { "survival", "creative" }) {
            reset(0);
            server.runCommand("gamemode " + gameMode + " @p");
            give(CartAura.Mode.Crossbow);
            context.waitTicks(5);

            for (int tick = 0; tick < 20; tick++) {
                context.runOnClient(mc -> {
                    mc.options.keyUse.setDown(true);
                    for (int i = 0; i < 20; i++) mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
                });
                context.waitTick();
            }
            context.runOnClient(mc -> {
                mc.options.keyUse.setDown(false);
                mc.gameMode.releaseUsingItem(mc.player);
            });
            context.waitTicks(5);

            boolean charged = context.computeOnClient(mc -> isCharged(mc.player.getInventory().getItem(0)));
            if (charged) failures.add(gameMode + ": the crossbow loaded in under 25 ticks");
            else LOG.info("{}: spamming use for 20 ticks does not load the crossbow", gameMode);
        }
        server.runCommand("gamemode survival @p");
    }

    private void reset(int yaw) {
        server.runCommand("kill @e[type=!minecraft:player]");
        server.runCommand("clear @p");
        server.runCommand("fill -9 99 -9 9 99 9 minecraft:obsidian");
        server.runCommand("fill -9 100 -9 9 104 9 minecraft:air");
        server.runCommand("tp @p 0.5 100 0.5 " + yaw + " 0");
        context.waitTicks(10);
        server.runCommand("kill @e[type=!minecraft:player]");
    }

    private void give(CartAura.Mode mode) {
        if (mode == CartAura.Mode.Crossbow) {
            server.runCommand("item replace entity @p hotbar.0 with minecraft:crossbow");
            server.runCommand("item replace entity @p hotbar.1 with minecraft:flint_and_steel");
        } else {
            server.runCommand("item replace entity @p hotbar.0 with minecraft:bow[minecraft:enchantments={\"minecraft:flame\":1}]");
        }
        server.runCommand("item replace entity @p hotbar.2 with minecraft:rail 64");
        server.runCommand("item replace entity @p hotbar.3 with minecraft:tnt_minecart");
        server.runCommand("item replace entity @p inventory.0 with minecraft:tnt_minecart");
        server.runCommand("item replace entity @p inventory.1 with minecraft:arrow 64");
    }

    @SuppressWarnings("unchecked")
    private void enable(CartAura.Mode mode) {
        context.runOnClient(mc -> {
            CartAura module = Modules.get().get(CartAura.class);
            ((Setting<Boolean>) module.settings.get("only-players")).set(false);
            ((Setting<CartAura.Mode>) module.settings.get("mode")).set(mode);
            mc.player.getInventory().setSelectedSlot(4);
            if (!module.isActive()) module.toggle();
        });
    }

    private void disable() {
        context.runOnClient(mc -> {
            CartAura module = Modules.get().get(CartAura.class);
            if (module.isActive()) module.toggle();
        });
    }

    private void describe(String name) {
        server.runOnServer(minecraft -> {
            StringBuilder out = new StringBuilder(name);
            for (var entity : minecraft.overworld().getAllEntities()) {
                out.append(String.format(Locale.ROOT, " | %s %.2f %.2f %.2f", entity.getType().toShortString(), entity.getX(), entity.getY(), entity.getZ()));
                if (entity instanceof net.minecraft.world.entity.projectile.arrow.AbstractArrow arrow) out.append(" fire=").append(arrow.isOnFire());
                if (entity instanceof Villager villager) out.append(" hp=").append(villager.getHealth()).append(" arrows=").append(villager.getArrowCount());
            }
            for (var pos : net.minecraft.core.BlockPos.betweenClosed(-9, 100, -9, 9, 101, 9)) {
                var state = minecraft.overworld().getBlockState(pos);
                if (!state.isAir()) out.append(" | ").append(state.getBlock().getDescriptionId().replace("block.minecraft.", "")).append(' ').append(pos.toShortString());
            }
            LOG.info("{}", out);
        });
    }

    private boolean villagerAlive() {
        return server.computeOnServer(minecraft -> {
            for (var entity : minecraft.overworld().getAllEntities()) {
                if (entity instanceof Villager villager && villager.isAlive()) return true;
            }
            return false;
        });
    }

    private static boolean isCharged(ItemStack stack) {
        ChargedProjectiles loaded = stack.get(DataComponents.CHARGED_PROJECTILES);
        return loaded != null && !loaded.isEmpty();
    }
}
