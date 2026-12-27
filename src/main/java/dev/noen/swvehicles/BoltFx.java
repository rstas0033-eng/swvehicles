package dev.noen.swvehicles;

import dev.noen.swvehicles.client.BoltRenderer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import java.util.function.Supplier;

/** Видимый болт: сервер считает урон сам, клиент по этому пакету только рисует. */
public record BoltFx(double x, double y, double z, float vx, float vy, float vz,
                     int life, float gravity, int color, float size, int shooter) {
    public static final int BLUE = 0x2E8BFF, ORANGE = 0xFF8A1E;

    public static void send(Entity shooter, Vec3 from, Vec3 velocity, int life, float gravity, int color, float size) {
        SWVehicles.NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> shooter),
                new BoltFx(from.x, from.y, from.z, (float) velocity.x, (float) velocity.y, (float) velocity.z,
                        life, gravity, color, size, shooter.getId()));
    }

    static void encode(BoltFx m, FriendlyByteBuf buf) {
        buf.writeDouble(m.x).writeDouble(m.y).writeDouble(m.z);
        buf.writeFloat(m.vx).writeFloat(m.vy).writeFloat(m.vz);
        buf.writeVarInt(m.life);
        buf.writeFloat(m.gravity);
        buf.writeInt(m.color);
        buf.writeFloat(m.size);
        buf.writeVarInt(m.shooter);
    }

    static BoltFx decode(FriendlyByteBuf buf) {
        return new BoltFx(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readVarInt(), buf.readFloat(), buf.readInt(), buf.readFloat(), buf.readVarInt());
    }

    static void handle(BoltFx m, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> BoltRenderer.add(m)));
        ctx.get().setPacketHandled(true);
    }
}
