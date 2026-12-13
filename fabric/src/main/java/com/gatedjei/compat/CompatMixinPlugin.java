// FABRIC REPLACEMENT for ../src/main/java/com/gatedjei/compat/CompatMixinPlugin.java
//
// What differs: presence is asked of FabricLoader instead of NeoForge's LoadingModList, and the
// NeoForge-specific reasoning in the docs is replaced by the Fabric equivalent. Same gate, same
// fail-open behaviour.
package com.gatedjei.compat;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Makes a compat mixin config apply only when the mod it targets is actually installed.
 *
 * <h2>Why a plugin, when {@code @Pseudo} already degrades quietly</h2>
 *
 * <p>{@code @Pseudo} on a soft target is the first line of defence and does most of the work: Mixin
 * skips a soft target it cannot find instead of erroring. This plugin is the second, and it is worth
 * having for two reasons. It makes the gate <b>explicit and auditable</b> — "this config is for
 * {@code pickupnotifier}" is stated once, in one place, rather than inferred from the absence of a
 * crash. And it means our mixin classes are never even considered, so a future change that
 * accidentally introduces a hard third-party reference cannot produce a {@code NoClassDefFoundError}
 * on a machine without that mod.
 *
 * <p>{@code fabric.mod.json} has no declarative alternative either: a {@code mixins} entry can be
 * limited to an environment, but not to the presence of another mod. A plugin is the mechanism
 * available.
 *
 * <h2>Why {@code FabricLoader} is safe to ask here</h2>
 *
 * <p>Fabric Loader resolves the complete mod set before it reads a single mixin config, so
 * {@code FabricLoader#isModLoaded} is already authoritative when this runs. (This is the point where
 * NeoForge needs its loading-phase mod list instead of the ordinary one.)
 *
 * <h2>Failing open</h2>
 *
 * <p>If the lookup throws — a loader refactor, a timing change — this returns {@code true} and lets
 * Mixin's own handling take over. That path is already configured to degrade: the configs are
 * {@code required: false} with {@code injectors.defaultRequire: 0}, and the mixins are
 * {@code @Pseudo}. Failing closed would be the worse bug, because it would silently disable a
 * working integration and leave nothing in the log to explain why.
 */
public abstract class CompatMixinPlugin implements IMixinConfigPlugin {

    /** The mod id this config's mixins target, from {@link CompatModIds}. */
    protected abstract String requiredModId();

    @Override
    public void onLoad(String mixinPackage) {
        // Nothing to set up. Deliberately does not log: this runs for every launch, installed or
        // not, and a line per absent optional integration is noise in everyone's log.
    }

    @Override
    public String getRefMapperConfig() {
        // Null means "use the config's own refmap". These mixins target third-party classes by
        // name with remap = false, so the refmap has nothing for them either way.
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return isModPresent(requiredModId());
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
        // no-op
    }

    @Override
    public List<String> getMixins() {
        return null; // the config's own lists are complete; nothing to add dynamically
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
        // no-op
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
        // no-op
    }

    private static boolean isModPresent(String modId) {
        try {
            return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded(modId);
        } catch (Throwable t) {
            return true; // see "Failing open" above
        }
    }
}
