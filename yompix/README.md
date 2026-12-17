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
