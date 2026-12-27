# For Run — Renderer Notes (native Android debug scene)

Scope: the GLES 3.0 renderer, the character/map/loot pipelines, the touch HUD, the
`GameSession` facade and the APK build script. Since the gameplay integration, `SceneRenderer`
and `HudView` are driven by `GameSession` / `GameLogic` (see `docs/LOGIC_API.md`): loop and
one-shot animations follow the logic, enemies and loot are rendered, prompt/inventory/toast and
the death fade come from the session. Pure-Java classes (`logic/*`, `render/math`, `render/glb`,
`render/anim`, `render/map`, `FallbackCharacter`, `ThirdPersonCamera`, `GameSession`) have no
`android.*` imports and are verified on the JVM (see §11).

## 1. File map

| File | Role |
|---|---|
| `MainActivity.java` | Fullscreen immersive landscape activity; `FrameLayout[ GameView, HudView ]`; wires HUD listener → session; `keepScreenOn`. |
| `GameView.java` | `GLSurfaceView`, ES 3.0 context (`setEGLContextClientVersion(3)`, RGBA8888/D16, preserve context on pause); forwards the renderer's `FrameListener` → `hud.updateFromSession(...)`. |
| `SceneRenderer.java` | `GLSurfaceView.Renderer`: loads assets, per-frame `session.update → player anim sync → camera → map → loot → enemies → player`; FPS meter + UI-version change trigger for the HUD; error containment. |
| `render/Shaders.java` | GLSL ES 3.00 sources: map VS, skinned char VS, shared lit+fog FS. |
| `render/ShaderUtil.java` | compile/link with info-log errors (throws on failure). |
| `render/MapRenderer.java` | One VBO (interleaved pos3/normal3/rgb3) + one `glDrawArrays` for the whole map. |
| `render/CharacterRenderer.java` | Per-primitive VBO/EBO (interleaved pos3/normal3/rgba4/joints4/weights4 = 18 floats), `uBones[24]` uniform upload, `glDrawElements`; picks 16-bit or 32-bit indices; one instance shared by the player and all enemies. |
| `render/LootRenderer.java` | Dynamic VBO: two lit boxes per uncollected loot item (body + accent), bobbing/spinning, one `glDrawArrays` with the map shader. |
| `render/ThirdPersonCamera.java` | Orbit camera, smooth boom collision against `MapData.colliders`. |
| `render/FallbackCharacter.java` | Procedural 10-bone blocky character + 11 contract clips, used when no usable `character.glb`. |
| `render/glb/GlbParser.java`, `CharacterAsset.java` | Binary glTF 2.0 → runtime asset. |
| `render/anim/CharacterAnimator.java` | Clip playback, crossfade, bone matrix computation. |
| `render/map/MapData.java`, `MapMeshBuilder.java` | `map.json` model (boxes/atmosphere/spawn/loot/enemies) + static mesh builder. |
| `render/math/Mat4.java`, `Quat.java` | Column-major 4×4 and quaternion helpers. |
| `HudView.java` | Canvas overlay: joystick, look zone, 4 buttons, bars, prompt, toast, inventory, FPS, death/respawn fade. |
| `GameSession.java` | Thread-safe facade over `GameLogic` (see §8 and `docs/LOGIC_API.md`). |
| `logic/GameConfig.java`, `MapQuery.java`, `NavGrid.java`, `GameLogic.java` | Pure-Java gameplay simulation + tests (`docs/LOGIC_API.md`). |

## 2. Conventions

- Right-handed, Y up, **+Z forward**. Player at yaw 0 faces +Z; positive yaw turns toward +X.
  `forward = (sin yaw, 0, cos yaw)`, `right = (-cos yaw, 0, sin yaw)`.
