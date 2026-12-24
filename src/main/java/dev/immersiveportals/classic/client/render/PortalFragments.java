package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.EffectRenderer;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.particle.EntityLargeExplodeFX;
import net.minecraft.client.particle.EntityPickupFX;
import net.minecraft.client.particle.EntitySmokeFX;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;

import org.lwjgl.opengl.GL11;

import codechicken.multipart.BlockMultipart;
import codechicken.multipart.TMultiPart;
import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.SceneLights;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.MultipartHits;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.mixins.early.AccessorPortalEffects;
import dev.immersiveportals.classic.net.BlockEffectMessage.Effect;
import dev.immersiveportals.classic.net.BlockEffectMessage.Kind;
import dev.immersiveportals.classic.portal.BlockBounds;
import dev.immersiveportals.classic.portal.PortalRay;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;

public class PortalFragments {

    private static final int LIMIT = 1024;
    private static final ResourceLocation PARTICLES = new ResourceLocation("textures/particle/particles.png");
    private static final List<Layer> LAYERS = List.of(new Layer(), new Layer(), new Layer(), new Layer());
    private static final Set<Class<?>> WARNED = new HashSet<>();

    private static final ArrayDeque<Arrival> ARRIVALS = new ArrayDeque<>();
    private static final ArrayDeque<Departure> DEPARTURES = new ArrayDeque<>();
    private static final int DEPARTURE_LIMIT = 384;
    private static final int[] DEPARTURE_ORDER = { 1, 2, 3, 0 };
    private static final int RESUME_TICKS = 6;
    private static int tick;

    private PortalFragments() {}

    private record Arrival(int layer, Fragment fragment) {}

    private record Departure(int layer, int dimension, int destination, int started, EntityFX particle) {}

    private record Fragment(int source, EntityFX particle) {

        private int dimension() {
            return particle.worldObj.provider.dimensionId;
        }

        private boolean advance(Minecraft mc) {
            if (particle.isDead || particle.worldObj == null) return false;
            int dimension = dimension();
            if (mc.thePlayer.dimension != source && mc.thePlayer.dimension != dimension
                && !PortalHandoff.showActors(dimension)) return false;
            try {
                var world = ClientPortals.terrain()
                    .loadedWorld(
                        mc,
                        dimension,
                        MathHelper.floor_double(particle.posX),
                        MathHelper.floor_double(particle.posY),
                        MathHelper.floor_double(particle.posZ));
                if (world == null) {
                    if (DEPARTURES.size() < DEPARTURE_LIMIT && PortalHandoff.showActors(dimension)) {
                        int layer = particle.getFXLayer();
                        if (layer >= 0 && layer < LAYERS.size())
                            DEPARTURES.addLast(new Departure(layer, dimension, mc.thePlayer.dimension, tick, particle));
                    }
                    return false;
                }
                if (world != particle.worldObj && (world == mc.theWorld || PortalHandoff.showActors(dimension))) {
                    particle.setWorld(world);
                    particle.dimension = dimension;
                } else if (world != particle.worldObj) return false;
                double x = particle.posX, y = particle.posY, z = particle.posZ;
                if (particle.worldObj instanceof RemoteBlocks) SceneEffects.nativeEffect(world, particle::onUpdate);
                else particle.onUpdate();
                if (particle.isDead) return false;
                ParticleTransit.move(particle, dimension, x, y, z);
                // The native renderer has already ticked. Rejoin it after this particle's final scene update.
                if (particle.worldObj == mc.theWorld) {
                    mc.effectRenderer.addEffect(particle);
                    return false;
                }
                return true;
            } catch (RuntimeException | LinkageError failure) {
                warn(particle.getClass(), failure);
                return false;
            }
        }
    }

    /**
     * Keep one FIFO limit across worlds. Empty views can skip all fragments in constant time.
     */
    private static class Layer {

        private final ArrayDeque<Fragment> queue = new ArrayDeque<>();
        private final Int2IntOpenHashMap counts = new Int2IntOpenHashMap(4);

        private void add(Fragment fragment) {
            if (queue.size() >= LIMIT) {
                int removed = queue.removeFirst()
                    .dimension();
                if (counts.addTo(removed, -1) == 1) counts.remove(removed);
            }
            queue.addLast(fragment);
            counts.addTo(fragment.dimension(), 1);
        }

        private void tick(Minecraft client) {
            if (queue.isEmpty()) return;
            counts.clear();
            queue.removeIf(fragment -> {
                if (!fragment.advance(client)) return true;
                /*
                 * A surviving particle may have crossed one or more openings during its native update.
                 */
                counts.addTo(fragment.dimension(), 1);
                return false;
            });
        }

