package com.gatedjei.discovery;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fabric only: what Fabric's transfer API counts as a fluid container that NeoForge's item fluid
 * capability does not. Fabric API exposes a water bottle as a container holding a third of a
 * bucket of water, so on Fabric holding one teaches water; on NeoForge it teaches only the bottle.
 * Pinned here so the difference stays deliberate and documented (fabric/README.md).
 */
class FabricFluidContainersTest {

    private static Set<Fluid> fluidsTaughtBy(ItemStack stack) {
        Set<Item> items = new HashSet<>();
        Set<Fluid> fluids = new HashSet<>();
        Set<String> variants = new HashSet<>();
        ItemComprehension.comprehend(stack, items, fluids, variants);
        assertTrue(items.contains(stack.getItem()), "the item itself is always taught");
        return fluids;
    }

    @Test
    void aWaterBottleTeachesWater() {
        Set<Fluid> fluids = fluidsTaughtBy(PotionContents.createItemStack(Items.POTION, Potions.WATER));
        assertTrue(fluids.contains(Fluids.WATER), "was " + fluids);
    }

    @Test
    void anyOtherPotionTeachesNoFluid() {
        Set<Fluid> fluids = fluidsTaughtBy(PotionContents.createItemStack(Items.POTION, Potions.NIGHT_VISION));
        assertTrue(fluids.isEmpty(), "was " + fluids);
    }
}
