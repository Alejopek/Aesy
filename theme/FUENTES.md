# Fuentes oficiales de las paletas

Todos los colores provienen directamente de los repositorios oficiales de cada tema. Cuando un par no cumplió el mínimo WCAG AA (4,5 para texto y `primary` sobre `surface`; 3,0 para `outline` sobre `surface`), primero se eligió otro color oficial del mismo tema y solo en los casos donde ninguno alcanzaba se ajustó la luminosidad en OKLCH lo mínimo posible.

## 1. Catppuccin (Latte, Frappé, Macchiato, Mocha)

- **Repositorio:** `catppuccin/palette`
- **URL exacta:** `https://raw.githubusercontent.com/catppuccin/palette/07d02aa110ef/palette.json`
- **Commit:** `07d02aa110ef` (rama `main`)
- **Licencia:** MIT

### Mapeo de roles

| Rol | Latte | Frappé | Macchiato | Mocha |
|---|---|---|---|---|
| `surface` | `base` `#eff1f5` | `base` `#303446` | `base` `#24273a` | `base` `#1e1e2e` |
| `surface_low` | `mantle` `#e6e9ef` | `mantle` `#292c3c` | `mantle` `#1e2030` | `mantle` `#181825` |
| `surface_high` | `crust` `#dce0e8` | `surface0` `#414559` | `surface0` `#363a4f` | `surface0` `#313244` |
| `on_surface` | `text` `#4c4f69` | `text` `#c6d0f5` | `text` `#cad3f5` | `text` `#cdd6f4` |
| `on_surface_variant` | `subtext1` `#5c5f77` | `subtext1` `#b5bfe2` | `subtext0` `#a5adcb` | `subtext0` `#a6adc8` |
| `outline` | `subtext0` `#6c6f85` | `overlay1` `#838ba7` | `overlay0` `#6e738d` | `overlay0` `#6c7086` |
| `primary` | `mauve` `#8839ef` | `blue` `#8caaee` | `blue` `#8aadf4` | `blue` `#89b4fa` |
| `on_primary` | `base` `#eff1f5` | `crust` `#232634` | `crust` `#181926` | `crust` `#11111b` |
| `primary_container` | `surface0` `#ccd0da` | `surface0` `#414559` | `surface0` `#363a4f` | `surface0` `#313244` |
| `on_primary_container` | `text` `#4c4f69` | `text` `#c6d0f5` | `text` `#cad3f5` | `text` `#cdd6f4` |
| `secondary` | `blue` `#1e66f5` → **`#1b63f2`** | `mauve` `#ca9ee6` | `mauve` `#c6a0f6` | `mauve` `#cba6f7` |
| `on_secondary` | `base` `#eff1f5` | `crust` `#232634` | `crust` `#181926` | `crust` `#11111b` |
| `tertiary` | `teal` `#179299` → **`#007a81`** | `teal` `#81c8be` | `teal` `#8bd5ca` | `teal` `#94e2d5` |
| `on_tertiary` | `base` `#eff1f5` | `crust` `#232634` | `crust` `#181926` | `crust` `#11111b` |
| `error` | `red` `#d20f39` | `red` `#e78284` | `red` `#ed8796` | `red` `#f38ba8` |
| `on_error` | `base` `#eff1f5` | `crust` `#232634` | `crust` `#181926` | `crust` `#11111b` |

Notas:
- `catppuccin-latte`: se usó `mauve` (`#8839ef`, oficial) en `primary` porque `blue` (`#1e66f5`) da 4,34 sobre `base`. En Frappé se eligieron los colores oficiales `subtext1` y `overlay1` porque `subtext0` y `overlay0` no llegaban a 4,5/3,0.

---

## 2. Gruvbox (Dark, Light)

- **Repositorio:** `morhetz/gruvbox`
- **URL exacta:** `https://raw.githubusercontent.com/morhetz/gruvbox/ef8864bb42bf/colors/gruvbox.vim`
- **Commit:** `ef8864bb42bf` (rama `master`)
- **Licencia:** MIT/X11 (declarada en `README.md`)

### Mapeo de roles

