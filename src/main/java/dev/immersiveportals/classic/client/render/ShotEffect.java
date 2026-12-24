package dev.immersiveportals.classic.client.render;

import java.util.UUID;

import net.minecraft.client.Minecraft;

import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.frameless.DoorEffect.Event;
import dev.immersiveportals.classic.frameless.DoorEffect.Phase;
import dev.immersiveportals.classic.frameless.DoorSite;

public class ShotEffect {

    private final Event shot;
    private final Vec3D from;
    private final double start;
    private final double impact;
    private final boolean second;
    private final Frame3D contact;
    private Frame3D target;
    private double settle;
    private double glide;
    private double failed = -1;
    private boolean struck;

    public ShotEffect(Event shot, Vec3D from, double start) {
        this.shot = shot;
        this.from = from;
        this.start = start + shot.flight()
            .delay() * .05;
        impact = this.start + shot.flight()
            .duration() * .05;
        second = shot.phase() == Phase.SECOND;
        var normal = DoorSite.axis(
            shot.site()
                .face());
        var up = DoorSite.axis(
            shot.site()
                .up());
        var point = shot.flight()
            .impact()
            .addScaled(normal, .132);
        contact = new Frame3D(point, up.cross(normal), up);
    }

    public int dimension() {
        return shot.site()
            .dimension();
    }

    public boolean expired(double now) {
        return now > impact + (shot.flight()
            .terminal() ? 4.5 : .43);
    }

    public boolean pending(UUID id) {
        return shot.id()
            .equals(id) && target == null
            && failed < 0;
    }

    public boolean resolve(Event event, double now) {
        if (!shot.flight()
            .terminal()
            || event.site()
                .dimension() != dimension()
            || !pending(event.id())
            || second != (event.phase() == Phase.HIT_SECOND || event.phase() == Phase.MISS_SECOND)) return false;
        if (event.phase() == Phase.MISS_FIRST || event.phase() == Phase.MISS_SECOND) {
            failed = Math.max(impact, now);
        } else {
            target = event.site()
                .frame(event.settings(), event.centered());
            settle = Math.max(impact + .15, now);
            glide = Math.min(
                .30,
                .12 + .04 * contact.origin()
                    .distanceTo(target.origin()));
        }
        return true;
    }

    public double takeover(Event event) {
        Phase takeover = second ? Phase.OPEN : Phase.WAIT;
        if (target == null || !shot.id()
            .equals(event.id()) || event.phase() != takeover) return 0;
        return settle + glide;
    }

    public boolean draw(Minecraft client, WorldGuide guide, Vec3D eye, double now) {
        if (now < start) return true;
        if (now <= impact + .43) ProjectileEffect.trail(guide, eye, shot, from, now - start);
        if (!shot.flight()
            .terminal()) return now <= impact + .43;
        if (now < impact) return true;
        var hit = shot.flight()
            .impact();
        int seed = shot.id()
            .hashCode();
        if (!struck) {
            var sound = dimension() == client.thePlayer.dimension ? hit
                : SceneEffects.sound(client, dimension(), hit, 16);
            if (sound != null) client.theWorld
                .playSound(sound.x(), sound.y(), sound.z(), "random.orb", .40F, second ? 1.24F : 1.02F, false);
            struck = true;
        }
        if (now - impact < 1.6)
            ProjectileEffect.contact(guide, contact.movedTo(hit), seed, now - impact, second, false);
        if (target == null && failed < 0 && now - impact >= 1.5) failed = now;
        double age = now - impact;
        double approaching = PortalNoise.smooth(age / .15);
        var position = hit.lerp(contact.origin(), approaching);
        var pose = contact.movedTo(position);
        double size = 1 + .06 * Math.sin(age * 11);
        double depth = 1 - .25 * approaching, alpha = 1;
        if (failed >= 0) {
            double elapsed = now - failed;
            if (elapsed < .75) ProjectileEffect.contact(guide, contact, seed, elapsed, second, true);
            size += Math.min(1, elapsed / .25);
            alpha = 1 - PortalNoise.smooth(elapsed / .25);
            if (elapsed >= .75 && age >= 1.6) return false;
        } else if (target != null && now >= settle) {
            double t = PortalNoise.smooth((now - settle) / glide);
            var q = Quat.slerp(contact.orientation(), target.orientation(), t);
            pose = Frame3D.fromOrientation(position.lerp(target.origin(), t), q);
            double spread = PortalNoise.smooth((now - settle - glide) / .50);
            size += .90 * spread;
            depth *= 1 - .95 * spread;
            alpha = 1 - spread;
            if (spread >= 1 && age >= 1.6) return false;
        }
        if (alpha > .001) ProjectileEffect.landing(guide, pose, second, now - start, size, depth, alpha);
        return true;
    }
}
