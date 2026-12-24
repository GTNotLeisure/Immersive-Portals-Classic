package dev.immersiveportals.classic.editor;

import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.frameless.DoorTool;

@SideOnly(Side.CLIENT)
public class TunerHudScreen extends GuiScreen {

    private int slot = -1;

    @Override
    public void initGui() {
        if (slot < 0 && mc.thePlayer != null) slot = mc.thePlayer.inventory.currentItem;
        TunerHudPanel.close();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    private boolean active() {
        return mc.thePlayer != null && mc.thePlayer.inventory.currentItem == slot
            && DoorTool.isTuner(mc.thePlayer.getHeldItem());
    }

    @Override
    public void updateScreen() {
        if (active()) TunerHudPanel.tick(slot);
        else mc.displayGuiScreen(null);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        if (!active()) return;
        TunerHudPanel.updateDrag(mouseX, mouseY);
        EditorHud.drawTuner(mc, width, height, mouseX, mouseY, true);
    }

    @Override
    public void handleMouseInput() {
        if (!active()) return;
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0 && mc.currentScreen == this) {
            int mx = Mouse.getEventX() * width / mc.displayWidth;
            int my = height - Mouse.getEventY() * height / mc.displayHeight - 1;
            TunerHudPanel.mouseWheel(mx, my, wheel);
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int button) {
        if (button == 0 && TunerHudPanel.mouseClicked(mouseX, mouseY, button)) return;
        if (button - 100 == EditorHud.TOGGLE_HUD_KEY.getKeyCode()) {
            mc.displayGuiScreen(null);
            return;
        }
        if (button != 0) TunerHudPanel.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
        if (clickedMouseButton == 0) TunerHudPanel.mouseDragged(mouseX, mouseY);
    }

    @Override
    protected void mouseMovedOrUp(int mouseX, int mouseY, int state) {
        if (state == 0) TunerHudPanel.mouseReleased();
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        int toggle = EditorHud.TOGGLE_HUD_KEY.getKeyCode();
        if (keyCode == Keyboard.KEY_ESCAPE || (toggle != Keyboard.KEY_NONE && keyCode == toggle)) {
            mc.displayGuiScreen(null);
        } else if (active()) {
            TunerHudPanel.keyPressed(keyCode, isShiftKeyDown(), isCtrlKeyDown());
        }
    }

    @Override
    public void onGuiClosed() {
        TunerHudPanel.close();
    }
}
