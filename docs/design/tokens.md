# Design tokens

Approved by the owner on 2026-12-23 with [TDD-0015](TDD-0015-consumer-ux.md). This table is the source; Android builds from it in `apps/android/.../ui/theme/Theme.kt`, and `ThemeTest` fails if a pair falls under its contrast.

| Token | Light | Dark | Use | Lowest contrast (light / dark) |
|---|---|---|---|---|
| ground | `#F5F3EE` | `#0E1113` | screen background | |
| surface | `#FFFFFF` | `#1A1F22` | cards, bars | |
| ink | `#14181C` | `#F2F0EA` | text | 16.1 / 14.6 |
| secondary | `#4A5560` | `#A9B4BE` | labels | 6.9 / 7.9 |
| accent | `#0B6B58` | `#4FC3A8` | actions, the current period | 5.8 / 7.7 |
| on accent | `#FFFFFF` | `#0E1113` | text on accent and on heart | 6.5 / 8.3 |
| heart | `#B42318` | `#FF8A7A` | heart rate, the stop action | 5.9 / 7.3 |
| series | `#77908B` | `#6B8580` | past bars, field borders | 3.1 / 4.2 |
| selected | `#D3E5DF` | `#20443C` | the chosen tab or chip, under ink | 13.7 / 9.5 |
| rule | `#D9D4C8` | `#333B40` | dividers (decoration only) | |

Text needs 4.5:1 and graphics 3:1, on the ground and on a surface. The contrast is the lowest of the two.

Type: the font of the system, with tabular numerals for every number that changes. The app follows the dark setting of the phone; there is no switch of its own.

The app icon (a route that ends in a dot) is provisional and neutral, until the public name is chosen ([ADR-0008](../adr/0008-project-codename.md)).
