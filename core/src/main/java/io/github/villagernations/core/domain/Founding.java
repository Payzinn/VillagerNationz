package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.NpcView;
import java.util.Optional;

/** One continuously observed bell. Missing ticks never count as evidence. */
public final class Founding {
    public static final long REQUIRED_TICKS = 3L * 24000;
    private long since = -1;
    private long last = -1;

    public boolean observe(long now, int free, int beds, boolean bell, boolean overlap) {
        if (!VillageSite.suitable(free, beds, bell, overlap)) {
            since = last = -1;
            return false;
        }
        if (since < 0 || now < last || now - last > 1) since = now;
        last = now;
        return now - since >= REQUIRED_TICKS;
    }

    public static boolean free(Optional<NpcView> row) {
        return row.isPresent() && row.get().presence() == NpcView.Presence.LOADED
            && row.get().form() == NpcView.Form.VILLAGER && row.get().settlement().isEmpty();
    }
}
