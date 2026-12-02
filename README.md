# RankedScraper

Get every ranked ScoreSaber and BeatLeader Beat Saber map you don't have yet, and see
exactly where you stand in the ranked pool.

Songs you already have are recognised by their level hash, so renamed folders are
detected too and nothing is downloaded twice. Use the desktop app, or run it headless
from the command line.

<p align="center">
  <img src="docs/screenshots/overview.png" width="820" alt="Overview: coverage ring, per-platform progress and star distribution">
</p>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/browse.png" width="420" alt="Browse every ranked map"></td>
    <td align="center"><img src="docs/screenshots/details.png" width="420" alt="Song details"></td>
  </tr>
  <tr>
    <td align="center">Browse, search and filter every ranked map</td>
    <td align="center">Every ranked difficulty with its stars and leaderboard</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/downloads.png" width="420" alt="Live downloads"></td>
    <td align="center"><img src="docs/screenshots/browse-light.png" width="420" alt="Light theme"></td>
  </tr>
  <tr>
    <td align="center">Live speed, time left and progress per map</td>
    <td align="center">Light and dark themes with six accent colors</td>
  </tr>
</table>

## Features

**Overview**
- Coverage ring: how many of all ranked maps you have.
- Progress per platform (ScoreSaber, BeatLeader, ranked on both), including the hardest map.
- Ranked maps by star rating, installed versus missing.
- The newest ranked maps, and problems in your songs folder (unreadable folders, duplicates).

**Browse**
- Every ranked map in one table, with cover, stars per platform, ranked difficulties, BPM, length, ranked date and status.
- Search by name, artist, mapper, BeatSaver key or hash; filter by status (missing, installed, problems), platform and star range; sort by any column.
- Download the selection or everything shown, or export it as a Beat Saber playlist (`.bplist`) or a CSV spreadsheet.
- Right-click to open the folder, copy the `!bsr` request command or hash, or open the map on BeatSaver, ScoreSaber or BeatLeader.

**Your scores** (Settings → Accounts)
- Link your ScoreSaber and BeatLeader accounts: search by name, paste your profile link or ID, or
  press *Use my Steam account*. Scores are public, so no password or login is needed. Your
  ScoreSaber and BeatLeader IDs can differ, so each platform has its own account.
- Browse gets *Your acc* and *Your PP* columns (with a full-combo tag) and filters: *Played*,
  *Not played*, *Not full combo*, *Unplayed difficulties* and *Accuracy below X %*.
- Song details show your accuracy, PP, rank and result on every ranked difficulty.
- The Overview shows your rank, country rank, PP, average accuracy, ranked plays and full combos per platform.
- Scores are saved, so they show instantly, and are read again with every sync.

**Downloads**
- Live download speed, time left, and a progress bar per map.
- 1 to 8 downloads at a time, adjustable in Settings.
- A history of this session, with the reason for each problem and a *Retry failed* button.

**And more**
- **Update all** in one click: syncs the ranked lists when they are older than 12 hours, scans your folder and downloads what's missing.
- Choose which maps *Download missing* gets: by platform (e.g. only ScoreSaber, or only maps ranked on both) and star range.
- Finds your Beat Saber install automatically (Steam, every Steam library, and Oculus/Meta).
- Optionally keeps an *All ranked* playlist up to date in your Playlists folder.
- Opens instantly: the last synced list is saved, and folder hashes are cached, so a rescan only hashes folders that changed.
- Activity log of everything that happened, plus notifications and taskbar progress.
- Your system's own folder and save dialogs (the modern Explorer dialog on Windows).

## Run

