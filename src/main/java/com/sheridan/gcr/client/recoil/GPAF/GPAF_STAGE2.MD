# GPAF 表达式与曲线参数系统重构实施计划

## 0. 项目目标与实施原则

本次工作针对 GPAF 的表达式系统、变量池、别名表，以及曲线和节点的动态参数交互能力进行架构设计与实现。

GPAF 是一个基于 Java 的编辑器和代码生成工具。用户在 GPAF 中编辑曲线、变量和表达式，编辑器负责预览计算结果，最终将配置导出为普通 Java 源代码，由目标项目通过 Gradle 正常编译。

**GPAF 不应在生成代码的目标项目运行时进行动态 Java 编译、动态类加载、脚本执行或任意文件读取。**

核心目标：

1. 建立统一的数学表达式解析与执行机制。
2. 建立可扩展的变量池，支持程序注册的变量和用户自定义变量。
3. 建立全局及曲线局部别名机制。
4. 重新梳理 Curve、Axis、节点和交互参数的抽象关系。
5. 支持曲线级和节点级动态参数表达式。
6. 为最终 Java 源码生成提供统一的变量转换接口。
7. 保证架构具备扩展性，同时避免不必要的抽象、重复计算和运行时对象分配。

### 实施原则

- 修改前必须先阅读现有项目代码，梳理现有 Curve、Axis、Node、编辑器交互和序列化结构。
- 不要直接在现有类上不断添加字段来实现新功能。
- 优先建立清晰的数据模型，再迁移现有实现。
- 尽量复用现有 GUI、序列化和渲染基础设施。
- 避免为了抽象而抽象，不要引入不必要的 Context、Manager、Factory 层级。
- 不要破坏现有项目的其他功能和已有数据。
- 不确定的节点动态交互功能不要擅自扩展，先完成明确的基础架构。

---

# 1. 表达式系统（Expression System）

## 1.1 技术选型

使用 **exp4j** 作为 GPAF 的数学表达式解析与计算引擎。

Maven 坐标：

- Group: `net.objecthunter`
- Artifact: `exp4j`
- Version: `0.4.8`

必须使用稳定发布版本，不使用 SNAPSHOT、开发分支或未经验证的替代版本。

exp4j 负责：

- 数学表达式解析。
- 数学表达式编译。
- 数学表达式求值。
- 常用数学函数计算。
- 表达式语法错误检测。

表达式采用数学表达式语法，例如：

```text
0.5 * rand1 + 0.5 * adsProgress + sin(x)
```

不要将 GPAF 表达式设计成 JavaScript 或其他独立脚本语言。

需要注意，exp4j 并不支持完整 Java 语法。GPAF 应当定义一个明确的数学表达式子集，并在导出时将其转换为合法 Java 表达式。

## 1.2 Gradle 依赖打包

必须使用 Gradle Shadow 插件，将 exp4j 及其必要运行时依赖打包进 GPAF 最终 JAR。

原因：

仅通过普通 Gradle `implementation` 添加 exp4j，最终产物不一定包含依赖类。独立运行或分发 GPAF 时可能出现：

```text
ClassNotFoundException
NoClassDefFoundError
```

因此必须配置 `shadowJar`，确保最终分发的 JAR 包含 exp4j 类。

要求：

1. 检查当前 Gradle Wrapper 版本。
2. 使用与当前 Gradle 版本兼容的稳定版 Shadow 插件。
3. 优先使用插件 ID `com.gradleup.shadow`。
4. 配置 exp4j 为正常运行时依赖，并确保进入 Shadow 打包结果。
5. 检查最终分发任务是否使用 ShadowJar 产物，而不是仍然分发普通 jar。
6. 保留项目原本的 manifest、资源文件、服务配置和其他打包规则。
7. 如果使用包重定位，确保 exp4j 的类引用和相关资源不会受到破坏。

不要为了使用最新 Shadow 版本而盲目升级整个 Gradle Wrapper。应根据现有构建环境选择兼容版本。

版本参考：

- Shadow 9.6.1 要求 Gradle 9.2 或更高版本。
- Shadow 8.3.x 系列兼容较早的 Gradle 8.x 环境。

