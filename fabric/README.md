# JEI Gated Discovery: Fabric build

The Fabric 1.21.1 build of the mod. It shares its code with the NeoForge build in the
repository root, and nothing in this directory changes how that build works.

## Building

Requires Java 21.

    cd fabric
    ./gradlew build

The jar is `build/libs/gatedjei-fabric-<version>.jar`. Version, name, description and
license are read from the root `gradle.properties`, so the two jars always match.

## Installing

Client only. Needs Minecraft 1.21.1, Fabric Loader 0.16.3 or newer, Fabric API, and JEI for
Fabric (19.x).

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