Needs Java 21 or newer ([get Java](https://adoptium.net/temurin/releases/?version=21)).

### Desktop app

Double-click `RankedScraper.jar`, or run `java -jar RankedScraper.jar`.

1. The app looks for your Beat Saber install. If it doesn't find it, click the folder at the
   bottom left and choose `Beat Saber_Data/CustomLevels`.
2. Press **Sync** to fetch the ranked lists (about half a minute), or **Update all** to sync
   and download everything missing in one go.

Your settings are remembered. The app's own data (saved ranked list, hash cache, cover
thumbnails) lives in `%APPDATA%\RankedScraper` on Windows, `~/Library/Application Support/RankedScraper`
on macOS and `~/.local/share/RankedScraper` on Linux. Settings → *App data* opens it.

### Command line

With arguments it runs headless, without a window:

```
java -jar RankedScraper.jar -d "D:/Beat Saber/Beat Saber_Data/CustomLevels"
```

| Option                  | Meaning                                                              |
|-------------------------|----------------------------------------------------------------------|
| `-d`, `--dir <folder>`  | songs folder (default: the Beat Saber install found on this PC)      |
| `--detect`              | list the Beat Saber songs folders found, then exit                   |
| `-p`, `--platform <p>`  | `any` (default), `ss`, `bl`, `both`, `ss-only` or `bl-only` (`ss` includes maps ranked on both; `ss-only` leaves those out) |
| `--min-stars <n>`       | only maps with a ranked difficulty of at least n stars               |
| `--max-stars <n>`       | only maps with a ranked difficulty of at most n stars                |
| `-s`, `--search <text>` | only maps whose name, artist, mapper or key contain the words        |
| `-n`, `--dry-run`       | only list the missing maps, download nothing                         |
| `-j`, `--parallel <n>`  | downloads at the same time, 1 to 8 (default 4)                       |
| `--playlist <file>`     | also write a `.bplist` playlist of every matching ranked map         |
| `--csv <file>`          | also write a CSV of every matching ranked map                        |
| `--offline`             | use the ranked list from the last sync instead of fetching it        |
| `--no-cache`            | hash every song folder again instead of using the hash cache         |
| `--ss-player <id>`      | your ScoreSaber player ID or profile link                            |
| `--bl-player <id>`      | your BeatLeader player ID or profile link                            |
| `--unplayed`            | only maps you have not played (needs `--ss-player` or `--bl-player`) |
| `-v`, `--version`       | show the version                                                     |
| `-h`, `--help`          | show help                                                            |

Examples:

```
java -jar RankedScraper.jar --platform ss --min-stars 8 --dry-run
java -jar RankedScraper.jar --playlist "D:/Beat Saber/Playlists/ranked.bplist" -n
java -jar RankedScraper.jar --ss-player https://scoresaber.com/u/76561198000000000 --unplayed --min-stars 10
```

Exit code: `0` success, `1` an error occurred or a download failed, `2` invalid arguments.

## Speed and politeness

- **Ranked lists:** ScoreSaber and BeatLeader are fetched at the same time, several pages at
  once, limited to 5 requests per second per site. When a site asks to slow down, the app
  pauses that site for as long as it asks (showing a countdown) and continues more slowly.
- **Checking your songs:** folders are hashed on all CPU cores (up to 8), and unchanged folders
  are not hashed again thanks to the hash cache.
- **Downloading:** several maps at once from the BeatSaver CDN. Every request has a hard deadline
  and is retried if it stalls; downloads larger than 200 MB are refused before they fill memory.

## Build a release

- **On your machine:** in IntelliJ IDEA, run the *Build release jar* configuration, or run
  `mvn clean package`. It runs the tests and produces `target/RankedScraper.jar`: one
  self-contained jar with every dependency inside.
- **On GitHub:** go to *Actions → Release → Run workflow* and enter a version (e.g. `2.0.0`).
  GitHub builds the jar and publishes it as a release. Pushing a tag such as `v2.0.0` does the same.
  Every push and pull request is built and tested by the *Build* workflow.

**Dark title bar:** FlatLaf uses a small native library for the dark Windows title bar. The
jar's manifest enables native access, so this works automatically when the jar is
double-clicked or run with `java -jar`. The shared *RankedScraper* IntelliJ run configuration
passes `--enable-native-access=ALL-UNNAMED` for the same reason; without it the app skips the
native part instead of triggering Java's "restricted method" warning.

## Using the classes in other projects

The engine is a set of small, self-contained classes in `io.github.marhotiewer`:

| Class                 | Does                                                              | Depends on                        |
|-----------------------|-------------------------------------------------------------------|-----------------------------------|
| `BeatmapHasher`       | SongCore-compatible level hash of a map folder                    | nothing                           |
| `SongLibrary`         | which hashes are installed in a songs folder, plus duplicates     | `BeatmapHasher`, `HashCache`      |
| `HashCache`           | remembers folder hashes until a file in the folder changes        | Jackson                           |
| `SongDownloader`      | download + extract one map by hash from BeatSaver, with progress  | nothing                           |
| `SongBatchDownloader` | download many hashes in parallel, one result per song             | `SongDownloader`, `TransferMonitor` |
| `TransferMonitor`     | live byte counts of running downloads, for speed displays         | nothing                           |
| `RankedSongScraper`   | ranked maps from ScoreSaber and BeatLeader, with stars per difficulty | Jackson, `RankedSong`         |
| `RankedSong`, `RankedDifficulty`, `Platform` | the ranked map model                        | nothing                           |
| `SongFilter`          | filter ranked maps by text, platform and star range               | `RankedSong`                      |
| `PlayerApi`           | find players, read a profile and every ranked score (no login)    | Jackson                           |
| `ScoreBook`           | match scores to ranked maps: per-map stats and "your scores" filters | `RankedSong`, `PlayerScore`    |
| `ScoreCache`          | save and load players' scores as JSON                             | Jackson                           |
| `RankedListCache`     | save and load a ranked list as JSON                               | Jackson, `RankedSong`             |
| `PlaylistWriter`      | write a `.bplist` playlist with a generated cover                 | Jackson, `RankedSong`             |
| `CsvExporter`         | write ranked maps as CSV                                          | `RankedSong`                      |
| `BeatSaberLocator`    | find Beat Saber installs and their Playlists folder               | nothing                           |
| `MapInfo`             | cover, BPM and difficulties from a map's `Info.dat`               | Jackson                           |
| `FolderOpener`        | open a folder in Explorer / Finder / file manager                 | nothing                           |

The front ends are built on top: `Main` (entry point and command line) and the Swing app in
`io.github.marhotiewer.gui` (FlatLaf with the Inter font).

All long-running methods follow the same rules, which makes them easy to put behind a GUI:

- they take an optional progress listener (`null` for none) that reports `done / total` counts;
- callbacks run on the calling thread, so run the work on a background thread and hop to the
  UI thread inside the callback (`SwingUtilities.invokeLater`, `Platform.runLater`, ...);
  the exceptions are byte progress (`SongDownloader.ByteProgress`) and `TransferMonitor`,
  which are updated from download threads and meant to be polled;
- an exception thrown by a listener never breaks the work;
- interrupting the thread cancels the work with an `InterruptedException`.
