# For Run — Logic API (gameplay simulation)

Pure-Java gameplay layer (`com.forrun.game.logic.*`), wrapped for Android by
`com.forrun.game.GameSession`. No `android.*` imports in `logic/` or `GameSession`, so the whole
simulation runs on a desktop JVM — that is how it is tested (`tools/run_tests.sh`, 685 checks).

Files:

| File | Role |
|---|---|
| `logic/GameConfig.java` | Every gameplay constant (speeds, stamina, vision, AI, shove, loot, death…). |
| `logic/MapQuery.java` | Circle-vs-AABB collision, box distance, segment-vs-AABB (2-D and 3-D) for LOS / noise sight lines. |
| `logic/NavGrid.java` | 0.5 m navigability grid + A* with clearance, grid line-of-sight smoothing and greedy string pulling. |
| `logic/GameLogic.java` | The state machine: player movement/vault/pickup/items/death, enemies (patrol/investigate/chase/search), loot, prompts, toasts. |
| `GameSession.java` | Thread-safe facade used by `MainActivity`, `GameView`, `SceneRenderer`, `HudView` and the tests. |

## Coordinates & conventions

- Metres, Y up, +X east, +Z forward. Player yaw 0 faces +Z; `forward = (sin yaw, 0, cos yaw)`.
- `y` is the player's vertical offset (0 on the ground, lifted during a vault).
- Camera-relative move input: `mx` = right (+1), `mz` = forward (+1), both −1..1, length clamped to 1.
- Angles are radians wrapped to (−π, π] (`GameLogic.wrapAngle`).

## `GameLogic`

### Construction / control

- `new GameLogic(MapData map)`: copies spawn position/yaw, builds colliders (from `MapData.colliders`
  or every box with `collide`), `NavGrid`, loot list (from `map.loot`) and enemies (from
  `map.enemies`, each with its patrol waypoints). Player starts `NORMAL`, health 100, stamina 100.
- `update(dt, moveX, moveZ, camYaw, sprintHeld, actionPressed, shovePressed)` — one simulation
  step. `dt` is clamped to `(0, 0.1]`; non-positive `dt` is ignored.
- `toggleCrouch()`, `setCrouch(on)` — ignored while dead (crouch is forced off during vault/shove
  and restored after). `teleport(x, z, yaw)` — test/debug, resets mode/crouch/speed, keeps
  inventory, loot and enemies.
- `debugSetHealth(v)`, `debugSetStamina(v)` — clamp 0..100, refresh prompt (debug/tests only).
- `resetToSpawn()` — full reset: player, inventory, loot, enemies, prompts, toast, anim; the
  session also resets the camera.

### Outputs (getters)

Position: `getX/Y/Z`, `getYaw`, `getSpeed` (planar m/s), `getMode`, `getModeTimer`, `getTime`.
Status: `getHealth`, `getStamina`, `isCrouching`, `isSprinting`, `isExhausted`, `isDead`,
`getFadeAlpha`, `getRespawnSeq`, `getDetection` (0..1), `getTotalItems`.
Animation: `getAnimClip`, `isAnimLoop`, `getAnimSeq` (incremented every one-shot start).
Inventory: `getFood`, `getBandage`, `getParts`.
UI: `getPrompt` ("" when nothing), `getToast`, `getToastSeq`.
World: `getEnemies()`, `getEnemy(i)`, `getEnemyCount()`, `getLoot()`, `getLootCount()`,
`isLootCollected(i)`, `getCollectedLootCount()`, `getNavGrid()`, `getMap()`.
Static: `lootName(type)` → `bandage→"бинт"`, `food→"еда"`, `parts→"детали"` (else the raw type).

### Player modes

`MODE_NORMAL`, `MODE_VAULT` (0.9 s), `MODE_PICKUP` (0.9 s), `MODE_HURT` (0.5 s), `MODE_SHOVE`
(0.6 s), `MODE_DEAD`.

