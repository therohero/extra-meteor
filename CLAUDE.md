# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

Extra Meteor is a Meteor Client addon for Minecraft 26.3 (Fabric, JDK 25).

## Workflow

- Always commit when you have changed something. Commit each finished piece of work on its own, without waiting to be asked. Do not push unless asked.
- Keep module settings to a minimum. Only add one for a choice players really make; fix tuning values as constants.
- Do not spend effort on anti-cheat flags or bypasses; they are not a priority for this addon.

## Commands

```sh
./gradlew build                            # compile, package and install the jar
./gradlew build -Pmods_dir=/path/to/mods   # install somewhere else
./gradlew compileJava                      # compile only, installs nothing
```

`cart-aura`, `auto-block-explosives`, `fly-follow`, `anti-debuff`, `invuln-stretcher`, `creative-flight`, `spear-onetap`, `spear-aura` and `stop` have in-game tests in `src/gametest` that run a real client: `./gradlew runClientGameTest` (about 20 minutes; to run one, list only its class in `src/gametest/resources/fabric.mod.json` for that run), or without a window `env -u DISPLAY -u WAYLAND_DISPLAY WLR_BACKENDS=headless cage -- ./gradlew runClientGameTest --no-daemon`. `CART_TRACE=Crossbow,4.0,45` runs one case (mode, distance, angle) and logs every tick; `SPEAR_CASES="iron,wall behind"` runs only those `spear-aura` cases. There is no linter. A successful build only shows that the code compiles; run the tests or check in game, and add a test for behaviour that depends on the server.

**Building has a side effect:** `installMod` (in `build.gradle.kts`) runs after `jar`, deletes older `extra-meteor-*.jar` files from the Prism Launcher instance "meteor client und normale mods" and copies the new one in. Replacing the jar while that game is running can crash it. While the game runs, build with `-Pmods_dir=/nonexistent`, which skips the install.

## Architecture

- `ExtraMeteor` is the addon entrypoint, referenced by the `meteor` entrypoint in `fabric.mod.json`. Every module must be added in its `onInitialize()`, under the shared `ExtraMeteor.CATEGORY`.
- `getPackage()` must stay a prefix of all module classes. Meteor uses it to register `@EventHandler` methods, and the game crashes on enabling a module outside it.
- Modules hook the game through Meteor's event bus. The only mixins (`mixin/`, listed in `extra-meteor.mixins.json`) are into Meteor itself, for `stop`: a halted module's `isActive()` is false while it stays switched on.
- Versions, including the addon's own `mod-version`, live in `gradle/libs.versions.toml`. `processResources` expands them into `fabric.mod.json`.
- A new module also gets a row in the table in `README.md`.
- Commands live in `commands/` and are added with `Commands.add` in `onInitialize()`. `.find` searches what `chest-memory` recorded; `chests/ChestStore` keeps it as JSON under `meteor-client/extra-meteor/chests/`.

## Server behaviour

- The 26.3 server kicks ("invalid move player packet") on a second position packet between two `ServerboundClientTickEndPacket`s. `fixes/DoublePositionFix` sends a tick end in between for every module, so do not add a second workaround.


Changes to Meteor's own modules (Flight, AnchorAura, ...) belong in Bolide, the local Meteor fork at `../meteor-client`, not here.

## Looking up APIs

Minecraft 26.3 is unobfuscated, so code uses Mojang's names directly. Meteor tracks a `SNAPSHOT` and its API changes between Minecraft versions, so check signatures against the jars instead of relying on memory:

```sh
M=$(find ~/.gradle/caches -name 'meteor-client-26.3*.jar' ! -name '*sources*' | head -1)
MC=$(find .gradle/loom-cache -name 'minecraft-merged*26.3.jar' | head -1)
javap -p -cp "$M:$MC" <class>      # add -c for bytecode, -v for mixin injection points
```

The bytecode matters for timing: it shows where Meteor posts an event relative to the vanilla code, for example `InventoryEvent` fires after the container's slots are filled, and `DoAttackEvent` fires before `startAttack` reads the held item.
