# Villager Nations

Мод для Minecraft Java Edition 1.20.1 на Forge. На этапе bootstrap проект содержит только минимальный мод и инфраструктуру сборки; игровые механики пока не реализованы.

## Требования

- JDK 17 (Gradle Wrapper запускается из корня проекта).
- Minecraft 1.20.1 и Forge 47.4.29.
- Guard Villagers 1.20.1-1.6.20 требуется отдельно в игре; мод не встраивает его JAR или ресурсы.

## Сборка и проверки

Windows:

```powershell
.\gradlew.bat :api:build :core:test
.\gradlew.bat :forge:build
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

При сборке Forge JAR подключаются outputs модулей Villager Nations, API и core; игровые API и доменные типы будут добавляться на следующих этапах. Зависимость Guard Villagers остаётся отдельной; не распространяйте её вместе с этим модом.

## Версии

Minecraft 1.20.1 · Forge 47.4.29 · Java 17 · официальные Mojang mappings 1.20.1 · Gradle 8.8.
