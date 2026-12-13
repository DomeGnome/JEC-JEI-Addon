// FABRIC REPLACEMENT for ../src/main/java/com/gatedjei/compat/mixin/lootjournal/ItemPickupEventMixin.java
//
// What differs: the two injection points select by name ("<init>", "displayName") instead of
// by Mojang-named descriptor, because the target jar is in intermediary names in production and
// Mojang names in a dev run. See "Verified target" below. Everything else is identical.
package com.gatedjei.compat.mixin.lootjournal;

import com.gatedjei.compat.ExternalDisplay;
import com.gatedjei.compat.PickupEntryDecorator;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Marks a Loot Journal row whose item the player has never held before.
 *
 * <h2>Off by default, and deliberately disposable</h2>
 *
 * <p>Loot Journal (Obscuria) has no API. Its licence explicitly permits mixins and compatibility
 * layers, so licence is not the obstacle — maintenance is. On 2026-09-18, in issue #5 of its
 * repository, the maintainer stated that the entry points available today are not API, that he does
 * not recommend using them, that they will be removed in a planned Kotlin migration, and that a
 * proper stable API will be exposed as part of that migration. A Kotlin rewrite is precisely the
 * kind of change that renames every class a {@code @Pseudo} mixin names by string.
 *
 * <p>So this integration ships switched <b>off</b> ({@code decorateLootJournal = false}) and should
 * be treated as having an announced expiry date. It is here because it is the same two-callback
 * shape as the Pick Up Notifier one and costs nothing to carry, not because it is a good long-term
 * bet. When the announced API lands, delete this file and use it.
 *
 * <p>Loot Journal's only real extension surface is a resource-pack theme system whose bindings live
 * inside a whole theme file with no inheritance or merging, so an integration through it would have
 * to make the player abandon whichever theme they chose. That is why it is not used.
 *
 * <h2>Verified target</h2>
 *
 * <p>Read with {@code javap} out of {@code loot_journal-fabric-1.21.1-6.2.2.jar}, which is in
 * intermediary names:
 * <pre>
 *   public dev.obscuria.lootjournal.client.events.ItemPickupEvent(class_742, class_1799)
 *                                                    [AbstractClientPlayer, ItemStack]
 *   public class_2561 displayName()                  [Component]
 * </pre>
 *
 * <p>The selectors are by NAME only, for the same reason as the Pick Up Notifier mixin: no single
 * descriptor matches both a real game (intermediary) and a dev run (Mojang names). Each name is
 * unique in its class, which {@code ./gradlew verifyCompatTargets} (in fabric/) checks.
 *
 * <p>Loot Journal 7.x (the Kotlin migration) moved this class to
 * {@code dev.obscuria.loot_journal.client.event}, so on 7.x this mixin finds no target and does
 * nothing -- the same as on NeoForge.
 *
 * <p>As with the other compat mixin, the annotation processor cannot verify a {@code @Pseudo} string
 * target, so "this applies" is unverified offline.
 *
 * <h2>Why the player is checked</h2>
 *
 * <p>Loot Journal also displays nearby players' pickups. Marking one of those would both claim the
 * local player has never held something they may well own, and consume the novelty so their own
 * first pickup went unmarked later. The constructor hands us the player, so the check is an identity
 * comparison.
 */
@Pseudo
@Mixin(targets = "dev.obscuria.lootjournal.client.events.ItemPickupEvent", remap = false)
public abstract class ItemPickupEventMixin {

    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void gatedjei$recordNovelty(AbstractClientPlayer player, ItemStack stack, CallbackInfo ci) {
        PickupEntryDecorator.markIfNovelFor(this, player, stack, ExternalDisplay.LOOT_JOURNAL);
    }

    @Inject(method = "displayName",
            at = @At("RETURN"), cancellable = true, remap = false)
    private void gatedjei$decorateDisplayName(CallbackInfoReturnable<Component> cir) {
        Component decorated = PickupEntryDecorator.decorate(this, cir.getReturnValue(),
                ExternalDisplay.LOOT_JOURNAL);
        if (decorated != cir.getReturnValue()) {
            cir.setReturnValue(decorated);
        }
    }
}
