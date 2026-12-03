# RankedScraper

Get every ranked ScoreSaber and BeatLeader Beat Saber map you don't have yet, and see
exactly where you stand in the ranked pool.

Songs you already have are recognised by their level hash, so renamed folders are
detected too and nothing is downloaded twice.

<p align="center">
  <img src="docs/screenshots/overview.png" width="820" alt="Overview: coverage ring, per-platform progress and star distribution">
</p>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/browse.png" width="420" alt="Browse every ranked map"></td>
    <td align="center"><img src="docs/screenshots/details.png" width="420" alt="Song details"></td>
  </tr>
  <tr>
    <td align="center">Browse, search and filter every ranked map, with your scores</td>
    <td align="center">Every ranked difficulty with its stars and your score</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/downloads.png" width="420" alt="Live downloads"></td>
    <td align="center"><img src="docs/screenshots/browse-light.png" width="420" alt="Light theme"></td>
  </tr>
  <tr>
    <td align="center">Live speed, time left and progress per map</td>
    <td align="center">Light and dark themes with six accent colors</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/playlists.png" width="420" alt="Playlists"></td>
    <td align="center"><img src="docs/screenshots/new-playlist.png" width="420" alt="New playlist from filters"></td>
  </tr>
  <tr>
    <td align="center">Your playlists, with what is installed and what is missing</td>
    <td align="center">Make a playlist from filters, like maps you have not full combo'd</td>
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

**Playlists**
- Every playlist in your Beat Saber Playlists folder (and its subfolders), with its cover, songs, and what you have
  installed or are missing, including maps that are not ranked.
  Choose the Playlists folder once, or let *Find Beat Saber* in Settings set it along with your songs folder.
- Make a playlist from filters: platform, star range, missing or installed, and your scores (*Not played*,
  *Not full combo*, *Unplayed difficulties*, *Accuracy below X %*), in the order you want and as many maps as you
  want. A live preview shows the maps first. Only the difficulties you picked are highlighted in game: for
  *Not full combo* exactly the ones you have not full combo'd.
- **Download missing** gets just the maps in a playlist, so you don't have to download every ranked map.
  Works without downloading anything first: link your account, make a playlist, download it.
- Playlists made from filters remember them: **Update** makes the playlist again with your newest scores, and
  *Filters…* changes them.
- Rename, delete (to the Recycle Bin), import a `.bplist`, remove maps from a playlist, or add maps to one from Browse.

**Your scores** (Settings → Accounts)
- Link your ScoreSaber and BeatLeader accounts by searching your player name. Scores are public,
  so no password or login is needed. Each platform has its own account.
- Browse gets *Your acc* and *Your pp* columns (your best on the map, with a full-combo tag) and filters: *Played*,
  *Not played*, *Not full combo*, *Unplayed difficulties* and *Accuracy below X %*.
- Song details show your accuracy, pp, rank and result on every ranked difficulty.
- The Overview shows your rank, country rank, pp, average accuracy, ranked plays and full combos per platform.
- Scores are saved, so they show instantly, and are read again with every sync.

**Downloads**
- Live download speed, time left, and a progress bar per map.
- 1 to 8 downloads at a time, adjustable in Settings.
- A history of this session, with the reason for each problem and a *Retry failed* button.

**And more**
- **Update all** in one click: syncs the ranked lists when they are older than 12 hours, scans your folder and downloads what's missing.
- Choose which maps *Download missing* gets: by platform (e.g. only ScoreSaber, or only maps ranked on both) and star range.
- Finds your Beat Saber install (Steam, every Steam library, and Oculus/Meta) and uses its songs and Playlists folders.
- Optionally keeps an *All ranked* playlist up to date in your Playlists folder.
- Opens instantly: the last synced list is saved, and folder hashes are cached, so a rescan only hashes folders that changed.
- Activity log of everything that happened, plus notifications and taskbar progress.
- Your system's own folder and save dialogs (the modern Explorer dialog on Windows).

## Run