        private void clear() {
            queue.clear();
            counts.clear();
        }
    }

    private static class Sink extends EffectRenderer {

        private static WeakReference<Sink> cached;
        private static Sink active;
        private Effect effect;
        private int emitted;

        private Sink(Minecraft client, World world) {
            super(world, client.getTextureManager());
        }

        private static Sink acquire(Minecraft client, World world, Effect effect) {
            var sink = cached == null ? null : cached.get();
            if (sink == null || sink.worldObj != world || sink.effect != null) {
                sink = new Sink(client, world);
                cached = new WeakReference<>(sink);
            }
            sink.effect = effect;
            sink.emitted = 0;
            return sink;
        }

        private static boolean capture(EntityFX particle) {
            if (active == null || particle.worldObj != active.worldObj || SceneEffects.target() != active.worldObj)
                return false;
            /*
             * Some block hooks publish through Minecraft.effectRenderer instead of the supplied renderer.
             */
            active.addEffect(particle);
            return true;
        }

        @Override
        public void addEffect(EntityFX particle) {
            if (effect == null || particle == null
                || particle.worldObj != worldObj
                || particle.isDead
                || emitted >= LIMIT) return;
            int layer = particle.getFXLayer();
            if (layer < 0 || layer >= LAYERS.size()) return;
            particle.dimension = effect.dimension();
            if (worldObj == Minecraft.getMinecraft().theWorld)
                Minecraft.getMinecraft().effectRenderer.addEffect(particle);
            else LAYERS.get(layer)
                .add(new Fragment(effect.source(), particle));
            emitted++;
        }

        private void spawn(Block block) {
            if (effect.contact() != null && effect.sound() != null) {
                var context = PortalTargets.target(false);
                if (context != null && context.world() == worldObj && matches(context.hit())) {
                    PortalTargets.invoke(context, () -> {
                        spawnBlock(block);
                        return null;
                    });
                    return;
                }
            }
            spawnBlock(block);
        }

        private void spawnBlock(Block block) {
            int x = effect.x(), y = effect.y(), z = effect.z();
            switch (effect.kind()) {
                case BREAK -> {
                    if (effect.contact() != null && Mods.multipart() && destroyComponent(block)) return;
                    addBlockDestroyEffects(x, y, z, block, effect.metadata());
                }
                case HIT, CHIP -> {
                    if (worldObj.getBlock(x, y, z) != block || worldObj.getBlockMetadata(x, y, z) != effect.metadata())
                        return;
                    block.setBlockBoundsBasedOnState(worldObj, x, y, z);
                    var hit = target(block);
                    if (hit == null) return;
                    addBlockHitEffects(x, y, z, hit);
                }
                case EXTINGUISH -> {
                    for (int i = 0; i < 8; i++) {
                        addEffect(
                            new EntitySmokeFX(
                                worldObj,
                                x + worldObj.rand.nextDouble(),
                                y + .25,
                                z + worldObj.rand.nextDouble(),
                                0,
                                .04,
                                0));
                    }
                }
                default -> {}
            }
        }

        private MovingObjectPosition target(Block block) {
            var contact = effect.contact();
            var point = effect.impact();
            if (contact == null || contact.direction() == null) {
                var hit = new MovingObjectPosition(
                    effect.x(),
                    effect.y(),
                    effect.z(),
                    effect.side(),
                    PortalRay.vector(point));
                if (contact != null) hit.subHit = contact.part();
                return hit;
            }
            /*
             * Only retrace the selected block. The direction is local to the destination and contains no entrance.
             */
            var direction = contact.direction();
            var hit = block.collisionRayTrace(
                worldObj,
                effect.x(),
                effect.y(),
                effect.z(),
                PortalRay.vector(point.addScaled(direction, -1.0 / 32)),
                PortalRay.vector(point.addScaled(direction, 2)));
            return matches(hit) ? hit : null;
        }

        private boolean matches(MovingObjectPosition hit) {
            return hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                && hit.blockX == effect.x()
                && hit.blockY == effect.y()
                && hit.blockZ == effect.z()
                && hit.sideHit == effect.side()
                && hit.hitVec != null
                && PortalRay.part(hit) == effect.contact()
                    .part()
                && PortalRay.point(hit.hitVec)
                    .distanceSquaredTo(effect.impact()) < 1e-6;
        }