- **Normal movement**: camera-relative direction; walk 1.9, run 4.4 (stick > 0.55), sprint 6.5
  (sprint held, stick > 0.55, not crouched, stamina > 0 and not exhausted), crouch 1.3; analog
  scaling 0.55–1.0 (run) / 0.85–1.0 (sprint); accel 24, decel 30 m/s²; yaw eases with
  `1 − exp(−14·dt)`. Axis-separated circle-vs-AABB collision (radius 0.35, boxes overlapping
  `[0.3, 1.7]`), then map bounds clamp. Stamina: −16/s sprinting, +10/s (+16/s crouched);
  exhausted below 25 until back at 20; sprinting stops while exhausted. Crouch toggle blocked
  if standing up would collide.
- **Vault** (`actionPressed`): nearest vaultable box whose top is 0.65..1.15 m, horizontal
  distance from the player within 0.95 m, facing dot ≥ 0.50, landing point (far side + margin
  0.45) free; duration 0.9 s; movement curves player over the top, `y = max(0, top + 0.02 −
  1.05) · sin²(πs)` plus a constant lift; noise 8 m at the end. Fails silently (plays a
  "nothing" result) if no candidate.
- **Pickup** (`actionPressed` near uncollected loot, ≤ 1.25 m): 0.9 s, then adds the loot
  amount to the matching inventory, sets the collected flag, toast «Подобрано: бинт ×1», noise
  2.5 m.
- **Use items** (`actionPressed` otherwise) — instant, movement continues this frame. If
  `health < 100` and an item is available: bandage (heals up to 35) when health ≤ 60 or no
  food, else food (heals up to 15). Toast shows the actual healed amount: «Повязка: +35
  здоровья» / «Еда: +15 здоровья».
- **Shove** (`shovePressed` in `NORMAL` with cooldown ready): cone in front (dot ≥ 0.40, range
  1.9 m); **every** enemy in the cone is pushed 1.5 m away (collider-checked) and staggered for
  1.1 s (awareness 1, state CHASE toward the player, `hurt` clip), even if it was unaware. The
  player is locked for 0.6 s (`shove` clip); cooldown 1.0 s. Noise radius 10 m is emitted at
  the start — even on a miss.
- **Hit** (enemy attack while chasing, player visible, ≤ 2.0 m, cooldown 1.35 s): −18 health,
  0.5 s hurt stagger (movement locked; a vault in flight is not interrupted unless the hit is
  lethal), no noise. Health ≤ 0 → death.
- **Death & respawn**: `MODE_DEAD`; death clip plays, black fade 0→1 over 1.0 s; stays 1.8 s;
  then respawns at `map.spawn` (yaw), keeps inventory and collected loot, resets enemies to
  patrol start, health 100, stamina 100, fade 1→0 over 0.6 s, `respawnSeq++`, `animSeq++`
  (idle), toast «Ты приходишь в себя на старте».

### Enemy states

`ST_PATROL` (0), `ST_INVESTIGATE` (1), `ST_CHASE` (2), `ST_SEARCH` (3). Enemy fields: `x, z,
yaw, state, awareness` (0..1), `lastKnownX/Z`, `stateTimer`, `lostTimer`, `attackCooldown`,
`staggerTimer`, `attackAnimTimer`, `waitTimer`, `wpIndex`, `lookBaseYaw`, `arrived`, `moving`,
`clip`, `clipLoop`, `clipSeq`.

- **Sight**: range 15 m (× 0.5 when the player crouches, i.e. 7.5 m), 100° horizontal cone
  (half 50°), eye height 1.60 vs player eye 1.55 / 0.95 crouched; 3-D segment LOS against
  colliders. While visible: awareness += `(crouch ? 0.55 : 1) · (0.55 + 0.9 · (1 − dist/visRange))
  · dt`; a glimpse of ≥ 0.35 in PATROL raises investigate; 1.0 → chase. Out of sight:
  awareness decays 0.30/s (0.25/s while alerted). In SEARCH: visible with awareness ≥ 0.6 →
  chase, ≥ 0.35 → investigate; seeing the player in INVESTIGATE pauses the 2.5 s hold timer.
