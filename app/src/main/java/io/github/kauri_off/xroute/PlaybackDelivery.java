package io.github.kauri_off.xroute;

import android.location.Location;
import io.github.kauri_off.xroute.PlaybackSource.DeliveryFix;

final class PlaybackDelivery {
    private DeliveryFix lastAccepted;

    Location accept(Location original, DeliveryFix replacement) {
        if (replacement == null) return original;
        if (replacement.location() != original) lastAccepted = replacement;
        return replacement.location();
    }

    void confirm(PlaybackSource source) {
        if (lastAccepted != null) source.delivered(lastAccepted);
    }
}
