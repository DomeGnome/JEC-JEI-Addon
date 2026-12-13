// FABRIC REPLACEMENT for ../src/main/java/com/gatedjei/jei/RecipeGate.java
//
// What differs: only the fluid ingredient. On Fabric, JEI's fluid ingredient type is
// FabricTypes.FLUID_STACK, whose ingredients are IJeiFluidIngredient rather than NeoForge's
// FluidStack. New ones are made through JEI's platform fluid helper (one bucket's worth, as on
// NeoForge), and an ingredient's fluid is read with the type's getBase. All recipe and item
// gating is identical.
package com.gatedjei.jei;

import com.gatedjei.Config;
import com.gatedjei.GatedJei;
import com.gatedjei.discovery.DiscoveryState;
import com.gatedjei.discovery.SubtypeKeys;
import com.gatedjei.recipe.RecipeInputResolver;
import com.gatedjei.recipe.SatisfactionRule;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.fabric.constants.FabricTypes;
import mezz.jei.api.fabric.ingredients.fluids.IJeiFluidIngredient;
import mezz.jei.api.helpers.IPlatformFluidHelper;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import mezz.jei.api.recipe.IRecipeManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The bridge between discovery state and JEI's runtime.
 *
 * <p>========================= JEI API SURFACE USED (please verify) =========================
 * Confirmed against the JEI 1.21.x source (commit d4ea796e) for the runtime entry points:
 *   - IJeiRuntime#getRecipeManager(), #getIngredientManager()                      [confirmed]
 * The following recipe-manager calls are correct for JEI 19.x but were not line-checked for
 * your exact build, so verify the signatures against the jei-1.21.1-*-api jar you depend on:
 *   - IRecipeManager#createRecipeCategoryLookup().includeHidden().get()  -> Stream<IRecipeCategory<?>>
 *   - IRecipeCategory#getRecipeType()                                    -> RecipeType<T>
 *   - IRecipeManager#createRecipeLookup(RecipeType<T>).includeHidden().get() -> Stream<T>
 *   - IRecipeManager#hideRecipes(RecipeType<T>, Collection<T>)
 *   - IRecipeManager#unhideRecipes(RecipeType<T>, Collection<T>)
 *   - IIngredientManager#removeIngredientsAtRuntime(IIngredientType<V>, Collection<V>)
 *   - IIngredientManager#addIngredientsAtRuntime(IIngredientType<V>, Collection<V>)
 * If a name differs, this is the only file you should need to touch.
 *
 * NOTE: runtime hide/unhide is a real-JEI feature. EMI's JEI-compat layer (TooManyRecipeViewers)
 * deliberately throws IllegalStateException for runtime registry edits — so this mod is a no-op /
 * may warn under EMI. Use actual JEI.
 * ========================================================================================
 */
public final class RecipeGate {
    public static final RecipeGate INSTANCE = new RecipeGate();

    /** One gated recipe: its JEI type, the recipe object, and the item sets needed to reveal it. */
    private static final class Gated {
        final RecipeType<?> type;
        final Object recipe;
        final List<Set<Item>> inputGroups;
        final Set<Item> outputItems;
        final boolean resolved;
        boolean visible; // current JEI visibility we believe is applied

        Gated(RecipeType<?> type, Object recipe, RecipeInputResolver.Resolved r) {
            this.type = type;
            this.recipe = recipe;
            this.inputGroups = r != null ? r.inputGroups() : List.of();
            this.outputItems = r != null ? r.outputItems() : Set.of();
            this.resolved = r != null;
        }
    }

    private IJeiRuntime runtime;
    private final List<Gated> all = new ArrayList<>();
    private final Map<Item, List<Gated>> byItem = new HashMap<>(); // reverse index: item -> recipes that reference it
    // Snapshot of every JEI item-list variant grouped by Item, captured before anything is hidden.
    // Needed because items like enchanted books / potions appear as many NBT variants under one Item;
    // on discovery we must re-add ALL of them, not just a blank new ItemStack(item).
    private final Map<Item, List<ItemStack>> itemVariants = new HashMap<>();
    // For granular mode: subtype-variant key -> its JEI list stack, so we can re-add a single variant.
    private final Map<String, ItemStack> variantByKey = new HashMap<>();
    // Complete fluid list captured before any removal, so reset can re-hide reliably (same reason as items).
    private final List<IJeiFluidIngredient> fluidSnapshot = new ArrayList<>();

    private RecipeGate() {}

    // ---- lifecycle ----

    public synchronized void onRuntimeAvailable(IJeiRuntime runtime) {
        this.runtime = runtime;
        buildIndex();
        applyFull();
    }

    public synchronized void onRuntimeUnavailable() {
        this.runtime = null;
        all.clear();
        byItem.clear();
        itemVariants.clear();
        variantByKey.clear();
        fluidSnapshot.clear();
    }

