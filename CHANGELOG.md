# Changelog

Every Server MultiTool release, newest first.

## 0.3.0 Status Card (2026-12-19)

- **New tool: Status Card.** One Discord message that always shows how the server is doing: online or offline, players,
  uptime, version, TPS and tick time, and today's chat messages, players and peak. It edits the same message instead of
  posting new ones, and turns red when the server stops or crashes. It needs a webhook, no bot and no other mod.
- **The whole look is yours.** Every line, box, color and picture is in `status-card.json`, with 24 things to put in your texts,
  such as `{online_players}`, `{tps}` and `{player_names}`. `/smt reload` shows a change right away.
- Off until you turn it on, like Block Log and Playtime.
- `status-card.json` holds its own webhook link, so it is the one tool file you should not share.
- Settings files are easier to read when SMT writes them: short entries in a list take one line each.

## 0.2.1 Better AFK detection (2026-12-19)

- **Playtime and NeoEssentials now agree on who is AFK.** Playtime tells NeoEssentials when a player is active or goes AFK,
  and follows its `/afk`. The AFK tag in the player list and the AFK messages match who is earning time, and nobody gets
  two messages. The log says so if a NeoEssentials setting still lets water pools or autoclickers count as active.
- **More things count as being there:** switching hotbar slots, sneaking, and clicking different slots in a chest, machine
  or inventory. Sorting chests for five minutes without turning the camera no longer makes you AFK. Held keys, and an
  autoclicker on one slot, still do not count.

## 0.2.0 Minecraft 1.21.1 (2026-12-19)

- **New: Minecraft 1.21.1** on NeoForge 21.1, with all four tools. There are now two jars, one per Minecraft version; take
  the one whose name ends in your version. Both have the same commands and settings, and your settings files carry over.
- **Lag Detective follows `/tick rate` on 1.21.1.** Its limits are set for 20 ticks per second; on a server that runs
  faster or slower they move along, and the report says which speed the server is set to. While the game is frozen or
  sprinting it does not raise alarms.
- **Playtime follows `/tick rate` on 1.21.1** too, so a faster server does not hand out ranks sooner.
- **Moving a world to another Minecraft version keeps its Block Log.** Old records stay searchable. Rollback leaves
  them out and says how many, and older rollbacks can no longer be undone, because blocks and items are stored
  differently in each Minecraft version.
- **Fixed, both versions:** a crash went unnoticed when another mod broke the game's own crash handling, as The Aether 1.5.8
  for 1.21.1 does. The alert now comes anyway.
- **Fixed, both versions:** with the mod Neruina installed, freezes and lag could be blamed on Neruina, which runs every mob
  and machine inside its own code. SMT now looks past it.
- **Unfreezing is easy to find.** The message after a freeze and every line of `/smt lag frozen` have an [Unfreeze] button,
  `/smt lag unfreeze` without an id shows that list, and starting a lag check mentions anything that is still frozen.
- **The fix that removes mobs says how many it left** on purpose.
- **Fixed, both versions:** on an offline-mode server, searching or rolling back a player who had not been on for a long
  time could find nothing, because their name was looked up online and gave someone else's id.
- **Known problem, not SMT's:** LuckPerms 5.4.140, the newest for 1.21.1, stops players from joining on current NeoForge
  21.1 versions, with or without SMT. Use FTB Ranks there.

## 0.1.1 Clearer lag reports (2026-12-16)

- **Fixed:** on very busy servers (more than 50,000 things ticking) a lag report could show thousands of machines as one
  single machine with no place. They are now added up by type and area, count towards their chunk, and the report says
  that not everything could be timed one by one.
- **Fixed:** lines about a chunk, a machine type, a mob type or a mod's own work always gave height 0. They now give the
  exact place of the costliest thing there. A chunk line points at the kind of thing that costs most in it, so a big pile
  of hoppers wins over one busy machine elsewhere in the chunk.
- **Fixed:** "What grew" could list things that were already gone, or miss what had just appeared, because it used counts
  up to 5 minutes old. A lag check now counts again when it ends. Chunks that only
  loaded since then no longer look like new machines or mobs.

## 0.1.0 First public release (2026-12-14)

- **Open source** under the GNU Lesser General Public License v3.0 only (`LGPL-3.0-only`); see `LICENSE` and `COPYING`.
- Same features as 0.0.10: Lag Detective and Crash Detective on by default, Block Log and Playtime ready to turn on.
- The jar is `release/servermultitool-0.1.0.jar`.

## 0.0.10 Pick your tools (2026-12-14)

- **Only Lag Detective and Crash Detective are on in a new server.** Block Log and Playtime start off, so each server
  turns on only what it wants: set `modules.block_log.enabled` or `modules.playtime.enabled` to `true` in
  `config/servermultitool/config.json` and restart.
- **Updating keeps your choices.** A server whose `config.json` already lists a tool keeps it on or off as written. A tool
  the file doesn't mention yet (for example Playtime on a server coming from 0.0.6 or older) starts off.

## 0.0.9 Bug fixes (2026-12-14)

Fixes from a line-by-line review of the older modules (Lag Detective, Crash Detective, Block Log, the core).

