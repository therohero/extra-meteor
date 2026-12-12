package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.entity.player.DoAttackEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Predicate;

/**
 * Selects the best hotbar item for a hit in the same tick as the attack, so the hit is made with it while the
 * attack charge of the previously held item is kept.
 */
public class BetterAttributeSwap extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgFall = settings.createGroup("Fall Distances");
    private final SettingGroup sgSwapBack = settings.createGroup("Swap Back");

    private final Setting<Boolean> shieldBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("shield-break")
        .description("Swaps to an axe when the target's raised shield would block the hit.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> densityMace = sgGeneral.add(new BoolSetting.Builder()
        .name("density-mace")
        .description("Swaps to a Density mace for deep falls.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> breachSwap = sgGeneral.add(new BoolSetting.Builder()
        .name("breach-swap")
        .description("Swaps to a Breach mace against armored targets.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> reachSwap = sgGeneral.add(new BoolSetting.Builder()
        .name("reach-swap")
        .description("Swaps from a spear to a mace while falling.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> totemHit = sgGeneral.add(new BoolSetting.Builder()
        .name("totem-hit")
        .description("Swaps from a totem to a sword or axe for the hit.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Double> densityMinFall = sgFall.add(new DoubleSetting.Builder()
        .name("density-min-fall")
        .description("Fall distance from which the Density mace is used.")
        .defaultValue(8.0)
        .range(1.6, 50.0)
        .sliderRange(1.6, 50.0)
        .visible(densityMace::get)
        .build()
    );

    private final Setting<Double> breachMaxFall = sgFall.add(new DoubleSetting.Builder()
        .name("breach-max-fall")
        .description("Fall distance above which the Breach mace is no longer used.")
        .defaultValue(7.0)
        .range(0.0, 50.0)
        .sliderRange(0.0, 50.0)
        .visible(breachSwap::get)
        .build()
    );

    private final Setting<Double> reachMinFall = sgFall.add(new DoubleSetting.Builder()
        .name("reach-min-fall")
        .description("Fall distance needed for the reach swap.")
        .defaultValue(1.6)
        .range(1.6, 10.0)
        .sliderRange(1.6, 10.0)
        .visible(reachSwap::get)
        .build()
    );

    private final Setting<Boolean> swapBack = sgSwapBack.add(new BoolSetting.Builder()
        .name("swap-back")
        .description("Selects the previous slot again after the hit.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> swapBackDelay = sgSwapBack.add(new IntSetting.Builder()
        .name("swap-back-delay")
        .description("Ticks before swapping back. 1 is the very next tick.")
        .defaultValue(1)
        .range(1, 20)
        .sliderRange(1, 20)
        .visible(swapBack::get)
        .build()
    );

    private int originSlot = -1;
    private int swappedSlot = -1;
    private int backTicks;
    // A click fires both attack events, so only the first one in a tick may swap.
    private boolean swappedThisTick;

    public BetterAttributeSwap() {
        super(ExtraMeteor.CATEGORY, "better-attribute-swap", "Instantly swaps to the right item for each hit on a player.");
    }

    @Override
    public void onDeactivate() {
        originSlot = -1;
        swappedSlot = -1;
        swappedThisTick = false;
    }

    /** Your own clicks. Runs before the game reads the held item, so it also covers spear stabs. */
    @EventHandler
    private void onDoAttack(DoAttackEvent event) {
        if (mc.hitResult instanceof EntityHitResult hit) beforeAttack(hit.getEntity());
    }

    /** Attacks made by modules such as Kill Aura and Trigger Bot. */
    @EventHandler
    private void onAttackEntity(AttackEntityEvent event) {
        beforeAttack(event.entity);
    }

    // Runs ahead of modules that attack during the tick.
    @EventHandler(priority = EventPriority.HIGHEST)
    private void onTick(TickEvent.Pre event) {
        swappedThisTick = false;
        if (mc.player == null || swappedSlot < 0) return;

        // Leave the slot alone if you changed it yourself.
        boolean unchanged = mc.player.getInventory().getSelectedSlot() == swappedSlot;
        if (unchanged && swapBack.get()) {
            if (--backTicks > 0) return;
            InvUtils.swap(originSlot, false);
        }

        originSlot = -1;
        swappedSlot = -1;
    }

    private void beforeAttack(Entity entity) {
        if (mc.player == null || swappedThisTick || mc.player.isSpectator()) return;
        if (!(entity instanceof Player target)) return;

        ItemStack held = mc.player.getMainHandItem();
        Predicate<ItemStack> wanted = choose(target, held);
        if (wanted == null || wanted.test(held)) return;

        int slot = findInHotbar(wanted);
        if (slot < 0) return;

        int current = mc.player.getInventory().getSelectedSlot();
        if (!InvUtils.swap(slot, false)) return;

        if (swappedSlot < 0) originSlot = current;
        swappedSlot = slot;
        backTicks = swapBackDelay.get();
        swappedThisTick = true;
    }

    /** Checked in order; the first that applies wins. */
    private Predicate<ItemStack> choose(Player target, ItemStack held) {
        if (shieldBreak.get() && !isAxe(held) && shieldBlocks(target) && has(this::isAxe)) {
            return this::isAxe;
        }

        if (densityMace.get() && isFalling(densityMinFall.get()) && has(this::isDensityMace)) {
            return this::isDensityMace;
        }

        boolean deepFall = isFalling(0) && mc.player.fallDistance > breachMaxFall.get();
        if (breachSwap.get() && !deepFall && wearsArmor(target) && has(this::isBreachMace)) {
            return this::isBreachMace;
        }

        if (reachSwap.get() && held.is(ItemTags.SPEARS) && isFalling(reachMinFall.get()) && has(this::isMace)) {
            return this::isMace;
        }

        if (totemHit.get() && held.is(Items.TOTEM_OF_UNDYING)) {
            if (has(this::isSword)) return this::isSword;
            if (has(this::isAxe)) return this::isAxe;
        }

        return null;
    }

    private int findInHotbar(Predicate<ItemStack> wanted) {
        for (int slot = 0; slot < 9; slot++) {
            if (wanted.test(mc.player.getInventory().getItem(slot))) return slot;
        }
        return -1;
    }

    private boolean has(Predicate<ItemStack> wanted) {
        return findInHotbar(wanted) >= 0;
    }

    private boolean isFalling(double minDistance) {
        return !mc.player.onGround()
            && !mc.player.isFallFlying()
            && mc.player.getDeltaMovement().y < 0
            && mc.player.fallDistance >= minDistance;
    }

    /** A shield only blocks hits coming from the side its holder is facing. */
    private boolean shieldBlocks(Player target) {
        if (!target.isBlocking()) return false;

        Vec3 facing = Entity.calculateViewVector(0, target.getYHeadRot());
        Vec3 toPlayer = mc.player.position().subtract(target.position());
        return facing.x * toPlayer.x + facing.z * toPlayer.z > 0;
    }

    /** The armor attribute of other players is not always synced, so worn pieces count too. */
    private boolean wearsArmor(Player target) {
        return target.getAttributeValue(Attributes.ARMOR) > 0
            || !target.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
            || !target.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            || !target.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
            || !target.getItemBySlot(EquipmentSlot.FEET).isEmpty();
    }

    private boolean isAxe(ItemStack stack) {
        return stack.is(ItemTags.AXES);
    }

    private boolean isSword(ItemStack stack) {
        return stack.is(ItemTags.SWORDS);
    }

    private boolean isMace(ItemStack stack) {
        return stack.is(Items.MACE);
    }

    private boolean isDensityMace(ItemStack stack) {
        return isMace(stack) && Utils.hasEnchantment(stack, Enchantments.DENSITY);
    }

    private boolean isBreachMace(ItemStack stack) {
        return isMace(stack) && Utils.hasEnchantment(stack, Enchantments.BREACH);
    }
}
