package com.example.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Приёмы по правилам: жемчуг, зелья, яблоко, топор против щита. */
class Tricks {
    final ExampleModClient mod;
    int pearlWait, potionWait, eating;

    Tricks(ExampleModClient mod) { this.mod = mod; }

    void reset() { pearlWait = potionWait = eating = 0; }

    boolean tick(Minecraft mc, LocalPlayer p, LivingEntity t) {
        pearlWait--;
        potionWait--;
        var o = mc.options;
        KeyMapping[] keys = {o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keySprint};
        Vec3 d = t.getBoundingBox().getCenter().subtract(p.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
        double dist = p.distanceTo(t);

        // доедаем яблоко, отходя назад
        if (eating > 0) {
            eating--;
            p.setYRot(yaw);
            for (KeyMapping k : keys) k.setDown(false);
            o.keyDown.setDown(true);
            mod.avoidDanger(p, keys);
            o.keyUse.setDown(eating > 0);
            return true;
        }
        int apple = find(p, Items.GOLDEN_APPLE);
        if (p.getHealth() < 9 && apple >= 0) {
            p.getInventory().setSelectedSlot(apple);
            eating = 36;
            return true;
        }
        // взрывное зелье под ноги (считаем, что в хотбаре только лечебные)
        int potion = find(p, Items.SPLASH_POTION);
        if (p.getHealth() < 11 && potion >= 0 && potionWait <= 0) {
            potionWait = 30;
            throwItem(mc, p, potion, p.getYRot(), 90);
            return true;
        }
        // враг далеко: догоняем жемчугом
        int pearl = find(p, Items.ENDER_PEARL);
        if (dist > 12 && dist < 35 && p.getHealth() > 10 && pearl >= 0 && pearlWait <= 0 && p.hasLineOfSight(t)) {
            pearlWait = 100;
            throwItem(mc, p, pearl, yaw, pitch - (float) dist * 0.4f);
            return true;
        }
        // враг за щитом: берём топор
        if (t.isBlocking() && dist < 5) {
            for (int i = 0; i < 9; i++)
                if (p.getInventory().getItem(i).getItem() instanceof AxeItem) {
                    p.getInventory().setSelectedSlot(i);
                    p.setYRot(yaw);
                    p.setXRot(pitch);
                    if (p.getAttackStrengthScale(0) > 0.9f && dist <= 3 && p.hasLineOfSight(t)) {
                        mc.gameMode.attack(p, t);
                        p.swing(InteractionHand.MAIN_HAND);
                    }
                    o.keyUp.setDown(dist > 2.5);
                    mod.avoidDanger(p, keys);
                    return true;
                }
        }
        return false;
    }

    void throwItem(Minecraft mc, LocalPlayer p, int slot, float yaw, float pitch) {
        p.getInventory().setSelectedSlot(slot);
        p.setYRot(yaw);
        p.setXRot(pitch);
        mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
    }

    static int find(LocalPlayer p, Item item) {
        for (int i = 0; i < 9; i++)
            if (p.getInventory().getItem(i).is(item)) return i;
        return -1;
    }
}