        @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
        private boolean destroyComponent(Block block) {
            if (!(block instanceof BlockMultipart)) return false;
            int x = effect.x(), y = effect.y(), z = effect.z();
            if (worldObj.getBlock(x, y, z) != block || worldObj.getBlockMetadata(x, y, z) != effect.metadata())
                return true;
            var hit = target(block);
            if (hit != null
                && MultipartHits.component(worldObj.getTileEntity(x, y, z), hit) instanceof TMultiPart part) {
                /*
                 * FMP normally invokes this callback from client-side removal. Never replay a world edit.
                 */
                part.addDestroyEffects(
                    BlockMultipart.reduceMOP(hit)
                        ._2(),
                    this);
            }
            return true;
        }

    }

    private static void warn(Class<?> type, Throwable failure) {
        if (WARNED.add(type)) ImmersivePortals.LOG.warn("Unable to use native portal particles from {}", type, failure);
    }

    public static int emit(Minecraft client, World world, Effect effect, Block block) {
        if (!client.func_152345_ab() || client.gameSettings.particleSetting >= 2 && effect.kind() == Kind.EXTINGUISH)
            return 0;
        var outer = Sink.active;
        var sink = Sink.acquire(client, world, effect);
        Sink.active = sink;
        try (var previous = new BlockBounds(block); var access = PortalRenderAccess.enter(world)) {
            SceneEffects.nativeEffect(world, () -> sink.spawn(block));
        } catch (RuntimeException | LinkageError failure) {
            warn(block.getClass(), failure);
        } finally {
            Sink.active = outer;
            sink.effect = null;
        }
        return sink.emitted;
    }

    public static boolean has(int dimension) {
        for (var layer : LAYERS) if (layer.counts.containsKey(dimension)) return true;
        var mc = Minecraft.getMinecraft();
        if (mc != null && mc.theWorld != null
            && mc.theWorld.provider.dimensionId == dimension
            && mc.effectRenderer instanceof AccessorPortalEffects effects) {
            for (var list : effects.ipclassic$fxLayers()) {
                if (list != null && !list.isEmpty()) return true;
            }
        }
        return false;
    }

    /** Detach an updated particle from the native list without killing it or ticking it again this frame. */
    public static boolean teleportLocalParticle(EntityFX particle, int dimension, double px, double py, double pz) {
        if (particle == null || !ParticleTransit.move(particle, dimension, px, py, pz)) return false;
        return acceptRemote(particle);
    }

    public static boolean acceptRemote(EntityFX particle) {
        if (particle == null || !(particle.worldObj instanceof RemoteBlocks)) return false;
        if (Sink.capture(particle)) return true;
        var client = Minecraft.getMinecraft();
        if (client.thePlayer == null || particle.isDead) return true;
        int layer = particle.getFXLayer();
        if (layer >= 0 && layer < LAYERS.size()) {
            if (ARRIVALS.size() >= LIMIT) ARRIVALS.removeFirst();
            ARRIVALS.addLast(new Arrival(layer, new Fragment(client.thePlayer.dimension, particle)));
        }
        return true;
    }

    /*
     * Preserve nearby effects only for the matching seamless respawn, before vanilla clears the source lists.
     */
    public static void depart(EffectRenderer renderer, World source, World next) {
        if (source == null || next == null
            || source == next
            || !PortalHandoff.transferringView()
            || !PortalHandoff.awaitingPosition(next.provider.dimensionId)) return;
        var client = Minecraft.getMinecraft();
        var viewer = client.thePlayer;
        var pending = PortalHandoff.pendingFace();
        if (renderer != client.effectRenderer || viewer == null
            || pending == null
            || !(renderer instanceof AccessorPortalEffects effects)) return;
        var layers = effects.ipclassic$fxLayers();
        int dimension = source.provider.dimensionId;
        if (dimension == next.provider.dimensionId || layers == null) return;
        boolean any = false;
        for (var layer : layers) if (layer != null && !layer.isEmpty()) any = true;
        if (!any) return;
        var eye = new Vec3D(viewer.posX, viewer.posY, viewer.posZ);
        var nearby = ClientPortals.nearby(dimension, eye, 16);
        for (var face : nearby) {
            var portal = face.portal();
            if (!pending.equals(portal.id()) || !face.group()
                .twoWay() && !PortalCameraExit.holds(face)
                || !portal.hasFlag(PortalFlags.VISIBLE)
                || portal.hasFlag(PortalFlags.CLOSING)
                || !portal.targetDimension()
                    .equals(Integer.toString(next.provider.dimensionId)))
                continue;
            retain(layers, source, next.provider.dimensionId, eye);
            return;
        }
    }

