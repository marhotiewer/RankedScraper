# RankedScraper

Downloads every ranked ScoreSaber and BeatLeader Beat Saber map that is not yet
in your songs folder. Songs you already have are recognised by their level hash,
so renamed folders are detected too and nothing is downloaded twice.

## Build

Requires Java 27 and Maven.

```
mvn package
```

This creates `target/RankedScraper.jar`, a single runnable jar (Windows, macOS and Linux).

**IntelliJ IDEA:** use the shared *RankedScraper* run configuration. It passes
`--enable-native-access=ALL-UNNAMED`, which lets FlatLaf use its native window
integration (the dark Windows title bar). The jar enables this in its manifest.
When started without it, the app skips the native part instead of triggering
Java's "restricted method" warning, so no warning is printed either way.

## Run

**GUI:** double-click `RankedScraper.jar`, or run it without arguments
(`java -jar target/RankedScraper.jar`). Pick your songs folder, press
*Download missing songs* and watch the songs appear in the list. Right-click
a song to open its folder, view its details or copy its hash. The folder you
used last is remembered.

**Command line:** pass arguments and it runs headless, without a window:

```
RankedScraper -d "D:/Beat Saber/Beat Saber_Data/CustomLevels"
```

Run it from this folder: `RankedScraper` in cmd, `.\RankedScraper` in PowerShell,
`./RankedScraper` on Linux/macOS. Or call the jar directly from anywhere:
`java -jar path/to/RankedScraper.jar -d <folder>`.

| Option                | Meaning                                              |
|-----------------------|------------------------------------------------------|
| `-d`, `--dir <folder>`| songs folder to check and download into (required)   |
| `-n`, `--dry-run`     | only list the missing songs, download nothing        |
| `-h`, `--help`        | show help                                            |

Exit code: `0` success, `1` an error occurred or a download failed, `2` invalid arguments.

## Using the classes in other projects

Every class except `Main` is self-contained and can be copied on its own
(along with what it depends on):

| Class                 | Does                                                   | Depends on              |
|-----------------------|--------------------------------------------------------|-------------------------|
| `BeatmapHasher`       | SongCore-compatible level hash of a map folder         | nothing                 |
| `SongLibrary`         | which hashes are installed in a songs folder           | `BeatmapHasher`         |
| `SongDownloader`      | download + extract one map by hash from BeatSaver      | nothing                 |
| `SongBatchDownloader` | download many hashes, one result per song              | `SongDownloader`        |
| `RankedSongScraper`   | ranked song list from ScoreSaber and BeatLeader        | Jackson                 |
| `FolderOpener`        | open a folder in Explorer / Finder / file manager      | nothing                 |
| `MapInfo`             | cover, BPM and difficulties from a map's `Info.dat`    | Jackson                 |

`MainWindow` (the Swing GUI, dark FlatLaf theme) and `Main` are the two
front ends built on top of these.

All long-running methods follow the same rules, which makes them easy to put
behind a GUI:

- they take an optional progress listener (`null` for none) that reports
  `done / total` counts, ready for a progress bar;
- callbacks run on the calling thread, so run the work on a background thread
  and hop to the UI thread inside the callback (`SwingUtilities.invokeLater`,
  `Platform.runLater`, ...);
- an exception thrown by a listener never breaks the work;
- interrupting the thread cancels the work with an `InterruptedException`.