- Matrices are column-major float[16] (OpenGL layout). `Mat4.multiply(out, a, b)` = a·b.
- Units: metres. Map 70×70 (`[-35, 35]²`). Player collision radius 0.35, eye 1.55 (crouch 0.95).
- **Color pipeline**: all albedo/light/fog colors are linear RGB. GLB `baseColorFactor` is
  already linear and is used as-is; `MapData` converts every parsed sRGB hex (ground, boxes,
  fog, sun, ambient, synthetic walls, placeholder) with `srgbToLinear` (`c^2.2`). The only
  display-sRGB color is `MapData.sky`, passed straight to `glClearColor`. The fragment shader
  lights in linear space and encodes with `pow(col, 1/2.2)` as the last step.
- Lighting: `light = ambient * (0.55 + 0.45 * hemi) + sunColor * max(dot(n, sunDir), 0) * 0.90`
  where `hemi = n.y*0.5 + 0.5`; `col = albedo * light`; fog:
  `f = clamp(1 - exp(-dist * fogDensity * 1.25), 0, 1)`, `col = mix(col, fogColor, f)`;
  then gamma encode.
- Map mesh: triangles are CCW seen from outside (stored normal = geometric normal), drawn with
  `GL_CULL_FACE`/back culling. Character is drawn **double-sided** (cull disabled) so arbitrary
  GLB winding is safe.
- Character local space: feet at y=0, height ≈1.8, faces +Z. Model matrix =
  `composeTranslationYaw(playerX, 0, playerZ, playerYaw)`.

## 3. Frame flow (`SceneRenderer`)

- `dt = clamp(now - last, 0, 0.05)`; first frame uses 0.016. `animTime` accumulates `dt`
  (wraps at 3600 s) for loot bobbing/spinning.
- `session.update(dt)` runs the whole simulation (`GameLogic.update`).
- Player animation: an `AnimSlot` (animator + clip/loop/seq bookkeeping) syncs
  `session.getAnimClip()` / `isAnimLoop()` / `getAnimSeq()`. Loop clips switch by name with
  `DEFAULT_FADE` (0.15 s); one-shots restart from 0 with `ONE_SHOT_FADE` (0.08 s) whenever
  `getAnimSeq()` changes (so repeated vault/shove/hurt restart correctly). Then
  `update(dt); computeBones();`.
- `camera.update(px, py, pz, camYaw, camPitch, dt, mapData.colliders)`.
- Clear (sky color, depth) → map (cull face on) → loot boxes + enemies + player (cull face
  off, double-sided). `onDrawFrame` wraps the scene in try/catch (logs once) so a draw error
  never kills the GL loop.
- **Enemies** (one `AnimSlot` + `CharacterAnimator` per `mapData.enemies[i]`, created after
  the character asset is final): pos `(enemyX, 0, enemyZ)`, yaw `enemyYaw`, clips from
  `getEnemyClip(i)` / `isEnemyClipLoop(i)` / `getEnemyAnimSeq(i)` (same sync rules). Tint by
  state: PATROL {0.62, 0.58, 0.60}, INVESTIGATE {0.74, 0.60, 0.52}, SEARCH {0.68, 0.56, 0.56},
  CHASE {0.90, 0.50, 0.42} (rgba 1).
- **Loot**: `LootRenderer` draws every item with `!isLootCollected(i)` at `(x, 0.17 + bob, z)`,
  yaw spinning, `bob = 0.05·sin(2.2·t + 1.7·i)`. Two boxes per item, linear colors: bandage
  cream body + red mark; food brown body + tan lid; parts grey body + amber accent.
- FPS is averaged over 500 ms windows. `FrameListener.onFrame(fps)` is called when the window
  elapses **or** as soon as `session.getUiVersion()` changes (HUD reacts immediately to
  prompt/toast/inventory/health/fade changes); `GameView` forwards it to
  `HudView.updateFromSession(session, fps)`.
