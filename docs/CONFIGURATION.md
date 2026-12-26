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

### Резерв стражников в тестовой сборке

Два серверных параметра управляют назначениями. Сама сборка не начинает походы. Параметры не влияют на обычную защиту деревень.

| Параметр | По умолчанию | Диапазон | Назначение |
|---|---|---|---|
| `guardEventsEnabled` | true | true/false | Разрешить резерв 2–5 стражников. При отключении сервер закрывает назначения порциями. |
| `eventPauseTicks` | 200 | 1–2 400 000 | Пауза в тиках для того же игрока после закрытия адресного события. Новый параметр применяется при следующем закрытии. Действующая пауза сохраняется при перезапуске. |

### Дипломатия

В `serverconfig/villagernations-server.toml` радиус задаётся в блоках, интервал в игровых тиках, доли и базовые шансы в процентах. Характеры, прежние отношения и обстоятельства меняют шансы. Изменение интервала применяется при следующем планировании.

| Параметр | По умолчанию | Диапазон | Значение |
|---|---:|---:|---|
| `factionsEnabled` | true | true/false | Образование государств, общая политика и передача внутри государства |
| `factionReputationPercent` | 75 | 0–100 | Доля изменения для других участников того же государства |
| `diplomacyRadius` | 1024 | 1–2048 | Радиус знакомства |
| `diplomacyIntervalTicks` | 48000 | 200–2400000 | Интервал дипломатии |
| `allianceReputationPercent` | 50 | 0–100 | Передача репутации |
| `allianceProposalPercent` | 25 | 1–99 | Предложение союза |
| `allianceAcceptancePercent` | 45 | 1–99 | Принятие предложения |
| `allianceBreakPercent` | 6 | 1–99 | Расторжение союза |
| `envoyPercent` | 30 | 1–99 | Отправка посланника |
| `refusalCooldownCycles` | 2 | 1–100 | Пауза после отказа |
| `treatyCooldownCycles` | 4 | 1–100 | Срок договора и пауза после разрыва |

Знакомство в пределах радиуса автоматическое. Посланник может познакомить деревню с соседями на расстоянии до двух радиусов. У поселения бывает до восьми союзников. Первое соглашение сближает накопленные оценки игрока на 10% разницы с каждой стороны. Затем прямым союзникам передаётся доля фактического изменения. Доли очка копятся до целого со знаком. Они не расходуют дневные лимиты получателя. Значение `allianceReputationPercent = 0` отключает передачу по прямому союзу.

У членов одного государства действует только государственная ставка, даже если она меньше союзной или равна нулю. Договор между государствами сам по себе оценки не передаёт. При `factionsEnabled = false` сохраняются состав и договоры, приостанавливаются добровольные изменения и государственная ставка. Исчезнувшие поселения продолжают выбывать. После включения следующая проверка пройдёт через один интервал дипломатии.

### Защитники

Урон стражнику стоит 5 очков. Смертельный удар по стражнику или деревенскому голему стоит в сумме 20 очков. При враждебности или статусе заклятого врага свободный защитник замечает игрока в прямой видимости в пределах 16 блоков. Высокая репутация не даёт прав командования. Число стражников при генерации деревни задаёт Guard Villagers.

### Репутация

Параметры находятся в `serverconfig/villagernations-server.toml`. Строка `reputationThresholds = "-75,-40,-10,11,51,81"` задаёт нижние границы шести статусов после первого. Укажите шесть возрастающих целых от −99 до 100. Ноль должен оставаться нейтральным.

| Очки по умолчанию | Статус | Торговля |
|---|---|---|
| −100…−76 | Заклятый враг | Закрыта |
| −75…−41 | Враждебность | Закрыта |
| −40…−11 | Недоверие | До +25% |
| −10…10 | Нейтралитет | Обычная цена |
| 11…50 | Дружелюбие | До −10% |
| 51…80 | Доверие | До −20% |
| 81…100 | Уважение | До −30% |

При открытии меню меняется количество первого предмета оплаты после расчётов Minecraft, включая спрос, слухи и эффект героя. Дробная часть поправки отбрасывается. Цена остаётся в пределах от одного предмета до полной стопки. Для обновления цены откройте меню заново.

За урон жителю начисляется −5, за смертельный удар только −25. Считается родное поселение жителя. Обмен и обычный изумруд дают по +1. Изумрудный блок даёт ровно +5. Если до дневного лимита или до максимума репутации осталось меньше пяти очков, блок остаётся у игрока. При остатке хотя бы одного очка по обоим ограничениям можно подарить обычный изумруд.

За каждые 24 000 тиков мира для каждой пары игрока и поселения действуют отдельные лимиты. `reputationTradesPerDay` ограничивает число обменов с наградой, `reputationGiftPointsPerDay` ограничивает очки за подарки. Оба значения по умолчанию равны 5, допустимо от 1 до 100. Один раз за период можно получить +20 за исцеление местного жителя и +25 за победу в набеге. Для награды нужно быть в игре, а при победе ещё и находиться в зоне набега среди его героев.

### Территории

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

### Guard reservations in the test build

