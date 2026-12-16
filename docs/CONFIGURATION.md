# Настройки · Configuration

[Villager Nations](../README.md) · [English](#english)

## Русский

Forge создаёт файлы конфигурации при первом запуске профиля и загрузке мира. Перед редактированием закройте игру или остановите сервер. Сохраните изменения в TOML и снова откройте мир.

| Файл и параметр | Значение по умолчанию | Что меняет |
|---|---|---|
| `config/villagernations-client.toml` → `logDiagnostics` | `false` | При `true` клиент записывает в журнал загрузку и обновление своих настроек. |
| `serverconfig/villagernations-server.toml` → `diagnosticPermissionLevel` | `2` | Минимальный уровень прав для всех [команд](COMMANDS.md) мода. Допустимы 2, 3 и 4. |

Клиентский файл находится в папке профиля. Папка `serverconfig` находится внутри конкретного мира, в том числе в одиночной игре. Изменение клиентских настроек не даёт прав оператора.

### Основание поселения

Выберите место в Верхнем мире вдали от других деревень. Поставьте колокол и три полные кровати. В пределах 16 блоков от колокола по каждой оси должны находиться кровати и как минимум три жителя без поселения. Кровати могут быть свободны или закреплены за самими основателями.

Оставьте область загруженной на 72 000 игровых тиков подряд. Это три игровых дня, около часа при 20 тиках в секунду. Сон и команды смены времени не ускоряют отсчёт. Выгрузка области, перезапуск или потеря нужных условий сбрасывают его. Регистрации могут помешать близость другого поселения и неполные данные о соседней деревне.

Одновременно проверяются до 16 колоколов. Ожидание в очереди не входит в три дня. Параметры находятся в серверном файле.

| Параметр | По умолчанию | Диапазон в тиках | Назначение |
|---|---:|---:|---|
| `membershipRetryTicks` | 40 | 1–1200 | Интервал повторной проверки свободных жителей и поиска колоколов. |
| `abandonmentGraceTicks` | 24000 | 0–2400000 | Сколько времени после подтверждённой гибели последнего жителя старое поселение препятствует основанию нового. |

Срок освобождения действует только при учёте с основания. При неполной переписи исчезновение известных жителей не освобождает землю.

### Территории в тестовой сборке

В серверном файле `territoryExpansion` (по умолчанию `true`) включает расширение. При `false` начальное распределение и освобождение земли продолжаются. `territoryIntervalTicks` задаёт интервал проверки каждого поселения от 200 до 2 400 000 тиков, по умолчанию 24 000. Изменение действует при назначении следующего срока.

Если центр свободен, распределение начинается с него. Иначе в квадрате 3×3 вокруг центра сначала проверяются свободные чанки с известными кроватями, рабочими блоками или колоколом. Ближайшие по сумме смещений имеют приоритет, при равенстве выбираются меньшие X, затем Z. Запасной вариант — чанк начала генерации в том же квадрате. Если места нет, поиск повторяется через `territoryIntervalTicks` даже при выключенном расширении. К старту присоединяются связанные по сторонам участки с признаками деревни. Затем за один цикл деревня может занять один свободный чанк по общей стороне, всего до 64. На выбор влияют численность, жильё, склонность к расширению и соседние границы. При споре приоритет у более ранней проверки, при равном сроке порядок задают UUID. После подтверждённого уничтожения земля освобождается при очередной проверке.

## English

[Villager Nations](../README_EN.md) · [Русский](#русский)

Forge creates configuration files as you launch the profile and load a world for the first time. Close the game or stop the server before editing the TOML files. Save your changes and reopen the world.

| File and setting | Default | Effect |
|---|---|---|
| `config/villagernations-client.toml` → `logDiagnostics` | `false` | Set to `true` to log when the client loads or reloads its settings. |
| `serverconfig/villagernations-server.toml` → `diagnosticPermissionLevel` | `2` | Minimum permission level for all mod [commands](COMMANDS.md#english). Accepts 2, 3, or 4. |

The client file lives in your profile folder. Each world has its own `serverconfig` folder, including single-player worlds. Client settings can't grant operator permissions.

### Founding a settlement

Pick a spot in the Overworld away from existing villages. Place a bell and three complete beds. Keep the beds and at least three villagers with no home settlement within 16 blocks of the bell along each axis. Beds can be unclaimed or belong to the founders themselves.

Up to 16 bells are checked at a time. Waiting in the queue does not count toward the three days. Keep the area loaded for 72,000 consecutive ticks. That's three in-game days, or about an hour at 20 ticks per second. Sleeping and time commands won't speed it up. Unloading the area, restarting the server, or losing a required condition resets the timer. Nearby settlements or incomplete information about another village can block founding.

Two server settings control membership checks and the release delay.

| Setting | Default | Range in ticks | Effect |
|---|---:|---:|---|
| `membershipRetryTicks` | 40 | 1–1200 | How often to check unassigned villagers and look for bells. |
| `abandonmentGraceTicks` | 24000 | 0–2400000 | How long an old settlement blocks a new one after its last resident is confirmed dead. |

The release delay only applies to settlements tracked from founding. A partial census cannot trigger land release when all known residents die.

### Territories in the test build

In the server file, `territoryExpansion` defaults to `true`. Turning it off preserves initial allocation and land release. `territoryIntervalTicks` sets the interval between checks for each settlement. It accepts 200 to 2,400,000 ticks and defaults to 24,000. Changes take effect when the next check is scheduled.

Allocation starts at the center if free. Otherwise, the village checks free chunks with known beds, workstations or bells in the 3×3 square around its center. Shorter Manhattan distance wins, then lower X and lower Z. The structure origin in that square is a fallback. If no site qualifies, checks repeat every `territoryIntervalTicks` even with expansion disabled. The initial territory includes chunks with village features connected to the start by shared edges. After that, a village can claim one free chunk sharing an edge per cycle, up to 64 chunks in total. Population, housing, appetite for expansion and nearby borders influence growth. Earlier checks have priority. Settlement UUIDs break ties. Once destruction is confirmed, land becomes available at the next check.
