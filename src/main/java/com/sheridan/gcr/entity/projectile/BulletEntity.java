package com.sheridan.gcr.entity.projectile;

import com.sheridan.gcr.damageTypes.ModDamageTypes;
import com.sheridan.gcr.modularSys.modules.guns.Gun;
import com.sheridan.gcr.network.s2c.BroadcastBulletHitParticlePacket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3f;

public class BulletEntity extends Entity {
    private long serverBirthTime;
    private LivingEntity shooter;
    private Gun gun;
    // 新增：命中后先移动到命中点，延迟一帧再真正移除，避免客户端来不及渲染就消失
    private boolean markedForRemoval = false;
    public static final EntityDataAccessor<Vector3f> EXACT_VELOCITY =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.VECTOR3);
    private int shooterId;
    public float baseDamage;

    public BulletEntity(EntityType<? extends BulletEntity> type, Level level) {
        super(type, level);
    }

    public void setBaseDamage(float baseDamage) {
        this.baseDamage = baseDamage;
    }

    public void setShooter(LivingEntity shooter) {
        this.shooter = shooter;
        this.shooterId = shooter.getId();
    }

    public void setGun(Gun gun) {
        this.gun = gun;
    }

    private static final Vector3f ZERO_VELOCITY = new Vector3f(0.0F, 0.0F, 0.0F);

    @Override
    protected void defineSynchedData(SynchedEntityData.@NotNull Builder builder) {
        builder.define(EXACT_VELOCITY, ZERO_VELOCITY);
    }

    @Override
    public void setDeltaMovement(@NotNull Vec3 velocity) {
        super.setDeltaMovement(velocity);
        if (!this.level().isClientSide) {
            if (markedForRemoval) {
                this.getEntityData().set(EXACT_VELOCITY, ZERO_VELOCITY);
            } else {
                this.getEntityData().set(EXACT_VELOCITY, velocity.toVector3f());
            }
        }
    }

    @Override
    public void onSyncedDataUpdated(@NotNull EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (EXACT_VELOCITY.equals(key) && this.level().isClientSide) {
            Vector3f exactVec = this.getEntityData().get(EXACT_VELOCITY);
            super.setDeltaMovement(new Vec3(exactVec.x(), exactVec.y(), exactVec.z()));
        }
    }

    @Override
    public void tick() {
        if (level().isClientSide) {
            Vector3f vector3f = this.getEntityData().get(EXACT_VELOCITY);
            Vec3 start = position();
            Vec3 end = start.add(vector3f.x, vector3f.y, vector3f.z);
            setPos(end);
            return;
        }

        // 新增：上一 tick 已经命中过，这一 tick 才真正移除，
        // 保证命中那一帧的位置同步包已经发给了客户端
        if (markedForRemoval) {
            discard();
            return;
        }

        if (System.currentTimeMillis() - serverBirthTime > 2500) {
            discard();
            return;
        }
        Vec3 start = position();
        Vec3 velocity = getDeltaMovement();
        Vec3 end = start.add(velocity);

        BlockHitResult blockHit = level().clip(new ClipContext(
                start, end,
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,
                this
        ) {
            @Override
            public @NotNull VoxelShape getBlockShape(@NotNull BlockState state, @NotNull BlockGetter level, @NotNull BlockPos pos) {
                if (state.is(BlockTags.LEAVES)) {
                    return Shapes.empty();
                }
                return super.getBlockShape(state, level, pos);
            }
        });

        Vec3 entityCheckEnd = end;
        if (blockHit.getType() != HitResult.Type.MISS) {
            entityCheckEnd = blockHit.getLocation();
        }

        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
                level(),
                this,
                start,
                entityCheckEnd,
                getBoundingBox().expandTowards(velocity).inflate(1.0),
                e -> e != this && e != this.shooter && e.isPickable() && e.isAlive()
        );

        if (entityHit != null) {
            onHitEntity(entityHit);
            return;
        }

        if (blockHit.getType() != HitResult.Type.MISS) {
            onHitBlock(blockHit);
            return;
        }

        setPos(end);
    }

    private void onHitBlock(BlockHitResult hit) {
        Level world = this.level();
        if (!world.isClientSide && world instanceof ServerLevel serverWorld) {
            BlockPos pos = hit.getBlockPos();
            BlockState state = world.getBlockState(pos);
            Direction direction = hit.getDirection();
            Block block = state.getBlock();

            if (interactWith(pos, state, direction, block, hit)) {
                SoundType soundType = state.getSoundType();
                boolean isMetal = isMetalSound(soundType);
                if (isMetal) {
                    world.playSound(null, pos, SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 0.5F, 1.8F);
                } else {
                    world.playSound(null, pos, soundType.getBreakSound(), SoundSource.BLOCKS, 0.8F, 1.0F);
                }
                Vec3 hitLocation = hit.getLocation();
                Vec3 vel = getDeltaMovement();
                double velLen = vel.length();
                float bdx = velLen > 1e-5 ? (float) (vel.x / velLen) : 0.0F;
                float bdy = velLen > 1e-5 ? (float) (vel.y / velLen) : 0.0F;
                float bdz = velLen > 1e-5 ? (float) (vel.z / velLen) : 0.0F;
                BroadcastBulletHitParticlePacket packet = new BroadcastBulletHitParticlePacket(
                        hitLocation.x, hitLocation.y, hitLocation.z,
                        direction,
                        bdx, bdy, bdz,
                        Block.getId(state),
                        isMetal,
                        this.shooter != null ? this.shooter.getId() : -1
                );
                final double otherMaxDistSqr = 48.0 * 48.0;
                for (ServerPlayer player : serverWorld.players()) {
                    if (player == this.shooter
                            || player.distanceToSqr(hitLocation.x, hitLocation.y, hitLocation.z) <= otherMaxDistSqr) {
                        PacketDistributor.sendToPlayer(player, packet);
                    }
                }
            }
            if (tickCount < 2) {
                markedForRemoval = true;
            } else {
                discard();
            }
        }

        setPos(hit.getLocation());
    }

    protected boolean interactWith(BlockPos pos, BlockState state, Direction direction, Block block, BlockHitResult result) {
        boolean isPlayerShooting = this.shooter instanceof ServerPlayer serverPlayer;
        if (!isPlayerShooting) {
            return true;
        }
        if (block instanceof BellBlock bell) {
            bell.attemptToRing(null, this.shooter.level(), pos, direction);
            return false;
        }
        return true;
    }

    private static boolean isMetalSound(SoundType soundType) {
        return soundType == SoundType.METAL
                || soundType == SoundType.NETHERITE_BLOCK
                || soundType == SoundType.ANVIL
                || soundType == SoundType.CHAIN
                || soundType == SoundType.LANTERN
                || soundType == SoundType.COPPER
                || soundType == SoundType.COPPER_BULB
                || soundType == SoundType.COPPER_GRATE
                || soundType == SoundType.HEAVY_CORE;
    }


    private void onHitEntity(EntityHitResult hit) {
        Entity target = hit.getEntity();
        target.invulnerableTime = 0;
        DamageSource damageSource = createBulletDamageSource();
        target.hurt(
                damageSource,
                (float) (baseDamage * (0.9f + 0.2f * Math.random()))
        );
        setPos(hit.getLocation());
        if (tickCount < 2) {
            markedForRemoval = true;
        } else {
            discard();
        }
    }

    private DamageSource createBulletDamageSource() {
        Holder<DamageType> bulletType = level().registryAccess()
                .registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(ModDamageTypes.BULLET);
        Entity causingEntity = shooter == null ? this : shooter;
        return new DamageSource(bulletType, this, causingEntity) {
            @Override
            public Component getLocalizedDeathMessage(LivingEntity victim) {
                Component gunName = gun == null
                        ? Component.translatable("gcr:unknown_gun")
                        : Component.translatable(gun.getID());
                return Component.translatable(
                        "death.attack.bullet",
                        victim.getDisplayName(),
                        causingEntity.getDisplayName(),
                        gunName
                );
            }
        };
    }

    @Override
    public void recreateFromPacket(@NotNull ClientboundAddEntityPacket packet) {
        super.recreateFromPacket(packet);
        shooterId = packet.getData();
        if (shooter == null) {
            Entity entity = level().getEntity(shooterId);
            if (entity instanceof LivingEntity living) {
                shooter = living;
            }
        }
    }

    public @NotNull Packet<ClientGamePacketListener> getAddEntityPacket(@NotNull ServerEntity entity) {
        return new ClientboundAddEntityPacket(this, entity, shooterId);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        shooterId = tag.getInt("shooterId");
        serverBirthTime = tag.getLong("serverBirthTime");
        markedForRemoval = tag.getBoolean("markedForRemoval");
        Vec3 velocity = new Vec3(
                tag.getDouble("vx"),
                tag.getDouble("vy"),
                tag.getDouble("vz")
        );
        setDeltaMovement(velocity);
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < 6400;
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("shooterId", shooterId);
        Vec3 velocity = getDeltaMovement();
        tag.putDouble("vx", velocity.x);
        tag.putDouble("vy", velocity.y);
        tag.putDouble("vz", velocity.z);
        tag.putLong("serverBirthTime", serverBirthTime);
        tag.putBoolean("markedForRemoval", markedForRemoval);
    }

    public LivingEntity getShooter() {
        return shooter;
    }

    public int getShooterId() {
        return shooterId;
    }

    public void start() {
        serverBirthTime = System.currentTimeMillis();
    }
}