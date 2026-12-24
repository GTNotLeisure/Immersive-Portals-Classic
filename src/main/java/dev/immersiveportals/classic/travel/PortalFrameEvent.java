package dev.immersiveportals.classic.travel;

import java.util.List;

import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.eventhandler.Cancelable;
import cpw.mods.fml.common.eventhandler.Event;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.travel.NetherFrame.Cell;

@Cancelable
public class PortalFrameEvent extends Event {

    public final WorldServer source;
    public final WorldServer destination;
    public final PortalGroup group;
    public final List<Cell> additions;

    public PortalFrameEvent(WorldServer source, WorldServer destination, PortalGroup group, List<Cell> additions) {
        this.source = source;
        this.destination = destination;
        this.group = group;
        this.additions = List.copyOf(additions);
    }
}
