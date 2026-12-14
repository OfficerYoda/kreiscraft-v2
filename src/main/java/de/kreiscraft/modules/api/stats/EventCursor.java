package de.kreiscraft.modules.api.stats;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opaque keyset cursor of the activity feed: base64url of {@code at:seq} of the last row of a page.
 */
record EventCursor(long at, long seq) {

    private static final Pattern PAYLOAD = Pattern.compile("(\\d{1,18}):(\\d{1,18})");

    static String encode(long at, long seq) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((at + ":" + seq).getBytes(StandardCharsets.UTF_8));
    }

    /** Parses a cursor this server issued; empty for anything else. */
    static Optional<EventCursor> decode(String cursor) {
        try {
            String payload = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            Matcher matcher = PAYLOAD.matcher(payload);
            if (!matcher.matches()) {
                return Optional.empty();
            }
            return Optional.of(new EventCursor(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2))));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
