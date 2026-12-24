package dev.immersiveportals.classic.compat;

import java.awt.AlphaComposite;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.RenderedImage;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import net.minecraft.world.storage.IThreadedFileIO;
import net.minecraft.world.storage.ThreadedFileIOBase;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;

public class PortalMapImages {

    private static final int CAPACITY = 32;
    private static final int CANDIDATE_LIMIT = CAPACITY / 2;
    private static final int MAX_BYTES = 1 << 20;
    private static final long STABLE_NANOS = 250_000_000L;
    private static final ThreadLocal<byte[]> COMPARE = ThreadLocal.withInitial(() -> new byte[16384]);
    private static final Map<BufferedImage, Region> REGIONS = new WeakHashMap<>();
    private static final Map<BufferedImage, Region> CANDIDATES = new WeakHashMap<>();
    private static final ArrayDeque<BufferedImage> SPARES = new ArrayDeque<>();
    private static final int RECENT_LIMIT = 18;
    private static final Map<Integer, Region> RECENT = new LinkedHashMap<>();
    private static final Map<BufferedImage, WeakReference<Region>> SAVED = new WeakHashMap<>();
    private static final ArrayDeque<WeakReference<Holder>> LOADED = new ArrayDeque<>();
    private static long revision;
    private static volatile long generation;
    private static volatile long deadline;
    private static volatile boolean imminent;
    private static volatile boolean collecting;
    private static final Object WRITES = new Object();
    private static final AtomicInteger QUEUED = new AtomicInteger();
    private static final ThreadLocal<Holder> READER = new ThreadLocal<>();
    private static final AtomicInteger READS = new AtomicInteger();
    private static final AtomicInteger COALESCED = new AtomicInteger();
    private static int copiesLeft;
    private static int writesLeft;
    private static boolean finalPass;
    private static volatile long round;
    private static volatile Thread writer;
    private static volatile Flush flush;
    private static volatile FlushStats latest;

    public record FlushStats(long nanos, long waitNanos, int queued, int holders, int prepared, int identical,
        int reused, int expired, int missing, int pending, int shared, int partial, int readOnly, int coalesced) {}

    private static class Flush {

        private final Thread owner = Thread.currentThread();
        private final long started = System.nanoTime();
        private final int queued = QUEUED.get();
        private final int readOnly = READS.getAndSet(0);
        private final int coalesced = COALESCED.getAndSet(0);
        private long waitNanos;
        private int holders;
        private int prepared;
        private int identical;
        private int reused;
        private int expired;
        private int missing;
        private int pending;
        private int shared;
        private int partial;

        private FlushStats stats() {
            return new FlushStats(
                System.nanoTime() - started,
                waitNanos,
                queued,
                holders,
                prepared,
                identical,
                reused,
                expired,
                missing,
                pending,
                shared,
                partial,
                readOnly,
                coalesced);
        }
    }

    private PortalMapImages() {}

    public interface Holder {

        boolean ipclassic$prime(boolean bound);

        default void ipclassic$save(Region expected) {}
    }

    /**
     * Only the next access to this holder on the importer thread can use the read lease.
     */
    public static boolean beginRead(Holder holder) {
        if (READER.get() != null) {
            endRead();
            return false;
        }
        READER.set(holder);
        return true;
    }

    public static void endRead() {
        READER.set(null);
    }

    public static boolean readOnly(Holder holder) {
        var expected = READER.get();
        if (expected == null) return false;
        endRead();
        if (expected != holder) return false;
        READS.incrementAndGet();
        return true;
    }

    private record Save(WeakReference<Holder> holder, WeakReference<Region> snapshot, long epoch)
        implements IThreadedFileIO {

        @Override
        public boolean writeNextIO() {
            var expected = snapshot.get();
            try {
                synchronized (WRITES) {
                    var current = holder.get();
                    if (current == null || expected == null || epoch != round || !active()) return false;
                    writer = Thread.currentThread();
                    try {
                        current.ipclassic$save(expected);
                    } finally {
                        writer = null;
                    }
                }
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.debug("JourneyMap will retry its dirty region during normal saving", failure);
            } finally {
                if (expected != null) expected.submitted = false;
                QUEUED.decrementAndGet();
            }
            return false;
        }
    }

