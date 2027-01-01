package com.sheridan.gcr.client.recoil;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sheridan.gcr.client.model.modular.IGunModel;
import com.sheridan.gcr.client.recoil.GPAF.RecoilVariableProviders;

import com.sheridan.gcr.client.recoil.GPAF.export.ExportedRecoilData;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.io.IOException;

@OnlyIn(Dist.CLIENT)
public class RecoilHandler {
    /**
     * 武器线程（100Hz update / onShoot）和客户端主线程（渲染、热重载）都会读它，
     * 所以必须是 volatile：热重载在主线程换实例后，武器线程要能立刻看到新对象。
     */
    private volatile IRecoilUpdater recoilUpdater;
    public static final RecoilHandler INSTANCE = new RecoilHandler();


    private RecoilHandler() {}

    static {
        INSTANCE.setRecoilUpdater(new RecoilUpdater());
    }

    public void update(float delta) {
        RecoilVariableProviders.update(delta);
        IRecoilUpdater updater = recoilUpdater;
        if (updater != null) {
            updater.update(delta);
        }
    }

    public void onShoot(Player player) {
        RecoilVariableProviders.onShoot();
        IRecoilUpdater updater = recoilUpdater;
        if (updater != null) {
            try {
                updater.onShoot(player);
            } catch (Exception ignored) {}
        }
    }

    public void onGunEquip() {
        RecoilVariableProviders.onGunEquip();
        IRecoilUpdater updater = recoilUpdater;
        if (updater != null) {
            updater.onGunEquip();
        }
    }

    public void applyTransformPost(PoseStack poseStack, boolean aiming, float particleTicks, IGunModel model) {
        IRecoilUpdater updater = recoilUpdater;
        if (updater != null) {
            updater.applyTransformPost(poseStack, aiming, particleTicks, model);
        }
    }


    public synchronized void setRecoilUpdater(IRecoilUpdater recoilUpdater) {
        this.recoilUpdater = recoilUpdater;
    }


    public IRecoilUpdater getRecoilUpdater() {
        return recoilUpdater;
    };
}
