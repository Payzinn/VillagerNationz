# Команды · Commands

[Villager Nations](../README.md) · [English](#english)

## Русский

Команды предназначены для операторов. По умолчанию нужен уровень прав 2. На сервере порог задаёт [diagnosticPermissionLevel](CONFIGURATION.md). В чате начните команду с `/`, в консоли сервера опустите его.

### Как посмотреть данные деревни

1. Посетите деревню и выполните `/vn settlement list`. На каждой странице до восьми записей. Если есть вторая страница, откройте её командой `/vn settlement list 2`.
2. Скопируйте UUID рядом с названием. Это постоянный идентификатор поселения.
3. Введите `/vn settlement info <uuid>`, заменив `<uuid>` идентификатором без угловых скобок. В ответе будут измерение, координаты центра, цвет RGB и игровой тик регистрации. У старых записей без координат доступны только имя и UUID. В сборке с территориями команда также показывает стартовый чанк либо игровой тик первой или повторной проверки, если участок ещё не выделен.

Команда также показывает состояние и численность поселения. Выгруженные жители и жители с неизвестным состоянием входят в общее число. Обращённые зомби-жители уже учтены в нём.

### Если деревни нет в списке

Мод ждёт загрузки чанка, в котором начинается структура деревни. Команда `/vn settlement create` повторяет проверку только для текущего чанка. Она не загружает соседние чанки, не строит дома и не создаёт дубликаты. Колокол сам по себе не даёт оснований для ручной регистрации.

Команда `/vn settlement info <uuid>` отдельно показывает число стражников, сколько из них загружено и сколько железных големов принадлежит деревне.

### Репутация

Оператор может проверить очки и статус командой `/vn reputation <UUID игрока> <UUID поселения>`. Игрок может быть вне сети. Команда не меняет данные.

### Земли

- `/vn territory info` показывает владельца чанка под вами, его UUID и размер территории в текущем измерении. Свободный участок отмечается отдельно.
- `/vn territory debug` дополнительно показывает, где проходит граница с каждым из четырёх соседних чанков.
- `/vn territory validate` проверяет владение, связность и очередь без изменения мира.

### Дипломатия

Возьмите идентификаторы из `/vn settlement list`. Ответы доступны только оператору, который вызвал команду.

- `/vn diplomacy info <uuid>` показывает восемь черт характера, прямых союзников и тик следующей проверки.
- `/vn diplomacy info <uuid1> <uuid2>` показывает статус и отношение от −100 до +100. Выберите два разных поселения с известными центрами.
- `/vn diplomacy debug` показывает очередь, ближайший срок, число знакомств, решений, договоров, отказов, разрывов, активных союзов и незавершённых сближений репутации. Отдельно показаны все известные центры, активные и выбывшие, просроченные задачи, наибольшее опоздание в тиках, пропущенные интервалы и оставшиеся позиции в списках репутации.

Назначения включают будущие проверки. Просрочены только те, чей срок уже прошёл. В счётчике знакомств остаются исторические контакты. У выбывших центров нет следующего срока. Один игрок может занимать позиции в обоих списках, но получает поправку один раз.

### Государства

- `/vn faction list` показывает до десяти государств и общее количество.
- `/vn faction info <uuid>` показывает столицу, размер состава, население, число чанков и тик основания. Возьмите UUID государства из списка.
- `/vn faction debug` показывает число государств, участников и внешних связей, просрочку в тиках, незавершённую работу и пропуски.

### Диагностика

В тестовой сборке `/vn events` показывает количество зарезервированных и активных групп, живых, доступных и занятых стражников, ожидания проверки и конфликты идентичности. Команда также показывает число истечений срока и последний отказ. Следующая сверка назначается через 20 тиков. При очереди она может пройти позже. За текущий запуск отдельно показаны максимальное опоздание выполненной сверки и максимальная задержка освобождения после истечения срока. Выгруженный стражник недоступен до подтверждения. Команда доступна операторам и не выдаёт имён, координат или состава групп.

После обновления тестовой сборки проверьте версию 12 через `/vn validate`, затем выполните `/vn territory validate` и `/vn diplomacy debug`. Команда `/save-all flush` ждёт записи изменённого реестра. При ошибке проверьте серверный журнал и следуйте [инструкции по восстановлению](INSTALLATION.md#резервные-копии-и-восстановление).

- `/vn validate` проверяет реестр на повторяющиеся идентификаторы поселений и сообщает версию формата сохранения. Данные не меняются.
- `/vn debug` включает запись результата проверки в серверный журнал на уровне DEBUG. Выполните `/vn validate`, затем повторите `/vn debug` для отключения. При остановке сервера этот режим сбрасывается.

## English

[Villager Nations](../README_EN.md) · [Русский](#русский)

These commands are for operators. The default permission level is 2. Server owners can change [diagnosticPermissionLevel](CONFIGURATION.md#english). Use the leading `/` in chat and omit it in the server console.

### Looking up a village

1. Visit a village and run `/vn settlement list`. Each page holds up to eight entries. If there's a second page, use `/vn settlement list 2`.
2. Copy the UUID next to the name. This is the settlement's permanent ID.
3. Run `/vn settlement info <uuid>`, replacing `<uuid>` with the ID without angle brackets. The reply includes the dimension, center coordinates, RGB color, and game tick when the village was registered. Older entries without a location show only a name and ID. In the territory build, this command also shows the starting chunk or the scheduled game tick for the first check or retry while waiting for land.

The command also shows settlement status and resident counts. The total includes unloaded residents and those whose status is unknown. Converted zombie villagers are already included in that total.

### When a village is missing

The mod waits for the chunk where the village structure starts. Run `/vn settlement create` to check your current chunk again. It won't load nearby chunks, build houses, or create duplicate entries. A bell alone doesn't qualify a site for manual registration.

`/vn settlement info <uuid>` also shows the guard count, how many are loaded and how many iron golems belong to the village.

### Reputation

Operators can use `/vn reputation <playerUUID> <settlementUUID>` to check points and status even for offline players. The command is read-only.

### Land

- `/vn territory info` shows who owns the chunk you're standing in, the settlement ID and its size in this dimension. Free land is marked as unclaimed.
- `/vn territory debug` also tells you which of the four adjacent chunks lie across a border.
- `/vn territory validate` checks ownership, connectivity and the update queue without changing the world.

### Diplomacy

Use IDs from `/vn settlement list`. Only the operator who issued the command receives the response.

- `/vn diplomacy info <uuid>` shows eight traits, direct allies and the next check's game tick.
- `/vn diplomacy info <uuid1> <uuid2>` shows the status and score from −100 to +100. Choose two different settlements with known centers.
- `/vn diplomacy debug` shows the queue, earliest deadline and counts of contacts, decisions, treaties, refusals, breakups, active alliances and pending reputation adjustments. It also shows all known, active and retired centers, overdue tasks, the longest delay in ticks, skipped intervals and ledger positions still to scan.

The queue includes future checks. Only checks past their scheduled tick count as overdue. Contacts include historical ties. Retired centers have no next check. A player can appear in both ledgers and still receives the adjustment only once.

### Factions

- `/vn faction list` shows up to ten factions and the total count.
- `/vn faction info <uuid>` shows the capital, membership count, population, chunk count and founding tick. Use a faction UUID from the list.
- `/vn faction debug` shows faction, member and foreign relation counts, ticks overdue, pending work and skipped cycles.

### Diagnostics

In the test build, `/vn events` shows reserved and active groups, living, available and assigned guards, guards awaiting verification, and identity conflicts. It also shows the timeout count and latest refusal. The next review is due in 20 ticks. Queued work can delay it. Separate session peaks show how late completed reviews ran and how long expired assignments took to release. Unloaded guards remain unavailable until verified. The command is restricted to operators and displays no names, coordinates or group rosters.

After updating the test build, check for version 12 with `/vn validate`, then run `/vn territory validate` and `/vn diplomacy debug`. The `/save-all flush` command waits for a changed registry to be written. On failure check the server log and follow the [recovery instructions](INSTALLATION.md#backups-and-recovery).

- `/vn validate` checks for duplicate settlement IDs and reports the save format version without changing the data.
- `/vn debug` enables DEBUG logging of validation results on the server. Run `/vn validate`, then use `/vn debug` again to switch logging off. The setting resets when the server stops.