## 1.3 表达式预处理机制

这是表达式系统的核心要求。

GPAF 表达式允许用户使用变量别名，例如：

```text
0.5 * rand1 + 0.5 * adsProgress + sin(x)
```

其中：

```text
rand1       -> CONST.shotRandom
adsProgress -> GCR.adsProgress
```

别名本身不是 exp4j 的变量，也不直接传递给 exp4j。

在构建 exp4j Expression 之前，必须先执行完整的表达式预处理：

```text
用户输入表达式
    ↓
解析表达式中的别名
    ↓
通过 AliasScope 找到别名对应的变量绑定
    ↓
通过 VariablePool 获取当前变量值
    ↓
将别名替换为对应的数值字面量
    ↓
得到普通数学表达式字符串
    ↓
ExpressionBuilder
    ↓
build()
    ↓
evaluate()
```

示例：

原始表达式：

```text
0.5 * rand1 + 0.5 * adsProgress + sin(x)
```

变量池当前值：

```text
rand1       = 0.37
adsProgress = 0.8
```

预处理结果：

```text
0.5 * 0.37 + 0.5 * 0.8 + sin(x)
```

然后才交给：

```java
new ExpressionBuilder(processedExpression).build()
```

**禁止在别名尚未解析的情况下直接将原始表达式交给 ExpressionBuilder。**

### 预处理实现要求

- 不要通过简单的全局字符串替换来处理所有情况。
- 应识别表达式中的完整标识符，避免将 `rand1` 错误替换进 `rand10`。
- 避免替换数学函数名称、数字字面量以及其他非变量标识符。
- 对不存在的别名给出明确错误。
- 对无法获取的变量值给出明确错误。
- 对 NaN、Infinity 等无法作为预期数值输入的情况进行处理。
- 保留错误位置或原始表达式信息，方便编辑器定位问题。
- 正确处理空格、括号、嵌套数学函数和负数。
- 对表达式语法进行限制，避免用户输入不支持的 Java 或脚本语法。

建议使用 tokenizer 或专门的表达式预处理器，而不是不断叠加简单正则替换。

### 动态变量更新

由于变量值会随预览状态改变，替换后的表达式内容也会发生变化。

因此必须明确表达式缓存策略：

- 表达式文本没有变化且依赖变量值没有变化时，可以复用已经构建的 Expression。
- 依赖变量值变化后，必须重新生成预处理字符串并更新计算结果。
- 不允许继续使用包含旧变量值的 Expression 产生错误预览。
- 应评估重新构建 Expression 的成本，避免无意义的重复构建和对象分配。
- 不同曲线或预览实例不得错误共享具有可变状态的 Expression。

第一版优先保证语义正确，再根据性能测试优化缓存策略。

## 1.4 Java 代码导出

预览和 Java 导出是两个不同的处理路径。

预览：

```text
Alias -> VariablePool.get(name) -> 数值字面量
```

Java 导出：

```text
Alias -> VariablePool.transform(name) -> Java 表达式
```

例如：

```text
adsProgress
```

预览阶段：

```text
0.8
```

导出阶段：

```java
Client.getAimingProgress()
```

数学函数也需要建立统一映射，例如：

```text
sin(x) -> Math.sin(x)
cos(x) -> Math.cos(x)
sqrt(x) -> Math.sqrt(x)
```

对于 GPAF 自定义数学函数，应提供明确的 Java 导出映射。

最终生成的必须是普通、合法的 Java 表达式。

---

# 2. 变量池（Variable Pool）

## 2.1 设计目标

变量池是 GPAF 表达式系统的数据来源。

它负责：

- 管理变量命名空间。
- 提供变量列表和变量元数据。
- 根据变量名称获取当前值。
- 将变量转换为对应 Java 表达式。
- 管理允许用户自定义变量的能力。

变量池必须支持第三方开发者通过统一 API 注册自己的变量提供者。

不要让表达式解析器直接依赖 GCR 的具体实现。

## 2.2 变量来源

第一版支持三种变量来源。

### A. Programmatic Variable Provider（编程式变量源）

由 GCR 或其他集成方通过 GPAF API 注册。

例如：

