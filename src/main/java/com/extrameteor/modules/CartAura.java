package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Predicate;

/**
 * Blows up TNT minecarts at an enemy's feet. A cart only explodes when a burning arrow hits it: a Flame bow shoots
 * one directly, a crossbow arrow catches fire by flying through a fire placed just in front of the cart.
 */
public class CartAura extends Module {
    public enum Mode { Auto, Crossbow, FlameBow }

    private enum Step { Idle, Load, Rail, Cart, Fire, Draw, Shoot }

    private static final double CROSSBOW_SPEED = 3.15;
    private static final double PLACE_RANGE = 4.5;
    private static final double MIN_HEALTH = 10;
    private static final int DRAW_TICKS = 8;
    private static final int COOLDOWN = 5;
    private static final int STEP_TIMEOUT = 60;
    private static final int RETRY_TICKS = 10;
    private static final Color SIDE = new Color(255, 120, 0, 50);
    private static final Color LINE = new Color(255, 120, 0, 255);

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("How the arrow is set on fire. Auto prefers the crossbow.")
        .defaultValue(Mode.Auto)
        .build()
    );

    private final Setting<Boolean> onlyPlayers = sgGeneral.add(new BoolSetting.Builder()
        .name("only-players")
        .description("Ignores mobs.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range")
        .description("How far away something may be targeted.")
        .defaultValue(8.0)
        .range(1.0, 16.0)
        .sliderRange(1.0, 16.0)
        .build()
    );

    private final Setting<Double> minSelfDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-self-distance")
        .description("Carts closer to you than this are never placed or shot.")
        .defaultValue(4.0)
        .range(0.0, 8.0)
        .sliderRange(0.0, 8.0)
        .build()
    );

    private Step step = Step.Idle;
    private LivingEntity target;
    private BlockPos railPos;
    private BlockPos firePos;
    private boolean crossbow;
    private int originSlot = -1;
    private int stepTicks;
    private int wait;
    private boolean holdingUse;
    private boolean releasing;
    // Hotbar slots that held a cart, as bits. They get the next one.
    private int cartSlots;

    public CartAura() {
        super(ExtraMeteor.CATEGORY, "cart-aura", "Blows up TNT minecarts at enemies with a crossbow or a Flame bow.");
    }

    @Override
    public void onActivate() {
        wait = 0;
    }

    @Override
    public void onDeactivate() {
        finish();
        cartSlots = 0;
    }

    @Override
    public String getInfoString() {
        return target != null ? target.getName().getString() : null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        refill();
        if (wait > 0) {
            wait--;
            return;
        }

        if (mc.gui.screen() != null || mc.player.isSpectator() || PlayerUtils.getTotalHealth() < MIN_HEALTH) {
            finish();
            return;
        }

        if (step == Step.Idle) {
            start();
            return;
        }

        if (++stepTicks > STEP_TIMEOUT || !stillValid()) {
            finish();
            return;
        }

        switch (step) {
            case Load -> load();
            case Rail -> placeRail();
            case Cart -> placeCart();
            case Fire -> placeFire();
            case Draw -> draw();
            case Shoot -> shoot();
            default -> {
            }
        }
    }

    // Catches carts you placed by hand during this tick.
    @EventHandler
    private void onTickEnd(TickEvent.Post event) {
        if (mc.player != null) refill();
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (step == Step.Idle || railPos == null) return;
        event.renderer.box(railPos, SIDE, LINE, ShapeMode.Both, 0);
        if (firePos != null) event.renderer.box(firePos, SIDE, LINE, ShapeMode.Lines, 0);
    }

    /** Picks a target, a weapon and a spot. */
    private void start() {
        if (mc.player.isUsingItem()) return;

        target = findTarget();
        if (target == null) return;
        if (!has(stack -> stack.is(Items.TNT_MINECART))) return;

        boolean canCrossbow = mode.get() != Mode.FlameBow
            && has(stack -> stack.is(Items.FLINT_AND_STEEL))
            && has(this::isUsableCrossbow);
        boolean canBow = mode.get() != Mode.Crossbow && has(this::isFlameBow) && hasArrows();

        // Load ahead of time: a moving target would otherwise cancel the reload over and over.
        if (canCrossbow && !has(this::isChargedCrossbow) && hasArrows()) {
            originSlot = mc.player.getInventory().getSelectedSlot();
            next(Step.Load);
            return;
        }

        if (canCrossbow && has(this::isChargedCrossbow) && choosePosition(true)) crossbow = true;
        else if (canBow && choosePosition(false)) crossbow = false;
        else return;

        originSlot = mc.player.getInventory().getSelectedSlot();
        next(Step.Rail);
    }

    private LivingEntity findTarget() {
        if (onlyPlayers.get()) return TargetUtils.getPlayerTarget(targetRange.get(), SortPriority.LowestDistance);
        return (LivingEntity) TargetUtils.get(this::isTarget, SortPriority.LowestDistance);
    }

    private boolean isTarget(Entity entity) {
        if (!(entity instanceof LivingEntity living) || living == mc.player || !living.isAlive()) return false;
        if (living instanceof ArmorStand || (living instanceof TamableAnimal pet && pet.isTame())) return false;
        if (living instanceof Player player && (player.isCreative() || player.isSpectator() || !Friends.get().shouldAttack(player))) return false;

        return PlayerUtils.distanceTo(living) <= targetRange.get();
    }

    /** Moves the next cart into a used up hotbar slot, in the same tick the last one was placed. */
    private void refill() {
        if (mc.gui.screen() != null || mc.player.containerMenu != mc.player.inventoryMenu) return;

        boolean hasCart = false;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = mc.player.getInventory().getItem(slot);
            if (stack.is(Items.TNT_MINECART)) {
                cartSlots |= 1 << slot;
                hasCart = true;
            } else if (!stack.isEmpty()) {
                cartSlots &= ~(1 << slot);
            }
        }

        for (int slot = 0; slot < 9; slot++) {
            if (!mc.player.getInventory().getItem(slot).isEmpty()) continue;
            // With no cart in the hotbar at all, any free slot will do.
            if ((cartSlots & 1 << slot) == 0 && (hasCart || cartSlots != 0)) continue;

            FindItemResult stored = InvUtils.find(stack -> stack.is(Items.TNT_MINECART), 9, 35);
            if (!stored.found()) return;

            mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId, stored.slot(), slot, ContainerInput.SWAP, mc.player);
            cartSlots |= 1 << slot;
            hasCart = true;
        }
    }

    private boolean choosePosition(boolean withFire) {
        BlockPos feet = target.blockPosition();
        BlockPos[] candidates = { feet, feet.north(), feet.south(), feet.east(), feet.west() };

        for (BlockPos pos : candidates) {
            BlockState state = mc.level.getBlockState(pos);
            boolean rail = BaseRailBlock.isRail(state);

            if (!rail && !(state.canBeReplaced() && state.getFluidState().isEmpty())) continue;
            if (!rail && (!has(stack -> stack.is(ItemTags.RAILS)) || !hasSupport(pos))) continue;
            if (!inReach(pos) || tooClose(pos) || !canSee(aimPoint(pos))) continue;

            BlockPos fire = withFire ? findFirePos(pos) : null;
            if (withFire && fire == null) continue;

            railPos = pos.immutable();
            firePos = fire;
            return true;
        }

        return false;
    }

    /** A spot on the arrow's path, as close to the cart as possible. */
    private BlockPos findFirePos(BlockPos cart) {
        Vec3 aim = aimPoint(cart);
        Vec3 back = arrowOrigin().subtract(aim);
        double length = back.length();
        Vec3 direction = back.normalize();

        for (double d = 0.3; d < Math.min(length, 3.0); d += 0.1) {
            BlockPos pos = BlockPos.containing(aim.add(direction.scale(d)));
            if (pos.equals(cart) || !inReach(pos)) continue;

            BlockState state = mc.level.getBlockState(pos);
            if (state.getBlock() instanceof BaseFireBlock) return pos;
            if (state.isAir() && hasSupport(pos) && BaseFireBlock.canBePlacedAt(mc.level, pos, Direction.UP)
                && !mc.player.getBoundingBox().intersects(new AABB(pos))) {
                return pos;
            }
        }

        return null;
    }

    private boolean stillValid() {
        // Once the bow is being released there is nothing left to abort.
        if (releasing) return true;

        if (target == null || !target.isAlive() || target.isRemoved()) return false;
        if (PlayerUtils.distanceTo(target) > targetRange.get()) return false;
        // No spot has been chosen yet while loading.
        if (step == Step.Load) return true;

        return target.position().distanceTo(Vec3.atBottomCenterOf(railPos)) <= 1.8
            && !tooClose(railPos);
    }

    private void load() {
        FindItemResult item = InvUtils.findInHotbar(this::isUsableCrossbow);
        if (!item.found()) {
            finish();
            return;
        }

        if (has(this::isChargedCrossbow)) {
            finish();
            return;
        }

        InteractionHand hand = select(item);
        if (!mc.player.isUsingItem()) {
            if (!hasArrows()) finish();
            else startUsing(hand);
        } else if (mc.player.getTicksUsingItem() > CrossbowItem.getChargeDuration(mc.player.getUseItem(), mc.player)) {
            stopUsing();
        }
    }

    private void placeRail() {
        if (BaseRailBlock.isRail(mc.level.getBlockState(railPos))) {
            next(Step.Cart);
            return;
        }

        if (stepTicks % RETRY_TICKS == 1) {
            useOn(InvUtils.findInHotbar(stack -> stack.is(ItemTags.RAILS)), topOf(railPos.below()));
        }
    }

    private void placeCart() {
        if (cart() != null) {
            next(crossbow ? Step.Fire : Step.Draw);
            return;
        }

        // The cart only appears once the server answers, so do not send a second one right away.
        if (stepTicks % RETRY_TICKS == 1) {
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(railPos), Direction.UP, railPos, false);
            useOn(InvUtils.findInHotbar(Items.TNT_MINECART), hit);
            refill();
        }
    }

    private void placeFire() {
        if (mc.level.getBlockState(firePos).getBlock() instanceof BaseFireBlock) {
            next(Step.Shoot);
            return;
        }

        if (stepTicks % RETRY_TICKS == 1) {
            useOn(InvUtils.findInHotbar(Items.FLINT_AND_STEEL), topOf(firePos.below()));
        }
    }

    private void shoot() {
        // Never loose an unlit arrow; it would only break the cart.
        if (cart() == null || !(mc.level.getBlockState(firePos).getBlock() instanceof BaseFireBlock)) {
            finish();
            return;
        }

        FindItemResult item = InvUtils.findInHotbar(this::isChargedCrossbow);
        if (!item.found()) {
            finish();
            return;
        }

        InteractionHand hand = select(item);
        Vec3 aim = compensate(aimPoint(railPos), CROSSBOW_SPEED);

        // The use packet carries the rotation, so it has to be set on the player itself for this one call.
        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();
        mc.player.setYRot((float) Rotations.getYaw(aim));
        mc.player.setXRot((float) Rotations.getPitch(aim));
        mc.gameMode.useItem(mc.player, hand);
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);

        finish();
        wait = COOLDOWN;
    }

    private void draw() {
        if (releasing) return;

        FindItemResult item = InvUtils.findInHotbar(this::isFlameBow);
        if (!item.found() || cart() == null) {
            finish();
            return;
        }

        InteractionHand hand = select(item);
        float power = BowItem.getPowerForTime(DRAW_TICKS);
        Vec3 aim = compensate(aimPoint(railPos), power * 3);
        double yaw = Rotations.getYaw(aim);
        double pitch = Rotations.getPitch(aim);

        if (!mc.player.isUsingItem()) {
            Rotations.rotate(yaw, pitch);
            startUsing(hand);
        } else if (mc.player.getTicksUsingItem() < DRAW_TICKS) {
            Rotations.rotate(yaw, pitch);
        } else {
            releasing = true;
            // The release packet has no rotation, so let the server see it first.
            Rotations.rotate(yaw, pitch, 50, () -> {
                if (!releasing) return;
                stopUsing();
                finish();
                wait = COOLDOWN;
            });
        }
    }

    private MinecartTNT cart() {
        List<MinecartTNT> carts = mc.level.getEntitiesOfClass(MinecartTNT.class, new AABB(railPos), cart -> !cart.isRemoved());
        return carts.isEmpty() ? null : carts.getFirst();
    }

    private void useOn(FindItemResult item, BlockHitResult hit) {
        if (!item.found()) {
            finish();
            return;
        }

        InteractionHand hand = select(item);
        BlockUtils.interact(hit, hand, true);
    }

    /** Holds the item, keeping the slot selected, and returns the hand it is in. */
    private InteractionHand select(FindItemResult item) {
        if (item.isOffhand()) return InteractionHand.OFF_HAND;
        if (mc.player.getInventory().getSelectedSlot() != item.slot()) InvUtils.swap(item.slot(), false);
        return InteractionHand.MAIN_HAND;
    }

    private void startUsing(InteractionHand hand) {
        // The key has to stay down, or the game releases the item again.
        mc.options.keyUse.setDown(true);
        holdingUse = true;
        mc.gameMode.useItem(mc.player, hand);
    }

    private void stopUsing() {
        if (!holdingUse) return;
        holdingUse = false;
        mc.options.keyUse.setDown(false);
        if (mc.player != null && mc.player.isUsingItem()) mc.gameMode.releaseUsingItem(mc.player);
    }

    private void next(Step newStep) {
        step = newStep;
        stepTicks = 0;
    }

    private void finish() {
        if (mc.player != null && originSlot >= 0) {
            int selected = mc.player.getInventory().getSelectedSlot();
            // Letting go of a half drawn bow would fire it. Changing slots cancels the draw instead.
            if (holdingUse && !releasing && mc.player.getUseItem().is(Items.BOW)) {
                InvUtils.swap((selected + 1) % 9, false);
                InvUtils.swap(selected, false);
            }
            InvUtils.swap(originSlot, false);
        }
        stopUsing();

        originSlot = -1;
        step = Step.Idle;
        target = null;
        railPos = null;
        firePos = null;
        releasing = false;
    }

    private BlockHitResult topOf(BlockPos pos) {
        return new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
    }

    private boolean hasSupport(BlockPos pos) {
        BlockPos below = pos.below();
        // Clicking a chest or the like would open it instead of placing.
        return Block.canSupportRigidBlock(mc.level, below) && !BlockUtils.isClickable(mc.level.getBlockState(below).getBlock());
    }

    private boolean inReach(BlockPos pos) {
        return mc.player.getEyePosition().distanceTo(Vec3.atBottomCenterOf(pos)) <= PLACE_RANGE;
    }

    private boolean tooClose(BlockPos pos) {
        return mc.player.position().distanceTo(Vec3.atBottomCenterOf(pos)) < minSelfDistance.get();
    }

    private boolean canSee(Vec3 point) {
        ClipContext context = new ClipContext(mc.player.getEyePosition(), point, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, mc.player);
        return mc.level.clip(context).getType() == HitResult.Type.MISS;
    }

    private Vec3 aimPoint(BlockPos pos) {
        return new Vec3(pos.getX() + 0.5, pos.getY() + 0.35, pos.getZ() + 0.5);
    }

    private Vec3 arrowOrigin() {
        return mc.player.getEyePosition().subtract(0, 0.1, 0);
    }

    /** Raises the aim point by as much as the arrow drops on the way there. */
    private Vec3 compensate(Vec3 point, double speed) {
        Vec3 origin = arrowOrigin();
        double distance = Math.hypot(point.x - origin.x, point.z - origin.z);
        double height = point.y - origin.y;
        double aimHeight = height;

        for (int i = 0; i < 5; i++) {
            double angle = Math.atan2(aimHeight, distance);
            double vx = Math.cos(angle) * speed;
            double vy = Math.sin(angle) * speed;
            double x = 0;
            double y = 0;

            for (int tick = 0; tick < 100; tick++) {
                if (x + vx >= distance) {
                    y += vy * (distance - x) / vx;
                    break;
                }
                x += vx;
                y += vy;
                vx *= 0.99;
                vy = vy * 0.99 - 0.05;
            }

            aimHeight += height - y;
        }

        return new Vec3(point.x, origin.y + aimHeight, point.z);
    }

    private boolean has(Predicate<ItemStack> wanted) {
        return InvUtils.findInHotbar(wanted).found();
    }

    private boolean hasArrows() {
        return InvUtils.find(stack -> stack.is(ItemTags.ARROWS)).found();
    }

    private boolean isFlameBow(ItemStack stack) {
        return stack.is(Items.BOW) && Utils.hasEnchantment(stack, Enchantments.FLAME);
    }

    private boolean isChargedCrossbow(ItemStack stack) {
        return isUsableCrossbow(stack) && CrossbowItem.isCharged(stack);
    }

    /** A crossbow loaded with a firework would not set off the cart. */
    private boolean isUsableCrossbow(ItemStack stack) {
        if (!stack.is(Items.CROSSBOW)) return false;

        ChargedProjectiles loaded = stack.get(DataComponents.CHARGED_PROJECTILES);
        return loaded == null || !loaded.contains(Items.FIREWORK_ROCKET);
    }
}