| Rol | Dark | Light |
|---|---|---|
| `surface` | `dark0` `#282828` | `light0` `#fbf1c7` |
| `surface_low` | `dark0_hard` `#1d2021` | `light0_soft` `#f2e5bc` |
| `surface_high` | `dark1` `#3c3836` | `light1` `#ebdbb2` |
| `on_surface` | `light1` `#ebdbb2` | `dark1` `#3c3836` |
| `on_surface_variant` | `light3` `#bdae93` | `dark2` `#504945` |
| `outline` | `dark4` `#7c6f64` | `dark4` `#7c6f64` |
| `primary` | `bright_blue` `#83a598` | `faded_blue` `#076678` |
| `on_primary` | `dark0_hard` `#1d2021` | `light0` `#fbf1c7` |
| `primary_container` | `dark1` `#3c3836` | `light1` `#ebdbb2` |
| `on_primary_container` | `light1` `#ebdbb2` | `dark1` `#3c3836` |
| `secondary` | `bright_purple` `#d3869b` | `faded_purple` `#8f3f71` |
| `on_secondary` | `dark0_hard` `#1d2021` | `light0` `#fbf1c7` |
| `tertiary` | `bright_green` `#b8bb26` | `faded_green` `#79740e` → **`#767006`** |
| `on_tertiary` | `dark0_hard` `#1d2021` | `light0` `#fbf1c7` |
| `error` | `bright_red` `#fb4934` | `faded_red` `#9d0006` |
| `on_error` | `dark0_hard` `#1d2021` | `light0` `#fbf1c7` |

---

## 3. Nord

- **Repositorio:** `nordtheme/nord`
- **URL exacta:** `https://raw.githubusercontent.com/nordtheme/nord/1cef71605416/src/nord.css`
- **Commit:** `1cef71605416` (rama `develop`)
- **Licencia:** MIT

### Mapeo de roles

| Rol | Color oficial |
|---|---|
| `surface` | `nord0` `#2e3440` |
| `surface_low` | `nord0` `#2e3440` |
| `surface_high` | `nord1` `#3b4252` |
| `on_surface` | `nord6` `#eceff4` |
| `on_surface_variant` | `nord4` `#d8dee9` |
| `outline` | `nord9` `#81a1c1` |
| `primary` | `nord8` `#88c0d0` |
| `on_primary` | `nord0` `#2e3440` |
| `primary_container` | `nord1` `#3b4252` |
| `on_primary_container` | `nord6` `#eceff4` |
| `secondary` | `nord9` `#81a1c1` |
| `on_secondary` | `nord0` `#2e3440` |
| `tertiary` | `nord14` `#a3be8c` |
| `on_tertiary` | `nord0` `#2e3440` |
| `error` | `nord11` `#bf616a` → **`#e17f87`** |
| `on_error` | `nord0` `#2e3440` |

---

## 4. Tokyo Night (Night, Storm, Moon, Day)

- **Repositorio:** `folke/tokyonight.nvim`
- **URLs exactas:**
  - `https://raw.githubusercontent.com/folke/tokyonight.nvim/590951094a8f/lua/tokyonight/colors/night.lua`
  - `https://raw.githubusercontent.com/folke/tokyonight.nvim/590951094a8f/lua/tokyonight/colors/storm.lua`
  - `https://raw.githubusercontent.com/folke/tokyonight.nvim/590951094a8f/lua/tokyonight/colors/moon.lua`
  - `https://raw.githubusercontent.com/folke/tokyonight.nvim/590951094a8f/extras/lua/tokyonight_day.lua`
- **Commit:** `590951094a8f` (rama `main`)
- **Licencia:** Apache-2.0

### Mapeo de roles

