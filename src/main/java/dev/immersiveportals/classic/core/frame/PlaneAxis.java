// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

import dev.immersiveportals.classic.core.math.Vec3D;

public enum PlaneAxis {

    X,
    Y,
    Z;

    public boolean isVertical() {
        return this != Y;
    }

    public int worldX(int a, int b, int c) {
        return switch (this) {
            case X -> c;
            case Y, Z -> a;
        };
    }

    public int worldY(int a, int b, int c) {
        return switch (this) {
            case X, Z -> b;
            case Y -> c;
        };
    }

    public int worldZ(int a, int b, int c) {
        return switch (this) {
            case X -> a;
            case Y -> b;
            case Z -> c;
        };
    }

    public int a(int x, int y, int z) {
        return this == X ? z : x;
    }

    public int b(int x, int y, int z) {
        return switch (this) {
            case X, Z -> y;
            case Y -> z;
        };
    }

    public int c(int x, int y, int z) {
        return switch (this) {
            case X -> x;
            case Y -> y;
            case Z -> z;
        };
    }

    public Vec3D axisA() {
        return this == X ? Vec3D.UNIT_Z : Vec3D.UNIT_X;
    }

    public Vec3D axisB() {
        return this == Y ? Vec3D.UNIT_Z : Vec3D.UNIT_Y;
    }

    public Vec3D normal() {
        return axisA().cross(axisB());
    }
}
