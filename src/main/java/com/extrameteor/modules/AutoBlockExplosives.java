package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.entity.EntityAddedEvent;
import meteordevelopment.meteorclient.events.world.BlockUpdateEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.meteorclient.utils.world.Dimension;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Walls you off from anything about to explode. An explosion only hurts as much of you as it can see, so blocks are put
 * on the lines between it and your body, all in the same tick.
 */
public class AutoBlockExplosives extends Module {
    // Raw damage, before armor, that is not worth a block.
    private static final double HARMLESS = 4;
    private static final int MAX_BLOCKS = 6;
    private static final int SCAN = 6;
    private static final int OFFHAND_SLOT = 40;
    private static final float CART_POWER = 6;

    private record Explosive(Vec3 center, float power) {}

    // Placing a block changes blocks, which reports back here.
    private boolean busy;

    public AutoBlockExplosives() {
        super(ExtraMeteor.CATEGORY, "auto-block-explosives", "Instantly places blocks between you and TNT carts, crystals, anchors, beds, TNT and creepers.");
    }

    @Override
    public void onActivate() {
        busy = false;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        List<Explosive> explosives = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            Explosive explosive = of(entity);
            if (explosive != null) explosives.add(explosive);
        }

        BlockPos feet = mc.player.blockPosition();
        for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-SCAN, -SCAN, -SCAN), feet.offset(SCAN, SCAN, SCAN))) {
            Explosive explosive = of(pos, mc.level.getBlockState(pos));
            if (explosive != null) explosives.add(explosive);
        }

        for (Explosive explosive : explosives) block(explosive);
    }

    // These two react the moment something appears, without waiting for the next tick.

    @EventHandler
    private void onEntityAdded(EntityAddedEvent event) {
        if (mc.player == null) return;
        Explosive explosive = of(event.entity);
        if (explosive != null) block(explosive);
    }

    @EventHandler
    private void onBlockUpdate(BlockUpdateEvent event) {
        if (mc.player == null || busy) return;
        Explosive explosive = of(event.pos, event.newState);
        if (explosive != null) block(explosive);
    }

    private Explosive of(Entity entity) {
        if (entity.isRemoved()) return null;

        if (entity instanceof EndCrystal) return new Explosive(entity.position(), 6);
        if (entity instanceof PrimedTnt) return new Explosive(entity.position().add(0, 0.06, 0), 4);
        if (entity instanceof Creeper creeper && (creeper.getSwellDir() > 0 || creeper.isIgnited())) {
            return new Explosive(entity.position(), creeper.isPowered() ? 6 : 3);
        }
        if (entity instanceof MinecartTNT) return new Explosive(entity.position(), CART_POWER);

        return null;
    }

    private Explosive of(BlockPos pos, BlockState state) {
        boolean anchor = state.is(Blocks.RESPAWN_ANCHOR) && PlayerUtils.getDimension() != Dimension.Nether;
        boolean bed = state.getBlock() instanceof BedBlock && PlayerUtils.getDimension() != Dimension.Overworld;

        return anchor || bed ? new Explosive(Vec3.atCenterOf(pos), 5) : null;
    }

    /** For a cart that is about to be there. */
    void shield(Vec3 center) {
        block(new Explosive(center, CART_POWER));
    }

    private void block(Explosive explosive) {
        if (busy || mc.player.isCreative() || mc.player.isSpectator()) return;
        if (mc.player.position().distanceTo(explosive.center) > explosive.power * 2) return;

        busy = true;
        try {
            // An anchor or bed is removed just before it explodes, so it must not count as cover for itself.
            BlockPos source = BlockPos.containing(explosive.center);

            for (int placed = 0; placed < MAX_BLOCKS; placed++) {
                List<Vec3> exposed = new ArrayList<>();
                int rays = exposedPoints(explosive.center, source, exposed);
                if (damage(explosive, (double) exposed.size() / rays) < HARMLESS) return;

                BlockItem item = bestBlock();
                if (item == null) return;

                BlockPos pos = bestPosition(explosive.center, source, exposed, item.getBlock());
                if (pos == null || !place(item, pos)) return;
            }
        } finally {
            busy = false;
        }
    }

    /** The same sample points the game uses. Fills in those the explosion can see and returns how many there are. */
    private int exposedPoints(Vec3 center, BlockPos source, List<Vec3> exposed) {
        AABB box = mc.player.getBoundingBox();
        double stepX = 1 / (box.getXsize() * 2 + 1);
        double stepY = 1 / (box.getYsize() * 2 + 1);
        double stepZ = 1 / (box.getZsize() * 2 + 1);
        double offsetX = (1 - Math.floor(1 / stepX) * stepX) / 2;
        double offsetZ = (1 - Math.floor(1 / stepZ) * stepZ) / 2;
        boolean insideBlock = isSourceBlock(source);
        int count = 0;

        for (double x = 0; x <= 1; x += stepX) {
            for (double y = 0; y <= 1; y += stepY) {
                for (double z = 0; z <= 1; z += stepZ) {
                    Vec3 point = new Vec3(box.minX + x * box.getXsize() + offsetX, box.minY + y * box.getYsize(), box.minZ + z * box.getZsize() + offsetZ);
                    count++;

                    ClipContext context = new ClipContext(point, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player);
                    BlockHitResult hit = mc.level.clip(context);
                    if (hit.getType() == HitResult.Type.MISS || insideBlock && hit.getBlockPos().equals(source)) exposed.add(point);
                }
            }
        }

        return count;
    }

    private boolean isSourceBlock(BlockPos pos) {
        return of(pos, mc.level.getBlockState(pos)) != null;
    }

    private double damage(Explosive explosive, double exposure) {
        double impact = (1 - mc.player.position().distanceTo(explosive.center) / (explosive.power * 2)) * exposure;
        if (impact <= 0) return 0;

        return (impact * impact + impact) / 2 * 7 * explosive.power * 2 + 1;
    }

    /** The free spot in reach that hides the most of you. */
    private BlockPos bestPosition(Vec3 center, BlockPos source, List<Vec3> exposed, Block block) {
        Set<BlockPos> candidates = new LinkedHashSet<>();
        add(candidates, mc.player.blockPosition(), 2);
        add(candidates, source, 1);

        double reach = mc.player.blockInteractionRange();
        CartAura aura = Modules.get().get(CartAura.class);
        BlockPos best = null;
        int bestCount = 0;
        double bestDistance = 0;

        for (BlockPos pos : candidates) {
            AABB box = new AABB(pos);
            double distance = box.distanceToSqr(mc.player.getEyePosition());
            if (distance > reach * reach) continue;
            if (pos.equals(source) && isSourceBlock(source)) continue;
            if (!BlockUtils.canPlaceBlock(pos, true, block)) continue;
            // Never in the way of your own shot.
            if (aura != null && aura.needsClear(pos)) continue;

            int count = 0;
            for (Vec3 point : exposed) {
                if (box.clip(point, center).isPresent()) count++;
            }

            if (count > bestCount || count == bestCount && count > 0 && distance < bestDistance) {
                best = pos;
                bestCount = count;
                bestDistance = distance;
            }
        }

        return best;
    }

    private void add(Set<BlockPos> positions, BlockPos middle, int radius) {
        for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-radius, -radius, -radius), middle.offset(radius, radius, radius))) {
            positions.add(pos.immutable());
        }
    }

    /** The full block with the highest blast resistance, from anywhere in the inventory. */
    private BlockItem bestBlock() {
        ItemStack best = bestStack(mc.player.containerMenu == mc.player.inventoryMenu ? 36 : 9);
        return best == null ? null : (BlockItem) best.getItem();
    }

    private ItemStack bestStack(int slots) {
        ItemStack best = null;
        float resistance = -1;

        for (int slot = 0; slot <= slots; slot++) {
            ItemStack stack = slot == slots ? mc.player.getOffhandItem() : mc.player.getInventory().getItem(slot);
            if (!(stack.getItem() instanceof BlockItem item) || !isCover(item.getBlock())) continue;

            if (item.getBlock().getExplosionResistance() > resistance) {
                resistance = item.getBlock().getExplosionResistance();
                best = stack;
            }
        }

        return best;
    }

    private boolean isCover(Block block) {
        if (block == Blocks.TNT || block == Blocks.RESPAWN_ANCHOR || block instanceof FallingBlock || block instanceof EntityBlock) return false;

        return Block.isShapeFullBlock(block.defaultBlockState().getCollisionShape(mc.level, BlockPos.ZERO));
    }

    private boolean place(BlockItem item, BlockPos pos) {
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);

        if (mc.player.getOffhandItem().is(item)) {
            BlockUtils.interact(hit, InteractionHand.OFF_HAND, true);
        } else if (mc.player.containerMenu == mc.player.inventoryMenu) {
            // Borrowed into the offhand for one click, so a drawn bow or your selected slot stay as they are.
            FindItemResult found = InvUtils.find(stack -> stack.is(item), 0, 35);
            if (!found.found()) return false;

            swapWithOffhand(found.slot());
            BlockUtils.interact(hit, InteractionHand.OFF_HAND, true);
            swapWithOffhand(found.slot());
        } else {
            FindItemResult found = InvUtils.findInHotbar(stack -> stack.is(item));
            if (!found.found()) return false;

            InvUtils.swap(found.slot(), true);
            BlockUtils.interact(hit, InteractionHand.MAIN_HAND, true);
            InvUtils.swapBack();
        }

        return !mc.level.getBlockState(pos).canBeReplaced();
    }

    private void swapWithOffhand(int slot) {
        int menuSlot = slot < 9 ? 36 + slot : slot;
        mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId, menuSlot, OFFHAND_SLOT, ContainerInput.SWAP, mc.player);
    }
}
