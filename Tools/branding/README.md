# ChiyoGram Brand Assets

Single source of truth for generating ChiyoGram's launcher icons, monochrome themed icon, notification icon, and Android 12+ splash screen assets.

## Layout

- `colors.json`: Cursor geometry parameters (exact circular-arc fillets along a 44° up-right axis), 9 launcher icon palettes, and splash screen styling tokens.
- `sources/`: Master reference SVGs generated from the exact geometry:
  - `chiyogram.svg` — 512×512 Sakura Pink primary brand icon.
  - `monochrome.svg` — 108×108 Android 13+ hollow-outline themed icon.
  - `notification.svg` — 24×24 Style A hollow-outline status bar notification glyph.
- `community/`: Ready-to-upload 1024×1024 full-bleed Telegram community avatars (Scheme C):
  - `chiyogram_channel.png` — `@ChiyoGram_Channel` (Sakura Pink flagship icon).
  - `chiyogram_chat.png` — `@ChiyoGram_Chat` (Strawberry Cream `#FFF0F5` + Sakura Pink speech bubble).
  - `chiyogram_ci.png` — `@ChiyoGram_CI` (Night Slate `#1F2732` + Sakura Pink cursor + `CI` pill).
- `generate_icons.py`: Reproducible generator for `sources/*.svg`, `community/*.png`, and all corresponding Android resources under `TMessagesProj/src/main/res/`.

## Regenerating Resources

Requires Python 3.9+ and Pillow (`pip install pillow`):

```bash
python Tools/branding/generate_icons.py
```

On headless Linux environments without system sans-serif fonts installed, pass a bold font path or skip branding wordmark regeneration:

```bash
python Tools/branding/generate_icons.py --font /path/to/BoldFont.ttf
# or
python Tools/branding/generate_icons.py --skip-branding
```

## Launcher Icon Alias Mapping

Existing `<activity-alias>` component names in `AndroidManifest.xml` are intentionally preserved 1:1 to guarantee seamless overwrite upgrades without losing pinned home-screen shortcuts:

| Palette | Key | Background | Fill / Stroke | Manifest Alias | Default |
| :--- | :--- | :--- | :--- | :--- | :---: |
| Sakura | `sakura` | `#F77CA8` | `#FFFFFF` / `#141416` | `BlueIcon` | Yes |
| Milk Pink | `milk_pink` | `#FF9EC2` | `#FFFFFF` / `#141416` | `DefaultIcon` | No |
| Berry Rose | `berry_rose` | `#E54B84` | `#FFFFFF` / `#141416` | `ColorfulIcon` | No |
| Peach | `peach` | `#FF8B7B` | `#FFFFFF` / `#141416` | `GoogleIcon` | No |
| Lavender | `lavender` | `#B394E8` | `#FFFFFF` / `#141416` | `NeonIcon` | No |
| Periwinkle | `periwinkle` | `#748AF5` | `#FFFFFF` / `#141416` | `BlurBlueIcon` | No |
| Mint | `mint` | `#5EC99C` | `#FFFFFF` / `#141416` | `DarkGreenIcon` | No |
| Cream | `cream` | `#FFF0F5` | `#F77CA8` / `#141416` | `DarkBlueIcon` | No |
| Midnight | `midnight` | `#1A1A20` | `#F77CA8` / `#FFFFFF` | `NielloIcon` | No |
