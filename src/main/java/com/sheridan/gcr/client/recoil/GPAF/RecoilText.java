package com.sheridan.gcr.client.recoil.GPAF;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
final class RecoilText {
    private RecoilText() {}

    // Keep the editor's strings inside GPAF, including when running from the dev checkout.
    static String text(String english, String chinese) {
        return "zh_cn".equals(Minecraft.getInstance().getLanguageManager().getSelected()) ? chinese : english;
    }

    static String diagnostic(Throwable error) {
        if (error instanceof RecoilPlan.ValidationException validation) {
            return text(validation.getMessage(), validation.chinese);
        }
        return error.getMessage();
    }
}
