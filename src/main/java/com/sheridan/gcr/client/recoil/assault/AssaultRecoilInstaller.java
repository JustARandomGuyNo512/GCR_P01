package com.sheridan.gcr.client.recoil.assault;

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
public final class AssaultRecoilInstaller {
    private AssaultRecoilInstaller() {}

    public static AssaultRecoilUpdater install() {
        return install((ExportedRecoilData) null);
    }

    public static AssaultRecoilUpdater install(ResourceLocation presetLocation) throws IOException {
        return install(ExportedRecoilData.load(presetLocation));
    }

    public static AssaultRecoilUpdater install(ExportedRecoilData data) {
        RecoilHandler handler = RecoilHandler.INSTANCE;
        IRecoilUpdater currentUpdater = handler.getRecoilUpdater();
        IRecoilUpdater previousUpdater = currentUpdater instanceof AssaultRecoilUpdater existing ? existing.getPrevious() : currentUpdater;

        IRecoilCameraHandler currentCamera = RecoilCameraHandler.getInstance();
        IRecoilCameraHandler previousCamera = currentCamera instanceof AssaultRecoilCameraHandler existing ? existing.getPrevious() : currentCamera;

        AssaultRecoilCameraHandler cameraHandler = new AssaultRecoilCameraHandler(previousCamera);
        AssaultRecoilUpdater updater = new AssaultRecoilUpdater(previousUpdater, cameraHandler);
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
        if (handler.getRecoilUpdater() instanceof AssaultRecoilUpdater existing) {
            handler.setRecoilUpdater(existing.getPrevious());
            RecoilVariableProviders.resetDataConfig();
            restored = true;
        }
        if (RecoilCameraHandler.getInstance() instanceof AssaultRecoilCameraHandler existing) {
            RecoilCameraHandler.setInstance(existing.getPrevious());
            restored = true;
        }
        return restored;
    }
}