| Rol | Night | Storm | Moon | Day |
|---|---|---|---|---|
| `surface` | `bg` `#1a1b26` | `bg` `#24283b` | `bg` `#222436` | `bg` `#e1e2e7` |
| `surface_low` | `bg_dark` `#16161e` | `bg_dark` `#1f2335` | `bg_dark` `#1e2030` | `bg_dark` `#d0d5e3` |
| `surface_high` | `bg_highlight` `#292e42` | `bg_highlight` `#292e42` | `bg_highlight` `#2f334d` | `bg_highlight` `#c4c8da` |
| `on_surface` | `fg` `#c0caf5` | `fg` `#c0caf5` | `fg` `#c8d3f5` | `fg` `#3760bf` → **`#284fac`** |
| `on_surface_variant` | `fg_dark` `#a9b1d6` | `fg_dark` `#a9b1d6` | `fg_dark` `#828bb8` → **`#919ac8`** | `fg` `#3760bf` → **`#284fac`** |
| `outline` | `dark5` `#737aa2` | `dark5` `#737aa2` | `comment` `#636da6` | `dark5` `#68709a` |
| `primary` | `blue` `#7aa2f7` | `blue` `#7aa2f7` | `blue` `#82aaff` | `fg` `#3760bf` |
| `on_primary` | `bg_dark` `#16161e` | `bg_dark1` `#1b1e2d` | `bg_dark1` `#191b29` | `bg` `#e1e2e7` |
| `primary_container` | `bg_highlight` `#292e42` | `fg_gutter` `#3b4261` | `bg_highlight` `#2f334d` | `bg_dark` `#d0d5e3` |
| `on_primary_container` | `fg` `#c0caf5` | `fg` `#c0caf5` | `fg` `#c8d3f5` | `fg` `#3760bf` → **`#284fac`** |
| `secondary` | `magenta` `#bb9af7` | `magenta` `#bb9af7` | `magenta` `#c099ff` | `purple` `#7847bd` |
| `on_secondary` | `bg_dark` `#16161e` | `bg_dark1` `#1b1e2d` | `bg_dark1` `#191b29` | `bg` `#e1e2e7` |
| `tertiary` | `green1` `#73daca` | `green1` `#73daca` | `teal` `#4fd6be` | `blue1` `#006a83` |
| `on_tertiary` | `bg_dark` `#16161e` | `bg_dark1` `#1b1e2d` | `bg_dark1` `#191b29` | `bg` `#e1e2e7` |
| `error` | `red` `#f7768e` | `red` `#f7768e` | `red` `#ff757f` | `red1` `#c64343` → **`#b83538`** |
| `on_error` | `bg_dark` `#16161e` | `bg_dark1` `#1b1e2d` | `bg_dark1` `#191b29` | `bg` `#e1e2e7` |

Notas:
- En Night y Storm se eligió `dark5` (`#737aa2`, oficial) en `outline` porque `comment` (`#565f89`) no alcanzaba 3,0 sobre `bg`.

---

## 5. Dracula

- **Repositorio:** `dracula/dracula-theme`
- **URL exacta:** `https://raw.githubusercontent.com/dracula/dracula-theme/f7dd2bb6a8a3/README.md`
- **Commit:** `f7dd2bb6a8a3` (rama `main`)
- **Licencia:** MIT

### Mapeo de roles

| Rol | Color oficial |
|---|---|
| `surface` | Background `#282a36` |
| `surface_low` | Background `#282a36` |
| `surface_high` | Current Line `#44475a` |
| `on_surface` | Foreground `#f8f8f2` |
| `on_surface_variant` | Foreground `#f8f8f2` |
| `outline` | Comment `#6272a4` |
| `primary` | Purple `#bd93f9` |
| `on_primary` | Background `#282a36` |
| `primary_container` | Current Line `#44475a` |
| `on_primary_container` | Foreground `#f8f8f2` |
| `secondary` | Pink `#ff79c6` |
| `on_secondary` | Background `#282a36` |
| `tertiary` | Cyan `#8be9fd` |
| `on_tertiary` | Background `#282a36` |
| `error` | Red `#ff5555` |
| `on_error` | Background `#282a36` |

Sin ajustes.

---

## 6. Rosé Pine (main, Moon, Dawn)

- **Repositorio:** `rose-pine/palette`
- **URL exacta:** `https://raw.githubusercontent.com/rose-pine/palette/92af52b465ab/palette.json`
- **Commit:** `92af52b465ab` (rama `main`)
- **Licencia:** MIT

### Mapeo de roles