- `onSurfaceCreated` (also after EGL context loss): CPU assets (`mapData`, `characterAsset`)
  are parsed once and kept; GL objects (`MapRenderer`, `CharacterRenderer`, `LootRenderer`)
  are rebuilt; player + enemy animators and a new `ThirdPersonCamera` are created. On any
  runtime error during scene setup the exception propagates (surface is recreated by Android);
  a failed `character.glb` GL init downgrades to the fallback character (animators are built
  after this so every instance uses the final asset).

### Asset loading / fallback order

- Map: `assets/map.json` → `MapData.parse`; missing file or parse error → `MapData.placeholder()`
  (70×70 block with buildings/crates/fence + synthetic perimeter). `getMapSource()` reports it.
- Character: `assets/character.glb` → `GlbParser.parse`; missing/invalid → `FallbackCharacter`.
  `getCharacterSource()` reports `character.glb(prims=…,clips=…,nodes=…,skins=…)` or `fallback`.
- Build script stages `assets/character.glb`; if absent, `assets/character_base.glb` is packaged
  as `assets/character.glb`. `assets/map.json` is packaged only if present at build time.

## 4. GLB parser scope (`GlbParser`)

Supported: GLB v2 container (JSON + BIN chunks), embedded buffer 0 only, `bufferView.byteStride`,
accessors of component types 5120/5121/5122/5123/5125/5126 (normalized ints supported),
primitive mode 4 (triangles) only, attributes `POSITION`, `NORMAL`, `COLOR_0`, `JOINTS_0`,
`WEIGHTS_0` + `indices`, material `baseColorFactor` (default 0.8/0.8/0.8/1), node hierarchy with
TRS or `matrix` (decomposed), skins with `inverseBindMatrices`, multiple primitives/skins per
file, animations on `translation` / `rotation` / `scale` with `LINEAR` / `STEP`
(`CUBICSPLINE` is reduced to its value keys, then sampled linearly).

Not supported / ignored (by design): textures/images/samplers, `COLOR_0` on materials without
color factor is used when present, `JOINTS_1`/`WEIGHTS_1` (more than 4 influences per vertex),
morph targets, sparse accessors, external buffers/files, `KHR_*` compression extensions,
non-triangle primitive modes, cameras/lights.

Details:
- Missing `NORMAL` → constant (0,1,0); missing `COLOR_0` → white; material color multiplied by
  vertex color when `COLOR_0` is present.
- Skins: only the first `CharacterAsset.MAX_BONES = 24` joints are kept. If a glTF skin has
  more joints, joint slots ≥ 24 of its primitives are remapped to slot 0 (those vertices follow
  the first joint); missing `inverseBindMatrices` → identity. A mesh node without a skin gets a
  synthetic 1-joint skin bound to the node itself, so unskinned meshes still draw.
- `ibmPrime[j] = inv(meshNodeGlobal) * IBM[j]` is computed from the rest pose, so a skinned mesh
  node with its own transform still binds correctly. Each distinct (skin, mesh node) pair
  becomes its own runtime `Skin` (`skinIndex` per primitive).
- Node order: `asset.order` is BFS from the roots (parent always before child) regardless of
  the node order in the file. (Cycle/orphan nodes are appended at the end.)
- Weights are renormalized at runtime by the shader only implicitly (weights copied as-is; build
  assets must sum to ~1; harness checks that on the real files).
- Parser errors are `IllegalArgumentException` with a short reason.

## 5. `CharacterAsset` / `CharacterAnimator`

