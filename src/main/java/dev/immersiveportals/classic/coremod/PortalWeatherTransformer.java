package dev.immersiveportals.classic.coremod;

import java.util.Set;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

public class PortalWeatherTransformer {

    private static final String WORLD = "net/minecraft/world/World";
    private static final String W = "L" + WORLD + ";";
    private static final String BIOME = "net/minecraft/world/biome/BiomeGenBase";
    private static final String B = "L" + BIOME + ";";
    private static final String OBJECT = "Ljava/lang/Object;";
    private static final String PATH = "dev/immersiveportals/classic/portal/PortalWeatherPath";
    private static final String P = "L" + PATH + ";";
    private static final String ORIGINS = "dev/immersiveportals/classic/compat/WeatherOrigins";
    private static final Set<String> SITES = Set.of(
        "canBlockSeeTheSky",
        "func_72937_j",
        "getPrecipitationHeight",
        "func_72874_g",
        "isRaining",
        "func_72896_J",
        "func_76059_o",
        "isThundering",
        "func_72911_I",
        "func_76061_m",
        "isDaytime",
        "func_72935_r",
        "getRainStrength",
        "func_72867_j",
        "rainingStrength",
        "field_73004_o",
        "skylightSubtracted",
        "field_73008_k");
    private static final Set<String> SUBJECTS = Set.of(
        "net/minecraft/tileentity/TileEntity",
        "net/minecraft/entity/Entity",
        "net/minecraft/entity/EntityLivingBase",
        "net/minecraft/entity/player/EntityPlayer",
        "net/minecraft/entity/player/EntityPlayerMP",
        "gregtech/api/interfaces/tileentity/IGregTechTileEntity",
        "gregtech/api/interfaces/tileentity/ICoverable",
        "forestry/api/apiculture/IBeeHousing");

    private PortalWeatherTransformer() {}

    public static void register(Set<String> names) {
        names.addAll(SITES);
    }

    private static boolean world(String owner) {
        return owner.equals(WORLD) || owner.equals("net/minecraft/world/WorldServer")
            || owner.equals("net/minecraft/client/multiplayer/WorldClient");
    }

    private static boolean dedicated(String owner, String method) {
        if (owner.startsWith("com/gtnewhorizons/angelica/") || method.startsWith("ipclassic$")) return true;
        return switch (owner) {
            case "gregtech/api/metatileentity/BaseMetaTileEntity" -> method.equals("handleRainExposure")
                || method.equals("isRainExposed");
            case "gregtech/common/tileentities/generators/MTELightningRod" -> method.equals("onPostTick");
            case "gregtech/common/covers/CoverDrain" -> method.equals("doCoverThings");
            case "forestry/farming/multiblock/FarmHydrationManager" -> method.equals("updateServer");
            case "forestry/factory/tiles/TileMillRainmaker" -> true;
            case "mods/railcraft/common/blocks/machine/alpha/TileTankWater" -> method.equals("updateEntity")
                || method.equals("func_145845_h");
            case "tterrag/wailaplugins/plugins/WaterTankRateCalculator" -> true;
            case "buildcraft/builders/TileQuarry" -> method.equals("updateEntity") || method.equals("func_145845_h");
            case "com/sinthoras/hydroenergy/blocks/HEHydroDamTileEntity" -> method.equals("onRunningTick");
            default -> false;
        };
    }

    private record Origin(int subject, int x) {

        private static Origin find(MethodNode method) {
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (op instanceof MethodInsnNode call && call.owner.equals("net/minecraft/world/storage/WorldInfo")
                    && switch (call.name) {
                    case "setRaining", "func_76084_b", "setThundering", "func_76069_a", "setRainTime", "func_76080_g", "setThunderTime", "func_76090_f" -> true;
                    default -> false;
                    }) return null;
            }
            boolean instance = (method.access & Opcodes.ACC_STATIC) == 0;
            int slot = instance ? 1 : 0;
            int subject = instance ? 0 : -1;
            var args = Type.getArgumentTypes(method.desc);
            for (int i = 0; i < args.length; i++) {
                var arg = args[i];
                if (arg.getSort() == Type.OBJECT) {
                    if (world(arg.getInternalName()) && i + 3 < args.length
                        && args[i + 1].equals(Type.INT_TYPE)
                        && args[i + 2].equals(Type.INT_TYPE)
                        && args[i + 3].equals(Type.INT_TYPE))
                        return stable(method, slot + 1, slot + 3) ? new Origin(-1, slot + 1) : null;
                    if (SUBJECTS.contains(arg.getInternalName())) subject = slot;
                }
                slot += arg.getSize();
            }
            return subject >= 0 && stable(method, subject, subject) ? new Origin(subject, -1) : null;
        }

