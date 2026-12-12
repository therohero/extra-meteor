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
| `instant-reload` | Load your crossbow once by hand, then it reloads instantly after every shot, without slowing you down. In the main hand, switching slots means loading once again; in the offhand it stays. |
| `cart-aura` | Blows up TNT minecarts at enemies: rail and cart, then a Flame bow, or flint and steel plus a crossbow. Needs them in your hotbar; carts refill instantly from your inventory. With a free offhand it keeps the weapon there, which lets a crossbow reload instantly after the first reload. |

## Fixes

Always on: modules that send two position packets in one tick, such as Meteor's `criticals`, no longer get you kicked with "invalid move player packet".

## Build

Requires JDK 25.

```sh
./gradlew build
```

Each build copies the jar into the Prism Launcher instance "meteor client und normale mods".
Use `-Pmods_dir=/path/to/mods` to install it somewhere else.
