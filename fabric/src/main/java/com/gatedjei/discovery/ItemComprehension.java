// FABRIC REPLACEMENT for ../src/main/java/com/gatedjei/discovery/ItemComprehension.java
//
// What differs: the fluid inspection. NeoForge's item fluid-handler capability becomes Fabric's
// transfer API (FluidStorage.ITEM), and "drain a copy, then look at the container" becomes an
// extraction simulated inside a transaction that is never committed, against a ProbeContext that
// really holds the stack, so the emptied container can be read back. Everything else (item,
// variant key, base container) is identical.
package com.gatedjei.discovery;

import com.gatedjei.Config;
import net.fabricmc.fabric.api.transfer.v1.context.ContainerItemContext;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidStorage;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.storage.base.SingleSlotStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.base.SingleVariantStorage;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Turns one {@link ItemStack} into everything it "teaches":
 * <ul>
 *   <li>the item itself;</li>
 *   <li>its subtype-variant key, if any (enchanted book / potion) — used in granular mode;</li>
 *   <li>the plain book, if it's an enchanted book;</li>
 *   <li>any fluid it contains and the emptied container (water bucket -> water + bucket).</li>
 * </ul>
 * Variant keys are always emitted (cheap); the caller decides whether to act on them based on the
 * granular-discovery config, so switching the toggle on later still reflects what you've handled.
 */
public final class ItemComprehension {
    private ItemComprehension() {}

    /** Item + variant key (+ plain book), but no fluid inspection. */
    public static void comprehendItemOnly(ItemStack stack, Set<Item> outItems, Set<String> outVariants) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        addItemAndVariant(stack, outItems, outVariants);
    }

    /** Full comprehension: item, variant key, plain book, contained fluid, and emptied container. */
    public static void comprehend(ItemStack stack, Set<Item> outItems, Set<Fluid> outFluids, Set<String> outVariants) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        addItemAndVariant(stack, outItems, outVariants);

        ProbeContext context;
        Storage<FluidVariant> storage;
        try {
            context = new ProbeContext(stack);
            storage = context.find(FluidStorage.ITEM);
        } catch (Throwable t) {
            return;
        }
        if (storage == null) {
            return;
        }

        List<FluidVariant> contained = new ArrayList<>();
        try {
            for (StorageView<FluidVariant> view : storage) {
                if (!view.isResourceBlank() && view.getAmount() > 0) {
                    FluidVariant variant = view.getResource();
                    addFluid(outFluids, variant.getFluid());
                    contained.add(variant);
                }
            }
        } catch (Throwable ignored) {
            // A modded storage that throws while listing its contents teaches what it got through.
        }
        if (contained.isEmpty()) {
            return;
        }
        if (!Config.orDefault(Config.DISCOVER_BASE_CONTAINER, true)) {
            return; // base-container discovery toggled off: learn the fluid but not the empty container
        }
        if (Transaction.isOpen()) {
            return; // never nest a simulation inside someone else's transaction on this thread
        }
        // Empty it in a transaction that is never committed: closing it rolls everything back, so
        // this observes the emptied container without changing anything.
        try (Transaction simulation = Transaction.openOuter()) {
            for (FluidVariant variant : contained) {
                storage.extract(variant, Long.MAX_VALUE, simulation);
            }
            ItemStack emptied = context.getItemVariant().toStack();
            if (!emptied.isEmpty()
                    && emptied.getItem() != Items.AIR
                    && emptied.getItem() != stack.getItem()) {
                outItems.add(emptied.getItem());
            }
        } catch (Throwable ignored) {
        }
    }

    private static void addItemAndVariant(ItemStack stack, Set<Item> outItems, Set<String> outVariants) {
        Item item = stack.getItem();
        if (item != Items.AIR) {
            outItems.add(item);
        }
        if (SubtypeKeys.isSubtypeVariant(stack)) {
            outVariants.add(SubtypeKeys.variantKey(stack));
        }
        // Holding a filled subtype item means you also hold the empty base it's built on.
        if (Config.orDefault(Config.DISCOVER_BASE_CONTAINER, true)) {
            Item base = baseContainerOf(item);
            if (base != null) {
                outItems.add(base);
            }
        }
    }

    /** The empty/base item a non-fluid subtype item is built on (book, bottle, arrow, bowl), or null. */
    private static Item baseContainerOf(Item item) {
        if (item == Items.ENCHANTED_BOOK) {
            return Items.BOOK;
        }
        if (item == Items.POTION || item == Items.SPLASH_POTION || item == Items.LINGERING_POTION) {
            return Items.GLASS_BOTTLE;
        }
        if (item == Items.TIPPED_ARROW) {
            return Items.ARROW;
        }
        if (item == Items.MUSHROOM_STEW || item == Items.RABBIT_STEW
                || item == Items.BEETROOT_SOUP || item == Items.SUSPICIOUS_STEW) {
            return Items.BOWL;
        }
        return null;
    }

    private static void addFluid(Set<Fluid> out, Fluid fluid) {
        if (fluid == null || fluid == Fluids.EMPTY) {
            return;
        }
        if (fluid instanceof FlowingFluid flowing) {
            fluid = flowing.getSource();
        }
        if (fluid != Fluids.EMPTY) {
            out.add(fluid);
        }
    }

    /**
     * A container context whose single slot really holds one of the stack, so that emptying it can
     * be watched: a filled container's storage empties by exchanging the slot's item for its empty
     * form, which is then readable through {@link #getItemVariant()} until the transaction closes.
     *
     * <p>Fabric API's own {@code withConstant} context cannot do this, because it discards every
     * exchange by design. Overflow is accepted and dropped, as it is there.
     */
    private static final class ProbeContext implements ContainerItemContext {
        private final SingleVariantStorage<ItemVariant> slot = new SingleVariantStorage<>() {
            @Override
            protected ItemVariant getBlankVariant() {
                return ItemVariant.blank();
            }

            @Override
            protected long getCapacity(ItemVariant variant) {
                return Long.MAX_VALUE;
            }
        };

        ProbeContext(ItemStack stack) {
            slot.variant = ItemVariant.of(stack);
            slot.amount = 1; // one item, so an exchange always lands back in this slot
        }

        @Override
        public SingleSlotStorage<ItemVariant> getMainSlot() {
            return slot;
        }

        @Override
        public long insertOverflow(ItemVariant itemVariant, long maxAmount, TransactionContext transaction) {
            return maxAmount;
        }

        @Override
        public List<SingleSlotStorage<ItemVariant>> getAdditionalSlots() {
            return List.of();
        }
    }
}
