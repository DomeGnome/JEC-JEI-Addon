// FABRIC REPLACEMENT for ../src/main/java/com/gatedjei/Config.java
//
// What differs: NeoForge's ModConfigSpec does not exist on Fabric, so this file carries its own
// small config system with the SAME public surface (the same fields, enums, get()/set() and the
// orDefault overloads), so that every shared class compiles against it unchanged. The settings,
// their defaults, ranges and comments are kept identical to the NeoForge file, and so is the
// file: config/gatedjei-client.toml, in the same TOML layout NeoForge writes.
//
// Reloading: NeoForge watches the file and fires ModConfigEvent.Reloading. Here the file's
// timestamp is polled from the client tick (every 2s) and the reload listeners run on the
// client thread.
package com.gatedjei;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * Client config. All of the toggles requested in the spec live here.
 */
public final class Config {
    public enum DiscoveryScope {
        /** Discovery is tracked separately for each save / server connection. */
        PER_SAVE,
        /** A single discovery set shared across every world on this client. */
        GLOBAL
    }

    public enum UnresolvedPolicy {
        /** Recipes whose inputs we cannot read (custom modded categories) stay visible. */
        REVEAL,
        /** Such recipes stay hidden forever. Stricter, but can permanently hide modded content. */
        HIDE
    }

    /** How our own (fallback) "new comprehension" notice is drawn. */
    public enum NotificationStyle {
        /** A vanilla toast in the top-right corner: item icon, title, one line of text. */
        TOAST,
        /** A single line above the hotbar. Cheapest and quietest; no icon. */
        ACTION_BAR,
        /** A chat line, which stays in the log and can be scrolled back to. */
        CHAT
    }

    /** Same file name the NeoForge build uses, so a config can be carried between the two. */
    public static final String FILE_NAME = "gatedjei-client.toml";

    // Declared before the static block below, which fills them while defining the settings.
    private static final List<Section> SECTIONS = new ArrayList<>();
    private static final List<Runnable> RELOAD_LISTENERS = new CopyOnWriteArrayList<>();

    public static final BooleanValue REQUIRE_OUTPUTS_DISCOVERED;
    public static final BooleanValue HIDE_UNDISCOVERED_ITEMS;
    public static final BooleanValue HIDE_UNDISCOVERED_FLUIDS;
    public static final BooleanValue GRANULAR_SUBTYPE_DISCOVERY;
    public static final BooleanValue REVEAL_ALL;
    public static final EnumValue<UnresolvedPolicy> UNRESOLVED_POLICY;
    public static final EnumValue<DiscoveryScope> DISCOVERY_SCOPE;
    public static final IntValue SWEEP_INTERVAL_TICKS;
    public static final BooleanValue DISCOVER_FLUIDS_BY_BUCKET;
    public static final BooleanValue DISCOVER_BASE_CONTAINER;
    public static final BooleanValue LOG_STATS;

    public static final BooleanValue DECORATE_EXTERNAL_PICKUP_DISPLAYS;
    public static final BooleanValue DECORATE_PICKUP_NOTIFIER;
    public static final BooleanValue DECORATE_LOOT_JOURNAL;
    public static final BooleanValue NOTIFY_ALONGSIDE_EXTERNAL_DISPLAYS;
    public static final ConfigValue<String> NOVELTY_GLYPH;
    public static final IntValue NOVELTY_COLOR;

    public static final BooleanValue NOTIFY_ON_NEW_COMPREHENSION;
    public static final EnumValue<NotificationStyle> NOTIFICATION_STYLE;
    public static final IntValue NOTIFICATION_COALESCE_TICKS;
    public static final IntValue NOTIFICATION_MIN_INTERVAL_TICKS;
    public static final IntValue NOTIFICATION_BULK_THRESHOLD;
    public static final IntValue NOTIFICATION_MAX_ICONS;
    public static final IntValue NOTIFICATION_JOIN_QUIET_TICKS;

