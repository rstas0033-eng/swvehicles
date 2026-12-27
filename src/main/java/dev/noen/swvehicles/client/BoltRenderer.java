package dev.noen.swvehicles.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.noen.swvehicles.BoltFx;
import dev.noen.swvehicles.CloneEntity;
import dev.noen.swvehicles.SWVehicles;
import dev.noen.swvehicles.VehicleEntity;
import dev.noen.swvehicles.VehiclePart;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Болты как в фильмах: белое ядро и цветное свечение. Рисуются без освещения, поэтому светятся в темноте. */
@Mod.EventBusSubscriber(modid = SWVehicles.ID, value = Dist.CLIENT)
public final class BoltRenderer {
    private static final class Bolt {
        Vec3 pos, vel;
        final BoltFx fx;
        int age;
        double travelled;
        boolean done;

        Bolt(BoltFx fx) {
            this.fx = fx;
            this.pos = new Vec3(fx.x(), fx.y(), fx.z());
            this.vel = new Vec3(fx.vx(), fx.vy(), fx.vz());
        }
    }

    private static final List<Bolt> BOLTS = new ArrayList<>();

    public static void add(BoltFx fx) {
        if (BOLTS.size() < 400) BOLTS.add(new Bolt(fx));
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            BOLTS.clear();
            return;
        }
        if (mc.isPaused()) return;
        for (Iterator<Bolt> it = BOLTS.iterator(); it.hasNext(); ) {
            Bolt b = it.next();
            if (b.done || ++b.age > b.fx.life()) {
                it.remove();
                continue;
            }
            b.vel = b.vel.add(0, -b.fx.gravity(), 0);
            Vec3 to = b.pos.add(b.vel);
            Entity shooter = mc.level.getEntity(b.fx.shooter());
            if (shooter != null) {
                HitResult block = mc.level.clip(new ClipContext(b.pos, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, shooter));
                if (block.getType() != HitResult.Type.MISS) {
                    to = block.getLocation();
                    b.done = true;
                }
                EntityHitResult hit = ProjectileUtil.getEntityHitResult(mc.level, shooter, b.pos, to,
                        new AABB(b.pos, to).inflate(1), target -> blocksBolt(shooter, target));
                if (hit != null) {
                    to = hit.getLocation();
                    b.done = true;
                }
            }
            b.travelled += b.pos.distanceTo(to);
            b.pos = to;
        }
    }

    /** Свои пассажиры и корпус болт не останавливают. */
    private static boolean blocksBolt(Entity shooter, Entity target) {
        if (!target.isPickable() || target == shooter || target.getVehicle() == shooter) return false;
        if (target instanceof VehiclePart p) return p.getParent() != shooter && p.getParent() != shooter.getVehicle();
        if (shooter instanceof CloneEntity && (target instanceof CloneEntity || target instanceof Player)) return false;
        if (shooter instanceof VehicleEntity v && target == v.getControllingPassenger()) return false;
        return target instanceof LivingEntity || target instanceof VehicleEntity;
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || BOLTS.isEmpty()) return;
        Vec3 camera = e.getCamera().getPosition();
        PoseStack stack = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        VertexConsumer out = buffers.getBuffer(RenderType.lightning());
        stack.pushPose();
        stack.translate(-camera.x, -camera.y, -camera.z);
        Matrix4f m = stack.last().pose();
        float partial = e.getPartialTick();
        for (Bolt b : BOLTS) {
            // b.pos - конец текущего тика, поэтому голова догоняет его по partial
            Vec3 dir = b.vel.normalize();
            double step = b.vel.length();
            double travelled = b.travelled - (1 - partial) * step;
            if (travelled <= 0) continue;
            Vec3 head = b.pos.subtract(dir.scale((1 - partial) * step));
            float size = b.fx.size();
            Vec3 tail = head.subtract(dir.scale(Math.min(travelled, 2.6 * size)));
            int color = b.fx.color();
            ribbon(out, m, camera, tail, head, 0.22f * size, color, 45);
            ribbon(out, m, camera, tail, head, 0.11f * size, color, 140);
            ribbon(out, m, camera, tail, head, 0.035f * size, 0xFFFFFF, 255);
            glow(out, m, camera, head, 0.16f * size, color, 110); // виден и когда болт летит прямо от камеры
        }
        stack.popPose();
        buffers.endBatch(RenderType.lightning());
    }

    private static void ribbon(VertexConsumer out, Matrix4f m, Vec3 camera, Vec3 a, Vec3 b, float width, int color, int alpha) {
        Vec3 side = b.subtract(a).cross(camera.subtract(a.add(b).scale(0.5)));
        if (side.lengthSqr() < 1e-8) return;
        side = side.normalize().scale(width / 2);
        quad(out, m, a.add(side), b.add(side), b.subtract(side), a.subtract(side), color, alpha);
    }

    private static void glow(VertexConsumer out, Matrix4f m, Vec3 camera, Vec3 at, float radius, int color, int alpha) {
        Vec3 view = camera.subtract(at).normalize();
        Vec3 right = view.cross(new Vec3(0, 1, 0));
        right = (right.lengthSqr() < 1e-6 ? new Vec3(1, 0, 0) : right.normalize()).scale(radius);
        Vec3 up = right.cross(view);
        quad(out, m, at.add(right), at.add(up), at.subtract(right), at.subtract(up), color, alpha);
    }

    /** Обе стороны, чтобы грань не отсекалась. */
    private static void quad(VertexConsumer out, Matrix4f m, Vec3 a, Vec3 b, Vec3 c, Vec3 d, int color, int alpha) {
        for (Vec3 v : new Vec3[]{a, b, c, d, d, c, b, a}) {
            out.vertex(m, (float) v.x, (float) v.y, (float) v.z)
                    .color(color >> 16 & 255, color >> 8 & 255, color & 255, alpha).endVertex();
        }
    }
}
