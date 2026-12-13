// FABRIC REPLACEMENT for ../src/main/java/com/gatedjei/mixin/PlayerMixin.java
//
// What differs: remapping is left ON. NeoForge runs on Mojang names, so the NeoForge mixins say
// remap = false. A Fabric client runs on intermediary names, so here the Mixin annotation
// processor maps the Mojang-named targets below into the refmap (gatedjei.refmap.json); with
// remap = false they would match nothing in production and, being optional, fail silently.
// The injections themselves are identical.
package com.gatedjei.mixin;

import com.gatedjei.hook.DiscoveryHooks;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Observes equipment-slot writes.
 *
 * <p>This is the hook the fluid feature depends on. {@code Player#setItemSlot} writes
 * {@code inventory.items}, {@code inventory.offhand} and {@code inventory.armor} directly, so none
 * of the other hooks see it — and it is the sole client-side path for filling your <em>last</em>
 * bucket or bottle, milking a cow, bucketing a fish, stew-to-bowl, potion-to-bottle, every cauldron
 * interaction, and the offhand swap.
 */
@Mixin(value = Player.class)
public abstract class PlayerMixin {

    @Inject(method = "setItemSlot(Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"))
    private void gatedjei$onSetItemSlot(EquipmentSlot slot, ItemStack stack, CallbackInfo ci) {
        DiscoveryHooks.onEquipmentSlot((Player) (Object) this, stack);
    }
}