    public static boolean saving() {
        return writer == Thread.currentThread();
    }

    /**
     * Resolve the statistics accumulator without starting a flush or waiting on the writer.
     */
    public static Class<?> flushType() {
        return Flush.class;
    }

    /*
     * Let the current holder finish writing before retiring the other disk requests.
     */
    public static void beforeFlush() {
        synchronized (WRITES) {
            round++;
        }
    }

    /*
     * Measure only the departing client's native flush.
     */
    public static boolean startFlush() {
        if (flush != null) return false;
        var current = new Flush();
        collecting = false;
        beforeFlush();
        current.waitNanos = System.nanoTime() - current.started;
        synchronized (PortalMapImages.class) {
            for (var holder : LOADED) {
                if (holder.get() != null) current.holders++;
            }
            current.prepared = REGIONS.size();
            for (var image : CANDIDATES.keySet()) {
                if (!REGIONS.containsKey(image)) current.prepared++;
            }
        }
        flush = current;
        return true;
    }

    private static Flush currentFlush() {
        var current = flush;
        return current != null && current.owner == Thread.currentThread() ? current : null;
    }

    public static boolean flushing() {
        return currentFlush() != null;
    }

    public static synchronized void endFlush() {
        var current = currentFlush();
        if (current == null) return;
        flush = null;
        CANDIDATES.clear();
        latest = current.stats();
    }

    public static FlushStats lastFlush() {
        return latest;
    }

    public static synchronized void observe(Holder holder) {
        if (LOADED.size() >= 2 * CAPACITY) LOADED.removeLast();
        LOADED.addFirst(new WeakReference<>(holder));
    }

    public static void approach(long now) {
        approach(now, true);
    }

    public static void approach(long now, boolean near) {
        primeHolders(now, near, false);
    }

    public static void departing() {
        primeHolders(System.nanoTime(), true, true);
    }