    private static void retain(List<?>[] layers, World source, int destination, Vec3D eye) {
        int dimension = source.provider.dimensionId;
        var scene = ClientPortals.terrain()
            .blocks(dimension) instanceof RemoteBlocks remote ? remote : null;
        for (int i : DEPARTURE_ORDER) {
            if (i >= layers.length || layers[i] == null) continue;
            var layer = layers[i];
            var iterator = layer.listIterator(layer.size());
            int examined = 0;
            while (iterator.hasPrevious() && DEPARTURES.size() < DEPARTURE_LIMIT && examined++ < LIMIT) {
                if (!(iterator.previous() instanceof EntityFX fx) || fx.isDead
                    || fx.worldObj != source
                    || fx instanceof EntityPickupFX
                    || !(fx.getDistanceSq(eye.x(), eye.y(), eye.z()) <= 256)) continue;
                try {
                    /*
                     * Dormant effects neither tick nor draw until the first matching column has arrived.
                     */
                    fx.setWorld(scene);
                    fx.dimension = dimension;
                    DEPARTURES.addLast(new Departure(i, dimension, destination, tick, fx));
                } catch (RuntimeException | LinkageError failure) {
                    warn(fx.getClass(), failure);
                }
            }
        }
    }

    private static boolean resume(Minecraft client, Departure entry) {
        var fx = entry.particle();
        int dimension = entry.dimension();
        if (fx.isDead || tick - entry.started() > RESUME_TICKS
            || fx.dimension != dimension
            || client.thePlayer.dimension != entry.destination() && client.thePlayer.dimension != dimension)
            return true;
        try {
            var world = ClientPortals.terrain()
                .loadedWorld(
                    client,
                    dimension,
                    MathHelper.floor_double(fx.posX),
                    MathHelper.floor_double(fx.posY),
                    MathHelper.floor_double(fx.posZ));
            if (world == null) return tick - entry.started() >= RESUME_TICKS;
            fx.setWorld(world);
            fx.dimension = dimension;
            if (world == client.theWorld) client.effectRenderer.addEffect(fx);
            else LAYERS.get(entry.layer())
                .add(new Fragment(entry.destination(), fx));
        } catch (RuntimeException | LinkageError failure) {
            warn(fx.getClass(), failure);
        }
        return true;
    }

    public static int count() {
        int count = ARRIVALS.size() + DEPARTURES.size();
        for (var layer : LAYERS) count += layer.queue.size();
        return count;
    }

    public static void clear() {
        Sink.cached = null;
        ARRIVALS.clear();
        DEPARTURES.clear();
        tick = 0;
        for (var layer : LAYERS) layer.clear();
    }

    public static void tick(Minecraft client) {
        tick++;
        if (!DEPARTURES.isEmpty()) DEPARTURES.removeIf(entry -> resume(client, entry));
        for (var layer : LAYERS) layer.tick(client);
        while (!ARRIVALS.isEmpty()) {
            var arrival = ARRIVALS.removeFirst();
            LAYERS.get(arrival.layer())
                .add(arrival.fragment());
        }
    }

    private record Draw(PortalCamera camera, float partialTicks, Vec3D right, Vec3D up) {

        private boolean visible(EntityFX fx) {
            if (fx.isDead) return false;
            var eye = camera.eye();
            double x = fx.prevPosX + (fx.posX - fx.prevPosX) * partialTicks;
            double y = fx.prevPosY + (fx.posY - fx.prevPosY) * partialTicks;
            double z = fx.prevPosZ + (fx.posZ - fx.prevPosZ) * partialTicks;
            double dx = x - eye.x(), dy = y - eye.y(), dz = z - eye.z();
            double r = Math.max(1, Math.max(fx.width, fx.height));
            int limit = fx instanceof EntityLargeExplodeFX ? 96 : 64;
            return dx * dx + dy * dy + dz * dz <= limit * limit
                && camera.intersects(x - r, y - r, z - r, x + r, y + r, z + r);
        }

        private void begin(Minecraft client, int layer) {
            client.getTextureManager()
                .bindTexture(switch (layer) {
                case 1 -> TextureMap.locationBlocksTexture;
                case 2 -> TextureMap.locationItemsTexture;
                default -> PARTICLES;
                });
            var buffer = Tessellator.instance;
            var forward = camera.forward();
            buffer.startDrawingQuads();
            buffer.setNormal((float) -forward.x(), (float) -forward.y(), (float) -forward.z());
        }

