package com.sheridan.gcr.network.s2c;

import com.sheridan.gcr.Client;
import com.sheridan.gcr.GCR;
import com.sheridan.gcr.network.Codec;
import com.sheridan.gcr.network.IPacket;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;

public class BroadcastBulletHitParticlePacket implements CustomPacketPayload, IPacket<BroadcastBulletHitParticlePacket> {
    public static final ResourceLocation ID = GCR.RL("broadcast_bullet_hit_particle");
    public static final Type<BroadcastBulletHitParticlePacket> TYPE = new Type<>(ID);
    public static final Codec<BroadcastBulletHitParticlePacket> STREAM_CODEC = new Codec<>(
            BroadcastBulletHitParticlePacket::decode,
            (buf, p) -> p.encode(buf)
    );

    public final double x;
    public final double y;
    public final double z;
    public final Direction direction;
    public final float bulletDirX;
    public final float bulletDirY;
    public final float bulletDirZ;
    public final int blockStateId;
    public final boolean metal;
    public final int shooterId;

    public BroadcastBulletHitParticlePacket(double x, double y, double z,
                                            Direction direction,
                                            float bulletDirX, float bulletDirY, float bulletDirZ,
                                            int blockStateId,
                                            boolean metal,
                                            int shooterId) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.direction = direction;
        this.bulletDirX = bulletDirX;
        this.bulletDirY = bulletDirY;
        this.bulletDirZ = bulletDirZ;
        this.blockStateId = blockStateId;
        this.metal = metal;
        this.shooterId = shooterId;
    }

    private static BroadcastBulletHitParticlePacket decode(FriendlyByteBuf buf) {
        return new BroadcastBulletHitParticlePacket(
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readEnum(Direction.class),
                buf.readFloat(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readVarInt()
        );
    }

    private void encode(FriendlyByteBuf buf) {
        buf.writeDouble(x);
        buf.writeDouble(y);
        buf.writeDouble(z);
        buf.writeEnum(direction);
        buf.writeFloat(bulletDirX);
        buf.writeFloat(bulletDirY);
        buf.writeFloat(bulletDirZ);
        buf.writeVarInt(blockStateId);
        buf.writeBoolean(metal);
        buf.writeVarInt(shooterId);
    }

    @Override
    public void onClient(BroadcastBulletHitParticlePacket packet, IPayloadContext context) {
        Client.handleBulletHitParticle(packet, context);
    }

    @Override
    public void onServer(BroadcastBulletHitParticlePacket packet, IPayloadContext context) {
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
