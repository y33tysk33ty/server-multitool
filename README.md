# Server MultiTool

A server-side toolbox mod for running modded Minecraft servers. Each tool is a **module** you can
switch on or off. The **Core** gives staff alerts (in-game, Discord, log file), an action log,
report storage and a short player-activity history. Version 0.0.2 added the first module, **Lag
Detective**. Version 0.0.3 added **Crash Detective**. Version 0.0.4 splits the settings into one
commented file per tool and lets you write your own Discord messages, per event and per channel.
Version 0.0.5 adds **Block Log**: a lasting record of who placed, broke, blew up, killed or moved
what, that staff can search. Version 0.0.6 adds **rollback**: undo a griefer's damage with one command.
Version 0.0.7 adds **Playtime**: ranks, rewards and pay for active playtime. Version 0.2.0 adds **Minecraft 1.21.1**.
Version 0.3.0 adds **Status Card**: one Discord message that always shows how the server is doing.

- Pick the jar for your Minecraft version. Both have the same tools, commands and settings:

  | Your server | Jar | Java |
  |---|---|---|
  | Minecraft **1.20.1**, **Forge 47.x** (tested on 47.4.28) or **NeoForge 1.20.1** (tested on 47.1.106) | `servermultitool-0.3.0-mc1.20.1.jar` | 17 |
  | Minecraft **1.21.1**, **NeoForge 21.1** (tested on 21.1.268) | `servermultitool-0.3.0-mc1.21.1.jar` | 21 |
- **Server only.** Put the jar in the server's `mods/` folder. Players do not need it, and it does
  nothing if installed on a client.
- **spark** is optional. Lag Detective works without it and shows spark's speed numbers when it
  is installed.

## Install

