# API для аддонов · Add-on API

[Villager Nations](../README.md) · [English](#english)

## Русский

В основной сборке доступен экспериментальный API 0.9 для чтения данных поселений. Он предназначен для доверенного серверного кода. Вызывайте его в основном потоке сервера. Проверяйте версию через `api.version()`. Версия API и формат сохранения меняются независимо.

### Поиск поселения

Используйте UUID из [команды list](COMMANDS.md). Название служит для отображения. Этот пример возвращает пустой `Optional`, если реестр недоступен или поселение неизвестно.

```java
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.forge.VillagerNationsMod;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

final class VillageLookup {
    static Optional<SettlementView> find(MinecraftServer server, UUID id) {
        return VillagerNationsMod.api(server)
            .flatMap(api -> api.settlement(new SettlementId(id)));
    }
}
```

- `settlement(id)` возвращает одну запись. Поле `details()` может быть пустым у поселений из старых сохранений.
- `centeredIn(new ChunkKey("minecraft:overworld", x, z))` ищет центры поселений в чанке. Передавайте координаты чанка. Результат не определяет владение территорией.
- `snapshot()` возвращает полный снимок реестра. Для частых запросов по одному ID используйте `settlement(id)`.

Снимки неизменяемы и остаются доступны после остановки сервера. Для нового сеанса получите новый объект API. Не отправляйте игрокам весь реестр или координаты неизвестных им деревень.

### Население и земля

Используйте `npc(id)` для логического ID жителя, `representation(entityUuid)` для UUID текущей сущности, `members(settlementId)` для списка участников и `population(settlementId)` для счётчиков. При преобразовании UUID сущности может измениться. Для постоянных связей храните `NpcId`. `trackedFromFounding()` в `PopulationView` показывает, ведётся ли учёт с основания. При неполной переписи ноль известных жителей не доказывает гибель деревни.

В [сборке с территориями](INSTALLATION.md#выбор-сборки) API 0.5 добавляет `owner(chunkKey)` и `territory(settlementId)`. Первый запрос возвращает `Optional<TerritoryView>`, второй — неизменяемый список `ChunkKey` в порядке присоединения. Первый элемент — стартовый чанк территории, который может отличаться от `centerChunk()` и чанка генерации `start()`. До распределения земли, при ожидании участка или после освобождения список пуст. Обе операции обходятся без загрузки чанков. Реализациям интерфейса нужны оба новых метода.

API 0.7 добавляет формы `GUARD` и `IRON_GOLEM` в `NpcView.Form`. Проверьте исчерпывающие switch. В `PopulationView` доступны `guards()`, `loadedGuards()` и `golems()`. Стражники входят в `total()` и `members()`, големы учитываются отдельно. Число загруженных стражников не гарантирует готовность к бою.

API 0.6 добавляет обязательный метод `reputation(PlayerId, SettlementId)`. Результат `Optional<Standing>` пуст для неизвестного поселения. Для новой пары возвращается 0. У снимка доступны `reputation().points()`, `status()` и `status().tradingAllowed()`. Запрос не создаёт запись. После изменения настроек запросите новый снимок.

`loadedGuards()` считает загруженных стражников, включая занятых. Резерв не меняет перепись. В тестовой сборке оператор видит доступный остаток через `/vn events`. Публичный API не выдаёт состав отрядов и не запускает события.

### Дипломатия в API 0.8

Версия 0.8 добавляет три метода. Если вы реализуете интерфейс самостоятельно, обновите реализацию.

- `relation(first, second)` возвращает `Optional<DiplomaticRelationView>` с парой в порядке UUID, `status()` и `score()`. Без одного из центров результат пуст. Для незнакомых поселений возвращается `UNKNOWN` и 0. Повтор одного ID вызывает `IllegalArgumentException`.
- `allies(id)` возвращает неизменяемый список ID прямых действующих союзников.
- `personality(id)` возвращает `Optional<Personality>` с восемью целыми оценками от 0 до 100 для поселения с центром.

После остановки сервера запросы к старому экземпляру завершаются с `IllegalStateException`. Получите новый экземпляр для следующего сеанса. Для выбывшего центра список союзников пуст, отношение с другим известным центром возвращает `UNKNOWN`.

Знакомство деревень не означает, что игрок их обнаружил. Не пересылайте ему скрытые связи или сведения об участниках.

### Государства в API 0.9

Версия 0.9 добавляет три метода. Существующие реализации интерфейса 0.8 могут наследовать их пустые ответы.

- `faction(FactionId)` и `factionOf(SettlementId)` возвращают `Optional<FactionSnapshot>`. Снимок активного государства содержит `membership()` с ID, столицей и неизменяемым составом, название, RGB, тик основания, сумму населения и число чанков. После распада запрос по прежнему ID пуст.
- `foreignRelation(a, b)` принимает два ID поселений. Результат `Optional<ForeignRelation>` описывает общую позицию их политических сторон. Поле `PoliticalSide.faction()` различает государство и независимую деревню. Для одной стороны или отсутствующего центра ответ пуст. Без известной связи статус равен `UNKNOWN`. Для прямого договора самих деревень используйте `relation(a, b)`.

Изменение реестра через публичный API пока не поддерживается.

## English

[Villager Nations](../README_EN.md) · [Русский](#русский)

The main build provides experimental API 0.9 for read-only access to settlements from trusted server code. Call it on the server thread. Use `api.version()` to check the contract version. API and save format versions are independent.

### Looking up a settlement

Use the UUID from the [list command](COMMANDS.md#english). Names are for display. This example returns an empty `Optional` if the registry is unavailable or the ID is unknown.

```java
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.forge.VillagerNationsMod;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

final class VillageLookup {
    static Optional<SettlementView> find(MinecraftServer server, UUID id) {
        return VillagerNationsMod.api(server)
            .flatMap(api -> api.settlement(new SettlementId(id)));
    }
}
```

- `settlement(id)` returns one record. Its `details()` may be empty for settlements from older saves.
- `centeredIn(new ChunkKey("minecraft:overworld", x, z))` finds settlements whose centers lie in the given chunk. Use chunk coordinates. The result doesn't establish land ownership.
- `snapshot()` returns the full registry. For repeated lookups of one ID, use `settlement(id)`.

Snapshots are immutable and can outlive the server. Obtain a fresh API instance for each new session. Keep the full registry and undiscovered village coordinates private on the server.

### Residents and land

Use `npc(id)` for a villager's logical ID, `representation(entityUuid)` for the current entity UUID, `members(settlementId)` for member IDs, and `population(settlementId)` for counts. Entity UUIDs can change during conversion. Store `NpcId` for lasting references. Check `PopulationView.trackedFromFounding()` for census coverage. Zero known residents in a partial census doesn't prove that a settlement is gone.

The [territory build](INSTALLATION.md#choosing-a-build) adds two methods in API 0.5. Implement both if you provide your own implementation. `owner(chunkKey)` returns an `Optional<TerritoryView>`. `territory(settlementId)` returns an immutable list of `ChunkKey` values in acquisition order. The first entry is the territorial starting chunk. It may differ from both `centerChunk()` and the structure origin `start()`. The list is empty before allocation, while waiting for land or after release. Neither query loads chunks.

API 0.7 adds `GUARD` and `IRON_GOLEM` to `NpcView.Form`. Review exhaustive switches. `PopulationView` provides `guards()`, `loadedGuards()` and `golems()`. Guards count toward `total()` and `members()`. Golems are counted separately. Loaded guards may be unavailable for combat.

API 0.6 requires `reputation(PlayerId, SettlementId)`. It returns an empty `Optional<Standing>` for an unknown settlement and zero points for a new pair. Read `reputation().points()`, `status()` and `status().tradingAllowed()` on the snapshot. Queries create no entries. Request a fresh snapshot after settings change.

`loadedGuards()` includes assigned guards. Reservations leave the census unchanged. In the test build an operator can check availability with `/vn events`. The public API neither lists group members nor starts events.

### Diplomacy in API 0.8

Version 0.8 adds three methods. Update any custom implementations of the interface.

- `relation(first, second)` returns an `Optional<DiplomaticRelationView>` with a UUID-ordered pair, `status()` and `score()`. A missing center yields an empty result. Strangers return `UNKNOWN` and 0. Passing the same ID twice throws `IllegalArgumentException`.
- `allies(id)` returns an immutable list of current direct ally IDs.
- `personality(id)` returns an `Optional<Personality>` with eight integer traits from 0 to 100 for a settlement with a center.

After shutdown, queries on the old instance throw `IllegalStateException`. Obtain a fresh instance for the next server session. A retired center has no active allies and its relation to another known center returns `UNKNOWN`.

Villages can meet before a player discovers them. Keep undiscovered ties and participants private.

### Factions in API 0.9

Version 0.9 adds three default methods. Existing implementations of the 0.8 interface may inherit their empty results.

- `faction(FactionId)` and `factionOf(SettlementId)` return an `Optional<FactionSnapshot>`. An active faction snapshot includes `membership()` with the ID, capital and immutable membership set, plus name, RGB, founding tick, total population and chunk count. A dissolved faction's ID yields an empty result.
- `foreignRelation(a, b)` takes two settlement IDs. Its `Optional<ForeignRelation>` describes the shared position of their political representatives. `PoliticalSide.faction()` distinguishes a faction from an independent village. The result is empty for a single side or missing center. The status is `UNKNOWN` when no relationship is known. Use `relation(a, b)` for the villages' own treaty.

The public API doesn't support registry changes yet.