    private static void primeHolders(long now, boolean near, boolean departing) {
        Holder[] holders;
        int count = 0;
        synchronized (PortalMapImages.class) {
            if (deadline != 0 && deadline - now <= 0) reset();
            imminent = near;
            deadline = now + 3_000_000_000L;
            collecting = true;
            if (LOADED.isEmpty()) return;
            finalPass = departing;
            copiesLeft = departing ? CANDIDATE_LIMIT : 2;
            writesLeft = departing ? 0 : 2;
            holders = new Holder[LOADED.size()];
            for (var entries = LOADED.iterator(); entries.hasNext();) {
                var holder = entries.next()
                    .get();
                if (holder == null) entries.remove();
                else holders[count++] = holder;
            }
        }
        // A region loaded before the player approached the portal may never receive a new chunk update.
        // Try the displayed tiles first and never wait for the mapper's write lock.
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < count; i++) {
                holders[i].ipclassic$prime(pass == 0);
                if (copiesLeft == 0 && writesLeft == 0) return;
            }
        }
    }

    public static synchronized boolean prime(BufferedImage image) {
        if (image == null || !active() || REGIONS.size() >= CAPACITY || REGIONS.containsKey(image)) return false;
        var existing = saved(image);
        if (existing != null) {
            existing.updated = ++revision;
            REGIONS.put(image, existing);
            return false;
        }
        /*
         * Recheck the candidate at write time in case the painter changes it after preparation.
         */
        if (finalPass && retainCandidate(image)) return false;
        if (copiesLeft <= 0) return false;
        prepare(image);
        if (!REGIONS.containsKey(image)) return false;
        copiesLeft--;
        return true;
    }

    /*
     * Recheck shared pixels at departure without marking a painter's writable image clean.
     */
    public static synchronized boolean primeShared(BufferedImage image) {
        if (!imminent || !collecting || !active() || copiesLeft <= 0 || !comparable(image)) return false;
        if (retainCandidate(image) || CANDIDATES.size() >= CANDIDATE_LIMIT) return false;
        try {
            enqueue(image, CANDIDATES);
            copiesLeft--;
            return true;
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private static boolean retainCandidate(BufferedImage image) {
        var old = CANDIDATES.get(image);
        if (old == null) return false;
        if (!finalPass || old.png == null || old.matches(image)) return true;
        discard(CANDIDATES.remove(image));
        return false;
    }

    /*
     * Only new snapshots consume copy slots. Encoded regions use a separate IO budget.
     */
    public static synchronized boolean prime(BufferedImage image, Holder holder) {
        if (image == null || !active()) return false;
        var region = REGIONS.get(image);
        if (region == null) {
            if (prime(image)) return true;
            region = REGIONS.get(image);
            if (region == null) return false;
        }
        if (region.png == null || region.submitted
            || writesLeft <= 0
            || QUEUED.get() >= 4
            || System.nanoTime() - region.created < STABLE_NANOS) return false;
        region.submitted = true;
        QUEUED.incrementAndGet();
        try {
            ThreadedFileIOBase.threadedIOInstance
                .queueIO(new Save(new WeakReference<>(holder), new WeakReference<>(region), round));
            writesLeft--;
        } catch (RuntimeException | LinkageError failure) {
            region.submitted = false;
            QUEUED.decrementAndGet();
        }
        return false;
    }

    /*
     * Release the encoder slot after a successful close or byte match while retaining the saved texture.
     */
    public static synchronized void written(BufferedImage image) {
        if (image == null) return;
        remove(image);
        discard(CANDIDATES.remove(image));
    }

    public static synchronized boolean current(BufferedImage image, Region region) {
        return saving() && active() && REGIONS.get(image) == region;
    }

    public static synchronized void reset() {
        round++;
        collecting = false;
        deadline = 0;
        if (!REGIONS.isEmpty() || !CANDIDATES.isEmpty()) Encoder.POOL.getQueue()
            .clear();
        REGIONS.clear();
        CANDIDATES.clear();
        SPARES.clear();
    }

    public static void disconnect() {
        synchronized (PortalMapImages.class) {
            invalidate();
            LOADED.clear();
        }
        if (Mods.journeyMapMonitor()) PortalMapView.disconnect();
    }

    public static synchronized void invalidate() {
        generation++;
        READS.set(0);
        COALESCED.set(0);
        reset();
        RECENT.clear();
        SAVED.clear();
    }

    private static boolean active() {
        long until = deadline;
        return until != 0 && until - System.nanoTime() > 0
            && PortalConfig.prepareDimensions
            && PortalConfig.seamlessTravel;
    }

    /*
     * Revoke trust before exposing writable pixels and keep completed copies for exact comparison only.
     */
    public static synchronized void changing(BufferedImage image) {
        if (image == null) return;
        var saved = SAVED.remove(image);
        var prepared = REGIONS.remove(image);
        var previous = prepared != null && prepared.png != null ? prepared : null;
        if (previous == null && saved != null) previous = saved.get();
        /*
         * A second crossing can precede the first approach check in this dimension.
         */
        if (previous != null && active()
            && (collecting || previous.published && flush == null && PortalHandoff.changingDimension())
            && comparable(image)
            && (CANDIDATES.size() < CANDIDATE_LIMIT || CANDIDATES.containsKey(image))) {
            var old = CANDIDATES.put(image, previous);
            if (old != previous) discard(old);
            if (prepared == previous) return;
        }
        discard(prepared);
    }

    private static void remove(BufferedImage image) {
        discard(REGIONS.remove(image));
    }

    private static void discard(Region old) {
        if (old == null || old.published) return;
        if (old.png != null || Encoder.POOL.remove(old)) old.recycle();
    }

    private static boolean comparable(BufferedImage image) {
        return image != null && image.getClass() == BufferedImage.class
            && standardTile(image)
            && image.getRaster()
                .getParent() == null;
    }

    private static boolean standardTile(BufferedImage image) {
        return image.getType() == BufferedImage.TYPE_INT_ARGB && image.getWidth() == 512 && image.getHeight() == 512;
    }

    /*
     * Only tightly packed rasters expose the exact tile as one contiguous array.
     */
    private static int[] pixels(BufferedImage image) {
        if (!comparable(image)) return null;
        var raster = image.getRaster();
        if (raster.getSampleModelTranslateX() != 0 || raster.getSampleModelTranslateY() != 0
            || !(raster.getSampleModel() instanceof SinglePixelPackedSampleModel model)
            || model.getScanlineStride() != 512
            || !(raster.getDataBuffer() instanceof DataBufferInt data)
            || data.getNumBanks() != 1
            || data.getOffset() != 0
            || data.getSize() != 512 * 512) return null;
        var values = data.getData();
        return values.length == data.getSize() ? values : null;
    }

    /**
     * Space out repeated copies until the player reaches the door. Edits always invalidate the snapshot.
     */
    public static long refresh(BufferedImage image, long previous) {
        if (!collecting || !active()) return 0;
        long now = System.nanoTime();
        if (!imminent && previous != 0 && now - previous < STABLE_NANOS) {
            COALESCED.incrementAndGet();
            return previous;
        }
        prepare(image);
        return now;
    }

    /**
     * Take the snapshot under the holder's write lock after a completed batch, or during construction.
     */
    public static void prepare(BufferedImage image) {
        if (!collecting || !active()
            || image == null
            || image.getClass() != BufferedImage.class
            || image.getWidth() > 512
            || image.getHeight() > 512
            || image.getRaster()
                .getParent() != null
            || image.getType() != BufferedImage.TYPE_INT_ARGB && image.getType() != BufferedImage.TYPE_4BYTE_ABGR)
            return;
        try {
            synchronized (PortalMapImages.class) {
                if (!collecting || !active()) return;
                var previous = REGIONS.get(image);
                if (previous != null) {
                    previous.updated = ++revision;
                    return;
                }
                if (REGIONS.size() >= CAPACITY) {
                    REGIONS.entrySet()
                        .stream()
                        .min(Comparator.comparingLong(entry -> entry.getValue().updated))
                        .ifPresent(oldest -> remove(oldest.getKey()));
                }
                var existing = saved(image);
                if (existing != null) {
                    existing.updated = ++revision;
                    REGIONS.put(image, existing);
                    return;
                }
                enqueue(image, REGIONS);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A full queue or incompatible image must leave the native save path available.
        }
    }

    private static void enqueue(BufferedImage image, Map<BufferedImage, Region> entries) {
        var region = new Region(image, standardTile(image) ? SPARES.pollFirst() : null, entries);
        region.updated = ++revision;
        Encoder.POOL.execute(region);
        entries.put(image, region);
    }

    /**
     * The holder's normal write lock is held here. Only the current generation can supply a save.
     */
    public static boolean write(RenderedImage source, String format, OutputStream output) throws IOException {
        if (!(source instanceof BufferedImage image) || !"PNG".equalsIgnoreCase(format)) return false;
        var current = currentFlush();
        if (!active()) {
            if (current != null) current.expired++;
            return writeNow(current, image, output);
        }
        Region region;
        Region candidate = null;
        synchronized (PortalMapImages.class) {
            region = REGIONS.get(image);
            if (region == null) region = saved(image);
            else if (current != null && region.png == null) remove(image);
            if (current != null && (region == null || region.png == null)) {
                candidate = CANDIDATES.remove(image);
                if (candidate != null && candidate.png == null) discard(candidate);
            }
        }
        if (candidate != null) {
            if (candidate.png == null) {
                current.pending++;
                return writeNow(current, image, output);
            }
            if (candidate.matches(image)) {
                output.write(candidate.png);
                current.reused++;
                return true;
            }
        }
        if (region == null) {
            if (current != null) current.missing++;
            return writeNow(current, image, output);
        }
        byte[] png = region.png;
        if (png == null) {
            if (current != null) current.pending++;
            return writeNow(current, image, output);
        }
        output.write(png);
        if (current != null) current.reused++;
        int key = Arrays.hashCode(png);
        synchronized (PortalMapImages.class) {
            if (REGIONS.get(image) == region) remember(image, region, key);
        }
        return true;
    }

    /*
     * Buffer late painter updates under the holder lock before writing the reset stream.
     */
    private static boolean writeNow(Flush current, BufferedImage image, OutputStream output) throws IOException {
        if (current == null && !PortalMapTiles.active()) return false;
        var png = tryEncode(image, Deflater.BEST_SPEED);
        if (png == null) return false;
        output.write(png);
        return true;
    }

    private static byte[] tryEncode(BufferedImage image, int level) {
        if (image.getClass() != BufferedImage.class || image.getWidth() != 512
            || image.getHeight() != 512
            || image.getRaster()
                .getParent() != null
            || !image.getColorModel()
                .getColorSpace()
                .isCS_sRGB()
            || image.getType() != BufferedImage.TYPE_INT_ARGB && image.getType() != BufferedImage.TYPE_4BYTE_ABGR)
            return null;
        try {
            return encode(image, level);
        } catch (IOException | RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /*
     * Convert one unfiltered RGBA row at a time and send groups of rows to the native compressor.
     */
    private static byte[] encode(BufferedImage image, int level) throws IOException {
        int width = image.getWidth();
        int height = image.getHeight();
        var compressed = new ByteArrayOutputStream(8192);
        var deflater = new Deflater(level);
        try (var stream = new BufferedOutputStream(new DeflaterOutputStream(compressed, deflater, 8192), 32768)) {
            var raster = image.getRaster();
            var row = new byte[1 + width * 4];
            if (image.getType() == BufferedImage.TYPE_INT_ARGB) {
                var argb = new int[width];
                var rgba = new int[width];
                var colors = ByteBuffer.wrap(row, 1, row.length - 1)
                    .asIntBuffer();
                for (int y = 0; y < height; y++) {
                    raster.getDataElements(0, y, width, 1, argb);
                    for (int x = 0; x < width; x++) rgba[x] = Integer.rotateLeft(argb[x], 8);
                    colors.put(0, rgba);
                    stream.write(row);
                }
            } else {
                /*
                 * The ABGR raster returns logical RGBA bands in transfer order.
                 */
                var rgba = new byte[row.length - 1];
                for (int y = 0; y < height; y++) {
                    raster.getDataElements(0, y, width, 1, rgba);
                    System.arraycopy(rgba, 0, row, 1, rgba.length);
                    stream.write(row);
                }
            }
        } finally {
            deflater.end();
        }
        /*
         * PNG color type 6 stores 8-bit RGBA. Each chunk adds a length, type and CRC to the payload.
         */
        var header = ByteBuffer.allocate(13)
            .putInt(width)
            .putInt(height)
            .put((byte) 8)
            .put((byte) 6);
        var png = ByteBuffer.allocate(Long.BYTES + header.capacity() + compressed.size() + 9 * Integer.BYTES);
        png.putLong(0x89504E470D0A1A0AL);
        chunk(png, "IHDR", header.array());
        chunk(png, "IDAT", compressed.toByteArray());
        chunk(png, "IEND", new byte[0]);
        return png.array();
    }

    private static void chunk(ByteBuffer png, String name, byte[] payload) {
        png.putInt(payload.length);
        int start = png.position();
        png.put(name.getBytes(StandardCharsets.UTF_8))
            .put(payload);
        var crc = new CRC32();
        crc.update(png.array(), start, payload.length + 4);
        png.putInt((int) crc.getValue());
    }

    private static void remember(BufferedImage image, Region region, int key) {
        region.published = true;
        RECENT.remove(key);
        RECENT.put(key, region);
        SAVED.put(image, new WeakReference<>(region));
        if (RECENT.size() > RECENT_LIMIT) RECENT.remove(
            RECENT.keySet()
                .iterator()
                .next());
    }

    public static synchronized Region saved(BufferedImage image) {
        var saved = SAVED.get(image);
        return saved == null ? null : saved.get();
    }

    /**
     * JourneyMap marks an existing region dirty even when the holder only loaded it for display.
     * The write lock protects the image. Check the actual file too, including after a failed close.
     */
    public static boolean unchanged(BufferedImage image, Path path, boolean shared) {
        return unchanged(image, path, shared, false);
    }

    public static boolean unchanged(BufferedImage image, Path path, boolean shared, boolean partial) {
        var current = currentFlush();
        if (partial || shared) {
            if (current != null) {
                current.shared++;
                if (partial) current.partial++;
            }
            return false;
        }
        if (!unchanged(image, path)) return false;
        if (current != null) current.identical++;
        return true;
    }

    public static boolean unchanged(BufferedImage image, Path path) {
        var saved = saved(image);
        if (saved != null) return saved.unchanged(image, path);
        Region prepared;
        synchronized (PortalMapImages.class) {
            prepared = REGIONS.get(image);
        }
        if (prepared == null || !sameFile(path, prepared.png)) return false;
        synchronized (PortalMapImages.class) {
            if (REGIONS.get(image) != prepared) return false;
            remember(image, prepared, Arrays.hashCode(prepared.png));
            return true;
        }
    }

    public static boolean sameFile(Path path, byte[] expected) {
        if (expected == null || expected.length == 0 || expected.length > MAX_BYTES) return false;
        try {
            var source = path.toFile();
            if (source.length() != expected.length) return false;
            // Validate every byte without allocating another region-sized array for each departing tile.
            try (var stream = new FileInputStream(source)) {
                var scratch = COMPARE.get();
                for (int offset = 0; offset < expected.length; offset += scratch.length) {
                    int count = Math.min(scratch.length, expected.length - offset);
                    if (stream.readNBytes(scratch, 0, count) != count
                        || !Arrays.equals(scratch, 0, count, expected, offset, offset + count)) return false;
                }
                return stream.read() == -1;
            }
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    private static byte[] readBytes(Path file) throws IOException {
        var source = file.toFile();
        long length = source.length();
        if (length <= 0 || length > MAX_BYTES) return null;
        try (var stream = new FileInputStream(source)) {
            var png = new byte[(int) length];
            return stream.readNBytes(png, 0, png.length) == png.length && stream.read() == -1 ? png : null;
        }
    }

    /**
     * Compare every byte, including on an immediate return. Other tools can replace a map while the game runs.
     */
    public static BufferedImage read(File file) {
        if (!PortalConfig.prepareDimensions || !PortalConfig.seamlessTravel || file == null) return null;
        long start = generation;
        try {
            byte[] png = readBytes(file.toPath());
            if (png == null) return null;
            int key = Arrays.hashCode(png);
            Region region;
            synchronized (PortalMapImages.class) {
                region = RECENT.get(key);
            }
            BufferedImage image;
            if (region != null && Arrays.equals(region.png, png)) {
                var saved = unpack(region.copy);
                if (saved.getType() != BufferedImage.TYPE_INT_ARGB) return null;
                if (saved == region.copy) {
                    image = new BufferedImage(saved.getWidth(), saved.getHeight(), BufferedImage.TYPE_INT_ARGB);
                    image.getRaster()
                        .setDataElements(0, 0, saved.getRaster());
                } else {
                    image = saved;
                    region = new Region(image);
                    region.png = png;
                }
            } else {
                // Older regions may never be modified near this portal. Decode the bytes already read once.
                image = decode(png);
                if (image == null) return null;
                region = new Region(image);
                region.png = png;
            }
            synchronized (PortalMapImages.class) {
                // A reload or disconnect can finish while the native holder is waiting for its file.
                if (start != generation) return image;
                region.updated = ++revision;
                remember(image, region, key);
            }
            return image;
        } catch (IOException | RuntimeException ignored) {
            // The original reader handles any file failure and reports it using the configured logger.
            return null;
        }
    }

    private static BufferedImage decode(byte[] png) throws IOException {
        // Keep JourneyMap's original loader for unsupported files.
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                if (!"PNG".equalsIgnoreCase(reader.getFormatName()) || reader.getWidth(0) != 512
                    || reader.getHeight(0) != 512) return null;
                var image = unpack(reader.read(0));
                return image.getType() == BufferedImage.TYPE_INT_ARGB ? image : null;
            } finally {
                reader.dispose();
            }
        }
    }

    /**
     * Use the same packed ARGB format as a newly allocated map tile, including the alpha channel.
     */
    public static BufferedImage unpack(BufferedImage source) {
        if (source == null || source.getClass() != BufferedImage.class
            || !PortalConfig.prepareDimensions
            || source.getType() != BufferedImage.TYPE_4BYTE_ABGR
            || source.getWidth() > 512
            || source.getHeight() > 512
            || !source.getColorModel()
                .getColorSpace()
                .isCS_sRGB())
            return source;
        var image = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            graphics.setComposite(AlphaComposite.Src);
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static class Encoder {

        private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(
            2,
            2,
            10,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(CAPACITY),
            task -> {
                var thread = new Thread(task, "Portal map encoder");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });

        static {
            POOL.allowCoreThreadTimeOut(true);
        }
    }

    public static class Region implements Runnable {

        private final BufferedImage copy;
        private final Map<BufferedImage, Region> entries;
        private final long created = System.nanoTime();
        private final long epoch = round;
        private long updated;
        private boolean published;
        private volatile byte[] png;
        private volatile boolean submitted;

        private Region(BufferedImage image) {
            this(image, null, REGIONS);
        }

        private Region(BufferedImage image, BufferedImage spare, Map<BufferedImage, Region> entries) {
            this.entries = entries;
            copy = spare != null ? spare : new BufferedImage(image.getWidth(), image.getHeight(), image.getType());
            copy.getRaster()
                .setDataElements(0, 0, image.getRaster());
        }

        private boolean matches(BufferedImage image) {
            var live = pixels(image);
            return live != null && Arrays.equals(live, pixels(copy));
        }

        /*
         * Readers may retain a published tile after eviction. Only the last owner of a private copy can return it.
         */
        private void recycle() {
            if (epoch == round && SPARES.size() < 4 && standardTile(copy)) SPARES.addFirst(copy);
        }

        public boolean unchanged(BufferedImage image, Path path) {
            return saved(image) == this && sameFile(path, png) && saved(image) == this;
        }

        @Override
        public void run() {
            synchronized (PortalMapImages.class) {
                /*
                 * A flush cancels queued disk writes. An immutable copy can still finish before its holder saves.
                 */
                if (published || png != null) return;
                if (!active() || !entries.containsValue(this)) {
                    entries.values()
                        .remove(this);
                    recycle();
                    return;
                }
            }
            byte[] encoded = null;
            try {
                boolean arriving = imminent || epoch != round || PortalHandoff.changingDimension();
                encoded = tryEncode(copy, arriving ? Deflater.BEST_SPEED : Deflater.DEFAULT_COMPRESSION);
                if (encoded == null) {
                    var bytes = new ByteArrayOutputStream();
                    try (var stream = new MemoryCacheImageOutputStream(bytes)) {
                        if (!ImageIO.write(copy, "PNG", stream)) return;
                        stream.flush();
                    }
                    encoded = bytes.toByteArray();
                }
            } catch (IOException | RuntimeException ignored) {
                // The original PNG writer can retry on the next save.
            } finally {
                synchronized (PortalMapImages.class) {
                    if (encoded != null && encoded.length <= MAX_BYTES && entries.containsValue(this)) {
                        png = encoded;
                    } else {
                        entries.values()
                            .remove(this);
                        recycle();
                    }
                }
            }
        }
    }
}
