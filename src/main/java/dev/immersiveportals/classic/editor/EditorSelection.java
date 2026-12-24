package dev.immersiveportals.classic.editor;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalGroup;

@SideOnly(Side.CLIENT)
public class EditorSelection {

    private PortalGroup target;
    private int slot;
    private int version;
    private long request;
    private int refresh;
    private boolean editable;
    private boolean checking;

    public void tick(PortalGroup group, int currentSlot) {
        if (group == null || group.attached()
            || currentSlot < 0
            || !EditorAccess.allowed()
            || !EditorAccess.supported()) {
            clear();
            return;
        }
        if (group != target || slot != currentSlot) {
            target = group;
            slot = currentSlot;
            version = EditorMessage.version(group);
            request = System.nanoTime() | 1L;
            refresh = 0;
            editable = false;
            checking = true;
        }
        if (--refresh <= 0) {
            refresh = 20;
            EditorAccess.query(request, slot, target.id(), version);
        }
    }

    public boolean receive(long token, boolean selected) {
        if (token == 0) {
            clear();
            return true;
        }
        if (token != request || !checking && selected == editable) return false;
        checking = false;
        editable = selected;
        return true;
    }

    public boolean editable(PortalGroup group) {
        return group != null && !group.attached()
            && EditorAccess.allowed()
            && (!EditorAccess.supported() || target == group && editable);
    }

    public boolean checking() {
        return checking;
    }

    public void clear() {
        target = null;
        request = 0;
        editable = false;
        checking = false;
    }
}