    static {
        Builder b = new Builder();

        b.comment("JEI Gated Discovery settings").push("gating");

        REQUIRE_OUTPUTS_DISCOVERED = b
                .comment("If true, a recipe's OUTPUT item(s) must also be discovered before the recipe is shown.",
                         "Default false: you can see a recipe as soon as you have all of its inputs.")
                .define("requireOutputsDiscovered", false);

        HIDE_UNDISCOVERED_ITEMS = b
                .comment("If true, also remove undiscovered items from JEI's item list (not just their recipes).",
                         "Default true: the item list starts empty and fills in as you discover items.")
                .define("hideUndiscoveredItems", true);

        HIDE_UNDISCOVERED_FLUIDS = b
                .comment("If true, hide undiscovered FLUIDS (water, lava, modded fluids) from JEI's fluid list.",
                         "Fluids are a separate JEI ingredient type, so this is needed on top of hideUndiscoveredItems.",
                         "Fluids are discovered by wading in them or holding a bucket of them (see [discovery]).")
                .define("hideUndiscoveredFluids", true);

        GRANULAR_SUBTYPE_DISCOVERY = b
                .comment("If true, items with NBT variants (enchanted books, potions, tipped arrows) are gated",
                         "per-variant instead of per-item. Discovering a Sharpness book reveals only the Sharpness",
                         "book (plus the plain book); discovering a Night Vision potion reveals only that potion.",
                         "If false, discovering any one variant reveals all of them.",
                         "Only affects JEI's item list; requires hideUndiscoveredItems = true to have any effect.")
                .define("granularSubtypeDiscovery", true);

        REVEAL_ALL = b
                .comment("DEBUG: if true, nothing is hidden. Use to confirm JEI integration / disable gating fast.")
                .define("revealAll", false);

        UNRESOLVED_POLICY = b
                .comment("What to do with recipes whose inputs cannot be read (custom modded JEI categories that",
                         "do not use vanilla-style ingredients). REVEAL keeps them visible; HIDE keeps them hidden.",
                         "Default HIDE: unreadable recipes stay gated, consistent with everything else being hidden.")
                .defineEnum("unresolvedRecipePolicy", UnresolvedPolicy.HIDE);

        b.pop();
        b.comment("Discovery tracking").push("discovery");

        DISCOVERY_SCOPE = b
                .comment("PER_SAVE: each save / server has its own discovery set (recommended, matches vanilla feel).",
                         "GLOBAL: one discovery set shared across all worlds on this client.")
                .defineEnum("discoveryScope", DiscoveryScope.PER_SAVE);

        SWEEP_INTERVAL_TICKS = b
                .comment("FALLBACK ONLY. Discovery is event-driven: items are observed as they enter your",
                         "inventory, so there is normally no periodic scanning at all.",
                         "If the mod detects that its hooks never fired (a loader update or an",
                         "incompatible mod suppressed them) it logs a warning and falls back to sweeping",
                         "the inventory this often, in client ticks (20 = 1s). Set 0 to disable the",
                         "fallback entirely and accept that discovery stops working in that case.")
                .defineInRange("fallbackSweepIntervalTicks", 100, 0, 1200);

        DISCOVER_FLUIDS_BY_BUCKET = b
                .comment("Discover a fluid by holding a bucket (or other fluid container) of it",
                         "(e.g. a lava bucket in your inventory learns lava).",
                         "This is the ONLY way fluids are discovered. Wading through a fluid deliberately",
                         "teaches nothing: handling a fluid is what demonstrates comprehension of it.",
                         "Note that a modded fluid obtainable only inside machines, with no container item,",
                         "can therefore never be discovered -- set hideUndiscoveredFluids = false if a pack",
                         "you play has such fluids and you would rather see them all.")
                .define("discoverFluidsByBucket", true);

        DISCOVER_BASE_CONTAINER = b
                .comment("When you comprehend a 'filled' subtype item, also discover the empty/base item it's",
                         "built on — since you're literally holding both. Covers:",
                         "  filled bucket -> bucket, enchanted book -> book, potion -> glass bottle,",
                         "  tipped arrow -> arrow, soup -> bowl.",
                         "Set false to learn only the filled item itself.")
                .define("discoverBaseContainer", true);

        LOG_STATS = b
                .comment("Log discovery/recipe-gating stats to the log (also available via /gatedjei stats).")
                .define("logStats", false);

        b.pop();
        b.comment("Our own \"you comprehended something new\" notification.",
                  "",
                  "This is a FALLBACK. It is off by default and is meant for players who run no",
                  "pickup-notification mod at all. If you have one installed, leave this off and let",
                  "that mod mark new items instead.",
                  "",
                  "None of these settings can change WHAT gets discovered -- only whether you are told.")
                .push("notifications");

        NOTIFY_ON_NEW_COMPREHENSION = b
                .comment("Master switch. If true, show a notice when you comprehend something you had never",
                         "comprehended before. Ordinary pickups of items you already know show nothing.")
                .define("notifyOnNewComprehension", false);

        NOTIFICATION_STYLE = b
                .comment("How the notice is drawn:",
                         "  TOAST      - a vanilla toast top-right, with the item's icon. At most one of ours",
                         "               exists at a time; a burst folds into it instead of queueing.",
                         "  ACTION_BAR - one line above the hotbar. No icon, but never covers anything.",
                         "  CHAT       - a chat line, so it stays in the log.")
                .defineEnum("notificationStyle", NotificationStyle.TOAST);

        NOTIFICATION_COALESCE_TICKS = b
                .comment("Wait this many ticks (20 = 1s) of no new comprehension before showing the notice, so",
                         "one burst becomes one notice. A stack landing across several slots, emptying a",
                         "shulker box, and a cascade of unlocks all arrive as separate deltas.",
                         "0 shows a notice the very next tick.")
                .defineInRange("notificationCoalesceTicks", 20, 0, 200);

        NOTIFICATION_MIN_INTERVAL_TICKS = b
                .comment("Minimum gap between two notices, in ticks. Anything comprehended during the gap is",
                         "held back and folded into the next notice rather than dropped. 0 disables the limit.")
                .defineInRange("notificationMinIntervalTicks", 100, 0, 1200);

        NOTIFICATION_BULK_THRESHOLD = b
                .comment("A single notice covering this many items or more is treated as a sweep rather than",
                         "news, and is dropped entirely -- '+1300 new items' tells you nothing. Reached by",
                         "/gatedjei discoverall, by installing the mod into an established save, or by another",
                         "mod filling your inventory in one go. Set 0 to always notify, however large.")
                .defineInRange("notificationBulkThreshold", 32, 0, 4096);

        NOTIFICATION_MAX_ICONS = b
                .comment("How many item icons one notice cycles through. The count it reports is still exact.")
                .defineInRange("notificationMaxIcons", 6, 1, 9);

        NOTIFICATION_JOIN_QUIET_TICKS = b
                .comment("Stay silent for this many ticks after joining a world. The join sweep re-derives",
                         "discovery from an inventory you have been carrying all along, which is bookkeeping,",
                         "not discovery. Set 0 to be told about the join sweep too.")
                .defineInRange("notificationJoinQuietTicks", 100, 0, 1200);

        b.pop();
        b.comment("Integration with pick-up notification mods.",
                  "",
                  "These mods announce 'you picked up 3 dirt'. This mod knows something different and",
                  "much rarer: 'this is the first dirt you have ever held'. Rather than add a second",
                  "notification saying nearly the same thing, we mark THEIR row when the item is a",
                  "first-ever sighting. All of this does nothing at all unless the mod in question is",
                  "installed, and discovery itself never depends on any of it.").push("compat");

        DECORATE_EXTERNAL_PICKUP_DISPLAYS = b
                .comment("Master switch for all pick-up-display integrations. Set false to leave every",
                         "supported mod's display exactly as it ships.")
                .define("decorateExternalPickupDisplays", true);

        DECORATE_PICKUP_NOTIFIER = b
                .comment("Mark newly comprehended items in Pick Up Notifier's display (mod id 'pickupnotifier').",
                         "On by default: the hook is one method on a class whose 1.21.1 build has not changed",
                         "functionally since April 2025, and if it ever stops matching you lose the marker,",
                         "not the game.",
                         "Note that Pick Up Notifier only shows GROUND pickups, so a first-ever sighting that",
                         "arrives by crafting, a chest, a trade or /give has no row there to mark.")
                .define("decoratePickupNotifier", true);

        DECORATE_LOOT_JOURNAL = b
                .comment("Mark newly comprehended items in Loot Journal's display (mod id 'loot_journal').",
                         "OFF by default, on purpose. Loot Journal has no API, and its maintainer has stated",
                         "that the internals this has to use are not API, are not recommended, and will be",
                         "removed in a planned Kotlin migration that will introduce a real API instead.",
                         "Turning this on is fine today and will stop working at some announced point.")
                .define("decorateLootJournal", false);

        NOTIFY_ALONGSIDE_EXTERNAL_DISPLAYS = b
                .comment("Whether OUR notification (see [notifications]) still fires when a supported pickup",
                         "display is installed and being decorated.",
                         "Default false: the same first-ever sighting is announced once, not twice. The other",
                         "mod's row carries the marker and ours stays quiet. Set true if you want both.",
                         "Has no effect unless you have also turned our notification on, which is off by default.")
                .define("notifyAlongsideExternalDisplays", false);

        NOVELTY_GLYPH = b
                .comment("Prefixed to the item name in a decorated row. Set to an empty string for colour only.",
                         "Must be a character your font has; the default is in Minecraft's default font.")
                .define("noveltyGlyph", "✦");

        NOVELTY_COLOR = b
                .comment("Colour of the marker, as a decimal RGB value (0xRRGGBB written in decimal).",
                         "Default 5636095 = 0x55FFFF, cyan: distinct from every vanilla rarity colour.",
                         "The item's own name keeps its own colour if it specifies one, so rarity still reads.")
                .defineInRange("noveltyColor", 0x55FFFF, 0x000000, 0xFFFFFF);

        b.pop();
    }

