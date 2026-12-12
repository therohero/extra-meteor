package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.friends.Friends;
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
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.inventory.ContainerInput;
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

import java.util.function.Predicate;

/**
 * Blows up TNT minecarts at an enemy's feet. A cart only explodes when a burning arrow hits it: a Flame bow shoots
 * one directly, a crossbow arrow catches fire by flying through a fire placed just in front of the cart.
 *
 * <p>The cart is placed in the same moment as the shot, or the target would shove it out of the way. With the weapon
 * in the offhand its use is held while the main hand places blocks. The server then reloads a crossbow the tick after
 * it fires, because it keeps counting the charge.
 */
public class CartAura extends Module {
    public enum Mode { Auto, Crossbow, FlameBow }

    private enum Step { Idle, Aim, Draw }

    private static final double CROSSBOW_SPEED = 3.15;
    private static final double PLACE_RANGE = 4.5;
    private static final double MIN_HEALTH = 10;
    private static final double HOLD_CHARGE_RANGE = 16;
    private static final int DRAW_TICKS = 8;
    private static final int COOLDOWN = 4;
    // How long the charge stays held after the last enemy left, so the next one does not wait for a reload.
    private static final int HOLD_CHARGE_TICKS = 100;
    // The server aims a crossbow by the head, which follows a rotation one server tick later.
    private static final int AIM_TICKS = 2;
    private static final int STEP_TIMEOUT = 40;
    private static final int RETRY_TICKS = 10;
    private static final int OFFHAND_BUTTON = 40;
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
        .defaultValue(3.0)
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
    private int enemyTicks;
    // Set while this module keeps the use key down.
    private boolean holdingUse;
    private boolean releasing;
    // The hotbar or inventory slot the offhand weapon was taken from.
    private int weaponFrom = -1;
    // Hotbar slots that held a cart, as bits. They get the next one.
    private int cartSlots;

    public CartAura() {
        super(ExtraMeteor.CATEGORY, "cart-aura", "Blows up TNT minecarts at enemies with a crossbow or a Flame bow.");
    }

    @Override
    public void onActivate() {
        wait = 0;
        enemyTicks = 0;
        weaponFrom = -1;
    }

    @Override
    public void onDeactivate() {
        finish();
        cartSlots = 0;

        if (mc.player == null) return;
        letGo();
        // Put the weapon back where it came from, unless things have moved since.
        ItemStack offhand = mc.player.getOffhandItem();
        if (weaponFrom >= 0 && mc.player.containerMenu == mc.player.inventoryMenu && mc.player.getInventory().getItem(weaponFrom).isEmpty()
            && (offhand.is(Items.CROSSBOW) || offhand.is(Items.BOW))) {
            swapWithOffhand(weaponFrom);
        }
        weaponFrom = -1;
    }

