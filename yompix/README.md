# Ignyx Play (test build)

Ignyx Play is a modified version of GameNative (https://github.com/utkarshdalal/GameNative),
licensed under GPL-3.0 (see LICENSE). This branch holds the full source of every build.

Changes by yompix (t.me/yompixgames), first round, Dec 2026:
- own app id `com.yompix.ignyxplay` and name, installs next to GameNative;
- no analytics (PostHog not set up), no automatic code map / code page uploads, no paywall key;
- no GameNative services under our name: no self-updater (it would offer GameNative's APK), no sponsored cards or boot ads, no GameNative account, AI support, membership asks, game ratings, debug-report or shader-cache uploads;
- own name and icon (pixel flame with a play sign, yompix colors); Settings → Info credits GameNative (GPL-3.0) and links to this source;
- tuned for Mali GPUs: "known" community configs made on other GPU families are not applied on Mali;
- one-tap crash log: after a short run (under 4 minutes) the Wine/DXVK/Vulkan-wrapper log is collected,
  cleaned of the Steam account name, Steam ID, e-mails and tokens, and posted as text to paste.rs
  (fallback dpaste.com); the short code is copied for the user to paste into the chat.

The signing key in yompix/ is a public test key for test builds only. Every build must use the same key (CI checks the certificate SHA-256 in yompix/ignyx-play-cert-sha256.txt), so updates install over the previous build and keep user data. Before a public release the key is rotated to a private one with APK Signature Scheme v3, which keeps updates installing over.

## 0.3
- BioShock (Steam 7670) gets its own touch layout "BioShock (Ignyx Play)" on first launch,
  unless a layout was already picked for it. Tap «БОЙ»: left half walks, right half looks.
  Menu: arrows + «Ввод». Change it any time in the in-game menu → controls.

## 0.4
- Own look in yompix style: dark #050505 background, #FF3B5C / #FFB41F / #FFD23F accents,
  pixel font Press Start 2P (SIL OFL 1.1, yompix/fonts/OFL-PressStart2P.txt) for big titles,
  system font for body text. GameNative's Bricolage Grotesque font removed.
- Loading screen: pixel flame + IGNYX PLAY; tip pointing to gamenative.app removed.
- Theme community tab (GameNative servers) hidden.

## 0.5
- Animated intro (pure Compose, no assets): the pixel flame lights up, flickers at 10 fps,
  sparks fly up, IGNYX PLAY is typed out, "by yompix". Shown on a cold start (~2 s, tap to skip)
  and on the game loading screen.
- Game menu item renamed «Моды и свои файлы»: the existing local mod import (zip, files or a
  folder from phone storage) with tracked placement and undo. No third-party files are bundled.

## 0.9.41
- Game page: a card shows whether the game has the player's language, and whether it is text only or voiced too, then the full list of text and voice languages (tap to open it). Steam and GOG games, from the game's own store; the store doesn't tell menus and subtitles apart, so both are "text". When the store marks no voiced language at all, the card says nothing about voice. Shown in 16 languages (`IgnyxStoreLanguages`).

## 0.9.40
- 0.9.39 on the phone, log EJCYWNWRF: Valve's client was downloaded and checked in 30 s, but not installed: "ZipException Entry at offset zero has invalid LFH signature". Three of Valve's zips don't begin with a file entry; desktop Java reads them, Android's own ZipFile refuses them. They are read with commons-compress now (already part of the app). What was downloaded is reused.
- Fix level 19.

## 0.9.39
- 0.9.38 on the phone, log EERMU5459: on the x86_64 Wine Valve's client (packaged 2022 one) asked for its update list, the server's name was found and the certificate arrived, then it stood still at the certificate's revocation check (yr2.c.lencr.org) for a minute: "Download failed: http error 0". The same step stood still on Starlink and on mobile data. It also asks for the 32-bit list, whose client stopped at 1769731672; the current one is 64-bit (`steam_client_win64`, 1797451042 on 22 Dec 2026).
- For the x86_64 mode the app now downloads Valve's current 64-bit client itself (`IgnyxValveClient`, about 270 MB once), from Valve's own update servers, checks every package against the SHA-256 sums in Valve's list, unpacks it next to the old client and then swaps the program files (`IgnyxValvePackages`). Games, saves, config and the sign-in stay. The client's own updater is blocked while this one is installed. Certificate checks are not weakened anywhere. If the download fails, a dialog says so and what is already here is kept.
- The live report starts when Play is pressed, not only at the game screen.
- Not known yet: whether this client's window and sign-in work under Box64. Fix level 18.

## 0.9.38
- 0.9.37 on the phone, log 7NYUEYVWZ: Steam (packaged 2022 client) was signed in, its connection log shows no loss, a pause no longer froze it, and Mafia II Classic still got code 55 about a minute after the start request. So freezing was not the (only) cause of code 55.
- A game with an executable Steam has not prepared yet now goes straight to the x86_64 Wine, where Valve's client may update itself. Whether the current client works there is not known yet; the live report should show where it stops.
- Fix level 17.

## 0.9.37
- Settings, Emulation, «Показывать запуск разработчику» (off by default, meant for the test period): once a minute the launch steps and the newest lines of Steam's own logs go, cleaned, to a random private ntfy.sh channel made on the phone (`IgnyxLive`), and the full log's code at the end. The code is copied when it is switched on.

## 0.9.36
- 0.9.35 never got to try its fix on the phone: refusals remembered from 0.9.34 moved Mafia II Classic straight to the x86_64 Wine, where Valve's client first updates itself (seen: a long "Checking for available updates..."). On the first start with a new fix level, older refusals are now dropped and a game that never started on the x86_64 Wine goes back to the player's own Wine.
- Fix level 16.

## 0.9.35
- 0.9.34 on the phone: Mafia II Classic answered with codes 16 (timeout), 55 (remote call failed) and 3 (no connection) on different starts. Log 3EGXW8MED (0.9.22) shows a start request stuck for 23 s (17:21:54 to 17:22:17) while Valve's server closed Steam's connection (17:22:16). The app freezes all Windows processes when a menu opens or the app goes to the background (by default until Resume is pressed), Steam included; this is the likely cause, not yet confirmed on a phone.
- While Valve's client still has to prepare or start the game (at most 35 min), pausing no longer freezes it. Once the game runs, pausing works as before.
- A failed start after Steam lost its connection is not counted as Steam's refusal, so it no longer moves the game to the x86_64 Wine or marks it unsupported.
- The report's timeline shows pauses, resumes and when the app's own Steam session is logged off.
- Fix level 15. Correction to 0.9.34: the older logs show rpcss.exe already running, so switched-off services were probably not the cause.

## 0.9.34
- Valve's Steam client (games with a per-account executable, e.g. Mafia II Classic) now starts with Windows services on. The default startup selection switched RpcSs, BITS and the rest off, and "aggressive" also ended services.exe; the EOS overlay already got them because its browser crash-loops without them, but Steam's browser and the Steam Client Service did not. The player's setting is kept. Not yet confirmed on a phone.
- Steam's machine InstallPath key is written for Valve's client.
- Note: the 0.9.31-0.9.33 changes to the preparing pass (code 55 retries, public DNS, the same registry key) sit behind `isLaunchHeadlessSteam`, which is always false since 0.9.15, so they never ran.
- Fix level 14: games marked "not supported here yet" get fresh tries.

## 0.9.28
- Faster CPU mode, tried once per slow game: a 64-bit game on an arm64ec Wine whose last long run averaged under 28 FPS gets FEX's faster mode (no exact x86 memory ordering). Undone by itself when a run in that mode ends any way but from the in-game menu, or never ends normally; kept after two good runs; a mode picked by hand always wins. 32-bit games (BioShock) never get it.
- The game's own log lines go through one buffered writer thread instead of opening and closing the log file for every line (that could hold up the game's frame).
- DXVK_CONFIG is passed in the format DXVK reads (entries joined with "; ", no quotes); nothing is set when there are no entries.
- The Vulkan wrapper's per-frame report stays off after a good run, also with the detailed log switch on.
- Game language: a picked language the game doesn't have is replaced, for the game only, by the app's language (or English / the game's first language), in the Steam emulator settings, Steam's registry value and, for Mafia II: Definitive Edition, the game's own profile settings file (text and voice). Only an untouched value is changed; a language picked inside the game is kept; a backup stays beside the file.

## 0.9.27
- Game language: a player who never chose one gets the phone's (app's) language when the game has it, instead of always English. A language picked in the game's settings is kept. Never switches half the files, never on Valve's client path.
- Smoother play: the Vulkan wrapper's per-frame report is written only until a game has had one good run (and after a short run, or with the detailed log switch).
- Touch layouts are a per-game table; new layout for Mafia II: Definitive Edition (virtual gamepad: floating stick, camera drag, triggers for shoot/gas and aim/brake). BioShock unchanged.
- Game page: honest notice that a Steam version needing Steam's per-account preparing works poorly for now, in all languages.

## 0.9.26

- 0.9.25: the packaged Valve client signed in (library showed), but Valve's server again answered "The Steam servers are too busy to handle your request for Mafia II (Classic). Error Code (55)" at the per-account preparation.
- Per-account (CEG) games: when Steam refuses to start such a game (Steam's own console_log line "LaunchApp failed", written this launch while signed in, or 3 requests without the game while signed in), the next launch of that game runs Valve's client on an x86_64 Wine (newest installed x86_64 Proton 10+, else proton-9.0-x86_64) with the Box64 STABILITY preset, and lets the client update itself in that mode only (Valve's current 64-bit client opens its window on x86_64 Wine, not on arm64ec, per Winlator reports). The player's Wine and Box64 preset are saved and put back. After 2 refusals on x86, or 3 x86 starts without the game, it gives up, restores the player's settings and shows a clear message (IGNYX_STEAM_UNSUPPORTED, "Try anyway" / "OK"); nothing is switched by itself again until a newer app brings new fixes. Game files, saves and the Steam account are not touched.
- One tap: the files a launch needs (imagefs archive, Steam emulator, the game's Wine/DXVK/FEX/driver packages, Valve's client for CEG games) are downloaded in the background after a Steam install finishes (respects Wi-Fi only; idle while a game runs). A launch waits for such a running download with progress instead of downloading the same file twice. Package installs run one at a time. (A skip of DXVK/wrapper re-extraction was written but left out, so the graphics path of working games stays exactly as before.) The game page shows a "Needs Steam" note for games that need Steam's per-account preparation.

## 0.9.25

- 0.9.24 log 282MA2FMY: Valve's client updated itself (to 1769731672, the fully 64-bit client of Dec 2025). Its web view (steamwebhelper) never started under the phone's Windows layer, so "Steamwebhelper is not responding" came up, Steam never even began to sign in (connection_log: no logon at all) and the game was never started. The timeline also showed 669 of 5672 installed game files missing (Steam's own half-finished language switch had removed them).
- Valve's client is kept at the packaged version again, with its self-update blocked, as the app it is based on does (`IgnyxSteamClient`). A client that already updated itself (it has the 64-bit `win64` folder) is put back once: only its program files (top-level exe/dll, bin, win64, package) are removed and the packaged client is unpacked again; steamapps, config, userdata, appcache and logs stay.
- Missing installed files: before a launch through Valve's client (online), the depots that have files missing are checked with the app's own download in Verify mode at the installed build, and what is missing or different there is fetched again, with progress on the loading screen; other depots are not touched, nothing is deleted, saves are not touched. If files are still missing, a dialog explains it and the game is not started. Afterwards Steam's staged update for the game is removed.
- Game language for Steam: only finished (`completed/`) manifests at the installed gid count; a language with no files is never chosen while another has files; when nothing is on disk, the language the app's download selects for this container wins, then English. InstalledDepots list the installed gids; buildid is 0 when a listed depot isn't at the current build. Files are looked up without regard to letter case.
- Steam sign-in watch (`IgnyxSteamSession`): reads this launch's connection_log; start requests and file checks go to Steam only when it is signed in for 60 s and its updater is quiet for 90 s. If Steam refuses the saved sign-in, or doesn't start signing in within 5 minutes, the player is told to sign in in Steam's own window (the app never sees the password).
- Launch line adds Valve's `-cef-in-process-gpu -cef-disable-hang-timeouts`. The report adds Steam's console_log, webhelper, cef_log and steamui_html logs; Steam/dumps is watched.

## 0.9.24

- 0.9.23 log 3EGXW8MED + Steam error "An error occurred while updating Mafia II (Classic) (missing downloaded files)". Found in the log: (1) the app's manifest said `russian` while the installed depots were the English ones (0.9.23 found manifests of both languages, one from an unfinished download, and fell back to the container language), so Steam staged a switch to Russian and stopped with "Staged file validation failed ... Missing update files" (616 `sds_ru` files); (2) Valve's client still printed "Suppressing Steam update" on every start (updater built Dec 15 2022).
- Game language for Steam: language depots from finished downloads (`completed/` manifests) are the candidates (in-flight ones only when no finished one exists); with several languages, the share of each language's listed files present on disk decides, then the share with the exact listed size, the container language only on a full tie. Steam is told about exactly one language: other languages' depots are left out of InstalledDepots, the chosen language's depots are listed. The report shows the shares.
- When the written appmanifest changes the language or the set of InstalledDepots ids, Steam's staged update for the game is dropped as a whole: `steamapps/downloading/<id>`, `steamapps/temp/<id>` and Steam's progress files `downloading/state_<id>_<depot>.patch` (no links followed). A normal Steam update (state, build or manifest ids only) is kept so it can resume.
- Steam's own "update canceled ... missing/corrupt" lines for the game also start Steam's file check (once per launch). The app never starts that check on its own (it would undo mods and translations); missing installed files only show in the report.
- Valve's client update block: removed from any `steam.cfg` in the client folder whatever its spelling or line endings (other lines kept), right before the client starts. Safety net: if Steam's client then can't stay running for 40 s within the first 6 minutes in two launches in a row, the client's program files (top-level exe/dll, bin, win64, package) are cleared so the launcher unpacks the packaged client again, the block is put back and client updates pause for 7 days. steamapps, config, userdata, game files, saves and the Steam account are not touched.

## 0.9.23

- 0.9.22: the language error is gone, but Valve's Steam client now says "The Steam servers are too busy to handle your request for Mafia II (Classic). Error Code (55)" (EResult 55, RemoteCallFailed). Valve fixed Steam-DRM games such as Mafia II Classic closing at start in a later Steam client, and the app had frozen Valve's client at its packaged version (steam.cfg BootStrapperInhibitAll + `-nobootstrapupdate`). Now Valve's client updates itself from Valve's own servers like on a PC: the app removes only its own old update block (exact text match) and no longer passes `-nobootstrapupdate`. The first launch after this may take longer while Steam downloads its update.
- Requests to start the game go 3 min apart (max 8), so Steam's servers are not asked too often; after a file check the next request waits a full gap.
- The appmanifest language is now read from every base-game language depot of the app that has its manifest on disk, not only from the depots the current language setting would pick, and those depots are listed as installed. Steam's half-done update folders are removed only when the manifest's language changed (a normal Steam update can resume), without following links.
- The file check runs only for content-log lines about this game.

## 0.9.22

- 0.9.21 log CQHVVW3P9 + Steam error "missing content files ... sds_en\city\shexterier.sds": the app had installed the English language depots (Mafia II: 50154 + 50159) but told Steam's client the container language (russian), so Steam started switching the game to Russian (633 files updated/deleted) and stopped on a file it expected unchanged; state "Files Missing". Now the appmanifest language is the language of the installed base-game language depots (when there is exactly one), for every game, and Steam's unfinished update folders for the game are removed when the manifest is written. If Steam still reports missing game files during a launch, Ignyx asks Steam's own file check (`steam://validate/<id>`, like "Verify integrity of game files") once, then goes on asking it to start the game (up to 10 requests, 30 min).

## 0.9.21

- 0.9.20 log 3EUSJ9RSV: Steam restarted after 68 s again, and the helper stopped asking at 137 s although Steam never took the request: Steam names every installed game in its content log when it starts. That line no longer stops the requests; while Steam's window is up they go on (up to 6, 90 s apart) until the game runs. The report lists Steam's content-log lines for the game (update state, errors). Steam's web page process keeps restarting on phone GPUs, so requests no longer wait for it: they start once steam.exe has run steadily for 40 s (first look at 110 s, after Steam's own restart). Process watching runs 25 min instead of 10, so a game that starts after a long Steam update is still seen.

## 0.9.20

- 0.9.19 log 4HLRJBEEL: the app's download is complete; Valve's client restarted itself after 78 s (the restarted copy no longer has the start request), Steam marks Mafia II as needing an update (StateFlags 6), and the start-request helper stopped at once because Steam's content log already named the game from an earlier session. Now only the part of the content log written during this launch counts, so after Steam's restart the start request is sent again and Steam can update and start the game.

## 0.9.19

- Valve's client lost the Steam network "every other time". The start-request helper could send `steam.exe -applaunch` while the first client was still starting, so a second client started and the two pushed each other offline. Now it asks only after Steam's window has been up 30 s, at most once a minute, and stops as soon as Steam's content log names the game (Steam is updating, preparing or starting it).
- Report: `game_download` (complete / in-progress marks, active download job) and `steam_appmanifest` (state, language, installed depots), to see why the app's download stalls and what Steam is told is installed.

## 0.9.18

- Valve's client stopped with "An error occurred while updating Mafia II (Classic) (missing content files)": the app's own download/update of the game was still at 4% while Steam updated the same files. A Steam game is now handed to Valve's client only when the app's download is finished (no active job, complete marker, no in-progress marker); otherwise a message asks to let the download finish first. For every game on the Valve client.

## 0.9.17

- 0.9.16 log 6C4MQVXYU: Valve's client showed "Updating Mafia II (Classic)" (with Steam offline it can't download), and after ~2 minutes the black-screen card offered «Игра закрылась сама», which ended the session. While Valve's client runs and the game has not started yet (up to 20 min), the black-screen card no longer shows: Steam may be updating the game or preparing its file.

## 0.9.16

- Valve's Steam client (0.9.15 log 86QHVNSL3): it opened and signed in, but restarted itself once after 72 s and the restarted client lost the `-applaunch` request; its web view kept crashing (white library). Now it starts with `-nobootstrapupdate -cef-disable-gpu -cef-disable-gpu-compositing -cef-disable-sandbox`, and while Steam runs and the game has not started, `IgnyxSteamNudge` hands `steam.exe -applaunch <id>` to the running client again (up to 4 times, a minute apart, stops once the game runs).

## 0.9.15

- GameNative's headless Steam host (steamhost) is no longer used. It is closed, licensed only for GameNative's own app, and checks which app runs it, which is why every per-account (CEG) preparing try ended in "client environment invalid". Real Steam is now always Valve's own client (`steam.exe -applaunch`); the old host archive is deleted from the phone.
- Games with a per-account executable (e.g. Mafia II classic) switch once to Valve's own Steam client, which prepares the file when it starts the game.
- Self-check before each start (game exe, Windows folders, Steam client files, libraries the game ships) in the launch timeline.
- `configFixes` in `yompix/configs/mali.json`: settings-file fixes published as data (checked id, exe names, AppData/Documents path, short text), applied in safe launch with the original kept, so new fixes reach phones without a new APK.

## 0.9.14

- The Steam helper stops with "client environment invalid" and reads `bin\SteamService.dll` right next to that check. The client tree was only ever extracted once, so missing files were never repaired. Now the files the helper needs are checked before each headless start; if any is missing, the tree is extracted again (once per archive) and the report says what was found.

## 0.9.13
- the report lists the 25 built-in texts on each side of "client environment invalid" in the helper programs (like `strings -t x`), to see what the check tests;
- 0.9.11 log (5RYJ568PB): all four tries end with "failed environment" in ~10 s; steamhost_service.log shows steamhost32.exe printing "FATAL: client environment invalid" in its very first millisecond (so not an emulator crash); steam.exe prints the same right after creating the client engine. The Steam ActiveProcess registry key (HKCU\Software\Valve\Steam\ActiveProcess), which the Android-client mode filled with its own values, is now cleared before every headless start (Steam writes it again itself).

## 0.9.12
- one more try in the same launch, suggested by an outside reviewer: FEX with SMC checks and TSO emulation off; the launch steps name the FEX and Box64 versions.

## 0.9.11
- new strategy for Steam's per-account preparing: one press runs every try inside one launch (yompix/IgnyxCegPlan: own settings, FEX with SMC checks off as in FEX issue 6197, Box64 for 32-bit, Box64 with sync off; x86_64 Wine: own settings, sync off), stops at the first that prepares the file, and writes the result of each try into the log. The player's Wine, emulator and Steam mode are never switched any more; fix level 11 puts back any settings older builds switched;
- Steam's 32-bit helper steamhost32.exe gets the same strict FEX options as steam.exe (TSO on, multiblock off).

## 0.9.10
- 0.9.9 logs: Steam's 32-bit helper (steamhost32.exe) crashed about 2 s after start (access violation) under FEX's 32-bit layer on the arm64ec Wine; the headless host then reported "FATAL: client environment invalid" = "failed environment". The x86_64 Wine runs everything through Box64 whatever the emulator setting, so the one mix never tried was the arm64ec Wine with Box64 (wowbox64) for 32-bit programs. That is now the first try after a failed preparing (extra ignyxCegWow); the separate x86_64 Box64 try is dropped; fix level 10, and a reset keeps the failure mark so the next launch goes straight to the new try;
- the report shows the helper's own logs (steamhost.log, steamhost_service.log), including its FATAL lines.

## 0.9.9
- the launch report has a step-by-step timeline (start screen stages, Steam helper stages, every automatic try, the preparing pass with its result and time, how the game ended) and the last lines of the Steam client's own logs and of the helper's output (account, id, sign-in and address details left out);
- Settings → Эмуляция «Подробный журнал для разбора» (off by default): sends the cleaned log after every launch, not only after quick failures;
- yompix/IgnyxWatch: for the first 10 minutes of a launch, programs started and ended (with how long they ran), application windows shown and hidden, and files created, written, deleted or moved in the game folder, Steam, Steam/logs, Steam/config, AppData, Documents, system32 and syswow64 go into the launch steps (names only);
- when the Steam helper gives up with "failed <word>", the report lists the texts built into the helper program around that word and its STEAMHOST_ settings, and the timeline lists the names of the settings the preparing pass got (never values) and its WINEPREFIX, HOME, TMPDIR, LC_ALL;
- note from the 0.9.7 log: with the network setup the Steam helper now reaches Steam and stops with 'failed environment' (new, unexplained yet); the timeline and Steam logs are there to show why.

## 0.9.8
- the automatic tries for a per-account executable are counted per fix level (extra ignyxCegLevel, IGNYX_CEG_FIX_LEVEL in PluviaMain): when a build adds a fix, a still-unprepared game gets its own Wine, emulator and the headless client back and the tries start again, instead of going straight to «not supported yet» because of tries made by older builds.

## 0.9.7
- root cause found for Steam's per-account executable pass failing (same as a known Black Ops case): shell commands, which run Steam's client for that pass, had none of the network setup a game launch gets. Shell commands now get the Android DNS server (ANDROID_RESOLV_DNS, WINE_NEW_NDIS), the IPv4-mapped DNS preload and the TLS bundle (SSL_CERT_FILE, SSL_CERT_DIR, OPENSSL_CONF, WINE_ADDITIONAL_CERTS_DIR).

## 0.9.6
- if the Android Steam client try leaves a per-account game black (under 300 frames), the next launch makes one last try: the headless Windows client again on the player's Wine, with Wine's in-process sync (esync/fsync/ntsync) off for the preparing pass only (extra ignyxCegNoSync); the Wine server is restarted first so it uses the same setting;
- the log shows the last lines of the Android Steam client host (account, id and sign-in lines left out).

## 0.9.5
- when Steam's Windows client still can't prepare a per-account game after the Wine and Box64 tries, the next launch starts the game through Steam's Android client, which runs natively on the phone (no emulation); the player's own Wine and emulator come back for it, done once per game (extra ignyxCegBionic), changeable in the game's settings;
- the log shows the game file's size, whether Steam wrote it during this launch, and which automatic tries were used.

## 0.9.4
- if Steam's preparing still fails on the x86_64 Wine, the next launch tries that Wine through Box64 instead of FEX, once (old emulator remembered); after every try is used, the player is told plainly that Steam's client doesn't start on this phone and the game isn't supported yet;
- long dialog messages show a fade at the bottom so it's clear they scroll.

## 0.9.3
- when Steam's one-time preparing of a per-account executable fails on the arm64ec Wine (Steam's own client can crash there), the next launch switches that game once to the x86_64 Wine (Proton 9.0 x86_64, downloaded by the usual launch step); the old Wine is remembered and the player can change it back in the game's settings;
- the Steam failure dialog no longer suggests offline mode when the real problem is the preparing step (offline, Steam never prepares the file).

## 0.9.2
- Steam's one-time preparing of a game's per-account executable no longer waits forever: when Steam's helper writes nothing for 2.5 minutes (or its stage stops changing for 4, or 20 minutes pass), the pass is stopped and the player is told what to do; the log records the timeout and Steam's last stage;
- the start screen shows its progress in the player's language by default (the detailed progress lines; the old short lines were English only); steps that write their own line on it (Steam start, shader and code caches) are no longer overwritten by the previous step's line.

- with the phone's auto-rotate switched off, the game screen no longer flips between the two landscape sides;
- long tips on the start screen are shown whole (smaller text, more room at the bottom);
- app texts added by Ignyx Play are now translated for Russian, Ukrainian, Turkish and Chinese (simplified and traditional), plus the mods menu name in every language; the log messages are no longer Russian-only.

## 0.9.1
- a Steam game whose depot ships a per-account executable (Steam prepares it for the player's own account; Mafia II classic is one) is switched once to the headless Steam client before launch, because in the Steam emulator mode the unprepared file opens its window and closes itself; the player is told, and can switch it back in the game's settings (Ignyx never switches it again for that game); not done on an offline start or an intent's temporary settings; nothing is bypassed: the file comes from Steam for the player's own account;
- crash log shows which Steam mode the game ran in.

## 0.9.0
- when Steam can't prepare a game's own executable for the player's account (games that ship a per-account executable, like Mafia II classic), the player is now told right away and on the black screen card, with what to do; before, the error went only to the developer log and the game closed itself behind a black window; offline mode on first start says the internet is needed once;
- the black screen card says when the game program itself has closed and only its window is left;
- gamepad bridge files are looked up in this app's own folder (they were looked up in the original app's folder, so the shared gamepad state never connected);
- crash log: how Steam's preparing went this launch, and repeated noise lines are counted instead of pushing useful lines out.

## 0.8.9
- safe launch now also applies known first-start fixes for games that hang on a black screen, kept as data and matched by the game's own executable (first one: Mafia II classic, `videoconfig.cfg` reset to windowed defaults at the screen size); the player's original file is kept as `.ignyx-orig` and put back when safe launch is switched off, unless the game or player changed the file since;
- the crash log tells more: Ignyx switches (safe launch, screen size, fixes, whether Steam prepared the game's executable), what the game's processes were doing when the black screen card came up (busy or waiting, per thread), and small settings files the game wrote this run (save and profile folders skipped, personal data removed).

## 0.8.8

- Новый отдельный раздел в меню игры: «Перевод и озвучка». Русификатор или озвучку ставят здесь, отдельно от модов: выбрать архив ZIP, 7z или RAR, распакованную папку или файлы, посмотреть, что заменится, и нажать «Установить». Старые файлы игры сохраняются, «Вернуть как было» в одно нажатие.
- Каждый шаг и каждая ошибка видны прямо в окне, простыми словами. Если архив открывается как папка, в окне подсказано, как его выбрать.
- ZIP с русскими именами файлов, сделанные в Windows, теперь читаются (и в модах тоже).
- Установщики (.exe), программы и файлы Steam из таких архивов не ставятся никогда. Сохранения и аккаунт Steam не трогаются.

## 0.8.7

- Если игра долго стоит на чёрном экране (больше минуты нет новой картинки, а окно игры уже открыто), появляется подсказка: «Подождать» или «Выйти, потом безопасно». Игры, которые просто долго грузятся, она не трогает.
- Безопасный запуск для такой игры: её собственный размер экрана, без растяжки под телефон и без уменьшения картинки. Журнал при выходе отправляется сам. Выключить для всех игр: Настройки → Эмуляция → «Безопасный запуск».
- PhysX ставится сам, если игра везёт его с собой (старый PhysX, как у Mafia II, или установщик в папке игры). Без него такие игры могли висеть на чёрном экране. Ничего из папки игры не запускается.

## 0.8.6

- «Моды и свои файлы» сами понимают, куда класть файлы: сравнивают архив с файлами самой игры, убирают лишние папки сверху, находят файлы россыпью по имени. Работает для любой игры.
- Перед установкой видно по-простому: «перевод текста, озвучка и звук. Заменит файлов игры: N, новых: M».
- Старые файлы игры сохраняются, всё можно вернуть.
- Если в архиве только установщик .exe или файлы не подходят к игре, приложение так и говорит и ничего не трогает.

## 0.8.5

- Новый цельный вид: фильтр библиотеки на кнопках-чипах, меню «Система» двумя аккуратными блоками, короткие подписи.
- Лёгкие анимации: нажатие кнопок и карточек, переключатели, смена экранов. На игру не влияют.
- Пустые блоки без данных больше не показываются (совместимость, значки, нули на карточках).
- Меню в игре: профили «Батарея / Баланс / Максимум» (30 / 45 / 60 FPS), «Защита от перегрева», «Снимок экрана» в Галерею. Убрана вкладка, которая на большинстве телефонов не работала.
- «Масштаб картинки (FSR)» в Настройки → Эмуляция: игра рисует меньше (85/70/50%), FSR чётко растягивает на весь экран, больше FPS.

## 0.8.4
- The game screen takes the phone's shape: a stock 16:9 or 16:10 size keeps its height and gets the phone's width for the session (1280x720 becomes 1600x720 on a 20:9 phone, about a quarter more pixels). 4:3 and 5:4 sizes stay as they are. The stored size is kept.
- Games that keep their resolution in an ini file get it set to the game screen before launch: Unreal Engine 1-2.5 [WinDrv.WindowsClient] (fullscreen size, start fullscreen) in the player's config folders and the Steam game folder, Unreal Engine 3 [SystemSettings] only in the player's config folders. Engine templates in the game folder (Default*/Base*/DefUser*.ini) are never edited, except the Unreal 2 Default.ini that a first launch copies. Games from other stores: config folders only. A game resolution that differs from the window left a stale band at the bottom and right in BioShock. The game's own resolution choice is overridden while this is on.
- Only the changed keys' old values are kept (in the container), written before the file is changed. A key goes back only while it still holds the value Ignyx set. Switch off in Settings → Emulation «Картинка на весь экран телефона», and they go back at the game's next launch.

## 0.8.3
- Ready Mali settings without a server: the app reads `yompix/configs/mali.json` from this branch on GitHub (read-only, checked by us, about every 6 hours, last good copy kept offline). They are used on a game's first launch and by «Применить известные настройки». The file is size-limited, versioned, and every config passes the same data-only allowlist; a broken file is ignored and the app keeps its own defaults. The Cloudflare server code stays in `cloud/` for later.
- Until the server is set up, sharing, ratings, the after-game rating dialog and yompix sign-in for sharing stay hidden, so there are no buttons that lead nowhere.

## 0.8.2
- Console-like stick feel out of the box (BioShock layout and the keyboard-and-mouse pad layout for old games): smaller dead zones (look 0.10, move 0.16), softer look curve (1.8) and a bit faster turning, the turn boost at the stick's edge starts sooner (150 ms) and reaches +80%. The pad's camera now updates about 120 times a second instead of 60, same speed, quicker and smoother response. Games with their own gamepad support keep their own console-style controls; the app adds no dead zone or delay there.
- In an old game played with the keyboard-and-mouse pad layout, «Настройки физического контроллера» in the game menu now changes that layout's sensitivity and dead zones. Stick settings a player changes in a built-in Ignyx layout are kept when the app updates. Players with a worn stick that drifts can raise the dead zone there.

## 0.8.1
- Gamepad in other games. Games with gamepad support get the pad as an Xbox controller, as before (that path was never inverted). Steam games that Steam lists without gamepad support, played with the default controls, now get the pad as keyboard and mouse: left stick WASD, right stick mouse look, R2/RT and L2/LT mouse buttons, Cross/A Space, Circle/B Ctrl, Square/X E, Triangle/Y R, R1/L1 mouse wheel, L3 Shift, R3 Enter, d-pad arrows, Options/Menu Esc. The touch layout is not changed. Switch «Геймпад как клавиатура в старых играх» in Settings → Emulation. A controls profile the player picks or edits for the game always wins (then the pad follows that profile). Games outside Steam keep the usual pad; pick the profile «Геймпад как клавиатура и мышь (Ignyx Play)» by hand if one needs it.

## 0.8
- Own online settings base for Mali (Ignyx Cloud, a free Cloudflare Worker): settings that worked for players with the same Mali chip, per game. On first launch the best one is applied by itself (switch in Settings → Emulation), or pick one in the game menu «Настройки игроков на Mali».
- After a run: rate it (works / playable / broken), tick what went wrong, and share your settings. Sharing needs the optional yompix account (sign in on the site or in the Telegram bot; the app never sees a password). Any setting can be reported; three reports hide it.
- Settings that can be shared are data only: an allowlist of fields, no programs, file paths, loader variables or «Распаковать файлы». The server checks the same list again.
- «Вернуть мои прежние настройки» in the game menu: before any setting from the base replaces yours, your own one is kept.
- Crash helper: after a run that ends within 4 minutes the log is read on the phone and turned into one word from a fixed list (for example vk_device_lost). If other Mali players fixed the same crash, the app offers that setting.
- «Экономия заряда» in the quick menu: caps the game at 30 frames per second with the built-in limiter (no root).
- Gamepad fix: in 0.7 the left stick walked backward and the right stick looked up/down the wrong way (Android reports stick-up as a negative value). Both fixed for DualShock 4, DualSense and Xbox.
- BioShock pad layout now matches the console version: Triangle/Y jump, Cross/A use, Square/X reload, Circle/B first aid, L3 crouch, R3 audio diary, R2/RT fire, L2/LT weapon or plasmid, R1/L1 next/previous weapon, d-pad ammo / audio diary / first aid / Enter. Look: console-like dead zone and curve, and a turn boost when the stick is held at the edge.
- «Инверсия по вертикали» in Settings → Emulation for the right stick.

## 0.7
- Gamepads: DualShock 4, DualSense (and Edge), Xbox controllers and other pads. The app shows which pad connected and its button names (Cross/Circle on PlayStation, A/B on Xbox).
- BioShock gets its own gamepad layout: left stick walks (WASD with diagonals), right stick looks around (mouse, with a soft aim curve and dead zones), R2/RT fire, L2/LT weapon or plasmid, Cross/A jump, Circle/B crouch, Square/X use, Triangle/Y reload, R1/L1 next/previous weapon, d-pad first aid / ammo / audio diary / Enter, Options/Menu game menu, Share/View Ignyx Play menu.
- On-screen buttons hide when a pad connects and come back when it disconnects; held buttons are released if the pad drops mid-game. With two pads, play with one at a time.
- A quick bumper tap switches the weapon once (scrolling repeats only when held).

## 0.6
- Touch controls like a mobile shooter (BioShock): left thumb anywhere on the left half is a joystick (WASD with diagonals), right thumb drags to look (mouse). Both work at once, and fire/jump work while looking.
- Few buttons on screen: Меню, Огонь, Прыжок, Смена, Исп., Перез., Присед; the rest is in the «Ещё» wheel (hold, slide, release).
- Sensitivity and invert Y: in the game quick menu, «Режим стрельбы» → gear. The top button switches to a cursor for game menus.
- Mali only: Adreno/Turnip drivers and options hidden, loading tips rewritten for Mali, Discord links replaced with Telegram.
- No calls to GameNative's servers at all (compatibility filters, stats sorts, known configs, uploads, analytics are off).

## Privacy
Ignyx Play does not collect analytics and sends nothing to GameNative.
The Ignyx Cloud settings base gets the game's name and the Mali chip name when it looks up settings (first launch, the players' settings list, the crash helper with its one signature word). Only when you sign in and tap «Поделиться» does it also get your phone model, chip, Android and app version, the allowlisted game settings, your mark, ticked problems and a short note. It never gets your Steam name, Steam login, saves or files.
Your Steam login stays on your phone and goes only to Steam.
The only thing that can leave your phone is a game log after a quick crash: it is cleaned of names and paths and posted to paste.rs (or dpaste.com), and you get a short code. Nobody can find the log without that code, and yompix sees it only if you send the code.

## 0.9.42: Valve's client gets its Windows service

- On the phone Valve's current 64-bit client started and signed in for the first time, then asked to
  "Install service": `OpenService` failed, the Steam Client Service was not registered in the prefix.
  After that it lost its connection and no longer reacted.
- `IgnyxSteamServiceSetup` copies Valve's unchanged service files to `Common Files/Steam` and registers
  the service in `system.reg` before Wine starts. Only when the client installed by the app is in use.
- Reports over a paste service's limit now lose the middle of the Wine log instead of its end, and
  `service_log.txt`, `steamui.txt`, `gameprocess_log.txt` and `webhelper_js.txt` are included.
- Checked with 64-bit Wine 9.0 on a PC: the service is found by the service manager. Not checked there:
  the 32-bit service program itself running.

## 0.9.43: Steam is opened again when it loses its connection while preparing a game
- What code 16 means, from Valve's 64-bit client: the server took the request for the game's per-account
  file and answered "pending"; the client then waits 180 seconds for the finished file. On the phone the
  connection dropped during that wait and Steam didn't sign in again by itself, so the answer never came.
- A Steam that stays signed out for 40 s while the game hasn't started is closed (`-shutdown`, ended only if
  it doesn't close) and opened again with the same request, at most three times in one launch.
- Code 16 while preparing is no longer counted as a refusal the first four times: it is asked again.
- If the connection was lost, the next start uses Wine's plain sync instead of esync until the game has
  started once. This is a trial: why the connection drops is not known yet.
- Reports include `custom_log.txt` (Steam's own log of preparing files) and what Steam's threads and open files
  look like while it is signed in and right after it loses its connection.

## 0.9.44: Steam's helper service gets its own Box64 settings
- Why the connection dropped (seen in the 0.9.43 report): when Steam prepares the per-account file, its service
  `steamservice.exe` runs a Valve module on the thread "ClientModuleManager". That thread never finished (over 90 %
  of a core until the end), the server dropped Steam about 60 s later, and Steam couldn't close ("failed to shut down").
- `IgnyxServiceMode`: a `.box64rc` in this game's container gives only `steamservice.exe` stricter settings. Modes:
  strict, interpreter, self-modifying. If the service hangs again, the next mode is taken in the same launch.
  Whether one of them helps is not known until it has run on the phone.
- Opening Steam again now also ends a service that was left behind.
- The plain sync trial from 0.9.43 is gone (it came back in 0.9.45).
- Snapshots show how much of a thread's time is spent in the kernel, and one is taken 25 s after preparing starts.

## 0.9.45: plain Wine sync for Valve's current client
- Seen with 0.9.44: in the strict mode the service no longer hangs, but the server still dropped Steam (74 s after
  signing in; 94 to 111 s in the runs before) and Steam answered code 3 (no connection). Its reconnect, set for 18 s
  later, began after about 40 s. So Steam's own timers or waits run late.
- Trial: Steam and the game on the x86_64 Wine run with Wine's plain sync instead of esync. Not verified yet.
- The report counts the packets sent and received every 10 s until the game runs.
- Known: a Steam that was opened again crashes after 6 to 8 s; the reason is not known yet.

## 0.9.46: Steam's window gets stricter Box64 settings too
- Seen with 0.9.45 (plain sync): Steam lost its server once, reconnected by itself for the first time and then stayed
  connected for more than four minutes. But all four `steamwebhelper.exe` processes had a thread at 100 %, and Steam
  handled no start request.
- `steamwebhelper.exe` gets stricter Box64 settings, `steam.exe` waits for translated code (`DYNAREC_WAIT=1`).
- When two or more window processes are busy all the time, twice in a row, they are ended (at most four times) and
  Steam opens its window again. Not verified on the phone yet.

## 0.9.47: steady picture
- When a game can't keep the frame cap for half a minute, the cap moves to the next rate the screen shows evenly
  (120 Hz: 60, 40, 30), and the higher rate is tried again after a steady minute. The rules existed in the app but ran
  only on devices with a vendor performance driver. Works for every game, no root; switch "Steady picture" in the quick
  menu, on by default. The player's cap stays the ceiling, the heat guard keeps priority.
- The performance hints for 64-bit games follow the current cap instead of a fixed 30 FPS budget.
- The report gets one line a minute with FPS, frame times, CPU, GPU and heat. Not measured on the phone yet.
- 0.9.46 on the phone: Steam accepted the start request for Mafia II Classic and stayed connected, but the preparing
  step ended with code 55 after exactly 101 s, twice, while Steam's service was busy. Open.
- Less work beside the game: the launch watch (file events, a process look every 2 s) ends after 3 minutes, then one
  look every 20 s; a game whose last run went fine writes only Wine's errors to the log. Runs through Valve's own
  client keep both.

## 0.9.48

- No shader recording: the Fossilize layer recorded every pipeline of every store game for GameNative's shared pools,
  whose server takes nothing from this app; the files were thrown away after each game. The pool lookup before a launch
  is gone too.
- Settings: gone are GameNative's shop recommendations, the shader upload switch and, on devices without a performance
  driver, the power control section.
- Frame limiter (Present path): a frame later than the cap asks for is released at once instead of being held for
  uneven times; its helper thread sleeps instead of looking 2000 times a second. On a model the longest frames get
  shorter, the average stays the same.
- Box64 logging is off unless switched on in settings; the memory of the whole process is no longer added up every 10 s;
  the steady picture knows the screen's current rate on the X11 display; frames counted twice on the copy path are not.
- New loading screen: a living pixel fire (`IgnyxFire.kt`) with the play sign, rising embers and an ember progress bar.
  The splash is no longer rebuilt on every frame while a game starts.
- The library opens as a console-style shelf (switched once, the layout menu keeps the others): the chosen cover springs
  forward, the others dim, the artwork drifts in, covers have a usable size on an upright phone.
- Game page: measured speed by app version (FPS, share of smooth frames, minutes, change). Kept only on the phone.
- Metro 2033 Redux and Metro: Last Light Redux start with light picture settings and, when the game language is Russian,
  in Russian (`user.cfg`, each file changed once, the player's later choices stay). Not tried on the phone yet.
