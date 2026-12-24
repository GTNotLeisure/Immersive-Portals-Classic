// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.plan;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class LoadTracker {

    public record Delta(Map<String, Set<Long>> added, Map<String, Set<Long>> removed) {

        public boolean isEmpty() {
            return added.isEmpty() && removed.isEmpty();
        }
    }

    private final int retentionTicks;
    private LoadPlan current = new LoadPlan();
    private final Map<String, Map<Long, Long>> leaving = new HashMap<>();
    private final Map<String, Set<Long>> active = new HashMap<>();

    public LoadTracker(int retentionTicks) {
        this.retentionTicks = Math.max(0, retentionTicks);
    }

    public Delta update(LoadPlan next, long tick) {
        Map<String, Set<Long>> added = new HashMap<>();
        Map<String, Set<Long>> removed = new HashMap<>();

        for (String dim : next.dimensions()) {
            Set<Long> act = active.computeIfAbsent(dim, k -> new HashSet<>());
            Map<Long, Long> leav = leaving.get(dim);
            for (Long k : next.chunksOf(dim)) {
                if (leav != null) {
                    leav.remove(k);
                }
                if (act.add(k)) {
                    added.computeIfAbsent(dim, d -> new HashSet<>())
                        .add(k);
                }
            }
        }
        for (Map.Entry<String, Set<Long>> e : current.minus(next)
            .entrySet()) {
            Map<Long, Long> leav = leaving.computeIfAbsent(e.getKey(), k -> new HashMap<>());
            for (Long k : e.getValue()) {
                leav.putIfAbsent(k, tick);
            }
        }
        for (Map.Entry<String, Map<Long, Long>> e : leaving.entrySet()) {
            String dim = e.getKey();
            e.getValue()
                .entrySet()
                .removeIf(entry -> {
                    if (tick - entry.getValue() >= retentionTicks) {
                        Set<Long> act = active.get(dim);
                        if (act != null && act.remove(entry.getKey())) {
                            removed.computeIfAbsent(dim, d -> new HashSet<>())
                                .add(entry.getKey());
                        }
                        return true;
                    }
                    return false;
                });
        }
        leaving.values()
            .removeIf(Map::isEmpty);
        active.values()
            .removeIf(Set::isEmpty);
        current = next;
        return new Delta(added, removed);
    }

    public Map<String, Set<Long>> clear() {
        Map<String, Set<Long>> all = new HashMap<>();
        active.forEach((d, s) -> all.put(d, new HashSet<>(s)));
        active.clear();
        leaving.clear();
        current = new LoadPlan();
        return all;
    }

    public boolean isActive(String dimension, long chunkKey) {
        Set<Long> s = active.get(dimension);
        return s != null && s.contains(chunkKey);
    }
}