```text
Namespace: GCR

Variables:
- shotRandom
- recoilHeat
- adsProgress
- distFromLastShoot
```

变量由注册方实现实际读取和 Java 代码生成。

建议抽象：

```java
interface VariableProvider {
    String getNamespace();

    List<VariableDefinition> getParameters();

    double get(String name);

    String transform(String name);

    boolean canAddCustomVariable();
}
```

上述接口仅用于表达设计意图，具体命名和返回类型应结合现有代码决定。

约束：

- `get(String name)` 必须由具体变量提供者实现。
- `transform(String name)` 必须由具体变量提供者实现。
- 不要为这两个方法额外增加 EvaluationContext、CodegenContext 等参数。
- 具体集成方可以根据自身项目需要，在最终导出的 Java 代码中处理运行时上下文。
- 不要让 GPAF 核心系统依赖 GCR 的类或对象。

### B. Inline Variable（自定义内联变量）

Inline 是用户自定义的调试或实验参数。

例如：

```text
Namespace: CONST

shotRandom = 0.37
debugOffset = 0.25
```

特点：

- 变量值由用户直接设置。
- 预览时直接返回变量值。
- 导出时直接生成数值字面量。
- 不需要从外部数据对象读取。
- 适合快速调试和曲线参数实验。

例如：

```text
debugOffset
```

导出：

```java
0.25
```

### C. Param Variable（自定义参数变量）

Param 与 Inline 的区别在于 Java 导出行为。

Param 代表从某个数据对象或属性系统中读取参数。

例如：

```text
Namespace: PARAM

recoilMultiplier
spreadMultiplier
```

预览阶段从编辑器提供的数据或默认值中读取。

导出阶段生成对应的数据读取代码：

```java
data.getRecoilMultiplier()
```

Param 的代码生成规则应由其绑定或数据提供者决定，不要将 GCR 配件属性系统的内部实现硬编码到 GPAF。

特点：

- 支持默认值。
- 支持参数描述。
- 支持数据类型和取值范围。
- 支持 Java 代码生成。
- 为以后连接 GCR 配件属性系统预留接口。

## 2.3 VariableDefinition

每个变量应有独立定义，不能只使用一个名称和数值。

建议包含：

- name：变量名称。
- type：变量类型。
- description：变量描述。
- defaultValue：默认值。
- minValue / maxValue：可选取值范围。
- source：变量来源或绑定类型。

第一版至少需要支持数值类型。

目前表达式引擎使用 double 进行计算，因此需要明确其他数据类型如何处理。不要未经设计就让字符串、对象等类型进入数学表达式。

## 2.4 注册机制

需要建立统一的 VariableRegistry。

职责：

- 注册 VariableProvider。
- 按 namespace 查找 Provider。
- 获取指定 namespace 的参数列表。
- 根据 namespace 和变量名称读取变量。
- 根据 namespace 和变量名称转换 Java 表达式。
- 检查重复注册和变量命名冲突。

注意：

变量池是变量源的注册与访问入口，不应承担表达式解析、曲线数据管理或编辑器 GUI 职责。

---

# 3. 别名表（Alias System）

## 3.1 设计目标

别名用于简化表达式中的变量引用。

用户不需要反复书写：

```text
get(GCR, adsProgress)
```

而可以定义：

```text
ads -> GCR.adsProgress
```

然后直接在表达式中使用：

```text
0.5 * ads + sin(x)
```

别名不是实际变量，不保存变量值。它只是变量池中某个变量的引用。

## 3.2 别名定义

一个别名至少需要包含：

- aliasName：别名名称。
- namespace：目标变量命名空间。
- variableName：目标变量名称。

例如：

```text
rand1 -> CONST.shotRandom
ads   -> GCR.adsProgress
heat  -> GCR.recoilHeat
```

别名解析后必须能够定位到唯一的变量绑定。

## 3.3 Curve Scope

每条曲线拥有独立的局部别名表。

Curve 定义别名，Axis 使用别名。

例如：

```text
Curve Aliases:

rand1 -> CONST.shotRandom
ads   -> GCR.adsProgress
heat  -> GCR.recoilHeat
```

该曲线下的六个 Axis：