    @Override
    public String getInfoString() {
        return target != null ? target.getName().getString() : null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        refill();

        if (mc.player.isSpectator() || PlayerUtils.getTotalHealth() < MIN_HEALTH) {
            finish();
            letGo();
            return;
        }

        // Opening a screen lifts the use key, which would throw away the charge.
        if (holdingUse) {
            if (mc.player.isUsingItem()) mc.options.keyUse.setDown(true);
            else holdingUse = false;
        }
        if (mc.gui.screen() != null) {
            finish();
            return;
        }

        // You cannot attack or eat while an item is in use, so make way.
        if (mc.options.keyAttack.isDown() || mc.player.getMainHandItem().has(DataComponents.CONSUMABLE)) {
            finish();
            letGo();
            return;
        }

        crossbow = useCrossbow();
        if (!crossbow && !useBow()) {
            finish();
            letGo();
            return;
        }

        equipOffhand();
        holdCharge();

        if (wait > 0) {
            wait--;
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

        if (step == Step.Aim) aimAndFire();
        else draw();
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

    private boolean useCrossbow() {
        return mode.get() != Mode.FlameBow && has(stack -> stack.is(Items.FLINT_AND_STEEL)) && has(this::isUsableCrossbow);
    }

    private boolean useBow() {
        return mode.get() != Mode.Crossbow && has(this::isFlameBow) && hasArrows();
    }

    private boolean isWeapon(ItemStack stack) {
        return crossbow ? isUsableCrossbow(stack) : isFlameBow(stack);
    }

    private boolean weaponInOffhand() {
        return isWeapon(mc.player.getOffhandItem());
    }

    /** Moves the weapon to a free offhand, where switching hotbar slots does not interrupt it. */
    private void equipOffhand() {
        if (step != Step.Idle || !mc.player.getOffhandItem().isEmpty()) return;
        if (mc.player.containerMenu != mc.player.inventoryMenu || !has(stack -> stack.is(Items.TNT_MINECART))) return;

        FindItemResult weapon = InvUtils.find(this::isWeapon, 0, 35);
        if (!weapon.found()) return;

        swapWithOffhand(weapon.slot());
        weaponFrom = weapon.slot();
    }

    private void swapWithOffhand(int slot) {
        int menuSlot = slot < 9 ? 36 + slot : slot;
        mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId, menuSlot, OFFHAND_BUTTON, ContainerInput.SWAP, mc.player);
    }

    /** Loads or draws ahead of time, so the shot is ready when a target gets there. */
    private void holdCharge() {
        boolean offhand = weaponInOffhand();
        boolean charged = crossbow && has(this::isChargedCrossbow);
        boolean using = mc.player.isUsingItem();

        if (using && !holdingUse) return;

        if (crossbow) {
            if (offhand) {
                // Kept held near enemies: every later shot then reloads at once.
                if (findTarget(HOLD_CHARGE_RANGE) != null) enemyTicks = HOLD_CHARGE_TICKS;
                else if (enemyTicks > 0) enemyTicks--;

                if (using && charged && enemyTicks == 0) letGo();
                else if (!using && !charged && hasArrows()) startUsing(InteractionHand.OFF_HAND);
            } else if (step == Step.Idle) {
                if (charged) {
                    letGo();
                    finish();
                } else if (!using && hasArrows()) {
                    FindItemResult item = InvUtils.findInHotbar(this::isUsableCrossbow);
                    if (!item.found()) return;
                    originSlot = originSlot < 0 ? mc.player.getInventory().getSelectedSlot() : originSlot;
                    startUsing(select(item));
                }
            }
        } else if (offhand) {
            boolean wanted = has(stack -> stack.is(Items.TNT_MINECART)) && findTarget(targetRange.get()) != null;
            if (!using && wanted) startUsing(InteractionHand.OFF_HAND);
            else if (using && !wanted && !releasing) letGo();
        }
    }

    /** Picks a target and a spot, places rail and fire and starts turning. */
    private void start() {
        if (!has(stack -> stack.is(Items.TNT_MINECART))) return;

        target = findTarget(targetRange.get());
        if (target == null) return;

        if (crossbow) {
            if (!has(this::isChargedCrossbow)) return;
        } else if (weaponInOffhand() && !(mc.player.isUsingItem() && mc.player.getTicksUsingItem() >= DRAW_TICKS)) {
            return;
        }

        if (!choosePosition()) return;

        if (originSlot < 0) originSlot = mc.player.getInventory().getSelectedSlot();
        step = Step.Aim;
        stepTicks = 0;
        look(aim(speed()));
        placeGround();
    }

    private void aimAndFire() {
        Vec3 aim = aim(speed());
        look(aim);
        placeGround();
        if (step != Step.Aim || stepTicks < AIM_TICKS) return;
        if (!BaseRailBlock.isRail(mc.level.getBlockState(railPos)) || crossbow && !hasFire()) return;

        if (crossbow) {
            shootCrossbow(aim);
        } else if (weaponInOffhand()) {
            releaseBow(aim);
        } else {
            placeCart();
            if (step == Step.Aim) step = Step.Draw;
        }
    }

    private void shootCrossbow(Vec3 aim) {
        FindItemResult item = InvUtils.findInHotbar(this::isChargedCrossbow);
        if (!item.found()) {
            finish();
            return;
        }

        placeCart();
        if (step == Step.Idle) return;

        InteractionHand hand = select(item);

        // The use packet carries the rotation, so it has to be set on the player itself for this one call.
        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();
        mc.player.setYRot(yawTo(aim));
        mc.player.setXRot(pitchTo(aim));
        mc.gameMode.useItem(mc.player, hand);
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);

        finish();
        wait = COOLDOWN;
    }

