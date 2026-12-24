package dev.immersiveportals.classic.api;

import cpw.mods.fml.common.eventhandler.Event;

public class PortalChangeEvent extends Event {

    public final PortalRegistry registry;
    public final PortalGroup previous;
    public final PortalGroup current;

    public PortalChangeEvent(PortalRegistry registry, PortalGroup previous, PortalGroup current) {
        this.registry = registry;
        this.previous = previous;
        this.current = current;
    }
}
