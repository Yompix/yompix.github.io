# Ignyx Play (test build)

Ignyx Play is a modified version of GameNative (https://github.com/utkarshdalal/GameNative),
licensed under GPL-3.0 (see LICENSE). This branch holds the full source of every build.

Changes by yompix (t.me/yompixgames), first round, Dec 2026:
- own app id `com.yompix.ignyxplay` and name, installs next to GameNative;
- no analytics (PostHog not set up), no automatic code map / code page uploads, no paywall key;
- tuned for Mali GPUs: "known" community configs made on other GPU families are not applied on Mali;
- one-tap crash log: after a short run (under 4 minutes) the Wine/DXVK/Vulkan-wrapper log is collected,
  cleaned of the Steam account name, Steam ID, e-mails and tokens, and posted as text to paste.rs
  (fallback dpaste.com); the short code is copied for the user to paste into the chat.

The signing key in yompix/ is a public test key for test builds only.