    /**
     * Read a toggle that may be consulted before the config has loaded.
     *
     * <p>Kept for parity with the NeoForge build, whose {@code ConfigValue#get} throws
     * {@code IllegalStateException} until its spec is loaded. Here a value always holds its default
     * until the file is read, so {@code get()} never throws and these simply return it; the
     * fallback is still honoured should a value ever be unavailable.
     */
    public static boolean orDefault(BooleanValue value, boolean fallback) {
        try {
            return value.get();
        } catch (IllegalStateException notLoadedYet) {
            return fallback;
        }
    }

    /** @see #orDefault(BooleanValue, boolean) */
    public static int orDefault(IntValue value, int fallback) {
        try {
            return value.get();
        } catch (IllegalStateException notLoadedYet) {
            return fallback;
        }
    }

    /**
     * @see #orDefault(BooleanValue, boolean)
     *
     * <p>The catch-all for value types with no dedicated subclass (notably {@code String}). The more
     * specific overloads above still win for the types they name, so existing call sites are
     * unaffected.
     */
    public static <T> T orDefault(ConfigValue<T> value, T fallback) {
        try {
            return value.get();
        } catch (IllegalStateException notLoadedYet) {
            return fallback;
        }
    }

    /** @see #orDefault(BooleanValue, boolean) */
    public static <T extends Enum<T>> T orDefault(EnumValue<T> value, T fallback) {
        try {
            return value.get();
        } catch (IllegalStateException notLoadedYet) {
            return fallback;
        }
    }

