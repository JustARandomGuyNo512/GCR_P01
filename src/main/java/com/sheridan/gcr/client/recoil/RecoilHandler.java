package com.sheridan.gcr.client.recoil;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sheridan.gcr.client.model.modular.IGunModel;
import com.sheridan.gcr.client.recoil.GPAF.RecoilVariableProviders;

import com.sheridan.gcr.client.recoil.GPAF.export.ExportedRecoilData;
import com.sheridan.gcr.client.recoil.v1.V1RecoilInstaller;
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
        //INSTANCE.setRecoilUpdater(new RecoilUpdater());
        String test = """
                {
                  "version": 1,
                  "name": "AKM",
                  "gun": {
                    "stroke.ty": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.084872775,
                          "value": -0.0069518513
                        },
                        {
                          "time": 0.35181502,
                          "value": 0.005988737
                        },
                        {
                          "time": 0.5956786,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.035,
                      "activeIntervals": 0.45,
                      "recoveryIntervals": 1.35,
                      "ballisticGain": 0.0
                    },
                    "stroke.tz": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.057987496,
                          "value": 0.1522725
                        },
                        {
                          "time": 0.13014024,
                          "value": 0.14058779
                        },
                        {
                          "time": 0.27875522,
                          "value": -0.008023547
                        },
                        {
                          "time": 0.46499193,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.035,
                      "activeIntervals": 0.45,
                      "recoveryIntervals": 1.35,
                      "ballisticGain": 0.0
                    },
                    "rot_rand_fast.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.017991804,
                          "value": -0.46166664
                        },
                        {
                          "time": 0.11303704,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 1.0
                    },
                    "rot_rand_fast.ry": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.017641393,
                          "value": 0.45
                        },
                        {
                          "time": 0.113156766,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 1.0
                    },
                    "offest.tx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.25,
                          "value": 0.0135
                        },
                        {
                          "time": 0.5,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "offest.ty": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.25,
                          "value": 0.0135
                        },
                        {
                          "time": 0.50083333,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "roll_z.tx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.027590677,
                          "value": 0.028157232
                        },
                        {
                          "time": 0.117917426,
                          "value": -0.008492932
                        },
                        {
                          "time": 0.20770514,
                          "value": 0.0058997488
                        },
                        {
                          "time": 0.34775287,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 5.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "rise.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.032170046,
                          "value": -0.07918224
                        },
                        {
                          "time": 0.10928318,
                          "value": 1.7890087
                        },
                        {
                          "time": 0.36510247,
                          "value": -0.14222151
                        },
                        {
                          "time": 0.49,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.035,
                      "activeIntervals": 0.45,
                      "recoveryIntervals": 1.35,
                      "ballisticGain": 1.0
                    },
                    "rand_rot_slow.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.14531347,
                          "value": -0.5
                        },
                        {
                          "time": 0.6107235,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 1.0
                    },
                    "rand_rot_slow.ry": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.14743897,
                          "value": 0.5
                        },
                        {
                          "time": 0.61171335,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 1.0
                    },
                    "roll_z.rz": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.026430195,
                          "value": -5.211277
                        },
                        {
                          "time": 0.11377227,
                          "value": 4.770585
                        },
                        {
                          "time": 0.20111436,
                          "value": -2.9614792
                        },
                        {
                          "time": 0.31730336,
                          "value": 1.615696
                        },
                        {
                          "time": 0.416983,
                          "value": -0.9039238
                        },
                        {
                          "time": 0.6680341,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 6.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "back_kick.tx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.014310799,
                          "value": 0.016972482
                        },
                        {
                          "time": 0.029705273,
                          "value": -0.013795966
                        },
                        {
                          "time": 0.053111613,
                          "value": 0.009699943
                        },
                        {
                          "time": 0.078733936,
                          "value": -0.0065234234
                        },
                        {
                          "time": 0.12236113,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "back_kick.tz": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.03437208,
                          "value": 0.12543656
                        },
                        {
                          "time": 0.10098612,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "roll_kick.ty": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.032884914,
                          "value": -0.020430822
                        },
                        {
                          "time": 0.0715103,
                          "value": 0.0016099011
                        },
                        {
                          "time": 0.12371114,
                          "value": -7.181162E-4
                        },
                        {
                          "time": 0.16841725,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "roll_kick.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.010420774,
                          "value": 0.38403004
                        },
                        {
                          "time": 0.030299112,
                          "value": 0.47535998
                        },
                        {
                          "time": 0.058434263,
                          "value": -0.13560224
                        },
                        {
                          "time": 0.0947825,
                          "value": 0.101086415
                        },
                        {
                          "time": 0.16841725,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "roll_kick.ry": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.008314761,
                          "value": 0.22778888
                        },
                        {
                          "time": 0.028831974,
                          "value": -0.13036764
                        },
                        {
                          "time": 0.06008127,
                          "value": 0.15783644
                        },
                        {
                          "time": 0.09480271,
                          "value": -0.07720378
                        },
                        {
                          "time": 0.16841725,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "up_lift.ty": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.06386533,
                          "value": -0.0011903998
                        },
                        {
                          "time": 0.29348746,
                          "value": 0.009588084
                        },
                        {
                          "time": 0.57046354,
                          "value": -0.002408132
                        },
                        {
                          "time": 0.9310911,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "shake.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.013334211,
                          "value": 0.25224158
                        },
                        {
                          "time": 0.055555012,
                          "value": -0.14173055
                        },
                        {
                          "time": 0.100926615,
                          "value": 0.14326406
                        },
                        {
                          "time": 0.21861838,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "shake.ry": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.014804587,
                          "value": -0.23485124
                        },
                        {
                          "time": 0.05597512,
                          "value": 0.18956423
                        },
                        {
                          "time": 0.100086406,
                          "value": -0.08595611
                        },
                        {
                          "time": 0.2188981,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "offest.rz": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.1,
                          "value": 0.0
                        },
                        {
                          "time": 0.2,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    }
                  },
                  "camera": {
                    "view_rand_slow.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.030092867,
                          "value": 0.21395122
                        },
                        {
                          "time": 0.10780635,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "view_rand_slow.ry": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.030445607,
                          "value": 0.2168966
                        },
                        {
                          "time": 0.10795693,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "view_rand_fast.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.008833169,
                          "value": 0.23939931
                        },
                        {
                          "time": 0.081846796,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.5,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "view_rand_fast.ry": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.008895145,
                          "value": 0.24430983
                        },
                        {
                          "time": 0.082429506,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.5,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "view_up.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.016813677,
                          "value": 0.39297065
                        },
                        {
                          "time": 0.056455415,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "cam_shake.tz": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.031853694,
                          "value": -0.029380029
                        },
                        {
                          "time": 0.19670139,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 5.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "cam_shake.rx": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.026064001,
                          "value": -0.2148938
                        },
                        {
                          "time": 0.09174738,
                          "value": 0.14137757
                        },
                        {
                          "time": 0.16587801,
                          "value": -0.053723402
                        },
                        {
                          "time": 0.33250868,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "cam_shake.ry": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.01970611,
                          "value": 0.4949204
                        },
                        {
                          "time": 0.06058119,
                          "value": -0.22284664
                        },
                        {
                          "time": 0.09515004,
                          "value": 0.27833703
                        },
                        {
                          "time": 0.16161034,
                          "value": -0.115311116
                        },
                        {
                          "time": 0.33354586,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.0,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    },
                    "cam_shake.rz": {
                      "nodes": [
                        {
                          "time": 0.0,
                          "value": 0.0
                        },
                        {
                          "time": 0.03439051,
                          "value": 0.7104219
                        },
                        {
                          "time": 0.117403634,
                          "value": -0.28805685
                        },
                        {
                          "time": 0.20447287,
                          "value": 0.2424035
                        },
                        {
                          "time": 0.305102,
                          "value": -0.08615196
                        },
                        {
                          "time": 0.47843164,
                          "value": 0.0
                        }
                      ],
                      "interpolation": "SMOOTH",
                      "decay": 0.8,
                      "mapping": "NATIVE",
                      "activeEnd": 0.1,
                      "activeIntervals": 1.0,
                      "recoveryIntervals": 1.0,
                      "ballisticGain": 0.0
                    }
                  },
                  "params": {},
                  "data": {
                    "X1HZ": 3.5,
                    "Y1HZ": 4.0,
                    "X2HZ": 10.0,
                    "Y2HZ": 10.0,
                    "randHeatInc": 0.15,
                    "randHeatDec": 0.1
                  }
                }
                """;
        try {
            ExportedRecoilData data = ExportedRecoilData.load(test);
            V1RecoilInstaller.install(data);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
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
