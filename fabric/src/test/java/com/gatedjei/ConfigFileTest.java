package com.gatedjei;

import net.fabricmc.loader.api.FabricLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fabric only: the config system that stands in for NeoForge's ModConfigSpec (see the header of
 * Config.java). The shared tests never read the config file, so this is the only coverage of the
 * TOML writer and reader. Every test leaves the file, and the values, at their defaults: shared
 * classes under test read these settings too.
 */
class ConfigFileTest {

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve(Config.FILE_NAME);
    }

    @BeforeEach
    void startFromDefaults() throws IOException {
        // The game directory of a unit test is the test's working directory (build/test-run).
        assertTrue(file().toAbsolutePath().startsWith(Path.of("").toAbsolutePath()),
                "the config file must be inside the test run directory, was " + file());
        resetToDefaults();
    }

    @AfterEach
    void leaveDefaults() throws IOException {
        resetToDefaults();
    }

    private static void resetToDefaults() throws IOException {
        Files.deleteIfExists(file());
        Config.load();
    }

    /** Every public setting, found reflectively so a setting added later is covered too. */
    private static List<Config.ConfigValue<?>> allSettings() throws IllegalAccessException {
        List<Config.ConfigValue<?>> out = new ArrayList<>();
        for (Field f : Config.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers()) && Config.ConfigValue.class.isAssignableFrom(f.getType())) {
                out.add((Config.ConfigValue<?>) f.get(null));
            }
        }
        return out;
    }

    /** What the reader hands back for a setting's default: Boolean, Long, or the String it was written as. */
    private static Object asParsed(Object defaultValue) {
        if (defaultValue instanceof Integer i) {
            return (long) i;
        }
        if (defaultValue instanceof Enum<?> e) {
            return e.name();
        }
        return defaultValue;
    }

    private static String read() throws IOException {
        return Files.readString(file(), StandardCharsets.UTF_8);
    }

    private static void write(String text) throws IOException {
        Files.writeString(file(), text, StandardCharsets.UTF_8);
    }

    private static String edit(String text, String from, String to) {
        assertTrue(text.contains(from), "the written file has no line '" + from + "'");
        return text.replace(from, to);
    }

    @Test
    void aMissingFileIsWrittenWithEveryDefaultAndReadsBack() throws Exception {
        assertTrue(Files.isRegularFile(file()), "load() creates the file");
        List<Config.ConfigValue<?>> settings = allSettings();
        assertFalse(settings.isEmpty(), "the settings are public static fields");

        Map<String, Object> parsed = Config.Toml.parse(read());
        for (Config.ConfigValue<?> setting : settings) {
            assertEquals(setting.getDefault(), setting.get(), setting.getPath() + " starts at its default");
            assertEquals(asParsed(setting.getDefault()), parsed.get(setting.getPath()),
                    setting.getPath() + " is written so that it reads back as its default");
        }
        assertEquals(settings.size(), parsed.size(), "nothing but the settings is written");
    }

    @Test
    void theWrittenFileUsesNeoForgeLayout() throws IOException {
        String text = read();
        // Comments are written as they are (UTF-8, like NeoForge does); only values are escaped.
        assertTrue(text.contains("built on \u2014 since"), "a non-ASCII comment survives the UTF-8 round trip");
        for (String line : text.split("\n")) {
            if (!line.strip().startsWith("#")) {
                assertTrue(line.chars().allMatch(c -> c < 0x80), "a non-comment line is plain ASCII: " + line);
            }
        }
        assertTrue(text.startsWith("#JEI Gated Discovery settings\n[gating]\n"), "section comment, then header");
        assertTrue(text.contains("\n\t#Range: 0 ~ 1200\n\tfallbackSweepIntervalTicks = 100\n"), "range comment, tab indent");
        assertTrue(text.contains("\n\t#Allowed Values: REVEAL, HIDE\n\tunresolvedRecipePolicy = \"HIDE\"\n"), "enum written quoted");
        assertTrue(text.contains("\tnoveltyGlyph = \"\\u2726\"\n"), "the default glyph is written escaped");
    }

    @Test
    void editsAreReadAndCorrectionsAreWrittenBack() throws IOException {
        String text = read();
        text = edit(text, "requireOutputsDiscovered = false", "requireOutputsDiscovered = true");
        text = edit(text, "fallbackSweepIntervalTicks = 100", "fallbackSweepIntervalTicks = 99999");
        text = edit(text, "unresolvedRecipePolicy = \"HIDE\"", "unresolvedRecipePolicy = \"reveal\"");
        text = edit(text, "notificationStyle = \"TOAST\"", "notificationStyle = 7");
        // NeoForge writes non-ASCII characters raw, not escaped; a file carried over must still read.
        text = edit(text, "noveltyGlyph = \"\\u2726\"", "noveltyGlyph = \"\u2605\"");
        write(text);

        Config.load();

        assertTrue(Config.REQUIRE_OUTPUTS_DISCOVERED.get(), "an edited boolean is read");
        assertEquals(1200, Config.SWEEP_INTERVAL_TICKS.get(), "an out-of-range number is clamped");
        assertEquals(Config.UnresolvedPolicy.REVEAL, Config.UNRESOLVED_POLICY.get(), "enum names ignore case");
        assertEquals(Config.NotificationStyle.TOAST, Config.NOTIFICATION_STYLE.get(), "a wrong type falls back to the default");
        assertEquals("\u2605", Config.NOVELTY_GLYPH.get(), "a raw UTF-8 string is read");

        String rewritten = read();
        assertTrue(rewritten.contains("requireOutputsDiscovered = true"), "the user's own edit survives the rewrite");
        assertTrue(rewritten.contains("fallbackSweepIntervalTicks = 1200"), "the clamped value is written back");
        assertTrue(rewritten.contains("notificationStyle = \"TOAST\""), "the invalid value is replaced");
        assertTrue(rewritten.contains("noveltyGlyph = \"\\u2605\""), "the glyph is kept, now escaped");
    }

    @Test
    void aFileWithNothingToCorrectIsLeftAlone() throws IOException {
        String text = edit(read(), "revealAll = false", "revealAll = true") + "# a note of the user's own\n";
        write(text);
        Config.load();
        assertTrue(Config.REVEAL_ALL.get());
        assertEquals(text, read(), "no rewrite when every value was valid, so the user's comments stay");
    }

    @Test
    void anEditOnDiskIsPickedUpByTheTickPollAndNotifiesListeners() throws IOException {
        AtomicInteger reloads = new AtomicInteger();
        Config.addReloadListener(reloads::incrementAndGet);

        // "false" -> "true" changes the size, so the edit is noticed even within one timestamp tick.
        write(edit(read(), "logStats = false", "logStats = true"));
        assertFalse(Config.LOG_STATS.get(), "nothing is re-read before the poll");
        for (int tick = 0; tick < 40; tick++) {
            Config.tick();
        }
        assertTrue(Config.LOG_STATS.get(), "the poll re-read the file");
        assertEquals(1, reloads.get(), "listeners run once per reload");

        for (int tick = 0; tick < 40; tick++) {
            Config.tick();
        }
        assertEquals(1, reloads.get(), "an unchanged file is not re-read");
    }

    @Test
    void theReaderAcceptsWhatNeoForgeWrites() {
        // A first line that is a table header, and a byte-order mark, must both survive.
        Map<String, Object> plain = Config.Toml.parse("[gating]\n\trevealAll = true\n");
        assertEquals(Map.of("gating.revealAll", true), plain);
        Map<String, Object> bom = Config.Toml.parse("\uFEFF[gating]\n\trevealAll = true\n");
        assertEquals(Map.of("gating.revealAll", true), bom);

        Map<String, Object> mixed = Config.Toml.parse("""
                #comment
                [compat]
                \tnoveltyColor = 5636095 # trailing comment
                \tnoveltyGlyph = "\u2726"
                \tdecorateLootJournal = false
                [notifications]
                \tnotificationStyle = "CHAT"
                \tbroken line without equals
                \tnotificationMaxIcons = 0x9
                """);
        assertEquals(5636095L, mixed.get("compat.noveltyColor"));
        assertEquals("\u2726", mixed.get("compat.noveltyGlyph"));
        assertEquals(false, mixed.get("compat.decorateLootJournal"));
        assertEquals("CHAT", mixed.get("notifications.notificationStyle"));
        assertEquals(9L, mixed.get("notifications.notificationMaxIcons"));
        assertEquals(5, mixed.size(), "a malformed line is skipped, not fatal");
    }

    @Test
    void stringsSurviveQuoting() {
        for (String s : List.of("", "\u2726", "a\"b\\c", "tab\there\nnewline", "\uD83D\uDE42 outside the BMP", "#not a comment")) {
            String quoted = Config.Toml.quote(s);
            assertTrue(quoted.chars().allMatch(c -> c >= 0x20 && c < 0x7F), "quoted form is printable ASCII: " + quoted);
            assertEquals(s, Config.Toml.parseValue(quoted), "round trip of " + quoted);
        }
        assertNotEquals(Config.Toml.quote("\u2726"), "\"\u2726\"", "non-ASCII is escaped");
    }
}