Needs Java 21 or newer ([get Java](https://adoptium.net/temurin/releases/?version=21)).

Double-click `RankedScraper.jar`, or run `java -jar RankedScraper.jar`.

If double-clicking shows a message that a newer Java is needed (or, with older versions of the app,
a console window flashes and nothing happens), Windows opens jar files with an old Java. Install
[Java 21](https://adoptium.net/temurin/releases/?version=21) with its *Associate .jar* option, or
right-click the jar, choose *Open with* and pick `javaw.exe` in your Java 21's `bin` folder.

1. The app looks for your Beat Saber install and uses its songs and Playlists folders. If it
   doesn't find it, click the folder at the bottom left and choose `Beat Saber_Data/CustomLevels`,
   then choose your `Playlists` folder on the Playlists page or in Settings.
2. Press **Sync** to fetch the ranked lists (about half a minute), or **Update all** to sync
   and download everything missing in one go.

Everything the app keeps (settings, saved ranked list and scores, hash cache, cover
thumbnails) lives in one folder: `%APPDATA%\RankedScraper` on Windows,
`~/Library/Application Support/RankedScraper` on macOS and `~/.local/share/RankedScraper` on
Linux. Settings → *App data* opens it. Delete the folder to reset the app; your songs and
playlists are not in it.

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
- **On GitHub:** go to *Actions → Release → Run workflow* and enter a version (e.g. `2.1.0`).
  GitHub builds and tests the jar with that version built in (the app shows it in the sidebar)
  and publishes it as `RankedScraper-2.1.0.jar`. Pushing a tag such as `v2.1.0` does the same.
  Every push and pull request is built and tested by the *Build* workflow.
- **Version:** builds on your machine use `<revision>` in `pom.xml`; keep it at the version of the
  next release.

**Dark title bar:** FlatLaf uses a small native library for the dark Windows title bar. On
Java 21 to 23 it just works. Java 24 and newer warn about such libraries unless native access is
enabled: the jar's manifest enables it, so it works when the jar is double-clicked or run with
`java -jar`, and the shared *RankedScraper* IntelliJ run configuration passes
`--enable-native-access=ALL-UNNAMED`. Started any other way on Java 24 or newer, the app skips the
native library (and the dark title bar) instead of printing Java's "restricted method" warning.

## Using the classes in other projects

The engine is a set of small classes in `io.github.marhotiewer`, independent of the GUI:

| Class                                        | Does                                                                  | Depends on                              |
|----------------------------------------------|-----------------------------------------------------------------------|-----------------------------------------|
| `BeatmapHasher`                              | SongCore-compatible level hash of a map folder                        | nothing                                 |
| `SongLibrary`                                | which hashes are installed in a songs folder, plus duplicates         | `BeatmapHasher`, `HashCache`            |
| `HashCache`                                  | remembers folder hashes until a file in the folder changes            | Jackson                                 |
| `SongDownloader`                             | download and extract one map by hash from BeatSaver, with progress    | nothing                                 |
| `SongBatchDownloader`                        | download many maps in parallel, one result per map                    | `SongDownloader`, `TransferMonitor`     |
| `TransferMonitor`                            | live byte counts of running downloads, for speed displays             | nothing                                 |
| `RankedSongScraper`                          | ranked maps from ScoreSaber and BeatLeader, with stars per difficulty | Jackson, the ranked map model           |
| `RankedSong`, `RankedDifficulty`, `Platform` | the ranked map model                                                  | nothing                                 |
| `SongFilter`                                 | filter ranked maps by text, platform and star range                   | the ranked map model                    |
| `PlayerApi`                                  | find players by name, read a profile and every ranked score           | Jackson, `PlayerProfile`, `PlayerScore` |
| `PlayerProfile`, `PlayerScore`               | a player and one of their scores                                      | `Platform`                              |
| `ScoreBook`                                  | match scores to ranked maps: per-map stats and filters                | the ranked map model, `PlayerScore`     |
| `ScoreCache`                                 | save and load players' scores as JSON                                 | Jackson, `HashCache`                    |
| `RankedListCache`                            | save and load a ranked list as JSON                                   | Jackson, `HashCache`                    |
| `PlaylistWriter`                             | write a `.bplist` playlist with a generated cover                     | Jackson, `HashCache`                    |
| `PlaylistFile`                               | read any `.bplist`; rename, add or remove songs, keeping other fields | Jackson, `PlaylistWriter`               |
| `PlaylistRecipe`                             | pick maps and difficulties for a playlist by filters and your scores  | the ranked map model, `ScoreBook`       |
| `CsvExporter`                                | write ranked maps as CSV                                              | `HashCache`                             |
| `BeatSaberLocator`                           | find Beat Saber installs and their Playlists folder                   | nothing                                 |
| `MapInfo`                                    | cover, BPM and difficulties from a map's `Info.dat`                   | Jackson                                 |
| `FolderOpener`                               | open a folder in Explorer, Finder or the file manager                 | nothing                                 |

The app is built on top of them: `Main` starts the Swing app in `io.github.marhotiewer.gui`
(FlatLaf with the Inter font).

All long-running methods follow the same rules, which makes them easy to put behind a GUI:

- they take an optional progress listener (`null` for none) that reports `done / total` counts;
- callbacks run on the calling thread, so run the work on a background thread and hop to the
  UI thread inside the callback (in Swing: `SwingUtilities.invokeLater`);
  the exceptions are byte progress (`SongDownloader.ByteProgress`) and `TransferMonitor`,
  which are updated from download threads and meant to be polled;
- an exception thrown by a listener never breaks the work;
- interrupting the thread cancels the work with an `InterruptedException`.