- **Hearing**: a noise adds 0.30 awareness (capped at 0.9) to every non-staggered enemy inside
  its radius (sprint 10 m every 0.45 s, shove 10 m, vault 8 m, pickup 2.5 m). PATROL starts
  investigating the noise point; INVESTIGATE/SEARCH re-target it (SEARCH timer restarts);
  CHASE only updates its last known position.
- **Patrol**: moves along its waypoint list (speed 1.9), uses the A* grid (`NavGrid`, path
  refreshed every 0.6 s, tolerance 0.9 m, arrive 0.28 m); at a waypoint waits `wait` seconds
  while turning toward the next waypoint.
- **Investigate** (2.2 m/s): walks/jogs to the last known/noise point, then looks around
  (yaw swings ±0.9 rad) for 2.5 s without seeing the player, then returns to patrol.
- **Chase** (4.3 m/s): tracks the player while visible; if LOS is lost for 2.5 s → SEARCH at the
  last known position; attacks when the player is visible within 2.0 m (18 dmg, 1.35 s
  cooldown, plays the one-shot `shove` clip). Entering chase shows the toast «Вас заметили!»
  (max once per 3 s). A shove staggers the enemy for 1.1 s (`hurt` clip, no movement/AI).
- **Search** (2.4 m/s): goes to the last known position, then looks around (yaw swings ±0.9
  rad) for 6 s, then returns to patrol.
- Player and enemies keep 0.75 m separation (enemies only while chasing).
- Enemy clips (their own `clip`/`clipLoop`/`clipSeq`, independent of the player's
  `animSeq`): `idle`, `walk` (patrol/investigate/search moving), `run` (chase moving) as
  loops; `hurt` while staggered; `shove` during the attack animation (0.45 s).

### Loot, prompts, toasts

- Loot kinds: `bandage`, `food`, `parts`; amounts from the map (`amount`, default 1).
- Prompt priority in `NORMAL`: vault candidate closer-or-equal than loot → «ДЕЙСТВИЕ:
  перелезть»; else loot in range → «ДЕЙСТВИЕ: подобрать: <name>»; else if a usable item exists →
  «ДЕЙСТВИЕ: использовать бинт» or «ДЕЙСТВИЕ: съесть припас». Empty in other modes / dead.
- Toast: `toast` + monotonic `toastSeq`; the HUD shows a new toast for ~2.3 s.

### Detection (HUD bar)

`getDetection()` is the maximum awareness over all enemies (0..1), smoothed for the HUD by the
session; the HUD shows it as 0..100 %.

## `GameSession` (Android facade)

Thread-safety: inputs and `update` are `synchronized`; everything the renderer/HUD reads is
cached in `volatile` fields by `syncCache()` after each `update`.

Setup: `initIfNeeded(MapData)` (called by `SceneRenderer`), `isReady()`, `getMap()`,
`resetToSpawn()`, `teleport(x, z, yaw)`.

Inputs: `setMove(mx, mz)`, `addLook(dxPx, dyPx)`, `setLookDelta(dYaw, dPitch)`,
`toggleCrouch()`, `setCrouch(on)`, `setSprint(held)`, `queueAction()`, `queueShove()`.
Camera: `getCamYaw()`, `getCamPitch()` — look input changes the camera yaw immediately (the
player turns toward the movement direction, not the camera).

State: `update(dt)` (clamped 0.1 s; consumes action/shove queues; re-syncs the camera to the
spawn on a respawn), then any thread may read:

- Player: `getPlayerX/Y/Z`, `getPlayerYaw`, `getSpeed`, `getAnimClip`, `isAnimLoop`,
  `getAnimSeq`, `isCrouching`, `isSprintHeld`, `isSprinting`, `isExhausted`, `getHealth`,
  `getStamina`, `getDetection` (0..100 HUD scale), `isDead`, `getFadeAlpha`.
