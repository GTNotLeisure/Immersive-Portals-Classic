package dev.immersiveportals.classic.editor;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.registry.GameRegistry;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalEdge;
import dev.immersiveportals.classic.core.portal.PortalFlags;

public class PortalCommand extends CommandBase {

    private static final String[] COMMANDS = { "make", "create", "move", "modify", "info", "remove", "removeall",
        "delete", "wand", "stick", "anchor", "tuner", "launcher", "probe", "undo", "stats", "list", "help" };
    private static final String[] PROPERTIES = { "size", "scale", "rotation", "facing", "destination", "twoway",
        "twosided", "flipback", "visible", "teleportable", "interactable", "private", "gravity", "flow", "edge",
        "shape" };

    @Override
    public String getCommandName() {
        return "ipr";
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "ipclassic.usage.help";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    @Override
    public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return super.canCommandSenderUseCommand(sender)
            || (sender instanceof EntityPlayer player && PortalConfig.creativeEditing
                && player.capabilities.isCreativeMode);
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        if (!canCommandSenderUseCommand(sender)) throw new CommandException("ipclassic.error.permission");
        String action = args.length == 0 ? "help" : canonical(args[0]);
        try {
            switch (action) {
                case "help" -> help(sender, args);
                case "stats" -> {
                    count(args, 1, 1, action);
                    PortalReport.stats(sender, PortalRegistry.get(sender.getEntityWorld()));
                }
                case "list" -> {
                    count(args, 1, 2, action);
                    PortalReport.list(
                        sender,
                        PortalRegistry.get(sender.getEntityWorld()),
                        args.length == 2 ? parseIntWithMin(sender, args[1], 1) : 1);
                }
                case "probe" -> probe(getCommandSenderAsPlayer(sender), args);
                case "make" -> make(getCommandSenderAsPlayer(sender), args);
                case "wand", "stick", "anchor", "tuner", "launcher" -> tool(
                    getCommandSenderAsPlayer(sender),
                    args,
                    action);
                case "undo" -> {
                    count(args, 1, 1, action);
                    EditHistory.undo(getCommandSenderAsPlayer(sender));
                }
                case "move" -> move(getCommandSenderAsPlayer(sender), args);
                case "modify" -> modify(getCommandSenderAsPlayer(sender), args);
                case "removeall" -> {
                    count(args, 1, 1, action);
                    EntityPlayer player = getCommandSenderAsPlayer(sender);
                    PortalRegistry registry = PortalRegistry.get(player.worldObj);
                    int removed = 0;
                    for (var group : List.copyOf(registry.groups())) {
                        if (registry.canEdit(player, group) && registry.remove(group.id())) removed++;
                    }
                    PortalEdit.notifyPlayer(player, "removedAll", removed);
                }
                case "info", "remove" -> {
                    count(args, 1, 2, action);
                    EntityPlayer player = getCommandSenderAsPlayer(sender);
                    PortalGroup group = target(player, args, 1).group();
                    if (action.equals("info")) PortalReport.info(player, group);
                    else PortalEdit.remove(player, group);
                }
                default -> throw new WrongUsageException(getCommandUsage(sender));
            }
        } catch (IllegalArgumentException ex) {
            throw new CommandException("ipclassic.error.invalid", ex.getMessage());
        }
    }

