package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Keeps a spear charged and makes the server see a 9 block lunge at the target at the end of every tick, so each
 * contact is lethal. A spear touches the same target once every 10 ticks, exactly as long as damage immunity lasts. A
 * contact without speed uses up those 10 ticks as well, so the lunge may never pause.
 * <p>
 * The lunge needs free space behind it and at least 2 blocks to the target. Where you stand lacks either, or a shield
 * faces you, the server sees you at a better spot close by instead.
 */
public class SpearAura extends Module {
    private static final double RANGE = 10;
    // The server rejects moves of more than 10 blocks from where the tick began.
    private static final double MAX_MOVE = 9.5;
    private static final int MAX_LUNGE = 9;
    // Less than this does not kill through full armor.
    private static final int MIN_LUNGE = 6;
    // Ending each lunge slightly downwards keeps the server from counting it as floating.
    private static final double DIP = 0.04;

    // A spear cannot hit anything closer than 2 blocks.
    private static final double MIN_DISTANCE = 2.5;
    private static final double STAND_OFF = 3;
    private static final int STAND_ANGLES = 16;
    private static final double MAX_CLIMB = 2;
    // Over a step, out of a hole or over a two block wall.
    private static final double[] RISES = { 0, 1.1, 2.1 };
    // Falling further than 3 blocks would hurt.
    private static final double MAX_DROP = 2.9;

    private static final int HIT_INTERVAL = 10;
    // Besides ping: positions arrive every other tick, and the server applies our yaw one tick late.
    private static final int AIM_DELAY = 3;

    /** Where the lunge starts and ends, and the rotation that hits the target from its end. */
    private record Lunge(Vec3 start, Vec3 end, float yaw, float pitch) {}

    private Player target;
    private boolean raised;
    private boolean sending;
    // Where the server has us.
    private Vec3 serverPosition;

    public SpearAura() {
        super(ExtraMeteor.CATEGORY, "spear-aura", "Hold a spear: kills or pops the closest player every time they can take damage.");
    }

    @Override
    public void onActivate() {
        target = null;
        raised = false;
        serverPosition = null;
    }

    @Override
    public void onDeactivate() {
        stop();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) {
            target = null;
            raised = false;
            return;
        }

        InteractionHand hand = spearHand();
        boolean busy = mc.player.isUsingItem() && !mc.player.getUseItem().has(DataComponents.KINETIC_WEAPON);
        Player closest = hand == null || busy || !mc.player.isAlive() || mc.player.isSpectator() || mc.player.isPassenger()
            ? null : TargetUtils.getPlayerTarget(RANGE, SortPriority.LowestDistance);
        if (closest == null) {
            stop();
            return;
        }

