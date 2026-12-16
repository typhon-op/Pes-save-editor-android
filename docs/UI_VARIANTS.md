# Ten UI variants

All ten variants share one save engine: `BudgetState` and `Pes13State` plus the verified
`MlBudget`, `BalFocus`, `Pes13Save`, `Pes13Crypt`, import/export and session code. A variant
changes only the root composable, navigation, layout, palette, background and typography.

| Flavor | APK label | Application ID | Version name | Design |
| --- | --- | --- | --- | --- |
| ui01 | TYphon 01 Command Pitch | `com.typhon.peseditor` | `0.2-UI01` | Original night-stadium single screen. Matchday header, staged finance cards, frosted action dock. |
| ui02 | TYphon 02 Parchment Almanac | `com.typhon.peseditor.ui02` | `0.2-UI02` | Light print editorial. Serif masthead, ruled paper, underlined section tabs, outlined buttons. |
| ui03 | TYphon 03 Midnight Arcade | `com.typhon.peseditor.ui03` | `0.2-UI03` | Neon arcade grid. `PES//EDIT` marquee, pill game switch, three "stage" tabs. |
| ui04 | TYphon 04 Control Room | `com.typhon.peseditor.ui04` | `0.2-UI04` | Industrial console. Numbered left rail controls three pages. |
| ui05 | TYphon 05 Five Step Caddy | `com.typhon.peseditor.ui05` | `0.2-UI05` | Guided five-step wizard: tee off, pick career, edit, review, clubhouse, with Back/Next. |
| ui06 | TYphon 06 Green Screen Terminal | `com.typhon.peseditor.ui06` | `0.2-UI06` | Green-on-black terminal with command prompts, scanlines and numbered text tabs. |
| ui07 | TYphon 07 Matchday Magazine | `com.typhon.peseditor.ui07` | `0.2-UI07` | Light magazine cover: gradient hero, issue label, pill tabs and feed cards. |
| ui08 | TYphon 08 Split Console | `com.typhon.peseditor.ui08` | `0.2-UI08` | Master-detail console with a career slot strip and console tabs. |
| ui09 | TYphon 09 Retro Scoreboard | `com.typhon.peseditor.ui09` | `0.2-UI09` | Amber retro stadium scoreboard with bordered display and period tabs. |
| ui10 | TYphon 10 Carousel Deck | `com.typhon.peseditor.ui10` | `0.2-UI10` | Card deck pager with PREV/NEXT controls and page dots. |

UI 01 keeps the original application ID so it installs over the existing app. UI 02 to UI 10
have their own application ID and can be installed side by side.

Build all:

```bash
./gradlew :app:assembleUi01Release :app:assembleUi02Release :app:assembleUi03Release \
  :app:assembleUi04Release :app:assembleUi05Release :app:assembleUi06Release \
  :app:assembleUi07Release :app:assembleUi08Release :app:assembleUi09Release \
  :app:assembleUi10Release
```

Each APK is written to `app/build/outputs/apk/uiNN/release/app-uiNN-release.apk`.
