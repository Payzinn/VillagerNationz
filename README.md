# Villager Nations

Мод для Minecraft Java Edition 1.20.1 на Forge. Доступны серверный реестр и диагностика. Автоматическая регистрация поселений и игровые механики пока не реализованы.

## Требования

- JDK 17 (Gradle Wrapper запускается из корня проекта).
- Minecraft 1.20.1 и Forge 47.4.29.
- Guard Villagers 1.20.1-1.6.20 требуется отдельно в игре; мод не встраивает его JAR или ресурсы.

## Сборка и проверки

Windows:

```powershell
.\gradlew.bat :api:build :core:test
.\gradlew.bat :forge:build
.\gradlew.bat :forge:verifyTranslations
.\gradlew.bat :forge:runGameTestServer
.\gradlew.bat :forge:runClient
.\gradlew.bat :forge:runServer
.\gradlew.bat clean build
```

Каждая конфигурация ForgeGradle использует отдельный каталог, исключённый из Git.

| Задача | Каталог |
|---|---|
| `runClient` | `forge/run/client` |
| `runServer` | `forge/run/server` |
| `runGameTestServer` | `forge/run/gametest` |

Для запуска выделенного сервера прочитайте [Minecraft EULA](https://aka.ms/MinecraftEULA) и при согласии укажите `eula=true` в `forge/run/server/eula.txt`. Для GameTest используйте только тестовый мир. Для проверки собранного JAR установите Forge и оригинальный Guard Villagers в отдельный тестовый профиль.

В итоговый JAR входят классы Forge, API и core и переводы ru_ru и en_us. Сборка проверяет состав архива, ключи и параметры переводов. Устанавливайте Guard Villagers отдельно.

## Диагностика

- `/vn debug` включает или выключает запись результатов проверки реестра в серверный журнал DEBUG до остановки сервера.
- `/vn validate` проверяет реестр без изменения мира и сообщает версию формата сохранения.

По умолчанию обе команды требуют уровня прав 2. Серверный параметр `diagnosticPermissionLevel` в `serverconfig/villagernations-server.toml` конкретного мира принимает значения от 2 до 4. Клиентский `logDiagnostics` в `config/villagernations-client.toml` записывает загрузку клиентских настроек в журнал и по умолчанию выключен.

## Данные и API

Единственный источник данных для всех измерений сервера — `data/villagernations.dat` основного мира (SavedData, схема 1). Перед переносом мира сделайте резервную копию. При ошибке чтения или неизвестной схеме мод оставляет файл на месте и отключает доступ к реестру. Проверьте журнал и версию мода, прежде чем открывать мир повторно.

Экспериментальный API 0.1 доступен доверенному серверному коду через `VillagerNationsMod.api(server)` на серверном потоке. После запуска запросы `snapshot()` и `settlement(id)` возвращают неизменяемые данные. За пределами активного сеанса точка входа возвращает пустой `Optional`. После остановки старый объект запросов недействителен. Не передавайте полный реестр клиентам.

## Версии

Minecraft 1.20.1 · Forge 47.4.29 · Java 17 · официальные Mojang mappings 1.20.1 · Gradle 8.8.
