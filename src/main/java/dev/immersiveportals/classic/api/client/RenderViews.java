// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.api.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class RenderViews {

    private static final ArrayDeque<ViewInfo> STACK = new ArrayDeque<>();

    private RenderViews() {}

    public static boolean isRenderingPortalView() {
        return !STACK.isEmpty();
    }

    /**
     * Returns the innermost active view or null while rendering the main world.
     */
    public static ViewInfo current() {
        return STACK.peek();
    }

    public static int depth() {
        return STACK.size();
    }

    /**
     * Snapshot the active face IDs from the entrance to the current view. An empty list means the main world.
     */
    public static List<UUID> path() {
        if (STACK.isEmpty()) return List.of();
        if (STACK.size() == 1) return List.of(
            STACK.peek()
                .portal()
                .id());
        var path = new ArrayList<UUID>(STACK.size());
        for (var views = STACK.descendingIterator(); views.hasNext();) path.add(
            views.next()
                .portal()
                .id());
        return List.copyOf(path);
    }

    /**
     * Internal entry point for the portal renderer.
     */
    public static void enter(ViewInfo view) {
        STACK.push(view);
    }

    /**
     * Internal entry point for the portal renderer.
     */
    public static void exit() {
        if (STACK.isEmpty()) {
            throw new IllegalStateException("Unbalanced portal view exit");
        }
        STACK.pop();
    }
}
