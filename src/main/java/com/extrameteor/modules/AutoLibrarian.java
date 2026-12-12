package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnchantmentListSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/** Breaks and replaces a lectern until the librarian next to it offers a wanted book. */
public class AutoLibrarian extends Module {
    private enum State { WaitForJob, Open, Read, Break, WaitForJobLoss, Place }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Set<ResourceKey<Enchantment>>> enchantments = sgGeneral.add(new EnchantmentListSetting.Builder()
        .name("enchantments")
        .description("Books to stop at.")
        .build()
    );

    private final Setting<Boolean> maxLevel = sgGeneral.add(new BoolSetting.Builder()
        .name("max-level-only")
        .description("Only accepts the highest level of an enchantment.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> maxPrice = sgGeneral.add(new IntSetting.Builder()
        .name("max-price")
        .description("Most emeralds the book may cost.")
        .defaultValue(64)
        .range(1, 64)
        .sliderRange(1, 64)
        .build()
    );

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Ticks to wait between steps.")
        .defaultValue(4)
        .range(0, 40)
        .sliderRange(0, 20)
        .build()
    );

    private static final int TIMEOUT = 200;

    private BlockPos lectern;
    private Villager villager;
    private State state;
    private int wait;
    private int ticksInState;
    private int attempts;

    public AutoLibrarian() {
        super(ExtraMeteor.CATEGORY, "auto-librarian", "Rerolls a librarian until it sells a book you want. Look at its lectern when enabling.");
    }

    @Override
    public void onActivate() {
        villager = null;
        attempts = 0;

        if (mc.player == null || mc.level == null) {
            toggle();
            return;
        }

        if (enchantments.get().isEmpty()) {
            stop("Choose at least one enchantment first.");
            return;
        }

        if (!(mc.hitResult instanceof BlockHitResult hit) || !mc.level.getBlockState(hit.getBlockPos()).is(Blocks.LECTERN)) {
            stop("Look at the librarian's lectern when enabling.");
            return;
        }
        lectern = hit.getBlockPos().immutable();

        double best = 25;
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof Villager candidate)) continue;
            if (!isLibrarian(candidate) && !isUnemployed(candidate)) continue;

            double distance = candidate.distanceToSqr(Vec3.atCenterOf(lectern));
            if (distance < best) {
                best = distance;
                villager = candidate;
            }
        }

        if (villager == null) {
            stop("No librarian or unemployed villager next to that lectern.");
            return;
        }

        next(isLibrarian(villager) ? State.Open : State.WaitForJob);
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || villager == null) return;

        if (!villager.isAlive() || mc.player.distanceTo(villager) > 6) {
            stop("The villager is gone or out of reach.");
            return;
        }

        if (++ticksInState > TIMEOUT) {
            stop(state == State.WaitForJobLoss
                ? "The villager keeps its job. It was traded with before, so its offers are locked."
                : "Stuck while trying to " + state + ".");
            return;
        }

        if (wait > 0) {
            wait--;
            return;
        }

        switch (state) {
            case WaitForJob -> {
                if (isLibrarian(villager)) next(State.Open);
            }
            case Open -> {
                if (mc.player.containerMenu instanceof MerchantMenu) {
                    next(State.Read);
                } else if (ticksInState % 20 == 1) {
                    Rotations.rotate(Rotations.getYaw(villager), Rotations.getPitch(villager),
                        () -> mc.gameMode.interact(mc.player, villager, new EntityHitResult(villager), InteractionHand.MAIN_HAND));
                }
            }
            case Read -> read();
            case Break -> breakLectern();
            case WaitForJobLoss -> {
                if (isUnemployed(villager)) next(State.Place);
            }
            case Place -> place();
        }
    }

    private void read() {
        if (!(mc.player.containerMenu instanceof MerchantMenu menu)) {
            next(State.Open);
            return;
        }
        if (menu.getOffers().isEmpty()) return;

        attempts++;
        for (MerchantOffer offer : menu.getOffers()) {
            ItemEnchantments book = offer.getResult().get(DataComponents.STORED_ENCHANTMENTS);
            if (book == null || offer.getCostA().getCount() > maxPrice.get()) continue;

            for (Holder<Enchantment> enchantment : book.keySet()) {
                int level = book.getLevel(enchantment);
                boolean wanted = enchantments.get().stream().anyMatch(enchantment::is);
                if (!wanted || (maxLevel.get() && level < enchantment.value().getMaxLevel())) continue;

                info("Found %s for %d emeralds after %d roll(s). Trade once to lock it.",
                    Enchantment.getFullname(enchantment, level).getString(), offer.getCostA().getCount(), attempts);
                toggle();
                return;
            }
        }

        mc.player.closeContainer();
        next(State.Break);
    }

    private void breakLectern() {
        BlockState block = mc.level.getBlockState(lectern);
        if (!block.is(Blocks.LECTERN)) {
            next(State.WaitForJobLoss);
            return;
        }

        FindItemResult tool = InvUtils.findFastestTool(block);
        if (tool.found() && tool.isHotbar()) InvUtils.swap(tool.slot(), false);

        Rotations.rotate(Rotations.getYaw(lectern), Rotations.getPitch(lectern), () -> BlockUtils.breakBlock(lectern, true));
    }

    private void place() {
        if (mc.level.getBlockState(lectern).is(Blocks.LECTERN)) {
            next(State.WaitForJob);
            return;
        }

        FindItemResult item = InvUtils.findInHotbar(Items.LECTERN);
        if (!item.found()) {
            // The broken lectern may have landed in the main inventory.
            FindItemResult stored = InvUtils.find(Items.LECTERN);
            if (stored.found()) {
                InvUtils.move().from(stored.slot()).toHotbar(mc.player.getInventory().getSelectedSlot());
                wait = 2;
            }
            return;
        }

        BlockUtils.place(lectern, item, true, 50);
        wait = 2;
    }

    private void next(State newState) {
        state = newState;
        ticksInState = 0;
        wait = delay.get();
    }

    private void stop(String reason) {
        error("%s", reason);
        toggle();
    }

    private boolean isLibrarian(Villager candidate) {
        return candidate.getVillagerData().profession().is(VillagerProfession.LIBRARIAN);
    }

    private boolean isUnemployed(Villager candidate) {
        return candidate.getVillagerData().profession().is(VillagerProfession.NONE);
    }
}
