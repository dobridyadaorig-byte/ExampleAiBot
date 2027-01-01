package com.example.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Тотемы, броня, починка и паутина. */
class Gear {
    static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    int clickWait, webWait, bottleWait;

    boolean tick(Minecraft mc, LocalPlayer p, LivingEntity t) {
        clickWait--;
        webWait--;
        bottleWait--;
        if (clickWait <= 0 && p.containerMenu == p.inventoryMenu) {
            if (!totem(mc, p)) armor(mc, p);
        }
        return repair(mc, p, t) || web(mc, p, t);
    }

    /** Кладёт тотем в левую руку, если там пусто. */
    boolean totem(Minecraft mc, LocalPlayer p) {
        if (!p.getOffhandItem().isEmpty()) return false;
        for (int i = 0; i < 36; i++)
            if (p.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING)) {
                click(mc, p, menuSlot(i), 40, ClickType.SWAP);
                clickWait = 5;
                return true;
            }
        return false;
    }

    /** Меняет почти сломанную часть брони на запасную. */
    void armor(Minecraft mc, LocalPlayer p) {
        for (int a = 0; a < 4; a++) {
            ItemStack worn = p.getItemBySlot(ARMOR[a]);
            if (!worn.isEmpty() && left(worn) > 0.1) continue;
            for (int i = 0; i < 36; i++) {
                ItemStack spare = p.getInventory().getItem(i);
                var equip = spare.get(DataComponents.EQUIPPABLE);
                if (equip == null || equip.slot() != ARMOR[a] || left(spare) < 0.3) continue;
                click(mc, p, menuSlot(i), 0, ClickType.PICKUP);
                click(mc, p, 5 + a, 0, ClickType.PICKUP);
                click(mc, p, menuSlot(i), 0, ClickType.PICKUP);
                clickWait = 10;
                return;
            }
        }
    }

    /** Когда враг далеко, кидает пузырьки опыта под ноги (нужна Починка на броне). */
    boolean repair(Minecraft mc, LocalPlayer p, LivingEntity t) {
        if (p.distanceTo(t) < 10) return false;
        int bottle = Tricks.find(p, Items.EXPERIENCE_BOTTLE);
        if (bottle < 0) return false;
        boolean need = false;
        for (EquipmentSlot slot : ARMOR) {
            ItemStack s = p.getItemBySlot(slot);
            if (!s.isEmpty() && left(s) < 0.5) need = true;
        }
        if (!need) return false;
        p.getInventory().setSelectedSlot(bottle);
        p.setXRot(90);
        if (bottleWait <= 0) {
            bottleWait = 4;
            mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
        }
        return true;
    }

    /** Ставит паутину под ноги врагу рядом. */
    boolean web(Minecraft mc, LocalPlayer p, LivingEntity t) {
        if (webWait > 0 || p.distanceTo(t) > 3.8f || !t.onGround()) return false;
        int web = Tricks.find(p, Items.COBWEB);
        BlockPos feet = t.blockPosition();
        BlockPos floor = feet.below();
        if (web < 0 || !p.level().getBlockState(feet).isAir() || p.level().getBlockState(floor).canBeReplaced())
            return false;
        Vec3 hit = Vec3.atCenterOf(floor).add(0, 0.5, 0);
        Vec3 d = hit.subtract(p.getEyePosition());
        if (d.length() > 4.5) return false;
        webWait = 100;
        p.getInventory().setSelectedSlot(web);
        p.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
        p.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
        mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, floor, false));
        return true;
    }

    static double left(ItemStack s) {
        return s.isDamageableItem() ? 1 - (double) s.getDamageValue() / s.getMaxDamage() : 1;
    }

    static int menuSlot(int inventorySlot) {
        return inventorySlot < 9 ? inventorySlot + 36 : inventorySlot;
    }

    static void click(Minecraft mc, LocalPlayer p, int slot, int button, ClickType type) {
        mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, slot, button, type, p);
    }
}