        private static boolean stable(MethodNode method, int first, int last) {
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (op instanceof VarInsnNode store && op.getOpcode() >= Opcodes.ISTORE
                    && op.getOpcode() <= Opcodes.ASTORE) {
                    int width = op.getOpcode() == Opcodes.LSTORE || op.getOpcode() == Opcodes.DSTORE ? 2 : 1;
                    if (store.var <= last && store.var + width > first) return false;
                }
                if (!(op instanceof FrameNode frame)) continue;
                int slot = 0;
                for (var type : frame.local) {
                    if (slot > last) break;
                    if (slot >= first && Opcodes.TOP.equals(type)) return false;
                    slot += Opcodes.LONG.equals(type) || Opcodes.DOUBLE.equals(type) ? 2 : 1;
                }
                if (slot <= last) return false;
            }
            return true;
        }

        private boolean sameColumn(AbstractInsnNode op) {
            return x < 0 || op.getPrevious() instanceof VarInsnNode z && z.getOpcode() == Opcodes.ILOAD
                && z.var == x + 2
                && z.getPrevious() instanceof VarInsnNode left
                && left.getOpcode() == Opcodes.ILOAD
                && left.var == x;
        }

        private void push(InsnList ops) {
            if (x >= 0) {
                for (int i = x; i < x + 3; i++) ops.add(new VarInsnNode(Opcodes.ILOAD, i));
                ops.add(new MethodInsnNode(Opcodes.INVOKESTATIC, PATH, "trace", "(" + W + "III)" + P, false));
            } else {
                ops.add(new VarInsnNode(Opcodes.ALOAD, subject));
                ops.add(helper("sample", "(" + W + OBJECT + ")" + P));
            }
        }
    }

    private static MethodInsnNode helper(String name, String descriptor) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, ORIGINS, name, descriptor, false);
    }

    private static void climateReads(InsnList code, int subject) {
        for (var op = code.getFirst(); op != null; op = op.getNext()) {
            boolean climate = op instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD
                && field.owner.equals(BIOME)
                && (field.name.equals("rainfall") || field.name.equals("field_76751_G"));
            if (op instanceof MethodInsnNode call) {
                climate = call.getOpcode() == Opcodes.INVOKEVIRTUAL && call.owner.equals(BIOME) && switch (call.name) {
                    case "canSpawnLightningBolt", "func_76738_d", "getEnableSnow", "func_76746_c", "getIntRainfall", "func_76744_g" -> true;
                    default -> false;
                } || call.getOpcode() == Opcodes.INVOKESTATIC && call.name.equals("canRainOrSnow")
                    && call.desc.equals("(" + B + ")Z");
            }
            if (op instanceof TypeInsnNode type && type.getOpcode() == Opcodes.INSTANCEOF
                && type.desc.equals("net/minecraft/world/biome/BiomeGenDesert")
                && op.getPrevious() instanceof MethodInsnNode lookup
                && lookup.desc.equals("(II)" + B)) climate = true;
            if (!climate) continue;
            code.insertBefore(op, new VarInsnNode(Opcodes.ALOAD, subject));
            code.insertBefore(op, helper("climate", "(" + B + OBJECT + ")" + B));
        }
    }

    /*
     * Keep the original virtual call and its overrides. Only change the returned value for an anchored column.
     */
    public static boolean apply(ClassNode owner, MethodNode method) {
        if (method.name.startsWith("<") || dedicated(owner.name, method.name)) return false;
        var code = method.instructions;
        Origin origin = null;
        boolean changed = false;
        for (var op = code.getFirst(); op != null; op = op.getNext()) {
            AbstractInsnNode receiver = op;
            String name;
            String value;
            boolean partial = false;
            if (op instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKEVIRTUAL) {
                if (world(call.owner)) {
                    if (!SITES.contains(call.name)) continue;
                    if ((call.name.equals("canBlockSeeTheSky") || call.name.equals("func_72937_j"))
                        && call.desc.equals("(III)Z")) {
                        call.setOpcode(Opcodes.INVOKESTATIC);
                        call.owner = ORIGINS;
                        call.name = "sky";
                        call.desc = "(" + W + "III)Z";
                        changed = true;
                        continue;
                    }
                    if ((call.name.equals("getPrecipitationHeight") || call.name.equals("func_72874_g"))
                        && call.desc.equals("(II)I")) {
                        if (origin == null) origin = Origin.find(method);
                        if (origin == null || !origin.sameColumn(call)) continue;
                        boolean point = origin.x >= 0;
                        code.insertBefore(
                            call,
                            new VarInsnNode(
                                point ? Opcodes.ILOAD : Opcodes.ALOAD,
                                point ? origin.x + 1 : origin.subject));
                        call.setOpcode(Opcodes.INVOKESTATIC);
                        call.owner = ORIGINS;
                        call.name = "height";
                        call.desc = "(" + W + "II" + (point ? "I" : OBJECT) + ")I";
                        changed = true;
                        continue;
                    }
                } else if (call.owner.equals("net/minecraft/world/storage/WorldInfo")
                    && op.getPrevious() instanceof MethodInsnNode info
                    && world(info.owner)
                    && info.getOpcode() == Opcodes.INVOKEVIRTUAL
                    && info.desc.equals("()Lnet/minecraft/world/storage/WorldInfo;")) {
                        receiver = info;
                    } else continue;
                name = switch (call.name) {
                    case "isRaining", "func_72896_J", "func_76059_o" -> "rain";
                    case "isThundering", "func_72911_I", "func_76061_m" -> "thunder";
                    case "isDaytime", "func_72935_r" -> "day";
                    case "getRainStrength", "func_72867_j" -> "strength";
                    default -> null;
                };
                if (name == null) continue;
                partial = name.equals("strength");
                if (!call.desc.equals(partial ? "(F)F" : "()Z")) continue;
                value = partial ? "F" : "Z";
            } else if (op instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD
                && field.owner.equals("net/minecraft/world/WorldProvider")
                && (field.name.equals("hasNoSky") || field.name.equals("field_76576_e"))
                && op.getPrevious() instanceof FieldInsnNode provider
                && world(provider.owner)
                && provider.getOpcode() == Opcodes.GETFIELD
                && provider.desc.equals("Lnet/minecraft/world/WorldProvider;")) {
                    receiver = provider;
                    name = "noSky";
                    value = "Z";
                } else
                if (op instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD && world(field.owner)) {
                    name = switch (field.name) {
                        case "rainingStrength", "field_73004_o" -> "strength";
                        case "skylightSubtracted", "field_73008_k" -> "darkness";
                        default -> null;
                    };
                    if (name == null || !field.desc.equals(name.equals("strength") ? "F" : "I")) continue;
                    value = field.desc;
                } else continue;
            if (origin == null) origin = Origin.find(method);
            if (origin == null) continue;
            var before = new InsnList();
            if (partial) before.add(new InsnNode(Opcodes.SWAP));
            before.add(new InsnNode(Opcodes.DUP));
            origin.push(before);
            before.add(new InsnNode(Opcodes.SWAP));
            if (partial) {
                before.add(new InsnNode(Opcodes.DUP2_X1));
                before.add(new InsnNode(Opcodes.POP2));
            }
            code.insertBefore(receiver, before);
            code.insert(op, helper(name, "(" + P + value + ")" + value));
            changed = true;
        }
        if (changed) {
            if (origin != null && origin.subject >= 0) climateReads(code, origin.subject);
            method.maxStack += 4;
        }
        return changed;
    }
}
