package dev.immersiveportals.classic.travel;

import net.minecraft.entity.Entity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.EntityEvent;

import cpw.mods.fml.common.eventhandler.Cancelable;
import dev.immersiveportals.classic.api.PortalFace;

public abstract class PortalTravelEvent extends EntityEvent {

    public final PortalFace face;
    public final WorldServer source;
    public final WorldServer destination;
    public final PortalMotion arrival;

    protected PortalTravelEvent(Entity entity, PortalFace face, WorldServer source, WorldServer destination,
        PortalMotion arrival) {
        super(entity);
        this.face = face;
        this.source = source;
        this.destination = destination;
        this.arrival = arrival;
    }

    @Cancelable
    public static class Pre extends PortalTravelEvent {

        public Pre(Entity entity, PortalFace face, WorldServer source, WorldServer destination, PortalMotion arrival) {
            super(entity, face, source, destination, arrival);
        }
    }

    public static class Post extends PortalTravelEvent {

        public Post(Entity entity, PortalFace face, WorldServer source, WorldServer destination, PortalMotion arrival) {
            super(entity, face, source, destination, arrival);
        }
    }
}