| Rol | main | Moon | Dawn |
|---|---|---|---|
| `surface` | `base` `#191724` | `base` `#232136` | `base` `#faf4ed` |
| `surface_low` | `base` `#191724` | `base` `#232136` | `surface` `#fffaf3` |
| `surface_high` | `overlay` `#26233a` | `overlay` `#393552` | `overlay` `#f2e9e1` |
| `on_surface` | `text` `#e0def4` | `text` `#e0def4` | `text` `#464261` |
| `on_surface_variant` | `subtle` `#908caa` | `subtle` `#908caa` → **`#a29ebc`** | `subtle` `#797593` → **`#6b6684`** |
| `outline` | `muted` `#6e6a86` | `muted` `#6e6a86` | `subtle` `#797593` |
| `primary` | `iris` `#c4a7e7` | `iris` `#c4a7e7` | `pine` `#286983` |
| `on_primary` | `base` `#191724` | `base` `#232136` | `surface` `#fffaf3` |
| `primary_container` | `overlay` `#26233a` | `overlay` `#393552` | `overlay` `#f2e9e1` |
| `on_primary_container` | `text` `#e0def4` | `text` `#e0def4` | `text` `#464261` |
| `secondary` | `rose` `#ebbcba` | `rose` `#ea9a97` | `iris` `#907aa9` → **`#7d6795`** |
| `on_secondary` | `base` `#191724` | `base` `#232136` | `surface` `#fffaf3` |
| `tertiary` | `foam` `#9ccfd8` | `foam` `#9ccfd8` | `foam` `#56949f` → **`#3e7d87`** |
| `on_tertiary` | `base` `#191724` | `base` `#232136` | `surface` `#fffaf3` |
| `error` | `love` `#eb6f92` | `love` `#eb6f92` | `love` `#b4637a` → **`#ab5b72`** |
| `on_error` | `base` `#191724` | `base` `#232136` | `surface` `#fffaf3` |

Notas:
- En Dawn se eligió `pine` (`#286983`, oficial) para `primary` porque `iris` (`#907aa9`) no alcanzaba 4,5 sobre `base`.

---

## 7. Everforest (Dark, Light — medium)

- **Repositorio:** `sainnhe/everforest`
- **URL exacta:** `https://raw.githubusercontent.com/sainnhe/everforest/755cfac99d73/autoload/everforest.vim`
- **Commit:** `755cfac99d73` (rama `master`)
- **Licencia:** MIT

### Mapeo de roles

| Rol | Dark | Light |
|---|---|---|
| `surface` | `bg0` `#2d353b` | `bg0` `#fdf6e3` |
| `surface_low` | `bg_dim` `#232a2e` | `bg_dim` `#efebd4` |
| `surface_high` | `bg2` `#3d484d` | `bg3` `#e6e2cc` |
| `on_surface` | `fg` `#d3c6aa` | `fg` `#5c6a72` → **`#59666e`** |
| `on_surface_variant` | `grey2` `#9da9a0` → **`#aab7ad`** | `fg` `#5c6a72` → **`#59666e`** |
| `outline` | `grey1` `#859289` | `grey2` `#829181` |
| `primary` | `green` `#a7c080` | `green` `#8da101` → **`#697800`** |
| `on_primary` | `bg_dim` `#232a2e` | `bg0` `#fdf6e3` |
| `primary_container` | `bg_green` `#425047` | `bg_green` `#f0f1d2` |
| `on_primary_container` | `fg` `#d3c6aa` | `fg` `#5c6a72` → **`#59666e`** |
| `secondary` | `blue` `#7fbbb3` | `blue` `#3a94c5` → **`#1478a8`** |
| `on_secondary` | `bg_dim` `#232a2e` | `bg0` `#fdf6e3` |
| `tertiary` | `purple` `#d699b6` | `aqua` `#35a77c` → **`#00815b`** |
| `on_tertiary` | `bg_dim` `#232a2e` | `bg0` `#fdf6e3` |
| `error` | `red` `#e67e80` | `red` `#f85552` → **`#d53135`** |
| `on_error` | `bg_dim` `#232a2e` | `bg0` `#fdf6e3` |

---

## 8. Kanagawa (Wave, Dragon, Lotus)

- **Repositorio:** `rebelot/kanagawa.nvim`
- **URL exacta:** `https://raw.githubusercontent.com/rebelot/kanagawa.nvim/bb85e4bfc8d8/lua/kanagawa/colors.lua`
- **Commit:** `bb85e4bfc8d8` (rama `master`)
- **Licencia:** MIT

### Mapeo de roles

