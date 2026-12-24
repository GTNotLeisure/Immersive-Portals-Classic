package dev.immersiveportals.classic.client.render;

import java.nio.ByteBuffer;
import java.util.Arrays;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;

import dev.immersiveportals.classic.client.render.PortalLodPlan.Coverage;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalTranslucency {

    public static class Scratch {

        private long[] order = new long[0];
        private ByteBuffer indices;

        private void reserveOrder(int quads) {
            if (order.length < quads) {
                order = new long[Math.max(quads, order.length * 2)];
            }
        }

        private ByteBuffer reserveIndices(int quads, int indexBytes) {
            int bytes = quads * 6 * indexBytes;
            if (indices == null || indices.capacity() < bytes) {
                indices = BufferUtils
                    .createByteBuffer(Math.max(bytes, indices == null ? 4096 : indices.capacity() * 2));
            }
            indices.clear();
            return indices;
        }

        public void clear() {
            order = new long[0];
            indices = null;
        }
    }

    private final float[] centers;
    private final float minX, minY, minZ, maxX, maxY, maxZ;
    private int[] order;
    private int[] alternateOrder;
    private Vec3D previousEye;
    private Vec3D alternateEye;

    public PortalTranslucency(DirectTessellator tessellator) {
        int count = tessellator.getVertexCount();
        int stride = tessellator.getVertexFormat()
            .getVertexSize();
        ByteBuffer data = tessellator.getWriteBuffer();
        order = new int[count / 4];
        Arrays.setAll(order, i -> i);
        centers = new float[order.length * 3];
        float left = Float.POSITIVE_INFINITY, bottom = Float.POSITIVE_INFINITY, front = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY, top = Float.NEGATIVE_INFINITY, back = Float.NEGATIVE_INFINITY;
        for (int i = 0, offset = 0; i < centers.length; i += 3) {
            for (int corner = 0; corner < 4; corner++, offset += stride) {
                float x = data.getFloat(offset);
                float y = data.getFloat(offset + 4);
                float z = data.getFloat(offset + 8);
                centers[i] += x * 0.25f;
                centers[i + 1] += y * 0.25f;
                centers[i + 2] += z * 0.25f;
                left = Math.min(left, x);
                bottom = Math.min(bottom, y);
                front = Math.min(front, z);
                right = Math.max(right, x);
                top = Math.max(top, y);
                back = Math.max(back, z);
            }
        }
        minX = left - 2;
        minY = bottom - 2;
        minZ = front - 2;
        maxX = right + 2;
        maxY = top + 2;
        maxZ = back + 2;
    }

    /**
     * Called with the mesh VAO and its mutable index buffer bound.
     */
    public void update(Scratch scratch, Vec3D eye, int originX, int originY, int originZ) {
        if (sort(scratch, eye, originX, originY, originZ)) upload(scratch, this, null, null);
    }

    protected boolean sort(Scratch scratch, Vec3D eye, int originX, int originY, int originZ) {
        float x = (float) (eye.x() - originX);
        float y = (float) (eye.y() - originY);
        float z = (float) (eye.z() - originZ);
        boolean near = x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        double threshold = near ? 1.0 / 4096 : 1;
        if (previousEye != null && previousEye.distanceSquaredTo(eye) < threshold) return false;
        boolean returning = alternateEye != null && alternateEye.distanceSquaredTo(eye) < threshold;
        if (returning && alternateOrder != null) {
            // Keep the eye that actually produced each ordering, so small movements eventually cause a resort.
            swapOrders();
            return true;
        }

        int count = order.length;
        scratch.reserveOrder(count);
        boolean changed = false;
        long last = -1;
        for (int i = 0; i < count; i++) {
            int quad = order[i];
            float dx = centers[3 * quad] - x;
            float dy = centers[3 * quad + 1] - y;
            float dz = centers[3 * quad + 2] - z;
            // Positive floats have the same ordering as their bit patterns. Preserve face order on ties.
            int distance = Float.floatToIntBits(dx * dx + dy * dy + dz * dz);
            long key = ((long) (Integer.MAX_VALUE - distance) << 32) | quad;
            if (key < last) changed = true;
            scratch.order[i] = key;
            last = key;
        }
        // Nearby glass needs sub-block precision, but small movements rarely change the draw order.
        if (!changed) {
            previousEye = eye;
            return false;
        }
        Arrays.sort(scratch.order, 0, count);
        // Allocate a second CPU order only after two distinct views alternate on this particular mesh.
        // Both views still use a single VAO and index buffer.
        if (returning && alternateOrder == null) alternateOrder = new int[count];
        if (alternateOrder == null) alternateEye = previousEye;
        else swapOrders();
        for (int i = 0; i < count; i++) order[i] = (int) scratch.order[i];
        previousEye = eye;
        return true;
    }

    private void swapOrders() {
        int[] oldOrder = order;
        order = alternateOrder;
        alternateOrder = oldOrder;
        var oldEye = previousEye;
        previousEye = alternateEye;
        alternateEye = oldEye;
    }

    protected static int upload(Scratch scratch, PortalTranslucency sorted, short[] cells, Coverage coverage) {
        int[] order = sorted == null ? null : sorted.order;
        int count = cells == null ? order.length : cells.length;
        boolean wide = count > 16384;
        ByteBuffer indices = scratch.reserveIndices(count, wide ? 4 : 2);
        for (int i = 0; i < count; i++) {
            int quad = order == null ? i : order[i];
            if (cells != null) {
                int cell = cells[quad];
                if ((coverage.layer(cell >> 6) & (1L << (cell & 63))) != 0) continue;
            }
            int v = 4 * quad;
            if (wide) {
                indices.putInt(v)
                    .putInt(v + 1)
                    .putInt(v + 2)
                    .putInt(v + 2)
                    .putInt(v + 3)
                    .putInt(v);
            } else {
                indices.putShort((short) v)
                    .putShort((short) (v + 1))
                    .putShort((short) (v + 2));
                indices.putShort((short) (v + 2))
                    .putShort((short) (v + 3))
                    .putShort((short) v);
            }
        }
        indices.flip();
        if (indices.hasRemaining()) GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_DYNAMIC_DRAW);
        return indices.remaining() / (wide ? 4 : 2);
    }
}
