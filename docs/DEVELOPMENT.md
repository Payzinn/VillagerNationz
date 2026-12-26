# Сборка и тесты · Building and testing

[Villager Nations](../README.md) · [English](#english)

## Русский

### Получение JAR

Установите JDK 17. Откройте терминал в корне проекта, где находятся `gradlew` и `gradlew.bat`. Для первой сборки нужен доступ в интернет. Проект использует Gradle Wrapper 8.8, ForgeGradle 6.0.54 и официальные имена Mojang для Minecraft 1.20.1.

На Windows выполните `.\gradlew.bat :forge:build`, на Linux или macOS — `./gradlew :forge:build`. Для [установки](INSTALLATION.md) возьмите `forge/build/libs/villager-nations-0.1.0.jar`. Он содержит код мода и переводы. Оригинальный Guard Villagers устанавливается отдельно.

### Задачи Gradle

Запускайте нужную команду отдельно. Для полной чистой сборки выберите последнюю строку.

```powershell
.\gradlew.bat :api:build :core:test
.\gradlew.bat :forge:build
.\gradlew.bat :forge:verifyTranslations
.\gradlew.bat :forge:runGameTestServer
.\gradlew.bat :forge:runClient
.\gradlew.bat :forge:runServer
.\gradlew.bat clean build
```

`api` содержит контракты для аддонов, `core` — правила игры, `forge` связывает их с Minecraft. Сборка проверяет состав JAR, оригинальный файл Guard Villagers и соответствие ключей и параметров переводов `ru_ru` и `en_us`.

### Тестовые профили

- Клиент использует `forge/run/client`.
- Выделенный сервер использует `forge/run/server`. Прочитайте [Minecraft EULA](https://aka.ms/MinecraftEULA). При согласии укажите `eula=true` в созданном сервером `eula.txt`.
- GameTest использует `forge/run/gametest`. Держите в этом каталоге только тестовые миры.

Чтобы проверить собранный JAR вне среды разработки, создайте отдельный профиль Forge с Guard Villagers. Используйте копию мира. Сравните идентификаторы из [списка поселений](COMMANDS.md) до и после перезапуска. В сборке с территориями проверьте `/vn territory validate` и сравните `/vn territory info` в одном и том же чанке до и после перезапуска между циклами расширения. При занятом центре сравните стартовый чанк из `/vn settlement info <uuid>` и владельца центра до и после перезапуска.

Для проверки резерва используйте `./gradlew :core:test --tests "*GuardEventsTest" --tests "*GuardSchedulingTest"` и `./gradlew :forge:runGameTestServer`. В тестовом мире сравните `/vn events` с переписью. GameTest проверяет резерв двух из трёх стражников, повторное появление оригинала и освобождение выживших. Формат 12 выделяет назначениям отдельный раздел. Их запись и сохранение сущностей Minecraft происходят независимо. После перезапуска сервер закрывает старые события и заново подтверждает присутствие.

Для проверки государств используйте `./gradlew :core:test --tests "*Faction*Test"`. Сравните результаты `/vn faction info <uuid>` до и после перезапуска на копии мира. Начиная с формата 11 раздел дипломатии содержит состав, сроки договоров, внешние отношения и позиции незавершённых голосований.

Для проверки дипломатии запустите `./gradlew :core:test --tests "*Diplomacy*Test"`. На отдельном сервере сравните `/vn diplomacy debug` и `/vn diplomacy info <uuid1> <uuid2>` до и после сохранения и перезапуска. В тестовой копии для ускорения можно заранее задать `diplomacyIntervalTicks = 200`. Союз не гарантирован. Для проверки восстановления сохраните копию мира, пока в очереди есть незавершённое сближение. После загрузки сравните число оставшихся позиций и итоговые оценки. На отдельных копиях форматов 7, 8 и 9 проверьте переход на 10 и повторный запуск. Сравните состав населения, территории, граф, порядок пар игроков, доли и квоты. Старая и новая версии имеют разное двоичное представление.

Обработчик `SavedData.save(File)` записывает один несжатый файл NBT. Пять разделов содержат поселения с территориями, население, дипломатию, репутацию и назначения стражников. Номер поколения и CRC32C связывают их в одно целое. В DEBUG-журнале время подготовки и публикации указано в микросекундах. Сравнивайте медианы тиков автосохранения при одинаковой нагрузке с изменённым и чистым реестром. Для [восстановления](INSTALLATION.md#резервные-копии-и-восстановление) используйте отдельную копию мира.

Для проверки репутации подключите два клиента с разными UUID и языками RU и EN. Запишите цены до и после пожертвований первого игрока, сравните расход предметов и цену у того же торговца для второго игрока. Повторите после переподключения и перезапуска. Проверьте отказ при −41, примирение подарком до −40 и сообщение о лимите. Сверьте очки через `/vn reputation`. GameTest проверяет серверное меню и кодирование предложений с тестовыми игроками. Отображение и сетевое переподключение требуют клиентов.

## English

[Villager Nations](../README_EN.md) · [Русский](#русский)

### Building a JAR

Install JDK 17. Open a terminal at the project root, alongside `gradlew` and `gradlew.bat`. The first build needs internet access. The project uses Gradle Wrapper 8.8, ForgeGradle 6.0.54, and official Mojang mappings for Minecraft 1.20.1.

Run `.\gradlew.bat :forge:build` on Windows or `./gradlew :forge:build` on Linux or macOS. [Install](INSTALLATION.md#english) the resulting `forge/build/libs/villager-nations-0.1.0.jar`. It contains the mod code and translations. Install the original Guard Villagers JAR separately.

### Gradle tasks

Pick the task you need. The last line runs a full clean build.

```powershell
.\gradlew.bat :api:build :core:test
.\gradlew.bat :forge:build
.\gradlew.bat :forge:verifyTranslations
.\gradlew.bat :forge:runGameTestServer
.\gradlew.bat :forge:runClient
.\gradlew.bat :forge:runServer
.\gradlew.bat clean build
```

The `api` module defines add-on contracts, `core` handles game rules, and `forge` connects them to Minecraft. The build checks the JAR contents, the original Guard Villagers file, and matching keys and placeholders in `ru_ru` and `en_us`.

### Test profiles

- The client uses `forge/run/client`.
- The dedicated server uses `forge/run/server`. Read the [Minecraft EULA](https://aka.ms/MinecraftEULA). If you agree, set `eula=true` in the server-generated `eula.txt`.
- GameTest uses `forge/run/gametest`. Keep only test worlds in this directory.

To check the packaged JAR outside the development environment, create a separate Forge profile with Guard Villagers. Use a copy of a world and compare the IDs in the [settlement list](COMMANDS.md#english) before and after a restart. In the territory build, run `/vn territory validate` and compare `/vn territory info` in the same chunk before and after restarting between expansion cycles. For an occupied center, compare the starting chunk from `/vn settlement info <uuid>` and the owner of the center across the restart.

For guard reservations run `./gradlew :core:test --tests "*GuardEventsTest" --tests "*GuardSchedulingTest"` and `./gradlew :forge:runGameTestServer`. Compare `/vn events` with the census in a test world. GameTest covers reserving two of three guards, the original entity returning and survivors being released. Format 12 adds a separate assignment section. Minecraft saves entities independently. After restart the server closes old events and verifies physical presence again.

For faction tests run `./gradlew :core:test --tests "*Faction*Test"`. Compare `/vn faction info <uuid>` before and after restarting a world copy. Formats 11 and later store membership, treaty timing, foreign relations and unfinished vote cursors in the diplomacy section.

To check diplomacy, run `./gradlew :core:test --tests "*Diplomacy*Test"`. On an isolated server, compare `/vn diplomacy debug` and `/vn diplomacy info <uuid1> <uuid2>` before saving and after restarting. To speed up testing, set `diplomacyIntervalTicks = 200` on a test copy before first launch. A treaty is never guaranteed. To test recovery, save a world copy while a reputation adjustment is pending. Compare the remaining positions and final scores after loading. Check the upgrade to 10 and a second startup on separate copies of formats 7, 8 and 9. Compare population, land, graph, player pair order, fractions and quotas. Binary representations differ across versions.

The `SavedData.save(File)` override writes one uncompressed NBT file. Five sections contain settlements with territory, population, diplomacy, reputation and guard assignments. A generation number and CRC32C bind them together. The DEBUG log reports preparation and publication times in microseconds. Compare median autosave tick durations at equal load with dirty and clean registries. Use a separate world copy for [recovery](INSTALLATION.md#backups-and-recovery).

For reputation, connect two clients with distinct UUIDs using Russian and English. Record prices before and after the first player's donations. Compare payment and the second player's price at the same merchant. Repeat after reconnecting and restarting. Check refusal at −41, reconciliation via a gift to −40 and the gift limit message. Verify points with `/vn reputation`. GameTest exercises server menus and offer encoding with test players. Rendering and network reconnection require clients.
