# Villager Nations

[Русский](README.md) · **English**

**Villager Nations** is a Minecraft Java Edition mod about villages growing into independent communities. Imagine trading with one village, falling out with another, then finding out the two have formed an alliance.

**The mod is in development.** Villages have names, colors and borders. A colored belt shows which village a resident or guard belongs to. Longtime allies can form a faction.

## What you can try today

Visit a village in the Overworld. The mod registers it when Minecraft loads the chunk where the village started generating. This works in existing worlds, too. If you can only see the outskirts, explore a little farther.

Each settlement gets a unique Russian name, a color, and a center. They survive server restarts, and changing your game language keeps the original name.

For now, you'll need operator permissions to see these details. Run `/vn settlement list`, copy a village's ID, then use it in `/vn settlement info <uuid>`. The command shows the village color.

Move a villager across the world and they still belong to their home village. When you travel far enough for the area to unload, its residents still count toward the population.

You can also start a settlement away from existing villages. You'll need a bell, three villagers who don't already belong to a settlement, and three available beds. Keep the area loaded and the conditions in place for three consecutive in-game days. See [founding a settlement](docs/CONFIGURATION.md#founding-a-settlement).

## Territories

Villages have borders. When a settlement needs more room, it can claim a neighboring chunk if the land is free. Villages keep their land even when no players are nearby.

If another settlement owns the center chunk, the village can start on suitable nearby land. The center stays in place and the existing owner keeps its land. If no site is available, the village tries again on schedule.

You can still build, mine and travel as usual. A change of borders never changes a villager's home settlement. Operators can stand on a plot and run `/vn territory info` to find out who owns it.

## Reputation

You and a friend can get different prices from the same villager. Each village starts out neutral toward you. Trade, cure zombie villagers and help defeat raids to earn discounts.

Harming villagers drives up prices and can make a village refuse to trade. Waiting won't repair your reputation. To make amends, hold an emerald or an emerald block in your main hand, sneak and right-click an adult villager. Donations earn only a few points per day.

## Alliances

Villages meet their neighbors and send villagers as envoys. They can become friends or rivals while the world is running, even when you're far away. Allies keep their own land, residents and colors. When two villages first form an alliance, their opinions of you move a little closer together. Renewing the alliance won't repeat that adjustment.

If you lose 20 reputation points in one village, each direct ally outside its faction deducts 10 points by default. Good deeds travel too. The news stops after one hop.

## Factions

Longtime allies can found a faction and choose a capital. Other villages can join later. Members make foreign policy together and keep their own land, names and belt colors. A village can leave. The faction dissolves when fewer than two villages remain.

Every member village hears about your actions. If you lose 20 points in one village, each other member deducts 15 by default, even if it is also a direct ally. You only pay that penalty once per village. A village remembers your reputation after it leaves.

## Defenders

A villager who becomes a guard keeps the color of their home village, even after moving away. Villagers without a home settlement have no colored belt.

If a village considers you an enemy, its guards and iron golems may attack when they spot you nearby. A friend with neutral standing can walk past. Making amends ends hostility caused by your reputation, though defenders can still fight back if attacked. Golems you build yourself stay independent.

In the [test build](docs/INSTALLATION.md#choosing-a-build), each guard can belong to only one group at a time. Guards still count as residents and keep defending their village. Expeditions are not available yet.

## What's planned
- **Group events.** Guards will be able to take part in events beyond their village.
- **Maps and history.** As you explore, your map will reveal settlements and their borders. A record of events will tell you when alliances formed or villages disappeared.
- **Settings and add-ons.** Plans include in-game menus in English and Russian and more ways for add-on authors to extend the mod.

## Installation

1. Set up **Minecraft Java 1.20.1** with **Forge 47.4.29** and **Java 17**.
2. Put the Villager Nations JAR and the required Forge build of [Guard Villagers](https://modrinth.com/mod/guard-villagers) **1.20.1-1.6.20** in your profile's `mods` folder. For multiplayer, install both mods on the server and on each client.
3. Back up your world, launch Forge, and check that both mods appear in the Mods menu.

If you have the source code, [build the JAR](docs/DEVELOPMENT.md#english). There is no Fabric build. Check other village generators and mods that change villager behavior separately before adding them to a pack.

## Guides

[Installation and updates](docs/INSTALLATION.md#english) · [Commands](docs/COMMANDS.md#english) · [Configuration](docs/CONFIGURATION.md#english) · [Building and testing](docs/DEVELOPMENT.md#english) · [Add-on API](docs/API.md#english)
