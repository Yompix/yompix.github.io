# Ready Mali settings (read by Ignyx Play)

`mali.json` is read by the app from
https://raw.githubusercontent.com/Yompix/yompix.github.io/ignyx-play/yompix/configs/mali.json
about every 6 hours. Editing it does not rebuild the APK.

Entry:

    { "game": "BioShock", "store": "steam", "gpu": "arm:g7__", "note": "...", "config": { ...exported container config... } }

- `gpu`: exact chip (`arm:g720`) wins over a family (`arm:g7__`, one `_` per further digit).
- `config`: a container config (Export config in the game's menu). The app keeps only allowed keys
  (same allowlist as shared configs: no programs, paths or loader variables) and needs
  `containerVariant`, `wineVersion`, `dxwrapper`, `dxwrapperConfig`, or the entry is skipped.
- Only add settings that were checked on a real Mali phone. Never add Steam data or anything personal.
- Limits: 256 KB, 500 entries, `"format": 1`. A broken file is ignored and the last good copy stays.
