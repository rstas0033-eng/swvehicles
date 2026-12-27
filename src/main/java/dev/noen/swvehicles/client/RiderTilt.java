package dev.noen.swvehicles.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.noen.swvehicles.SWVehicles;
import dev.noen.swvehicles.VehicleEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashSet;
import java.util.Set;

/** Пассажиры наклоняются и крутятся вместе с техникой вокруг точки сиденья. */
@Mod.EventBusSubscriber(modid = SWVehicles.ID, value = Dist.CLIENT)
public final class RiderTilt {
    private static final Set<Integer> PUSHED = new HashSet<>();
    public static void apply(PoseStack stack, VehicleEntity v, Entity rider, float partial) {
        // сидящий крутится вокруг бёдер (см. VehicleEntity.positionRider), стоящий - вокруг ступней
        float pivot = v.standing(rider) ? 0 : 0.65f;
        float yaw = 180 - Mth.rotLerp(partial, v.yRotO, v.getYRot());
        float roll = v.kind.rollPivot() == null ? 0 : v.attitude(partial)[0];
        stack.translate(0, pivot, 0);
        stack.mulPose(Axis.YP.rotationDegrees(yaw));
        stack.mulPose(Axis.XP.rotationDegrees(-Mth.lerp(partial, v.xRotO, v.getXRot())));
        stack.mulPose(Axis.ZP.rotationDegrees(roll));
        stack.mulPose(Axis.YP.rotationDegrees(-yaw));
        stack.translate(0, -pivot, 0);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void pre(RenderLivingEvent.Pre<?, ?> e) {
        if (e.getEntity().getVehicle() instanceof VehicleEntity v) {
            e.getPoseStack().pushPose();
            apply(e.getPoseStack(), v, e.getEntity(), e.getPartialTick());
            v.renderingRider = e.getEntity();
            if (v.standing(e.getEntity())) { // стоящий не "шагает" из-за движения машины
                e.getEntity().walkAnimation.update(0, 1);
                e.getEntity().walkAnimation.update(0, 1);
            }
            PUSHED.add(e.getEntity().getId());
        }
    }

    @SubscribeEvent
    public static void post(RenderLivingEvent.Post<?, ?> e) {
        if (PUSHED.remove(e.getEntity().getId())) e.getPoseStack().popPose();
        if (e.getEntity().getVehicle() instanceof VehicleEntity v) v.renderingRider = null;
    }

    /** Камера от первого лица кренится вместе с машиной. */
    @SubscribeEvent
    public static void camera(ViewportEvent.ComputeCameraAngles e) {
        Minecraft mc = Minecraft.getInstance();
        Entity viewer = e.getCamera().getEntity();
        if (mc.options.getCameraType().isFirstPerson() && viewer.getVehicle() instanceof VehicleEntity v
                && v.kind.rollPivot() != null) {
            e.setRoll(e.getRoll() - v.attitude((float) e.getPartialTick())[0]);
        }
    }
}