    // ---- index ----

    private void buildIndex() {
        all.clear();
        byItem.clear();
        IRecipeManager rm = runtime.getRecipeManager();

        long start = System.currentTimeMillis();
        List<IRecipeCategory<?>> categories = rm.createRecipeCategoryLookup().includeHidden().get().toList();
        for (IRecipeCategory<?> category : categories) {
            indexCategory(rm, category);
        }
        if (Config.LOG_STATS.get()) {
            long resolved = all.stream().filter(g -> g.resolved).count();
            GatedJei.LOGGER.info("Indexed {} recipes ({} with readable inputs) across {} categories in {} ms.",
                    all.size(), resolved, categories.size(), System.currentTimeMillis() - start);
        }
    }

    private <T> void indexCategory(IRecipeManager rm, IRecipeCategory<T> category) {
        RecipeType<T> type = category.getRecipeType();
        List<T> recipes = rm.createRecipeLookup(type).includeHidden().get().toList();
        for (T recipe : recipes) {
            RecipeInputResolver.Resolved resolved = RecipeInputResolver.resolve(recipe).orElse(null);
            Gated g = new Gated(type, recipe, resolved);
            all.add(g);
            // index by every item that can satisfy any input group, plus outputs (for output-gating)
            for (Set<Item> group : g.inputGroups) {
                for (Item item : group) {
                    byItem.computeIfAbsent(item, k -> new ArrayList<>()).add(g);
                }
            }
            for (Item item : g.outputItems) {
                byItem.computeIfAbsent(item, k -> new ArrayList<>()).add(g);
            }
        }
    }

    // ---- gating logic ----

    /**
     * Snapshot the current config toggles for the pure rule.
     *
     * <p>Read once per decision rather than captured, because {@code /gatedjei reveal} and config
     * reloads change these between calls.
     */
    private static SatisfactionRule.Options options() {
        return new SatisfactionRule.Options(
                Config.REVEAL_ALL.get(),
                Config.REQUIRE_OUTPUTS_DISCOVERED.get(),
                Config.UNRESOLVED_POLICY.get() == Config.UnresolvedPolicy.REVEAL);
    }

    /**
     * Should this recipe be visible right now, given config + discovery?
     *
     * <p>The decision itself lives in {@link SatisfactionRule}, which imports no Minecraft types so
     * that {@code src/pureTest} can exercise this exact logic without the game. This method is only
     * the adapter: it supplies the item-level discovery predicate and the config snapshot.
     */
    private boolean shouldBeVisible(Gated g) {
        DiscoveryState state = DiscoveryState.get();
        Predicate<Item> discovered = state::isDiscovered;
        return SatisfactionRule.shouldReveal(
                g.resolved, g.inputGroups, g.outputItems, discovered, options());
    }

    // ---- apply ----

    /** Full pass: hide everything that should be hidden, unhide everything that should be visible. */
    private void applyFull() {
        if (runtime == null) {
            return;
        }
        IRecipeManager rm = runtime.getRecipeManager();

        // group recipes by type so we can batch hide/unhide
        Map<RecipeType<?>, List<Object>> toHide = new IdentityHashMap<>();
        Map<RecipeType<?>, List<Object>> toShow = new IdentityHashMap<>();
        Set<Item> itemsToHideFromList = new HashSet<>();

        for (Gated g : all) {
            boolean visible = shouldBeVisible(g);
            g.visible = visible;
            (visible ? toShow : toHide)
                    .computeIfAbsent(g.type, k -> new ArrayList<>())
                    .add(g.recipe);

            if (!visible && Config.HIDE_UNDISCOVERED_ITEMS.get()) {
                collectUndiscoveredOutputs(g, itemsToHideFromList);
            }
        }

        try {
            toHide.forEach((type, recipes) -> hide(rm, type, recipes));
            toShow.forEach((type, recipes) -> unhide(rm, type, recipes));
        } catch (Throwable t) {
            GatedJei.LOGGER.warn("Failed to apply recipe gating (is a JEI compat layer like EMI/TMRV active?): {}",
                    t.toString());
        }

        if (Config.HIDE_UNDISCOVERED_ITEMS.get()) {
            applyItemListHiding();
        }

        if (Config.HIDE_UNDISCOVERED_FLUIDS.get()) {
            applyFluidListHiding();
        }

        if (Config.LOG_STATS.get()) {
            long shown = all.stream().filter(g -> g.visible).count();
            GatedJei.LOGGER.info("Gating applied: {} of {} recipes visible; {} items discovered.",
                    shown, all.size(), DiscoveryState.get().count());
        }
    }

