package com.sheridan.gcr.client.recoil.test5;

import com.sheridan.gcr.client.recoil.IRecoilCameraHandler;
import com.sheridan.gcr.client.recoil.IRecoilUpdater;
import com.sheridan.gcr.client.recoil.RecoilCameraHandler;
import com.sheridan.gcr.client.recoil.RecoilHandler;
import com.sheridan.gcr.client.recoil.GPAF.RecoilVariableProviders;
import com.sheridan.gcr.client.recoil.GPAF.export.ExportedRecoilData;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.io.IOException;

@OnlyIn(Dist.CLIENT)
public final class Test5RecoilInstaller {
    private Test5RecoilInstaller() {}

    public static Test5RecoilUpdater install() {
        return install((ExportedRecoilData) null);
    }

    public static Test5RecoilUpdater install(ResourceLocation presetLocation) throws IOException {
        return install(ExportedRecoilData.load(presetLocation));
    }

    public static Test5RecoilUpdater install(ExportedRecoilData data) {
        RecoilHandler handler = RecoilHandler.INSTANCE;
        IRecoilUpdater currentUpdater = handler.getRecoilUpdater();
        IRecoilUpdater previousUpdater = currentUpdater instanceof Test5RecoilUpdater existing ? existing.getPrevious() : currentUpdater;

        IRecoilCameraHandler currentCamera = RecoilCameraHandler.getInstance();
        IRecoilCameraHandler previousCamera = currentCamera instanceof Test5RecoilCameraHandler existing ? existing.getPrevious() : currentCamera;

        Test5RecoilCameraHandler cameraHandler = new Test5RecoilCameraHandler(previousCamera);
        Test5RecoilUpdater updater = new Test5RecoilUpdater(previousUpdater, cameraHandler);
        if (data != null) {
            updater.applyData(data);
        }
        handler.setRecoilUpdater(updater);
        RecoilCameraHandler.setInstance(cameraHandler);
        return updater;
    }

    public static boolean restorePrevious() {
        RecoilHandler handler = RecoilHandler.INSTANCE;
        boolean restored = false;
        if (handler.getRecoilUpdater() instanceof Test5RecoilUpdater existing) {
            handler.setRecoilUpdater(existing.getPrevious());
            RecoilVariableProviders.resetDataConfig();
            restored = true;
        }
        if (RecoilCameraHandler.getInstance() instanceof Test5RecoilCameraHandler existing) {
            RecoilCameraHandler.setInstance(existing.getPrevious());
            restored = true;
        }
        return restored;
    }
}
