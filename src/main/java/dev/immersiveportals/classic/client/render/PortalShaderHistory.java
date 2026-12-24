package dev.immersiveportals.classic.client.render;

import java.util.IdentityHashMap;
import java.util.function.Supplier;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

public class PortalShaderHistory {

    public interface Previous {

        void ipclassic$adopt(Matrix4fc latest);
    }

    private static class Pair {

        private final Matrix4f current = new Matrix4f();
        private final Matrix4f previous = new Matrix4f();
        private long updated;
    }

    private final IdentityHashMap<Object, Pair> matrices = new IdentityHashMap<>();
    private long frame;

    public void begin() {
        frame++;
    }

    public boolean firstFrame() {
        return frame == 1;
    }

    public Matrix4fc previous(Object key, Supplier<Matrix4fc> source) {
        var pair = matrices.computeIfAbsent(key, ignored -> new Pair());
        if (pair.updated != frame) {
            pair.previous.set(pair.current);
            pair.current.set(source.get());
            if (pair.updated == 0) pair.previous.set(pair.current);
            pair.updated = frame;
        }
        return pair.previous;
    }

    public void transfer() {
        matrices.forEach(
            (key, pair) -> {
                if (pair.updated == frame && key instanceof Previous previous) previous.ipclassic$adopt(pair.current);
            });
    }

    public void clear() {
        matrices.clear();
        frame = 0;
    }
}
