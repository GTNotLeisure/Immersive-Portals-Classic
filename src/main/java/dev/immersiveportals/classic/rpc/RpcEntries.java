package dev.immersiveportals.classic.rpc;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.entity.player.EntityPlayerMP;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.remote.RemoteEntry;
import dev.immersiveportals.classic.api.remote.RemoteSide;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class RpcEntries {

    private record Key(RemoteSide side, String name) {}

    private static volatile Map<Key, Method> entries = Map.of();
    private static final AtomicInteger FAILURES = new AtomicInteger();

    private RpcEntries() {}

    public static synchronized void register(Class<?> owner) {
        if (!Modifier.isPublic(owner.getModifiers()))
            throw new IllegalArgumentException("Expected a public entry class");
        var next = new HashMap<>(entries);
        boolean found = false;
        for (var method : owner.getDeclaredMethods()) {
            RemoteEntry entry = method.getAnnotation(RemoteEntry.class);
            if (entry == null) continue;
            found = true;
            int access = method.getModifiers();
            if (!Modifier.isPublic(access) || !Modifier.isStatic(access)
                || method.getReturnType() != void.class
                || method.isSynthetic()
                || method.isVarArgs()) {
                throw new IllegalArgumentException(
                    "Expected a public static void remote entry with fixed arguments " + method);
            }
            boolean server = entry.value() == RemoteSide.SERVER;
            Class<?>[] params = method.getParameterTypes();
            if (server && (params.length == 0 || params[0] != EntityPlayerMP.class)) {
                throw new IllegalArgumentException("Server entry must take EntityPlayerMP first " + method);
            }
            RpcCodec.validateParameters(params, server ? 1 : 0);
            String name = entry.name()
                .isEmpty() ? owner.getName() + "#" + method.getName() : entry.name();
            var key = new Key(entry.value(), RpcCodec.name(name));
            Method prior = next.putIfAbsent(key, method);
            if (prior != null && !prior.equals(method)) {
                throw new IllegalArgumentException("Use distinct names for remote entries " + method + " and " + prior);
            }
        }
        if (!found) throw new IllegalArgumentException("No declared remote entries in " + owner.getName());
        entries = Map.copyOf(next);
    }

    public static void dispatch(byte[] payload, RemoteSide side, EntityPlayerMP sender) {
        if (payload.length > RpcCodec.MAX_PACKET || (side == RemoteSide.SERVER) == (sender == null)) return;
        ByteBuf in = Unpooled.wrappedBuffer(payload);
        Method method;
        Object[] args;
        try {
            method = entries.get(new Key(side, RpcCodec.readTarget(in)));
            if (method == null) return;
            args = RpcCodec.readArguments(in, method.getParameterTypes(), sender == null ? 0 : 1);
            if (sender != null) args[0] = sender;
        } catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
            return;
        } finally {
            in.release();
        }
        try {
            method.invoke(null, args);
        } catch (IllegalAccessException | InvocationTargetException failure) {
            if (FAILURES.getAndIncrement() < 32) {
                Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                ImmersivePortals.LOG.warn("Remote entry {} failed", method, cause);
            }
        }
    }
}