    /** Incremental: only re-check recipes that reference one of the newly discovered items. */
    public synchronized void onNewlyDiscovered(Set<Item> newly) {
        if (runtime == null || Config.REVEAL_ALL.get()) {
            return;
        }

        // Reveal the discovered items in JEI's list FIRST, independent of recipes. Every discovered
        // item should appear — including ones that are in no recipe at all (trident, bottle o'
        // enchanting, etc.). This must happen before the no-candidates early return below.
        if (Config.HIDE_UNDISCOVERED_ITEMS.get()) {
            addItemsToList(newly);
        }

        IRecipeManager rm = runtime.getRecipeManager();

        // unique candidate recipes touched by the new items
        Set<Gated> candidates = new HashSet<>();
        for (Item item : newly) {
            List<Gated> list = byItem.get(item);
            if (list != null) {
                candidates.addAll(list);
            }
        }
        if (candidates.isEmpty()) {
            return; // no recipes to unhide; the item list was already updated above
        }

        Map<RecipeType<?>, List<Object>> toShow = new IdentityHashMap<>();
        for (Gated g : candidates) {
            if (g.visible) {
                continue; // already shown
            }
            if (shouldBeVisible(g)) {
                g.visible = true;
                toShow.computeIfAbsent(g.type, k -> new ArrayList<>()).add(g.recipe);
            }
        }

        try {
            toShow.forEach((type, recipes) -> unhide(rm, type, recipes));
        } catch (Throwable t) {
            GatedJei.LOGGER.warn("Failed to unhide newly unlocked recipes: {}", t.toString());
        }
    }

    /** Re-apply from scratch (used by /gatedjei reveal & config changes). */
    public synchronized void reapply() {
        if (runtime != null) {
            applyFull();
        }
    }

    public synchronized int totalRecipes() {
        return all.size();
    }

    public synchronized long visibleRecipes() {
        return all.stream().filter(g -> g.visible).count();
    }

    // ---- typed JEI calls (the generics dance) ----

    @SuppressWarnings("unchecked")
    private <T> void hide(IRecipeManager rm, RecipeType<?> type, List<Object> recipes) {
        // recipes were obtained from createRecipeLookup(type), so they are genuinely T.
        rm.hideRecipes((RecipeType<T>) type, (List<T>) (List<?>) recipes);
    }

    @SuppressWarnings("unchecked")
    private <T> void unhide(IRecipeManager rm, RecipeType<?> type, List<Object> recipes) {
        rm.unhideRecipes((RecipeType<T>) type, (List<T>) (List<?>) recipes);
    }

    // ---- optional: hide items from JEI's ingredient list ----

    private void collectUndiscoveredOutputs(Gated g, Set<Item> out) {
        DiscoveryState state = DiscoveryState.get();
        for (Item item : g.outputItems) {
            if (!state.isDiscovered(item)) {
                out.add(item);
            }
        }
    }

