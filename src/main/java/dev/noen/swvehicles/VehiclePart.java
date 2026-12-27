package dev.noen.swvehicles;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.entity.PartEntity;

/** Один кусок коллизии корпуса: на нём можно стоять, клики и урон уходят технике. */
public class VehiclePart extends PartEntity<VehicleEntity> {
    public final float[] box;
    private final EntityDimensions size;

    public VehiclePart(VehicleEntity parent, float[] box) {
        super(parent);
        this.box = box;
        float scale = parent.kind.scale / 16f;
        this.size = EntityDimensions.scalable(box[3] * scale, box[4] * scale);
        refreshDimensions();
    }

    /** Ставит кусок по положению и наклону корпуса. */
    public void follow() {
        var p = getParent().toWorld(new float[]{box[0], box[1], box[2]});
        xo = xOld = getX();
        yo = yOld = getY();
        zo = zOld = getZ();
        setPos(p.x, p.y, p.z);
    }

    @Override public EntityDimensions getDimensions(Pose pose) { return size; }
    @Override public boolean canBeCollidedWith() { return !getParent().isRemoved(); }
    @Override public boolean isPickable() { return !getParent().isRemoved(); }
    @Override public boolean is(Entity other) { return this == other || getParent() == other; }
    /** Пассажиры не "цепляют" прицелом и коллизией собственную машину. */
    @Override public Entity getRootVehicle() { return getParent(); }
    @Override public ItemStack getPickResult() { return getParent().getPickResult(); }
    @Override public boolean shouldBeSaved() { return false; }

    @Override
    public boolean hurt(DamageSource source, float amount) { return getParent().hurt(source, amount); }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) { return getParent().interact(player, hand); }

    @Override protected void defineSynchedData() {}
    @Override protected void readAdditionalSaveData(CompoundTag tag) {}
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
}
