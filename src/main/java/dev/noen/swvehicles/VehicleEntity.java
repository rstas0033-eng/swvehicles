package dev.noen.swvehicles;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.DamageTypeTags;
import net.minecraftforge.entity.PartEntity;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class VehicleEntity extends Entity {
    private static final EntityDataAccessor<Float> DAMAGE = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> OPEN = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Float> HEAT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> OVERHEAT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Float> SPECIAL_WAIT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> SHIELD = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private int lastHit = -200;
    private float prevYaw;
    /** Кто где сидит: id пассажира -> номер места. */
    private static final EntityDataAccessor<CompoundTag> SEATING = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.COMPOUND_TAG);
    public final float[][] seats;
    private final VehiclePart[] parts;
    /** Клиент: кого сейчас рисуют - чтобы стоячие пассажиры не принимали позу сидя. */
    public Entity renderingRider;
    private int lastBlast = -1;
    private static final byte EVENT_FIRE = 70, EVENT_SPECIAL = 71;

    public final Kind kind;

    // Ввод водителя, заполняется на клиенте (ClientEvents)
    public float inForward, inSide;
    public boolean inUp, inDown, inBoost;

    // Моменты начала анимаций (в тиках), только клиент; -1 = ещё не было
    public int openSince = -1, airSince = -1, boostSince = -1, fireSince = -1, specialSince = -1, deathSince = -1;
    public boolean wasOpen, wasAir, wasBoost, moving;
    /** Клиент: пройденный путь (колёса, шаги) и крен в градусах. */
    public float distance, distanceO, bank, bankO;

    private int cooldown, dying, specialCooldown, muzzle;

    private enum Shot { LASER, HEAVY, BOMB, TORPEDO }
    private static final class Bolt {
        Vec3 pos, vel; final Shot shot; final Player owner; int age;
        Bolt(Vec3 pos, Vec3 vel, Shot shot, Player owner) { this.pos = pos; this.vel = vel; this.shot = shot; this.owner = owner; }
    }
    /** Летящие снаряды, только сервер. */
    private final List<Bolt> bolts = new ArrayList<>();
    private int lerpSteps;
    private double lerpX, lerpY, lerpZ, lerpYaw, lerpPitch;

    public VehicleEntity(EntityType<?> type, Level level, Kind kind) {
        super(type, level);
        this.kind = kind;
        this.seats = Seats.of(kind);
        float[][] hull = Hulls.of(kind);
        this.parts = new VehiclePart[hull.length];
        for (int i = 0; i < hull.length; i++) parts[i] = new VehiclePart(this, hull[i]);
        setId(getId()); // номера частей идут сразу за номером техники
        this.blocksBuilding = true;
        // гравитацию летающей техники считаем сами; иначе сервер кикает пилота за "полёт"
        if (kind.mode == Kind.Mode.FLYER || kind.mode == Kind.Mode.HOVER) setNoGravity(true);
        if (kind.mode == Kind.Mode.GROUND || kind.mode == Kind.Mode.WALKER) setMaxUpStep(1.25f);
        else setMaxUpStep(1.05f);
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(DAMAGE, 0f);
        entityData.define(OPEN, false);
        entityData.define(HEAT, 0f);
        entityData.define(SHIELD, 0f);
        entityData.define(SPECIAL_WAIT, 0f);
        entityData.define(SEATING, new CompoundTag());
        entityData.define(OVERHEAT, false);
    }

    public boolean isOpen() { return entityData.get(OPEN); }
    // ---------- составной хитбокс ----------

    @Override
    public void setId(int id) {
        super.setId(id);
        if (parts != null) for (int i = 0; i < parts.length; i++) parts[i].setId(id + i + 1);
    }

    @Override public boolean isMultipartEntity() { return true; }
    @Override public PartEntity<?>[] getParts() { return parts; }

    private boolean ownPart(Entity e) { return e instanceof VehiclePart p && p.getParent() == this; }

    @Override
    public boolean canCollideWith(Entity other) { return !ownPart(other) && super.canCollideWith(other); }

    /** Двигает куски за корпусом и везёт тех, кто на нём стоит. */
    private void updateParts() {
        double dx = getX() - xOld, dy = getY() - yOld, dz = getZ() - zOld;
        if (dx * dx + dy * dy + dz * dz > 1e-5 && dx * dx + dz * dz < 9) {
            Set<Entity> riders = new HashSet<>();
            for (VehiclePart part : parts) {
                AABB b = part.getBoundingBox();
                AABB above = new AABB(b.minX, b.maxY - 0.2, b.minZ, b.maxX, b.maxY + 0.3, b.maxZ);
                for (Entity e : level().getEntities(this, above, e -> e.getVehicle() == null && !(e instanceof VehicleEntity) && !ownPart(e))) {
                    // игрока двигает его клиент, остальных - сервер
                    boolean mine = e instanceof Player p ? level().isClientSide && p.isLocalPlayer() : !level().isClientSide;
                    if (mine) riders.add(e);
                }
            }
            riders.forEach(e -> e.move(MoverType.SHULKER, new Vec3(dx, dy, dz)));
        }
        for (VehiclePart part : parts) part.follow();
    }

    // ---------- места ----------

    /** Номер места пассажира или -1. */
    public int seatOf(Entity passenger) {
        CompoundTag tag = entityData.get(SEATING);
        String key = Integer.toString(passenger.getId());
        return tag.contains(key) ? Mth.clamp(tag.getInt(key), 0, seats.length - 1) : -1;
    }

    public boolean standing(Entity passenger) {
        int seat = seatOf(passenger);
        return seat >= 0 && seats[seat][4] > 0;
    }

    private Set<Integer> takenSeats() {
        Set<Integer> taken = new HashSet<>();
        for (Entity e : getPassengers()) {
            int seat = seatOf(e);
            if (seat >= 0) taken.add(seat);
        }
        return taken;
    }

    /** Клонам остаются все места, кроме первого (пилотского). */
    public boolean hasRoomFor(Entity e) {
        if (e instanceof Player) return getPassengers().size() < seats.length;
        Set<Integer> taken = takenSeats();
        taken.add(0);
        return taken.size() < seats.length;
    }

    private void setSeat(Entity passenger, int seat) {
        CompoundTag tag = entityData.get(SEATING).copy();
        if (seat < 0) tag.remove(Integer.toString(passenger.getId()));
        else tag.putInt(Integer.toString(passenger.getId()), seat);
        entityData.set(SEATING, tag);
    }

    /** Свободное место, ближайшее к вошедшему; пилотское - игроку в первую очередь. */
    private int freeSeat(Entity passenger) {
        Set<Integer> taken = takenSeats();
        if (passenger instanceof Player && !taken.contains(0)) return 0;
        int best = -1;
        double distance = Double.MAX_VALUE;
        for (int i = passenger instanceof Player ? 0 : 1; i < seats.length; i++) {
            if (taken.contains(i)) continue;
            double d = passenger.distanceToSqr(toWorld(seats[i]));
            if (d < distance) {
                distance = d;
                best = i;
            }
        }
        return best;
    }

    private void nextSeat(Player player) {
        Set<Integer> taken = takenSeats();
        int current = Math.max(0, seatOf(player));
        for (int step = 1; step < seats.length; step++) {
            int seat = (current + step) % seats.length;
            if (!taken.contains(seat)) {
                setSeat(player, seat);
                return;
            }
        }
    }

    @Override
    protected void addPassenger(Entity passenger) {
        super.addPassenger(passenger);
        if (!level().isClientSide) setSeat(passenger, freeSeat(passenger));
    }

    @Override
    protected void removePassenger(Entity passenger) {
        super.removePassenger(passenger);
        if (!level().isClientSide) setSeat(passenger, -1);
    }

    @Override
    public boolean shouldRiderSit() { return renderingRider == null || !standing(renderingRider); }

    /** Высаживаем сбоку от корпуса, а не внутрь коллизии. */
    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        float z = seats[Math.max(0, seatOf(passenger))][2];
        float side = 16;
        for (VehiclePart part : parts) {
            float[] b = part.box;
            if (b[1] < 40 && Math.abs(b[2] - z) < b[3] / 2 + 8) side = Math.max(side, Math.abs(b[0]) + b[3] / 2);
        }
        side += 12;
        Vec3 out = toWorld(new float[]{passenger.getId() % 2 == 0 ? side : -side, 0, z});
        return new Vec3(out.x, getY() + 0.2, out.z);
    }

    public float hull() { return Math.max(0, kind.health - entityData.get(DAMAGE)); }
    public float shield() { return entityData.get(SHIELD); }
    public float specialWait() { return entityData.get(SPECIAL_WAIT); }

    private int specialReload() { return kind == Kind.ARC170 ? 60 : kind == Kind.YWING ? 30 : 24; }
    public void fillShield() { entityData.set(SHIELD, kind.maxShield()); }

    /** {крен в градусах, смещение x, y в пикселях} - то же, что делают кости sw_fm_roll и main. */
    public float[] attitude(float partial) {
        float roll = Mth.lerp(partial, bankO, bank), x = 0, y = 0;
        if (kind == Kind.ETA2 && specialSince >= 0) {
            float t = (tickCount - specialSince + partial) / 20f;
            if (t < 1.2f) {
                roll += t < 0.2f ? t * 150 : t < 0.6f ? 30 + (t - 0.2f) * 375 : t < 1f ? 180 + (t - 0.6f) * 375 : 330 + (t - 1f) * 150;
                float k = (t < 0.6f ? t : 1.2f - t) / 0.6f;
                x = 12 * k;
                y = 6 * k;
            }
        }
        return new float[]{roll, x, y};
    }

    private void updateBank() {
        float turn = Mth.wrapDegrees(getYRot() - prevYaw);
        prevYaw = getYRot();
        boolean air = kind.rollPivot() != null && level().noCollision(this, getBoundingBox().move(0, -0.6, 0));
        bankO = bank;
        // правый поворот - крен вправо
        bank += ((air ? Mth.clamp(-turn * 6, -20, 20) : 0) - bank) * 0.2f;
    }

    public float heat() { return entityData.get(HEAT); }
    public boolean overheated() { return entityData.get(OVERHEAT); }
    public boolean isDestroyed() { return entityData.get(DAMAGE) >= kind.health; }

    @Override
    public void tick() {
        super.tick();
        if (cooldown > 0) cooldown--;
        if (specialCooldown > 0) specialCooldown--;
        if (!level().isClientSide) {
            float heat = Math.max(0, heat() - 0.012f);
            entityData.set(HEAT, heat);
            if (overheated() && heat < 0.3f) entityData.set(OVERHEAT, false);
            tickBolts();
            entityData.set(SPECIAL_WAIT, specialCooldown / (float) specialReload());
            // щит восстанавливается через 5 секунд после последнего попадания
            if (tickCount - lastHit > 100 && shield() < kind.maxShield()) {
                entityData.set(SHIELD, Math.min(kind.maxShield(), shield() + 0.25f));
            }
        }

        if (isDestroyed() && !level().isClientSide) {
            if (dying++ == 0) ejectPassengers();
            if (dying > 50) {
                level().explode(this, getX(), getY() + 1, getZ(), 3f, Level.ExplosionInteraction.NONE);
                discard();
                return;
            }
        }

        if (isControlledByLocalInstance()) {
            lerpSteps = 0;
            syncPacketPositionCodec(getX(), getY(), getZ());
            drive();
            move(MoverType.SELF, getDeltaMovement());
        } else {
            if (lerpSteps > 0) {
                double f = 1.0 / lerpSteps;
                setPos(getX() + (lerpX - getX()) * f, getY() + (lerpY - getY()) * f, getZ() + (lerpZ - getZ()) * f);
                setYRot(getYRot() + (float) (Mth.wrapDegrees(lerpYaw - getYRot()) * f));
                setXRot(getXRot() + (float) ((lerpPitch - getXRot()) * f));
                lerpSteps--;
            }
            setDeltaMovement(Vec3.ZERO);
        }

        updateBank();
        if (level().isClientSide) {
            clientState();
            if (hull() < kind.health * 0.35f && tickCount % 4 == 0) {
                level().addParticle(ParticleTypes.LARGE_SMOKE, getRandomX(0.4), getY() + kind.height * 0.6, getRandomZ(0.4), 0, 0.04, 0);
            }
        }
        updateParts();
    }

    private void clientState() {
        double dx = getX() - xo, dz = getZ() - zo;
        moving = dx * dx + dz * dz > 0.002;
        distanceO = distance;
        distance += (float) Math.sqrt(dx * dx + dz * dz);
        boolean air = kind.mode == Kind.Mode.FLYER && level().noCollision(this, getBoundingBox().move(0, -0.6, 0));
        // у чужой техники ускорение определяется по скорости
        boolean boost = isControlledByLocalInstance() ? inBoost && inForward > 0
                : Math.sqrt(dx * dx + dz * dz) > kind.speed * 1.2;
        if (air != wasAir) { wasAir = air; airSince = tickCount; }
        if (isOpen() != wasOpen) { wasOpen = isOpen(); openSince = tickCount; }
        if (boost != wasBoost) { wasBoost = boost; boostSince = tickCount; }
        if (isDestroyed() && deathSince < 0) deathSince = tickCount;
    }

    private void drive() {
        LivingEntity pilot = getControllingPassenger();
        boolean active = pilot != null && !isDestroyed();
        float forward = active ? inForward : 0;
        float side = active ? inSide : 0;
        float speed = kind.speed * (active && inBoost ? 1.6f : 1f) * (hull() < kind.health * 0.25f ? 0.6f : 1f);
        Vec3 v = getDeltaMovement();

        if (kind.mode == Kind.Mode.FLYER) {
            if (active) {
                float yaw = Mth.approachDegrees(getYRot(), pilot.getYRot(), 4f);
                setYRot(yaw);
                setXRot(Mth.approachDegrees(getXRot(), forward != 0 ? Mth.clamp(pilot.getXRot(), -40, 40) * 0.6f : 0, 3f));
                Vec3 dir = Vec3.directionFromRotation(0, yaw);
                Vec3 right = Vec3.directionFromRotation(0, yaw + 90);
                double climb = (inUp ? 0.45 : 0) - (inDown ? 0.45 : 0)
                        - Math.sin(pilot.getXRot() * Mth.DEG_TO_RAD) * forward * speed;
                Vec3 target = dir.scale(forward * speed).add(right.scale(-side * speed * 0.3)).add(0, climb, 0);
                setDeltaMovement(v.lerp(target, 0.08));
            } else {
                // без пилота плавно садится
                setXRot(Mth.approachDegrees(getXRot(), 0, 2f));
                setDeltaMovement(v.x * 0.9, onGround() ? -0.04 : Math.max(v.y - 0.02, -0.35), v.z * 0.9);
            }
        } else {
            if (side != 0) setYRot(getYRot() - side * (kind.mode == Kind.Mode.GROUND ? 2.2f : 4f));
            Vec3 target = Vec3.directionFromRotation(0, getYRot()).scale(forward * (forward < 0 ? speed * 0.4 : speed));
            double grip = kind.mode == Kind.Mode.HOVER ? 0.1 : 0.25;
            double vy = v.y - 0.06;
            if (kind.mode == Kind.Mode.HOVER) {
                vy = Math.max(vy, -0.4);
                if (!level().noCollision(this, getBoundingBox().move(0, -0.5, 0)) || isInWater()
                        || level().containsAnyLiquid(getBoundingBox().move(0, -0.5, 0))) {
                    vy = Math.max(vy, level().containsAnyLiquid(getBoundingBox()) ? 0.15 : -0.02);
                }
            }
            setDeltaMovement(Mth.lerp(grip, v.x, target.x), vy, Mth.lerp(grip, v.z, target.z));
        }
    }

    /** Точка модели (в пикселях) -> мировые координаты, с учётом наклона корпуса. */
    public Vec3 toWorld(float[] p) {
        double s = kind.scale / 16.0;
        double x = p[0], y = p[1];
        float[] pivot = kind.rollPivot();
        if (pivot != null) {
            float[] a = attitude(1);
            double cos = Math.cos(a[0] * Mth.DEG_TO_RAD), sin = Math.sin(a[0] * Mth.DEG_TO_RAD), rel = y - pivot[0];
            y = x * sin + rel * cos + pivot[0] + a[2];
            x = x * cos - rel * sin + a[1];
        }
        return new Vec3(x * s, y * s, (p[2] - kind.centerZ) * s)
                .xRot(getXRot() * Mth.DEG_TO_RAD)
                .yRot((180 - getYRot()) * Mth.DEG_TO_RAD)
                .add(position());
    }

    public void action(int id, Player pilot) {
        if (isDestroyed()) return;
        if (id == 0) fire(pilot);
        else if (id == 1 && cooldown == 0) {
            entityData.set(OPEN, !isOpen());
            sound(isOpen() ? SWVehicles.OPEN_SOUND.get() : SWVehicles.CLOSE_SOUND.get(), 1.5f, 1f);
            cooldown = 10;
        } else if (id == 2) special(pilot);
        else if (id == 3) nextSeat(pilot);
    }

    private void sound(SoundEvent sound, float volume, float pitch) {
        level().playSound(null, getX(), getY() + 1, getZ(), sound, SoundSource.NEUTRAL, volume, pitch);
    }

    /** B: бочка (Eta-2), бомба (Y-wing), торпеда (ARC-170). */
    private void special(Player pilot) {
        if (specialCooldown > 0) return;
        if (kind == Kind.ETA2) {
            level().broadcastEntityEvent(this, EVENT_SPECIAL);
            specialSince = tickCount;
            specialCooldown = specialReload();
        } else if (kind == Kind.YWING) {
            Vec3 from = position().add(0, -0.3, 0);
            launch(new Bolt(from, getDeltaMovement().add(0, -0.2, 0), Shot.BOMB, pilot));
            sound(SWVehicles.BOMB_SOUND.get(), 3f, 1f);
            specialCooldown = specialReload();
        } else if (kind == Kind.ARC170) {
            Vec3 from = toWorld(new float[]{0, 20, -95});
            launch(new Bolt(from, aim(pilot, from).scale(2.2), Shot.TORPEDO, pilot));
            sound(SWVehicles.TORPEDO_SOUND.get(), 4f, 1f);
            specialCooldown = specialReload();
        }
    }

    /** Направление выстрела: туда, куда смотрит пилот; у истребителей не дальше 30 градусов от носа. */
    private Vec3 aim(Player pilot, Vec3 from) {
        Vec3 eye = pilot.getEyePosition();
        Vec3 target = eye.add(pilot.getLookAngle().scale(120));
        HitResult sight = level().clip(new ClipContext(eye, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        if (sight.getType() != HitResult.Type.MISS) target = sight.getLocation();
        Vec3 dir = target.subtract(from).normalize();
        if (!kind.fighter()) return dir;
        Vec3 nose = Vec3.directionFromRotation(getXRot(), getYRot());
        double dot = dir.dot(nose);
        if (dot >= 0.866) return dir;
        Vec3 side = dir.subtract(nose.scale(dot)).normalize();
        return nose.scale(0.866).add(side.scale(0.5)).normalize();
    }

    private void fire(Player pilot) {
        if (cooldown > 0 || overheated() || level().isClientSide) return;
        boolean alternate = kind.fighter() && kind.muzzles.length > 1;
        cooldown = kind.explosive ? (alternate ? 8 : 16) : (alternate ? 3 : 6);
        float heat = Math.min(1f, heat() + (kind.explosive ? 0.17f : 0.08f));
        entityData.set(HEAT, heat);
        if (heat >= 1f) {
            entityData.set(OVERHEAT, true);
            sound(SWVehicles.OVERHEAT_SOUND.get(), 2f, 1f);
        }
        level().broadcastEntityEvent(this, EVENT_FIRE);

        int count = alternate ? 1 : kind.muzzles.length;
        for (int i = 0; i < count; i++) {
            float[] point = kind.muzzles[alternate ? muzzle++ % kind.muzzles.length : i];
            Vec3 from = toWorld(point);
            launch(new Bolt(from, aim(pilot, from).scale(kind.explosive ? 3.0 : 4.0),
                    kind.explosive ? Shot.HEAVY : Shot.LASER, pilot));
        }
        sound(SWVehicles.FIRE_SOUNDS.get(kind).get(), 3f, 0.95f + random.nextFloat() * 0.1f);
    }

    private void tickBolts() {
        if (bolts.isEmpty() || !(level() instanceof ServerLevel server)) return;
        for (Iterator<Bolt> it = bolts.iterator(); it.hasNext(); ) {
            Bolt b = it.next();
            if (b.shot == Shot.BOMB) b.vel = b.vel.add(0, -0.06, 0);
            Vec3 from = b.pos, to = from.add(b.vel);
            HitResult block = level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
            if (block.getType() != HitResult.Type.MISS) to = block.getLocation();
            EntityHitResult hit = ProjectileUtil.getEntityHitResult(level(), this, from, to,
                    new AABB(from, to).inflate(1),
                    e -> e.isPickable() && e != this && e != b.owner && e.getVehicle() != this && !ownPart(e));
            if (hit != null) to = hit.getLocation();
            b.pos = to;
            if (hit != null || block.getType() != HitResult.Type.MISS) {
                impact(server, b, hit == null ? null : hit.getEntity());
                it.remove();
            } else if (++b.age > (b.shot == Shot.BOMB ? 200 : 40)) it.remove();
        }
    }

    private void impact(ServerLevel server, Bolt b, Entity target) {
        Vec3 at = b.pos;
        if (target != null) {
            float damage = b.shot == Shot.LASER ? 7 : b.shot == Shot.HEAVY ? 14 : 30;
            target.hurt(damageSources().playerAttack(b.owner), damage);
        }
        if (b.shot == Shot.LASER) {
            server.sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 8, .1, .1, .1, .2);
        } else {
            float power = b.shot == Shot.HEAVY ? 2f : b.shot == Shot.BOMB ? 4f : 3.5f;
            level().explode(this, at.x, at.y, at.z, power, Level.ExplosionInteraction.NONE);
        }
    }

    /** Добавляет снаряд и показывает его клиентам. */
    private void launch(Bolt b) {
        bolts.add(b);
        boolean heavy = b.shot == Shot.BOMB || b.shot == Shot.TORPEDO;
        BoltFx.send(this, b.pos, b.vel, b.shot == Shot.BOMB ? 200 : 40, b.shot == Shot.BOMB ? 0.06f : 0,
                heavy ? BoltFx.ORANGE : BoltFx.BLUE, heavy ? 2.4f : b.shot == Shot.HEAVY ? 1.8f : 1.2f);
    }

    @Override
    public void handleEntityEvent(byte id) {
        if (id == EVENT_FIRE) fireSince = tickCount;
        else if (id == EVENT_SPECIAL) specialSince = tickCount;
        else super.handleEntityEvent(id);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (isInvulnerableTo(source) || isRemoved()) return false;
        Entity attacker = source.getEntity();
        if (attacker != null && attacker.getVehicle() == this) return false;
        if (source.getDirectEntity() == this) return false;
        // взрыв задевает сразу много кусков корпуса - считаем один раз
        if (source.is(DamageTypeTags.IS_EXPLOSION)) {
            if (lastBlast == tickCount) return false;
            lastBlast = tickCount;
        }
        if (!level().isClientSide) {
            if (attacker instanceof Player p && p.getAbilities().instabuild && p.isShiftKeyDown()) discard();
            else {
                lastHit = tickCount;
                float blocked = Math.min(shield(), amount);
                if (blocked > 0) {
                    entityData.set(SHIELD, shield() - blocked);
                    sound(SoundEvents.SHIELD_BLOCK, 1f, 1.4f);
                }
                entityData.set(DAMAGE, entityData.get(DAMAGE) + amount - blocked);
            }
        }
        return true;
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (isDestroyed()) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (held.is(SWVehicles.HYDROSPANNER.get())) {
            if (!level().isClientSide && entityData.get(DAMAGE) > 0) {
                entityData.set(DAMAGE, Math.max(0, entityData.get(DAMAGE) - kind.health * 0.15f));
                held.hurtAndBreak(1, player, p -> p.broadcastBreakEvent(hand));
                sound(SoundEvents.ANVIL_USE, 0.6f, 1.6f);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (player.isSecondaryUseActive()) {
            // Shift + ПКМ по пустой технике - забрать обратно в инвентарь
            if (!getPassengers().isEmpty()) return InteractionResult.PASS;
            if (!level().isClientSide) {
                ItemStack stack = new ItemStack(SWVehicles.SPAWNERS.get(kind).get());
                if (!player.getInventory().add(stack)) spawnAtLocation(stack);
                discard();
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (!level().isClientSide) return player.startRiding(this) ? InteractionResult.CONSUME : InteractionResult.PASS;
        return InteractionResult.SUCCESS;
    }

    @Override
    protected boolean canAddPassenger(Entity passenger) { return hasRoomFor(passenger); }

    @Override
    public LivingEntity getControllingPassenger() {
        // пилот - только игрок на первом месте
        for (Entity e : getPassengers()) if (e instanceof Player && seatOf(e) == 0) return (Player) e;
        return null;
    }

    @Override
    protected void positionRider(Entity passenger, Entity.MoveFunction move) {
        if (!hasPassenger(passenger)) return;
        int i = seatOf(passenger);
        if (i < 0) i = Math.max(0, getPassengers().indexOf(passenger)) % seats.length;
        float[] seat = seats[i];
        Vec3 p = toWorld(seat);
        move.accept(passenger, p.x, p.y - (seat[4] > 0 ? 0 : 0.65), p.z);
        passenger.setYBodyRot(getYRot() + seat[3]);
    }

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int steps, boolean teleport) {
        lerpX = x; lerpY = y; lerpZ = z; lerpYaw = yaw; lerpPitch = pitch;
        lerpSteps = 3;
    }

    @Override
    public boolean isPickable() { return !isRemoved(); }

    @Override
    public AABB getBoundingBoxForCulling() { return getBoundingBox().inflate(16); }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        entityData.set(DAMAGE, tag.getFloat("Damage"));
        entityData.set(SHIELD, tag.contains("Shield") ? tag.getFloat("Shield") : kind.maxShield());
        entityData.set(OPEN, tag.getBoolean("Open"));
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putFloat("Damage", entityData.get(DAMAGE));
        tag.putFloat("Shield", shield());
        tag.putBoolean("Open", isOpen());
    }
}