        private boolean render(EntityFX fx, PortalTessellatorState state, boolean batched) {
            try (var pass = batched ? null : PortalRenderState.preservePass()) {
                var buffer = Tessellator.instance;
                int brightness = fx.getBrightnessForRender(partialTicks);
                if (fx.worldObj instanceof RemoteBlocks remote) {
                    int y = MathHelper
                        .floor_double(fx.posY - fx.yOffset + (fx.boundingBox.maxY - fx.boundingBox.minY) * .66);
                    brightness = SceneLights.apply(
                        remote,
                        MathHelper.floor_double(fx.posX),
                        y,
                        MathHelper.floor_double(fx.posZ),
                        brightness);
                }
                buffer.setBrightness(brightness);
                fx.renderParticle(
                    buffer,
                    partialTicks,
                    (float) right.x(),
                    (float) up.y(),
                    (float) right.z(),
                    (float) up.x(),
                    (float) up.z());
                return true;
            } catch (RuntimeException | LinkageError failure) {
                warn(fx.getClass(), failure);
                return false;
            } finally {
                if (!batched) {
                    state.restore();
                    state.prepare();
                }
            }
        }
    }

    public static void draw(Minecraft client, PortalCamera camera, int dimension, float partialTicks) {
        if (!has(dimension)) return;
        var forward = camera.forward();
        var right = camera.particleRight();
        var up = forward.cross(right)
            .normalized();
        double x = EntityFX.interpPosX, y = EntityFX.interpPosY, z = EntityFX.interpPosZ;
        float lx = OpenGlHelper.lastBrightnessX, ly = OpenGlHelper.lastBrightnessY;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_TEXTURE_BIT
                | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_POLYGON_BIT
                | GL11.GL_LIGHTING_BIT);
        try (var state = new PortalTessellatorState(Tessellator.instance)) {
            if (!state.prepare()) return;
            EntityFX.interpPosX = camera.eye()
                .x();
            EntityFX.interpPosY = camera.eye()
                .y();
            EntityFX.interpPosZ = camera.eye()
                .z();
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, 1F / 255);
            GL11.glColor4f(1, 1, 1, 1);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            if (PortalRenderer.cameraForeground(client)) PortalRenderer.blendForeground();
            else GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            List[] localLayers = client.theWorld != null && client.theWorld.provider.dimensionId == dimension
                && client.effectRenderer instanceof AccessorPortalEffects effects ? effects.ipclassic$fxLayers() : null;
            var draw = new Draw(camera, partialTicks, right, up);
            for (int i = 0; i < LAYERS.size(); i++) {
                var layer = LAYERS.get(i);
                List<?> local = localLayers != null && i < localLayers.length ? localLayers[i] : null;
                boolean remote = layer.counts.containsKey(dimension);
                if (!remote && (local == null || local.isEmpty())) continue;
                boolean batch = false;
                try {
                    if (remote) for (var entry : layer.queue) {
                        var fx = entry.particle();
                        if (entry.dimension() != dimension || !draw.visible(fx)) continue;
                        if (!batch && i != 3) {
                            draw.begin(client, i);
                            batch = true;
                        }
                        PortalShaders.particleBatch(fx, camera, batch);
                        if (!draw.render(fx, state, batch)) {
                            fx.setDead();
                            state.restore();
                            state.prepare();
                            batch = false;
                        } else if (batch) batch = state.drawing();
                    }
                    if (local == null) continue;
                    // Some modded renderers append child effects while drawing.
                    for (int j = 0, size = local.size(); j < size && j < local.size(); j++) {
                        if (!(local.get(j) instanceof EntityFX fx) || fx.worldObj != client.theWorld
                            || !draw.visible(fx)) continue;
                        if (!batch && i != 3) {
                            draw.begin(client, i);
                            batch = true;
                        }
                        PortalShaders.particleBatch(fx, camera, batch);
                        if (!draw.render(fx, state, batch)) {
                            // A remote draw must never kill a particle owned by the native effect renderer.
                            state.restore();
                            state.prepare();
                            batch = false;
                        } else if (batch) batch = state.drawing();
                    }
                } finally {
                    if (batch && state.drawing()) Tessellator.instance.draw();
                }
            }
        } finally {
            EntityFX.interpPosX = x;
            EntityFX.interpPosY = y;
            EntityFX.interpPosZ = z;
            GL11.glPopAttrib();
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lx, ly);
        }
    }
}
