package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.ItemListSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Harvests ripe crops around you and plants them again. */
public class AutoFarm extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("How far to reach.")
        .defaultValue(4.0)
        .range(1.0, 6.0)
        .sliderRange(1.0, 6.0)
        .build()
    );

    private final Setting<Integer> perTick = sgGeneral.add(new IntSetting.Builder()
        .name("blocks-per-tick")
        .description("Most crops handled in one tick.")
        .defaultValue(1)
        .range(1, 10)
        .sliderRange(1, 10)
        .build()
    );

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Ticks between actions.")
        .defaultValue(1)
        .range(0, 20)
        .sliderRange(0, 20)
        .build()
    );

    private final Setting<Boolean> replant = sgGeneral.add(new BoolSetting.Builder()
        .name("replant")
        .description("Plants empty farmland and soul sand from your hotbar.")
        .defaultValue(true)
        .build()
    );

    private final Setting<List<Item>> seeds = sgGeneral.add(new ItemListSetting.Builder()
        .name("seeds")
        .description("What may be planted.")
        .defaultValue(Items.WHEAT_SEEDS, Items.CARROT, Items.POTATO, Items.BEETROOT_SEEDS, Items.NETHER_WART)
        .filter(item -> seedBlock(item) != null)
        .visible(replant::get)
        .build()
    );

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate")
        .description("Looks at each crop.")
        .defaultValue(true)
        .build()
    );

    // What grew where, so the same crop goes back.
    private final Map<BlockPos, Block> harvested = new HashMap<>();
    private int wait;

    public AutoFarm() {
        super(ExtraMeteor.CATEGORY, "auto-farm", "Harvests ripe crops and replants them.");
    }

    @Override
    public void onDeactivate() {
        harvested.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gui.screen() != null) return;
        if (wait > 0) {
            wait--;
            return;
        }

        int done = 0;
        BlockPos center = mc.player.blockPosition();
        int reach = (int) Math.ceil(range.get());

        for (BlockPos mutable : BlockPos.betweenClosed(center.offset(-reach, -2, -reach), center.offset(reach, 2, reach))) {
            if (done >= perTick.get()) break;
            if (!PlayerUtils.isWithin(Vec3.atCenterOf(mutable), range.get())) continue;

            BlockPos pos = mutable.immutable();
            BlockState state = mc.level.getBlockState(pos);
            if (isRipe(state)) {
                harvest(pos, state);
                done++;
            } else if (replant.get() && state.isAir() && plant(pos)) {
                done++;
            }
        }

        if (done > 0) wait = delay.get();
    }

    private boolean isRipe(BlockState state) {
        if (state.getBlock() instanceof CropBlock crop) return crop.isMaxAge(state);
        return state.is(Blocks.NETHER_WART) && state.getValue(NetherWartBlock.AGE) >= NetherWartBlock.MAX_AGE;
    }

    private void harvest(BlockPos pos, BlockState state) {
        harvested.put(pos, state.getBlock());
        act(pos, () -> BlockUtils.breakBlock(pos, true));
    }

    private boolean plant(BlockPos pos) {
        BlockState soil = mc.level.getBlockState(pos.below());
        boolean soulSand = soil.is(Blocks.SOUL_SAND);
        if (!soulSand && !soil.is(Blocks.FARMLAND)) return false;

        Block previous = harvested.get(pos);
        FindItemResult seed = InvUtils.findInHotbar(stack -> {
            Item item = stack.getItem();
            Block block = seedBlock(item);
            if (block == null || !seeds.get().contains(item)) return false;
            if ((block == Blocks.NETHER_WART) != soulSand) return false;
            return previous == null || block == previous;
        });
        if (!seed.found()) return false;

        BlockHitResult hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        act(pos, () -> {
            InteractionHand hand = seed.getHand();
            if (hand == null) {
                InvUtils.swap(seed.slot(), true);
                BlockUtils.interact(hit, InteractionHand.MAIN_HAND, true);
                InvUtils.swapBack();
            } else {
                BlockUtils.interact(hit, hand, true);
            }
        });
        return true;
    }

    private void act(BlockPos pos, Runnable action) {
        if (rotate.get()) Rotations.rotate(Rotations.getYaw(pos), Rotations.getPitch(pos), action);
        else action.run();
    }

    private static Block seedBlock(Item item) {
        if (item == Items.WHEAT_SEEDS) return Blocks.WHEAT;
        if (item == Items.CARROT) return Blocks.CARROTS;
        if (item == Items.POTATO) return Blocks.POTATOES;
        if (item == Items.BEETROOT_SEEDS) return Blocks.BEETROOTS;
        if (item == Items.NETHER_WART) return Blocks.NETHER_WART;
        return null;
    }
}
