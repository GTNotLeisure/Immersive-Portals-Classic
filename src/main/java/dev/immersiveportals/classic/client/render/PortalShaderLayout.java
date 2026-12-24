package dev.immersiveportals.classic.client.render;

public interface PortalShaderLayout {

    void ipclassic$captureLayout();

    boolean ipclassic$applyLayout();

    int ipclassic$shaderDistance(int chunks);

    int ipclassic$shadowResolution();
}