    /** A bow in the main hand can only be drawn once the cart is down, as switching slots would cancel it. */
    private void draw() {
        if (releasing) return;

        FindItemResult item = InvUtils.findInHotbar(this::isFlameBow);
        if (!item.found() || cart() == null && stepTicks > RETRY_TICKS) {
            finish();
            return;
        }
        if (cart() == null) return;

        InteractionHand hand = select(item);
        Vec3 aim = aim(BowItem.getPowerForTime(DRAW_TICKS) * 3);
        look(aim);

        if (!mc.player.isUsingItem()) startUsing(hand);
        else if (mc.player.getTicksUsingItem() >= DRAW_TICKS) releaseBow(aim);
    }

    private void releaseBow(Vec3 aim) {
        if (releasing) return;
        releasing = true;

        // The release packet has no rotation, so it goes out right after one that does.
        Rotations.rotate(yawTo(aim), pitchTo(aim), 100, () -> {
            if (!releasing) return;
            if (weaponInOffhand()) placeCart();
            if (step == Step.Idle) return;

            letGo();
            finish();
            wait = COOLDOWN;
        });
    }

    private LivingEntity findTarget(double range) {
        if (onlyPlayers.get()) return TargetUtils.getPlayerTarget(range, SortPriority.LowestDistance);
        return (LivingEntity) TargetUtils.get(entity -> isTarget(entity, range), SortPriority.LowestDistance);
    }

    private boolean isTarget(Entity entity, double range) {
        if (!(entity instanceof LivingEntity living) || living == mc.player || !living.isAlive()) return false;
        if (living instanceof ArmorStand || (living instanceof TamableAnimal pet && pet.isTame())) return false;
        if (living instanceof Player player && (player.isCreative() || player.isSpectator() || !Friends.get().shouldAttack(player))) return false;

        return PlayerUtils.distanceTo(living) <= range;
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

    private boolean choosePosition() {
        BlockPos feet = target.blockPosition();
        BlockPos[] candidates = { feet, feet.north(), feet.south(), feet.east(), feet.west() };

        for (BlockPos pos : candidates) {
            BlockState state = mc.level.getBlockState(pos);
            boolean rail = BaseRailBlock.isRail(state);

            if (!rail && !(state.canBeReplaced() && state.getFluidState().isEmpty())) continue;
            if (!rail && (!has(stack -> stack.is(ItemTags.RAILS)) || !hasSupport(pos))) continue;
            if (!inReach(pos) || tooClose(pos) || !canSee(aimPoint(pos))) continue;
            if (targetInTheWay(pos)) continue;

            BlockPos fire = crossbow ? findFirePos(pos) : null;
            if (crossbow && fire == null) continue;

            railPos = pos.immutable();
            firePos = fire;
            return true;
        }

        return false;
    }

    /** Whether the arrow would hit the target before reaching the cart. */
    private boolean targetInTheWay(BlockPos pos) {
        Vec3 from = arrowOrigin();
        Vec3 to = aimPoint(pos);
        AABB cart = new AABB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 0.75, pos.getZ() + 1).inflate(0.3);

        Vec3 onTarget = target.getBoundingBox().inflate(0.3).clip(from, to).orElse(null);
        if (onTarget == null) return false;
        Vec3 onCart = cart.clip(from, to).orElse(to);
        // The cart must be clearly in front: the target may nudge it while the arrow is flying.
        return from.distanceTo(onTarget) < from.distanceTo(onCart) + 0.1;
    }

    /** A spot on the arrow's path, as close to the cart as possible. */
    private BlockPos findFirePos(BlockPos cart) {
        Vec3 aim = aimPoint(cart);
        Vec3 back = arrowOrigin().subtract(aim);
        double length = back.length();
        Vec3 direction = back.normalize();

        for (double d = 0.3; d < Math.min(length, 3.0); d += 0.1) {
            Vec3 point = aim.add(direction.scale(d));
            // The arrow has to cross the fire before it touches the cart.
            if (Math.max(Math.abs(point.x - aim.x), Math.abs(point.z - aim.z)) < 0.85) continue;

            BlockPos pos = BlockPos.containing(point);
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

        return target.position().distanceTo(Vec3.atBottomCenterOf(railPos)) <= 1.8 && !tooClose(railPos);
    }

    /** The client predicts blocks, so rail, fire and cart can follow each other without waiting. */
    private void placeGround() {
        if (stepTicks % RETRY_TICKS != 0) return;

        if (!BaseRailBlock.isRail(mc.level.getBlockState(railPos))) {
            useOn(InvUtils.findInHotbar(stack -> stack.is(ItemTags.RAILS)), topOf(railPos.below()));
            if (step == Step.Idle) return;
        }
        if (firePos != null && !hasFire()) {
            useOn(InvUtils.findInHotbar(Items.FLINT_AND_STEEL), topOf(firePos.below()));
        }
    }

    private void placeCart() {
        // One from an earlier try may still be waiting.
        if (cart() != null) return;

        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(railPos), Direction.UP, railPos, false);
        useOn(InvUtils.findInHotbar(Items.TNT_MINECART), hit);
        refill();
    }

