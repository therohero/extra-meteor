package com.extrameteor.test;

import com.extrameteor.modules.FlyFollow;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.entity.fakeplayer.FakePlayerEntity;
import meteordevelopment.meteorclient.utils.entity.fakeplayer.FakePlayerManager;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.waypoints.TrackedWaypoint;
import net.minecraft.world.waypoints.Waypoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Follows a stand-in player that is moved around, in survival. */
public class FlyFollowTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("cart-test");

    private ClientGameTestContext context;
    private TestServerContext server;
    private final List<String> failures = new ArrayList<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;

        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            server = world.getServer();
            context.waitTicks(100);
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamemode creative @p");

            open();
            appear(new Vec3(0.5, 100, 0.5), new Vec3(3.5, 100, 0.5));
            follow("away and up", new Vec3(25.5, 120, 10.5), 80);
            follow("far down again", new Vec3(-20.5, 100, -15.5), 120);

            server.runCommand("fill -10 100 -30 -10 106 0 minecraft:stone");
            follow("over a wall", new Vec3(5.5, 100, -15.5), 100);
            // Long enough to be kicked for floating, were it a server without flight.
            follow("hovering high", new Vec3(0.5, 125, 0.5), 300);

            maze();
            retrace();
            locator();
            portal();
        }

        if (!failures.isEmpty()) throw new AssertionError(String.join("; ", failures));
        LOG.info("All fly-follow cases passed");
    }

    private void open() {
        server.runCommand("fill -40 99 -40 40 99 40 minecraft:bedrock");
        for (int y = 100; y < 130; y += 3) server.runCommand("fill -40 " + y + " -40 40 " + (y + 2) + " 40 minecraft:air");
    }

    /** Puts the player and a new stand-in in place and turns the module on afresh. */
    private void appear(Vec3 me, Vec3 them) {
        context.runOnClient(mc -> {
            if (Modules.get().get(FlyFollow.class).isActive()) Modules.get().get(FlyFollow.class).toggle();
            FakePlayerManager.clear();
        });
        server.runCommand("tp @p " + them.x + " " + them.y + " " + them.z);
        server.runCommand("gamemode creative @p");
        context.waitTicks(10);
        context.runOnClient(mc -> FakePlayerManager.add("target", 20, false));
        server.runCommand("tp @p " + me.x + " " + me.y + " " + me.z);
        server.runCommand("gamemode survival @p");
        server.runCommand("effect give @p minecraft:instant_health 1 10 true");
        context.waitTicks(10);
        context.runOnClient(mc -> Modules.get().get(FlyFollow.class).toggle());
    }

    private void move(Vec3 to) {
        context.runOnClient(mc -> {
            FakePlayerEntity target = FakePlayerManager.get("target");
            target.setPos(to.x, to.y, to.z);
        });
    }

    private void follow(String name, Vec3 to, int ticks) {
        move(to);
        context.waitTicks(ticks);
        arrived(name, to, 2, 3.6);
    }

    private void arrived(String name, Vec3 to, double min, double max) {
        double apart = context.computeOnClient(mc -> mc.player.position().distanceTo(to));
        float health = context.computeOnClient(mc -> mc.player.getHealth());
        Vec3 client = context.computeOnClient(mc -> mc.player.position());
        Vec3 onServer = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).position());
        boolean ok = apart < max && apart >= min && health == 20 && client.distanceTo(onServer) < 1;
        report(name, ok, String.format("%.2f blocks apart, health %.0f, server off by %.2f, at %s", apart, health, client.distanceTo(onServer), client));
    }

    /** Waits until within reach of a spot and returns how long it took. */
    private int ticksUntil(Vec3 to, double range, int limit) {
        int ticks = 0;
        double flown = 0;
        Vec3 last = context.computeOnClient(mc -> mc.player.position());
        List<String> way = new ArrayList<>();
        while (ticks < limit && context.computeOnClient(mc -> mc.player.position().distanceTo(to)) > range) {
            context.waitTick();
            ticks++;
            Vec3 now = context.computeOnClient(mc -> mc.player.position());
            flown += now.distanceTo(last);
            last = now;
            if (ticks % 8 == 0) way.add(String.format("%.0f,%.0f,%.0f", now.x, now.y, now.z));
        }
        LOG.info("flew {} blocks: {}", Math.round(flown), way);
        return ticks;
    }

    /** Corridors with a lid, so the only way is through. */
    private void maze() {
        open();
        server.runCommand("fill 0 100 0 24 102 24 minecraft:stone");
        server.runCommand("fill 0 103 0 24 103 24 minecraft:stone");
        // Four corridors joined at alternating ends.
        for (int x : new int[] { 1, 7, 13, 19 }) server.runCommand("fill " + x + " 100 1 " + (x + 3) + " 102 23 minecraft:air");
        server.runCommand("fill 5 100 21 6 101 22 minecraft:air");
        server.runCommand("fill 11 100 2 12 101 3 minecraft:air");
        server.runCommand("fill 17 100 21 18 101 22 minecraft:air");
        // A dead end pointing at the goal, and a one block wide stretch.
        server.runCommand("fill 5 100 10 5 101 10 minecraft:air");
        server.runCommand("fill 7 100 12 9 102 12 minecraft:stone");
        context.waitTicks(10);

        Vec3 goal = new Vec3(20.5, 100, 2.5);
        appear(new Vec3(2.5, 100, 2.5), goal);
        int ticks = ticksUntil(goal, 3.6, 600);
        report("maze", ticks < 600, ticks + " ticks");
        context.waitTicks(20);
        arrived("maze end", goal, 2, 3.6);

        // And back again.
        Vec3 back = new Vec3(2.5, 100, 20.5);
        move(back);
        ticks = ticksUntil(back, 3.6, 600);
        report("maze back", ticks < 600, ticks + " ticks");
    }

    /** Once out of sight and without a locator bar, their way is all there is. */
    private void retrace() {
        open();
        appear(new Vec3(0.5, 100, 0.5), new Vec3(3.5, 100, 0.5));
        context.waitTicks(10);
        // A walk around a corner, faster than the follower keeps up with.
        for (int i = 3; i <= 25; i += 2) {
            move(new Vec3(i + 0.5, 100, 0.5));
            context.waitTick();
        }
        for (int i = 1; i <= 25; i += 2) {
            move(new Vec3(25.5, 100, i + 0.5));
            context.waitTick();
        }
        context.runOnClient(mc -> FakePlayerManager.clear());
        Vec3 end = new Vec3(25.5, 100, 25.5);
        int ticks = ticksUntil(end, 1, 200);
        report("retraces after they vanish", ticks < 200, ticks + " ticks");

        // Let it settle first.
        context.waitTicks(15);
        Vec3 before = context.computeOnClient(mc -> mc.player.position());
        context.waitTicks(60);
        Vec3 after = context.computeOnClient(mc -> mc.player.position());
        report("hovers at the end", before.distanceTo(after) < 0.2, before + " -> " + after);
    }

    private void locator() {
        open();
        appear(new Vec3(0.5, 100, 0.5), new Vec3(3.5, 100, 0.5));
        context.waitTicks(10);
        UUID id = context.computeOnClient(mc -> FakePlayerManager.get("target").getUUID());
        context.runOnClient(mc -> FakePlayerManager.clear());

        context.runOnClient(mc -> mc.getConnection().getWaypointManager()
            .trackWaypoint(TrackedWaypoint.setPosition(id, new Waypoint.Icon(), new Vec3i(-30, 104, -25))));
        context.waitTicks(100);
        arrived("locator position", new Vec3(-29.5, 104, -24.5), 2, 3.8);

        // Only a direction: keeps going that way. Yaw -90 degrees is east.
        context.runOnClient(mc -> mc.getConnection().getWaypointManager().untrackWaypoint(TrackedWaypoint.empty(id)));
        context.runOnClient(mc -> mc.getConnection().getWaypointManager()
            .trackWaypoint(TrackedWaypoint.setAzimuth(id, new Waypoint.Icon(), (float) (-Math.PI / 2))));
        double startX = context.computeOnClient(mc -> mc.player.getX());
        context.waitTicks(30);
        double gone = context.computeOnClient(mc -> mc.player.getX()) - startX;
        report("locator direction", gone > 20, String.format("went %.1f blocks east", gone));
        context.runOnClient(mc -> mc.getConnection().getWaypointManager().untrackWaypoint(TrackedWaypoint.empty(id)));
    }

    private void portal() {
        server.runCommand("gamemode creative @p");
        server.runCommand("tp @p 0.5 100 0.5");
        context.waitTicks(40);
        open();
        server.runCommand("fill 10 99 8 13 103 8 minecraft:obsidian");
        server.runCommand("fill 11 100 8 12 102 8 minecraft:nether_portal[axis=x] strict");
        context.waitTicks(10);

        appear(new Vec3(0.5, 100, 0.5), new Vec3(3.5, 100, 0.5));
        context.waitTicks(10);
        for (Vec3 step : new Vec3[] { new Vec3(6.5, 100, 2.5), new Vec3(9.5, 100, 5.5), new Vec3(11.5, 100, 7.5), new Vec3(11.5, 100, 8.5) }) {
            move(step);
            context.waitTicks(4);
        }
        context.runOnClient(mc -> FakePlayerManager.clear());

        int ticks = 0;
        while (ticks < 300 && context.computeOnClient(mc -> mc.level != null && mc.level.dimension() != Level.NETHER)) {
            context.waitTick();
            ticks++;
        }
        report("follows through a portal", ticks < 300, ticks + " ticks");
        context.runOnClient(mc -> Modules.get().get(FlyFollow.class).toggle());
    }

    private void report(String name, boolean ok, String detail) {
        if (ok) LOG.info("fly-follow {}: ok, {}", name, detail);
        else failures.add("fly-follow " + name + ": " + detail);
    }
}
