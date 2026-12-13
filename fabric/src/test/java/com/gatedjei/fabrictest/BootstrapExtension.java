package com.gatedjei.fabrictest;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Bootstraps the game registries before each test class runs, standing in for what FML does for
 * the NeoForge build's tests.
 *
 * <p>Registered for every test class through JUnit's extension auto-detection
 * (src/test/resources/META-INF/services), so the shared tests in ../src/test run here unchanged.
 * fabric-loader-junit has already started Fabric Loader by then, so Fabric API's mixins and its
 * transfer-API lookups for vanilla items are in place; only the vanilla bootstrap is missing.
 *
 * <p>The game exists twice in the test JVM: the test classes run on Fabric's Knot class loader,
 * but auto-detection loads this extension through the application class loader, where the
 * game's classes are also visible. Calling {@code Bootstrap.bootStrap()} directly from here would
 * bootstrap the application loader's copy and leave the one the tests use untouched ("Not
 * bootstrapped"). So the bootstrap is looked up by name through the test class's own loader.
 * Both calls are idempotent, so running them for every test class costs nothing after the first.
 */
public final class BootstrapExtension implements BeforeAllCallback {

    @Override
    public void beforeAll(ExtensionContext context) throws ReflectiveOperationException {
        ClassLoader gameLoader = context.getRequiredTestClass().getClassLoader();
        Class.forName("net.minecraft.SharedConstants", true, gameLoader).getMethod("tryDetectVersion").invoke(null);
        Class.forName("net.minecraft.server.Bootstrap", true, gameLoader).getMethod("bootStrap").invoke(null);
    }
}