        target = closest;
        if (mc.player.isUsingItem() && shouldRaiseAgain()) mc.gameMode.releaseUsingItem(mc.player);
        if (!mc.player.isUsingItem()) mc.gameMode.useItem(mc.player, hand);
        // The game lowers the spear when the key is up.
        mc.options.keyUse.setDown(true);
        raised = true;
    }

    private void stop() {
        if (mc.player != null && mc.getConnection() != null) {
            if (raised) {
                mc.options.keyUse.setDown(false);
                if (mc.player.isUsingItem() && mc.player.getUseItem().has(DataComponents.KINETIC_WEAPON)) {
                    mc.gameMode.releaseUsingItem(mc.player);
                }
            }
            if (target != null) {
                syncServerPosition();
                goHome(mc.player.getYRot(), mc.player.getXRot());
            }
        }
        target = null;
        raised = false;
    }

    private InteractionHand spearHand() {
        for (InteractionHand hand : InteractionHand.values()) {
            if (mc.player.getItemInHand(hand).has(DataComponents.KINETIC_WEAPON)) return hand;
        }
        return null;
    }

    /** A charge stops dealing damage after a while. Raising the spear anew costs least right after a hit. */
    private boolean shouldRaiseAgain() {
        KineticWeapon weapon = mc.player.getUseItem().get(DataComponents.KINETIC_WEAPON);
        int left = weapon.computeDamageUseDuration() - mc.player.getTicksUsingItem();
        if (left <= 0) return true;
        if (left > HIT_INTERVAL + 1 || target.hurtTime == 0) return false;

        int sinceHit = target.hurtDuration - target.hurtTime;
        return (sinceHit + pingTicks()) % HIT_INTERVAL == 1;
    }

    private int pingTicks() {
        return Math.round(PlayerUtils.getPing() / 50f);
    }

    // Movement in between would replace the lunge's speed and rotation, so all of it goes out at the end of the tick.
    @EventHandler
    private void onSend(PacketEvent.Send event) {
        if (sending) return;

        if (event.packet instanceof ServerboundAcceptTeleportationPacket packet) {
            serverPosition = new Vec3(packet.x(), packet.y(), packet.z());
        } else if (event.packet instanceof ServerboundMovePlayerPacket packet) {
            if (target != null) event.cancel();
            else if (packet.hasPosition()) serverPosition = new Vec3(packet.getX(0), packet.getY(0), packet.getZ(0));
        } else if (event.packet instanceof ServerboundClientTickEndPacket && target != null && mc.player != null) {
            syncServerPosition();
            attack();
        }
    }

    private void syncServerPosition() {
        // After a respawn or dimension change the old one means nothing.
        Vec3 home = mc.player.position();
        if (serverPosition == null || serverPosition.distanceTo(home) > 2 * MAX_MOVE) serverPosition = home;
    }

    private void attack() {
        Vec3 position = predictTarget();
        Lunge lunge = findLunge(position, isShielding());
        // Nothing but their shield side: lunges that strong break the shield.
        if (lunge == null && isShielding()) lunge = findLunge(position, false);

        if (lunge == null) {
            goHome(mc.player.getYRot(), mc.player.getXRot());
            return;
        }

        List<Vec3> way = route(serverPosition, lunge.start);
        if (way == null) {
            // The start is out of reach from here: get to the end first and lunge from the next tick on.
            way = route(serverPosition, lunge.end);
        } else {
            way.add(lunge.end);
        }
        move(way, lunge.yaw, lunge.pitch);
    }

    private void goHome(float yaw, float pitch) {
        Vec3 home = mc.player.position();
        List<Vec3> way = route(serverPosition, home);
        move(way == null ? List.of(home) : way, yaw, pitch);
    }

    /** DoublePositionFix puts a tick end between the positions. */
    private void move(List<Vec3> way, float yaw, float pitch) {
        sending = true;
        for (Vec3 position : way) {
            mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(position, yaw, pitch, mc.player.onGround(), false));
            serverPosition = position;
        }
        sending = false;
    }

    /** Where the target will be on the server when our packets arrive. */
    private Vec3 predictTarget() {
        Vec3 position = target.getInterpolation().hasActiveInterpolation()
            ? target.getInterpolation().target().position() : target.position();
        Vec3 ahead = new Vec3(target.getX() - target.xo, 0, target.getZ() - target.zo).scale(AIM_DELAY + pingTicks());
        return position.add(ahead.length() > STAND_OFF ? ahead.normalize().scale(STAND_OFF) : ahead);
    }

    private boolean isShielding() {
        return target.isUsingItem() && target.getUseItem().has(DataComponents.BLOCKS_ATTACKS);
    }

    private Lunge findLunge(Vec3 at, boolean fromBehind) {
        Vec3 home = mc.player.position();
        // Staying put is best, then staying where the server already has us.
        Lunge lunge = lungeFrom(home, at, fromBehind);
        if (lunge == null) lunge = lungeFrom(serverPosition, at, fromBehind);
        if (lunge != null) return lunge;

        List<Vec3> spots = new ArrayList<>();
        for (int i = 0; i < STAND_ANGLES; i++) {
            Vec3 side = Vec3.directionFromRotation(0, i * 360f / STAND_ANGLES).scale(STAND_OFF);
            spots.add(new Vec3(at.x + side.x, home.y, at.z + side.z));
            if (Math.abs(at.y - home.y) > 0.1) spots.add(at.add(side));
        }
        spots.sort(Comparator.comparingDouble(serverPosition::distanceToSqr));

        for (Vec3 spot : spots) {
            lunge = lungeFrom(spot, at, fromBehind);
            if (lunge != null) return lunge;
        }
        return null;
    }

    /** The longest lunge that ends at a spot and hits the target from there, or null. */
    private Lunge lungeFrom(Vec3 end, Vec3 at, boolean fromBehind) {
        Vec3 home = mc.player.position();
        if (Math.abs(end.y - home.y) > MAX_CLIMB) return null;

        Vec3 eye = end.add(0, mc.player.getEyeHeight(), 0);
        // As level as possible, since only speed along the line of sight counts.
        double height = Mth.clamp(eye.y, at.y + 0.3, at.y + Math.max(0.3, target.getBbHeight() - 0.3));
        Vec3 look = new Vec3(at.x, height, at.z).subtract(eye);
        double distance = look.horizontalDistance();
        if (distance < MIN_DISTANCE || distance > RANGE + 1) return null;

        Vec3 forward = new Vec3(look.x / distance, 0, look.z / distance);
        if (fromBehind && forward.dot(Vec3.directionFromRotation(0, target.getYHeadRot())) < 0.2) return null;

        // Must be able to get there and back home.
        if (end != serverPosition && route(serverPosition, end) == null) return null;
        if (end != home && route(end, home) == null) return null;

        ClipContext sight = new ClipContext(eye, eye.add(look), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player);
        if (mc.level.clip(sight).getType() != HitResult.Type.MISS) return null;

        double level = distance / look.length();
        for (int length = MAX_LUNGE; length * level >= MIN_LUNGE; length--) {
            Vec3 start = end.add(forward.scale(-length)).add(0, DIP, 0);
            if (!isFree(end, start) || !isFree(start, end)) continue;

            float yaw = (float) Math.toDegrees(Math.atan2(look.z, look.x)) - 90;
            float pitch = (float) -Math.toDegrees(Math.atan2(look.y, distance));
            return new Lunge(start, end, yaw, pitch);
        }
        return null;
    }

    /** The positions to send to get somewhere within one tick: directly, or up, across and down. Null if neither works. */
    private List<Vec3> route(Vec3 from, Vec3 to) {
        if (from.distanceTo(to) > MAX_MOVE) return null;
        if (isFree(from, to)) return new ArrayList<>(List.of(to));

        for (double rise : RISES) {
            Vec3 above = new Vec3(to.x, Math.max(from.y, to.y) + rise, to.z);
            if (above.y - to.y > MAX_DROP || from.distanceTo(above) > MAX_MOVE) return null;
            if (isFree(from, above) && isFree(above, to)) return new ArrayList<>(List.of(above, to));
        }
        return null;
    }

    /** Whether the server lets a player move there in one go. It moves them along one axis at a time, as this does. */
    private boolean isFree(Vec3 from, Vec3 to) {
        Vec3 movement = to.subtract(from);
        AABB box = mc.player.getBoundingBox().move(from.subtract(mc.player.position()));
        Vec3 moved = Entity.collideBoundingBox(mc.player, movement, box, mc.level, List.of());
        return moved.distanceToSqr(movement) < 1.0E-4;
    }
}