- **Block Log keeps recording after a database hiccup.** One failed save (for example the disk briefly full) used to stop
  Block Log for the rest of the run and lose the waiting records. It now keeps them and tries again, waiting longer each
  time (up to a minute), and says in the log when it starts and when saving works again. It gives up only if the
  database stays broken for 10 minutes.
- **Crash reports are honest about big logs.** When the previous log is too big to read to its end (over 64 MB), the
  report now says its lines are from partway through, instead of passing them off as the last lines.
- **Fix buttons survive a settings change.** Changing `fixTokenMinutes` and reloading no longer makes every fix button
  already sent say "expired"; the new time applies to new buttons.
- **Old reports open.** With `reports.maxCount` above 1,000, reports past the newest 1,000 can be opened again.
- **Messages:** a typed value that looks like `{1}` (a search filter, for example) is shown as typed, not filled in.
- **Discord:** cutting a long text never leaves half an emoji.

## 0.0.8 Bug fixes (2026-12-14)

Fixes from a code review of the whole mod.

- **Playtime: no lump sum from old data.** Idle time on hold from an older version or the Playtime Tracking mod's
  `players.json` is cut down to one AFK time, instead of all counting at the first camera turn (ranks and many paychecks
  at once).
- **Playtime: a reset rank stays away after a crash.** `/activetime reset` and `resetmilestones` now also forget ranks
  still waiting for a world save, so a crash right after can't give back a rank staff took away.
- **Playtime: clearer warning without a rank mod.** Milestones with a rank wait, with their message and commands, until a
  rank mod or `giveCommand` is set up. The log now says exactly that.
- **Playtime: `&` in messages.** Only real colour codes like `&a` become colours; "Tom & Jerry" stays as written.
- **Discord: a deleted or wrong webhook** is no longer tried three times per alert, so other alerts don't pile up behind it.

## 0.0.7 Playtime (2026-12-14)

New module **Playtime**: counts how long people really play, and gives ranks, rewards and pay for it.

- **Active time only:** time stops while a player is AFK. They go AFK after 5 minutes without turning the camera, chatting
  or typing a command, or with `/afk`. Water pushing them around or a held mouse button doesn't count.
- **Ranks and rewards** at the times you choose, with a message and commands. Works with **FTB Ranks** and
  **LuckPerms**, and with other rank mods through a command. Nobody is ever moved down, and a rank you took away stays away.
- **Salary:** money per paycheck of active time, by the player's highest-paid rank. It works with any money mod that has a
  "give money" command, and pays nothing until you set that command.
- **Changing someone's time never pays them.**
- **Commands:** `/activetime`, `/activetime top` and `/afk` for everyone. Staff can also look up, set, add and
  reset time. If another mod has its own `/afk`, that one is kept and Playtime follows it.
- **Crash-safe:** paychecks are saved right away and never paid twice. Ranks the rank mod lost in a crash are given again.
- **New permission:** `servermultitool.playtime.admin`. **New settings file:** `playtime.json`.

Good to know:

- Playtime is on from the start and counts time, but it gives nothing until you add milestones or a pay command.
- Coming from the older Playtime Tracking mod: its `players.json` can be moved over (see the README).
- Tested on real servers with a simulated player. Real players, vehicles that turn the view, real money mods
  and another mod's `/afk` were not tried before this release.

## 0.0.6 Block Log rollback (2026-12-14)

Staff can now **undo a griefer's damage** with one command, using what Block Log recorded.

- **Rollback:** `/smt blocklog rollback <filters>`, with the same filters as a search. Broken and
  blown-up blocks come back with their contents, placed blocks are removed, stolen items go back
  into the chest. It always needs `time:` and a player or an area.
- **Preview first:** it shows what would change, and how many spots someone else changed since.
  Then choose Restore all, Skip changed spots, or Cancel.
- **Undo:** `/smt blocklog undo` puts back what the newest rollback changed. The last 5 are kept.
- **No lag spikes by design:** big rollbacks are spread over many ticks, and
  `/smt blocklog rollback stop` stops one.
- **Safe after a crash:** the world is saved when a rollback ends. If the server crashes during one,
  the next rollback tells staff to undo the unfinished one first, so nothing goes missing or
  comes back twice.
- **Now recorded:** what was inside broken and blown-up blocks, and the full details of moved items
  (enchantments, names). At most 500 MB by default.
- Every rollback and undo goes to the action log, the block log and the staff alerts, with its own
  Discord message.
- **New permission:** `servermultitool.blocklog.rollback`. **New settings** in `block-log.json`: `saveContents`, `contentsMaxMB`,
  `contentsMaxKBPerBlock`, `rollbackMaxRecords`, `rollbackMillisPerTick`.

Good to know:

- Records from before 0.0.6 roll back without contents: chests come back empty.
- The griefer keeps what they took; rollback only refills the chest.
- Tested on a real server from the console. The chat buttons, doors, beds, double chests and modded
  storage were not tried in game before this release.
- Going back to 0.0.5: searches that reach a rollback or undo record fail there.

## 0.0.5 Block Log (2026-12-09)