    /** The cart for this spot. It may have rolled along the rail a little. */
    private MinecartTNT cart() {
        Vec3 center = Vec3.atBottomCenterOf(railPos);
        MinecartTNT closest = null;

        for (MinecartTNT cart : mc.level.getEntitiesOfClass(MinecartTNT.class, new AABB(railPos).inflate(0.4), cart -> !cart.isRemoved())) {
            if (closest == null || cart.position().distanceToSqr(center) < closest.position().distanceToSqr(center)) closest = cart;
        }
        return closest;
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

    /** Releases what this module is holding. A drawn bow only shoots when we mean it to. */
    private void letGo() {
        if (!holdingUse) return;
        holdingUse = false;
        mc.options.keyUse.setDown(false);
        if (mc.player == null || !mc.player.isUsingItem()) return;

        if (!mc.player.getUseItem().is(Items.BOW) || releasing) {
            mc.gameMode.releaseUsingItem(mc.player);
        } else {
            // Swapping hands twice ends the use on the server without firing.
            swapHands();
            swapHands();
            mc.player.stopUsingItem();
        }
    }

    private void swapHands() {
        mc.getConnection().send(new ServerboundPlayerActionPacket(
            ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
    }

    /** Ends the current attempt. A charge held in the offhand stays. */
    private void finish() {
        if (mc.player != null) {
            boolean mainHandUse = holdingUse && mc.player.isUsingItem() && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND;
            if (mainHandUse && step != Step.Idle) letGo();

            if (originSlot >= 0 && !(holdingUse && mainHandUse)) {
                InvUtils.swap(originSlot, false);
                originSlot = -1;
            }
        }

        step = Step.Idle;
        target = null;
        railPos = null;
        firePos = null;
        releasing = false;
    }

    private boolean hasFire() {
        return firePos != null && mc.level.getBlockState(firePos).getBlock() instanceof BaseFireBlock;
    }

    private double speed() {
        if (crossbow) return CROSSBOW_SPEED;

        int drawn = weaponInOffhand() ? Math.max(mc.player.getTicksUsingItem(), DRAW_TICKS) : DRAW_TICKS;
        return BowItem.getPowerForTime(drawn) * 3;
    }

    /** Where to point for an arrow of this speed to hit the cart. */
    private Vec3 aim(double speed) {
        MinecartTNT cart = cart();
        return compensate(cart != null ? cart.position().add(0, 0.35, 0) : aimPoint(railPos), speed);
    }

    private float yawTo(Vec3 point) {
        Vec3 way = point.subtract(arrowOrigin());
        return (float) Math.toDegrees(Math.atan2(way.z, way.x)) - 90;
    }

    private float pitchTo(Vec3 point) {
        Vec3 way = point.subtract(arrowOrigin());
        return (float) -Math.toDegrees(Math.atan2(way.y, Math.hypot(way.x, way.z)));
    }

    /** Turns on the server only. */
    private void look(Vec3 point) {
        Rotations.rotate(yawTo(point), pitchTo(point), 50);
    }

    private BlockHitResult topOf(BlockPos pos) {
        return new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
    }

    private boolean hasSupport(BlockPos pos) {
        BlockPos below = pos.below();
        // Clicking a chest or the like would open it instead of placing.
        return Block.canSupportRigidBlock(mc.level, below) && !BlockUtils.isClickable(mc.level.getBlockState(below).getBlock());
    }

    /** Measured to the nearest point of the block, like the server does. */
    private boolean inReach(BlockPos pos) {
        return new AABB(pos).distanceToSqr(mc.player.getEyePosition()) <= PLACE_RANGE * PLACE_RANGE;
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
