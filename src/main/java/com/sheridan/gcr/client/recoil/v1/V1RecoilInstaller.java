package com.sheridan.gcr.client.recoil.v1;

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
public final class V1RecoilInstaller {
    private V1RecoilInstaller() {}

    public static V1RecoilUpdater install() {
        return install((ExportedRecoilData) null);
    }

    public static V1RecoilUpdater install(ResourceLocation presetLocation) throws IOException {
        return install(ExportedRecoilData.load(presetLocation));
    }

    public static V1RecoilUpdater install(ExportedRecoilData data) {
        RecoilHandler handler = RecoilHandler.INSTANCE;
        IRecoilUpdater currentUpdater = handler.getRecoilUpdater();
        IRecoilUpdater previousUpdater = currentUpdater instanceof V1RecoilUpdater existing ? existing.getPrevious() : currentUpdater;

        IRecoilCameraHandler currentCamera = RecoilCameraHandler.getInstance();
        IRecoilCameraHandler previousCamera = currentCamera instanceof V1RecoilCameraHandler existing ? existing.getPrevious() : currentCamera;

        V1RecoilCameraHandler cameraHandler = new V1RecoilCameraHandler(previousCamera);
        V1RecoilUpdater updater = new V1RecoilUpdater(previousUpdater, cameraHandler);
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
        if (handler.getRecoilUpdater() instanceof V1RecoilUpdater existing) {
            handler.setRecoilUpdater(existing.getPrevious());
            RecoilVariableProviders.resetShotConfig();
            restored = true;
        }
        if (RecoilCameraHandler.getInstance() instanceof V1RecoilCameraHandler existing) {
            RecoilCameraHandler.setInstance(existing.getPrevious());
            restored = true;
        }
        return restored;
    }
}