    private void applyItemListHiding() {
        // Hide every item in the registry that hasn't been discovered.
        // TODO(verify): removeIngredientsAtRuntime signature on your JEI build.
        if (runtime == null) {
            return;
        }
        IIngredientManager im = runtime.getIngredientManager();
        DiscoveryState state = DiscoveryState.get();
        boolean granular = Config.GRANULAR_SUBTYPE_DISCOVERY.get();

        // Capture the complete variant map the first time (the list is still whole here, before any
        // removal). We hide from THIS snapshot, not from getAllIngredients() — items removed and then
        // re-added at runtime aren't reliably returned by getAllIngredients(), which is what left
        // previously-discovered items (esp. non-crafted ones) visible after /gatedjei reset.
        if (itemVariants.isEmpty()) {
            for (ItemStack stack : im.getAllIngredients(VanillaTypes.ITEM_STACK)) {
                itemVariants.computeIfAbsent(stack.getItem(), k -> new ArrayList<>()).add(stack);
                if (SubtypeKeys.isSubtypeVariant(stack)) {
                    variantByKey.putIfAbsent(SubtypeKeys.variantKey(stack), stack);
                }
            }
        }

        List<ItemStack> hide = new ArrayList<>();
        for (List<ItemStack> variants : itemVariants.values()) {
            for (ItemStack stack : variants) {
                boolean subtype = SubtypeKeys.isSubtypeVariant(stack);
                boolean discovered = (granular && subtype)
                        ? state.isVariantDiscovered(SubtypeKeys.variantKey(stack))
                        : state.isDiscovered(stack.getItem());
                if (!discovered) {
                    hide.add(stack);
                }
            }
        }
        if (!hide.isEmpty()) {
            try {
                im.removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, hide);
            } catch (Throwable t) {
                GatedJei.LOGGER.warn("hideUndiscoveredItems failed: {}", t.toString());
            }
        }
    }

    private void addItemsToList(Set<Item> newly) {
        if (runtime == null) {
            return;
        }
        boolean granular = Config.GRANULAR_SUBTYPE_DISCOVERY.get();
        IIngredientManager im = runtime.getIngredientManager();
        List<ItemStack> add = new ArrayList<>();
        for (Item item : newly) {
            List<ItemStack> variants = itemVariants.get(item);
            if (variants == null || variants.isEmpty()) {
                add.add(new ItemStack(item)); // not in snapshot: fall back to base stack
                continue;
            }
            for (ItemStack v : variants) {
                // In granular mode, subtype variants (specific enchantments/potions) are revealed
                // one at a time via onNewlyDiscoveredVariants, not blanket-added with their item.
                if (granular && SubtypeKeys.isSubtypeVariant(v)) {
                    continue;
                }
                add.add(v);
            }
        }
        if (add.isEmpty()) {
            return;
        }
        try {
            // TODO(verify): addIngredientsAtRuntime signature on your JEI build.
            im.addIngredientsAtRuntime(VanillaTypes.ITEM_STACK, add);
        } catch (Throwable t) {
            GatedJei.LOGGER.warn("re-adding discovered items to list failed: {}", t.toString());
        }
    }

    /** Granular mode: reveal individual subtype variants (one enchanted book / potion) as discovered. */
    public synchronized void onNewlyDiscoveredVariants(Set<String> newlyKeys) {
        if (runtime == null || Config.REVEAL_ALL.get()
                || !Config.HIDE_UNDISCOVERED_ITEMS.get()
                || !Config.GRANULAR_SUBTYPE_DISCOVERY.get()) {
            return;
        }
        IIngredientManager im = runtime.getIngredientManager();
        List<ItemStack> add = new ArrayList<>();
        for (String key : newlyKeys) {
            ItemStack v = variantByKey.get(key);
            if (v != null) {
                add.add(v);
            }
        }
        if (add.isEmpty()) {
            return;
        }
        try {
            im.addIngredientsAtRuntime(VanillaTypes.ITEM_STACK, add);
        } catch (Throwable t) {
            GatedJei.LOGGER.warn("re-adding discovered variant to list failed: {}", t.toString());
        }
    }

    // ---- fluids: hide undiscovered fluids from JEI's fluid list ----

    /** Incremental: re-add fluids to JEI's list as they're discovered (wading / buckets). */
    public synchronized void onNewlyDiscoveredFluids(Set<Fluid> newly) {
        if (runtime == null || !Config.HIDE_UNDISCOVERED_FLUIDS.get()) {
            return;
        }
        IIngredientManager im = runtime.getIngredientManager();
        List<IJeiFluidIngredient> add = new ArrayList<>();
        try {
            IPlatformFluidHelper<IJeiFluidIngredient> fluids = fluidHelper();
            for (Fluid fluid : newly) {
                add.add(fluids.create(BuiltInRegistries.FLUID.wrapAsHolder(fluid), fluids.bucketVolume()));
            }
            im.addIngredientsAtRuntime(FabricTypes.FLUID_STACK, add);
        } catch (Throwable t) {
            GatedJei.LOGGER.warn("re-adding discovered fluids to list failed: {}", t.toString());
        }
    }

    private void applyFluidListHiding() {
        if (runtime == null) {
            return;
        }
        IIngredientManager im = runtime.getIngredientManager();
        DiscoveryState state = DiscoveryState.get();
        // Capture the full fluid list once, then hide from the snapshot (not getAllIngredients) so a
        // fluid that was discovered and re-added at runtime still gets re-hidden on reset.
        if (fluidSnapshot.isEmpty()) {
            for (IJeiFluidIngredient stack : im.getAllIngredients(FabricTypes.FLUID_STACK)) {
                fluidSnapshot.add(stack);
            }
        }
        List<IJeiFluidIngredient> hide = new ArrayList<>();
        for (IJeiFluidIngredient stack : fluidSnapshot) {
            if (!state.isDiscovered(FabricTypes.FLUID_STACK.getBase(stack))) {
                hide.add(stack);
            }
        }
        if (!hide.isEmpty()) {
            try {
                im.removeIngredientsAtRuntime(FabricTypes.FLUID_STACK, hide);
            } catch (Throwable t) {
                GatedJei.LOGGER.warn("hideUndiscoveredFluids failed: {}", t.toString());
            }
        }
    }

    /**
     * JEI's fluid helper for this platform. On Fabric it makes {@link IJeiFluidIngredient}, the
     * ingredient class of {@link FabricTypes#FLUID_STACK}; the API only types it as a wildcard.
     */
    @SuppressWarnings("unchecked")
    private IPlatformFluidHelper<IJeiFluidIngredient> fluidHelper() {
        return (IPlatformFluidHelper<IJeiFluidIngredient>) runtime.getJeiHelpers().getPlatformFluidHelper();
    }
}
