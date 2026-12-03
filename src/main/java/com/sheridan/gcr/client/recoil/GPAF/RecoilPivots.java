package com.sheridan.gcr.client.recoil.GPAF;

import com.sheridan.gcr.client.model.Bone;
import com.sheridan.gcr.client.model.modular.IModularModel;
import com.sheridan.gcr.client.model.modular.ModuleModelRegister;
import com.sheridan.gcr.items.GunItem;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix4f;

import java.util.List;
import java.util.TreeSet;

import static com.sheridan.gcr.client.recoil.GPAF.RecoilDefinition.*;

@OnlyIn(Dist.CLIENT)
final class RecoilPivots {
    private RecoilPivots() {}

    static IModularModel heldModel() {
        var player = Minecraft.getInstance().player;
        if (player != null && player.getMainHandItem().getItem() instanceof GunItem item) {
            return ModuleModelRegister.get(item.getGun());
        }
        return null;
    }

    static List<String> boneNames(IModularModel model) {
        if (model == null) {
            return List.of();
        }
        var names = new TreeSet<String>();
        model.getRootBone().deptFirstTravel(bone -> {
            if (bone.initialPose != null && model.getBone(bone.name) == bone) {
                names.add(bone.name);
            }
        });
        return List.copyOf(names);
    }

    static Vec resolve(RecoilPlan.Group group, IModularModel model) {
        Pivot pivot = group.pivot();
        Vec offset = pivot.offset();
        if (pivot.type() == PivotType.MODEL) {
            return offset;
        }
        var bone = model == null ? null : model.getBone(pivot.boneName());
        if (bone == null || bone.initialPose == null) {
            return null;
        }
        // Use the model's rest pose so frame animations cannot move this pivot during recoil.
        var bind = new Matrix4f();
        accumulateBindPose(bone, bind);
        return new Vec(bind.m30() + offset.x(), bind.m31() + offset.y(), bind.m32() + offset.z());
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
}