```text
TX
TY
TZ
RX
RY
RZ
```

都可以使用这些别名。

**Axis 不拥有独立的别名定义权，只能引用所属 Curve 的别名。**

这样可以避免六个 Axis 分别维护相同的变量映射。

## 3.4 Global Alias（预留）

全局别名可以让多条曲线共享常用变量引用。

例如：

```text
ads   -> GCR.adsProgress
noise -> CONST.shotRandom
```

建议：

- 架构上预留 Global Alias Scope。
- 第一版不要求实现完整的全局别名编辑 UI。
- 曲线局部别名优先级高于全局别名。
- 局部别名允许覆盖同名全局别名，但必须在 UI 中明确显示作用域。
- 不允许别名链和循环引用。
- 不存在的别名必须明确报错。

## 3.5 别名与表达式的关系

别名解析应该是独立模块。

建议流程：

```text
Expression
    ↓
AliasResolver
    ↓
VariableRegistry
    ↓
VariableProvider
    ↓
get(name)
```

Java 导出使用：

```text
Expression
    ↓
AliasResolver
    ↓
VariableRegistry
    ↓
VariableProvider
    ↓
transform(name)
```

不要让 exp4j 直接了解 namespace、Provider 或 AliasScope。

---

# 4. Curve、Axis、Node 与交互参数架构重构

## 4.1 当前问题

目前曲线和 Axis 的抽象不够清晰。

在继续增加动态参数之前，必须先检查现有实现，明确：

- Curve 表示什么。
- Axis 表示什么。
- Node 表示什么。
- 曲线插值数据存放在哪里。
- 动态参数存放在哪里。
- 编辑器拖动节点时实际修改哪些数据。
- 曲线预览如何读取参数。
- Java 导出如何消费曲线配置。

不要将 Curve、Axis、Node 和所有交互参数混合成一个大型数据类。

本阶段最重要的工作是重新建立清晰的抽象关系。

## 4.2 目标抽象

建议将系统拆分为三个相互独立的概念。

### A. Curve（曲线）

Curve 表示一条完整的曲线配置。

主要职责：

- 管理曲线标识和基础信息。
- 管理所属 Axis。
- 管理曲线局部别名。
- 管理曲线级动态参数。
- 管理曲线的静态播放和插值配置。

Curve 不应直接承担节点 GUI 拖动逻辑。

### B. Axis（轴）

Axis 表示曲线输出所对应的变换分量。

目前支持六个轴：

```text
TX
TY
TZ
RX
RY
RZ
```

Axis 主要职责：

- 表示对应的输出分量。
- 持有该轴自己的曲线几何数据。
- 提供曲线采样和插值能力。
- 引用所属 Curve 的别名作用域。
- 提供轴级输出参数。

Axis 不应该重复维护一套变量池或别名表。

需要检查当前 Axis 是否同时承担了曲线数据、运行时变换、GUI 状态和动态参数等多种职责。如果存在，应拆分。

### C. Interaction Parameters（交互参数）

交互参数表示曲线或节点在运行时计算时使用的动态参数。

它们与曲线几何数据分离。

例如：

```text
Curve:
    PlaybackRate
    AmplitudeScale
    BlendWeight

Axis:
    OutputScale
    OutputOffset

Pivot:
    PivotWeight

Node:
    ValueExpression
    ValueScale
    ValueOffset
```

上述只是目标功能示例，不代表必须全部照此实现。

必须先确定参数所属层级和实际语义，再决定最终数据结构。

## 4.3 Curve-level 动态参数

第一版重点考虑以下参数。

### Amplitude Scale

整体输出缩放。

建议区分：

- Translation Scale
- Rotation Scale
- 可选的统一 Amplitude Scale

用途：

根据枪械后坐力倍率、配件属性等调整曲线输出幅度。

例如：

```text
GCR.recoilMultiplier
```

### Playback Rate

动态播放速度。

用于根据当前枪械 RPM 等变量调整曲线播放进度。

例如参考射速为 600 RPM：

```text
currentRPM / 600
```

播放进度：

```text
curveTime = elapsedTime * playbackRate
```

要求：

