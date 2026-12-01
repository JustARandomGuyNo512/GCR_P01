# 新后坐力原型交接

更新于 2026-11-30。当前 `RecoilHandler` 默认使用本包的 `DemoRecoilUpdater`。

## 目标与已确认的取舍

- Pitch / Yaw 的幅度应可预知、可按比例调控，运动应有惯性和力学观感。最终由慢随机摆动、快随机摆动和独立的 Pitch 上跳组成，back / shake 用于补充视觉冲击。
- 用户接受不同 RPM 对同一时间曲线进行不同的逐发采样，也接受低 RPM（<600） 发间回落造成散布差异。`activity` 和随机热度进度均为 1 时，随机摆动按时间推进，相同初始条件下的轨迹与 RPM 无关。
- 仍以保留独立的 `noiseHz / noiseAlpha / omega / zeta` 调控能力为方向，先前讨论的固定临界阻尼方案未采用。

## 当前实现

- `NoiseRecoilData.Layer` 定义基础 Pitch / Yaw 半幅上界、噪声推进频率、EMA 平滑系数、弹簧固有频率和阻尼比。`range=4` 表示单层单轴输出以 ±4° 为边界。
- `NoiseRotationSpring` 使用 `SmoothNoise1D`、EMA 和 `Spring1D.updateLimited()`。构造时按 100 Hz 预热并采样满 activity 的响应，以两轴绝对位置的第 95 百分位标定增益，输出在边界附近平滑压缩，再乘范围。
- 因此调慢弹簧后，持续摆动仍能接近配置范围。短点射的峰值、启动和回正时间仍受响应参数影响，range 也不保证每次点射触及边界。
- `NoiseRecoilHandler` 合成两层。每发将 activity 设为 1，超过 holdTime 后指数回落，activity 作用于弹簧目标。
- `recoilHeat`、`randHeatGlobal` 和 `randHeatLocal` 分别使用自己的 `RecoilHeatProfile` 和累计状态。三路共用逐发累积和逐帧回落的算法，各自配置打满发数、回落量和回落延迟。随机层用本层热度计算 `start + (1 - start) × heat^exp`，再乘 `activity` 缩放弹簧目标。默认 global 从 0.35 起步，local 从 0.65 起步，两层的 `exp` 都是 1。
- `NoiseRecoilData.MainPitch` 用角度上限 `maxPitch`、固有频率和阻尼比配置一维上抬弹簧，按半隐式欧拉推进。Demo 当前使用 7°、10 rad/s、0.8。`DemoRecoilUpdater.mainPitchProgress()` 以二次缓出将开火时的线性热度映射到上抬冲量的峰值比例。主上抬同时计入枪模的本地旋转和逻辑俯仰偏移，两个出口均使用向上的方向。
- 连射首次打满主热度时直接达到 `maxPitch`。后续满热射击刷新回正目标并保留弹簧位置和速度，减少逐发触顶造成的磕头。目标从每发之后立即下降，0.25 秒时回到零，弹簧按自身响应继续回正。
- `NoiseRecoilData.Back` 配置独立的 Z 轴后移弹簧。每发向模型 +Z 方向叠加 `impact`（模型单位/秒），默认值为 12，设为 0 可关闭后移。弹簧以零为目标，用 `omega`（默认 28 rad/s）和 `zeta`（默认 1）控制回位。热度与 ADS 补偿不参与这一路位移的计算。
- `DemoRecoilUpdater` 负责接口适配、时间、热度、视觉混合和渲染快照插值。换枪入口单独传入当前枪的 `VisualRecoilMix`，热重载会保留该配置。Demo 初始使用旧 M4A1 的视觉参数，传 `null` 可关闭附加振荡。已移除 `VisualShakeProfile`，Demo 的视觉层直接应用旧公式。每发重新采样相位，并按该发经过的实际时间、热度和 ADS 进度计算振荡。Z 轴振荡取 `backOmegaMin` 并与独立弹簧的插值位移相加。

## 动态范围入口

- `DemoRecoilUpdater.setRecoilRanges(globalPitch, globalYaw, localPitch, localYaw)` 接收度数，可从外部线程发布四轴范围，武器线程在下一次有效 update 一起读取。
- `calculateRecoilRanges(requested, dt)` 是 updater 内预留的自定义算法方法，目前原样返回 requested。可在此读取武器属性并计算范围，每帧从请求值或 Layer 基础值计算，避免倍率反复累乘。
- `NoiseRotationSpring.setRanges()` 支持非负有限值和归零，直接线性缩放输出，保留标定、相位和弹簧状态。范围突变会立即作用于逻辑角度，需要过渡时在 updater 中用 dt 做平滑。共享的请求字段为 volatile 不可变 record，弹簧只在武器线程修改。

## 验证与待办

- 用户已实机确认随机摆动的幅度语义。动态范围改动此前通过 `compileJava` 和独立数值验证，覆盖缩放、归零恢复、相位保持、非法值和 reset。
- 本轮独立验证覆盖视觉振荡公式、ADS、枪模矩阵、三秒截止，以及主上抬方向、首次满热触顶、热度下降前回正和满热连射的逐发连续性。以当前 Demo 参数在 600 RPM 下模拟，满热后八发内的主俯仰比 7° 上限最多低 0.451°。
- 本轮 `compileJava` 和 `runClient` 因 Gradle 无法解析 Gson 2.10.1 未完成。半隐式欧拉后的主上抬手感、动态范围调控和专用服务器仍待实机验证。
- 待完成武器属性到动态范围的实际算法，以及相机与枪模的旋转分配。当前 `getCameraSpeed()` 返回零。