- UI: `getInvFood`, `getInvBandage`, `getInvParts`, `getPrompt` ("" = none), `getToast`,
  `getToastSeq`, `getUiVersion` (incremented whenever any HUD-visible value changes on its
  quantized grid: health/stamina/detection ×2, fade ×40, dead, crouch, inventory, toast seq,
  prompt text).
- Enemies/loot (GL thread right after `update`, or tests): `getEnemyCount`, `getEnemyX/Z/Yaw(i)`,
  `getEnemyClip(i)`, `isEnemyClipLoop(i)`, `getEnemyAnimSeq(i)`, `getEnemyState(i)`,
  `getEnemyAwareness(i)`, `getLootCount`, `isLootCollected(i)`, `getLootX/Z(i)`, `getLootType(i)`.
- Debug: `setHealth(v)`, `setStamina(v)`.
- Static helpers: `clamp(v, lo, hi)`, `wrapAngle(a)`, plus the speed/eye constants aliased from
  `GameConfig`.

`SceneRenderer` drives the HUD from this: it calls `FrameListener.onFrame(fps)` twice a second
**and** whenever `getUiVersion()` changes; `HudView.updateFromSession(session, fps)` then reads
prompt/inventory/toast (by `toastSeq`)/death/fade in one go.

## Tuning table (GameConfig, current values)

| Group | Values |
|---|---|
| Player | radius 0.35, eye 1.55/0.95; walk 1.9, run 4.4, sprint 6.5, crouch 1.3; accel 24, decel 30; stick deadzone 0.12, run threshold 0.55 |
| Look | 0.0042 rad/px yaw, 0.0036 rad/px pitch; pitch −0.95..0.25 (default −0.24) |
| Stamina | drain 16/s, regen 10/s (16/s crouched), low 25, recover 20 |
| Vault | duration 0.9, reach 0.95, facing dot 0.50, margin 0.45, heights 0.65..1.15, lift 1.05, noise 8 |
| Pickup/use | duration 0.9, range 1.25, noise 2.5, bandage +35, food +15, bandage priority health ≤ 60 |
| Enemy | radius 0.40, eye 1.60; vision 15 (crouch ×0.5), cone 100°, crouch detection ×0.55, glimpse 0.35 |
| AI speeds | patrol 1.9, investigate 2.2, search 2.4, chase 4.3; awareness decay 0.30/0.25; investigate hold 2.5, chase lose 2.5, search 6.0; arrive 0.28, separation 0.75, path refresh 0.6 |
| Attack/hurt | damage 18, range 2.0, cooldown 1.35, anim 0.45, hurt 0.5 |
| Shove | range 1.9, cone dot 0.40, push 1.5, lock 0.6, cooldown 1.0, stagger 1.1 |
| Noise | sprint 10 m / 0.45 s, shove 10 m, vault 8 m, pickup 2.5 m, heard awareness ≥ 0.30 |
| Death | fade 1.0 s, dead hold 1.8 s, fade-out 0.6 s |

## Tests (`tools/run_tests.sh`)

Compiles the pure classes + `tests/src/com/forrun/game/LogicTests.java` with `javac --release 8`
(needs `/root/tools/json.jar` or `JSON_JAR=...`; Android-only classes are excluded) and runs
`java com.forrun.game.LogicTests`. Sections: map parsing (generated schema + contract schema +
placeholder), MapQuery/NavGrid (real map, fence gap route, 0 blocked segments), session
lifecycle, movement/animation/stamina, collision (fence, perimeter, walls), vault (real map +
facing/free-landing rules), all 12 loot pickups + items, stealth cycle (crouch range, occlusion,
full patrol→investigate→chase→search), combat/death/respawn, shove + hearing, real-map patrol
sanity. **Result: 685 checks, 0 failed.**

The tests caught and we fixed: inverted vault facing normal, vault landing on the wrong side,
`refreshPrompt` always preferring "перелезть" when no vault candidate existed, missing prompt
refresh in `debugSetHealth`, and a Javadoc `*/` that broke compilation.

Not covered here: real-device rendering/audio (there is none) and GL/HUD integration; see
`docs/RENDERER_NOTES.md`.
