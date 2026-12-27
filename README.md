# For Run

Небольшая 3D-игра для Android от третьего лица: атмосферный постапокалиптический квартал 70×70 м, бег с препятствиями и лёгкий стелс-выживание. Нативный Java + OpenGL ES 3.0, без игровых движков и без Gradle; персонаж, анимации и карта созданы с нуля в Blender.

Репозиторий: https://github.com/Sah1cs/For-run

> Оригинальный проект. Персонаж, анимации, карта и название не скопированы из The Last of Us или других игр — лишь общее настроение «усталый выживший в зоне карантина».

| Персонаж | Карта | Локомоция |
|---|---|---|
| ![Персонаж](docs/previews/character_3q.png) | ![Карта](docs/previews/map_topdown.png) | ![Анимации](docs/previews/anim_sheet_locomotion.png) |

## Что в игре

- **Мир:** «Quarantine District» — 212 объектов (руины дома, клиника, автодепо, КПП, автобусная остановка, заборы с проходами), 14 перелазов, 12 припасов (4 бинта, 4 еды, 4 детали).
- **Игрок:** ходьба/бег/спринт с выносливостью, присед, перелаз через низкие препятствия (0.65–1.15 м), подбор предметов, использование бинтов и еды, толчок.
- **Противники:** два патрульных (Scavenger A/B) с A*-навигацией и состояниями «патруль → проверка шума/силуэта → погоня → поиск»; зрение зависит от дистанции, конуса, приседа и укрытий; слышат спринт, перелаз, подбор и толчок.
- **Смерть без финала:** при нуле здоровья — экран «Ты потерял сознание…», затем респаун на старте; инвентарь и собранные припасы сохраняются, враги возвращаются на маршруты.
- **Управление:** левая половина экрана — виртуальный джойстик; правая — обзор свайпом; кнопки **БЕГ** (удерживать), **ПРИСЕД** (переключатель), **ДЕЙСТВИЕ** (контекст: перелезть / подобрать / использовать предмет), **ТОЛЧОК**.
- **HUD:** здоровье, выносливость, обнаружение, инвентарь, подсказки действия, всплывающие сообщения, FPS.
- **Графика:** небо с закатным градиентом и диском солнца, тени от солнца (карта 2048², PCF), GGX-блик и материалы (лужи, стекло, металл, ткань), контактное затенение у земли, дымка с рассеянием к солнцу, ACES-тонмаппинг. Скорость шага/бега/спринта в анимации подстраивается под реальную скорость персонажа.

## Скачать и установить

- **Готовый APK:** [ForRun.apk (v0.2.0)](https://github.com/Sah1cs/For-run/releases/latest/download/ForRun.apk) — ~0,5 МБ, подписан локальным ключом.
- Установить на телефон с Android 8.0+ (включить установку из неизвестных источников). Нужен OpenGL ES 3.0.
- SHA-256 файла `v0.2.0`: `d6ba4bc973850e36c46374dd29ac2fa4f278a76bef3b71529edb89c5b215b824`
- Собрать самому: `bash tools/build_apk.sh` → `dist/ForRun.apk`.

## Структура

```
app/                 Android-проект (Java + GLES 3.0)
  src/com/forrun/game/
    MainActivity, GameView, HudView, GameSession
    logic/           чистая Java-логика: GameConfig, MapQuery, NavGrid, GameLogic
    render/          SceneRenderer, LootRenderer, CharacterRenderer, MapRenderer,
                     ShadowMap, SkyRenderer, ThirdPersonCamera, Shaders, glb/, anim/, map/, math/
  res/, AndroidManifest.xml
assets/              character.glb (11 анимаций), map.json, source/*.blend
tests/               JVM-тесты логики (LogicTests.java)
tools/               build_apk.sh, run_tests.sh, blender/*, level/build_map.py
docs/                CONTRACT.md, LOGIC_API.md, RENDERER_NOTES.md, MAP_NOTES.md,
                     ANIM_NOTES.md, ANIM_REPORT.json, previews/
dist/                ForRun.apk (результат сборки, в git не входит)
```

## Сборка и проверка

Нужны: JDK 17, Android SDK (`android-34/android.jar`, build-tools с `aapt2`/`zipalign`/`apksigner`), R8 (`r8.jar`), `org.json` (`json.jar`).

```bash
bash tools/run_tests.sh     # JVM-тесты логики и построения меша: 685 проверок
bash tools/build_apk.sh     # сборка, подпись и статическая проверка APK
```

Скрипты используют переменные окружения `ANDROID_JAR`, `BUILD_TOOLS`, `R8_JAR`, `JSON_JAR`, если пути на вашей машине отличаются.

Пересоздание ассетов (опционально, нужен Blender 4.x):

```bash
blender --background --python tools/blender/rig_build_character.py
blender --background --python tools/blender/anim_build_character.py
python3 tools/blender/validate_anim_glb.py
python3 tools/level/build_map.py
```

## Документация

- [`docs/LOGIC_API.md`](docs/LOGIC_API.md) — вся логика игры: параметры, режимы игрока, ИИ врагов, лут, API `GameLogic`/`GameSession`, тесты.
- [`docs/RENDERER_NOTES.md`](docs/RENDERER_NOTES.md) — рендерер, GLB-загрузчик, аниматор, камера, HUD, сборка APK.
- [`docs/MAP_NOTES.md`](docs/MAP_NOTES.md) — устройство карты, кварталы, патрули, схема JSON.
- [`docs/ANIM_NOTES.md`](docs/ANIM_NOTES.md) — 11 анимаций, риг, технические детали экспорта.
- [`docs/CONTRACT.md`](docs/CONTRACT.md) — исходный технический контракт ассетов.

## Ограничения

- Нет звука, меню и экрана победы — этап 1 задуман как бесконечное выживание с респауном.
- Проверка выполнена на JVM-тестах и статически (`javac`, D8, `glslangValidator`, `apksigner`, `aapt2`); запуск на реальном устройстве — на усмотрение игрока.
- Анимации — собственные процедурные клипы (риг и ключи в Blender), без заимствованных ассетов; Epic GASP не используется.
- APK подписан локальным debug-ключом (не для публикации в сторах).