    // =========================================================================================
    // The config system itself. Everything below is Fabric-only.
    // =========================================================================================

    /** How often the file's timestamp is checked, in client ticks. */
    private static final int POLL_INTERVAL_TICKS = 40;

    private static volatile Path file;
    private static FileStamp loadedStamp;
    private static int pollCounter;

    /**
     * Read {@code config/gatedjei-client.toml}, creating or completing it as needed. Called once
     * from the client initializer.
     */
    public static synchronized void load() {
        file = FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
        readFile(file, true);
    }

    /** Run {@code listener} on the client thread whenever the file is changed on disk and re-read. */
    public static void addReloadListener(Runnable listener) {
        RELOAD_LISTENERS.add(Objects.requireNonNull(listener));
    }

    /**
     * Called every client tick. Every {@link #POLL_INTERVAL_TICKS} ticks, re-reads the file if it
     * changed since it was last read or written, then notifies the reload listeners.
     */
    public static void tick() {
        if (++pollCounter < POLL_INTERVAL_TICKS) {
            return;
        }
        pollCounter = 0;
        Path path = file;
        if (path == null) {
            return;
        }
        boolean reloaded;
        synchronized (Config.class) {
            FileStamp now = FileStamp.of(path);
            if (now == null || now.equals(loadedStamp)) {
                return;
            }
            reloaded = readFile(path, false);
        }
        if (reloaded) {
            GatedJei.LOGGER.info("Reloaded {} after it changed on disk.", FILE_NAME);
            for (Runnable listener : RELOAD_LISTENERS) {
                try {
                    listener.run();
                } catch (Throwable t) {
                    GatedJei.LOGGER.warn("Config reload listener failed: {}", t.toString());
                }
            }
        }
    }

