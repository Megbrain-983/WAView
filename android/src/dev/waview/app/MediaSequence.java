package dev.waview.app;

import android.os.Bundle;

/** The gallery filters or conversation query that supplied the opened attachment. */
final class MediaSequence {
    final MessageStore.AttachmentType type;
    final MessageStore.Availability availability;
    final String source, app, key, fallback, search;

    private MediaSequence(MessageStore.AttachmentType type, MessageStore.Availability availability,
                          String source, String app, String key, String fallback, String search) {
        this.type = type;
        this.availability = availability;
        this.source = source;
        this.app = app;
        this.key = key;
        this.fallback = fallback;
        this.search = search;
    }

    static MediaSequence gallery(MessageStore.AttachmentType type, MessageStore.Availability availability) {
        return new MediaSequence(type, availability, null, null, null, null, "");
    }

    static MediaSequence history(String source, String app, String key, String fallback, String search) {
        return new MediaSequence(null, null, source, app, key, fallback, search.trim());
    }

    Bundle bundle() {
        Bundle data = new Bundle();
        if (type != null) {
            data.putString("type", type.name());
            data.putString("availability", availability.name());
        } else {
            data.putString("source", source);
            data.putString("app", app);
            data.putString("key", key);
            data.putString("fallback", fallback);
            data.putString("search", search);
        }
        return data;
    }

    static MediaSequence from(Bundle data) {
        if (data == null) return null;
        String type = data.getString("type");
        if (type != null) {
            return gallery(MessageStore.AttachmentType.valueOf(type),
                    MessageStore.Availability.valueOf(data.getString("availability")));
        }
        return history(data.getString("source"), data.getString("app"), data.getString("key"),
                data.getString("fallback"), data.getString("search", ""));
    }
}
