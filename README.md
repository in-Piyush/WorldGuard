# ShyamGuard

**Ultimate fork of [WorldGuard](https://github.com/EngineHub/WorldGuard)**, with extended Folia support and less work per protection check.

ShyamGuard lets you and players guard areas of land against griefers and undesirables, as well as tweak and disable various gameplay features of Minecraft.

* Block creeper and wither block damage, falling damage, etc.
* Disable fire spread, lava fire spread, ice formation, Endermen picking up blocks, etc.
* Blacklist certain items and blocks so they can't be used
* Warn moderators when certain items and blocks are used
* Protect areas of your world so only certain people can build in them
* Set areas where PVP, TNT, mob damage, and other features are disabled
* Protect your server from various 'exploits' like magical obsidian creation machines
* Disable, or enable, various Minecraft features, like sponges from classic
* Add useful commands like an immediate "STOP ALL FIRE SPREAD" command
* Enable only features you want! Everything is off by default

Requirements
------------

* [Paper](https://papermc.io) or [Folia](https://papermc.io/software/folia)
* [WorldEdit](https://dev.bukkit.org/projects/worldedit)

Switching from WorldGuard
-------------------------

1. Stop the server and make a backup.
2. Replace the WorldGuard jar with the ShyamGuard jar. Don't install both.
3. Start the server. Your configuration and regions are copied from `plugins/WorldGuard` to `plugins/ShyamGuard`. The old folder is kept, but no longer used.

Commands (`/rg`, `/wg`), permissions (`worldguard.*`), flags and the `com.sk89q.worldguard` API are the same. Plugins that depend on WorldGuard find ShyamGuard under that name.

Compiling
---------

See [COMPILING.md](COMPILING.md).

Credits and license
-------------------

WorldGuard is made by sk89q, [EngineHub](https://enginehub.org/worldguard) and its contributors. ShyamGuard is an independent fork, so please don't report its problems to them. Their [documentation](https://worldguard.enginehub.org/en/latest/) applies to ShyamGuard too.

ShyamGuard is open source and is available under the GNU Lesser General Public License v3, like WorldGuard. See [LICENSE.txt](LICENSE.txt).
