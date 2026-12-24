package dev.immersiveportals.classic.api;

import java.util.Objects;
import java.util.regex.Pattern;

import dev.immersiveportals.classic.core.portal.GroupRole;

public record PortalAttachment(String provider, int sourceId, int targetId) {

    public static final int MAX_NAME = 64;
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9._:/-]+");

    public PortalAttachment {
        Objects.requireNonNull(provider, "provider");
        if (provider.length() > MAX_NAME || !NAME.matcher(provider)
            .matches()) {
            throw new IllegalArgumentException("Invalid portal provider");
        }
    }

    public int endpoint(GroupRole role) {
        return switch (role) {
            case PRIMARY, BACKFACE -> sourceId;
            case REVERSE, REVERSE_BACKFACE -> targetId;
        };
    }
}
