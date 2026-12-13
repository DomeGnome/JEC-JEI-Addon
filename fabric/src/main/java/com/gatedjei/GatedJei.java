// FABRIC REPLACEMENT for ../src/main/java/com/gatedjei/GatedJei.java
//
// What differs: the entry point. NeoForge constructs an @Mod class and finds the event handlers
// through @EventBusSubscriber; Fabric calls a ClientModInitializer (the "client" entrypoint in
// fabric.mod.json), which loads the config and registers every handler itself. The discovery and
// JEI wiring is identical. The JEI plugin is found through the "jei_mod_plugin" entrypoint.
package com.gatedjei;

import com.gatedjei.command.GateCommands;
import com.gatedjei.discovery.ClientDiscoveryHandler;
import com.gatedjei.discovery.DiscoveryState;
import com.gatedjei.discovery.ItemFrameDiscoveryHandler;
import com.gatedjei.jei.RecipeGate;
import com.gatedjei.notify.ComprehensionNotices;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * JEI Gated Discovery.
 *
 * <p>Hides every JEI recipe on world load and only reveals a recipe once the player has
 * "discovered" (held in inventory at least once) a matching item for every one of its inputs.
 *
 * <p>This is intentionally a <b>client-side-only</b> mod:
 * <ul>
 *   <li>Discovery is detected by scanning the local player's inventory on the client.</li>
 *   <li>Hiding/unhiding is done through JEI's client-side runtime recipe manager.</li>
 *   <li>It therefore works in singleplayer AND when connected to a dedicated server, because on
 *       Minecraft 1.21.1 the full recipe set is synced to the client (this stops being true on
 *       1.21.2+, where recipes live server-side — see README).</li>
 *   <li>The server does not need this mod installed.</li>
 * </ul>
 */
public final class GatedJei implements ClientModInitializer {
    public static final String MODID = "gatedjei";
    public static final Logger LOGGER = LoggerFactory.getLogger("GatedJei");

    @Override
    public void onInitializeClient() {
        // Client-type config (this mod has no server-side behaviour): config/gatedjei-client.toml.
        Config.load();

        // The single RecipeGate instance is the bridge between discovery and JEI.
        // It listens for newly discovered items and unhides the recipes they unlock.
        DiscoveryState.get().addListener(RecipeGate.INSTANCE::onNewlyDiscovered);
        // And for newly discovered fluids, to reveal them in JEI's fluid list.
        DiscoveryState.get().addFluidListener(RecipeGate.INSTANCE::onNewlyDiscoveredFluids);
        // And for newly discovered subtype variants (granular mode: individual enchantments/potions).
        DiscoveryState.get().addVariantListener(RecipeGate.INSTANCE::onNewlyDiscoveredVariants);

        // Our own "you comprehended something new" notice. OFF by default: it is the fallback for
        // players running no pickup-notification mod. Registered regardless so that turning the
        // config on takes effect at once; a pure observer, it can never affect what gets discovered.
        ComprehensionNotices.install();

        // Several toggles change what a held stack teaches (granularSubtypeDiscovery,
        // discoverBaseContainer, discoverFluidsByBucket) or what should be visible. With discovery
        // event-driven there is no periodic scan to notice, so re-observe and re-apply on reload.
        Config.addReloadListener(() -> {
            ClientDiscoveryHandler.sweepNow("config reload");
            RecipeGate.INSTANCE.reapply();
        });

        // What NeoForge finds through @EventBusSubscriber, Fabric is told explicitly. Discovery is
        // registered before the notices so that, within one tick, a drain lands before the notice
        // feed is ticked.
        ClientDiscoveryHandler.register();
        ComprehensionNotices.register();
        ItemFrameDiscoveryHandler.register();
        GateCommands.register();
        ClientTickEvents.END_CLIENT_TICK.register(client -> Config.tick());

        LOGGER.info("JEI Gated Discovery loaded (client-side).");
    }
}
