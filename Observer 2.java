package com.example.client;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** Учится, глядя на другого игрока в твоём мире. */
class Observer {
    final ExampleModClient mod;
    final Deque<double[]> memory = new ArrayDeque<>();
    Player model;
    Vec3 last;
    boolean swung;
    int sinceSwing, ticks;

    Observer(ExampleModClient mod) { this.mod = mod; }

    boolean start(LocalPlayer me) {
        model = me.level().getEntitiesOfClass(Player.class, me.getBoundingBox().inflate(30),
                        e -> e != me && e.isAlive() && !e.isSpectator())
                .stream().min(Comparator.comparingDouble(me::distanceTo)).orElse(null);
        memory.clear();
        last = null;
        return model != null;
    }

    void tick(LocalPlayer me) {
        Player q = model;
        if (q == null || !q.isAlive()) { last = null; return; }
        LivingEntity t = q.level().getEntitiesOfClass(LivingEntity.class, q.getBoundingBox().inflate(20),
                        e -> e != q && e.isAlive() && !e.isSpectator() && (e instanceof Player || e instanceof Enemy))
                .stream().min(Comparator.comparingDouble(q::distanceTo)).orElse(null);
        Vec3 pos = q.position();
        Vec3 move = last == null ? Vec3.ZERO : pos.subtract(last);
        last = pos;
        boolean attack = q.swinging && !swung;
        swung = q.swinging;
        if (t == null) return;

        // номер слота: где такой же предмет лежит в твоём хотбаре
        int slot = Math.max(0, Tricks.find(me, q.getMainHandItem().getItem()));
        Vec3 d = t.getBoundingBox().getCenter().subtract(q.getEyePosition());
        float yawErr = ExampleModClient.wrap((float) Math.toDegrees(Math.atan2(-d.x, d.z)) - q.getYRot());
        float pitchErr = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))) - q.getXRot();
        boolean crystals = !q.level().getEntitiesOfClass(EndCrystal.class, q.getBoundingBox().inflate(5)).isEmpty();

        double[] f = new double[ExampleModClient.F];
        double[] base = {q.distanceTo(t) / 8.0, yawErr / 180.0, pitchErr / 90.0, Math.min(1, sinceSwing / 12.0),
                q.getHealth() / 20.0, t.getHealth() / 20.0, t.getDeltaMovement().horizontalDistance() * 3,
                q.onGround() ? 1 : 0, q.isUsingItem() ? 1 : 0, t.isBlocking() ? 1 : 0, crystals ? 1 : 0};
        System.arraycopy(base, 0, f, 0, base.length);
        f[11 + slot] = 1;
        sinceSwing = attack ? 0 : sinceSwing + 1;

        double[] x = new double[ExampleModClient.IN];
        System.arraycopy(f, 0, x, 0, f.length);
        int n = 1;
        for (double[] old : memory) System.arraycopy(old, 0, x, f.length * n++, f.length);
        if (ticks++ % 2 == 0) {
            memory.addFirst(f);
            if (memory.size() > ExampleModClient.MEM - 1) memory.removeLast();
        }

        double yaw = Math.toRadians(q.getYRot());
        double forward = -Math.sin(yaw) * move.x + Math.cos(yaw) * move.z;
        double left = Math.cos(yaw) * move.x + Math.sin(yaw) * move.z;
        double[] y = new double[ExampleModClient.OUT];
        y[0] = forward > 0.05 ? 1 : 0;
        y[1] = forward < -0.05 ? 1 : 0;
        y[2] = left > 0.05 ? 1 : 0;
        y[3] = left < -0.05 ? 1 : 0;
        y[4] = move.y > 0.1 ? 1 : 0;
        y[5] = q.isSprinting() ? 1 : 0;
        y[6] = attack ? 1 : 0;
        y[7] = q.isUsingItem() ? 1 : 0;
        y[8 + slot] = 1;
        if (mod.data.size() < 20000) mod.data.add(new double[][]{x, y});
    }
}
