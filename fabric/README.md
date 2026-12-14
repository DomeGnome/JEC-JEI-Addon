# JEI Gated Discovery: Fabric build

The Fabric build of the mod, for Minecraft 1.21 and 1.21.1. It shares its code with the
NeoForge build in the repository root, and nothing in this directory changes how that build
works.

## Building

Requires Java 21.

    cd fabric
    ./gradlew build

The jar is `build/libs/gatedjei-fabric-<version>.jar`. Version, name, description and
license are read from the root `gradle.properties`, so the two jars always match.

## Installing

Client only. Needs Minecraft 1.21 or 1.21.1, Fabric Loader 0.16.3 or newer, Fabric API, and
JEI for Fabric (19.x) built for that Minecraft version.

## Minecraft 1.21

The jar is built against 1.21.1 and declares `>=1.21 <=1.21.1`. That 1.21 is covered is
checked rather than assumed:

    ./gradlew build -PbuildAgainst=1.21

compiles the same sources against Minecraft 1.21, with the newest Fabric API and JEI
published for it (`fabric_version_1_21` and `jei_version_1_21` in `gradle.properties`), runs
the whole test suite there, and writes the jar to `build/mc-1.21/libs`. Unzipped, that jar
is identical to the release jar except for the `Fabric-Minecraft-Version` line in the
manifest, which Fabric Loader does not read: every class, the mixin refmap and
`fabric.mod.json` come out byte for byte the same. Recheck it (`diff -r` of the two
unzipped jars) after changing code that touches the game, Fabric API or JEI; if they ever
differ, 1.21 needs a jar of its own.

Minecraft 1.21.2 and later changed items and recipes enough to need a separate port.

## How the code is shared

This build compiles the root `src/main` and `src/test` together with `fabric/src`. A file in
`fabric/src` **replaces** the file at the same path under the root `src` (the root
`src/pureTest` maps to `fabric/src/test`). Only classes that touch a loader API have a
replacement, and each one starts with a header saying what differs.

`./gradlew check` (part of `build`) runs `checkCounterparts`. It fails when a root file that
has a Fabric replacement changed after the replacement was last synced, so a NeoForge-side
fix cannot silently miss the Fabric jar. When it fails:

1. port the change into the Fabric file it names;
2. run `./gradlew updateCounterparts` to record the two as in step again.

## Differences from the NeoForge build

- **Water bottles teach water.** Fabric's transfer API treats a water bottle as a fluid
  container; NeoForge's fluid capability does not. Pinned by `FabricFluidContainersTest`.
- **Config edits are polled.** Changes to `config/gatedjei-client.toml` made while the game
  is running are picked up within about two seconds rather than immediately. The file
  itself (name, layout, settings) is the same as on NeoForge, so it can be copied between
  the two.

## Checking the compat mixins

    ./gradlew verifyCompatTargets -PcompatJars=/path/PickUpNotifier-...-Fabric.jar,/path/loot_journal-fabric-...jar

checks the Pick Up Notifier and Loot Journal integrations against real Fabric jars of those
mods. Loot Journal 7.x moved the class the integration hooks, so it only works with 6.x
(it is off by default either way).
