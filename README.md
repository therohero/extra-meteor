# Extra Meteor

A [Meteor Client](https://meteorclient.com) addon for Minecraft 26.3 (Fabric). It adds its modules under their own category in Meteor's menu.

## Modules

### Combat

| Module | What it does |
| --- | --- |
| `cart-aura` | Blows up TNT minecarts at enemies with the Flame bow or crossbow you hold, or one from your hotbar. Rails, carts and flint and steel can be anywhere in your inventory; hotbar carts refill instantly. |
| `auto-block-explosives` | Places blocks between you and TNT carts, end crystals, respawn anchors, beds, primed TNT and swelling creepers, choosing the most blast resistant ones you carry. With `cart-aura` it also covers you from your own carts without blocking the shot. |
| `better-attribute-swap` | Swaps to the right item (axe, mace, sword) in the same tick as your hit on a player. |
| `spear-onetap` | Hold right click with any spear, even wooden, and aim at someone 2 to 4.5 blocks away: one hit kills through full Protection IV netherite. Needs 6 free blocks behind you. Totems and shields still work against it. |
| `spear-aura` | Hold a spear: hits the closest player within 10 blocks every 10 ticks, as often as they can take damage, and each hit kills or pops through full Protection IV netherite. No aiming or right click needed. Works at point blank, from holes and around raised shields, where others see you jump to a better spot. Needs 6 to 9 free blocks in some direction. Stone or better also beats an enchanted golden apple. |
| `sprint-reset` | Restarts sprinting after each hit for full knockback (automatic W-tap). |
| `invuln-stretcher` | Keeps you invulnerable after going through a portal until you press its `release-key`, and for up to 3 seconds after joining a server; `dimension-switch` and `logging-on` turn each off. You cannot move or place blocks meanwhile. Ender pearls still hurt. |
| `anti-debuff` | Ignores slowness, levitation, blindness, darkness and nausea. Drinks milk (or honey against poison) only for negative effects it cannot ignore. Milk also ends good effects. |

### Movement

| Module | What it does |
| --- | --- |
| `creative-flight` | Fly in survival as in creative: double tap jump. No fall damage from flying, and no vanilla kick for floating. |
| `fly-follow` | Flies after a chosen player, or whoever is closest, finding its way through mazes. Out of sight it uses the locator bar, or retraces their way, through portals too. |
| `elytra-swap` | Press jump while falling to equip your elytra and glide; landing puts the chestplate back. |
| `wind-boost` | One key press: jump and launch yourself with a wind charge. |

### Items, villagers and farming

| Module | What it does |
| --- | --- |
| `instant-steal` | Takes everything from a container the moment it opens. |
| `chest-memory` | Remembers what is in every container you open. `.find <item or enchantment>` lists and highlights where it is. |
| `auto-librarian` | Rerolls a librarian until it sells a chosen enchanted book. Stand next to the lectern and look at it when enabling. |
| `auto-trade` | Buys and sells chosen items when you open a villager. |
| `auto-farm` | Harvests ripe crops around you and replants them. |

### Safety

| Module | What it does |
| --- | --- |
| `explosion-warning` | Warns about hissing creepers and lit TNT, and can raise your shield. |
| `durability-guard` | Stops you breaking your tools and warns when armor runs low. |

### Control

| Module | What it does |
| --- | --- |
| `stop` | Stops every other module from working without turning any off. Turn it off and they carry on. |

## Fixes

Always on: modules that send two position packets in one tick, such as Meteor's `criticals`, no longer get you kicked with "invalid move player packet".

## Install

1. Install Fabric and Meteor Client for Minecraft 26.3.
2. Build the addon (below) and put `build/libs/extra-meteor-<version>.jar` in your `mods` folder.

## Build

Requires JDK 25.

```sh
./gradlew build -Pmods_dir=/path/to/mods   # builds and copies the jar there
```

Without `mods_dir`, the jar is copied into a Prism Launcher instance named "meteor client und normale mods", if there is one.

## Tests

`cart-aura`, `auto-block-explosives`, `fly-follow`, `anti-debuff`, `invuln-stretcher`, `creative-flight`, `spear-onetap`, `spear-aura` and `stop` have tests that run a real client, `spear-aura` on a local dedicated server and the others in singleplayer: `./gradlew runClientGameTest`. They have not been tried on real multiplayer servers, and anti-cheat plugins are likely to object to several modules.

## See also

[Bolide](https://github.com/therohero/bolide), a fork of Meteor Client with fixes to its own modules.
