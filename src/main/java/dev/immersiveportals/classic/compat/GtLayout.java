package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.List;

import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;

import dev.immersiveportals.classic.api.PortalStructure.Cell;

public record GtLayout(ExtendedFacing facing, int minX, int maxX, int minY, int maxY, int minZ, int maxZ,
    List<Row> rows, int size, int stepX, int stepY, int stepZ) {

    public record Row(int x, int y, int z, int length) {}

    public GtLayout {
        rows = List.copyOf(rows);
    }

    public Cell at(Cell origin, Row row, int index) {
        return new Cell(
            origin.world(),
            origin.x() + row.x() + stepX * index,
            origin.y() + row.y() + stepY * index,
            origin.z() + row.z() + stepZ * index);
    }

    public static GtLayout read(IStructureDefinition<?> definition, String piece, ExtendedFacing facing, int baseA,
        int baseB, int baseC) {
        // Read the current program on every call. Consecutive elements advance along A, so each straight run
        // needs only its transformed start and length, even when the piece contains thousands of blocks.
        var elements = definition.getStructureFor(piece);
        var rows = new ArrayList<Row>();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int[] step = new int[3];
        facing.getWorldOffset(new int[] { 1, 0, 0 }, step);
        int[] abc = { -baseA, -baseB, -baseC };
        int[] xyz = new int[3];
        int length = 0, size = 0;
        for (int i = 0; i <= elements.length; i++) {
            var element = i == elements.length ? null : elements[i];
            if (element != null && !element.isNavigating()) {
                length++;
                continue;
            }
            if (length != 0) {
                facing.getWorldOffset(abc, xyz);
                rows.add(new Row(xyz[0], xyz[1], xyz[2], length));
                int endX = xyz[0] + step[0] * (length - 1);
                int endY = xyz[1] + step[1] * (length - 1);
                int endZ = xyz[2] + step[2] * (length - 1);
                minX = Math.min(minX, Math.min(xyz[0], endX));
                maxX = Math.max(maxX, Math.max(xyz[0], endX));
                minY = Math.min(minY, Math.min(xyz[1], endY));
                maxY = Math.max(maxY, Math.max(xyz[1], endY));
                minZ = Math.min(minZ, Math.min(xyz[2], endZ));
                maxZ = Math.max(maxZ, Math.max(xyz[2], endZ));
                abc[0] += length;
                size += length;
                length = 0;
            }
            if (element == null) break;
            abc[0] = (element.resetA() ? -baseA : abc[0]) + element.getStepA();
            abc[1] = (element.resetB() ? -baseB : abc[1]) + element.getStepB();
            abc[2] = (element.resetC() ? -baseC : abc[2]) + element.getStepC();
        }
        if (rows.isEmpty()) return null;
        return new GtLayout(facing, minX, maxX, minY, maxY, minZ, maxZ, rows, size, step[0], step[1], step[2]);
    }

    public int extent(ForgeDirection side) {
        return switch (side) {
            case WEST -> -minX;
            case EAST -> maxX;
            case DOWN -> -minY;
            case UP -> maxY;
            case NORTH -> -minZ;
            case SOUTH -> maxZ;
            case UNKNOWN -> 0;
        };
    }

    public double radius() {
        double x = Math.max(maxX, -(double) minX);
        double y = Math.max(maxY, -(double) minY);
        double z = Math.max(maxZ, -(double) minZ);
        return Math.sqrt(x * x + y * y + z * z) + 1;
    }

    public Cell corner(Cell origin, ForgeDirection side, int layer) {
        return new Cell(
            origin.world(),
            origin.x() + (side.offsetX == 0 ? minX : layer * side.offsetX),
            origin.y() + (side.offsetY == 0 ? minY : layer * side.offsetY),
            origin.z() + (side.offsetZ == 0 ? minZ : layer * side.offsetZ));
    }
}