| Rol | Wave | Dragon | Lotus |
|---|---|---|---|
| `surface` | `sumiInk3` `#1f1f28` | `dragonBlack3` `#181616` | `lotusWhite3` `#f2ecbc` |
| `surface_low` | `sumiInk0` `#16161d` | `dragonBlack0` `#0d0c0c` | `lotusWhite2` `#e5ddb0` |
| `surface_high` | `sumiInk4` `#2a2a37` | `dragonBlack4` `#282727` | `lotusWhite1` `#dcd5ac` |
| `on_surface` | `fujiWhite` `#dcd7ba` | `dragonWhite` `#c5c9c5` | `lotusInk1` `#545464` |
| `on_surface_variant` | `oldWhite` `#c8c093` | `dragonGray` `#a6a69c` | `lotusInk2` `#43436c` |
| `outline` | `fujiGray` `#727169` | `dragonGray3` `#7a8382` | `lotusGray2` `#716e61` |
| `primary` | `crystalBlue` `#7e9cd8` | `dragonBlue2` `#8ba4b0` | `lotusBlue4` `#4d699b` |
| `on_primary` | `sumiInk0` `#16161d` | `dragonBlack0` `#0d0c0c` | `lotusWhite3` `#f2ecbc` |
| `primary_container` | `waveBlue1` `#223249` | `dragonBlack4` `#282727` | `lotusBlue1` `#c7d7e0` |
| `on_primary_container` | `fujiWhite` `#dcd7ba` | `dragonWhite` `#c5c9c5` | `lotusInk2` `#43436c` |
| `secondary` | `oniViolet` `#957fb8` | `dragonViolet` `#8992a7` | `lotusViolet4` `#624c83` |
| `on_secondary` | `sumiInk0` `#16161d` | `dragonBlack0` `#0d0c0c` | `lotusWhite3` `#f2ecbc` |
| `tertiary` | `waveAqua2` `#7aa89f` | `dragonAqua` `#8ea4a2` | `lotusAqua` `#597b75` → **`#4f706b`** |
| `on_tertiary` | `sumiInk0` `#16161d` | `dragonBlack0` `#0d0c0c` | `lotusWhite3` `#f2ecbc` |
| `error` | `peachRed` `#ff5d62` | `dragonRed` `#c4746e` | `lotusRed` `#c84053` → **`#bf384c`** |
| `on_error` | `sumiInk0` `#16161d` | `dragonBlack0` `#0d0c0c` | `lotusWhite3` `#f2ecbc` |

Notas:
- En Wave se usó `peachRed` (`#ff5d62`, oficial) sobre `sumiInk0` (`#16161d`, 6,00) en lugar de `samuraiRed` sobre `fujiWhite`. Dragon no tiene ajustes.

---

## 9. One Dark

- **Repositorio:** `atom/one-dark-syntax`
- **URL exacta:** `https://raw.githubusercontent.com/atom/one-dark-syntax/9c96f4454362/styles/colors.less`
- **Commit:** `9c96f4454362` (rama `master`)
- **Licencia:** MIT

### Mapeo de roles (HSL oficial convertido a sRGB)

| Rol | Variable HSL oficial | Hex |
|---|---|---|
| `surface` | `@syntax-bg` `hsl(220, 13%, 18%)` | `#282c34` |
| `surface_low` | `@syntax-bg` `hsl(220, 13%, 18%)` | `#282c34` |
| `surface_high` | `@syntax-bg` `hsl(220, 13%, 18%)` | `#282c34` |
| `on_surface` | `@mono-1` `hsl(220, 14%, 71%)` | `#abb2bf` |
| `on_surface_variant` | `@mono-2` `hsl(220, 9%, 55%)` `#828997` → **`#8b93a1`** | `#8b93a1` |
| `outline` | `@mono-3` `hsl(220, 10%, 40%)` `#5c6370` → **`#6d7582`** | `#6d7582` |
| `primary` | `@hue-2` `hsl(207, 82%, 66%)` | `#61afef` |
| `on_primary` | `@syntax-bg` `hsl(220, 13%, 18%)` | `#282c34` |
| `primary_container` | `@syntax-bg` `hsl(220, 13%, 18%)` | `#282c34` |
| `on_primary_container` | `@mono-1` `hsl(220, 14%, 71%)` | `#abb2bf` |
| `secondary` | `@hue-3` `hsl(286, 60%, 67%)` | `#c678dd` |
| `on_secondary` | `@syntax-bg` `hsl(220, 13%, 18%)` | `#282c34` |
| `tertiary` | `@hue-1` `hsl(187, 47%, 55%)` | `#56b6c2` |
| `on_tertiary` | `@syntax-bg` `hsl(220, 13%, 18%)` | `#282c34` |
| `error` | `@hue-5` `hsl(355, 65%, 65%)` `#e06c75` → **`#e36e77`** | `#e36e77` |
| `on_error` | `@syntax-bg` `hsl(220, 13%, 18%)` | `#282c34` |

