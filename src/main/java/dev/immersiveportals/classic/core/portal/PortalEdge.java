package dev.immersiveportals.classic.core.portal;

import java.util.Locale;

public enum PortalEdge {

    AUTO(0),
    OFF(1),
    OUTLINE(2),
    EMBER(3);

    private static final int SHIFT = 13;
    public static final int MASK = 3 << SHIFT;
    private static final PortalEdge[] STYLES = values();
    private final int code;

    private PortalEdge(int code) {
        this.code = code;
    }

    public int apply(int flags) {
        return flags & ~MASK | code << SHIFT;
    }

    public static PortalEdge of(int flags) {
        return STYLES[(flags & MASK) >>> SHIFT];
    }

    public PortalEdge resolve(PortalEdge preference) {
        if (preference == OFF) return OFF;
        if (this != AUTO) return this;
        return preference == AUTO ? OFF : preference;
    }

    public PortalEdge next() {
        return STYLES[(code + 1) % STYLES.length];
    }

    public String key() {
        return "edge." + name().toLowerCase(Locale.ROOT);
    }
}
