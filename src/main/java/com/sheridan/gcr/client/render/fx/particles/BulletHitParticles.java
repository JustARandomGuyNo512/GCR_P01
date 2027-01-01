package com.sheridan.gcr.client.render.fx.particles;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sheridan.gcr.network.s2c.BroadcastBulletHitParticlePacket;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3f;

@OnlyIn(Dist.CLIENT)
public final class BulletHitParticles {
    public static final double OTHER_PLAYER_VISIBLE_RANGE = 48.0;
    private static final double OTHER_PLAYER_VISIBLE_RANGE_SQR = OTHER_PLAYER_VISIBLE_RANGE * OTHER_PLAYER_VISIBLE_RANGE;

    private static SpriteSet flashSprites;
    private static SpriteSet sparkSprites;
    private static SpriteSet bulletHoleSprites;

    private BulletHitParticles() {}

    public static void setFlashSprites(SpriteSet sprites) {
        flashSprites = sprites;
    }

    public static void setSparkSprites(SpriteSet sprites) {
        sparkSprites = sprites;
    }

    public static void setBulletHoleSprites(SpriteSet sprites) {
        bulletHoleSprites = sprites;
    }

    public static void spawn(BroadcastBulletHitParticlePacket packet) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level == null || player == null) {
            return;
        }
        boolean ownBullet = packet.shooterId != -1 && player.getId() == packet.shooterId;
        if (!ownBullet && player.distanceToSqr(packet.x, packet.y, packet.z) > OTHER_PLAYER_VISIBLE_RANGE_SQR) {
            return;
        }

        ParticleEngine engine = mc.particleEngine;
        RandomSource random = level.random;
        Direction face = packet.direction;
        float nx = face.getStepX();
        float ny = face.getStepY();
        float nz = face.getStepZ();

        // Offset slightly outside the block face so particles do not immediately collide with or clip into the surface.
        double originX = packet.x + nx * 0.03;
        double originY = packet.y + ny * 0.03;
        double originZ = packet.z + nz * 0.03;

        BlockPos hitBlockPos = BlockPos.containing(packet.x - nx * 0.02, packet.y - ny * 0.02, packet.z - nz * 0.02);
        boolean chunkLoaded = level.isLoaded(hitBlockPos);
        BlockState state = Block.stateById(packet.blockStateId);
        if (state.isAir()) {
            state = chunkLoaded ? level.getBlockState(hitBlockPos) : Blocks.STONE.defaultBlockState();
            if (state.isAir()) {
                state = Blocks.STONE.defaultBlockState();
            }
        }

        Vector3f normal = new Vector3f(nx, ny, nz);
        Vector3f tangent = new Vector3f();
        Vector3f bitangent = new Vector3f();
        buildOrthonormalBasis(normal, tangent, bitangent);

        if (packet.metal) {
            spawnMetalSparks(engine, level, random, originX, originY, originZ,
                    normal, packet.bulletDirX, packet.bulletDirY, packet.bulletDirZ, state, hitBlockPos, chunkLoaded);
        } else {
            spawnBlockDebris(engine, level, random, originX, originY, originZ,
                    normal, tangent, bitangent, state, hitBlockPos, chunkLoaded);
        }

        spawnImpactSmoke(engine, random, originX, originY, originZ, normal, tangent, bitangent);

        if (bulletHoleSprites != null) {
            double holeOffset = 0.004 + random.nextDouble() * 0.004;
            float holeSize = 0.055F + random.nextFloat() * 0.018F;
            engine.add(new BulletHoleParticle(level,
                    packet.x + nx * holeOffset,
                    packet.y + ny * holeOffset,
                    packet.z + nz * holeOffset,
                    normal, tangent, bitangent, hitBlockPos, holeSize, bulletHoleSprites));
        }
    }

    private static void spawnMetalSparks(ParticleEngine engine, ClientLevel level, RandomSource random,
                                         double x, double y, double z,
                                         Vector3f normal, float bdx, float bdy, float bdz,
                                         BlockState state, BlockPos pos, boolean chunkLoaded) {
        if (flashSprites != null) {
            engine.add(new ImpactFlashParticle(level, x, y, z, flashSprites, 0.14F + random.nextFloat() * 0.05F));
        }

        // Blend surface normal (70%) with specular reflection (30%) so grazing shots ricochet sparks realistically.
        Vector3f axis = new Vector3f(normal);
        float bLenSq = bdx * bdx + bdy * bdy + bdz * bdz;
        if (bLenSq > 1e-4F) {
            float dot = bdx * normal.x + bdy * normal.y + bdz * normal.z;
            if (dot < 0F) {
                float rx = bdx - 2F * dot * normal.x;
                float ry = bdy - 2F * dot * normal.y;
                float rz = bdz - 2F * dot * normal.z;
                axis.set(normal.x * 0.68F + rx * 0.32F,
                        normal.y * 0.68F + ry * 0.32F,
                        normal.z * 0.68F + rz * 0.32F);
                if (axis.dot(normal) < 0.15F) {
                    axis.set(normal);
                } else {
                    axis.normalize();
                }
            }
        }

        Vector3f sparkT = new Vector3f();
        Vector3f sparkB = new Vector3f();
        buildOrthonormalBasis(axis, sparkT, sparkB);

        SpriteSet spriteSource = sparkSprites != null ? sparkSprites : flashSprites;
        if (spriteSource != null) {
            Vector3f dir = new Vector3f();
            int sparkCount = 18 + random.nextInt(7);
            for (int i = 0; i < sparkCount; i++) {
                boolean hotFlyer = i < 5;
                float maxSpread = hotFlyer ? 0.55F : 1.05F;
                sampleConeDirection(random, axis, sparkT, sparkB, maxSpread, normal, dir);
                float speed = hotFlyer
                        ? (0.78F + random.nextFloat() * 0.52F)
                        : (0.32F + random.nextFloat() * 0.58F);
                int lifetime = hotFlyer ? (13 + random.nextInt(8)) : (9 + random.nextInt(9));
                float width = hotFlyer ? (0.12F + random.nextFloat() * 0.06F) : (0.09F + random.nextFloat() * 0.06F);
                engine.add(new MetalSparkParticle(level, x, y, z,
                        dir.x * speed, dir.y * speed, dir.z * speed,
                        width, lifetime, chunkLoaded, spriteSource));
            }
        }

        // Add a few tiny metallic block chips so the metal hit also has physical mass.
        Vector3f normalT = new Vector3f();
        Vector3f normalB = new Vector3f();
        buildOrthonormalBasis(normal, normalT, normalB);
        Vector3f chipDir = new Vector3f();
        for (int i = 0; i < 5; i++) {
            sampleConeDirection(random, normal, normalT, normalB, 0.75F, normal, chipDir);
            float speed = 0.35F + random.nextFloat() * 0.40F;
            engine.add(new BlockSprayParticle(level, x, y, z,
                    chipDir.x * speed, chipDir.y * speed, chipDir.z * speed,
                    state, pos, 0.055F + random.nextFloat() * 0.03F,
                    0.76F, 0.45F, 10 + random.nextInt(6), chunkLoaded));
        }
    }

    private static void spawnBlockDebris(ParticleEngine engine, ClientLevel level, RandomSource random,
                                         double x, double y, double z,
                                         Vector3f normal, Vector3f tangent, Vector3f bitangent,
                                         BlockState state, BlockPos pos, boolean chunkLoaded) {
        Vector3f dir = new Vector3f();

        // 1) Main fast conical burst along the surface normal: shoots out fast, brakes rapidly, then drifts down and fades.
        int mainCount = 10 + random.nextInt(3);
        for (int i = 0; i < mainCount; i++) {
            sampleConeDirection(random, normal, tangent, bitangent, 0.68F, normal, dir);
            float speed = 0.46F + random.nextFloat() * 0.52F;
            float size = 0.085F + random.nextFloat() * 0.060F;
            float drag = 0.73F + random.nextFloat() * 0.05F;
            float grav = 0.30F + random.nextFloat() * 0.16F;
            int lifetime = 15 + random.nextInt(10);
            double jitterX = x + (tangent.x * (random.nextFloat() - 0.5F) + bitangent.x * (random.nextFloat() - 0.5F)) * 0.06;
            double jitterY = y + (tangent.y * (random.nextFloat() - 0.5F) + bitangent.y * (random.nextFloat() - 0.5F)) * 0.06;
            double jitterZ = z + (tangent.z * (random.nextFloat() - 0.5F) + bitangent.z * (random.nextFloat() - 0.5F)) * 0.06;
            engine.add(new BlockSprayParticle(level, jitterX, jitterY, jitterZ,
                    dir.x * speed, dir.y * speed, dir.z * speed,
                    state, pos, size, drag, grav, lifetime, chunkLoaded));
        }

        // 2) Wider secondary fine splatter that decelerates very quickly in mid-air and floats away.
        int fineCount = 5 + random.nextInt(2);
        for (int i = 0; i < fineCount; i++) {
            sampleConeDirection(random, normal, tangent, bitangent, 1.15F, normal, dir);
            float speed = 0.28F + random.nextFloat() * 0.36F;
            float size = 0.055F + random.nextFloat() * 0.040F;
            float drag = 0.68F + random.nextFloat() * 0.05F;
            float grav = 0.18F + random.nextFloat() * 0.12F;
            int lifetime = 12 + random.nextInt(8);
            engine.add(new BlockSprayParticle(level, x, y, z,
                    dir.x * speed, dir.y * speed, dir.z * speed,
                    state, pos, size, drag, grav, lifetime, chunkLoaded));
        }
    }

    private static void spawnImpactSmoke(ParticleEngine engine,RandomSource random,
                                         double x, double y, double z,
                                         Vector3f normal, Vector3f tangent, Vector3f bitangent) {
        float baseR = 0.62F;
        float baseG = 0.62F;
        float baseB = 0.62F;

        Vector3f dir = new Vector3f();
        int puffCount = 2 + random.nextInt(2);
        for (int i = 0; i < puffCount; i++) {
            sampleConeDirection(random, normal, tangent, bitangent, 0.80F, normal, dir);
            float speed = (0.05F + random.nextFloat() * 0.025F) * (i == 0 ? 0.5F : 1.0F);
            Particle smoke = engine.createParticle(
                    ParticleTypes.POOF,
                    x + normal.x * 0.025, y + normal.y * 0.025, z + normal.z * 0.025,
                    dir.x * speed, dir.y * speed * 1.2f, dir.z * speed
            );
            if (smoke != null) {
                smoke.setParticleSpeed(dir.x * speed, dir.y * speed, dir.z * speed);
                smoke.scale(1F + random.nextFloat() * 0.3F);
                smoke.setLifetime(8 + random.nextInt(7));
                float shade = 0.9F + random.nextFloat() * 0.2F;
                smoke.setColor(
                        Mth.clamp(baseR * shade, 0.0F, 0.8F),
                        Mth.clamp(baseG * shade, 0.0F, 0.8F),
                        Mth.clamp(baseB * shade, 0.0F, 0.8F)
                );
            }
        }
    }

    private static void buildOrthonormalBasis(Vector3f normal, Vector3f tangent, Vector3f bitangent) {
        if (Math.abs(normal.y) < 0.9F) {
            tangent.set(0F, 1F, 0F).cross(normal).normalize();
        } else {
            tangent.set(1F, 0F, 0F).cross(normal).normalize();
        }
        normal.cross(tangent, bitangent).normalize();
    }

    private static void sampleConeDirection(RandomSource random, Vector3f axis, Vector3f tangent, Vector3f bitangent,
                                            float maxTanAngle, Vector3f surfaceNormal, Vector3f out) {
        float angle = random.nextFloat() * Mth.TWO_PI;
        float radius = (float) Math.pow(random.nextFloat(), 0.62) * maxTanAngle;
        float cos = Mth.cos(angle) * radius;
        float sin = Mth.sin(angle) * radius;
        out.set(axis.x + tangent.x * cos + bitangent.x * sin,
                axis.y + tangent.y * cos + bitangent.y * sin,
                axis.z + tangent.z * cos + bitangent.z * sin);
        // Clamp rays above the hit surface plane so particles never shoot backward into the block.
        float normalDot = out.dot(surfaceNormal);
        if (normalDot < 0.08F) {
            float push = 0.08F - normalDot;
            out.add(surfaceNormal.x * push, surfaceNormal.y * push, surfaceNormal.z * push);
        }
        out.normalize();
    }

    /**
     * Block debris particle: bursts out rapidly in a cone, decelerates fast via drag,
     * then gently floats downward while tumbling, shrinking, and fading out.
     */
    @OnlyIn(Dist.CLIENT)
    private static final class BlockSprayParticle extends TerrainParticle {
        private final float baseQuadSize;
        private final float spinSpeed;

        BlockSprayParticle(ClientLevel level, double x, double y, double z,
                           double vx, double vy, double vz,
                           BlockState state, BlockPos pos,
                           float size, float drag, float gravity, int lifetime, boolean hasPhysics) {
            super(level, x, y, z, 0.0, 0.0, 0.0, state, pos);
            this.xd = vx;
            this.yd = vy;
            this.zd = vz;
            this.baseQuadSize = size;
            this.quadSize = size;
            this.friction = drag;
            this.gravity = gravity;
            this.lifetime = lifetime;
            this.hasPhysics = hasPhysics;
            this.roll = level.random.nextFloat() * Mth.TWO_PI;
            this.oRoll = this.roll;
            this.spinSpeed = (level.random.nextFloat() - 0.5F) * 0.45F;
        }

        @Override
        public void tick() {
            this.xo = this.x;
            this.yo = this.y;
            this.zo = this.z;
            this.oRoll = this.roll;
            if (this.age++ >= this.lifetime) {
                this.remove();
                return;
            }
            // Apply gentle downward drift acceleration after the initial burst slows down.
            this.yd -= 0.04D * (double) this.gravity;
            this.move(this.xd, this.yd, this.zd);
            this.xd *= this.friction;
            this.yd *= this.friction;
            this.zd *= this.friction;
            if (this.onGround) {
                this.xd *= 0.65D;
                this.zd *= 0.65D;
            } else {
                this.roll += this.spinSpeed * (0.35F + (float) Math.sqrt(this.xd * this.xd + this.yd * this.yd + this.zd * this.zd));
            }

            float progress = (float) this.age / (float) this.lifetime;
            if (progress > 0.55F) {
                float fade = 1.0F - (progress - 0.55F) / 0.45F;
                fade = Mth.clamp(fade, 0.0F, 1.0F);
                this.alpha = fade;
                this.quadSize = this.baseQuadSize * (0.35F + 0.65F * fade);
            }
        }
    }

    /**
     * Velocity-aligned glowing metal spark streak that cools from white-hot to deep orange-red and bounces off surfaces.
     */
    @OnlyIn(Dist.CLIENT)
    private static final class MetalSparkParticle extends TextureSheetParticle {
        private final float baseWidth;

        MetalSparkParticle(ClientLevel level, double x, double y, double z,
                           double vx, double vy, double vz,
                           float width, int lifetime, boolean hasPhysics, SpriteSet sprites) {
            super(level, x, y, z);
            this.xd = vx;
            this.yd = vy;
            this.zd = vz;
            this.baseWidth = width;
            this.quadSize = width;
            this.lifetime = lifetime;
            this.friction = 0.87F;
            this.gravity = 0.72F;
            this.hasPhysics = hasPhysics;
            this.pickSprite(sprites);
            updateSparkColor(0.0F);
        }

        @Override
        public @NotNull ParticleRenderType getRenderType() {
            return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
        }

        @Override
        public int getLightColor(float partialTick) {
            return LightTexture.FULL_BRIGHT;
        }

        @Override
        public void tick() {
            this.xo = this.x;
            this.yo = this.y;
            this.zo = this.z;
            if (this.age++ >= this.lifetime) {
                this.remove();
                return;
            }
            this.yd -= 0.04D * (double) this.gravity;
            double prevXd = this.xd;
            double prevYd = this.yd;
            double prevZd = this.zd;
            this.move(this.xd, this.yd, this.zd);

            // Bounce sparks off floors and walls instead of sticking flat.
            if (this.hasPhysics) {
                if (this.xd != prevXd) {
                    this.xd = -prevXd * 0.48D;
                }
                if (this.yd != prevYd) {
                    this.yd = -prevYd * 0.42D;
                    this.xd *= 0.78D;
                    this.zd *= 0.78D;
                }
                if (this.zd != prevZd) {
                    this.zd = -prevZd * 0.48D;
                }
            }
            this.xd *= this.friction;
            this.yd *= this.friction;
            this.zd *= this.friction;

            float progress = (float) this.age / (float) this.lifetime;
            updateSparkColor(progress);
        }

        private void updateSparkColor(float progress) {
            if (progress < 0.35F) {
                float t = progress / 0.35F;
                this.rCol = 1.0F;
                this.gCol = Mth.lerp(t, 0.98F, 0.76F);
                this.bCol = Mth.lerp(t, 0.86F, 0.25F);
            } else {
                float t = (progress - 0.35F) / 0.65F;
                this.rCol = Mth.lerp(t, 1.0F, 0.90F);
                this.gCol = Mth.lerp(t, 0.76F, 0.30F);
                this.bCol = Mth.lerp(t, 0.25F, 0.06F);
            }
            this.alpha = Mth.clamp((1.0F - progress) * 1.45F, 0.0F, 1.0F);
        }

        @Override
        public void render(@NotNull VertexConsumer buffer, @NotNull Camera camera, float partialTicks) {
            float progress = ((float) this.age + partialTicks) / (float) this.lifetime;
            if (progress >= 1.0F) {
                return;
            }
            updateSparkColor(progress);
            if (this.alpha <= 0.005F) {
                return;
            }

            Vec3 camPos = camera.getPosition();
            float px = (float) (Mth.lerp(partialTicks, this.xo, this.x) - camPos.x());
            float py = (float) (Mth.lerp(partialTicks, this.yo, this.y) - camPos.y());
            float pz = (float) (Mth.lerp(partialTicks, this.zo, this.z) - camPos.z());

            float vx = (float) this.xd;
            float vy = (float) this.yd;
            float vz = (float) this.zd;
            float speed = Mth.sqrt(vx * vx + vy * vy + vz * vz);
            float distSq = px * px + py * py + pz * pz;
            float width = this.baseWidth * (1.0F - 0.45F * progress);
            this.quadSize = width;

            if (speed <= 0.015F || distSq <= 1e-6F) {
                super.render(buffer, camera, partialTicks);
                return;
            }

            float invDist = Mth.invSqrt(distSq);
            float vCamX = -px * invDist;
            float vCamY = -py * invDist;
            float vCamZ = -pz * invDist;

            float fx = vx / speed;
            float fy = vy / speed;
            float fz = vz / speed;

            // Side vector S = normalize(F x V_cam).
            float sx = fy * vCamZ - fz * vCamY;
            float sy = fz * vCamX - fx * vCamZ;
            float sz = fx * vCamY - fy * vCamX;
            float sLenSq = sx * sx + sy * sy + sz * sz;
            if (sLenSq <= 1e-6F) {
                super.render(buffer, camera, partialTicks);
                return;
            }
            float invSLen = Mth.invSqrt(sLenSq) * width;
            sx *= invSLen;
            sy *= invSLen;
            sz *= invSLen;

            float length = Math.min(2.1F, Math.max(width * 1.4F, width * (1.3F + speed * 8.5F)));
            float headX = px + fx * (length * 0.25F);
            float headY = py + fy * (length * 0.25F);
            float headZ = pz + fz * (length * 0.25F);
            float tailX = px - fx * (length * 0.75F);
            float tailY = py - fy * (length * 0.75F);
            float tailZ = pz - fz * (length * 0.75F);

            float u0 = this.getU0();
            float u1 = this.getU1();
            float v0 = this.getV0();
            float v1 = this.getV1();
            int light = LightTexture.FULL_BRIGHT;

            buffer.addVertex(headX + sx, headY + sy, headZ + sz).setUv(u1, v1).setColor(this.rCol, this.gCol, this.bCol, this.alpha).setLight(light);
            buffer.addVertex(headX - sx, headY - sy, headZ - sz).setUv(u1, v0).setColor(this.rCol, this.gCol, this.bCol, this.alpha).setLight(light);
            buffer.addVertex(tailX - sx, tailY - sy, tailZ - sz).setUv(u0, v0).setColor(this.rCol, this.gCol, this.bCol, this.alpha * 0.55F).setLight(light);
            buffer.addVertex(tailX + sx, tailY + sy, tailZ + sz).setUv(u0, v1).setColor(this.rCol, this.gCol, this.bCol, this.alpha * 0.55F).setLight(light);
        }
    }

    /**
     * Pinpoint 2-tick bright spark flash at metal impact point.
     */
    @OnlyIn(Dist.CLIENT)
    private static final class ImpactFlashParticle extends TextureSheetParticle {
        private final float startSize;

        ImpactFlashParticle(ClientLevel level, double x, double y, double z, SpriteSet sprites, float size) {
            super(level, x, y, z);
            this.startSize = size;
            this.quadSize = size;
            this.lifetime = 2;
            this.hasPhysics = false;
            this.rCol = 1.0F;
            this.gCol = 0.94F;
            this.bCol = 0.78F;
            this.alpha = 0.95F;
            this.pickSprite(sprites);
        }

        @Override
        public @NotNull ParticleRenderType getRenderType() {
            return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
        }

        @Override
        public int getLightColor(float partialTick) {
            return LightTexture.FULL_BRIGHT;
        }

        @Override
        public float getQuadSize(float partialTicks) {
            float progress = Mth.clamp(((float) this.age + partialTicks) / (float) this.lifetime, 0.0F, 1.0F);
            this.alpha = 0.95F * (1.0F - progress);
            return this.startSize * (1.0F - 0.55F * progress);
        }
    }

    /**
     * Surface-aligned bullet hole decal particle: stays crisp for 6 seconds (120 ticks),
     * then smoothly fades out over 2 seconds (40 ticks). Removes early if the host block is broken.
     */
    @OnlyIn(Dist.CLIENT)
    private static final class BulletHoleParticle extends TextureSheetParticle {
        //测试，记得改回120 40
        private static final int SOLID_TICKS = 1200; // 6 seconds at 20 TPS
        private static final int FADE_TICKS = 400;   // 2 seconds fade-out

        private final Vector3f uAxis;
        private final Vector3f vAxis;
        private final BlockPos hostPos;
        private final BlockPos lightPos;

        BulletHoleParticle(ClientLevel level, double x, double y, double z,
                           Vector3f normal, Vector3f tangent, Vector3f bitangent,
                           BlockPos hostPos, float halfSize, SpriteSet sprites) {
            super(level, x, y, z);
            this.lifetime = SOLID_TICKS + FADE_TICKS;
            this.quadSize = halfSize;
            this.hasPhysics = false;
            this.gravity = 0.0F;
            this.rCol = 1.0F;
            this.gCol = 1.0F;
            this.bCol = 1.0F;
            this.alpha = 0.92F;
            this.hostPos = hostPos;
            this.lightPos = BlockPos.containing(x + normal.x * 0.05, y + normal.y * 0.05, z + normal.z * 0.05);

            float angle = level.random.nextFloat() * Mth.TWO_PI;
            float cos = Mth.cos(angle);
            float sin = Mth.sin(angle);
            this.uAxis = new Vector3f(
                    tangent.x * cos + bitangent.x * sin,
                    tangent.y * cos + bitangent.y * sin,
                    tangent.z * cos + bitangent.z * sin
            );
            this.vAxis = new Vector3f(
                    -tangent.x * sin + bitangent.x * cos,
                    -tangent.y * sin + bitangent.y * cos,
                    -tangent.z * sin + bitangent.z * cos
            );
            this.pickSprite(sprites);
        }

        @Override
        public @NotNull ParticleRenderType getRenderType() {
            return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
        }

        @Override
        public void tick() {
            this.xo = this.x;
            this.yo = this.y;
            this.zo = this.z;
            if (this.age++ >= this.lifetime) {
                this.remove();
                return;
            }
            if (this.level.isLoaded(this.hostPos) && this.level.getBlockState(this.hostPos).isAir()) {
                this.remove();
            }
        }

        @Override
        public void render(@NotNull VertexConsumer buffer, @NotNull Camera camera, float partialTicks) {
            float ageTicks = (float) this.age + partialTicks;
            float currentAlpha;
            if (ageTicks <= SOLID_TICKS) {
                currentAlpha = 0.92F;
            } else {
                float fade = 1.0F - (ageTicks - SOLID_TICKS) / (float) FADE_TICKS;
                currentAlpha = 0.92F * Mth.clamp(fade, 0.0F, 1.0F);
            }
            if (currentAlpha <= 0.005F) {
                return;
            }

            Vec3 camPos = camera.getPosition();
            float px = (float) (this.x - camPos.x());
            float py = (float) (this.y - camPos.y());
            float pz = (float) (this.z - camPos.z());

            float ux = this.uAxis.x * this.quadSize;
            float uy = this.uAxis.y * this.quadSize;
            float uz = this.uAxis.z * this.quadSize;
            float vx = this.vAxis.x * this.quadSize;
            float vy = this.vAxis.y * this.quadSize;
            float vz = this.vAxis.z * this.quadSize;

            float u0 = this.getU0();
            float u1 = this.getU1();
            float v0 = this.getV0();
            float v1 = this.getV1();
            int light = this.level.isLoaded(this.lightPos)
                    ? LevelRenderer.getLightColor(this.level, this.lightPos)
                    : LightTexture.FULL_BRIGHT;

            buffer.addVertex(px + ux - vx, py + uy - vy, pz + uz - vz).setUv(u1, v1).setColor(this.rCol, this.gCol, this.bCol, currentAlpha).setLight(light);
            buffer.addVertex(px + ux + vx, py + uy + vy, pz + uz + vz).setUv(u1, v0).setColor(this.rCol, this.gCol, this.bCol, currentAlpha).setLight(light);
            buffer.addVertex(px - ux + vx, py - uy + vy, pz - uz + vz).setUv(u0, v0).setColor(this.rCol, this.gCol, this.bCol, currentAlpha).setLight(light);
            buffer.addVertex(px - ux - vx, py - uy - vy, pz - uz - vz).setUv(u0, v1).setColor(this.rCol, this.gCol, this.bCol, currentAlpha).setLight(light);
        }
    }

    @OnlyIn(Dist.CLIENT)
    public static final class BulletHoleProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public BulletHoleProvider(SpriteSet sprites) {
            this.sprites = sprites;
            BulletHitParticles.setBulletHoleSprites(sprites);
        }

        @Override
        public Particle createParticle(@NotNull SimpleParticleType type, @NotNull ClientLevel level,
                                       double x, double y, double z,
                                       double xSpeed, double ySpeed, double zSpeed) {
            Vector3f normal = new Vector3f(0F, 1F, 0F);
            Vector3f tangent = new Vector3f();
            Vector3f bitangent = new Vector3f();
            buildOrthonormalBasis(normal, tangent, bitangent);
            return new BulletHoleParticle(level, x, y, z, normal, tangent, bitangent,
                    BlockPos.containing(x, y - 0.05, z), 0.06F, this.sprites);
        }
    }
}