    private static String canonical(String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "create" -> "make";
            case "delete" -> "remove";
            default -> text.toLowerCase(Locale.ROOT);
        };
    }

    private static void count(String[] args, int min, int max, String usage) {
        if (args.length < min || args.length > max) throw new WrongUsageException("ipclassic.usage." + usage);
    }

    private static void help(ICommandSender sender, String[] args) {
        count(args, 0, 2, "help");
        if (args.length == 2) {
            String topic = canonical(args[1]);
            if (!Arrays.asList(COMMANDS)
                .contains(topic)) throw new WrongUsageException("ipclassic.usage.help");
            PortalReport.line(sender, "usage." + topic);
            if (topic.equals("modify")) {
                for (String section : List
                    .of("size", "scale", "rotation", "facing", "destination", "flag", "edge", "shape", "bend")) {
                    PortalReport.line(sender, "usage." + section);
                }
            } else if (topic.equals("move") || topic.equals("make") || topic.equals("probe")) {
                PortalReport.line(sender, "help." + topic, PortalAnchor.RANGE);
            }
            return;
        }
        PortalReport.line(sender, "help.title");
        for (String topic : List
            .of("stick", "anchor", "tuner", "launcher", "probe", "make", "move", "modify", "remove", "info", "undo")) {
            PortalReport.line(sender, "usage." + topic);
        }
        PortalReport.line(sender, "help.more");
        PortalReport.line(sender, "help.selection", PortalAnchor.RANGE);
    }

    private static void probe(EntityPlayer player, String[] args) {
        if (args.length == 1) {
            var registry = PortalRegistry.get(player.worldObj);
            var face = PortalAnchor
                .select(player, registry.nearby(player.dimension, PortalAnchor.eye(player), PortalAnchor.RANGE), false);
            if (face == null) throw new CommandException("ipclassic.stick.aim", PortalAnchor.RANGE);
            PortalEdit.requirePermission(registry, player, face.group());
            PassageProbe.inspect(player, face);
            return;
        }
        count(args, 5, 5, "probe");
        var direction = facing(args[1], "probe");
        var origin = new Vec3D(Math.floor(player.posX), Math.floor(player.boundingBox.minY), Math.floor(player.posZ));
        var pos = coordinates(player, args, 2, origin, false);
        if (!pos.isFinite() || pos.x() != Math.floor(pos.x())
            || pos.y() != Math.floor(pos.y())
            || pos.z() != Math.floor(pos.z())
            || pos.sub(origin)
                .maxAbsComponent() > PortalAnchor.RANGE)
            throw new WrongUsageException("ipclassic.help.probe", PortalAnchor.RANGE);
        new PassageProbe((int) pos.x(), (int) pos.y(), (int) pos.z(), direction).report(player);
    }

    private static ForgeDirection facing(String text, String usage) {
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            if (side.name()
                .equalsIgnoreCase(text)) return side;
        }
        throw new WrongUsageException("ipclassic.usage." + usage);
    }

    private static void tool(EntityPlayer player, String[] args, String action) {
        count(args, 1, 1, action);
        String name = switch (action) {
            case "stick" -> "command_stick";
            case "anchor", "tuner", "launcher" -> "portal_" + action;
            default -> "portal_tuner";
        };
        var item = GameRegistry.findItem(ImmersivePortals.MOD_ID, name);
        if (item == null) throw new CommandException("ipclassic.error.unavailable");
        if (player.inventory.hasItem(item)) {
            PortalEdit.notifyPlayer(player, action.equals("wand") ? "already" : action + "Already");
            return;
        }
        if (!player.inventory.addItemStackToInventory(new ItemStack(item))) {
            throw new CommandException("ipclassic.error.inventory");
        }
        player.inventoryContainer.detectAndSendChanges();
        PortalEdit.notifyPlayer(player, action);
    }

    private static void make(EntityPlayer player, String[] args) {
        count(args, 7, 9, "make");
        double width = parseDouble(player, args[1]);
        double height = parseDouble(player, args[2]);
        int destination = parseInt(player, args[3]);
        Vec3D feet = new Vec3D(player.posX, player.boundingBox.minY, player.posZ);
        Vec3D point = coordinates(player, args, 4, feet, true).add(0, height / 2, 0);
        PortalEdit.create(
            player,
            PortalAnchor.inFront(player, height, 2, false),
            destination,
            point,
            Quat.IDENTITY,
            width,
            height,
            args.length < 8 || parseBoolean(player, args[7]),
            args.length < 9 || parseBoolean(player, args[8]));
    }

    private static Vec3D coordinates(EntityPlayer player, String[] args, int index, Vec3D base, boolean center) {
        Vec3D result = base;
        for (int axis = 0; axis < 3; axis++) {
            String raw = args[index + axis];
            boolean relative = raw.startsWith("~");
            String number = relative ? raw.substring(1) : raw;
            double offset = relative && number.isEmpty() ? 0 : parseDouble(player, number);
            if (relative) offset += base.get(axis);
            else if (center && axis != 1 && raw.matches("[+-]?[0-9]+")) offset += 0.5;
            result = result.with(axis, offset);
        }
        return result;
    }

    private static void move(EntityPlayer player, String[] args) {
        boolean explicit = args.length >= 2 && ("origin".equals(args[1]) || "exit".equals(args[1]));
        int first = explicit ? 2 : 1;
        count(args, first + 3, first + 4, "move");
        Target selected = target(player, args, first + 3);
        boolean exit = explicit ? "exit".equals(args[1]) : selected.exit();
        var group = selected.group();
        var spec = group.primary();
        Vec3D current = exit ? spec.exitOrigin() : spec.origin();
        int dim = exit ? Integer.parseInt(spec.targetDimension()) : group.dimension();
        var edit = new PortalEdit(group);
        edit.move(exit, dim, coordinates(player, args, first, current, false));
        edit.save(player);
    }

    private static int propertyArgs(String property) {
        return switch (property) {
            case "size", "rotation" -> 2;
            case "destination" -> 4;
            default -> 1;
        };
    }

    private static void modify(EntityPlayer player, String[] args) {
        count(args, 2, 7, "modify");
        String key = args[1].toLowerCase(Locale.ROOT);
        if (!Arrays.asList(PROPERTIES)
            .contains(key)) throw new WrongUsageException("ipclassic.usage.modify");
        int required = propertyArgs(key) + 2;
        String usage = switch (key) {
            case "size", "scale", "rotation", "destination", "facing", "edge", "shape" -> key;
            default -> "flag";
        };
        count(args, required, required + 1, usage);
        var group = target(player, args, required).group();
        var spec = group.primary();
        var edit = new PortalEdit(group);
        switch (key) {
            case "size" -> edit.resize(parseDouble(player, args[2]), parseDouble(player, args[3]));
            case "scale" -> edit.setScale(parseDouble(player, args[2]));
            case "destination" -> edit
                .move(true, parseInt(player, args[2]), coordinates(player, args, 3, spec.exitOrigin(), false));
            case "rotation" -> {
                Vec3D axis = switch (args[2].toLowerCase(Locale.ROOT)) {
                    case "x" -> Vec3D.UNIT_X;
                    case "y" -> Vec3D.UNIT_Y;
                    case "z" -> Vec3D.UNIT_Z;
                    default -> throw new WrongUsageException("ipclassic.usage.rotation");
                };
                edit.setRotation(Quat.axisAngleDegrees(axis, parseDouble(player, args[3]) % 360));
            }
            case "facing" -> {
                ForgeDirection facing = facing(args[2], "facing");
                edit.orient(
                    new PortalAnchor(group.dimension(), spec.origin(), facing).frame()
                        .orientation());
            }
            case "shape" -> {
                try {
                    edit.reshape(PortalPattern.parse(args[2]));
                } catch (IllegalArgumentException ex) {
                    throw new WrongUsageException("ipclassic.usage.shape");
                }
            }
            case "edge" -> {
                try {
                    edit.setFlags(
                        PortalEdge.valueOf(args[2].toUpperCase(Locale.ROOT))
                            .apply(spec.flags()));
                } catch (IllegalArgumentException ex) {
                    throw new WrongUsageException("ipclassic.usage.edge");
                }
            }
            case "twoway" -> edit.setTwoWay(parseBoolean(player, args[2]));
            case "twosided" -> edit.setTwoSided(parseBoolean(player, args[2]));
            default -> {
                int flag = switch (key) {
                    case "visible" -> PortalFlags.VISIBLE;
                    case "teleportable" -> PortalFlags.TELEPORTABLE;
                    case "interactable" -> PortalFlags.INTERACTABLE;
                    case "private" -> PortalFlags.PLAYER_SPECIFIC;
                    case "gravity" -> PortalFlags.ROTATES_GRAVITY;
                    case "flow" -> PortalFlags.EDGE_FLOW;
                    case "flipback" -> PortalFlags.FLIP_BACKFACE;
                    default -> throw new WrongUsageException("ipclassic.usage.flag");
                };
                edit.setFlags(PortalFlags.with(spec.flags(), flag, parseBoolean(player, args[2])));
            }
        }
        edit.save(player);
    }

    private record Target(PortalGroup group, boolean exit) {}

    private static Target target(EntityPlayer player, String[] args, int optionalId) {
        var registry = PortalRegistry.get(player.worldObj);
        if (args.length <= optionalId) {
            var nearby = registry.nearby(player.dimension, PortalAnchor.eye(player), PortalAnchor.RANGE);
            var face = PortalAnchor.select(player, nearby, true);
            if (face == null) throw new CommandException("ipclassic.error.nearby", PortalAnchor.RANGE);
            PortalEdit.requirePermission(registry, player, face.group());
            return new Target(face.group(), PortalAnchor.atExit(face.role()));
        }
        String id = args[optionalId].toLowerCase(Locale.ROOT);
        if (id.length() < 4) throw new CommandException("ipclassic.error.prefix");
        PortalGroup match = null;
        for (var group : registry.groups()) {
            if (!group.id()
                .toString()
                .startsWith(id) || !registry.canEdit(player, group)) continue;
            if (match != null) throw new CommandException("ipclassic.error.prefix");
            match = group;
        }
        if (match == null) throw new CommandException("ipclassic.error.missing");
        return new Target(match, false);
    }

    @Override
    public List<String> addTabCompletionOptions(ICommandSender sender, String[] args) {
        if (args.length == 0) return List.of();
        if (args.length == 1) return getListOfStringsMatchingLastWord(args, COMMANDS);
        String action = canonical(args[0]);
        int i = args.length - 1;
        switch (action) {
            case "help" -> {
                if (i == 1) return getListOfStringsMatchingLastWord(args, COMMANDS);
            }
            case "probe" -> {
                if (i == 1)
                    return getListOfStringsMatchingLastWord(args, "north", "south", "east", "west", "up", "down");
                if (i <= 4) return getListOfStringsMatchingLastWord(args, "~");
            }
            case "make" -> {
                if (i == 1 || i == 2) return getListOfStringsMatchingLastWord(args, "2", "3", "4");
                if (i == 3) return dimensions(args);
                if (i <= 6) return getListOfStringsMatchingLastWord(args, "~");
                if (i <= 8) return getListOfStringsMatchingLastWord(args, "true", "false");
            }
            case "modify" -> {
                if (i == 1) return getListOfStringsMatchingLastWord(args, PROPERTIES);
                String key = args[1].toLowerCase(Locale.ROOT);
                if (i == 2 + propertyArgs(key)) return ids(sender, args);
                if (i > 2 + propertyArgs(key)) return List.of();
                return switch (key) {
                    case "size" -> getListOfStringsMatchingLastWord(args, "2", "3", "4");
                    case "scale" -> getListOfStringsMatchingLastWord(args, "0.5", "1", "2");
                    case "destination" -> i == 2 ? dimensions(args) : getListOfStringsMatchingLastWord(args, "~");
                    case "rotation" -> i == 2 ? getListOfStringsMatchingLastWord(args, "x", "y", "z")
                        : getListOfStringsMatchingLastWord(args, "0", "90", "180", "270");
                    case "shape" -> getListOfStringsMatchingLastWord(
                        args,
                        "rectangle",
                        "ellipse",
                        "arch",
                        "diamond",
                        "octagon",
                        "ring",
                        "ring=45",
                        "arc",
                        "arc=90",
                        "arc=-135",
                        "cylinder",
                        "cylinder=-360",
                        "frameless",
                        "frameless=6");
                    case "edge" -> getListOfStringsMatchingLastWord(args, "auto", "off", "outline", "ember");
                    case "facing" -> getListOfStringsMatchingLastWord(
                        args,
                        "north",
                        "south",
                        "east",
                        "west",
                        "up",
                        "down");
                    default -> getListOfStringsMatchingLastWord(args, "true", "false");
                };
            }
            case "move" -> {
                if (i == 1) return getListOfStringsMatchingLastWord(args, "origin", "exit", "~");
                int id = ("origin".equals(args[1]) || "exit".equals(args[1])) ? 5 : 4;
                if (i == id) return ids(sender, args);
                if (i < id) return getListOfStringsMatchingLastWord(args, "~");
            }
            case "info", "remove" -> {
                if (i == 1) return ids(sender, args);
            }
        }
        return List.of();
    }

    private static List<String> dimensions(String[] args) {
        return getListOfStringsFromIterableMatchingLastWord(
            args,
            Arrays.stream(DimensionManager.getStaticDimensionIDs())
                .sorted()
                .map(String::valueOf)
                .toList());
    }

    private static List<String> ids(ICommandSender sender, String[] args) {
        if (!(sender instanceof EntityPlayer player)) return List.of();
        PortalRegistry registry = PortalRegistry.get(player.worldObj);
        return getListOfStringsFromIterableMatchingLastWord(
            args,
            registry.groups()
                .stream()
                .filter(group -> registry.canEdit(player, group))
                .map(PortalEdit::shortId)
                .toList());
    }
}