- 原始节点时间坐标保持不变。
- Playback Rate 只影响采样时的时间输入。
- 不要为了改变播放速度而重写节点位置。
- 明确处理零值、负值和无效值。
- 明确它与现有 Lifetime、Queue、DampedQueue、Fixed 等时间模式之间的关系。

### Pivot Weight

控制曲线输出在不同 Pivot 上的权重分配。

需要支持不同权重模式：

1. Independent：每个 Pivot 独立乘以权重，不归一化。
2. Normalized：权重归一化后分配，总权重为 1。
3. Normalized + Global Scale：先归一化分配，再应用整体缩放。

归一化时需要处理权重总和为零的情况，避免 NaN 或 Infinity。

### Blend Weight

控制曲线输出参与最终变换的程度。

它与 Amplitude Scale 的语义不同：

- Amplitude Scale 改变输出数值。
- Blend Weight 控制输出参与混合的比例。

如果多个曲线可以共同影响同一个变换目标，Blend Weight 尤其重要。

### Output Offset

对最终输出施加额外偏移。

是否需要第一版实现，取决于现有曲线系统是否已经具有等价功能。

## 4.4 Axis-level 参数

Axis 可以拥有自己的输出参数，例如：

- Output Scale
- Output Offset

这些参数只影响当前 Axis。

需要明确 Curve-level 和 Axis-level 缩放的组合顺序。

不要让同一个缩放功能在 Curve 和 Axis 中出现语义重叠而没有明确优先级。

## 4.5 Node-level 动态参数

目前 Node 的动态交互需求尚不明确。

因此本阶段不要擅自实现大量节点动态属性。

第一版建议只考虑：

- Value Expression：节点输出值表达式。
- Value Scale：节点输出值缩放。
- Value Offset：节点输出值偏移。

节点的以下属性暂时保持静态：

- X / Time。
- Node Order。
- Interpolation Type。
- Bezier Handle Position。
- Tangent Mode。

原因：

这些属性决定曲线的几何结构和插值拓扑。动态修改它们会增加节点重排、插值预计算失效、GUI 编辑状态变化等复杂度。

节点拖动应该首先保持原有的直观语义：

- 水平拖动改变节点时间坐标。
- 垂直拖动改变节点输出值。
- 控制柄拖动改变插值形状。

动态参数不应破坏这些编辑行为。

如果节点 Value Expression 最终实现，应复用 Curve 的 AliasScope，不允许每个 Node 独立维护一套变量池。

## 4.6 参数与曲线几何数据分离

这是本次重构的关键约束。

静态曲线配置：

- 节点位置。
- 节点顺序。
- 插值类型。
- Bezier 控制柄。
- 轴类型。
- Pivot 结构。

动态交互参数：

- Playback Rate。
- Amplitude Scale。
- Blend Weight。
- Pivot Weight。
- Output Offset。
- Node Value Expression。

静态配置负责描述曲线结构。

动态参数负责描述曲线在当前运行状态下如何表现。

不要因为动态参数改变就重新构建整条曲线的几何结构。

## 4.7 预计算与性能

在架构允许的情况下，应将静态曲线结构编译或预计算为 Curve Plan。

要求：

- 节点排序和静态插值结构只在曲线配置变化时更新。
- 动态参数在求值时更新。
- 不要每帧重新排序节点。
- 不要每帧深拷贝 Curve、Axis 或 Node。
- 不要每帧创建大量临时对象。
- 不要因为动态变量变化而重复构建不必要的静态数据。

---

# 5. 编辑器 GUI 与交互

## 5.1 变量编辑

需要提供变量列表 UI：

- 显示 namespace。
- 显示变量名称。
- 显示描述。
- 显示类型。
- 显示当前预览值。
- 根据变量来源提供对应编辑方式。

Inline 和 Param 应有明显区分。

Programmatic 变量由注册方提供，通常不允许直接修改实际值。

## 5.2 别名编辑

Curve 应有局部 Alias 编辑区域。

需要支持：

- 添加别名。
- 删除别名。
- 修改别名目标。
- 从已注册变量列表中选择 namespace 和变量。
- 检查重名。
- 检查不存在的变量。
- 显示别名当前解析值。
- 显示别名对应的真实变量来源。

