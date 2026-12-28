# ValhallaRetro

ValhallaRetro is a GPL-3.0 fork of [Lemuroid](https://github.com/Swordfish90/Lemuroid).
The upstream COPYING and contributor attribution are retained. The app ID is
`dk.valhalla.retro` (`dk.valhalla.retro.debug` for the debug build), allowing
installation alongside Lemuroid. Existing Libretro cores and emulator features
are retained.

## ROM Store (Android mobile)

Open the cloud download icon in the navigation bar. Choose ROM sources, paste
an HTTPS catalog URL and optionally enter a friendly name. Tap Test and save.
Sources are fetched only after user configuration, tested before saving, and
persist locally across app restarts. Saved sources appear as selectable tabs
and can be edited or removed. Existing JSON sources are migrated automatically.

A source can be an authorized JSON catalog or a simple HTML page listing
direct, same-host HTTPS ROM file links, with the applicable license/permission
entered by the user for HTML sources. The app does not execute page scripts,
crawl linked pages, handle login, extract intermediate download URLs, or
bypass restrictions. A website offering only game detail or download pages
will not work unless it provides a supported authorized feed.
There are no bundled sources or commercial ROMs. You can also enter a direct URL,
filename, optional console ID, and the applicable license/permission.

Catalogs are UTF-8 JSON, maximum 2 MiB / 5,000 entries. Example (illustrative
placeholder URL; not a downloadable game):

```json
{
  "roms": [
    {
      "title": "My licensed homebrew demo",
      "filename": "demo.gba",
      "url": "https://example.org/homebrew/demo.gba",
      "system": "gba",
      "license": "CC0-1.0"
    }
  ]
}
```

Relative ROM URLs are resolved against the catalog URL. Optional fields are
`system` (omit for detection) and `sha256` (64 hex digits, recommended for
integrity). Source URLs and files must use HTTPS. Example system IDs: nes,
snes, gb, gbc, gba, n64, nds, md, sms, psx, psp. The license claim is furnished
by the source, not independently verified, and you must confirm permission
before downloading.

Choose **Play now** to queue the ROM, wait for the real library entry, and start
it automatically while the browser is in the foreground. **Save for later**
only downloads and indexes. Reopening the same catalog ROM reuses its local
file and can launch without downloading again. Choosing another Play now
request replaces the pending auto-launch; existing downloads are not cancelled.
The download queue also provides a Play now button for completed files.

The ROM Store is a native grid with console filters, game search and cover cards.
Use ROM sources to manage your catalogs and direct authorized file links.
No fixed third-party download sites are bundled. Optional catalog fields
`coverUrl` (HTTPS image, which the catalog operator is authorized to distribute)
and `description` (up to 1,000 characters) enrich the store cards.

Downloads enter a persistent serial WorkManager queue, wait for a network,
display progress, and are stored in the application's own downloaded-roms
directory without overwriting existing games. An entry-specific stable path avoids
repeat downloads; a free-space check reserves 64 MiB. Partial files are hidden from
the scanner. ZIP entry names and expanded sizes are checked; the existing
Lemuroid scanner handles supported single-ROM archives. The limit is 4 GiB
per download and 8 GiB expanded ZIP size. Multi-file disc sets, RAR/7z and nested or scripted HTML indexes are not supported.
Automatic metadata detection and library indexing reuse the upstream scanner.
Unsupported/unrecognized homebrew may need a console hint or manual correction.
The ROM browser is currently mobile-only; existing TV features remain intact.

## Homebrew Hub (optional provider)

In ROM sources, select **Add Homebrew Hub**, then **Test and save**. No server
or account is required, and no requests are made unless the user adds this
source. The provider reads the documented Homebrew Hub search API and uses
the public asset paths from the project's Virens frontend. It handles
GB/GBC/GBA/NES, recognized redistribution license metadata, supported
playable ROM files, screenshots, descriptions and optional SHA-256 checks.
Commercial entries, music cartridges, hacks, patches, missing/unknown
licenses and external-only entries are excluded. Licenses are declared by
the provider and are not independently verified. Existing catalog sources
and Lemuroid emulation continue to work. Source: https://github.com/gbdev/homebrewhub
and https://github.com/gbdev/virens. No game files are bundled.

## APK

Open the Actions tab → ValhallaRetro APK → Run workflow (or push to master).
The workflow builds the free/dynamic debug variant with JDK 17, Android SDK 36 (matching the target SDK) and SDK-36-compatible Compose versions, and recursively checked-out core submodule. The
ValhallaRetro-debug artifact contains the installable debug APK when the
workflow succeeds. Release signing is not configured in this fork.

Local commands:

```sh
git submodule update --init --recursive
./gradlew :lemuroid-app:testFreeDynamicDebugUnitTest :lemuroid-app:assembleFreeDynamicDebug
```

## Arcade ROM sets

MAME 2003-Plus and FBNeo use different ROM sets. The browser recognizes explicit
set names and keeps the original game ZIP filename. A catalog of ZIPs is indexed
as individual game archives; loose chip dumps are not treated as console games
inside a named arcade bundle. Downloaded arcade ZIPs are checked for structure
and each member's CRC, and delivered intact to the selected arcade core.
This does not certify compatibility with the core's DAT: use a matching,
preferably full non-merged ROM set. Split/merged sets may require parent, BIOS or
CHD files; the browser does not automatically resolve those dependencies.
Previously misidentified downloads in the managed arcade directory are corrected
on rescan and at launch without discarding the existing game entry. Refresh an
old remote catalog to obtain the updated system labels.
