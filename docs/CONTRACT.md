# For Run — Technical Contract v1

All agents must follow this. Do not copy assets, characters, maps, animations or names from The Last of Us or any other game. Everything is original work created in Blender / Java for this project.

## 1. Coordinates and units
- Meters. Right-handed Y-up: **+X east, +Y up, +Z forward/south**. Ground at `y = 0`.
- Character yaw `0` faces **+Z**. Forward vector = `(sin(yaw), 0, cos(yaw))`. Positive yaw turns +Z toward +X.
- Map is bounded: `x, z in [-35, +35]`, 70×70 m. Perimeter wall colliders keep the player inside.
- Player collision: radius `0.35 m`, standing eye height `1.55 m`, crouch eye height `0.95 m`.
- Enemy collision: radius `0.40 m`, eye height `1.60 m`.

## 2. Character asset contract (`assets/character.glb`)
- Binary glTF 2.0 (`.glb`), Y-up, meters, feet at `y = 0`, origin between feet, faces **+Z**, height about `1.80 m`.
- Original adult post-apocalyptic survivor in a grounded, tired, weighty style (worn hooded jacket, cargo pants, boots, backpack, optional flashlight). No copyrighted likeness/logos.
- Low poly: **≤ 8000 triangles**, single skinned mesh (or a few primitives), **≤ 24 deform bones**, one skin, no external textures; per-material `baseColorFactor` (flat colors, no texture files needed) and/or vertex colors.
- Material names starting with `jacket`, `pants`, `skin`, `boots`, `pack` are useful for enemy tinting.
- Rig: clear FK bones, e.g. `root`, `hips`, `spine`, `chest`, `neck`, `head`, `shoulder.L/R`, `upper_arm.L/R`, `lower_arm.L/R`, `hand.L/R`, `thigh.L/R`, `shin.L/R`, `foot.L/R`. No un-baked IK/constraints in exported GLB. Weights normalized (`Σw = 1`, max 4 influences per vertex).
- Source files: `assets/source/character_rig.blend` (model+rig) and `assets/source/character_anim.blend` (final).

### Animation clips (exact names)
All clips must be in `assets/character.glb`, 30 fps, **in-place** (`root`/`hips` horizontal translation = 0, vertical bob allowed), keyframes on bones. Use rotation quaternions; bake any constraints.

| clip | loop | duration | notes |
|---|---|---|---|
| `idle` | loop | 2.4 s | tired breathing, subtle weight shift, backpack sway |
| `walk` | loop | 1.0 s | heavy grounded walk, ~1.8–2.0 m/s stride cadence |
| `run` | loop | 0.7 s | tired jog/run, torso lean, ~4.2–4.6 m/s |
| `sprint` | loop | 0.55 s | urgent sprint, stronger lean/arm drive, ~6.2–6.8 m/s |
| `crouch_idle` | loop | 2.4 s | low crouch, compact silhouette, breathing |
| `crouch_walk` | loop | 1.1 s | careful crouch steps, ~1.2–1.4 m/s |
| `vault` | once | 0.9 s | hands on low obstacle, push over, land; in-place |
| `pickup` | once | 0.9 s | crouch/bend down, grab, return |
| `hurt` | once | 0.5 s | flinch from hit, guard recoil |
| `shove` | once | 0.6 s | quick two-handed shove/melee push |
| `death` | once | 1.6 s | stagger then collapse; hold final pose |

Loop clips: first and last keyed pose identical. One-shot clips start/end near reference pose where sensible. Keep feet near ground plane; avoid obvious foot sliding at the speeds above.

## 3. Map contract (`assets/map.json`)
UTF-8 JSON, schema:

