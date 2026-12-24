package dev.immersiveportals.classic.editor;

import java.util.List;

import dev.immersiveportals.classic.frameless.DoorPanel;
import dev.immersiveportals.classic.frameless.DoorPanel.Partner;
import dev.immersiveportals.classic.frameless.DoorSettings;
import dev.immersiveportals.classic.frameless.DoorSite;
import dev.immersiveportals.classic.frameless.DoorSpace;

public class DoorSelection {

    private final DoorPanel panel;
    private DoorSettings draft;
    private DoorSettings effective;
    private int index;
    private List<Partner> partners = List.of();
    private Partner partner;
    private boolean manualSize;
    private Boolean overlap;

    public DoorSelection(DoorPanel panel) {
        this.panel = panel;
        draft = panel.settings();
        if (panel.linked()) {
            for (int i = 0; i < panel.worlds()
                .size(); i++) {
                if (panel.worlds()
                    .get(i)
                    .dimension()
                    == panel.other()
                        .dimension()) {
                    index = i;
                    break;
                }
            }
        }
        refresh();
    }

    public int index() {
        return index;
    }

    public int destination() {
        return panel.worlds()
            .get(index)
            .dimension();
    }

    public boolean local() {
        return destination() == panel.site()
            .dimension();
    }

    public boolean canChoose(int target) {
        if (target < 0 || target >= panel.worlds()
            .size()) return false;
        var world = panel.worlds()
            .get(target);
        return world.available() && (!panel.linked() || world.dimension() == panel.other()
            .dimension()
            || !panel.reverse() && world.dimension() != panel.site()
                .dimension()
                && panel.other()
                    .dimension()
                    != panel.site()
                        .dimension());
    }

    public boolean select(int target) {
        if (!canChoose(target) || index == target) return false;
        index = target;
        refresh();
        return true;
    }

    public boolean cycle(int step) {
        if (step == 0) return false;
        for (int i = index + step; i >= 0 && i < panel.worlds()
            .size(); i += step) {
            if (select(i)) return true;
        }
        return false;
    }

    private void refresh() {
        overlap = null;
        effective = null;
        partner = null;
        if (!manualSize) draft = draft.sizeOf(panel.settings());
        if (panel.linked() || !panel.tuning() && (!local() || !draft.pair())) {
            partners = List.of();
            return;
        }
        partners = panel.partners()
            .stream()
            .filter(
                p -> p.site()
                    .dimension() == destination())
            .toList();
        if (!panel.tuning() && !partners.isEmpty()) choose(0);
    }

    public List<Partner> partners() {
        return partners;
    }

    public Partner partner() {
        return partner;
    }

    public void choose(int row) {
        if (row < 0 || row >= partners.size()) return;
        overlap = null;
        effective = null;
        var next = partners.get(row);
        partner = panel.tuning() && partner == next ? null : next;
        if (!manualSize) draft = draft.sizeOf(partner == null ? panel.settings() : partner.settings());
    }

    public DoorSettings preferences() {
        return partner != null && !draft.pair() ? draft.step(3, 1) : draft;
    }

    public DoorSettings settings() {
        if (effective == null) effective = panel.effective(destination(), preferences());
        return effective;
    }

    public boolean adjust(int field, int delta) {
        if (delta == 0 || field < 0 || field > 4 || field > 2 && !panel.localOptions(destination())) return false;
        var next = draft.step(field, delta);
        if (draft.equals(next)) return false;
        draft = next;
        effective = null;
        if (field <= 1) {
            manualSize = true;
            overlap = null;
        }
        if (field == 3) refresh();
        return true;
    }

    public DoorSite peer() {
        if (partner != null) return partner.site();
        return panel.linked() && panel.other()
            .dimension() == destination() ? panel.other() : null;
    }

    public boolean centered() {
        return DoorSite.centered(panel.site(), peer());
    }

    public boolean overlap() {
        if (overlap == null) {
            var other = peer();
            overlap = other != null && DoorSpace.overlaps(panel.site(), other, draft);
        }
        return overlap;
    }

    public boolean changed() {
        if (!panel.tuning() || partner != null || !draft.equals(panel.settings())) return true;
        return panel.linked() ? destination() != panel.other()
            .dimension() : !local();
    }
}
