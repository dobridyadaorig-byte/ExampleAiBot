package com.example.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** M: меню, R: запись, O: учиться у другого игрока, B: бот. Только свой мир или LAN-хост. */
public class ExampleModClient implements ClientModInitializer {
    static final String[] KITS = {"sword", "uhc", "crystal", "kit4", "kit5"};
    static final int F = 20, MEM = 5, IN = F * MEM, HID = 64, OUT = 17; // 0-5 движение, 6 удар, 7 ПКМ, 8-16 слоты

    double[][] w1, w2;
    final List<double[][]> data = new ArrayList<>();
    final Deque<double[]> memory = new ArrayDeque<>();
    final Deque<double[][]> recent = new ArrayDeque<>();
    final Random rnd = new Random();
    String kit = "sword";
    boolean recording, watching, botOn, learning;
    final Tricks tricks = new Tricks(this);
    final Observer observer = new Observer(this);
    final Gear gear = new Gear();
    KeyMapping watchKey, targetKey;
    LivingEntity locked;
    boolean crits = true;
    float lastCooldown = 1, lastHp = 20, lastTargetHp = 20;
    LivingEntity lastTarget;
    int ticks, lastSlot, wtap;
    KeyMapping menuKey, recKey, botKey;

    @Override
    public void onInitializeClient() {
        load();
        menuKey = key("menu", InputConstants.KEY_M);
        recKey = key("record", InputConstants.KEY_R);
        botKey = key("bot", InputConstants.KEY_B);
        watchKey = key("watch", InputConstants.KEY_O);
        targetKey = key("target", InputConstants.KEY_G);
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    static KeyMapping key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(new KeyMapping("key.pvpbot." + name,
                InputConstants.Type.KEYSYM, code, KeyMapping.Category.MISC));
    }