1. Stop the server.
2. Copy the jar for your Minecraft version into the server's `mods/` folder (remove the old jar).
3. Start the server. The settings folder `config/servermultitool/` is written on first start (see
   [Config files](#config-files)). Coming from 0.0.3, your settings move over by themselves. Coming
   from 0.0.4, `block-log.json` is added and your other settings stay as they are. Coming from 0.0.5,
   your Block Log records are kept and `block-log.json` gets the new settings. Coming from 0.0.6,
   `playtime.json` is added. Coming from 0.2.1, `status-card.json` is added.
4. On a new server only Lag Detective and Crash Detective are on. Turn on Block Log, Playtime and Status
   Card if you want them: set `modules.block_log.enabled`, `modules.playtime.enabled` or
   `modules.status_card.enabled` to `true` in `config.json` and restart. A server that already has these settings keeps them as they are.

## Commands

`/servermultitool` (short form `/smt`):

| Command | What it does | Permission |
|---|---|---|
| `/smt modules` | List modules and whether each is running | `servermultitool.admin` |
| `/smt reload` | Reload the settings files. If a file can't be read, its old settings are kept and the reply names the file and line | `servermultitool.admin` |
| `/smt reports` | List the newest saved reports | `servermultitool.reports.view` |
| `/smt reports view <name>` | Show one report | `servermultitool.reports.view` |
| `/smt alert test` | Send a test alert to every alert channel | `servermultitool.admin` |
| `/smt alert test <event>` | Send a sample of one event's Discord message (title starts with "Test:") | `servermultitool.admin` |
| `/smt activity near <radius>` | Show recent player actions within `<radius>` blocks (1-64) of you | `servermultitool.admin` |
| `/smt lag investigate` | Start a Lag Detective check now | `servermultitool.admin` |
| `/smt lag status` | Current speed, whether an investigation is running, how many things are frozen | `servermultitool.admin` |
| `/smt lag frozen` | List frozen chunks and machines, each with an id and an [Unfreeze] button | `servermultitool.fix.apply` |
| `/smt lag unfreeze <id>` | Unfreeze one of them. Without an id: the same list | `servermultitool.fix.apply` |
| `/smt fix <token>` | Apply a suggested fix (what the fix buttons run; you rarely type it) | `servermultitool.fix.apply` |
| `/smt blocklog inspect` | Turn inspect mode on or off (players only) | `servermultitool.blocklog.lookup` |
| `/smt blocklog search <filters>` | Search the block log (see [Searching](#searching)) | `servermultitool.blocklog.lookup` |
| `/smt blocklog page <n>` | Show another page of your last result | `servermultitool.blocklog.lookup` |
| `/smt blocklog status` | Whether Block Log is on, records kept, database size, oldest record, queue | `servermultitool.blocklog.lookup` |
| `/smt blocklog tp <x> <y> <z> <world>` | Teleport to a result (what the clickable coordinates run; players only) | `servermultitool.blocklog.lookup` and `servermultitool.fix.apply` |
| `/smt blocklog rollback <filters>` | Preview undoing what the filters match (see [Rollback](#rollback)). Nothing changes until you confirm | `servermultitool.blocklog.rollback` |
| `/smt blocklog rollback confirm all` / `confirm skip` / `cancel` | Go ahead, go ahead but leave spots someone changed later, or drop the preview | `servermultitool.blocklog.rollback` |
| `/smt blocklog rollback stop` | Stop the rollback or undo that is running | `servermultitool.blocklog.rollback` |
| `/smt blocklog undo` (then `confirm all` / `confirm skip` / `cancel`) | Undo the newest rollback, after a preview | `servermultitool.blocklog.rollback` |

Playtime has its own commands:

| Command | What it does | Permission |
|---|---|---|
| `/activetime` | Your active time and what comes next | everyone |
| `/activetime top` | The most active players | everyone |
| `/afk` | Go AFK, or come back | everyone |
| `/activetime <name>` | Someone else's time. `/activetime player <name>` does the same, for a player whose name is also a command | `servermultitool.playtime.admin` |
| `/activetime set <name> <time>` / `add <name> <time>` | Change someone's time (like `10h` or `1h30m`). Never pays them | `servermultitool.playtime.admin` |
| `/activetime reset <name>` | Start someone over at 0. Ranks they have stay | `servermultitool.playtime.admin` |
| `/activetime resetmilestones <name>` | Give what they have reached again | `servermultitool.playtime.admin` |
| `/activetime status` | Which rank mod is used, and whether the salary is on | `servermultitool.playtime.admin` |

## Permissions

The mod uses the built-in permission system of Forge and NeoForge, so a permissions mod that hooks into it (for
example LuckPerms) can grant these nodes:

- `servermultitool.alerts.receive`: see staff alerts in chat
- `servermultitool.reports.view`: list and read reports
- `servermultitool.fix.apply`: apply suggested fixes, list and undo freezes
- `servermultitool.admin`: reload, module list, test alert, activity lookup, start and check Lag Detective
- `servermultitool.blocklog.lookup`: use `/smt blocklog` (inspect, search, page, status). Clicking a
  result's coordinates to teleport also needs `servermultitool.fix.apply`
- `servermultitool.blocklog.rollback`: roll back and undo. Separate from looking things up, because it changes the world
- `servermultitool.playtime.admin`: look up and change other players' active time

Without a permissions mod, every node falls back to an operator level
(`[permissions] fallbackOpLevel`, default 2). The server console always has full access.

## Config files

All settings live in the folder `config/servermultitool/`:

| File | What's in it |
|---|---|
| `config.json` | Settings every tool shares: permissions, alerts, Discord webhooks, activity, reports, which tools are on, and the `test` message |
| `lag-detective.json` | Lag Detective's settings and its Discord messages |
| `crash-detective.json` | Crash Detective's settings and its Discord messages |
| `block-log.json` | Block Log's settings, and the Discord message for rollbacks |
| `playtime.json` | Playtime's settings: AFK, ranks and rewards, salary |
| `status-card.json` | Status Card's webhook link, settings and the whole look of the card |

- The files are JSON with comments. Every setting has a comment above it saying what it does, what
  is allowed and the default.
- Webhook links live only in `config.json` and `status-card.json`, so don't share those two. The other
  tool files hold no links and are safe to share when asking for help.
- The first line, `_configVersion`, is used by the mod for automatic updates. Don't change it.
- A setting with a bad value falls back to its default with one warning in the server log.
- If a file can't be read (a missing comma, for example), the log and the `/smt reload` reply name
  the file and the line. That file keeps its old settings (or its defaults at startup) and the
  other files still load. The file is not changed; fix the line, or delete the file to get a fresh
  one.
- Most settings apply on `/smt reload`. Turning a tool on or off needs a restart.
- Comments you add yourself may be lost when the mod adds new settings.

**Coming from 0.0.3:** on the first start, the settings in `config/servermultitool.toml` move into
the new files, the old Discord webhook becomes a webhook named `main` (and the default), and the old
file is renamed `servermultitool.toml.old`. If the move fails, the server runs on defaults, keeps the
old file, and tries again on the next start.

### Shared settings (`config.json`)

| Key | Default | Meaning |
|---|---|---|
| `server` | empty | A short name for this server, used by `{server}` in Discord messages |
| `permissions.fallbackOpLevel` | 2 | Op level needed when no permissions mod answers (0-4) |
| `alerts.dedupeCooldownSeconds` | 300 | The same alert is not sent again within this time |
| `alerts.inGame.enabled` / `minSeverity` | true / WARNING | Chat alerts to online staff |
| `alerts.discord.enabled` / `minSeverity` | true / WARNING | Discord alerts (nothing is sent until a webhook is added) |
| `alerts.discord.webhooks` | `{}` | Your webhooks by name, e.g. `"main": "https://discord.com/api/webhooks/..."` |
| `alerts.discord.defaultWebhook` | empty | The webhook name used by messages that don't pick their own |
| `alerts.log.enabled` / `minSeverity` | true / INFO | Alerts written to `alerts.log` |
| `alerts.*.moduleOverrides` | `[]` | Per-module minimum severity, e.g. `["lag_detective=CRITICAL"]` |
| `activity.windowSeconds` | 300 | How long player actions are remembered (30-3600) |
| `activity.maxEntries` | 20000 | Most actions kept in memory (1000-200000) |
| `activity.positionSampleTicks` | 100 | How often player positions are noted (20-1200 ticks) |
| `activity.areaRadiusBlocks` | 48 | Radius used for "who was nearby" (16-512) |
| `reports.maxCount` | 200 | Most reports kept; the oldest are deleted (1-10000) |
| `reports.maxAgeDays` | 30 | Reports older than this are deleted (1-3650) |
| `modules.lag_detective.enabled` / `modules.crash_detective.enabled` | true | Turn a tool on or off (restart needed) |
| `modules.block_log.enabled` / `modules.playtime.enabled` / `modules.status_card.enabled` | false | Turn a tool on or off (restart needed); off on a new server |
| `discordMessages.test` | built-in | The test alert's Discord message (see [Custom Discord messages](#custom-discord-messages)) |

Severities are `INFO`, `WARNING` and `CRITICAL`.

## Lag Detective

Lag Detective works out **why** a server is slow and tells staff, in plain words, what to look at.
It is on by default and works with or without spark. It never changes anything by itself: fixes
only happen when staff click a button or run a command.

### What it watches

- **Sustained lag.** If ticks average over 50 ms (the server is under 20 TPS) for 10 seconds, it
  starts an investigation: for 30 seconds it times machines (block entities), mobs, chunks and
  each mod's work in the server tick, and ranks the biggest costs.
- **The slow slide.** Some servers don't fall over, they get a little slower every few minutes.
  Lag Detective watches the tick time over half an hour and sends an early warning (and an
  investigation) when it keeps climbing, even if the server has not yet become slow enough for
  the first rule.
- **Snapshots of what grew.** Every 5 minutes it counts mobs, items, machines and loaded chunks,
  and Java memory use. When a lag check ends it counts again and compares that with older ones and lists what grew
  most, for example "dropped items in one chunk went from 50 to 4,000".
- **The memory check.** If Java's memory is nearly full and garbage collection is busy, the report
  says it looks like a memory problem rather than one machine. If the server process keeps
  growing while Java's memory looks normal, it says something outside Java (often a mod's native
  code) is growing. A restart is only ever suggested in words, never done.

### What a report contains

A ranked list of suspects. A line about a chunk, or about everything of one type, gives the place of the costliest
thing there. At most 50,000 things are timed one by one; on a busier server the rest are added up by type and area, and
the report says so. Each one says what it is (a mob type, a machine type, a chunk, a mod),
which mod it belongs to, where it is, its share of tick time, what grew, how sure Lag Detective is,
which players are nearby or touched it last, and which fixes can help. Players are listed as
"nearby", never as the cause. If something could not be measured on your setup, the report says so.
If spark is installed, it ends with a pointer to `/spark profiler` for a deeper look.

Alerts go to the normal channels (in game with fix buttons, Discord with the fixes described in
words, and `alerts.log`). The full report is saved in `servermultitool/reports/`.

A check started by staff on a healthy server is not an alarm: the reply says the server looks
healthy and lists the biggest costs. These **INFO** results go to the person who asked, the log
and the report folder, and **never to Discord**.

### Fresh dropped items

Breaking a big chest spills thousands of items for a few seconds while players pick them up. That
can look like lag but fixes itself. If an automatic investigation finds mostly freshly dropped
items on top, Lag Detective stays quiet (one console line), waits 60 seconds and checks again. It
only alerts if the server is still slow then. From spill to result that takes about 90 seconds:
the 60-second wait plus the re-check run. A manual check is never held back; its report just notes
that most of the items were dropped very recently.

### Fixes

Alerts carry fix buttons. Each button works once and expires after 10 minutes. Using them needs
`servermultitool.fix.apply`. A fix is only offered when it can act on that suspect, and every
applied fix goes to `actions.log`.

| Fix | What it does | Asks "are you sure?" |
|---|---|---|
| Clear items | Removes dropped items and XP orbs in the 3x3 chunks around the hotspot. This is permanent, including items players dropped | Yes |
| Cull mobs | Removes most mobs of one type in the area, leaving a few (`cullLeave`) | Yes |
| Freeze chunk | Stops everything in one chunk from ticking | Yes |
| Freeze machine | Stops one block entity from ticking, without breaking it | No |
| Teleport | Takes the staff member to the hotspot (players only, not the console) | No |

Freezing only stops ticking. Nothing is deleted. A frozen thing stays frozen when the chunk
unloads and loads again, until you click [Unfreeze] or run `/smt lag unfreeze <id>` (both are in `/smt lag frozen`).
**Freezes do not survive a server restart.**

**Never removed** by clear or cull: named mobs, tamed or owned animals, leashed mobs, mobs that
are riding or being ridden, items in item frames, armor stands and what they hold, players and
bosses. You can protect more with `protectedEntityTypes`.

### Settings (`lag-detective.json`)

| Key | Default | Range | Meaning |
|---|---|---|---|
| `sustainedMsptThreshold` | 50 | 20-1000 | Average tick time (ms) that counts as lagging. If `/tick rate` (1.21.1) changes the speed, this limit moves along |
| `sustainedSeconds` | 10 | 3-300 | Seconds the server must lag before an investigation starts |
| `trendWindowMinutes` | 30 | 10-240 | Minutes watched for a slow slide in speed |
| `trendDropTps` | 3.0 | 0.5-15.0 | TPS drop over the window that starts an investigation |
| `trendRiseMspt` | 15.0 | 1.0-1000.0 | How much slower (ms) each tick must get over the window to warn early |
| `trendMinMspt` | 20.0 | 1.0-1000.0 | Ticks must take at least this long (ms) before getting slower counts |
| `investigationSeconds` | 30 | 10-300 | Seconds an investigation measures |
| `cooldownMinutes` | 10 | 1-1440 | Minutes before the next automatic investigation |
| `snapshotIntervalMinutes` | 5 | 1-60 | Minutes between world snapshots |
| `criticalTps` | 15.0 | 1.0-19.5 | TPS below which a lag source counts as critical |
| `criticalSharePercent` | 40 | 5-100 | Percent of tick time one source must use to count as critical |
| `fixTokenMinutes` | 10 | 1-120 | Minutes a fix button stays valid |
| `cullLeave` | 5 | 0-1000 | Mobs left alive per group when culling |
| `protectedEntityTypes` | `[]` | list | Entity ids (`minecraft:villager`) or tags (`#minecraft:raiders`) that fixes never touch |
| `freshItemGraceSeconds` | 60 | 0-600 | How long freshly dropped items may be waited on before alerting; 0 turns the wait off |

## Crash Detective

Crash Detective tells staff, in plain words, **what went wrong when the server goes down**: which
mod, what it was doing, where, and which players were nearby. It is on by default. It never
restarts, kills or changes anything by itself, and it never delays the shutdown by more than a
few seconds. Vanilla's own crash report is always still written, unchanged.

### Crashes

- **At crash time** you get a short critical alert (Discord and `alerts.log`) naming the most
  likely mod and where it happened. The note is saved to disk first, then the alert is sent.
- **On the next start** the full report is saved in `servermultitool/reports/`: the likely mod
  with runners-up (each marked certain, likely or possible), what and where, players nearby,
  recent speed, memory, uptime and the last log lines.
- **Repeat count:** both the alert and the report say things like "3rd crash like this in 2
  days", so a crash loop is named. Nothing is switched off for you.

### Freezes

A freeze is when no tick finishes for a long time. The server is still running but stuck, so
vanilla writes nothing. Crash Detective watches for this and alerts **while the server is still
frozen**:

1. **Frozen** after about 15 seconds, naming what it is stuck on and where.
2. **Still frozen** a little later, if it has not come back.
3. **Recovered after N seconds**, as a warning, if it comes back.

If your server uses vanilla's watchdog (`max-tick-time` in `server.properties`, 60 seconds by
default), the "still frozen" alert is sent before the watchdog would stop the server (at half of
`max-tick-time` at the latest), so it is not lost. If the watchdog does stop the server, that
gets its own alert, and the full report follows on the next start. A freeze that ends in a
watchdog stop or a kill counts once, together with freezes like it, for the repeat count.

### Hard kills

When the server is killed with no clean stop and no crash report (out of memory kill, power loss,
a panel "Kill"), the next start writes a "previous run ended unexpectedly" report from the last
saved health snapshot.

- **Quiet if healthy:** if nothing looked wrong, the report is saved without an alert, so a
  normal panel "Kill" does not page anyone.
- **Warning if there were signs:** memory almost full, a freeze recorded, or a very slow last
  tick lead to an alert.

### Players are never blamed

Players appear only as "nearby", always with a note that they are not blamed.

### Files in `servermultitool/crash/`

- `run.marker`: exists while the server runs, removed on a clean stop. If it is still there at
  start, the last run ended unexpectedly.
- `snapshot.properties`: the latest health snapshot (speed, memory, players), used to explain a
  hard kill.
- `crash-note.txt` and `freeze-note.txt`: the quick notes saved at crash or freeze time, turned
  into full reports on the next start.
- `history.tsv`: one line per crash or freeze, used for the repeat count.

These files are plain text and safe to delete while the server is stopped (deleting `history.tsv`
resets the repeat counts). Reports go to `servermultitool/reports/` and
alerts to `servermultitool/logs/alerts.log`, as for Lag Detective.

### Settings (`crash-detective.json`)

| Key | Default | Range | Meaning |
|---|---|---|---|
| `freezeSeconds` | 15 | 5-600 | Seconds without a finished tick before the server counts as frozen |
| `stillFrozenSeconds` | 60 | 10-3600 | Seconds into a freeze before the "still frozen" alert (earlier if the watchdog limit is half that) |
| `snapshotIntervalSeconds` | 60 | 10-3600 | Seconds between saved health snapshots used to explain a crash |
| `crashFlushSeconds` | 3 | 0-10 | Seconds a crash may delay shutdown to save its note and send the alert |
| `repeatWindowDays` | 7 | 1-90 | Days within which the same crash or freeze counts as a repeat |
| `memoryFullPercent` | 90 | 50-100 | Percent of max memory that counts as a crash sign after a hard kill |
| `crashSignMspt` | 50.0 | 1.0-10000.0 | Last tick time (ms) that counts as a crash sign after a hard kill |

### Testing it (not for live servers)

`/smt crashtest` exists only when the server is started with `-Dservermultitool.crashtest=true`.
It can crash or freeze the server on purpose, so it is for testing only. **Never enable it on a
live server.** Without that option the command does not exist.

## Block Log

Block Log answers "who did this?" when something is griefed, stolen or blown up. It keeps a record
on disk of what players (and the machines and explosions they cause) do to the world, and staff
look it up in game or from the console. It is off on a new server: turn it on with
`modules.block_log.enabled` in `config.json` (restart needed). It never changes the world by itself:
only a [rollback](#rollback) that staff preview and confirm does.

### What is recorded

- **Blocks placed and broken** by players, and by machines that use the loader's normal block events
  (quarries, block breakers, deployers).
- **Buckets and fire:** pouring water or lava from a bucket, scooping it up again, and lighting fire
  with flint and steel or a fire charge.
- **Explosions:** every block a blast destroys, as one line per blast. TNT is credited to the player
  who lit it, otherwise `#tnt`. A creeper shows as "creeper (targeting <player>)", otherwise
  `#creeper`. Other blasts show what exploded, otherwise `#explosion`.
- **Kills and deaths:** every player death (and what killed them), and players killing players,
  named mobs, tamed or owned animals and villagers, with the weapon. Ordinary mob kills are not
  recorded, so mob farms don't flood the log. Add more with `alwaysLogKilledEntities`.
- **Commands** players type, with where they stood. **Private commands** (messages and passwords,
  see `privateCommands`) keep only the command's name, never what follows it. Console and command
  block commands are not recorded.
- **Containers:** items a player puts into or takes out of a chest, barrel, shulker box, furnace,
  hopper, modded storage or machine. One line per item when the screen closes, so moving items back
  and forth doesn't flood the log. **Ender chests** count too, marked as that player's own ender
  chest, so you can follow a stolen item into it.

Not recorded: chat, fire spreading, water and lava flowing, items dropped and picked up, hoppers
and pipes moving items, tools changing blocks (stripping logs, tilling, paths), donkeys and chest
minecarts, crafting tables and other screens with no storage of their own, and item backpacks.

What was inside a broken or blown-up chest is saved (since 0.0.6) so a rollback can put it back,
unless the player broke a block they had placed themselves.

### Inspect mode

`/smt blocklog inspect` turns it on; run it again to turn it off. While it is on:

- **Left-click a block:** what was placed, broken or blown up at that spot, newest first.
- **Right-click a container:** what was put in and taken out.
- **Right-click any other block:** the history of the spot next to the side you clicked (handy for
  water, lava and fire).

Nothing breaks, opens or gets used while inspecting. Inspect mode turns off when you log out.

### Searching

`/smt blocklog search <filters>`, with any of these filters (separated by spaces):

| Filter | What it does |
|---|---|
| `player:<name>` | One player. Also `#creeper`, `#tnt`, `#explosion` and machine names like `#<name>` |
| `time:<n><s/m/h/d/w>` | How far back, e.g. `time:30m`, `time:12h`, `time:3d`, `time:2w` (default 3 days) |
| `radius:<n>` | Blocks around you, 1-100 (default 10) |
| `at:<x>,<y>,<z>,<world>` | Search around this spot instead of around you, e.g. `at:120,64,-30,overworld` |
| `action:<word>` | `place`, `break`, `explosion`, `kill`, `death`, `command`, `put`, `take` or `container` (put and take). Can be given more than once |
| `block:<id>` / `item:<id>` | One block or item, e.g. `block:chest`, `item:minecraft:diamond` |

Examples:

- `/smt blocklog search time:2h` : everything within 10 blocks of you in the last 2 hours.
- `/smt blocklog search player:Steve item:diamond` : every diamond Steve moved, anywhere, in the
  last 3 days.
- `/smt blocklog search action:break action:explosion radius:30 time:1d` : blocks broken or blown up
  near you today.
- `/smt blocklog search player:#creeper time:1w` : creeper blasts in the last week.

Good to know:

- **`player:` with no `radius:` or `at:` searches everywhere**, in every world. That way you can
  follow a stolen item from the chest to the thief's ender chest, wherever it is. Add `radius:` to
  search only around you.
- **The radius includes height:** `radius:10` covers 10 blocks up and down as well, as a box.
- `player:` also finds creeper blasts aimed at that player; those lines say "creeper (targeting
  ...)", never that the player did it.
- **Tab-complete** works: it suggests the filter names, the `action:` words and the names of online
  players after `player:`.
- From the console, `player:` or `at:` is needed (the console has no position).
- Results come back a moment later; the search runs in the background, not on the server tick.

### Results

- Newest first, 10 lines per page. Each line says how long ago, who, what and where, for example
  `2h ago  Steve broke minecraft:chest  (120, 64, -30)`.
- `/smt blocklog page <n>` shows another page of your last result (kept for 10 minutes).
- A search reads at most the newest **2,000 records**. If there are more, the last page says so;
  narrow the search (a shorter `time:`, a smaller `radius:`, or `action:` filters).
- **Teleport:** the coordinates in a result are clickable for players who also have
  `servermultitool.fix.apply`. A click takes you to a safe spot there and is written to
  `actions.log`.
- `/smt blocklog status` shows whether Block Log is on, how many records are kept, the database
  size, the oldest record, and how many records are waiting to be saved or were dropped.

### Rollback

`/smt blocklog rollback <filters>` undoes what the filters match: broken and blown-up blocks come back
with their contents, placed blocks are removed, stolen items go back into the chest, and items put in
are taken out again.

The filters are the same as for a search. A rollback always needs `time:`, and either `player:` or an
area (`radius:` or `at:`). Examples:

- `/smt blocklog rollback player:Griefer time:2h` : everything Griefer did in the last 2 hours.
- `/smt blocklog rollback player:#creeper radius:30 time:1h` : creeper holes near you.
- `/smt blocklog rollback player:Griefer time:1d action:take` : only return what Griefer took.

**You always see a preview first.** It says how many blocks and items would change and how many spots
someone else changed since. Then choose (buttons in chat, or type it):

- **Restore all** (`confirm all`): change every spot.
- **Skip changed spots** (`confirm skip`): leave the spots someone changed later as they are.
- **Cancel** (`cancel`). A preview also runs out by itself after 5 minutes.

**Undo:** `/smt blocklog undo` puts back what the newest rollback changed, with the same kind of
preview. The last 5 rollbacks can be undone, newest first.

Good to know:

- Big rollbacks are spread over many ticks so the server keeps running. `/smt blocklog rollback stop`
  stops one; what was done is kept and can be undone.
- When a rollback or undo ends, the worlds it changed are saved to disk straight away, like
  `/save-all flush`.
- **If the server crashes during a rollback**, the world can lose part of it. The next rollback then
  tells you to run `/smt blocklog undo` first. Confirm that undo, then run the rollback again.
- A rollback **never takes items away from the griefer**. Their copy stays with them. If someone picked
  up the items a broken chest dropped, rolling back the chest gives a second set.
- The player's **own chests and blocks** are left alone, and so are ender chests. Something stolen from
  someone else and put in the griefer's own chest goes back to where it came from, but items *others*
  put into the griefer's own chest are not returned.
- Records from before 0.0.6 have no saved contents: those chests come back empty, and items come back
  without enchantments or names. The preview says how many.
- Every rollback and undo is written to the block log and `actions.log`, and sent as a staff alert
  (with a Discord message you can change, see [below](#custom-discord-messages)).
- **Going back to 0.0.5:** searches that reach a rollback or undo record fail on the old version.

### Settings (`block-log.json`)

| Key | Default | Range | Meaning |
|---|---|---|---|
| `retentionDays` | 14 | 1-3650 | Days records are kept. Older ones are deleted in the background, about once an hour |
| `logBlocks` | true | | Record blocks placed and broken (including buckets and fire) |
| `logKills` | true | | Record kills and player deaths |
| `logCommands` | true | | Record the commands players type |
| `logExplosions` | true | | Record the blocks explosions destroy, and what set them off |
| `logContainers` | true | | Record items put into and taken out of containers |
| `privateCommands` | `msg`, `tell`, `w`, `whisper`, `teammsg`, `tm`, `r`, `reply`, `pm`, `dm`, `mail`, `login`, `l`, `register`, `reg`, `changepassword`, `password` | list | Commands that keep only their name, written without the `/` |
| `alwaysLogKilledEntities` | `[]` | list | Extra mobs whose killing by a player is recorded, as ids or tags, e.g. `["minecraft:cow", "#minecraft:raiders"]` |
| `ignoredWorlds` | `[]` | list | Dimensions not recorded at all, e.g. `["minecraft:the_nether"]` |
| `defaultSearchDays` | 3 | 1-3650 | Days a search looks back when it has no `time:` |
| `defaultSearchRadius` | 10 | 1-100 | Blocks a search covers around you when it has no `radius:` |
| `saveContents` | true | | Save what was inside broken or blown-up blocks and the full details of moved items, so a rollback can put them back |
| `contentsMaxMB` | 500 | 1-1000000 | Most space saved contents and undo data may use. When full, the oldest contents are dropped first; those blocks still roll back, but empty |
| `contentsMaxKBPerBlock` | 256 | 1-16384 | Most space the contents of one block may use (compressed) |
| `rollbackMaxRecords` | 200000 | 1-10000000 | Most records one rollback may change. Above it, narrow the filters |
| `rollbackMillisPerTick` | 2 | 1-50 | Milliseconds of each 50 ms tick a running rollback may use. Higher is faster but can lag the server |

**Private commands:** add your server's own message and reply commands to `privateCommands` (for
example a chat mod's `/mail` or `/helpop`), so what people write is never stored.

Turn Block Log on or off with `modules.block_log.enabled` in `config.json` (restart needed).

### Disk space

On the live test, about 5,200 records (mostly blocks from big blasts) took **1.5 MB**, roughly
300 bytes a record. As a rough guide, a busy server that logs 50,000 records a day keeps about
700,000 records over the default 14 days, around 200 MB. `/smt blocklog status` shows the real
size; lower `retentionDays` or turn off what you don't need to keep it smaller.

### The bundled SQLite

- The database is SQLite. Its driver (`sqlite-jdbc` 3.50.3.0) is **inside the mod jar**, so there
  is nothing extra to install. That is why the jar is about 14 MB.
- If another mod also bundles `sqlite-jdbc` the same way (jar-in-jar), the loader picks only one copy:
  the newest version that every mod accepts. Block Log accepts 3.45 up to (not including) 4.0. If
  another mod ships its own copy loose in its jar instead, or needs a version outside that range,
  the server may refuse to start or Block Log may say its database could not be opened. The log
  names the mods involved.
- The driver unpacks a small native file into the system's temp folder when it starts. On servers
  whose temp folder does not allow running files (some Linux hosts), Block Log says its database
  could not be opened. Fix: add `-Dorg.sqlite.tmpdir=<a folder the server can write to>` to the
  Java start options (for example in `user_jvm_args.txt`).
- If the database can't be opened or written, Block Log logs one clear warning, stops recording and
  the server carries on. Lookups then say why Block Log is unavailable.
- On a hard kill, at most the last second or two of records can be lost.

### Moving the world to another Minecraft version

The records move along and stay searchable. Rollback leaves out everything recorded on the other version and says how many
changes that were, and rollbacks made before the move cannot be undone any more: blocks and items are stored differently
in each Minecraft version, so putting old ones back could damage the world. Rolling back what happened since the move
works as usual.

SMT 0.1.1 and older don't know this rule. If you ever take a world back from 1.21.1 to 1.20.1, use SMT 0.2.0 or newer
there too.

### Known limits

- **Dispensers** pouring water or lava, and **modded fluid containers that aren't buckets**, are not
  recorded.
- On Minecraft 1.21.1, **machines that use a bucket** without going through a normal right-click are not recorded either.
- **Building wands** and similar tools that place a block which isn't their own item are not
  recorded.
- **Machines** (mods' fake players) are shown by their fake player's name (search them with
  `player:#<name>`), without the mod they belong to. Machines that don't use the loader's normal block events can't be seen at all.
- **Explosion credit** only comes from what the game knows. If the game doesn't know who lit the
  TNT (a dispenser or a redstone circuit), it shows as `#tnt`.
- If a **hopper drains a chest** while you pick up the same item from it, part of that can show as a
  take by you.
- **Big blasts** can fill the 2,000-record search limit on their own. Use `action:` filters (for
  example `action:put action:take`) to look past them.
- **Custom names** of mobs and items are not stored: a named pet shows as `minecraft:wolf`, a renamed
  sword as `minecraft:diamond_sword`.
- **Private commands** keep only the command's name. The default list covers the common message and
  password commands; add your server's own (reply, mail or staff-chat commands) to
  `privateCommands`.
- Containers opened without clicking a block (remote terminals, some modded screens) are not
  recorded. On some machines, right-click in inspect mode shows an empty item history for blocks
  like pipes.

## Playtime

Counts how long players are really active, and gives ranks, rewards and pay for it. It is off on a new server: turn it on
with `modules.playtime.enabled` in `config.json` (restart needed). Once on, it only counts until you add milestones or
a salary.

### What counts as active

- A player goes AFK after `afkAfterSeconds` (5 minutes) without activity, or with `/afk`. Time stops until they are back.
- Activity is turning the camera, switching hotbar slots, sneaking, clicking different slots in a chest, machine or
  inventory, writing in chat or typing a command. Walking, being pushed by water, holding a key or mouse button and
  clicking the same slot over and over are not, so simple AFK machines don't work.
- Idle time before someone is marked AFK waits: it counts toward ranks and pay only once they do something. It never adds
  up to more than one `afkAfterSeconds`, even when a player keeps leaving and rejoining.
- **Another mod with its own `/afk`** keeps its command. Playtime marks the player AFK too.
- **NeoEssentials** shares its AFK state with Playtime both ways, so its player list tag and messages match who is earning
  time. It then sends the messages, and Playtime stays quiet. Set `trackMovement` and `trackInteractions` to false in
  NeoEssentials' `config.json`; otherwise it shows players in water pools and autoclickers as active (they earn nothing
  either way). Playtime warns about this in the log.

### Ranks and rewards

Example for `playtime.json`:

```json
"ranks": { "mod": "auto", "giveCommand": "" },
"milestones": [
  { "time": "10h", "rank": "member", "message": "&aYou are a member now!" },
  { "time": "25h", "commands": ["give {player} minecraft:cake"], "message": "&eEnjoy the cake!" },
  { "time": "50h", "rank": "veteran" }
]
```

- `rank` is the rank's id in **FTB Ranks** or the group's name in **LuckPerms**. Make the rank there first. `auto` uses FTB
  Ranks if it is installed, else LuckPerms.
  On Minecraft 1.21.1 use FTB Ranks: the newest LuckPerms for that version (5.4.140) has a bug of its own with current
  NeoForge 21.1 versions and stops players from joining, with or without SMT.
- **Another rank mod:** put its command in `giveCommand`, like `"setrank {player} {rank}"`.
- Each milestone is given once. A rank you take away by hand stays away.
- **Without a rank mod** (or `giveCommand`), milestones that give a rank wait, with their message and commands. The log
  says so once.
- A milestone without a rank is remembered by its time, so changing the time gives it to everyone again.

### Salary

```json
"salary": {
  "enabled": true,
  "every": "15m",
  "payCommand": "eco give {player} {amount}",
  "message": "&aSalary: +${amount}",
  "amounts": { "member": 10, "veteran": 25 }
}
```

- Use your money mod's own command in `payCommand`, and try it in the console first.
- A player with several ranks gets the highest amount. A player without a listed rank gets nothing.
- `/activetime set` and `add` never pay: the pay clock moves along.

### Other settings (`playtime.json`)

| Key | Default | Range | Meaning |
|---|---|---|---|
| `afkAfterSeconds` | 300 | 30-86400 | Seconds without activity until AFK |
| `afkMessages` | true | | Tell everyone when someone goes AFK and comes back (left to NeoEssentials when it does that) |
| `cameraTurnDegrees` | 5 | 0.5-90 | How far the camera must turn to count |
| `removeIdleTimeBeforeAfk` | false | | Take the idle time before AFK off again instead of counting it later |
| `saveIntervalSeconds` | 300 | 10-3600 | Seconds between saves. Ranks, paychecks and leaving save right away |

Turn Playtime on or off with `modules.playtime.enabled` in `config.json` (restart needed).

### Coming from the Playtime Tracking mod

With the server off, copy `<world>/playtimetracking/players.json` to `servermultitool/playtime/players.json`, remove the old
mod, and set up `playtime.json`. Times and given ranks are kept. Idle time the old mod held back is cut down to one AFK
time (since 0.0.8).

### Known limits

- Time counts once every 20 game ticks, so it runs slower while the server lags.
- `/activetime resetmilestones` doesn't repeat the message and commands of a rank the player still has.

## Status Card

Keeps one Discord message up to date with how your server is doing: online or offline, players, uptime, version, speed,
and today's chat, players and peak. It edits that same message instead of posting new ones. When the server stops or
crashes the card turns red. You need a webhook, not a bot, and no other mod.

### Setting it up

1. In Discord, open the settings of the channel the card goes in → **Integrations** → **Webhooks** → **New Webhook**.
   The card shows the name and picture you give it there. Then **Copy Webhook URL**.
2. Set `modules.status_card.enabled` to `true` in `config.json`.
3. Paste the link into `"webhook"` in `status-card.json`, and fill in `"address"` if you want it on the card. The title is
   `server` in `config.json`.
4. Restart the server.

**Don't share `status-card.json`:** it holds the link, and anyone who has the link can post in your channel.

### Changing how it looks

The whole card is written out in `status-card.json`, once for `online` and once for `offline`. Edit it and run
`/smt reload`: the card in Discord changes right away. If there is a mistake in the file, the reply names the line and the
old look stays.

| Part | What it is |
|---|---|
| `message` | Plain text above the card |
| `title`, `titleLink` | The top line, and a web page it opens |
| `color` | The stripe on the left, as `#RRGGBB` |
| `lines` | Plain lines of text, one entry per line |
| `boxes` | Titled boxes, up to 25. `"inline": true` puts boxes side by side, up to three in a row |
| `smallPicture`, `bigPicture` | Links to pictures: top right corner, bottom |
| `footer`, `footerIcon`, `showTime` | The bottom line, a tiny picture next to it, and the time of the last update |

Leave a text empty (`""`) or a list empty (`[]`) to hide it. For example, a card with plain lines only:

```
"lines": [
  "Online Players: {online_players}",
  "TPS: {TPS}   MSPT: {MSPT}"
],
"boxes": [],
```

### What you can put on it

Capitals don't matter. A line or box is left out while everything it would fill in is empty.

| Write | Shows | While offline |
|---|---|---|
| `{server}`, `{address}` | `server` in `config.json`, and `address` | yes |
| `{motd}` | The server list message | yes |
| `{online_players}` | `3/20` | empty |
| `{player_count}`, `{max_players}` | `3`, `20` | empty |
| `{player_names}` | `Alex, Steve, +4 more` | empty |
| `{tps}`, `{mspt}` | `20`, `5.2 ms` (recent average) | empty |
| `{memory_used}`, `{memory_max}` | `4.1 GB`, `10 GB` | empty |
| `{uptime}` | `2 h 5 min` | empty |
| `{started}`, `{stopped}` | `2 hours ago`, kept right by Discord | only `{stopped}` |
| `{world_day}`, `{weather}` | `152`, `Rain` (Overworld) | empty |
| `{loader}`, `{minecraft}`, `{mods}` | `NeoForge 21.1.268`, `1.21.1`, number of mods | yes |
| `{chat_today}`, `{players_today}` | `12 chat messages`, `4 players` | yes |
| `{peak_today}`, `{chat_today_number}`, `{players_today_number}` | `3`, `12`, `4` | yes |

### Other settings (`status-card.json`)

| Key | Default | Range | Meaning |
|---|---|---|---|
| `webhook` | empty | | The webhook link. Empty = no card. The alert webhooks in `config.json` are not used |
| `address` | empty | | For `{address}` |
| `refreshSeconds` | 60 | 30-3600 | How often the card updates |
| `timeZone` | empty | | When "today" starts over, e.g. `America/New_York`. Empty = the server machine's own |
| `maxPlayerNames` | 20 | 1-100 | How many names `{player_names}` lists |

### Known limits

- If the server is killed or its machine dies, nothing can update the card: it stays green until the next start. The time at
  the bottom shows it is old.
- A webhook can only edit its own messages. With another webhook a new card is posted; delete the old one yourself.
- Nothing on the card can ping anyone, and webhooks can't have buttons.

## Files

All under the server folder:

- `servermultitool/logs/alerts.log`: every alert sent to the log channel
- `servermultitool/logs/actions.log`: actions staff took through the mod
- `servermultitool/reports/`: saved reports, named `<date>_<time>_<module>.txt`
- `servermultitool/crash/`: Crash Detective's working files (see above)
- `servermultitool/blocklog/blocklog.db`: Block Log's database (with `blocklog.db-wal` and
  `blocklog.db-shm` next to it while the server runs)
- `servermultitool/playtime/players.json`: active time per player (`players.json.bak` is the save before)
- `servermultitool/status-card/state.json`: which Discord message is the card, and today's numbers (no link in it)

The `servermultitool/` folder is created the first time something is written.

## Discord alerts

You only need a webhook, not a bot. **Nothing is sent to Discord until you add one.**

1. In Discord, open the channel's settings → **Integrations** → **Webhooks** → **New Webhook**,
   then **Copy Webhook URL**.
2. In `config/servermultitool/config.json`, under `alerts.discord`, add it with a name and make it
   the default:

   ```
   "webhooks": {
     "main": "https://discord.com/api/webhooks/..."
   },
   "defaultWebhook": "main"
   ```

   For more channels, add more names, with a comma after every line but the last:
   `"main": "...", "staff": "..."`.
3. Run `/smt reload`, then `/smt alert test`.

The webhook links are never written to logs, chat or reports; warnings only show the name. Anyone who
has a link can post to your channel, so don't share `config.json`. Discord alerts describe suggested
fixes in plain words; fixes are only applied in game by staff.

## Custom Discord messages

Every alert has its own Discord message under `discordMessages` in the file of the tool that sends
it. Each one has five parts:

| Part | Default | Meaning |
|---|---|---|
| `enabled` | true | Off sends nothing to Discord for this event (chat and the log are not affected) |
| `webhook` | empty | Which webhook name gets it. Empty = `defaultWebhook` |
| `ping` | empty | A line above the message, e.g. `<@&123456789012345678>` for a role or `<@123456789012345678>` for a user |
| `title` | empty | Your own title. Empty = the built-in one |
| `text` | empty | Your own text. Empty = the built-in one |

- **Placeholders:** write `{name}` to fill in a value. Every message has `{server}` (the `server`
  name in `config.json`), `{title}` (the built-in title), `{details}` (the built-in text) and
  `{fixes}` (the suggested fixes). Unknown placeholders are left as they are, with one warning in
  the log.
- **The fixes and the footer are never lost:** if your text leaves out `{fixes}`, the fixes are still
  shown under it.
- **Pings:** only mentions written in the `ping` line notify anyone. A mention in the title or the
  text shows but notifies nobody. `@everyone` and `@here` work only when you type them in the ping
  line yourself. Nobody is pinged by default.
- **Severity still applies:** a message is only sent if its alert passes `alerts.discord.minSeverity`
  (WARNING by default), so INFO events like `startupClean` need it set to INFO.
- **Try it:** `/smt alert test <event>` sends a sample of that event's message to its webhook,
  with the title starting "Test:". It skips the repeat filter and the severity setting, but not
  `enabled` or a missing webhook; the reply says what happened.

Tip: set `server` in `config.json`, otherwise a title like `{server} crashed: {mod}` starts with
"crashed:".

### Events and their extra placeholders

| File | Event | Built-in title | Extra placeholders |
|---|---|---|---|
| config.json | `test` | Test alert | none |
| crash-detective.json | `crash` | Server crashed | `{mod}` `{cause}` `{where}` `{repeats}` |
| | `watchdog` | Server stopped by the watchdog after N s | `{seconds}` `{mod}` `{stuck}` `{where}` `{repeats}` |
| | `frozen` | Server frozen for N s | `{seconds}` `{stuck}` `{player}` `{repeats}` |
| | `stillFrozen` | Server still frozen after N s | `{seconds}` `{stuck}` `{player}` `{repeats}` |
| | `recovered` | Server recovered after N s | `{seconds}` `{stuck}` |
| | `startupCrash` | Server crashed on its last run | `{mod}` `{cause}` `{report}` |
| | `startupCrashDetails` | Details ready for the last crash | `{mod}` `{cause}` `{report}` |
| | `startupFreezeKilled` | Server froze and was stopped on its last run | `{stuck}` `{report}` |
| | `startupWatchdog` | Server froze and the watchdog stopped it on its last run | `{stuck}` `{report}` |
| | `startupHardKillSigns` | Server ended unexpectedly on its last run | `{signs}` `{report}` |
| | `startupHardKillQuiet` | Previous run ended unexpectedly (log only, never sent to Discord) | `{report}` |
| | `startupClean` | Previous run ended cleanly | `{report}` |
| lag-detective.json | `lagTrend` | Server is getting slower | `{mod}` `{percent}` `{where}` `{mspt}` `{report}` |
| | `lagSustained` | Server is lagging | `{mod}` `{percent}` `{where}` `{mspt}` `{report}` |
| | `lagManual` | Lag check result | `{mod}` `{percent}` `{where}` `{mspt}` `{report}` |
| | `lagHealthy` | Lag check: the server looks healthy (never sent to Discord) | `{mod}` `{percent}` `{report}` |
| block-log.json | `rollback` | Rollback by N / Rollback undone by N | `{staff}` `{player}` `{count}` |

What they mean: `{mod}` the suspected mod; `{cause}` the mod and what in it went wrong; `{where}`
the dimension and position; `{repeats}` "Nth crash like this in N days", or empty; `{seconds}` how
long the freeze lasted; `{stuck}` what the server was stuck in; `{player}` a nearby player (never
blamed); `{signs}` the warning signs; `{percent}` the suspect's share of tick time; `{mspt}` the
average tick time; `{report}` the report file name.

Example (in `crash-detective.json`):

```
"crash": {
  "enabled": true,
  "webhook": "staff",
  "ping": "<@&123456789012345678> the server crashed",
  "title": "{server} crashed: {mod}",
  "text": "{details}"
}
```

## Testing

**0.3.0:** 1,210 automatic tests pass on both versions. All five tools were checked on real servers with Minecraft 1.21.1, Forge
1.20.1 and NeoForge 1.20.1. The Status Card was also checked through crashes, a frozen server, and Discord being down or very slow.

**0.2.1:** 1,114 automatic tests pass on both versions. AFK detection was checked with six simulated players at once on
1.20.1 (Forge) and on 1.21.1 next to NeoEssentials 1.0.8.

**0.2.0:** 1,100 automatic tests pass on both versions, and all four tools were checked on real servers with Minecraft 1.20.1
(Forge and NeoForge) and 1.21.1 (the oldest NeoForge 21.1 and a current one), also next to about 200 mods in the Better MC BMC5
modpack. There, 11 kinds of storage were blown up and rolled back with the same contents.

The numbers below are from 0.1.1 on Minecraft 1.20.1.

Besides its 1,073 automatic tests, 0.1.1 was tested on a copy of a real player world from a large farming modpack
(Forge 1.20.1): ten real bases, 3,034 chunks and about 245,000 machines, with nobody online.

### Does Lag Detective blame the right thing?

Each thing it blamed was frozen, and the tick time was measured before, during and after. If SMT says something costs
25%, freezing it should win back about 25%. These are all the results where SMT's number was 8% or more:

| Base | Blamed | SMT said | Really went away |
|---|---|---|---|
| 1 | Item pipes | 25.7% | 24.8% |
| 1 | Laggiest chunk | 19.0% | 19.2% |
| 1 | Second chunk | 12.3% | 11.7% |
| 2 | Chunk A | 10.7% | 9.8% |
| 2 | Chunk B | 10.2% | -6.2% |
| 2 | Item pipes | 9.8% | 5.8% |
| 2, repeated | Item pipes | 16.6% | 17.9% |
| 2, repeated | Chunk B | 16.1% | 15.2% |
| 2, repeated | Chunk A | 9.8% | 11.6% |
| 3 | Train signals | 16.4% | 13.6% |
| 4 | Pulse timers | 13.4% | 14.5% |
| 4 | Storage barrels | 11.7% | 10.3% |
| 4 | Item pipes | 10.6% | 7.3% |
| 10 | Hoppers | 8.4% | 7.4% |
| All ten together | Item pipes | 9.5% | 9.0% |

The one clear miss (chunk B, -6.2%) did not happen again when base 2 was repeated. Below about 5% the result drowns in the
server's normal ups and downs, so treat small shares in a report as a hint.

### Does it find lag that was put there on purpose?

Planted in one chunk of a base that otherwise ran smoothly, one at a time:

| Planted | The chunk's place in the report | The planted thing's place |
|---|---|---|
| 500 cows | 1st (22.9%) | 2nd (21.2%) |
| 5,000 dropped items | 2nd (9.4%) | 3rd (7.8%) |
| About 3,900 hoppers | 1st (23.5%) | 2nd (22.4%) |

### Does it cost anything, and does it last?

- **Own cost:** base 1 took 45.9 and 46.8 ms per tick with SMT, 46.2 and 49.2 ms without: no difference that could be
  measured while it only watches.
- **Five hours with all ten bases** (about 6 TPS): no memory leak and no errors. SMT's own data stayed at about 0.1 MB.

### Not covered

Nobody was online, so this test did not cover the fix buttons, Block Log or Playtime. Nothing crashed or froze while the
server ran, so Crash Detective was not tried on this world either.

## License

Server MultiTool is licensed under the **GNU Lesser General Public License v3.0 only** (`LGPL-3.0-only`). See [LICENSE](LICENSE) and [COPYING](COPYING).

In short: you can use and share it freely. If you change Server MultiTool itself and share that changed version, your changes must stay under the LGPL with their source available.
