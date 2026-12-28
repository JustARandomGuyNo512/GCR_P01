package com.sheridan.gcr.client.recoil.GPAF.export;

import com.sheridan.gcr.Client;
import com.sheridan.gcr.client.model.Bone;
import com.sheridan.gcr.client.model.modular.IModularModel;
import com.sheridan.gcr.modularSys.fire.IFireMode;
import com.sheridan.gcr.modularSys.modules.guns.IGun;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Shared math and bone-pivot helpers used by exported recoil updaters and camera handlers.
 */
@OnlyIn(Dist.CLIENT)
public final class ExportedPivotHelper {
    private ExportedPivotHelper() {}

    public static Vector3f resolveBone(IModularModel model, String boneName, float offsetX, float offsetY, float offsetZ) {
        Bone bone = model == null ? null : model.getBone(boneName);
        if (bone == null || bone.initialPose == null) {
            return null;
        }
        var bind = new Matrix4f();
        accumulateBindPose(bone, bind);
        return new Vector3f(bind.m30() + offsetX, bind.m31() + offsetY, bind.m32() + offsetZ);
    }

    private static void accumulateBindPose(Bone bone, Matrix4f transform) {
        if (bone.parent != null) {
            accumulateBindPose(bone.parent, transform);
        }
        var pose = bone.initialPose;
        if (pose != null) {
            transform.translate(pose.x, pose.y, pose.z).rotateZYX(pose.zRot, pose.yRot, pose.xRot);
        }
    }

    public static float radians(float degrees) {
        return (float) Math.toRadians((double) degrees % 360d);
    }

    public static float weightedRadians(float degrees, float coefficient) {
        return (float) Math.toRadians((double) degrees * coefficient % 360d);
    }

    public static long shotIntervalNanos(ItemStack stack, IGun gun) {
        IFireMode<?> mode = gun.getFireMode(stack);
        int baseRpm = gun.getRpm(stack);
        long interval = IFireMode.rpmToIntervalNanos(mode == null ? baseRpm : mode.modifyRpm(baseRpm));
        return interval > 0L ? interval : Client.WEAPON_STATUS.getFireIntervalNanos();
    }
}