    void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || !(mc.hasSingleplayerServer() || localServer(mc))) {
            if (botOn) release(mc);
            botOn = recording = watching = false;
            return;
        }
        while (menuKey.consumeClick()) { stop(mc, p); mc.setScreen(new Menu()); }
        while (recKey.consumeClick()) {
            boolean start = !recording;
            stop(mc, p);
            if (start) { recording = true; say(p, "Запись: " + kit); }
        }
        while (botKey.consumeClick()) {
            boolean start = !botOn;
            stop(mc, p);
            botOn = start;
            say(p, botOn ? "Бот включён: " + kit : "Бот выключен");
        }

        while (watchKey.consumeClick()) {
            boolean start = !watching;
            stop(mc, p);
            if (start) { watching = observer.start(p); say(p, watching ? "Смотрю за игроком" : "Рядом нет игрока"); }
        }
        if (watching) { observer.tick(p); return; }

        float cooldown = p.getAttackStrengthScale(0);
        boolean attacked = cooldown < lastCooldown - 0.3f && p.getInventory().getSelectedSlot() == lastSlot;
        lastSlot = p.getInventory().getSelectedSlot();
        lastCooldown = cooldown;
        if (!recording && !botOn) return;

        if (botOn && !p.isAlive()) { release(mc); p.respawn(); return; }
        boolean next = false;
        while (targetKey.consumeClick()) next = true;
        LivingEntity t = target(p, next);
        if (t == null || !p.isAlive()) { if (botOn) release(mc); memory.clear(); recent.clear(); return; }

        List<EndCrystal> crystals = p.level().getEntitiesOfClass(EndCrystal.class, p.getBoundingBox().inflate(5));
        Vec3 aim = aimPoint(p, t);
        Vec3 d = aim.subtract(p.getEyePosition());
        float yawErr = wrap((float) Math.toDegrees(Math.atan2(-d.x, d.z)) - p.getYRot());
        float pitchErr = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))) - p.getXRot();
        int slot = p.getInventory().getSelectedSlot();

        double[] f = new double[F];
        double[] base = {p.distanceTo(t) / 8.0, yawErr / 180.0, pitchErr / 90.0, cooldown,
                p.getHealth() / 20.0, t.getHealth() / 20.0, t.getDeltaMovement().horizontalDistance() * 3,
                p.onGround() ? 1 : 0, p.isUsingItem() ? 1 : 0, t.isBlocking() ? 1 : 0, crystals.isEmpty() ? 0 : 1};
        System.arraycopy(base, 0, f, 0, base.length);
        f[11 + slot] = 1;

        // память: текущий кадр и 4 прошлых (шаг 2 тика)
        double[] x = new double[IN];
        System.arraycopy(f, 0, x, 0, F);
        int n = 1;
        for (double[] old : memory) System.arraycopy(old, 0, x, F * n++, F);
        if (ticks++ % 2 == 0) {
            memory.addFirst(f);
            if (memory.size() > MEM - 1) memory.removeLast();
        }

        var o = mc.options;
        KeyMapping[] keys = {o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keySprint};

        if (recording) {
            double[] y = new double[OUT];
            for (int i = 0; i < 6; i++) y[i] = keys[i].isDown() ? 1 : 0;
            y[6] = attacked ? 1 : 0;
            y[7] = o.keyUse.isDown() ? 1 : 0;
            y[8 + slot] = 1;
            if (data.size() >= 20000) data.remove(0);
            data.add(new double[][]{x, y});
            return;
        }

        if (learning) learn(p, t);
        if (gear.tick(mc, p, t)) return;
        if (tricks.tick(mc, p, t)) return;

        double[] out = forward(x, new double[HID]);
        double[] act = new double[OUT];
        // при обучении бот иногда пробует новое
        for (int i = 0; i < 8; i++) act[i] = (learning ? rnd.nextDouble() : 0.5) < out[i] ? 1 : 0;
        int best = 8;
        for (int i = 9; i < OUT; i++) if (out[i] > out[best]) best = i;
        act[best] = 1;

        p.setYRot(p.getYRot() + Math.max(-35, Math.min(35, yawErr)));
        p.setXRot(p.getXRot() + Math.max(-15, Math.min(15, pitchErr)));
        if (out[best] > 0.5 && !p.isUsingItem()) p.getInventory().setSelectedSlot(best - 8);

        for (int i = 0; i < 6; i++) keys[i].setDown(act[i] == 1);
        boolean basic = data.size() < 600;
        if (basic) basicStyle(p, t, keys, act);
        if (wtap > 0) { wtap--; keys[0].setDown(false); keys[5].setDown(false); }
        avoidDanger(p, keys);
        o.keyUse.setDown(act[7] == 1);

        boolean critting = crits && crystals.isEmpty() && crit(mc, p, t, keys, yawErr);
        if (!critting && act[6] == 1 && !p.isUsingItem()) {
            if (!crystals.isEmpty() && p.distanceTo(crystals.get(0)) <= 4.5f) {
                mc.gameMode.attack(p, crystals.get(0));
                p.swing(InteractionHand.MAIN_HAND);
            } else if (cooldown > 0.9f && p.distanceTo(t) <= 3.0f && Math.abs(yawErr) < 25 && p.hasLineOfSight(t)) {
                mc.gameMode.attack(p, t);
                p.swing(InteractionHand.MAIN_HAND);
                wtap = 2;
            }
        }

        recent.addFirst(new double[][]{x, act});
        if (recent.size() > 20) recent.removeLast();
    }

    /** Кроме своего мира, разрешён только сервер на этом компе или в домашней сети. */
    static boolean localServer(Minecraft mc) {
        var server = mc.getCurrentServer();
        return server != null && server.ip.matches(
                "(localhost|127(\\.\\d+){3}|192\\.168(\\.\\d+){2}|10(\\.\\d+){3})(:\\d+)?");
    }

    /** Пока нет записей: подходим, держим дистанцию, стрейфим и бьём. */
    void basicStyle(LocalPlayer p, LivingEntity t, KeyMapping[] keys, double[] act) {
        double dist = p.distanceTo(t);
        boolean side = (ticks / 25) % 2 == 0;
        keys[0].setDown(dist > 2.6);
        keys[1].setDown(dist < 1.8);
        keys[2].setDown(dist < 6 && side);
        keys[3].setDown(dist < 6 && !side);
        keys[4].setDown(p.horizontalCollision);
        keys[5].setDown(dist > 2.6);
        act[6] = 1;
        act[7] = 0;
    }

    /** Держим одну цель. Игроки важнее мобов, потом ближние и раненые. G: следующая. */
    LivingEntity target(LocalPlayer p, boolean next) {
        List<LivingEntity> all = p.level().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(24),
                e -> e != p && e.isAlive() && !e.isSpectator() && (e instanceof Player || e instanceof Enemy));
        all.sort(Comparator.comparingDouble(e -> p.distanceTo(e) + e.getHealth() * 0.3 - (e instanceof Player ? 100 : 0)));
        if (all.isEmpty()) return locked = null;
        if (next) locked = all.get((all.indexOf(locked) + 1) % all.size());
        else if (locked == null || !all.contains(locked)) locked = all.get(0);
        return locked;
    }

    /** Крит: прыжок, в падении отпускаем спринт и бьём. */
    boolean crit(Minecraft mc, LocalPlayer p, LivingEntity t, KeyMapping[] keys, float yawErr) {
        if (p.isUsingItem() || p.isInWater() || p.onClimbable() || p.distanceTo(t) > 3.5f) return false;
        float ready = p.getAttackStrengthScale(0);
        if (p.onGround()) {
            if (ready > 0.5f) keys[4].setDown(true);
            return true;
        }
        if (p.getDeltaMovement().y < -0.05 && ready > 0.92f && Math.abs(yawErr) < 25
                && p.distanceTo(t) <= 3.0f && p.hasLineOfSight(t)) {
            if (p.isSprinting()) {
                p.setSprinting(false);
                keys[0].setDown(false);
                keys[5].setDown(false);
            } else {
                mc.gameMode.attack(p, t);
                p.swing(InteractionHand.MAIN_HAND);
            }
        }
        return true;
    }

    /** Обучение с подкреплением: попал по врагу = хорошо, получил урон = плохо. */
    void learn(LocalPlayer p, LivingEntity t) {
        double reward = 0;
        if (t == lastTarget) reward = Math.max(0, lastTargetHp - t.getHealth()) - Math.max(0, lastHp - p.getHealth());
        lastTarget = t;
        lastTargetHp = t.getHealth();
        lastHp = p.getHealth();
        if (reward == 0) return;
        double scale = Math.max(-1, Math.min(1, reward / 6)), decay = 1;
        for (double[][] s : recent) {
            update(s[0], s[1], 0.01 * scale * decay, false);
            decay *= 0.85;
        }
    }

    /** Куда целиться: для обсидиана и кристаллов ищем блок рядом с врагом. */
    Vec3 aimPoint(LocalPlayer p, LivingEntity t) {
        boolean crystal = p.getMainHandItem().is(Items.END_CRYSTAL);
        boolean obsidian = p.getMainHandItem().is(Items.OBSIDIAN);
        if (crystal || obsidian) {
            BlockPos feet = t.blockPosition();
            BlockPos best = null;
            for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-2, -2, -2), feet.offset(2, 0, 2))) {
                var s = p.level().getBlockState(pos);
                boolean ok = crystal ? s.is(Blocks.OBSIDIAN) || s.is(Blocks.BEDROCK) : !s.canBeReplaced();
                if (!ok || !p.level().getBlockState(pos.above()).isAir()) continue;
                if (pos.above().equals(feet) || Vec3.atCenterOf(pos).distanceTo(p.getEyePosition()) > 4.5) continue;
                if (best == null || pos.distSqr(feet) < best.distSqr(feet)) best = pos.immutable();
            }
            if (best != null) return Vec3.atCenterOf(best).add(0, 0.5, 0);
        }
        return t.getBoundingBox().getCenter();
    }

    /** Не даём шагать в обрыв и лаву. От отбрасывания это не спасает. */
    void avoidDanger(LocalPlayer p, KeyMapping[] keys) {
        double yaw = Math.toRadians(p.getYRot());
        Vec3 fwd = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw)), left = new Vec3(fwd.z, 0, -fwd.x);
        Vec3[] dirs = {fwd, fwd.scale(-1), left, left.scale(-1)};
        for (int i = 0; i < 4; i++) {
            if (!keys[i].isDown() || !danger(p, p.position().add(dirs[i].scale(1.2)))) continue;
            keys[i].setDown(false);
            keys[4].setDown(false);
            keys[5].setDown(false);
        }
    }

    boolean danger(LocalPlayer p, Vec3 at) {
        BlockPos pos = BlockPos.containing(at);
        for (int dy = 0; dy >= -4; dy--) {
            BlockPos q = pos.offset(0, dy, 0);
            var s = p.level().getBlockState(q);
            if (s.getFluidState().is(FluidTags.LAVA)) return true;
            if (!s.getCollisionShape(p.level(), q).isEmpty() || !s.getFluidState().isEmpty()) return false;
        }
        return true;
    }

    double[] forward(double[] x, double[] h) {
        for (int j = 0; j < HID; j++) {
            double s = w1[j][IN];
            for (int i = 0; i < IN; i++) s += w1[j][i] * x[i];
            h[j] = Math.tanh(s);
        }
        double[] out = new double[OUT];
        for (int k = 0; k < OUT; k++) {
            double s = w2[k][HID];
            for (int j = 0; j < HID; j++) s += w2[k][j] * h[j];
            out[k] = 1 / (1 + Math.exp(-s));
        }
        return out;
    }

    /** rate > 0 приближает к действию y, rate < 0 отучает от него. */
    void update(double[] x, double[] y, double rate, boolean boost) {
        double[] h = new double[HID], out = forward(x, h), err = new double[OUT];
        for (int k = 0; k < OUT; k++)
            err[k] = (out[k] - y[k]) * (boost && y[k] == 1 && (k == 6 || k == 7) ? 5 : 1);
        for (int j = 0; j < HID; j++) {
            double g = 0;
            for (int k = 0; k < OUT; k++) g += err[k] * w2[k][j];
            g *= 1 - h[j] * h[j];
            for (int i = 0; i < IN; i++) w1[j][i] -= rate * g * x[i];
            w1[j][IN] -= rate * g;
        }
        for (int k = 0; k < OUT; k++) {
            for (int j = 0; j < HID; j++) w2[k][j] -= rate * err[k] * h[j];
            w2[k][HID] -= rate * err[k];
        }
    }

    void stop(Minecraft mc, LocalPlayer p) {
        if ((recording || watching) && !data.isEmpty()) {
            int epochs = Math.max(3, 100000 / data.size());
            for (int e = 0; e < epochs; e++) {
                Collections.shuffle(data);
                for (double[][] s : data) update(s[0], s[1], 0.01, true);
            }
            say(p, "Обучено на " + data.size() + " тиках");
        }
        if (recording || watching || learning) save();
        if (botOn) release(mc);
        recording = watching = botOn = false;
        tricks.reset();
        memory.clear();
        recent.clear();
    }

    Path file(String ext) {
        return FabricLoader.getInstance().getConfigDir().resolve("pvpbot-" + kit + ext);
    }

    void save() {
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file(".brain2"))))) {
            for (double[][] m : List.of(w1, w2))
                for (double[] row : m)
                    for (double v : row) out.writeDouble(v);
        } catch (IOException e) { e.printStackTrace(); }
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file(".data"))))) {
            out.writeInt(data.size());
            for (double[][] s : data)
                for (double[] row : s)
                    for (double v : row) out.writeFloat((float) v);
        } catch (IOException e) { e.printStackTrace(); }
    }

    void load() {
        w1 = new double[HID][IN + 1];
        w2 = new double[OUT][HID + 1];
        for (double[][] m : List.of(w1, w2))
            for (double[] row : m)
                for (int i = 0; i < row.length; i++) row[i] = (rnd.nextDouble() - 0.5) * 0.4;
        data.clear();
        if (Files.exists(file(".brain2")))
            try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file(".brain2"))))) {
                for (double[][] m : List.of(w1, w2))
                    for (double[] row : m)
                        for (int i = 0; i < row.length; i++) row[i] = in.readDouble();
            } catch (IOException e) { e.printStackTrace(); }
        if (Files.exists(file(".data")))
            try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file(".data"))))) {
                for (int n = in.readInt(); n > 0; n--) {
                    double[][] s = {new double[IN], new double[OUT]};
                    for (double[] row : s)
                        for (int i = 0; i < row.length; i++) row[i] = in.readFloat();
                    data.add(s);
                }
            } catch (IOException e) { e.printStackTrace(); }
    }

    void release(Minecraft mc) {
        var o = mc.options;
        for (KeyMapping k : new KeyMapping[]{o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keySprint, o.keyUse})
            k.setDown(false);
    }

    static float wrap(float a) {
        a %= 360;
        return a > 180 ? a - 360 : a < -180 ? a + 360 : a;
    }

    static void say(LocalPlayer p, String text) {
        p.displayClientMessage(Component.literal("[PvPBot] " + text), false);
    }

    class Menu extends Screen {
        Menu() { super(Component.literal("PvP Bot")); }

        @Override
        protected void init() {
            int y = 30;
            for (String k : KITS) {
                button((k.equals(kit) ? "> " : "") + "Кит: " + k, y, () -> { kit = k; load(); });
                y += 22;
            }
            button("Учиться в бою: " + (learning ? "ДА" : "НЕТ"), y + 8, () -> learning = !learning);
            button("Криты: " + (crits ? "ДА" : "НЕТ"), y + 30, () -> crits = !crits);
            button("Стереть мозг этого кита", y + 52, () -> {
                try {
                    Files.deleteIfExists(file(".brain2"));
                    Files.deleteIfExists(file(".data"));
                } catch (IOException e) { e.printStackTrace(); }
                load();
            });
        }

        void button(String text, int y, Runnable action) {
            addRenderableWidget(Button.builder(Component.literal(text), b -> { action.run(); rebuildWidgets(); })
                    .bounds(width / 2 - 100, y, 200, 20).build());
        }
    }
}
