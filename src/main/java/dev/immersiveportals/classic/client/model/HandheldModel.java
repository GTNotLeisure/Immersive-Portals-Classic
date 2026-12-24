package dev.immersiveportals.classic.client.model;

import java.util.ArrayList;
import java.util.List;

import net.minecraftforge.common.util.ForgeDirection;

import org.joml.Vector3f;
import org.joml.Vector4f;

import com.gtnewhorizon.gtnhlib.client.model.loading.ModelDeserializer.ModelElement;
import com.gtnewhorizon.gtnhlib.client.model.loading.ModelDeserializer.ModelElement.Face;
import com.gtnewhorizon.gtnhlib.client.model.unbaked.JSONModel;

public class HandheldModel extends JSONModel {

    private static final float FRONT = 8.5f / 16;
    private static final float BACK = 7.5f / 16;

    public HandheldModel(JSONModel source) {
        super(source);
        if (!elements.isEmpty() || !textures.containsKey("#layer0")) return;

        var sprite = getParticle();
        int width = sprite.getIconWidth();
        int height = sprite.getIconHeight();
        // Keep the registry's resolved parent untouched when multiple items inherit its empty element list.
        elements = new ArrayList<>(1 + width + height);
        elements
            .add(slab(0, 0, 1, 1, face(ForgeDirection.SOUTH, 0, 0, 16, 16), face(ForgeDirection.NORTH, 16, 0, 0, 16)));

        // Sample pixel centers along each strip. Alpha testing cuts the edges to the sprite silhouette.
        for (int x = 0; x < width; x++) {
            float u = (x + 0.5f) * 16 / width;
            elements.add(
                slab(
                    (float) x / width,
                    0,
                    (x + 1f) / width,
                    1,
                    face(ForgeDirection.WEST, u, 0, u, 16),
                    face(ForgeDirection.EAST, u, 0, u, 16)));
        }
        for (int y = 0; y < height; y++) {
            float v = (y + 0.5f) * 16 / height;
            elements.add(
                slab(
                    0,
                    1 - (y + 1f) / height,
                    1,
                    1 - (float) y / height,
                    face(ForgeDirection.UP, 0, v, 16, v),
                    face(ForgeDirection.DOWN, 0, v, 16, v)));
        }
    }

    private static ModelElement slab(float left, float bottom, float right, float top, Face a, Face b) {
        return new ModelElement(
            "layer0",
            new Vector3f(left, bottom, BACK),
            new Vector3f(right, top, FRONT),
            null,
            true,
            0,
            List.of(a, b));
    }

    private static Face face(ForgeDirection side, float u, float v, float endU, float endV) {
        return new Face(side, new Vector4f(u, v, endU, endV), "#layer0", ForgeDirection.UNKNOWN, 0, -1);
    }
}
