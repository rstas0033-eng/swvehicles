package dev.noen.swvehicles.client;

import dev.noen.swvehicles.CloneEntity;
import dev.noen.swvehicles.Kind;
import dev.noen.swvehicles.SWVehicles;
import dev.noen.swvehicles.VehicleEntity;
import dev.noen.swvehicles.VehiclePart;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Собирает данные из игры и отдаёт их в HudPaint. */
@Mod.EventBusSubscriber(modid = SWVehicles.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class Hud {
    private static final class Screen implements HudPaint.Canvas {
        private final GuiGraphics g;
        Screen(GuiGraphics g) { this.g = g; }
        @Override public void fill(int x1, int y1, int x2, int y2, int argb) { g.fill(x1, y1, x2, y2, argb); }
        @Override public void text(String s, int x, int y, int argb) { g.drawString(Minecraft.getInstance().font, s, x, y, argb); }
        @Override public int width(String s) { return Minecraft.getInstance().font.width(s); }
        @Override public void big(String s, int x, int y, float scale, int argb) {
            g.pose().pushPose();
            g.pose().translate(x, y, 0);
            g.pose().scale(scale, scale, 1);
            g.drawString(Minecraft.getInstance().font, s, 0, 0, argb);
            g.pose().popPose();
        }
    }

    private static String tr(String key, Object... args) { return Component.translatable(key, args).getString(); }

    @SubscribeEvent
    public static void register(RegisterGuiOverlaysEvent e) {
        e.registerAboveAll("hud", (gui, graphics, partial, width, height) -> draw(graphics, partial, width, height));
    }

    private static void draw(GuiGraphics graphics, float partial, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.options.renderDebug || mc.player == null || mc.level == null) return;
        Screen canvas = new Screen(graphics);
        float time = (mc.player.tickCount + partial) / 20f;
        int cx = width / 2, cy = height / 2;

        if (mc.player.getVehicle() instanceof VehicleEntity v) {
            boolean pilot = v.getControllingPassenger() == mc.player;
            double speed = Math.sqrt(v.distanceToSqr(v.xOld, v.yOld, v.zOld)) * 20;
            int ground = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, v.getBlockX(), v.getBlockZ());
            HudPaint.vehicle(canvas, width, height, new HudPaint.Vehicle(
                    v.getName().getString(), tr("hud.swvehicles.seat", v.seatOf(mc.player) + 1, v.seats.length),
                    v.hull(), v.kind.health, v.shield(), v.kind.maxShield(), v.heat(), v.overheated(), pilot,
                    tr("hud.swvehicles.heat"), tr("hud.swvehicles.overheat"), abilities(mc, v, pilot)), time);
            if (pilot) {
                HudPaint.reticle(canvas, cx, cy, v.overheated(),
                        tr("hud.swvehicles.speed", String.format(Locale.ROOT, "%.0f", speed)),
                        tr("hud.swvehicles.alt", Math.max(0, (int) Math.round(v.getY() - ground))));
            }
        } else {
            target(canvas, mc.crosshairPickEntity, cx, cy, time);
        }
        squad(canvas, mc, time);
    }

    private static String key(KeyMapping mapping) {
        String name = mapping.getTranslatedKeyMessage().getString();
        return name.length() > 3 ? name.substring(0, 3) : name;
    }

    private static List<HudPaint.Ability> abilities(Minecraft mc, VehicleEntity v, boolean pilot) {
        List<HudPaint.Ability> out = new ArrayList<>();
        if (pilot) {
            String special = v.kind == Kind.ETA2 ? "roll" : v.kind == Kind.YWING ? "bomb" : v.kind == Kind.ARC170 ? "torpedo" : null;
            if (special != null) {
                out.add(new HudPaint.Ability(special, key(ClientSetup.SPECIAL), tr("hud.swvehicles." + special), v.specialWait(), false));
            }
            out.add(new HudPaint.Ability("boost", key(ClientSetup.BOOST), tr("hud.swvehicles.boost"), 0, v.inBoost));
            out.add(new HudPaint.Ability("doors", key(ClientSetup.TOGGLE), tr("hud.swvehicles.doors"), 0, v.isOpen()));
        }
        out.add(new HudPaint.Ability("seat", key(ClientSetup.SEAT), tr("hud.swvehicles.change_seat"), 0, false));
        return out;
    }

    /** Пилоту не мешают хотбар, сердечки и обычный прицел: внизу панель техники. */
    @Mod.EventBusSubscriber(modid = SWVehicles.ID, value = Dist.CLIENT)
    public static final class HideVanilla {
        private static final Set<VanillaGuiOverlay> HIDDEN = EnumSet.of(VanillaGuiOverlay.HOTBAR, VanillaGuiOverlay.CROSSHAIR,
                VanillaGuiOverlay.PLAYER_HEALTH, VanillaGuiOverlay.ARMOR_LEVEL, VanillaGuiOverlay.FOOD_LEVEL,
                VanillaGuiOverlay.AIR_LEVEL, VanillaGuiOverlay.MOUNT_HEALTH, VanillaGuiOverlay.EXPERIENCE_BAR,
                VanillaGuiOverlay.ITEM_NAME);

        @SubscribeEvent
        public static void hide(RenderGuiOverlayEvent.Pre e) {
            LocalPlayer p = Minecraft.getInstance().player;
            if (p == null || !(p.getVehicle() instanceof VehicleEntity v) || v.getControllingPassenger() != p) return;
            for (VanillaGuiOverlay overlay : HIDDEN) {
                if (overlay.id().equals(e.getOverlay().id())) e.setCanceled(true);
            }
        }
    }

    private static void target(HudPaint.Canvas canvas, Entity looked, int cx, int cy, float time) {
        if (looked instanceof VehiclePart part) looked = part.getParent();
        if (looked instanceof VehicleEntity v) {
            HudPaint.target(canvas, cx, cy, new HudPaint.Unit(v.getName().getString(), "",
                    v.hull(), v.kind.health, v.shield(), v.kind.maxShield(),
                    tr("hud.swvehicles.hull"), tr("hud.swvehicles.shield")), time);
        } else if (looked instanceof CloneEntity c) {
            HudPaint.target(canvas, cx, cy, unit(c, tr("item.swvehicles." + c.weapon().id)), time);
        }
    }

    private static HudPaint.Unit unit(CloneEntity c, String sub) {
        return new HudPaint.Unit(c.getName().getString(), sub, c.getHealth(), c.getMaxHealth(),
                c.plating(), CloneEntity.MAX_PLATING, tr("hud.swvehicles.health"), tr("hud.swvehicles.armor"));
    }

    private static void squad(HudPaint.Canvas canvas, Minecraft mc, float time) {
        List<CloneEntity> mine = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof CloneEntity c && c.isAlive() && c.ownedBy(mc.player)) mine.add(c);
        }
        mine.sort(Comparator.comparingDouble((CloneEntity c) -> c.distanceToSqr(mc.player)));
        List<HudPaint.Unit> units = new ArrayList<>();
        for (CloneEntity c : mine.subList(0, Math.min(5, mine.size()))) {
            units.add(unit(c, tr("hud.swvehicles.order." + c.shownOrder().name().toLowerCase(Locale.ROOT))));
        }
        HudPaint.squad(canvas, tr("hud.swvehicles.squad", mine.size()), units, time);
    }
}
