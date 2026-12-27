package dev.noen.swvehicles.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.noen.swvehicles.Kind;
import dev.noen.swvehicles.SWVehicles;
import dev.noen.swvehicles.Weapon;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import dev.noen.swvehicles.Clone;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = SWVehicles.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {
    public static final KeyMapping FIRE = key("fire", GLFW.GLFW_KEY_R);
    public static final KeyMapping TOGGLE = key("toggle", GLFW.GLFW_KEY_G);
    public static final KeyMapping SPECIAL = key("special", GLFW.GLFW_KEY_B);
    public static final KeyMapping SEAT = key("seat", GLFW.GLFW_KEY_N);
    public static final KeyMapping DOWN = key("down", GLFW.GLFW_KEY_C);
    public static final KeyMapping BOOST = key("boost", GLFW.GLFW_KEY_V);

    private static KeyMapping key(String name, int code) {
        return new KeyMapping("key.swvehicles." + name, InputConstants.Type.KEYSYM, code, "key.categories.swvehicles");
    }

    @SubscribeEvent
    public static void keys(RegisterKeyMappingsEvent e) {
        e.register(FIRE);
        e.register(TOGGLE);
        e.register(SPECIAL);
        e.register(SEAT);
        e.register(DOWN);
        e.register(BOOST);
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        for (Clone c : Clone.values()) {
            e.registerEntityRenderer(SWVehicles.CLONES.get(c).get(), CloneRenderer::new);
        }
        for (Kind k : Kind.values()) {
            e.registerEntityRenderer(SWVehicles.TYPES.get(k).get(), VehicleRenderer::new);
        }
    }

    /** Загружаем модели и текстуры при входе в мир, чтобы не было фриза при первом появлении. */
    @Mod.EventBusSubscriber(modid = SWVehicles.ID, value = Dist.CLIENT)
    public static final class Preload {
        @SubscribeEvent
        public static void login(ClientPlayerNetworkEvent.LoggingIn e) {
            var textures = Minecraft.getInstance().getTextureManager();
            for (Kind k : Kind.values()) {
                VehicleModel.get(k);
                textures.getTexture(new ResourceLocation(SWVehicles.ID, "textures/entity/" + k.id + ".png"));
            }
            for (Clone c : Clone.values()) {
                VehicleModel.get(c.id, "clone");
                textures.getTexture(new ResourceLocation(SWVehicles.ID, "textures/entity/" + c.id + ".png"));
            }
            for (Weapon w : Weapon.values()) {
                VehicleModel.get(w.id, null);
                if (w.dual()) VehicleModel.get(w.id + "_left", null);
                textures.getTexture(new ResourceLocation(SWVehicles.ID, "textures/entity/" + w.texture + ".png"));
            }
        }
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent e) {
        e.registerReloadListener((ResourceManagerReloadListener) manager -> VehicleModel.clearCache());
    }
}
