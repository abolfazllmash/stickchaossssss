# Stick Chaos — Android (Kotlin)

Native Android port of the Stick Chaos runner. Single `View` + Canvas, no third-party deps.
Built with Kotlin DSL Gradle (`.kts`).

## Build

1. Open the `stick-chaos-android/` folder in **Android Studio (Hedgehog or newer)**.
2. Let Gradle sync — it will auto-create `gradle/wrapper/*` on first sync.
3. Run on a device or emulator (minSdk 24, landscape-locked).

Requires: AGP 8.5+, Kotlin 2.0, JDK 17.

## Controls

- **Tap top half of the screen** → JUMP
- **Hold bottom half of the screen** → DUCK
- **No slash button.** When the stickman is holding the Mongol saber, he auto-slices any obstacle that enters his reach zone — combos build automatically.

## Gameplay loop

- Run forward. Jump over spikes/cones/chickens/office workers. Duck under paper airplanes.
- **Sword pickups** (glowing yellow halo with a saber inside) float at jump-height every ~7–12s. Grab one to load **+3 charges (max 9)**.
- While armed: a faint red aura pulses around the stickman. Any obstacle entering the kill zone in front of him is **auto-bisected** with red-ink splatter and flying paper halves.
- Each slice consumes 1 charge and adds 1 to the **combo counter**. Combos decay after 1.9s of no slicing.

## Combo tiers (auto-displayed as big banners)

| Combo | Banner | Score × | Bonus |
|------:|:-------|:-------:|------:|
| 2 | DOUBLE SLICE  | 1.5× | +140 |
| 3 | TRIPLE!       | 2× | +260 |
| 5 | SLAUGHTER!    | 3× | +520 |
| 7 | BLOODBATH!!   | 4× | +800 |
| 10 | GODLIKE!!!   | 5× | +1300 |
| 15 | MONGOL FURY  | 7× | +2100 |
| 20 | REALITY ENDED | 10× | +3600 |

Tier 5+ also triggers a brief slow-mo for cinematic effect.

## On death

- Stickman ragdolls into 6 parts with real physics (head, torso, 4 limbs).
- 36-particle red-ink burst at the impact point.
- Screen shake + SYSTEM ERROR flash.
- After ~0.9s the entire scene gets **scribbled out** with marker strokes — the notebook angrily crosses you out.
- Random death card appears. Tap to retry.

## Project layout

```
stick-chaos-android/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
└── app/
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/stickchaos/
        │   ├── MainActivity.kt   — fullscreen host, immersive bars
        │   └── GameView.kt       — entire game (logic + canvas rendering)
        └── res/values/
            ├── strings.xml
            └── themes.xml
```

## Notes on visuals

Native bold sans-serif is used as a font fallback to keep the project zero-dependency.
For the exact notebook-doodle feel, drop **Permanent Marker** and **Patrick Hand** TTFs into
`app/src/main/res/font/` and load them with `ResourcesCompat.getFont()` in `GameView.init`, then
assign to `paintText.typeface`.

## Architecture

Everything lives in `GameView`. The view is sized at the logical resolution `980 × 360` and
matrix-scaled to the device viewport, so the game looks identical on every screen size.
The frame loop is driven by `postInvalidateOnAnimation()` (VSync-aligned, ~60Hz on most devices).
`dt` is computed from `System.nanoTime()` and clamped to 50ms to avoid spirals after pauses.