Two server settings control assignments. The build does not initiate expeditions. Normal village defense is unaffected.

| Setting | Default | Range | Purpose |
|---|---|---|---|
| `guardEventsEnabled` | true | true/false | Allow groups of 2–5 guards. Disabling closes pending assignments in batches. |
| `eventPauseTicks` | 200 | 1–2,400,000 | Cooldown in ticks for the same player after a targeted event closes. Changes apply at the next closure. Existing cooldowns survive restarts. |

### Diplomacy

In `serverconfig/villagernations-server.toml`, range is in blocks, the interval is in game ticks, and shares and base chances are percentages. Traits, prior relations and circumstances affect the odds. Interval changes apply when the next check is scheduled.

| Setting | Default | Range | Meaning |
|---|---:|---:|---|
| `factionsEnabled` | true | true/false | Faction formation, shared politics and faction reputation sharing |
| `factionReputationPercent` | 75 | 0–100 | Share of the change for other faction members |
| `diplomacyRadius` | 1024 | 1–2048 | Contact radius |
| `diplomacyIntervalTicks` | 48000 | 200–2400000 | Political interval |
| `allianceReputationPercent` | 50 | 0–100 | Reputation sharing |
| `allianceProposalPercent` | 25 | 1–99 | Alliance proposal |
| `allianceAcceptancePercent` | 45 | 1–99 | Acceptance |
| `allianceBreakPercent` | 6 | 1–99 | Alliance break |
| `envoyPercent` | 30 | 1–99 | Envoy mission |
| `refusalCooldownCycles` | 2 | 1–100 | Refusal cooldown |
| `treatyCooldownCycles` | 4 | 1–100 | Minimum treaty and breakup delay |

Contact is automatic within range. An envoy can reach up to twice that distance. A village can have up to eight allies. The first treaty moves each village's existing reputation score for a player toward the other by 10% of the gap. Direct allies then receive a share of each actual change. Signed fractions accumulate until they reach a whole point. Shared changes do not use the recipient's daily limits. Set `allianceReputationPercent = 0` to stop sharing via direct alliances.

Members of the same faction use the faction rate alone, even if it is lower or zero. A treaty between factions does not share player scores. Setting `factionsEnabled = false` preserves membership and treaties, suspends voluntary transitions and disables the faction rate. Destroyed villages still leave. The next check runs one diplomatic interval after reactivation.

### Defenders

Hurting a guard costs 5 points. A killing blow to a guard or a village iron golem costs 20 points in total. Idle defenders can target hostile players and sworn enemies within 16 blocks and in direct sight. High standing grants no command privileges. Guard Villagers controls the number of guards spawned during village generation.

### Reputation

In `serverconfig/villagernations-server.toml`, `reputationThresholds = "-75,-40,-10,11,51,81"` sets the inclusive lower bounds of the six tiers above the first. Supply six increasing integers from −99 to 100. Zero must stay neutral.

| Default points | Status | Trading |
|---|---|---|
| −100…−76 | Sworn enemy | Closed |
| −75…−41 | Hostility | Closed |
| −40…−11 | Distrust | Up to +25% |
| −10…10 | Neutral | Normal |
| 11…50 | Friendliness | Up to −10% |
| 51…80 | Trust | Up to −20% |
| 81…100 | Respect | Up to −30% |

When the menu opens, the first payment amount changes after Minecraft applies demand, gossip and Hero of the Village. The adjustment rounds toward zero. The price stays between one item and a full stack. Reopen the menu to refresh prices.

Hurting a villager costs 5 points with their home village. A fatal hit costs 25 points in total. A trade or an emerald donation earns 1 point. An emerald block earns exactly 5. You keep the block if either the daily allowance or the reputation cap leaves less than 5 points. You can still donate a single emerald if both limits allow at least 1 point.

Every 24,000 world ticks, each player has a separate allowance in each settlement. `reputationTradesPerDay` limits rewarded trades and `reputationGiftPointsPerDay` caps donation points. Both default to 5 and accept 1 through 100. You can earn 20 points for curing a local villager and 25 for a raid victory once each per period. You must be online when rewarded. For raids, stay within the raid area and qualify as a hero.

### Territories

In the server file, `territoryExpansion` defaults to `true`. Turning it off preserves initial allocation and land release. `territoryIntervalTicks` sets the interval between checks for each settlement. It accepts 200 to 2,400,000 ticks and defaults to 24,000. Changes take effect when the next check is scheduled.

Allocation starts at the center if free. Otherwise, the village checks free chunks with known beds, workstations or bells in the 3×3 square around its center. Shorter Manhattan distance wins, then lower X and lower Z. The structure origin in that square is a fallback. If no site qualifies, checks repeat every `territoryIntervalTicks` even with expansion disabled. The initial territory includes chunks with village features connected to the start by shared edges. After that, a village can claim one free chunk sharing an edge per cycle, up to 64 chunks in total. Population, housing, appetite for expansion and nearby borders influence growth. Earlier checks have priority. Settlement UUIDs break ties. Once destruction is confirmed, land becomes available at the next check.
