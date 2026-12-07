# Changelog

## 3.2.2

- Shift + right-click on your Pokemon opens Cobblemon's wheel again, so you can ride them and give or take held items. Our worker status screen is now a slice on that wheel instead of hijacking the click.
- The Command Post breaks with a pickaxe now and drops itself. Before, it took forever to break and you lost it.

## 3.2.1

Nothing new in game. The jars had some leftover build junk in them that made CurseForge hold every upload for manual review, so updates should hopefully show up quicker from now on.

## 3.2.0

Two new tags, and a crash fix.

- Fixed the game crashing when you open a Command Post on Cobblemon 1.8, which is what the current Cobbleverse runs. Sorry about that one!
- Crafter Tag: put what you want made in its slots and your Pokemon crafts it out of whatever is in the Command Post. Any crafting table recipe works, modded ones too. Empty buckets and such go back in the post. Set Keep on the card if you only want a certain amount in stock, otherwise it crafts until the ingredients run out.
- With JEI, REI or EMI you can open a recipe while editing a Crafter card and hit the + button, and it goes straight on the card. No need to make one yourself first.
- Fighter Tag: your Pokemon fights hostile mobs around the post and brings back the drops. Higher level Pokemon hit harder. Put spawn eggs in its slots and it hunts those instead, and it leaves baby animals alone so your pens keep breeding. Named and tamed mobs are always safe.
- Both cards tell you in plain words what they'll do, and warn you about stuff that won't work, like an item with no recipe.
- Idle Pokemon on these jobs say why they're waiting, like missing ingredients or no mobs nearby.
- The Command Post is a lot easier to figure out. A new post opens on picking your Pokemon, the mode buttons finally have icons and names, and the empty crew list tells you what to do.
- Cards in a post say to right-click them to edit (the old tooltip said R, which never worked there). The back arrow in the card editor takes you back to the post.
- Plainer words all over: "Post storage" instead of Buffer, "Resting" instead of Eco Idle, and the item counters nobody understood are gone.

## 3.1.1

- Harvester picks Cobblemon berry trees now! Apricorns and galarica nuts too, no breaking anything.
- Glow berries off cave vines, cactus and bamboo work as well. Cactus and bamboo get cut from the top like sugar cane.
- Hearty grains only lose the top half, so they grow back instead of getting ripped out.
- Coal sent to a furnace goes in the fuel slot. Before it landed in the top and jammed the furnace. Same for blaze powder in brewing stands, which used to get brewed into your potions.
- Activator keeps stuff a block drops when it uses it, like honeycomb from shearing a hive.
- Vacuum picks up items other players tossed. It used to ignore them.
- Pushing works on chest boats too.
- NeoForge: you can bind tags to the fossil machine now.

## 3.1.0

Big one. Most of the worker jobs got rebuilt from scratch, because a lot of them just didn't work right. If your crew used to stand around or eat your items, give them another go.

### Jobs that work now
- Sender actually respects its whitelist. Ghost items in the filter mean what they say.
- Breaker puts what it mines into the Command Post instead of dropping it on the floor. Ore XP goes to you.
- Breaker and Harvester respect spawn protection and claims, same as if you'd broken the block yourself. If they can't touch something, the status says so.
- Harvester replants with a seed from the crop it just picked, and only if you could have placed it there. Sugar cane gets cut from the top so nothing pops off.
- Harvester can reach the top of three-tall sugar cane and cocoa a few logs up. It used to call those unreachable and give up.
- Void only deletes what matches its filter. A Void card with an empty filter does nothing at all now, so flipping it to blacklist can't wipe your post.
- Dropper drops onto the bound block properly, hoppers included, and waits if items are piling up there.
- Distributor's Regulator works, and round robin / nearest / furthest actually do different things.
- Activator closes any screen it opens and brings stuff it can't use (empty buckets and such) back to the post.
- Speed augments and mastery make a visible difference to how fast workers go.
- Redstone PULSE runs one job per pulse. Not two, not zero.
- Furnaces get input from the top and fuel from the side, and Puller only takes from the output.
- Workers can use modded storage on both loaders, anything that exposes item storage the normal way.

### Things that work differently
- When the Command Post is full, workers hold onto their cargo and wait. Nothing gets dropped or deleted. Empty the post and they carry on.
- Vacuum only picks up items within 2 blocks of the worker, and leaves freshly thrown stuff alone for a moment like a player would.
- The Command Post gives a comparator signal for how many of its cards have a worker on them. It doesn't emit redstone anymore.
- Pipes and hoppers on the post only reach the 27 storage slots, never your cards or augments.
- A Command Post with no owner (placed by a dispenser or a command) belongs to whoever opens it first.
- The Role button only works within 8 blocks of the post.
- Double-click collecting is off in the filter editor and the Pokemon view. That was a dupe.
- Bindings remember their dimension, so a card bound in the Nether won't send a worker off to the same coords in the Overworld. Targets out of the worker's range get skipped instead of retried forever.
- Manual assignment with shift-right-click is gone, everything goes through the Command Post now. If you had a Pokemon on a manual card, the card, its augments and whatever it was carrying come back to you next time you log in.

### Screens
- Every tag and augment got new art, so you can tell what a card does by looking at it. The mod has an icon now too.
- Fabric: opening the Command Post or a card's filter crashed the game, unless some other mod in your pack happened to cover for it. Fixed.
- The Party / PC switch in the crew picker works. It was sitting under the sort button, so you could only ever pick from the PC.
- The info box under the Pokemon portrait shows its lines again: status, where it came from (Party, Box 3 Slot 12), role and cargo. They were being drawn behind their own background.
- Idle workers that wandered off stopped walking home after a while and just sat there with a red Pathing status. They come back now.

### Saves and servers
- Architectury API is listed as a dependency now, so a missing copy gets you the loader's missing-mod screen instead of a crash.
- Mastery doesn't reset when the server shuts down anymore.
- Opening a second world in singleplayer no longer drags the first world's crews and cargo along.
- Cargo from a Pokemon that lost its job gets handed back to its owner on login instead of vanishing.
- One broken item in the save can't take the rest of the save down with it.
- Breaking a Command Post mid-trip drops every card, augment, stored item and carried item, once.
- Screens and packets check you're actually near the post, so you can't poke a post from across the map.
- A save from a newer version of the mod is left alone instead of being overwritten.
- Status text, screens and the debug command are all translatable now.