    /**
     * Read the file into the values, then rewrite it if it was missing or anything in it had to be
     * corrected (missing keys, wrong types, out-of-range numbers).
     *
     * @return false if the file could not be read at all (the current values are kept)
     */
    private static boolean readFile(Path path, boolean createIfMissing) {
        Map<String, Object> raw = Map.of();
        boolean exists = Files.isRegularFile(path);
        if (exists) {
            try {
                raw = Toml.parse(Files.readString(path, StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {
                GatedJei.LOGGER.warn("Could not read {} ({}); keeping the current settings.", path, e.toString());
                loadedStamp = FileStamp.of(path); // do not retry the same broken file every poll
                return false;
            }
        } else if (!createIfMissing) {
            return false; // deleted while running: keep what we have, recreate on next launch
        }

        boolean needsRewrite = !exists;
        for (Section section : SECTIONS) {
            for (ConfigValue<?> value : section.values) {
                needsRewrite |= value.readFrom(raw);
            }
        }
        if (needsRewrite) {
            write(path);
        }
        loadedStamp = FileStamp.of(path);
        return true;
    }

    /** Write every setting, with its comment, in the layout NeoForge's TOML writer uses. */
    private static void write(Path path) {
        StringBuilder out = new StringBuilder();
        for (Section section : SECTIONS) {
            if (out.length() > 0) {
                out.append('\n');
            }
            for (String line : section.comment) {
                out.append('#').append(line).append('\n');
            }
            out.append('[').append(section.name).append("]\n");
            for (ConfigValue<?> value : section.values) {
                for (String line : value.comment) {
                    out.append("\t#").append(line).append('\n');
                }
                for (String line : value.describeConstraint()) {
                    out.append("\t#").append(line).append('\n');
                }
                out.append('\t').append(value.key).append(" = ").append(value.formatCurrent()).append("\n\n");
            }
        }
        try {
            Files.createDirectories(path.getParent());
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(tmp, out.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            GatedJei.LOGGER.warn("Could not write {}: {}", path, e.toString());
        }
    }

    // ---- value types: the same shape as ModConfigSpec's, so shared code reads them the same way ----

    /** One setting. {@link #get()} never throws: a value holds its default until the file is read. */
    public abstract static class ConfigValue<T> implements Supplier<T> {
        private final String section;
        private final String key;
        private final List<String> comment;
        private final T defaultValue;
        private volatile T value;

        ConfigValue(String section, String key, List<String> comment, T defaultValue) {
            this.section = section;
            this.key = key;
            this.comment = comment;
            this.defaultValue = Objects.requireNonNull(defaultValue);
            this.value = defaultValue;
        }

        @Override
        public T get() {
            return value;
        }

        /**
         * Change the value in memory, as NeoForge's {@code set} does: the file is not rewritten, so
         * the change lasts until the game closes or the file is edited.
         */
        public void set(T newValue) {
            value = Objects.requireNonNull(newValue);
        }

        public T getDefault() {
            return defaultValue;
        }

        /** {@code section.key}, as written in the file. */
        public String getPath() {
            return section + "." + key;
        }

        /**
         * Take this setting's value from a parsed file.
         *
         * @return true if the file needs rewriting because the value was missing or had to be corrected
         */
        final boolean readFrom(Map<String, Object> raw) {
            Object found = raw.get(getPath());
            if (found == null) {
                value = defaultValue;
                return true;
            }
            Read<T> read = coerce(found);
            if (read == null) {
                GatedJei.LOGGER.warn("{}: '{}' is not a valid value for {}; using the default, {}.",
                        FILE_NAME, found, getPath(), format(defaultValue));
                value = defaultValue;
                return true;
            }
            if (read.corrected()) {
                GatedJei.LOGGER.warn("{}: {} = {} is out of range; using {}.",
                        FILE_NAME, getPath(), found, format(read.value()));
            }
            value = read.value();
            return read.corrected();
        }

        /** @return the value to use, or null if {@code raw} is not usable for this setting at all */
        abstract Read<T> coerce(Object raw);

        abstract String format(T v);

        final String formatCurrent() {
            return format(value);
        }

        List<String> describeConstraint() {
            return List.of();
        }
    }

    record Read<T>(T value, boolean corrected) {}

    public static final class BooleanValue extends ConfigValue<Boolean> {
        BooleanValue(String section, String key, List<String> comment, boolean defaultValue) {
            super(section, key, comment, defaultValue);
        }

        @Override
        Read<Boolean> coerce(Object raw) {
            return raw instanceof Boolean b ? new Read<>(b, false) : null;
        }

        @Override
        String format(Boolean v) {
            return v.toString();
        }
    }

    public static final class IntValue extends ConfigValue<Integer> {
        private final int min;
        private final int max;

        IntValue(String section, String key, List<String> comment, int defaultValue, int min, int max) {
            super(section, key, comment, defaultValue);
            this.min = min;
            this.max = max;
        }

        @Override
        Read<Integer> coerce(Object raw) {
            if (!(raw instanceof Long number)) {
                return null;
            }
            long clamped = Math.max(min, Math.min(max, number));
            return new Read<>((int) clamped, clamped != number);
        }

        @Override
        String format(Integer v) {
            return v.toString();
        }

        @Override
        List<String> describeConstraint() {
            return List.of("Range: " + min + " ~ " + max);
        }
    }

    public static final class EnumValue<E extends Enum<E>> extends ConfigValue<E> {
        private final Class<E> type;

        EnumValue(String section, String key, List<String> comment, E defaultValue) {
            super(section, key, comment, defaultValue);
            this.type = defaultValue.getDeclaringClass();
        }

        @Override
        Read<E> coerce(Object raw) {
            if (!(raw instanceof String name)) {
                return null;
            }
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equalsIgnoreCase(name.trim())) {
                    return new Read<>(constant, false);
                }
            }
            return null;
        }

        @Override
        String format(E v) {
            return Toml.quote(v.name());
        }

        @Override
        List<String> describeConstraint() {
            StringBuilder allowed = new StringBuilder("Allowed Values: ");
            E[] constants = type.getEnumConstants();
            for (int i = 0; i < constants.length; i++) {
                allowed.append(i == 0 ? "" : ", ").append(constants[i].name());
            }
            return List.of(allowed.toString());
        }
    }

    public static final class StringValue extends ConfigValue<String> {
        StringValue(String section, String key, List<String> comment, String defaultValue) {
            super(section, key, comment, defaultValue);
        }

        @Override
        Read<String> coerce(Object raw) {
            return raw instanceof String s ? new Read<>(s, false) : null;
        }

        @Override
        String format(String v) {
            return Toml.quote(v);
        }
    }

    // ---- definition builder, shaped like ModConfigSpec.Builder so the definitions read the same ----

    private record Section(String name, List<String> comment, List<ConfigValue<?>> values) {}

    private static final class Builder {
        private List<String> pendingComment = List.of();
        private Section current;

        Builder comment(String... lines) {
            pendingComment = List.copyOf(Arrays.asList(lines));
            return this;
        }

        Builder push(String name) {
            current = new Section(name, takeComment(), new ArrayList<>());
            SECTIONS.add(current);
            return this;
        }

        Builder pop() {
            current = null;
            return this;
        }

        BooleanValue define(String key, boolean defaultValue) {
            return add(new BooleanValue(section(), key, takeComment(), defaultValue));
        }

        ConfigValue<String> define(String key, String defaultValue) {
            return add(new StringValue(section(), key, takeComment(), defaultValue));
        }

        IntValue defineInRange(String key, int defaultValue, int min, int max) {
            return add(new IntValue(section(), key, takeComment(), defaultValue, min, max));
        }

        <E extends Enum<E>> EnumValue<E> defineEnum(String key, E defaultValue) {
            return add(new EnumValue<>(section(), key, takeComment(), defaultValue));
        }

        private String section() {
            if (current == null) {
                throw new IllegalStateException("define() outside push()/pop()");
            }
            return current.name;
        }

        private List<String> takeComment() {
            List<String> comment = pendingComment;
            pendingComment = List.of();
            return comment;
        }

        private <V extends ConfigValue<?>> V add(V value) {
            current.values.add(value);
            return value;
        }
    }

    /** Last-modified time and size: enough to notice an edit without reading the file. */
    private record FileStamp(long modified, long size) {
        static FileStamp of(Path path) {
            try {
                return new FileStamp(Files.getLastModifiedTime(path).toMillis(), Files.size(path));
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
    }

    /**
     * The subset of TOML this file uses: {@code [section]} tables and {@code key = value} lines with
     * boolean, integer and string values, plus comments. Anything else is reported as an error for
     * that line and skipped, which leaves the affected setting at its default.
     */
    static final class Toml {
        private Toml() {}

        /** @return {@code "section.key" -> Boolean | Long | String} */
        static Map<String, Object> parse(String text) {
            Map<String, Object> out = new LinkedHashMap<>();
            String section = "";
            String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].strip();
                if (i == 0 && line.startsWith("\uFEFF")) { // a byte-order mark some editors add
                    line = line.substring(1).strip();
                }
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                try {
                    if (line.startsWith("[")) {
                        int close = line.indexOf(']');
                        if (close < 0 || line.startsWith("[[")) {
                            throw new IllegalArgumentException("unsupported table header");
                        }
                        section = unquoteKey(line.substring(1, close).strip());
                        continue;
                    }
                    int eq = line.indexOf('=');
                    if (eq <= 0) {
                        throw new IllegalArgumentException("expected key = value");
                    }
                    String key = unquoteKey(line.substring(0, eq).strip());
                    Object value = parseValue(line.substring(eq + 1).strip());
                    out.put(section.isEmpty() ? key : section + "." + key, value);
                } catch (RuntimeException e) {
                    GatedJei.LOGGER.warn("{} line {}: {} -- skipped.", FILE_NAME, i + 1, e.getMessage());
                }
            }
            return out;
        }

        private static String unquoteKey(String key) {
            if (key.length() >= 2 && (key.charAt(0) == '"' || key.charAt(0) == '\'')
                    && key.charAt(key.length() - 1) == key.charAt(0)) {
                return key.substring(1, key.length() - 1);
            }
            return key;
        }

        static Object parseValue(String text) {
            if (text.startsWith("\"")) {
                return parseBasicString(text);
            }
            if (text.startsWith("'")) {
                int close = text.indexOf('\'', 1);
                if (close < 0) {
                    throw new IllegalArgumentException("unterminated string");
                }
                requireOnlyComment(text.substring(close + 1));
                return text.substring(1, close);
            }
            int hash = text.indexOf('#');
            String bare = (hash >= 0 ? text.substring(0, hash) : text).strip();
            if (bare.equals("true")) {
                return Boolean.TRUE;
            }
            if (bare.equals("false")) {
                return Boolean.FALSE;
            }
            String digits = bare.replace("_", "");
            try {
                if (digits.startsWith("0x") || digits.startsWith("0X")) {
                    return Long.parseLong(digits.substring(2), 16);
                }
                if (digits.startsWith("+")) {
                    digits = digits.substring(1);
                }
                return Long.parseLong(digits);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("unrecognised value '" + bare + "'");
            }
        }

        private static String parseBasicString(String text) {
            StringBuilder out = new StringBuilder();
            int i = 1;
            while (i < text.length()) {
                char c = text.charAt(i);
                if (c == '"') {
                    requireOnlyComment(text.substring(i + 1));
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    i++;
                    continue;
                }
                if (i + 1 >= text.length()) {
                    break;
                }
                char e = text.charAt(i + 1);
                switch (e) {
                    case 'b' -> out.append('\b');
                    case 't' -> out.append('\t');
                    case 'n' -> out.append('\n');
                    case 'f' -> out.append('\f');
                    case 'r' -> out.append('\r');
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    case 'u', 'U' -> {
                        int len = e == 'u' ? 4 : 8;
                        if (i + 2 + len > text.length()) {
                            throw new IllegalArgumentException("truncated \\" + e + " escape");
                        }
                        out.appendCodePoint(Integer.parseInt(text.substring(i + 2, i + 2 + len), 16));
                        i += len;
                    }
                    default -> throw new IllegalArgumentException("unknown escape \\" + e);
                }
                i += 2;
            }
            throw new IllegalArgumentException("unterminated string");
        }

        private static void requireOnlyComment(String rest) {
            String trimmed = rest.strip();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                throw new IllegalArgumentException("unexpected text after value: " + trimmed);
            }
        }

        /** A TOML basic string. Anything outside printable ASCII is escaped, so the file is plain ASCII. */
        static String quote(String value) {
            StringBuilder out = new StringBuilder("\"");
            value.codePoints().forEach(cp -> {
                switch (cp) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (cp >= 0x20 && cp < 0x7F) {
                            out.append((char) cp);
                        } else if (cp <= 0xFFFF) {
                            out.append(String.format(Locale.ROOT, "\\u%04X", cp));
                        } else {
                            out.append(String.format(Locale.ROOT, "\\U%08X", cp));
                        }
                    }
                }
            });
            return out.append('"').toString();
        }
    }

    private Config() {}
}
