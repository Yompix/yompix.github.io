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
Ignyx Play does not collect analytics and does not send your device, GPU or game data to any server of its own or to GameNative.
Your Steam login stays on your phone and goes only to Steam.
The only thing that can leave your phone is a game log after a quick crash: it is cleaned of names and paths and posted to paste.rs (or dpaste.com), and you get a short code. Nobody can find the log without that code, and yompix sees it only if you send the code.
