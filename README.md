# Extra Meteor

A [Meteor Client](https://meteorclient.com) addon for Minecraft 26.3 (Fabric).

## Modules

| Module | What it does |
| --- | --- |
| `instant-steal` | Takes everything from a container the moment it opens. |
| `better-attribute-swap` | Swaps to the right item (axe, mace, sword) in the same tick as your hit on a player. |
| `chest-memory` | Remembers what is in every container you open. `.find <item or enchantment>` lists and highlights where it is. |
| `auto-librarian` | Rerolls a librarian until it sells a chosen enchanted book. Stand next to the lectern and look at it when enabling. |
| `auto-trade` | Buys and sells chosen items when you open a villager. |
| `auto-farm` | Harvests ripe crops around you and replants them. |
| `elytra-swap` | Press jump while falling to equip your elytra and glide; landing puts the chestplate back. |
| `wind-boost` | One key press: jump and launch yourself with a wind charge. |
| `sprint-reset` | Restarts sprinting after each hit for full knockback (automatic W-tap). |
| `explosion-warning` | Warns about hissing creepers and lit TNT, and can raise your shield. |
| `durability-guard` | Stops you breaking your tools and warns when armor runs low. |
| `auto-block-explosives` | The moment a TNT cart, end crystal, respawn anchor, bed, primed TNT or swelling creeper threatens you, places blocks in between, choosing the most blast resistant ones you carry. |
| `fly-follow` | Flies after a chosen player, or whoever is closest, finding its way through mazes. Out of sight it uses the locator bar, or retraces their way, through portals too. |
| `anti-debuff` | Ignores slowness, levitation, blindness, darkness and nausea. Drinks milk (or honey against poison) only for negative effects it cannot ignore. |
| `cart-aura` | Blows up TNT minecarts at enemies with the Flame bow or crossbow you hold, or one from your hotbar. Rails, carts and flint and steel can be anywhere in your inventory; hotbar carts refill instantly. |

## Fixes

Always on: modules that send two position packets in one tick, such as Meteor's `criticals`, no longer get you kicked with "invalid move player packet".

## Build

Requires JDK 25.

```sh
./gradlew build
```

Each build copies the jar into the Prism Launcher instance "meteor client und normale mods".
Use `-Pmods_dir=/path/to/mods` to install it somewhere else.
