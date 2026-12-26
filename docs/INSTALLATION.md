# Установка · Installation

[Villager Nations](../README.md) · [English](#english)

## Русский

### Выбор сборки

В `master` доступны дипломатия, союзы и государства. Для проверки резерва стражников соберите `feat/e09a-event-reservations`. Номер версии в имени JAR у этих сборок совпадает. Запишите, из какой ветки и какого коммита получен файл. Не кладите обе сборки в один профиль.

### Установка в игру или сборку

1. Создайте профиль Minecraft Java Edition 1.20.1 с Forge 47.4.29. Убедитесь, что профиль использует Java 17.
2. Если у вас архив исходников, [соберите мод](DEVELOPMENT.md). Для игры нужен файл `villager-nations-0.1.0.jar` из `forge/build/libs/`.
3. Отдельно установите оригинальный `guardvillagers-1.20.1-1.6.20.jar` для Forge. Оба JAR положите в папку `mods` выбранного профиля без распаковки.
4. Для выделенного сервера используйте тот же набор и версии в серверной папке `mods` и на каждом клиенте. Перезапустите сервер и игру.
5. Проверьте список модов и откройте тестовый мир. С правами оператора выполните [`/vn validate`](COMMANDS.md). В новом мире список деревень может быть пустым.

### Обновление мира

Остановите сервер или выйдите из мира. Сохраните копию всей папки мира вместе с данными сущностей. Проверьте новую версию на копии, особенно при смене генератора деревень.

В `master` используется формат 11. Тестовая сборка читает форматы 1–12. Первая запись обновляет старый реестр до формата 12. Состав государств сохраняется. При переходе со старых версий отряды не создаются. После перезапуска сервер закрывает незавершённые назначения. Вернувшийся стражник снова доступен после проверки его личности в загруженной области.

При обновлении с версий до формата 11 деревни остаются независимыми до первого решения об объединении. Если начало союза неизвестно, срок для образования государства отсчитывается с обновления мира. Из форматов 8–11 переносятся договоры и прогресс незавершённых сближений репутации. Сохраняются территории, население, защитники и репутация. Дипломатические связи появятся по мере знакомства. Стражники и големы учитываются при загрузке их местности. Поселения с известным центром могут ожидать свободного участка. Ранние сборки формата 5 не читают территории с альтернативным стартом. Старые записи без координат сохраняются без территории. Перепись при переходе с форматов 1–3 остаётся неполной. Для возврата к предыдущей сборке восстановите исходную копию мира.

### Резервные копии и восстановление

Реестр хранится в `data/villagernations.dat` внутри папки мира. При замене файла сервер оставляет предыдущее поколение в `data/villagernations.dat_old`. Форматы 10–12 используют несжатый NBT. Оставьте место для обоих файлов и временных копий. Хранилище должно поддерживать атомарную замену файла в одном каталоге. При большой истории игроков сохранение может занимать заметную часть серверного тика.

Если реестр недоступен или запись завершилась ошибкой, остановите сервер. Сохраните отдельно всю папку мира, включая оба поколения и временные файлы. Проверьте версию мода, свободное место, права записи и `logs/latest.log`. Сервер не заменит повреждённый реестр пустым и не откатит его автоматически.

Безопаснее всего восстановить полную копию мира той же версии. Если такой копии нет, на отдельном дубликате мира при остановленном сервере скопируйте исправный `villagernations.dat_old` поверх `villagernations.dat`. Проверьте [реестр и территории](COMMANDS.md), жителей и оценки, сохраните мир и перезапустите его. Данные реестра могут отставать от состояния чанков и сущностей. Для возврата к старой сборке используйте полную копию до обновления.

## English

[Villager Nations](../README_EN.md) · [Русский](#русский)

### Choosing a build

The `master` branch includes diplomacy, alliances and factions. Build `feat/e09a-event-reservations` to test guard reservations. Both builds use the same JAR filename. Keep a note of the branch and commit for each file and install only one build per profile.

### Installing the mod or adding it to a pack

1. Create a Minecraft Java Edition 1.20.1 profile with Forge 47.4.29. Make sure the profile uses Java 17.
2. If you have a source archive, [build the mod](DEVELOPMENT.md#english). Use `villager-nations-0.1.0.jar` from `forge/build/libs/`.
3. Get the original Forge file `guardvillagers-1.20.1-1.6.20.jar` separately. Put both JARs in the profile's `mods` folder without unpacking them.
4. For a dedicated server, put the same builds in the server's `mods` folder and on every client. Restart the server and the game.
5. Check the Mods menu and open a test world. As an operator, run [`/vn validate`](COMMANDS.md#english). A new world can have an empty village list.

### Updating a world

Stop the server or leave the world. Back up the entire world folder, including entity data. Try the update on a copy first, especially if you're changing village generators.

The `master` branch uses format 11. The test build reads formats 1–12. The first successful save upgrades older registries to format 12. Factions keep their members. Upgrading creates no groups. On restart the server closes unfinished assignments. A returning guard becomes available once the server verifies its identity in a loaded area.

Upgrades preserve territories, residents, defenders and reputation. Treaties and in-progress reputation adjustments carry over from formats 8–11. Villages upgrading from before format 11 stay independent until they decide to unite. If a treaty has no proven start time, its age for faction decisions starts at the upgrade. Diplomatic ties appear as villages meet. Guards and golems enter the registry as their areas load. Settlements with known centers may have to wait for land. Earlier format 5 builds cannot read territories with alternative starts. Older entries without coordinates keep their identity but receive no land. Censuses from formats 1–3 remain incomplete. To downgrade, restore the original world backup.

### Backups and recovery

The registry lives in `data/villagernations.dat` inside the world folder. When replacing it, the server keeps the previous generation in `data/villagernations.dat_old`. Formats 10–12 use uncompressed NBT. Allow space for both files and temporary copies. Storage must support atomic file replacement within one directory. A large player history can take a substantial part of a server tick to save.

If the registry is unavailable or a write fails, stop the server. Preserve the entire world folder separately, including both generations and temporary files. Check the mod version, free disk space, write permissions and `logs/latest.log`. The server will neither replace a damaged registry with an empty one nor roll back automatically.

Prefer a complete world backup from the same version. If none exists, work on a separate duplicate with the server stopped. Copy a known good `villagernations.dat_old` over `villagernations.dat`. Check [the registry and territories](COMMANDS.md), residents and standings, then save and restart. Registry data may be older than chunks and entities. For a downgrade, restore the full pre-upgrade backup.