Axis 编辑器中只提供别名引用能力，不提供独立别名定义。

## 5.3 动态参数编辑

动态参数应该能够在静态值和表达式之间切换。

建议采用明确的参数模式：

```text
Static Value
Expression
```

静态值不需要经过表达式引擎。

Expression 模式下使用 GPAF 表达式系统，并复用当前 Curve 的别名作用域。

需要支持：

- 表达式输入。
- 实时预览。
- 语法错误提示。
- 未定义别名提示。
- 当前表达式计算结果显示。

不要为每个动态参数重复实现一套表达式解析逻辑。

---

# 6. Java 代码生成

代码生成必须复用变量池和别名系统。

预览和导出采用不同的变量解析方式：

| 场景 | 变量处理 |
|---|---|
| 编辑器预览 | get(name)，转换为数值字面量 |
| Java 导出 | transform(name)，转换为 Java 表达式 |

例如：

```text
rand1 -> CONST.shotRandom
```

预览：

```text
0.37
```

Java 导出：

```java
Client.getShotRandom()
```

Inline：

```text
debugOffset = 0.25
```

导出：

```java
0.25
```

Param：

```text
recoilMultiplier
```

导出：

```java
data.getRecoilMultiplier()
```

要求：

- 导出的代码必须是合法 Java。
- 不允许将 exp4j 的 Expression 对象或表达式字符串作为目标运行时依赖。
- 不允许导出需要动态编译或动态加载的代码。
- 不允许将 GPAF 编辑器自身的变量池运行时逻辑带入 GCR。
- Java 导出必须能够在没有 GPAF 依赖的情况下正常编译和运行。

---

# 7. 实施阶段

## Phase 1：现有代码审查与架构梳理

在修改代码前：

1. 找到现有 Curve、Axis、Node 定义。
2. 找到节点 GUI 编辑和拖动逻辑。
3. 找到现有曲线预览和插值实现。
4. 找到现有序列化和 Java 导出实现。
5. 找到现有表达式或变量相关代码。
6. 分析当前类之间的依赖和职责重叠。

输出一份简要架构分析，明确：

- 哪些类可以保留。
- 哪些类需要拆分。
- 哪些类需要重构。
- 哪些现有功能可能受到影响。

不要在没有理解现有结构前直接进行大规模替换。

## Phase 2：表达式系统

实现：

1. 引入 exp4j 0.4.8。
2. 配置 ShadowJar。
3. 实现表达式预处理器。
4. 实现别名解析入口。
5. 实现变量值替换。
6. 使用 ExpressionBuilder 构建表达式。
7. 实现表达式错误反馈。
8. 实现 Java 表达式导出映射。

验收：

- 普通四则运算正常。
- 数学函数正常。
- 括号和嵌套表达式正常。
- 别名能够替换成变量池中的实际数值。
- 不存在的别名能明确报错。
- 变量值改变后预览结果能够正确更新。
- 最终 ShadowJar 可以独立加载 exp4j，不出现 ClassNotFoundException。

## Phase 3：变量池

实现：

1. VariableProvider 抽象。
2. VariableDefinition。
3. VariableRegistry。
4. Programmatic Provider。
5. Inline Provider。
6. Param Provider。
7. namespace 管理。
8. 参数列表查询。
9. get(name)。
10. transform(name)。

验收：

- 外部开发者可以注册自己的 Provider。
- 可以查询指定 namespace 的变量。
- 可以读取变量当前值。
- 可以生成对应 Java 表达式。
- Inline 导出为字面量。
- Param 导出为数据读取表达式。
- GPAF 核心不依赖 GCR 实现。

## Phase 4：别名系统

实现：

1. AliasDefinition。
2. AliasScope。
3. Curve 局部别名。
4. VariableRegistry 目标解析。
5. 别名冲突检查。
6. 别名编辑 UI。
7. 表达式预处理接入。

全局别名仅预留扩展点，不要求第一版完成完整 UI。

验收：

- 一条曲线可以定义多个别名。
- 同一曲线的六个 Axis 可以使用这些别名。
- Axis 不能定义自己的别名。
- 不同曲线的局部别名互不干扰。
- 不存在的目标变量能明确报错。
- 别名不会错误替换相似名称。