```json
{
  "name": "For Run — Quarantine Block",
  "width": 70,
  "depth": 70,
  "ground": { "color": "#2a2823" },
  "atmosphere": {
    "sky": "#182029", "fog": "#232830", "fogDensity": 0.012,
    "sunDir": [-0.45, 0.8, 0.35], "sunColor": "#ffd7a3",
    "ambient": "#77839a"
  },
  "spawn": { "x": -29.0, "z": 29.0, "yaw": 3.9 },
  "boxes": [
    {
      "id": "wall_south", "kind": "wall", "x": 0, "z": 34.5,
      "sx": 70, "sz": 1, "h": 3.2, "y": 0,
      "color": "#3b3d3c", "collide": true, "vaultable": false
    }
  ],
  "loot": [
    { "id": "loot_1", "type": "food", "x": -12.0, "z": 8.0, "amount": 1 }
  ],
  "enemies": [
    {
      "id": "enemy_1", "name": "Scavenger A", "x": 10.0, "z": -8.0, "yaw": 0.0,
      "patrol": [
        { "x": 10.0, "z": -8.0, "wait": 1.5 },
        { "x": 16.0, "z": -8.0, "wait": 1.0 }
      ]
    }
  ]
}
```
- Boxes are axis-aligned cuboids: center `x,z`, footprint `sx,sz`, base `y` (default 0), height `h`. Collider = `[x±sx/2] × [y,y+h] × [z±sz/2]`.
- `kind`: `wall`, `building`, `cover`, `vaultable`, `prop`, `detail`, `debris`. `collide: true` blocks; `vaultable: true` (must also collide) means low obstacle `0.65 ≤ h ≤ 1.15`, can be vaulted over. `detail` boxes (windows, signs, roof trim) are visual only, `collide: false`.
- `loot.type`: `food`, `bandage`, `parts`. `enemies`: 2 patrols, 3–6 waypoints each, waypoints outside colliders. Spawn must be collision-free and hidden from enemies at start.
- Walkable passages at least `1.6 m` wide. Map must feel like a dense abandoned quarantine block: 2–3 building shells/ruins, alleys, barricades, crates, pallets, car wrecks, fences, debris; visual variety via colors and detail boxes. No exit/win area — no final ending.
- `assets/map.json` validated by a Python script: bounds, positive sizes, no spawn/waypoint inside colliders, vaultable height range, passage connectivity from spawn to all loot and patrol points.

## 4. Android project contract
- Package `com.forrun.game`, app label `For Run`, versionCode 1, versionName `0.1.0`.
- `minSdk 26`, `targetSdk 34`, compile with `/usr/lib/android-sdk/platforms/android-34/android.jar`.
- Landscape (`sensorLandscape`), fullscreen immersive, keep screen on, hardware accelerated, `glEsVersion 0x00030000` required, no internet permission.
- Pure Java + OpenGL ES 3.0. No AndroidX, no third-party runtime libs.
- Build tools:
  - aapt2: `/usr/lib/android-sdk/build-tools/debian/aapt2`
  - apksigner/zipalign: same dir
  - R8/D8: `java -cp /root/tools/r8.jar com.android.tools.r8.D8 ...`
  - JSON jar for JVM tests only: `/root/tools/json.jar` (`org.json` is built into Android).
- Build script: `tools/build_apk.sh` → `dist/ForRun.apk` (keystore generated locally if missing, alias `forrun`). Must verify with `apksigner verify` and `aapt2 dump badging`.
- Source dirs:
  - `app/AndroidManifest.xml`, `app/res/...`, `app/assets/` (copied from `assets/` by build script)
  - `app/src/com/forrun/game/` (Android/GL code)
  - `app/src/com/forrun/game/logic/` (pure Java, no `android.*`, JVM-testable)
  - `tests/src/...` JVM tests; tests run with `java -cp build/tests:/root/tools/json.jar ...`.
- Shared game files in `assets/` are the source of truth; `app/assets/` is generated by build script.

## 5. Gameplay requirements (stage 1)
- Third-person camera behind player; horizontal swipe rotates orbit (yaw/pitch limits), simple camera collision against map boxes.
- Touch controls: left virtual joystick = move relative to camera; right side = camera look / action buttons; buttons for Crouch (toggle), Sprint (hold), Interact/Pickup/Vault (context), Shove. Multi-touch.
- Player: health 100, stamina 100; sprint drains stamina, regenerates when not sprinting; low stamina slows sprint. Crouch toggles; reduces speed, noise, detection range.
- Vault: near vaultable box + facing it + Action → 0.9 s vault animation, smoothly moves to other side if landing free.
- Loot: near loot + Action → 0.9 s pickup; inventory counts `food`, `bandage`, `parts`; message toast. Food/bandage can be used? (Optional simple: health slowly regenerates; bandage heals +35 via button if carried? Keep simple: auto-use bandage when health low? Stage 1: just inventory + score; or bandage use button is bonus.)
- Stealth: 2 enemies patrol; vision cone (15 m, 100° total) + 3D line-of-sight; crouch halves visibility distance; detection meter fills when visible and decays when hidden; states `PATROL`, `INVESTIGATE` (hearing sprint/vault, glimpse), `CHASE`, `SEARCH`; attack when close (damage 18, cooldown), hurt animation. Player can shove enemy to stagger/push back (no gore). Enemy uses same character mesh with dark tint if no separate model.
- No final ending: when health reaches 0 → fade, short message, respawn at spawn with full health, enemies reset, inventory kept (or lose half — keep simple). No win screen; endless scavenging loop.
- HUD: joystick, action buttons, health/stamina bars, crouch/sprint indicators, detection eye/visibility meter, inventory (food/bandage/parts), toast messages, FPS optional. All text in Russian where user-facing.
- Atmosphere: dusk, cold ambient + warm low sun, distance fog, vignette optional, low-poly clean materials. Performance target 30+ fps at 720p on Android.