`CharacterAsset`: `nodes[]` (name, parent, t[3], r[4] xyzw, s[3], mesh, skin), `order[]`,
`skins[]` (`joints[]` node indices + `ibmPrime[][]`, `meshNode`), `primitives[]` (positions,
normals, colors rgba, joints (4 per vertex, **slots** into the skin's joint list), weights,
indices, vertexCount, skinIndex, materialName), `clips[]` (name, duration, channels
{node, path T/R/S, times[], values[], step}), `findClip(name)`.

`CharacterAnimator` (one instance per character drawable):
- `play(name, loop, fadeSeconds)` / `play(name, loop, fadeSeconds, restart)` → true if the clip
  exists. Re-requesting the current clip is a no-op unless `restart` is true or the clip is a
  finished one-shot (then it restarts from 0). Unknown names return false and leave the current
  clip untouched. `fade <= 0` (or no previous clip) switches instantly. Default fade
  `DEFAULT_FADE = 0.15`.
- `stop(fadeSeconds)` crossfades back to the bind pose.
- `update(dt)`: `dt` clamped to `0..0.1`. Loop clips wrap with `%`; one-shots hold the last
  frame and set `finished = true` (time = duration). Fade time runs on the outgoing clip too.
- `computeBones()`: samples base pose + channels for the current clip (and previous clip during
  a crossfade), blends (linear T/S, shortest-path slerp R, smoothstep alpha), composes globals
  in `order`, then per skin `bone[j] = global(jointNode) * ibmPrime[j]` into a 24×16 array
  (unused slots = identity). No clip → bind pose. Call after `update` (or once at construction).
- `getBoneMatrices(skinIndex)` returns the internal float[24*16]; upload as-is with
  `glUniformMatrix4fv(..., 24, false, arr, 0)`. Vertex skinning in the shader:
  `skin = Σ w_k * uBones[slot_k]`, `world = uModel * skin * pos`, normal via `mat3(uModel)*mat3(skin)`.
- Getters: `getAsset`, `hasClip`, `getCurrentClipName` ("" if none), `getTime`, `getDuration`,
  `isFinished`, `isLooping`, `getFadeDuration`, `getFadeAlpha` (1 when no fade in progress).

Clip trigger policy (renderer side, see §3): loop clips switch by name; one-shots restart on
sequence changes. Who requests what is decided by `GameLogic` (player: `idle/walk/run/sprint/
crouch_idle/crouch_walk/vault/pickup/hurt/shove/death`; enemies: `idle/walk/run/hurt/shove`).
`CharacterAnimator.play(name, loop, fade, restart)` is the API used; see `docs/LOGIC_API.md`.

## 6. Map (`MapData` + `MapMeshBuilder`)

Accepted `map.json` keys (all optional; see `docs/CONTRACT.md`):
`name`, `width`, `depth`, `ground.color`, `atmosphere.{sky,fog,fogDensity,sunDir[3],sunColor,ambient}`,
`spawn.{x,z,yaw}`, `boxes[{id,kind,x,y,z,sx,sz,h,color,collide,vaultable}]`,
`loot[{id,type,x,z,amount}]`, `enemies[{id,name,x,z,yaw,patrol[{x,z,wait}]}]`.
- Boxes are AABBs `[x±sx/2] × [y, y+h] × [z±sz/2]`; defaults `y=0`, `sx=sz=h=1`, `color=#808080`.
  `collide` defaults to `kind != "detail"`. `vaultable` defaults to false.
- `finish()` adds synthetic perimeter walls (`bounds_pz/nz/px/nx`, 1 m thick, 3.2 m tall,
  `kind="wall"`, `collide=true`, `synthetic=true`) for each side that is not already covered by
  a full-length colliding box within 3 m of the boundary; then builds `colliders`.
- `MapData.placeholder()` is the built-in 70×70 debug block (17 boxes incl. perimeter).
- All colors linear except `sky`; `sunDir` normalized.
- `MapMeshBuilder.build(map)`: ground = 16×16 quads (faded noise brightness, slightly darker
  inside the playable area, extending 30 m past the bounds), plus 5 faces per box (no bottom).
  Output: interleaved floats `pos3, normal3, rgb3` (9 floats/vertex), CCW outward.
  Vertex count = `16*16*6 + boxes*30` (fixture 70×70 + 8 boxes = 1776).

## 7. ThirdPersonCamera

- Orbit around target `(px, py + 1.4, pz)` (smoothed with `k = 1 - exp(-14·dt)`).
  `forward = (sin yaw·cos pitch, sin pitch, cos yaw·cos pitch)`; camera sits at
  `target - forward·dist`. `pitch < 0` raises the camera (default pitch `-0.24`).
- Constants: `DEFAULT_DISTANCE 4.2`, `TARGET_HEIGHT 1.4`, `MIN_DISTANCE 0.55`,
  `MIN_CAMERA_HEIGHT 0.28`, `COLLISION_PAD 0.25`, `NEAR 0.08`, `FAR 170`, `FOV_Y 58°`.
- Boom collision: ray from target toward the camera vs every collider padded by 0.25 m on each
  side (`rayBox`, slab test). On a hit the boom snaps to `max(MIN_DISTANCE, hit − 0.10)`
  immediately (never clips into geometry); when clear it eases back to `DEFAULT_DISTANCE` with
  `k = 1 - exp(-5·dt)`. `reset()` makes the next update snap.
- `pos[3]`, `target[3]`, `forward[3]`, `viewProj[16]` are public and updated in place.
- Low obstacles are passed over naturally (the ray rises with the camera when pitch is steep).

## 8. `GameSession` facade (summary — full reference in `docs/LOGIC_API.md`)

`GameSession` wraps `GameLogic` (created by `initIfNeeded(MapData)` when the renderer has the
map). Inputs (`setMove`, `addLook`, `setLookDelta`, `toggleCrouch`, `setCrouch`, `setSprint`,
`queueAction`, `queueShove`) are `synchronized`; `update(dt)` (clamped to 0.1 s) runs the
simulation under the lock, consumes action/shove queues and syncs the camera to the spawn on a
respawn (`respawnSeq`). All outputs are cached in `volatile` fields by `syncCache()`:
position/yaw/speed, `animClip/animLoop/animSeq`, crouch, `sprintHeld` (raw input) /
`sprinting`, `exhausted`, health/stamina, `getDetection()` on the 0..100 HUD scale, dead,
`fadeAlpha`, inventory (food/bandage/parts), `prompt` ("" = none), `toast` + `toastSeq`,
`uiVersion`, plus the enemy/loot getters for the GL thread/tests.

`uiVersion` increments whenever a HUD-visible value changes on its quantized grid
(health/stamina/detection ×2, fade ×40, dead, crouch, inventory, toastSeq, prompt text); the
renderer uses it to notify the HUD immediately instead of waiting for the 500 ms FPS window.
Debug hooks: `setHealth(v)`, `setStamina(v)`, `teleport(x, z, yaw)`; tests use them directly.
Constants (`PLAYER_RADIUS`, speeds, look tuning, …) are aliased from `GameConfig`.

## 9. HUD (`HudView`)

Single Canvas view over the GL surface. All coordinates in dp scaled by density; layout is
landscape, anchored to the view size (`onSizeChanged`):
- Button hits are checked first (anywhere on screen). Then: the left 42 % of the width is the
  joystick zone — touching it pins the base under the finger, clamped to
  `[r+6dp, 0.42·W−r] × [r+6dp, H−r−6dp]`; knob clamped to the radius (56 dp) with a 0.10
  internal deadzone; `onMove(nx, −ny)` (screen up = forward). Idle base at `(110, H−100)`.
  Release/cancel → `onMove(0, 0)`.
- Everything right of the 42 % line is the look zone (drag deltas in pixels → `onLook(dx, dy)`;
  joystick, look and buttons each track their own pointer, so they work simultaneously).
- Buttons (center `(W − dx, H − dy)`, hit radius r + 6): `БЕГ` hold (42, −64/−66) →
  `onSprint(held)`; `ПРИСЕД` toggle (32, −154/−46) → `onCrouchToggle()` (button state via
  `setCrouchOn`); `ДЕЙСТВИЕ` tap (35, −156/−126) → `onAction()`; `ТОЛЧОК` tap (32, −238/−60) →
  `onShove()`.
- Bars top-left: Здоровье / Выносливость / Обнаружение (+ fps counter). Top-right: inventory
  counts. Centre-bottom: prompt; centre: toast with timed fade.
- State API: `setHealth/setStamina/setDetection(fraction01)`, `setFps`, `setCrouchOn`,
  `isCrouchOn`, `isSprintHeld`, `isJoystickActive`, `setInventory(food, bandage, parts)`,
  `setPrompt(text)`, `showToast(msg, durationMs)`, and
  `updateFromSession(session, fps)` — pulls everything from the session in one go: bars
  (0..100 → 0..1), button states, inventory counts (shown as «Еда N   Бинт N   Детали N»),
  prompt text, toast when `getToastSeq()` changes (new toasts stay ~2.3 s), `dead` and
  `fadeAlpha`.
- **Fade / death overlay** (drawn last, above all HUD): black rect with alpha `fadeAlpha`;
  while `dead`, the message «Ты потерял сознание…» + «…и приходишь в себя на старте» fades in
  (`alpha = fadeAlpha · 1.6`). After respawn the text is gone and the black layer fades out
  over 0.6 s. Keeps invalidating while any fade is in progress.
- Listener interface: `onMove`, `onLook`, `onCrouchToggle`, `onSprint`, `onAction`, `onShove`.
- `MainActivity.HudListener` forwards everything to `GameSession` (`onCrouchToggle` also
  writes the real crouch state back to the button); `resetToSpawn` is not bound to any HUD
  button (the game resets only via death respawn; there is no final win/lose screen).

## 10. Build (`tools/build_apk.sh`)

`bash tools/build_apk.sh` (idempotent, strict):
1. Cleans `build/apk`, `build/classes`, `build/dex`.
2. Stages assets: `assets/character.glb` (else `assets/character_base.glb` → packaged as
   `character.glb`), `assets/map.json` if present → `app/assets/`.
3. `aapt2 compile` res → `aapt2 link` with `AndroidManifest.xml` + `-A app/assets` + `android.jar`
   (android-34) → base APK.
4. `javac --release 8 -cp android.jar` → `build/classes`.
5. D8 via `java -cp /root/tools/r8.jar com.android.tools.r8.D8 --release --min-api 26` (the
   build-tools package has no `d8`).
6. `zip -j` `classes.dex` into the APK, `zipalign -f 4`, sign with `apksigner`
   (`--v4-signing-enabled false`) using `keystore/forrun.jks` (alias `forrun`, local-dev
   password `forrun-local-dev`, override with `FORRUN_KEY_PASS`).
7. Verifies: `apksigner verify`, badging (`com.forrun.game`, 0.1.0, minSdk 26, targetSdk 34,
   `uses-gl-es: '0x30000'`, no permissions), `resources.arsc` stored, no `lib/`, logs saved to
   `build/apk/`. Output: `dist/ForRun.apk` (debug-signed, not for release).

Manifest facts: `com.forrun.game`, label "For Run", `sensorLandscape`,
`Theme.Material.NoActionBar.Fullscreen`, `MainActivity` exported launcher, `<uses-feature
glEsVersion="0x00030000" required>`, touchscreen required, no permissions, `allowBackup=false`.

## 11. Verification done (JVM harness, not part of the repo)

A throwaway harness (`/tmp/opencode/forrun/JvmCheck.java` + `gen_fixture.py`) compiles the
pure-Java classes against `/root/tools/json.jar` and runs 114 checks (all passing):
math (yaw convention, invert∘compose, decompose, slerp, lookAt+perspective projection);
synthetic GLB fixture (skin/IBM/animation sampling: bone = T(0,2,0)·Rz45° at t=0.5, loop wrap);
real `character_base.glb` (23 nodes, 21 joints ≤24, 11 prims, 10 864 verts, 5 356 tris,
weights/joints/normals valid, bind pose y∈[0, 1.800], x∈[−0.744, 0.744], z∈[−0.369, 0.193],
bind skinning reproduces the mesh, 0 clips → rig-only); map fixture (parse, defaults,
synthetic perimeter 3 sides, linear colors, mesh count 1776, CCW winding for every triangle);
placeholder map; fallback character (bounds 1.80, 11 clips, seamless loops, crossfade,
one-shot hold/restart, unknown clip); `GameSession` (accel to 4.4, wall stop at z≈1.15,
perimeter stop at z≈−8.65, crouch 1.3, sprint 6.5 + stamina, look/clamps, queues, reset);
camera (boom shortens to 1.187 in front of a padded wall, eases back to 4.2, orbit positions,
target centred in NDC, low crates passed over, ground clamp).

Bugs this harness caught and that are fixed in the code above: `composeTRS` used node 0's
translation for every node; `GlbParser` node order placed children before parents; fallback
index array was not trimmed; camera boom could never reach `DEFAULT_DISTANCE` (was 4.1).
Note `CharacterAnimator.update` clamps `dt` to 0.1 s (so tests must advance in ≤0.1 s steps).

Build verification after the fixes: `tools/build_apk.sh` exit 0, 172 927 bytes, v2+v3 signatures
verified, `assets/character.glb` packaged (530 156 B, from `character_base.glb`), no `lib/`,
badging greps pass.

Integration verification (gameplay layer + real assets):

- `bash tools/run_tests.sh` → **665 checks, 0 failed** (15 sections; see `docs/LOGIC_API.md`).
  The suite caught and we fixed: inverted vault facing normal, vault landing on the wrong
  side, `refreshPrompt` preferring "перелезть" whenever no vault candidate existed, missing
  prompt refresh in `debugSetHealth`, and a Javadoc `*/` in `GameSession` that broke javac.
- `bash tools/build_apk.sh` → exit 0, `dist/ForRun.apk` = 512 956 bytes with
  `assets/character.glb` (1 334 080 B, 11 clips) and `assets/map.json` (57 459 B) packaged;
  v2+v3 signatures verified; badging `com.forrun.game` 0.1.0, minSdk 26, targetSdk 34,
  `uses-gl-es: '0x30000'`, no permissions; `resources.arsc` stored, no `lib/`.
- `javac --release 8` (android.jar 34) + D8 compiled the full app including `LootRenderer`,
  the rewritten `SceneRenderer` and the updated `HudView` without warnings/errors.
- Not verified: actual rendering/HUD appearance and touch play on a device (no screen/GPU in
  this environment).

## 12. Known gaps / notes

- The APK now ships the real `assets/character.glb` (11 clips) and `assets/map.json` (212
  boxes, 12 loot items, 2 patrols); the fallback character and placeholder map remain as a
  safety net if an asset is missing or fails to parse.
- Character drawing is double-sided, has no shadows/textures/morph targets and supports at most
  4 skin influences per vertex; normals go through `mat3(uModel) * mat3(skin)` without inverse-
  transpose (fine for the rigid model transform; non-uniform scale is not compensated).
- The player and enemies all share one `CharacterRenderer` (same GPU meshes); enemies differ
  only by transform, animator state and tint. There is no enemy name/health bar and no attack
  hit flash beyond the `hurt` clip / tint.
- Loot items are simple two-box props (no icons/labels); the prompt under the buttons tells
  which item is in range. Loot does not block movement (as in the map data).
- Camera collision uses only `MapData.colliders` (AABB), so non-colliding `detail` boxes don't
  block the boom. Ray test is 2-D-free (full 3-D slab test, padded 0.25 m).
- No audio, no menus, no final win/lose condition (the stage-1 design): the only "end" state is
  being knocked out → fade → respawn at the start with inventory/loot kept.
- No Android device/emulator run was possible in this environment: GL correctness is verified
  by JVM math/skinning/winding tests and the logic by 665 JVM checks; shader compilation and
  the new loot/enemy/HUD code were verified only by `javac` (android.jar) + D8 + code review.
