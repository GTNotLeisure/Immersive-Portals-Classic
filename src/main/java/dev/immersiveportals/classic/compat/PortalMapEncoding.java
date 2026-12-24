package dev.immersiveportals.classic.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.google.gson.Gson;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.compat.PortalMapSettings.Checked;
import journeymap.client.JourneymapClient;
import journeymap.client.properties.CoreProperties;
import journeymap.client.properties.MiniMapProperties;
import journeymap.client.properties.PropertiesBase;

public class PortalMapEncoding {

    private static final int DOCUMENTS = 6;
    private static final PortalMapEncoding[] READY = new PortalMapEncoding[DOCUMENTS];
    private static int next;
    private static int lastTick = Integer.MIN_VALUE;

    private final Checked owner;
    private final Gson codec;
    private final String json;
    private final Value[] values;

    private record Value(Object source, Object expected) {}

    private PortalMapEncoding(Checked owner, Gson codec, String json, Value[] values) {
        this.owner = owner;
        this.codec = codec;
        this.json = json;
        this.values = values;
    }

    /**
     * Prepare one JourneyMap settings document per approach tick. The native save supplies its header and file.
     */
    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    protected static void prepare(int tick) {
        if (next >= DOCUMENTS || lastTick == tick) return;
        lastTick = tick;
        int slot = next++;
        var previous = READY[slot];
        READY[slot] = null;
        try {
            PropertiesBase settings = switch (slot) {
                case 0 -> JourneymapClient.getCoreProperties();
                case 1 -> JourneymapClient.getMiniMapProperties1();
                case 2 -> JourneymapClient.getMiniMapProperties2();
                case 3 -> JourneymapClient.getFullMapProperties();
                case 4 -> JourneymapClient.getWaypointProperties();
                default -> JourneymapClient.getWebMapProperties();
            };
            if (!(settings instanceof Checked checked) || !settings.isCurrent()) return;
            var reader = checked.ipclassic$serializationCodec();
            if (reader == null) return;
            if (previous != null && previous.owner == checked
                && previous.codec == reader
                && previous.current(settings)) {
                READY[slot] = previous;
                return;
            }
            var fields = new ArrayList<Value>();
            for (Class<?> type = settings.getClass(); type != Object.class; type = type.getSuperclass()) {
                var declarations = PortalMapSettings.declared(type);
                if (declarations == null) return;
                for (var field : declarations) {
                    int flags = field.getModifiers();
                    if (Modifier.isStatic(flags) || Modifier.isTransient(flags) || field.isSynthetic()) continue;
                    var source = bind(settings, field);
                    var value = read(settings, source, reader);
                    if (value == null) return;
                    fields.add(new Value(source, value));
                }
            }
            String json = reader.toJson(settings);
            if (json == null || json.length() > 65536) return;
            var encoding = new PortalMapEncoding(checked, reader, json, fields.toArray(Value[]::new));
            if (encoding.current(settings)) READY[slot] = encoding;
        } catch (IllegalAccessException | RuntimeException | LinkageError ignored) {
            /*
             * A missing adapter or a changed field layout leaves all serialization to the original save.
             */
        }
    }

    /*
     * Bind final atomic holders once per settings object. Keep native accessors for the other supported fields.
     */
    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    private static Object bind(PropertiesBase settings, Field field) throws IllegalAccessException {
        var owner = field.getDeclaringClass();
        if (owner == PropertiesBase.class || owner == MiniMapProperties.class && field.getName()
            .equals("active")) return field;
        if (!Modifier.isPublic(field.getModifiers()) || !Modifier.isFinal(field.getModifiers())) return null;
        if (owner == CoreProperties.class && field.getName()
            .equals("gridSpecs")) return field;
        var source = field.get(settings);
        if (source == null) return null;
        var type = source.getClass();
        return type == AtomicBoolean.class || type == AtomicInteger.class || type == AtomicReference.class ? source
            : null;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    private static Object read(PropertiesBase settings, Object source, Gson codec) {
        if (source instanceof AtomicBoolean flag) return flag.get();
        if (source instanceof AtomicInteger number) return number.get();
        if (source instanceof AtomicReference<?>reference) {
            var item = reference.get();
            return item instanceof String || item instanceof Enum<?> ? item : null;
        }
        if (!(source instanceof Field field)) return null;
        if (field.getDeclaringClass() == PropertiesBase.class) return switch (field.getName()) {
            case "disabled" -> settings.isDisabled();
            case "configVersion" -> settings.isCurrent() ? Boolean.TRUE : null;
            default -> null;
        };
        if (field.getDeclaringClass() == MiniMapProperties.class) return ((MiniMapProperties) settings).isActive();
        return codec.toJson(((CoreProperties) settings).gridSpecs);
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    private boolean current(PropertiesBase settings) {
        for (var entry : values) {
            if (!entry.expected.equals(read(settings, entry.source, codec))) return false;
        }
        return true;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static String text(Checked owner, Gson codec) {
        if (!PortalMapTiles.active() || !(owner instanceof PropertiesBase settings)) return null;
        for (int i = 0; i < READY.length; i++) {
            var encoded = READY[i];
            if (encoded == null || encoded.owner != owner || encoded.codec != codec) continue;
            try {
                if (encoded.current(settings)) return encoded.json;
            } catch (RuntimeException | LinkageError ignored) {
                /*
                 * A failed comparison also invalidates the document for a later layout save.
                 */
            }
            READY[i] = null;
            break;
        }
        return null;
    }

    protected static void revisit() {
        next = 0;
        lastTick = Integer.MIN_VALUE;
    }

    protected static void clear() {
        Arrays.fill(READY, null);
        revisit();
    }
}