New module **Block Log**: a lasting record of who did what to the world, so staff can answer "who
did this?" after griefing, theft or a blast. It only reads; it never changes the world.

- **What it records:**
  - Blocks placed and broken, by players and by machines. Buckets of water and lava, and fire lit
    by players, count too.
  - Explosions: every block destroyed, one line per blast, credited to the player who lit the TNT
    or the player a creeper was chasing.
  - Player deaths, and players killing players, named mobs, pets and villagers.
  - Commands players type. Message and password commands keep only their name.
  - Items put into and taken out of chests, barrels, modded storage, machines and ender chests.
- **Inspect mode:** `/smt blocklog inspect`, then click a block or a container to see its history.
  Nothing breaks or opens while inspecting.
- **Search:** `/smt blocklog search` with filters like `player:`, `time:`, `radius:`, `at:`,
  `action:`, `block:` and `item:`, with tab-complete. A player search with no place searches every
  world, so a stolen item can be followed to the thief's ender chest.
- **Results:** newest first, 10 per page (`/smt blocklog page <n>`), with clickable coordinates to
  teleport for staff who may apply fixes. `/smt blocklog status` shows the database size.
- **Storage:** a SQLite database in `servermultitool/blocklog/`, bundled in the jar (nothing to
  install). Records are kept 14 days by default. Saving happens in the background, so the server
  doesn't slow down.
- **New permission:** `servermultitool.blocklog.lookup`. **New settings file:** `block-log.json`.

## 0.0.4 Config split and custom Discord messages (2026-12-08)

- **New config folder:** settings now live in `config/servermultitool/`: `config.json` for shared
  settings, plus `lag-detective.json` and `crash-detective.json`.
  - Every setting has a plain-English comment with what's allowed and the default.
  - Settings from 0.0.3 move over by themselves; the old file is kept as `servermultitool.toml.old`.
  - A typo in one file no longer loses everything: the log names the file and line, and the
    other files still load.
- **Your own Discord messages:** each of the 17 alerts can be switched off for Discord, sent to its
  own channel, and given its own title and text with `{placeholders}` like `{server}` and `{mod}`.
- **Several channels:** name your webhooks (for example `main` and `staff`) and pick one per alert,
  with a default for the rest. New installs start with no webhook, so nothing is sent until you
  add one. A 0.0.3 webhook becomes `main`.
- **Pings:** a ping line per alert for roles or users. Only the ping line can notify anyone, and
  nobody is pinged by default.
- **Try a message:** `/smt alert test <event>` sends a sample of one alert's message.
- Discord alerts are on by default now (they still need a webhook).

## 0.0.3 Crash Detective (2026-12-07)

New module **Crash Detective**: it explains crashes, freezes and unexpected shutdowns in plain words.

- **Crashes:** an alert goes to Discord and the log the moment the server crashes. It names the most likely mod
  and where it happened. On the next start, a full report adds server speed, memory, players
  online, uptime, the biggest lag cost at the time and the last log lines.
- **Repeats:** the same crash or freeze within 7 days is counted ("3rd crash like this in 7 days").
- **Freezes:**
  - An alert goes out while the server is still frozen, after 15 seconds.
  - A "still frozen" alert follows before Minecraft's watchdog steps in.
  - "Recovered" is sent when the server ticks again.
  - The alerts name the stuck mod, or say "Minecraft itself" when no mod is involved.
- **Unexpected shutdowns (force kills):**
  - With warning signs (memory nearly full, a freeze, heavy lag), staff get a warning on the next
    start.
  - With none, only a quiet note goes into the log.
- **Never blames players:** players are only ever mentioned as "nearby (not blamed)".
- **Light on the server:** the idle cost is too small to measure.
- **Safe on the crash path:** the crash hooks protect themselves, so the server's own crash
  handling always runs normally.

## 0.0.2 Lag Detective (2026-12-07)

New module **Lag Detective**: it works out why the server is slow and tells staff in plain words.

- **Watching:** it watches tick time and runs a check when the server stays slow or keeps getting
  slower. It names the mod, the block or entity type and the position behind the lag.
- **Fixes:** suggested fixes are buttons, and nothing changes until staff click one.
  - Clear dropped items and XP orbs (asks to confirm).
  - Remove most of a crowded mob type. Named, tamed and leashed mobs stay.
  - Freeze a chunk or a machine until it is unfrozen or the server restarts.
  - Teleport there.
- **Fresh drops:** alerts about freshly dropped items wait 60 seconds first, for example after a
  player breaks a full chest.
- **Commands:** new `/smt lag` commands: `investigate`, `status`, `frozen` and `unfreeze`.
- **spark:** optional. Lag Detective works without it.

## 0.0.1 Core (2026-12-06)

First release: the base every tool builds on.

- **Alerts:** staff alerts in game, to Discord (optional webhook) and to `alerts.log`.
- **Records:** an action log, saved reports and a short history of player activity.
- **Commands and permissions:** `/smt` commands with permission nodes that work with LuckPerms
  and similar mods.
- **Compatibility:** one jar for Forge 47.x and NeoForge 1.20.1, server side only.
