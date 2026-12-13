// FABRIC REPLACEMENT for ../src/main/java/com/gatedjei/discovery/ItemFrameDiscoveryHandler.java
//
// What differs: the event. NeoForge's two cancellable PlayerInteractEvents become Fabric's single
// UseEntityCallback, which runs in Minecraft#startUseItem before vanilla's interactAt/interact.
// Returning FAIL there ends the click on the client and sends the server nothing (SUCCESS and
// CONSUME both send an interaction packet on this Fabric API), so the frame cannot rotate; the
// arm is swung explicitly, as NeoForge's SUCCESS result does. Fabric fires this callback before
// vanilla's spectator check, so spectators are excluded explicitly. tryDiscover is identical.
package com.gatedjei.discovery;

import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;

import java.util.HashSet;
import java.util.Set;

/**
 * "Museum mode": sneak + right-click an item frame to learn whatever item it displays,
 * exactly as if the player had held it. The sneak-click is consumed, so the frame does NOT rotate.
 *
 * <p>Vanilla asks an entity twice per right-click: {@code interactAt} first, then, if that did not
 * consume the click, {@code interact}, which sends the packet that rotates a frame on the server.
 * Fabric's {@link UseEntityCallback} runs on the client before either of them, so a non-PASS
 * result there means vanilla reaches neither.
 *
 * <p>Client-only on purpose: {@link InteractionResult#FAIL} is the one client-side result that
 * sends the server nothing at all, so it works in singleplayer and against servers that don't
 * have this mod.
 *
 * <p>Normal (non-sneak) right-clicks are untouched, so frames still rotate as usual.
 */
public final class ItemFrameDiscoveryHandler {
    private ItemFrameDiscoveryHandler() {}

    /** Hook {@link UseEntityCallback}. Called once from the client initializer. */
    public static void register() {
        UseEntityCallback.EVENT.register(ItemFrameDiscoveryHandler::onUseEntity);
    }

    private static InteractionResult onUseEntity(Player player, Level level, InteractionHand hand,
                                                 Entity target, EntityHitResult hit) {
        if (player == null || player.isSpectator()) {
            return InteractionResult.PASS; // fired before vanilla's own spectator check
        }
        if (!tryDiscover(level.isClientSide(), hand, player, target)) {
            return InteractionResult.PASS;
        }
        // FAIL is Fabric's "handled here, tell the server nothing": SUCCESS and CONSUME would each
        // send an interaction packet. FAIL does not swing the arm, so swing it here to keep the
        // click's feedback (a swing packet only animates).
        player.swing(hand);
        return InteractionResult.FAIL;
    }

    /**
     * If this is a sneak-click on a filled item frame, learn its item and return {@code true}
     * (telling the caller to consume the click so the frame doesn't rotate). Discovery is idempotent,
     * and the action-bar message only shows the first time, so it's safe to call more than once.
     */
    private static boolean tryDiscover(boolean clientSide, InteractionHand hand, Player player, Entity target) {
        if (!clientSide) {
            return false;
        }
        if (hand != InteractionHand.MAIN_HAND) {
            return false; // ignore the off-hand pass so we don't double-fire
        }
        if (player == null || !player.isShiftKeyDown()) {
            return false; // only sneak-clicks discover; normal clicks still rotate
        }
        if (!(target instanceof ItemFrame frame)) {
            return false; // covers GlowItemFrame too (subclass)
        }
        ItemStack shown = frame.getItem();
        if (shown.isEmpty()) {
            return false; // empty frame: leave vanilla placement alone
        }

        // Comprehend the displayed item fully: the item, any fluid it holds, and (for a fluid
        // container) the emptied container — e.g. a water bucket teaches water_bucket + water + bucket.
        Set<net.minecraft.world.item.Item> items = new HashSet<>();
        Set<net.minecraft.world.level.material.Fluid> fluids = new HashSet<>();
        Set<String> variants = new HashSet<>();
        ItemComprehension.comprehend(shown, items, fluids, variants);

        boolean isNew = false;
        for (net.minecraft.world.item.Item it : items) {
            if (!DiscoveryState.get().isDiscovered(it)) {
                isNew = true;
                break;
            }
        }
        if (!isNew) {
            for (net.minecraft.world.level.material.Fluid fl : fluids) {
                if (!DiscoveryState.get().isDiscovered(fl)) {
                    isNew = true;
                    break;
                }
            }
        }
        if (!isNew) {
            for (String v : variants) {
                if (!DiscoveryState.get().isVariantDiscovered(v)) {
                    isNew = true;
                    break;
                }
            }
        }

        DiscoveryState.get().discoverAll(items);
        DiscoveryState.get().discoverAllFluids(fluids);
        DiscoveryState.get().discoverAllVariants(variants);

        if (isNew) {
            player.displayClientMessage(
                    Component.literal("Discovered: ").append(shown.getHoverName()), true);
        }
        return true;
    }
}
