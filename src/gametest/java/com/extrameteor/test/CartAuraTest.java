package com.extrameteor.test;

import com.extrameteor.modules.AutoBlockExplosives;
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
    private enum Weapon { Crossbow, FlameBow }

    private static final Logger LOG = LoggerFactory.getLogger("cart-test");
    private static final int GIVE_UP = 100;

    private final List<String> failures = new ArrayList<>();
    private ClientGameTestContext context;
    private TestServerContext server;
    private boolean tracing;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;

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
                strike(Weapon.valueOf(parts[0]), Double.parseDouble(parts[1]), angle, angle + 135, false);
                return;
            }

            // Every direction, several distances, while looking somewhere else entirely.
            for (Weapon mode : new Weapon[] { Weapon.Crossbow, Weapon.FlameBow }) {
                for (double distance : new double[] { 3.2, 4.0, 4.8 }) {
                    for (int angle = 0; angle < 360; angle += 45) {
                        strike(mode, distance, angle, angle + 135, false);
                    }
                }
            }

            // With a totem in the offhand the weapon stays in the main hand.
            for (int angle = 0; angle < 360; angle += 90) {
                strike(Weapon.Crossbow, 4.0, angle, angle + 135, true);
                strike(Weapon.FlameBow, 4.8, angle, angle + 135, true);
            }

            rapidFire(Weapon.Crossbow);
            rapidFire(Weapon.FlameBow);
            noStrayShots(Weapon.Crossbow);
            noStrayShots(Weapon.FlameBow);
            interruptions();

            creativeWithoutArrows();
            heldWeaponWins();
            itemsFromTheInventory();
            walkingTargets();
            plantsInTheWay();
            shieldedShots();
            saysWhatIsMissing();

        }

        if (!failures.isEmpty()) throw new AssertionError(failures.size() + " cases failed:\n" + String.join("\n", failures));
        LOG.info("All cart-aura cases passed");
    }

    private void strike(Weapon mode, double distance, int angle, int yaw, boolean totem) {
        String name = String.format(Locale.ROOT, "%s distance=%.1f angle=%d%s", mode, distance, angle, totem ? " totem" : "");

        reset(yaw);
        give(mode);
        if (totem) server.runCommand("item replace entity @p weapon.offhand with minecraft:totem_of_undying");
        context.waitTicks(5);
        enable(mode);
        // The crossbow is loaded ahead of time, before anyone shows up.
        context.waitTicks(mode == Weapon.Crossbow ? 35 : 2);
        if (mode == Weapon.Crossbow && !context.computeOnClient(mc ->
            isCharged(mc.player.getInventory().getItem(0)))) {
            failures.add(name + ": the crossbow was not loaded in advance");
        }

        int ticks = killOne(distance, angle);
        int arrows = 64 - arrows();
        disable();
        context.waitTicks(3);

        int allowed = mode == Weapon.Crossbow ? 10 : 18;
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

    /** Left on, it keeps killing one enemy after another. */
    private void rapidFire(Weapon mode) {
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
            context.waitTicks(4);
        }
        int cartsInHotbar = context.computeOnClient(mc -> mc.player.getInventory().countItem(Items.TNT_MINECART));
        disable();
        context.waitTicks(3);

        LOG.info("rapid {}: ticks per kill {}, {} carts left", mode, times, cartsInHotbar);
        // A crossbow needs its 25 tick reload after every shot, a bow only has to be drawn again.
        int allowed = mode == Weapon.Crossbow ? 35 : 17;
        for (int i = 1; i < times.size(); i++) {
            if (times.get(i) > allowed) failures.add("rapid " + mode + ": kill " + (i + 1) + " took " + times.get(i) + " ticks");
        }
    }

    /** An unreachable target, a lack of carts, or turning the module off mid draw must not loose an arrow. */
    private void noStrayShots(Weapon mode) {
        reset(0);
        give(mode);
        server.runCommand("item replace entity @p hotbar.3 with minecraft:air");
        server.runCommand("item replace entity @p inventory.0 with minecraft:air");
        context.waitTicks(5);
        // No carts: nothing may ever be shot.
        enable(mode);
        server.runCommand("summon minecraft:villager 4.5 100 0.5 {NoAI:1b}");
        context.waitTicks(30);
        server.runCommand("kill @e[type=!minecraft:player]");
        server.runCommand("item replace entity @p hotbar.3 with minecraft:tnt_minecart");
        // Too far to place anything.
        server.runCommand("summon minecraft:villager 7.5 100 0.5 {NoAI:1b}");
        context.waitTicks(30);
        expect("stray " + mode + ": no bow drawn without a spot", mc -> mode == Weapon.Crossbow || !mc.player.isUsingItem());
        server.runCommand("kill @e[type=!minecraft:player]");
        context.waitTicks(5);
        if (mode == Weapon.FlameBow) {
            // Turned off halfway through the draw.
            server.runCommand("summon minecraft:villager 4.5 100 0.5 {NoAI:1b}");
            context.waitTicks(4);
            expect("stray " + mode + ": drawing when turned off", mc -> mc.player.isUsingItem());
        }
        disable();
        context.waitTicks(10);

        int used = 64 - arrows();
        int loaded = context.computeOnClient(mc -> isCharged(mc.player.getInventory().getItem(0)) ? 1 : 0);
        if (used > loaded) failures.add("stray " + mode + ": " + used + " arrows left the inventory");
        else LOG.info("stray {}: no arrow was fired", mode);
        checkPutBack("stray " + mode, false);
    }

    /** Attacking, eating and an open screen all put the shot on hold. */
    private void interruptions() {
        reset(0);
        give(Weapon.FlameBow);
        server.runCommand("item replace entity @p hotbar.5 with minecraft:golden_apple");
        context.waitTicks(5);

        context.runOnClient(mc -> mc.options.keyAttack.setDown(true));
        enable(Weapon.FlameBow);
        server.runCommand("summon minecraft:villager 4.5 100 0.5 {NoAI:1b}");
        context.waitTicks(20);
        expect("interrupt: nothing while attacking", mc -> !mc.player.isUsingItem() && mc.player.getInventory().countItem(Items.ARROW) == 64);

        context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(5));
        context.runOnClient(mc -> mc.options.keyAttack.setDown(false));
        context.waitTicks(20);
        expect("interrupt: nothing while holding food", mc -> !mc.player.isUsingItem() && mc.player.getInventory().countItem(Items.ARROW) == 64);

        context.setScreen(() -> new net.minecraft.client.gui.screens.inventory.InventoryScreen(net.minecraft.client.Minecraft.getInstance().player));
        context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(4));
        context.waitTicks(20);
        expect("interrupt: nothing while the inventory is open", mc -> mc.player.getInventory().countItem(Items.ARROW) == 64);
        context.setScreen(() -> null);

        int ticks = 0;
        while (ticks < GIVE_UP && villagerAlive()) {
            context.waitTick();
            ticks++;
        }
        expect("interrupt: shoots once nothing is in the way", mc -> mc.player.getInventory().countItem(Items.ARROW) == 63);
        disable();
        context.waitTicks(3);
        checkPutBack("interrupt", false);
    }

    /** Creative shoots without arrows. */
    private void creativeWithoutArrows() {
        for (Weapon weapon : Weapon.values()) {
            reset(0);
            server.runCommand("gamemode creative @p");
            give(weapon);
            server.runCommand("item replace entity @p inventory.1 with minecraft:air");
            context.waitTicks(5);
            enable(weapon);
            context.waitTicks(35);
            int ticks = killOne(4.0, 0);
            result("creative " + weapon + " without arrows", ticks, 40);
            disable();
            server.runCommand("gamemode survival @p");
        }
    }

    private void heldWeaponWins() {
        for (Weapon held : Weapon.values()) {
            reset(0);
            give(Weapon.Crossbow);
            server.runCommand("item replace entity @p hotbar.6 with minecraft:bow[minecraft:enchantments={\"minecraft:flame\":1}]");
            context.waitTicks(5);
            context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(held == Weapon.Crossbow ? 0 : 6));
            setUp();
            context.waitTicks(35);
            int ticks = killOne(4.0, 90);
            context.waitTicks(3);
            boolean loaded = context.computeOnClient(mc -> isCharged(mc.player.getInventory().getItem(0)));
            // The crossbow stays untouched while the bow is in hand.
            boolean right = held == Weapon.Crossbow ? arrows() <= 63 : arrows() == 63 && !loaded;
            result("holding the " + held, ticks, 40);
            if (!right) failures.add("holding the " + held + ": the other weapon was used");
            disable();
        }
    }

    private void itemsFromTheInventory() {
        for (Weapon weapon : Weapon.values()) {
            reset(0);
            give(weapon);
            // Nothing but the weapon in the hotbar.
            server.runCommand("item replace entity @p hotbar.1 with minecraft:air");
            server.runCommand("item replace entity @p hotbar.2 with minecraft:air");
            server.runCommand("item replace entity @p hotbar.3 with minecraft:air");
            server.runCommand("item replace entity @p inventory.5 with minecraft:rail 64");
            server.runCommand("item replace entity @p inventory.6 with minecraft:flint_and_steel");
            server.runCommand("item replace entity @p weapon.offhand with minecraft:totem_of_undying");
            context.waitTicks(5);
            enable(weapon);
            context.waitTicks(35);
            int ticks = killOne(4.0, 180);
            result("inventory " + weapon, ticks, 40);
            disable();
            context.waitTicks(3);
            checkPutBack("inventory " + weapon, true);
            expect("inventory " + weapon + ": rails went back", mc -> mc.player.getInventory().countItem(Items.RAIL) == 63);
        }
    }

    /** Villagers with their normal behaviour, walking around. */
    private void walkingTargets() {
        for (Weapon weapon : Weapon.values()) {
            List<Integer> times = new ArrayList<>();
            for (int angle = 0; angle < 360; angle += 90) {
                reset(angle);
                give(weapon);
                for (int slot = 2; slot < 9; slot++) server.runCommand("item replace entity @p inventory." + slot + " with minecraft:tnt_minecart");
                // A small pen, so they stay within reach.
                server.runCommand("fill -5 100 -5 5 101 5 minecraft:glass hollow");
                server.runCommand("fill -4 100 -4 4 103 4 minecraft:air");
                context.waitTicks(5);
                enable(weapon);
                context.waitTicks(35);
                double x = 0.5 + 3.8 * Math.cos(Math.toRadians(angle));
                double z = 0.5 + 3.8 * Math.sin(Math.toRadians(angle));
                server.runCommand(String.format(Locale.ROOT, "summon minecraft:villager %.2f 100 %.2f", x, z));
                int ticks = 0;
                while (ticks < 300 && villagerAlive()) {
                    context.waitTick();
                    ticks++;
                }
                times.add(ticks);
                disable();
            }
            LOG.info("walking {}: ticks per kill {}", weapon, times);
            for (int ticks : times) {
                if (ticks >= 300) failures.add("walking " + weapon + ": villager survived");
            }
        }
    }

    /** Grass and flowers where the rail and the fire go. */
    private void plantsInTheWay() {
        for (Weapon weapon : Weapon.values()) {
            for (String plant : new String[] { "short_grass", "dandelion", "tall_grass" }) {
                for (int angle : new int[] { 0, 45, 90, 200 }) {
                    reset(angle);
                    give(weapon);
                    server.runCommand("fill -6 99 -6 6 99 6 minecraft:grass_block");
                    if (plant.equals("tall_grass")) {
                        server.runCommand("fill -6 100 -6 6 100 6 minecraft:tall_grass[half=lower] replace minecraft:air strict");
                        server.runCommand("fill -6 101 -6 6 101 6 minecraft:tall_grass[half=upper] replace minecraft:air strict");
                    } else {
                        server.runCommand("fill -6 100 -6 6 100 6 minecraft:" + plant + " replace minecraft:air");
                    }
                    context.waitTicks(5);
                    enable(weapon);
                    context.waitTicks(35);
                    int ticks = killOne(3.8, angle);
                    result(plant + " " + weapon + " at " + angle, ticks, 40);
                    disable();
                }
            }
        }
    }

    /** With auto-block-explosives on, kills stay as fast and hurt a lot less, also with its blocks left standing. */
    private void shieldedShots() {
        for (Weapon weapon : Weapon.values()) {
            float open = 0;
            float covered = 0;
            List<String> detail = new ArrayList<>();
            for (boolean shield : new boolean[] { false, true }) {
                for (int angle = 0; angle < 360; angle += 45) {
                    reset(angle);
                    server.runCommand("fill -7 100 -7 7 104 7 minecraft:air");
                    server.runCommand("effect clear @p");
                    server.runCommand("effect give @p minecraft:health_boost infinite 49 true");
                    server.runCommand("effect give @p minecraft:instant_health 1 10 true");
                    give(weapon);
                    server.runCommand("item replace entity @p inventory.9 with minecraft:obsidian 64");
                    for (int slot = 2; slot < 9; slot++) server.runCommand("item replace entity @p inventory." + slot + " with minecraft:tnt_minecart");
                    context.waitTicks(10);
                    setBlocker(shield);
                    enable(weapon);
                    context.waitTicks(35);
                    // The second and third come from other sides while the first blocks still stand.
                    for (int turn : new int[] { 0, 90, 200 }) {
                        // Explosions knock you about.
                        server.runCommand("tp @p 0.5 100 0.5");
                        context.waitTicks(5);
                        float before = context.computeOnClient(mc -> mc.player.getHealth());
                        int ticks = killOne(3.8, angle + turn);
                        context.waitTicks(10);
                        float damage = before - context.computeOnClient(mc -> mc.player.getHealth());
                        if (shield) covered += damage;
                        else open += damage;
                        detail.add((shield ? "on " : "off ") + ticks + "t/" + Math.round(damage));
                        if (ticks >= 100) failures.add("shielded " + shield + " " + weapon + " at " + angle + "+" + turn + ": no kill");
                        server.runCommand("effect give @p minecraft:instant_health 1 10 true");
                        context.waitTicks(20);
                    }
                    disable();
                    setBlocker(false);
                }
            }
            LOG.info("shielded {}: damage over 24 shots {} without, {} with; ticks/damage {}", weapon, Math.round(open), Math.round(covered), detail);
            if (covered > open * 0.6f) failures.add("shielded " + weapon + ": barely less damage");
        }
        server.runCommand("effect clear @p");
        server.runCommand("effect give @p minecraft:resistance infinite 4 true");
    }

    private void setBlocker(boolean on) {
        context.runOnClient(mc -> {
            AutoBlockExplosives blocker = Modules.get().get(AutoBlockExplosives.class);
            if (blocker.isActive() != on) blocker.toggle();
        });
    }

    private void saysWhatIsMissing() {
        reset(0);
        give(Weapon.FlameBow);
        server.runCommand("item replace entity @p hotbar.0 with minecraft:bow");
        context.waitTicks(5);
        context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
        setUp();
        context.waitTicks(3);
        String problem = context.computeOnClient(mc -> Modules.get().get(CartAura.class).getInfoString());
        if ("your bow needs Flame".equals(problem)) LOG.info("missing: ok, says '{}'", problem);
        else failures.add("missing: said " + problem);
        disable();
    }

    private void result(String name, int ticks, int allowed) {
        if (ticks > allowed) failures.add(name + ": took " + ticks + " ticks");
        else LOG.info("{}: ok, {} ticks", name, ticks);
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
            if (!first.is(Items.CROSSBOW) && !first.is(Items.BOW)) return "weapon not in its slot: " + first;
            if (mc.player.getInventory().getSelectedSlot() != 4) return "previous slot not selected again";
            return null;
        });
        if (problem != null) failures.add(name + ": " + problem);
    }

    private int arrows() {
        return context.computeOnClient(mc -> mc.player.getInventory().countItem(Items.ARROW));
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

    private void give(Weapon mode) {
        if (mode == Weapon.Crossbow) {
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

    private void enable(Weapon mode) {
        context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(4));
        setUp();
    }

    @SuppressWarnings("unchecked")
    private void setUp() {
        context.runOnClient(mc -> {
            CartAura module = Modules.get().get(CartAura.class);
            ((Setting<Boolean>) module.settings.get("only-players")).set(false);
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
