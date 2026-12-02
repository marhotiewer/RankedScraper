# RankedScraper

Downloads every ranked ScoreSaber and BeatLeader Beat Saber map that is not yet
in your songs folder. Songs you already have are recognised by their level hash,
so renamed folders are detected too and nothing is downloaded twice.

Use it with a simple dark GUI, or headless from the command line.

<p align="center">
  <img src="docs/screenshots/downloading.png" width="720" alt="RankedScraper downloading missing songs">
</p>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/context-menu.png" width="420" alt="Right-click menu on a song"></td>
    <td align="center"><img src="docs/screenshots/song-info.png" width="420" alt="Song info dialog"></td>
  </tr>
  <tr>
    <td align="center">Right-click a song to open its folder, view its info or copy its hash</td>
    <td align="center">Song info: cover, BPM, difficulties, hash and folder</td>
  </tr>
</table>

## Build a release

- **On your machine:** in IntelliJ IDEA, run the *Build release jar* configuration.
  It produces `target/RankedScraper.jar`: one self-contained jar with every
  dependency inside. That single file is all someone needs; they only need
  Java 21 or newer installed, and then double-click it.
- **On GitHub:** go to *Actions → Release → Run workflow* and enter a version
  (e.g. `1.2.0`). GitHub builds the jar and publishes it as a release named
  `RankedScraper-1.2.0.jar`, with short instructions for whoever downloads it.
  Pushing a tag such as `v1.2.0` does the same.

**Dark title bar:** FlatLaf uses a small native library for the dark Windows
title bar. The jar's manifest enables native access, so this works
automatically when the jar is double-clicked or run with `java -jar`.

**Developing in IntelliJ IDEA:** use the shared *RankedScraper* run
configuration. It passes `--enable-native-access=ALL-UNNAMED` for the same
reason. When started without it, the app skips the native part instead of
triggering Java's "restricted method" warning, so no warning is printed either
way.

## Run

### GUI

Double-click `RankedScraper.jar`, or run it without arguments
(`java -jar RankedScraper.jar`).

1. Type the path to your songs folder or pick it with *Browse…*
   (usually `Beat Saber_Data/CustomLevels`). It is remembered for next time.
2. Press *Download*. One progress bar walks through the three steps: fetching
   the ScoreSaber and BeatLeader ranked lists, checking which songs you already
   have, and downloading the missing ones.
3. Downloaded songs appear in the list as they finish, and the list follows
   them (unless you scroll up). Right-click a song to open its folder, view its
   info or copy its hash; double-click shows its info.

### Command line

Pass arguments and it runs headless, without a window:

```
java -jar RankedScraper.jar -d "D:/Beat Saber/Beat Saber_Data/CustomLevels"
```

| Option                | Meaning                                              |
|-----------------------|------------------------------------------------------|
| `-d`, `--dir <folder>`| songs folder to check and download into (required)   |
| `-n`, `--dry-run`     | only list the missing songs, download nothing        |
| `-h`, `--help`        | show help                                            |

Exit code: `0` success, `1` an error occurred or a download failed, `2` invalid arguments.

## Speed

All three steps work in parallel, while staying polite to the services:

- **Ranked lists:** ScoreSaber and BeatLeader are fetched at the same time,
  several pages at once, limited to 5 requests per second per site.
- **Checking your songs:** folders are hashed on all CPU cores (up to 8).
- **Downloading:** 4 maps download at the same time from the BeatSaver CDN.

It also copes with slow or unreliable connections: every request has a hard
deadline and is retried if it stalls, and when ScoreSaber or BeatLeader asks to
slow down, the app pauses that site for as long as it asks (showing a
countdown) and continues at a lower rate.

## Using the classes in other projects

These classes are self-contained and can be copied on their own (along with
what they depend on):

| Class                 | Does                                                   | Depends on              |
|-----------------------|--------------------------------------------------------|-------------------------|
| `BeatmapHasher`       | SongCore-compatible level hash of a map folder         | nothing                 |
| `SongLibrary`         | which hashes are installed in a songs folder           | `BeatmapHasher`         |
| `SongDownloader`      | download + extract one map by hash from BeatSaver      | nothing                 |
| `SongBatchDownloader` | download many hashes, one result per song              | `SongDownloader`        |
| `RankedSongScraper`   | ranked song list from ScoreSaber and BeatLeader        | Jackson                 |
| `MapInfo`             | cover, BPM and difficulties from a map's `Info.dat`    | Jackson                 |
| `FolderOpener`        | open a folder in Explorer / Finder / file manager      | nothing                 |

The front ends are built on top of these: `Main` (entry point and command
line) and the Swing GUI (`MainWindow`, `SongInfoDialog` and `Ui`, using the
dark FlatLaf theme).

All long-running methods follow the same rules, which makes them easy to put
behind a GUI:

- they take an optional progress listener (`null` for none) that reports
  `done / total` counts, ready for a progress bar;
- callbacks run on the calling thread, so run the work on a background thread
  and hop to the UI thread inside the callback (`SwingUtilities.invokeLater`,
  `Platform.runLater`, ...);
- an exception thrown by a listener never breaks the work;
- interrupting the thread cancels the work with an `InterruptedException`.
