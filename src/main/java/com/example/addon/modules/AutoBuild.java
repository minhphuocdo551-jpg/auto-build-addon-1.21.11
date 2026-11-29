package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.pathing.PathManagers;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.block.StairsBlock;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.state.property.DirectionProperty;
import net.minecraft.state.property.Property;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Auto Build: tu di (Baritone) + tu dat (Easy Place) schematic Litematica tung tang tu duoi len.
 * Cach dung: load schematic, chon placement trong Litematica, bat module.
 */
public class AutoBuild extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgWalk = settings.createGroup("Walk");
    private final SettingGroup sgEasy = settings.createGroup("Easy Place");

    // ---- General ----
    private final Setting<Integer> range = sgGeneral.add(new IntSetting.Builder()
        .name("range").description("Tam dat block.").defaultValue(4).range(1, 6).sliderMax(6).build());

    private final Setting<Integer> blocksPerTick = sgGeneral.add(new IntSetting.Builder()
        .name("blocks-per-tick").defaultValue(1).range(1, 8).sliderMax(8).build());

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay").description("So tick giua moi dot dat.").defaultValue(1).range(0, 20).sliderMax(20).build());

    private final Setting<Boolean> autoNextLayer = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-next-layer").description("Xong tang thi tu len tang tren.").defaultValue(true).build());

    private final Setting<Boolean> requireSupport = sgGeneral.add(new BoolSetting.Builder()
        .name("require-support").description("Chi dat khi co block ke ben.").defaultValue(true).build());

    private final Setting<Boolean> creativePick = sgGeneral.add(new BoolSetting.Builder()
        .name("creative-pick").description("Creative: tu lay block vao hotbar.").defaultValue(false).build());

    // ---- Walk ----
    private final Setting<Boolean> autoWalk = sgWalk.add(new BoolSetting.Builder()
        .name("auto-walk").description("Tu di toi cho con thieu bang Baritone.").defaultValue(true).build());

    private final Setting<Boolean> stopWhenDone = sgWalk.add(new BoolSetting.Builder()
        .name("stop-pathing-on-finish").defaultValue(true).build());

    // ---- Easy Place ----
    public enum PlaceMode { Rotate, ProtocolV2, Normal }

    private final Setting<PlaceMode> placeMode = sgEasy.add(new EnumSetting.Builder<PlaceMode>()
        .name("place-mode")
        .description("Rotate: xoay dau theo huong block (chay moi server). ProtocolV2: Easy Place qua hitVec (can Carpet/plugin Paper). Normal: dat thang.")
        .defaultValue(PlaceMode.Rotate).build());

    private int currentY = Integer.MIN_VALUE;
    private int maxY;
    private int timer;
    private int stuckTicks;
    private boolean warnedMaterial;

    public AutoBuild() {
        super(AddonTemplate.CATEGORY, "auto-build", "Tu di va build Litematica theo tung tang bang Easy Place.");
    }

    @Override
    public void onActivate() {
        SchematicPlacement placement = DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
        if (placement == null) {
            error("Chua chon schematic placement trong Litematica.");
            toggle();
            return;
        }
        var box = placement.getEclosingBox();
        currentY = box.minY;
        maxY = box.maxY;
        timer = 0;
        stuckTicks = 0;
        warnedMaterial = false;
        info("Bat dau build tu Y=%d den Y=%d", currentY, maxY);
    }

    @Override
    public void onDeactivate() {
        if (autoWalk.get() && PathManagers.get().isPathing()) PathManagers.get().stop();
        currentY = Integer.MIN_VALUE;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null || currentY == Integer.MIN_VALUE) return;
        if (timer-- > 0) return;
        timer = delay.get();

        WorldSchematic schematic = SchematicWorldHandler.getSchematicWorld();
        SchematicPlacement placement = DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
        if (schematic == null || placement == null) return;
        var box = placement.getEclosingBox();

        // Quet tang hien tai
        List<BlockPos> remaining = new ArrayList<>();   // con thieu (moi khoang cach)
        List<BlockPos> inRange = new ArrayList<>();     // thieu va trong tam
        double r2 = range.get() * range.get();
        Vec3d eye = mc.player.getEyePos();

        for (int x = box.minX; x <= box.maxX; x++) {
            for (int z = box.minZ; z <= box.maxZ; z++) {
                BlockPos pos = new BlockPos(x, currentY, z);
                BlockState want = schematic.getBlockState(pos);
                if (want.isAir()) continue;
                BlockState have = mc.world.getBlockState(pos);
                if (have.getBlock() == want.getBlock()) continue; // da dung loai block
                if (!have.isReplaceable()) continue;              // dang co vat can khac
                remaining.add(pos);
                if (Vec3d.ofCenter(pos).squaredDistanceTo(eye) <= r2) inRange.add(pos);
            }
        }

        // Het viec o tang nay -> len tang
        if (remaining.isEmpty()) {
            if (autoNextLayer.get() && currentY < maxY) {
                currentY++;
                stuckTicks = 0;
                info("Len tang Y=%d", currentY);
            } else if (currentY >= maxY) {
                info("Build xong!");
                if (stopWhenDone.get() && PathManagers.get().isPathing()) PathManagers.get().stop();
                toggle();
            }
            return;
        }

        // Dat block trong tam
        inRange.sort(Comparator.comparingDouble(p -> Vec3d.ofCenter(p).squaredDistanceTo(eye)));
        int placed = 0;
        for (BlockPos pos : inRange) {
            if (placed >= blocksPerTick.get()) break;
            if (tryPlace(pos, schematic.getBlockState(pos))) placed++;
        }

        // Khong dat duoc gi -> di toi cho gan nhat
        if (placed == 0) {
            stuckTicks++;
            if (autoWalk.get() && !PathManagers.get().isPathing()) {
                BlockPos target = remaining.stream()
                    .min(Comparator.comparingDouble(p -> p.getSquaredDistance(mc.player.getPos())))
                    .orElse(null);
                if (target != null) PathManagers.get().moveTo(target, true);
            }
            if (stuckTicks > 200 && !warnedMaterial) {
                warning("Khong dat duoc block o tang Y=%d. Thieu vat lieu hoac khong co block de tua?", currentY);
                warnedMaterial = true;
            }
        } else {
            stuckTicks = 0;
            warnedMaterial = false;
        }
    }

    private boolean tryPlace(BlockPos pos, BlockState want) {
        Direction side = null; // huong tu pos toi block de tua
        if (requireSupport.get()) {
            for (Direction d : Direction.values()) {
                BlockState n = mc.world.getBlockState(pos.offset(d));
                if (!n.isAir() && !n.isReplaceable()) {
                    side = d;
                    break;
                }
            }
            if (side == null) return false;
        }

        Block block = want.getBlock();
        FindItemResult item = InvUtils.findInHotbar(block.asItem());
        if (!item.found()) {
            if (creativePick.get() && mc.player.getAbilities().creativeMode) {
                mc.interactionManager.clickCreativeStack(
                    block.asItem().getDefaultStack(), 36 + mc.player.getInventory().selectedSlot);
                item = InvUtils.findInHotbar(block.asItem());
            } else {
                FindItemResult inv = InvUtils.find(block.asItem());
                if (!inv.found()) return false;
                InvUtils.move().from(inv.slot()).toHotbarSlot(mc.player.getInventory().selectedSlot);
                return false; // dat o tick sau
            }
        }
        if (item.found()) InvUtils.swap(item.slot(), false);

        BlockPos neighbor = side != null ? pos.offset(side) : pos;
        Direction clickFace = side != null ? side.getOpposite() : Direction.UP;

        Vec3d hit = Vec3d.ofCenter(neighbor).add(
            clickFace.getOffsetX() * 0.5, clickFace.getOffsetY() * 0.5, clickFace.getOffsetZ() * 0.5);

        final Vec3d finalHit;
        if (placeMode.get() == PlaceMode.ProtocolV2) {
            // Litematica/Carpet: hitVec.x = pos.x + 2 + protocolValue
            finalHit = new Vec3d(pos.getX() + 2 + encodeProtocol(want), hit.y, hit.z);
        } else {
            finalHit = hit;
        }
        final BlockPos fNeighbor = neighbor;
        final Direction fFace = clickFace;
        Runnable click = () -> mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND,
            new BlockHitResult(finalHit, fFace, fNeighbor, false));

        Direction look = placeMode.get() == PlaceMode.Rotate ? lookDirectionFor(want) : null;
        if (look != null) {
            float yaw = look.getAxis().isHorizontal() ? look.asRotation() : mc.player.getYaw();
            float pitch = look == Direction.UP ? -90f : look == Direction.DOWN ? 90f : 0f;
            Rotations.rotate(yaw, pitch, click);
        } else {
            click.run();
        }
        mc.player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    /**
     * Huong nguoi choi can nhin de block ra dung huong (heuristic).
     * Stairs/fence gate: facing = huong nhin. Cac block con lai (lo, ruong, dropper...): facing doi dien huong nhin.
     * Tra ve null neu block khong co thuoc tinh facing.
     */
    private Direction lookDirectionFor(BlockState state) {
        for (Property<?> p : state.getProperties()) {
            if (p instanceof DirectionProperty dp && p.getName().equals("facing")) {
                Direction f = state.get(dp);
                boolean sameAsLook = state.getBlock() instanceof StairsBlock || state.getBlock() instanceof FenceGateBlock;
                return sameAsLook ? f : f.getOpposite();
            }
        }
        return null;
    }

    /** Ma hoa Litematica easy place protocol v2: 4 bit dau la facing, tiep theo la cac property khac. */
    private int encodeProtocol(BlockState state) {
        Direction facing = null;
        for (Property<?> p : state.getProperties()) {
            if (p instanceof DirectionProperty dp && p.getName().equals("facing")) facing = state.get(dp);
        }
        int value = (facing != null ? facing.getId() : 6) & 0xF;

        int shift = 4;
        for (Property<?> p : state.getProperties()) {
            String n = p.getName();
            if (n.equals("facing") || n.equals("waterlogged") || n.equals("powered")) continue;
            List<?> values = new ArrayList<>(p.getValues());
            int bits = 32 - Integer.numberOfLeadingZeros(values.size() - 1);
            if (bits <= 0 || shift + bits > 20) continue;
            value |= (values.indexOf(state.get(p)) & ((1 << bits) - 1)) << shift;
            shift += bits;
        }
        return value;
    }

    @Override
    public String getInfoString() {
        return currentY == Integer.MIN_VALUE ? null : "Y=" + currentY;
    }
}