---

## 10. Solarized (Dark, Light)

- **Repositorio:** `altercation/solarized`
- **URL exacta:** `https://raw.githubusercontent.com/altercation/solarized/62f656a02f93/vim-colors-solarized/colors/solarized.vim`
- **Commit:** `62f656a02f93` (rama `master`)
- **Licencia:** MIT

### Mapeo de roles

| Rol | Dark | Light |
|---|---|---|
| `surface` | `base03` `#002b36` | `base3` `#fdf6e3` |
| `surface_low` | `base03` `#002b36` | `base2` `#eee8d5` |
| `surface_high` | `base02` `#073642` | `base2` `#eee8d5` |
| `on_surface` | `base1` `#93a1a1` | `base01` `#586e75` → **`#576c73`** |
| `on_surface_variant` | `base0` `#839496` → **`#8a9c9e`** | `base00` `#657b83` → **`#576c74`** |
| `outline` | `base00` `#657b83` | `base00` `#657b83` |
| `primary` | `blue` `#268bd2` → **`#3093da`** | `blue` `#268bd2` → **`#0076bb`** |
| `on_primary` | `base03` `#002b36` | `base3` `#fdf6e3` |
| `primary_container` | `base02` `#073642` | `base2` `#eee8d5` |
| `on_primary_container` | `base1` `#93a1a1` | `base01` `#586e75` → **`#576c73`** |
| `secondary` | `cyan` `#2aa198` | `cyan` `#2aa198` → **`#007f78`** |
| `on_secondary` | `base03` `#002b36` | `base3` `#fdf6e3` |
| `tertiary` | `green` `#859900` | `violet` `#6c71c4` → **`#6569bc`** |
| `on_tertiary` | `base03` `#002b36` | `base3` `#fdf6e3` |
| `error` | `red` `#dc322f` → **`#f95148`** | `red` `#dc322f` → **`#d72d2b`** |
| `on_error` | `base03` `#002b36` | `base3` `#fdf6e3` |

---

## Resumen de ajustes de luminosidad en OKLCH

