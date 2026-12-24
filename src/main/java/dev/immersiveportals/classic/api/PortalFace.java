package dev.immersiveportals.classic.api;

import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public record PortalFace(PortalGroup group, GroupRole role, PortalSnapshot portal) {}