## Phase 5：Curve / Axis / Node 架构重构

这是整个计划中最重要的结构性工作。

先完成抽象分离：

- Curve：曲线整体配置和作用域。
- Axis：单个输出分量及其曲线几何数据。
- Node：曲线上的几何控制点。
- Interaction Parameters：动态参数定义和计算。

然后迁移现有 GUI、插值、序列化和导出逻辑。

不要为了实现动态参数而让 Node、Axis、Curve 互相承担对方的职责。

验收：

- 六个 Axis 的数据结构和职责清晰。
- Curve 统一管理局部别名。
- Node 只负责曲线几何数据及明确分配给它的节点参数。
- 动态参数与静态几何结构分离。
- 原有节点拖动和插值行为没有回归问题。
- 旧配置能够迁移或兼容。

## Phase 6：动态参数交互

第一版实现范围：

Curve-level：

- Amplitude Scale。
- Playback Rate。
- Pivot Weight。
- Blend Weight。
- Output Offset（如果现有架构需要）。

Axis-level：

- Output Scale。
- Output Offset。

Node-level：

- Value Expression。
- Value Scale。
- Value Offset。

要求：

- 静态数值和表达式可以明确区分。
- 所有表达式复用同一套表达式引擎。
- 所有表达式复用 Curve AliasScope。
- 参数计算顺序明确。
- 不破坏原有曲线编辑器操作。

如果某个参数的数学语义或现有架构关系尚未明确，不要自行发明复杂实现，应先整理设计并标记待确认项。

## Phase 7：性能和回归测试

重点检查：

- 是否每帧重复解析相同表达式。
- 是否每帧重复构建 Expression。
- 是否每帧深拷贝 Curve、Axis、Node。
- 是否每帧重新排序节点。
- 是否存在重复变量查询。
- 是否存在不必要的临时对象。
- 是否多个预览实例共享可变 Expression 状态。
- 是否导出代码引入了 GPAF 运行时依赖。

完成构建、独立运行、表达式测试、曲线预览测试和 Java 导出测试。

---

# 8. 最终验收标准

必须满足以下条件才能认为本次工作完成：

1. GPAF 使用 exp4j 0.4.8。
2. Gradle ShadowJar 正确打包 exp4j。
3. 分发的 GPAF JAR 可以正常加载表达式引擎。
4. 表达式在 ExpressionBuilder 之前经过别名预处理。
5. 变量别名在预览时替换成变量池读取的数值。
6. Java 导出时通过 transform(name) 生成 Java 表达式。
7. Programmatic、Inline、Param 三种变量来源能够正常工作。
8. 外部开发者可以通过 API 注册变量 Provider。
9. Curve 拥有局部别名作用域。
10. 六个 Axis 可以引用 Curve 局部别名。
11. 全局别名仅作为后续扩展点，不阻塞第一版。
12. Curve、Axis、Node 和 Interaction Parameters 的职责已经明确分离。
13. 动态参数不破坏曲线静态几何结构。
14. 节点编辑、曲线预览、序列化和 Java 导出正常。
15. 不引入运行时动态编译、动态类加载或 GPAF 脚本执行机制。
16. 不产生明显的每帧重复解析、深拷贝和不必要对象分配。

---

# 9. Agent 执行注意事项

本计划不是要求一次性重写整个 GPAF。

应当按照 Phase 顺序逐步实施，每个阶段完成后先构建、测试，再继续下一阶段。

特别注意：

- 不要只创建新的抽象类，却仍然让旧代码继续承担全部职责。
- 不要为了兼容旧结构而保留大量重复数据。
- 不要自行扩大节点动态交互范围。
- 不要把 GCR 特有的业务逻辑写进 GPAF 核心。
- 不要将编辑器预览机制和最终生成的 Java 运行时机制混为一谈。
- 不要为了实现动态参数而牺牲静态曲线的预计算能力。

**最终目标是建立一套清晰、轻量、可扩展的 GPAF 表达式与曲线参数基础设施，而不是简单地给现有曲线编辑器增加更多可配置字段。**