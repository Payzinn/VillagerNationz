# Установка · Installation

[Villager Nations](../README.md) · [English](#english)

## Русский

### Выбор сборки

В `master` доступна репутация. Для проверки защитников и ремней соберите `feat/e06-guards`. Номер версии в имени JAR у этих сборок совпадает. Запишите, из какой ветки и какого коммита получен файл. Не кладите обе сборки в один профиль.

### Установка в игру или сборку

1. Создайте профиль Minecraft Java Edition 1.20.1 с Forge 47.4.29. Убедитесь, что профиль использует Java 17.
2. Если у вас архив исходников, [соберите мод](DEVELOPMENT.md). Для игры нужен файл `villager-nations-0.1.0.jar` из `forge/build/libs/`.
3. Отдельно установите оригинальный `guardvillagers-1.20.1-1.6.20.jar` для Forge. Оба JAR положите в папку `mods` выбранного профиля без распаковки.
4. Для выделенного сервера используйте тот же набор и версии в серверной папке `mods` и на каждом клиенте. Перезапустите сервер и игру.
5. Проверьте список модов и откройте тестовый мир. С правами оператора выполните [`/vn validate`](COMMANDS.md). В новом мире список деревень может быть пустым.

### Обновление мира

Остановите сервер или выйдите из мира. Сохраните копию всей папки мира вместе с данными сущностей. Проверьте новую версию на копии, особенно при смене генератора деревень.

В `master` используется формат 6. Тестовая сборка обновляет данные до формата 7, сохраняя репутацию. Стражники и големы учитываются при загрузке их местности. Поселения с известным центром могут ожидать свободного участка. Ранние сборки формата 5 не читают территории с альтернативным стартом. Старые записи без координат сохраняются без территории. Перепись при переходе с форматов 1–3 остаётся неполной. Для возврата к предыдущей сборке восстановите исходную копию мира.

Если реестр недоступен, проверьте версию сборки и `logs/latest.log`. Сохраните файл `data/villagernations.dat` в папке мира. Его удаление приведёт к потере записей.

## English

[Villager Nations](../README_EN.md) · [Русский](#русский)

### Choosing a build

The `master` branch includes reputation. Build `feat/e06-guards` to try defenders and belts. Both builds use the same JAR filename. Keep a note of the branch and commit for each file and install only one build per profile.

### Installing the mod or adding it to a pack

1. Create a Minecraft Java Edition 1.20.1 profile with Forge 47.4.29. Make sure the profile uses Java 17.
2. If you have a source archive, [build the mod](DEVELOPMENT.md#english). Use `villager-nations-0.1.0.jar` from `forge/build/libs/`.
3. Get the original Forge file `guardvillagers-1.20.1-1.6.20.jar` separately. Put both JARs in the profile's `mods` folder without unpacking them.
4. For a dedicated server, put the same builds in the server's `mods` folder and on every client. Restart the server and the game.
5. Check the Mods menu and open a test world. As an operator, run [`/vn validate`](COMMANDS.md#english). A new world can have an empty village list.

### Updating a world

Stop the server or leave the world. Back up the entire world folder, including entity data. Try the update on a copy first, especially if you're changing village generators.

The test build upgrades format 6 on `master` to format 7 and preserves reputation. Guards and golems enter the registry as their areas load. Settlements with known centers may have to wait for land. Earlier format 5 builds cannot read territories with alternative starts. Older entries without coordinates keep their identity but receive no land. Censuses from formats 1–3 remain incomplete. To downgrade, restore the original world backup.

If the registry is unavailable, check your build and `logs/latest.log`. Keep `data/villagernations.dat` in the world folder. Deleting it would discard the records.