| Tema | Rol | Valor oficial | Valor usado | Motivo |
|---|---|---|---|---|
| `catppuccin-latte` | `secondary` | `#1e66f5` (`blue`) | `#1b63f2` | 4,34 < 4,5 con `on_secondary` `#eff1f5` |
| `catppuccin-latte` | `tertiary` | `#179299` (`teal`) | `#007a81` | 3,31 < 4,5 con `on_tertiary` `#eff1f5` |
| `gruvbox-light` | `tertiary` | `#79740e` (`faded_green`) | `#767006` | 4,29 < 4,5 con `on_tertiary` `#fbf1c7` |
| `nord` | `error` | `#bf616a` (`nord11`) | `#e17f87` | 3,05 < 4,5 con `on_error` `#2e3440` (y 3,55 con `#eceff4`) |
| `tokyo-night-moon` | `on_surface_variant` | `#828bb8` (`fg_dark`) | `#919ac8` | 3,72 < 4,5 sobre `surface_high` `#2f334d` |
| `tokyo-night-day` | `on_surface`, `on_surface_variant`, `on_primary_container` | `#3760bf` (`fg`) | `#284fac` | 3,52–3,99 < 4,5 sobre `surface_low`/`surface_high` |
| `tokyo-night-day` | `error` | `#c64343` (`red1`) | `#b83538` | 3,79 < 4,5 con `on_error` `#e1e2e7` |
| `rose-pine-moon` | `on_surface_variant` | `#908caa` (`subtle`) | `#a29ebc` | 3,61 < 4,5 sobre `surface_high` `#393552` |
| `rose-pine-dawn` | `on_surface_variant` | `#797593` (`subtle`) | `#6b6684` | 3,67–4,23 < 4,5 sobre superficies |
| `rose-pine-dawn` | `secondary` | `#907aa9` (`iris`) | `#7d6795` | 3,65 < 4,5 con `on_secondary` `#fffaf3` |
| `rose-pine-dawn` | `tertiary` | `#56949f` (`foam`) | `#3e7d87` | 3,30 < 4,5 con `on_tertiary` `#fffaf3` |
| `rose-pine-dawn` | `error` | `#b4637a` (`love`) | `#ab5b72` | 4,04 < 4,5 con `on_error` `#fffaf3` |
| `everforest-dark` | `on_surface_variant` | `#9da9a0` (`grey2`) | `#aab7ad` | 3,86 < 4,5 sobre `surface_high` `#3d484d` |
| `everforest-light` | `on_surface`, `on_surface_variant`, `on_primary_container` | `#5c6a72` (`fg`) | `#59666e` | 4,29 < 4,5 sobre `surface_high` `#e6e2cc` |
| `everforest-light` | `primary` | `#8da101` (`green`) | `#697800` | 2,69 < 4,5 sobre `surface` / `on_primary` `#fdf6e3` |
| `everforest-light` | `secondary` | `#3a94c5` (`blue`) | `#1478a8` | 3,13 < 4,5 con `on_secondary` `#fdf6e3` |
| `everforest-light` | `tertiary` | `#35a77c` (`aqua`) | `#00815b` | 2,79 < 4,5 con `on_tertiary` `#fdf6e3` |
| `everforest-light` | `error` | `#f85552` (`red`) | `#d53135` | 3,04 < 4,5 con `on_error` `#fdf6e3` |
| `kanagawa-lotus` | `tertiary` | `#597b75` (`lotusAqua`) | `#4f706b` | 3,88 < 4,5 con `on_tertiary` `#f2ecbc` |
| `kanagawa-lotus` | `error` | `#c84053` (`lotusRed`) | `#bf384c` | 4,06 < 4,5 con `on_error` `#f2ecbc` |
| `one-dark` | `on_surface_variant` | `#828997` (`@mono-2`) | `#8b93a1` | 3,98 < 4,5 sobre `surface` `#282c34` |
| `one-dark` | `outline` | `#5c6370` (`@mono-3`) | `#6d7582` | 2,32 < 3,0 sobre `surface` `#282c34` |
| `one-dark` | `error` | `#e06c75` (`@hue-5`) | `#e36e77` | 4,38 < 4,5 con `on_error` `#282c34` |
| `solarized-dark` | `on_surface_variant` | `#839496` (`base0`) | `#8a9c9e` | 4,11 < 4,5 sobre `surface_high` `#073642` |
| `solarized-dark` | `primary` | `#268bd2` (`blue`) | `#3093da` | 4,08 < 4,5 sobre `surface` / `on_primary` `#002b36` |
| `solarized-dark` | `error` | `#dc322f` (`red`) | `#f95148` | 3,25 < 4,5 con `on_error` `#002b36` |
| `solarized-light` | `on_surface`, `on_primary_container` | `#586e75` (`base01`) | `#576c73` | 4,39 < 4,5 sobre `surface_low`/`surface_high` `#eee8d5` |
| `solarized-light` | `on_surface_variant` | `#657b83` (`base00`) | `#576c74` | 3,64–4,13 < 4,5 sobre superficies |
| `solarized-light` | `primary` | `#268bd2` (`blue`) | `#0076bb` | 3,41 < 4,5 sobre `surface` / `on_primary` `#fdf6e3` |
| `solarized-light` | `secondary` | `#2aa198` (`cyan`) | `#007f78` | 2,93 < 4,5 con `on_secondary` `#fdf6e3` |
| `solarized-light` | `tertiary` | `#6c71c4` (`violet`) | `#6569bc` | 4,06 < 4,5 con `on_tertiary` `#fdf6e3` |
| `solarized-light` | `error` | `#dc322f` (`red`) | `#d72d2b` | 4,29 < 4,5 con `on_error` `#fdf6e3` |
