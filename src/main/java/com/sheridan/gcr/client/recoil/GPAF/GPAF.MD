\# GCR Procedural Recoil System

\## Architecture \& Implementation Specification



\*\*Project:\*\* Gunscraft Reforged (GCR)  

\*\*System:\*\* Procedural Recoil System (PRS)  

\*\*Target:\*\* Minecraft 1.21.1 / NeoForge 21.1.170 / Java 21  

\*\*GUI Library:\*\* LDLib2



\---



\# 1. Fundamental Architecture Decision



\## 1.1 PRS is an Independent Rendering Layer



The Procedural Recoil System is a completely independent system from GCR's existing Frame Animation System.



\*\*It must NEVER be integrated into, implemented as part of, or depend on the Frame Animation System.\*\*



The two systems have different responsibilities and execution models.



\- PRS calculates procedural recoil and applies its transform to the current rendering pose.

\- Frame Animation System executes predefined frame animations, animation commands, and bone animation operations.



PRS is a separate transformation stage in the first-person weapon rendering pipeline.



The mandatory execution order is:



```text

Initial Pose Setup

&#x20;       |

&#x20;       v

Procedural Recoil System (PRS)

&#x20;       |

&#x20;       v

Frame Animation System

&#x20;       |

&#x20;       v

Render

```



This order is intentional.



PRS must apply its transformation before the Frame Animation System executes.



The Frame Animation System must operate on the pose already affected by PRS, without needing to know that PRS exists.



\## 1.2 Strict Separation Requirements



The implementation MUST satisfy all of the following:



1\. PRS must not use Animation Commands.

2\. PRS must not use Animation Sequences.

3\. PRS must not implement recoil as a frame animation.

4\. PRS must not register recoil operations in the existing animation command registry.

5\. PRS must not depend on existing animation playback state.

6\. PRS must not require changes to the internal execution logic of the Frame Animation System.

7\. PRS must not modify existing animation definitions or animation data structures.

8\. PRS may reuse general mathematical utilities, model metadata, and rendering context facilities when appropriate.



The existing Frame Animation System should require no knowledge of PRS.



The only integration point should be the first-person rendering pipeline, where PRS is explicitly invoked at the designated stage.



\*\*Do not attempt to unify these systems into a generic animation framework.\*\*



PRS is a specialized procedural transformation system.



\---



\# 2. System Responsibilities



PRS has three primary responsibilities.



\## 2.1 Procedural Recoil Evaluation



Evaluate configurable recoil curves and runtime events.



Support:



\- Multiple independent recoil events.

\- Configurable interpolation.

\- Randomized recoil targets.

\- Different event management policies.

\- Decay of historical recoil contributions.

\- RPM-dependent time mapping.



\## 2.2 Pose Transformation



Calculate recoil transformations and apply them to the current PoseStack.



Support:



\- Rotation.

\- Translation.

\- Transformation order.

\- Pivot-based transformation.

\- Model-space and bone-space pivots.



The result must be applied before frame animation.



\## 2.3 Ballistic Recoil Feedback



Expose recoil-related values to the weapon firing system.



The initial public interface should include:



```java

float getGunKickPitch();



float getGunKickYaw();

```



These values represent the recoil-related directional disturbance used by weapon firing logic.



They must not simply be obtained by reading the current PoseStack matrix.



The ballistic feedback and visual recoil should be driven by the same recoil evaluation state, but remain separate outputs.



The exact ballistic interpretation, sign convention, and unit must be documented.



For example:



\- Pitch: vertical directional disturbance.

\- Yaw: horizontal directional disturbance.



Do not silently mix degrees, radians, and normalized values.



\---



\# 3. Public Runtime API



The following interfaces are conceptual API requirements. The implementation agent may adjust method signatures to fit existing GCR conventions, but must preserve their responsibilities.



\## 3.1 Shoot Event



```java

onShoot(...)

```



Called when the weapon fires.



Responsibilities:



1\. Receive the firing event and relevant weapon context.

2\. Resolve the applicable recoil configuration.

3\. Create or update recoil event instances according to the configured event policy.

4\. Sample per-shot random variables.

5\. Record the event timestamp.

6\. Update the ballistic recoil state.



The event must not directly modify PoseStack.



The event should contain or have access to the information required by recoil evaluation, such as:



\- Weapon RPM.

\- Firing mode.

\- Weapon recoil parameters.

\- Event timestamp.

\- Optional shot-specific random seed.



Do not hardcode weapon types or individual weapon identities inside the core recoil evaluator.



\## 3.2 Apply Transform



```java

applyTransform(PoseStack stack, FirstPersonRenderContext ctx)

```



This is the primary rendering integration point.



It must be invoked between Initial Pose Setup and Frame Animation.



Responsibilities:



1\. Obtain the current recoil evaluation state.

2\. Evaluate active recoil events.

3\. Resolve curve contributions.

4\. Aggregate and order transformations.

5\. Apply the resulting transformations to the supplied PoseStack.

6\. Publish useful recoil evaluation results to the supplied rendering context when appropriate.



The method must not execute frame animations or interact with animation commands.



\### PoseStack Ownership



The rendering pipeline owns the PoseStack lifecycle.



`applyTransform` modifies the current PoseStack state and must not independently restore the transformation immediately afterward.



It must not leave permanent modifications outside the current rendering scope.



The caller is responsible for the surrounding PoseStack push/pop lifecycle.



PRS must not replace the supplied PoseStack with a separately maintained rendering stack.



\## 3.3 Ballistic Feedback



```java

float getGunKickPitch();



float getGunKickYaw();

```



These methods expose the current recoil-related directional disturbance.



They must be usable by the weapon firing logic independently of rendering.



Important requirements:



\- They must not require an active rendering context.

\- They must not read PoseStack.

\- Their values must be consistent with the recoil runtime state.

\- They must not trigger a second, independent recoil evaluation with different random values.

\- Their sign convention and units must be explicit.



The implementation must consider the timing difference between firing logic and rendering.



A shot should use a well-defined recoil state snapshot rather than accidentally reading a partially updated render state.



\---



\# 4. Rendering Context Data Exchange



PRS may publish evaluated recoil information into the local storage facility of `FirstPersonRenderContext`.



This follows the general idea of the existing `ModuleRenderContext` local storage mechanism.



However:



\*\*PRS must not depend on ModuleRenderContext or the Frame Animation System to achieve this.\*\*



It should use the rendering context's available data exchange mechanism directly.



Possible published values:



| Data | Description |

|---|---|

| Recoil Translation | Current positional recoil offset |

| Recoil Rotation | Current rotational recoil offset |

| Recoil Z Offset | Current backward displacement |

| Recoil Pitch | Current visual pitch contribution |

| Recoil Yaw | Current visual yaw contribution |

| Recoil Roll | Current visual roll contribution |



These are examples, not a mandatory fixed API.



The implementation should use typed or namespaced keys to avoid collisions with other rendering modules.



The context storage is temporary rendering data:



\- It must not be treated as persistent storage.

\- It must not be implemented as global static state.

\- It must not leak data between different weapon instances or rendering invocations.

\- It should be populated consistently for the current render evaluation.



The Frame Animation System may read these values in the future if an actual use case requires it, but such interaction must remain optional.



PRS must not require the Frame Animation System to read them.



\---



\# 5. High-Level Architecture



PRS consists of the following subsystems:



```text

PRS

│

├── Definition

│   ├── RecoilDefinition

│   ├── CurveDefinition

│   ├── RefCurveDefinition

│   ├── VariableDefinition

│   └── PivotDefinition

│

├── Configuration

│   ├── RecoilPlanDefinition

│   └── Serialization

│

├── Compiler

│   ├── Validation

│   ├── Reference Resolution

│   ├── Pivot Resolution

│   ├── Transform Grouping

│   └── Operation Sorting

│

├── Runtime

│   ├── RecoilInstance

│   ├── CurveInstance

│   ├── RecoilEventManager

│   ├── VariableContext

│   └── BallisticRecoilState

│

├── Evaluator

│   ├── CurveEvaluator

│   ├── RefCurveEvaluator

│   ├── TimeMapper

│   └── DecayEvaluator

│

├── Resolver

│   ├── TransformResolver

│   ├── TransformAccumulator

│   └── PivotTransformer

│

├── Integration

│   ├── FirstPersonRecoilAdapter

│   └── RecoilContextPublisher

│

└── Editor

&#x20;   ├── Screen

&#x20;   ├── CurveGraph

&#x20;   ├── CurveEditor

&#x20;   ├── VariablePanel

&#x20;   └── PivotPanel

```



The core dependency direction:



```text

Definition

&#x20;   |

&#x20;   v

Compiler

&#x20;   |

&#x20;   v

CompiledRecoilPlan

&#x20;   |

&#x20;   v

Recoil Runtime

&#x20;   |

&#x20;   v

Transform Resolver

&#x20;   |

&#x20;   v

Resolved Recoil Transform

&#x20;   |

&#x20;   v

FirstPersonRenderContext / PoseStack Adapter

```



No core subsystem should depend directly on Minecraft rendering classes.



The Minecraft integration layer is responsible for applying the resolved transformation.



\---



\# 6. Definition Layer



This layer contains static recoil configuration.



Definitions must not contain mutable runtime state.



\## 6.1 CurveDefinition



Represents a configurable recoil curve.



Properties:



| Property | Type | Description |

|---|---|---|

| id | String | Unique identifier |

| nodes | List\&lt;CurveNode\&gt; | Curve control points |

| interpolation | InterpolationType | Interpolation algorithm |

| target | TransformTarget | ROTATION or TRANSLATION |

| order | int | Transform execution order |

| pivotId | String | Referenced pivot |

| coordinateSpace | CoordinateSpace | MODEL or BONE |

| eventPolicy | EventPolicy | SINGLE or QUEUE |

| decayPolicy | DecayPolicy | NONE or DAMPED |

| timeMapping | TimeMapping | NATIVE or SHOT\_INTERVAL |

| variableBindings | Map | Variables used by this curve |



\### CurveNode



Each node contains:



\- `time`: Curve time.

\- `value`: Vec3.

\- `interpolation`: Optional interpolation override.

\- `tangentIn`: Optional incoming tangent.

\- `tangentOut`: Optional outgoing tangent.



Curve output is always Vec3.



For ROTATION, its components represent configured rotation axes.



For TRANSLATION, its components represent X, Y, and Z translation.



The curve implementation must not know about PoseStack.



\### Interpolation



Initial implementations:



\- Linear.

\- Smooth.

\- S-curve.

\- Bezier.



Interpolation must be extensible.



The GUI and runtime must use exactly the same interpolation implementation.



\### Curve Constraints



\- Timestamps must be finite.

\- Node values must be finite.

\- Timestamps must be monotonically increasing.

\- Duplicate timestamps must be rejected or normalized.

\- A compiled curve requires at least two valid nodes.

\- Default recoil curves should start and end at zero.



\---



\## 6.2 RefCurveDefinition



RefCurve derives its output from another CurveDefinition.



Properties:



| Property | Type | Description |

|---|---|---|

| id | String | Unique identifier |

| referenceCurveId | String | Referenced curve |

| calculation | CalcDefinition | Output transformation |

| target | TransformTarget | ROTATION or TRANSLATION |

| order | int | Transform execution order |

| pivotId | String | Referenced pivot |

| coordinateSpace | CoordinateSpace | MODEL or BONE |



Restrictions:



\- Cannot reference another RefCurve.

\- Cannot create an independent animation event.

\- Uses the referenced Curve's evaluation context.

\- Initial implementation only supports SINGLE source curves.

\- Cannot define an independent event queue.



CalcDefinition should use serializable built-in operations rather than arbitrary Java Function objects.



Initial operations:



\- MULTIPLY.

\- ADD.

\- ABSOLUTE.

\- CLAMP.

\- NEGATE.

\- COMPONENT\_MULTIPLY.

\- COMPONENT\_REMAP.



\---



\## 6.3 VariableDefinition



Variables provide dynamic inputs to curves.



\### PARAM



Manually configured constant values.



Examples:



\- Recoil pitch multiplier.

\- Recoil yaw multiplier.

\- Translation multiplier.

\- Recovery multiplier.



\### RANDOM



Random values sampled when an event is created.



Support:



\- Uniform distribution.

\- Gaussian distribution.



Random values remain constant throughout the event unless explicitly configured otherwise.



\### NOISE



Continuous time-dependent values.



Future support:



\- Perlin noise.

\- Configurable frequency.

\- Amplitude.

\- Seed.



NOISE is not required for the first runtime implementation.



Each CurveInstance must have a deterministic random seed.



Repeated evaluation of the same event state must produce the same random values.



\---



\## 6.4 PivotDefinition



Properties:



| Property | Type | Description |

|---|---|---|

| id | String | Unique identifier |

| type | PivotType | DEFAULT / MODEL / BONE |

| offset | Vec3 | Static offset |

| boneName | String | Optional bone reference |



Types:



\*\*DEFAULT\*\*



Uses the original model pivot with zero offset.



\*\*MODEL\*\*



Uses a manually configured model-space offset.



\*\*BONE\*\*



Uses a named model bone.



The compiler resolves bone names into runtime identifiers.



Never perform repeated bone-name lookup during rendering.



Pivot application conceptually follows:



```text

translate(offset)

applyTransform()

translate(-offset)

```



The implementation must verify actual PoseStack multiplication conventions.



Coordinate spaces must be explicit.



Initial implementation should support MODEL and BONE spaces only where the existing model renderer provides reliable coordinate information.



\---



\# 7. Runtime Layer



\## 7.1 RecoilInstance



Represents the active recoil state for a weapon rendering/runtime instance.



Contains:



\- Reference to CompiledRecoilPlan.

\- RecoilEventManager.

\- Variable runtime context.

\- BallisticRecoilState.

\- Current evaluation timestamp.

\- Runtime state.



It must not modify CompiledRecoilPlan.



Different weapon instances must maintain independent runtime state.



\## 7.2 CurveInstance



Represents one triggered recoil event.



Fields:



| Field | Description |

|---|---|

| curveId | Referenced compiled curve |

| startTimestamp | Event creation time |

| targetValue | Sampled event target |

| randomSeed | Deterministic random seed |

| playbackState | Event state |

| eventId | Unique runtime event ID |



A CurveInstance references compiled curve data rather than duplicating its definition.



\## 7.3 RecoilEventManager



Responsible for creating, updating, and removing CurveInstances.



Event policies:



\### SINGLE



A new trigger replaces the previous active event for the same curve.



The new event starts from the beginning.



\### QUEUE



Every trigger creates an independent CurveInstance.



All active instances contribute to the current evaluation.



Expired instances are removed.



The implementation must define an event overflow policy to avoid unbounded growth under extreme firing conditions.



\---



\# 8. Time Mapping and Decay



Event management, decay, and time mapping are independent configuration dimensions.



Do not combine them into a single LifeTime enum.



\## 8.1 EventPolicy



\- SINGLE

\- QUEUE



Defines how triggered events are maintained.



\## 8.2 DecayPolicy



\- NONE

\- DAMPED



DAMPED applies a configurable decay weight to historical event contributions.



Conceptually:



```text

contribution = curveValue \* decayWeight

```



The initial implementation may use exponential decay.



Decay must not modify the original curve definition.



\## 8.3 TimeMapping



\- NATIVE

\- SHOT\_INTERVAL



NATIVE uses the original curve time domain.



SHOT\_INTERVAL maps curve time according to the firing interval.



```text

shotInterval = 60.0 / RPM

```



The mapping must support independently configured active recoil and recovery portions.



Do not assume the entire curve must always be compressed into one shot interval.



All time calculations must use a consistent unit.



\---



\# 9. Transform Resolver



The Resolver converts active curve contributions into an ordered sequence of transformations.



\## 9.1 Responsibilities



1\. Evaluate active CurveInstances.

2\. Evaluate applicable RefCurves.

3\. Apply decay weights.

4\. Aggregate compatible contributions.

5\. Compose transformations.

6\. Produce the resolved recoil transform.



\## 9.2 Transform Grouping



A transform group is identified by:



```text

Order

Target

Pivot

CoordinateSpace

```



Curves with identical grouping properties are aggregated.



Example:



```text

Curve A: Order 10, ROTATION, Pivot A

Curve B: Order 10, ROTATION, Pivot A

Curve C: Order 20, TRANSLATION, Pivot A

```



A and B are aggregated.



C is a separate transformation stage.



\## 9.3 Order Semantics



Lower Order values execute first.



The compiler sorts transform groups.



Conflicting configurations must produce explicit compilation errors.



Do not rely on hash-map iteration order.



\## 9.4 Rotation Composition



Curve-level rotation uses Vec3 components.



The Resolver must establish one documented Euler axis convention.



Recommended approach:



1\. Aggregate compatible Euler contributions.

2\. Convert the aggregated result into a quaternion.

3\. Apply the quaternion according to the configured coordinate-space convention.



Do not repeatedly convert between Euler and Quaternion inside a single transform stage.



\## 9.5 Translation Composition



Translation contributions in the same group are added component-wise.



\## 9.6 Pivot Application



Each transform group applies its configured pivot independently.



The implementation must verify:



\- Translation direction.

\- Rotation direction.

\- Pivot coordinate space.

\- Matrix multiplication order.

\- PoseStack behavior.



\## 9.7 Runtime Constraints



The rendering path must not perform:



\- Sorting.

\- Bone-name lookup.

\- Configuration parsing.

\- RefCurve reference lookup.

\- Interpolation strategy discovery.

\- Unnecessary temporary collection allocation.



Static work belongs in the compiler.



\---



\# 10. Ballistic Recoil State



Visual recoil and ballistic recoil feedback must be separate outputs of the same underlying recoil evaluation.



The visual output is a transformation.



The ballistic output is a directional disturbance.



They may use different configured curves or different output mappings.



The system must avoid a common architectural mistake: reading visual PoseStack rotation and treating it as ballistic recoil.



A visual weapon movement is not automatically equivalent to a change in firing direction.



\## 10.1 State Requirements



BallisticRecoilState should provide:



\- GunKickPitch.

\- GunKickYaw.



The public getter methods expose these values.



The implementation must establish when these values are updated and how they relate to shot timing.



A firing event should use a well-defined snapshot of the ballistic state.



Do not let rendering frequency determine ballistic recoil behavior.



If the game logic and render logic execute on different threads, use an appropriate snapshot or synchronization strategy.



Avoid unnecessary locking in the render path.



\---



\# 11. CurvePlan and Compiler



CurvePlan is the compiled representation of recoil configuration.



It is immutable after compilation.



\## 11.1 Compiler Responsibilities



1\. Validate definitions.

2\. Validate unique IDs.

3\. Resolve RefCurve references.

4\. Resolve Pivot references.

5\. Resolve bone names.

6\. Validate interpolation data.

7\. Validate event/time-mapping combinations.

8\. Build transform groups.

9\. Sort transform groups.

10\. Generate immutable execution data.



Compilation errors must be descriptive.



Examples:



\- Duplicate curve ID.

\- Missing referenced curve.

\- RefCurve references another RefCurve.

\- Missing Pivot.

\- Missing bone.

\- Invalid node timestamps.

\- Conflicting transform order.

\- Unsupported configuration combination.



\## 11.2 CompiledRecoilPlan



Contains only runtime-required data.



It must not contain GUI objects or editor-only state.



Multiple RecoilInstances may share the same compiled plan.



\## 11.3 Compilation Lifecycle



```text

RecoilPlanDefinition

&#x20;       |

&#x20;       v

&#x20;   Validation

&#x20;       |

&#x20;       v

&#x20;Reference Resolution

&#x20;       |

&#x20;       v

&#x20;  Pivot Resolution

&#x20;       |

&#x20;       v

&#x20;Transform Grouping

&#x20;       |

&#x20;       v

&#x20;     Sorting

&#x20;       |

&#x20;       v

&#x20;CompiledRecoilPlan

&#x20;       |

&#x20;       v

&#x20;  Runtime Execution

```



Plan replacement must not mutate an instance currently being rendered.



\---



\# 12. LDLib2 Editor



LDLib2 is mandatory for the configuration editor.



Do not introduce an independent GUI framework.



The editor is responsible for creating and modifying recoil configuration. It must not directly manipulate active runtime recoil instances.



The actual LDLib2 APIs must be inspected from the project's dependency version. Do not invent widget classes or method signatures.



\## 12.1 Main Layout



```text

+------------------------------------------------------+

| PRS Editor                           \[Save] \[Compile] |

+----------------+-------------------------------------+

| Curve List     | Curve Editor                        |

|                |                                     |

| Pitch          |       Curve Graph                   |

| Yaw            |                                     |

| Roll           |          ●                          |

| Translation    |       /                              |

|                |    ●                                 |

|                |  /                                   |

|                | ●                                    |

|                |                                     |

|                |-------------------------------------|

|                | Node Properties                      |

+----------------+-------------------------------------+

| Target | Order | Pivot | Event Policy | Time Mapping |

+------------------------------------------------------+

```



\## 12.2 Curve Graph — Mandatory



The graph editor is the highest-priority GUI feature.



Mandatory features:



\- Display curve nodes.

\- Drag nodes using the mouse.

\- Modify node time using horizontal movement.

\- Modify node value using vertical movement.

\- Add nodes.

\- Delete nodes.

\- Select nodes.

\- Display curve segments.

\- Immediately update the curve after editing.

\- Zoom and pan.

\- Display axes and grid.



Support Vec3 curves.



Provide component selection:



\- X

\- Y

\- Z



The initial implementation may edit one component at a time.



Dragging a node must update the actual configuration data.



It must not only change its visual position.



\## 12.3 Node Properties



When a node is selected:



\- Time.

\- X.

\- Y.

\- Z.

\- Interpolation.

\- Bezier tangent settings.



Numeric editing must be available.



\## 12.4 Curve Properties



Provide controls for:



\- Curve ID.

\- Target.

\- Order.

\- Pivot.

\- EventPolicy.

\- DecayPolicy.

\- TimeMapping.

\- Default interpolation.



\## 12.5 Other Panels



\*\*Variables\*\*



Create and edit PARAM and RANDOM variables.



\*\*Pivots\*\*



Create DEFAULT, MODEL, and BONE pivots.



\*\*RefCurves\*\*



Create RefCurve definitions and select source curves.



\*\*Plan\*\*



Compile the current recoil configuration and display validation errors.



\## 12.6 Editor Architecture



Keep GUI code separate from the core runtime.



The graph widget must use the same interpolation implementation as runtime.



Do not create a second curve evaluator just for visual display.



\---



\# 13. Serialization



RecoilPlanDefinition must be serializable.



Requirements:



\- Versioned configuration format.

\- Stable IDs.

\- Human-readable development format.

\- No serialized Java object references.

\- No serialized lambdas.

\- No serialized Minecraft runtime objects.

\- No GUI object serialization.

\- No compiled execution plan serialization in the initial version.



Provide schema migration support for future configuration changes.



\---



\# 14. First-Person Rendering Integration



This section defines the mandatory integration boundary.



The rendering pipeline should invoke PRS directly.



Conceptually:



```java

// Initial Pose Setup



recoilSystem.applyTransform(poseStack, renderContext);



// Existing Frame Animation System executes here.



// Render

```



The actual integration must use the existing first-person rendering entry point and preserve its established lifecycle.



The implementation agent must inspect the current renderer and identify the exact insertion point.



Do not move the Frame Animation System.



Do not wrap PRS inside an animation command.



Do not modify the animation sequence to accommodate PRS.



Do not make PRS responsible for setting up the initial pose.



PRS receives an already initialized PoseStack and applies its own transformation.



\---



\# 15. Package Structure



Recommended package:



```text

com.sheridan.gcr.client.recoil

│

├── definition

│   ├── RecoilPlanDefinition

│   ├── CurveDefinition

│   ├── RefCurveDefinition

│   ├── CurveNode

│   ├── VariableDefinition

│   └── PivotDefinition

│

├── math

│   ├── Vec3

│   ├── Quaternion

│   ├── Transform

│   └── Interpolation

│

├── compiler

│   ├── RecoilPlanCompiler

│   ├── CompilationResult

│   ├── CompilationError

│   └── validation

│

├── plan

│   ├── CompiledRecoilPlan

│   ├── CompiledCurve

│   └── TransformGroup

│

├── runtime

│   ├── RecoilInstance

│   ├── CurveInstance

│   ├── RecoilEventManager

│   ├── VariableContext

│   └── BallisticRecoilState

│

├── evaluator

│   ├── CurveEvaluator

│   ├── RefCurveEvaluator

│   ├── TimeMapper

│   └── DecayEvaluator

│

├── resolver

│   ├── TransformResolver

│   ├── TransformAccumulator

│   └── PivotTransformer

│

├── integration

│   ├── FirstPersonRecoilAdapter

│   └── RecoilContextPublisher

│

└── editor

&#x20;   ├── screen

&#x20;   ├── widget

&#x20;   ├── graph

&#x20;   ├── panel

&#x20;   └── controller

```



The exact package structure may be adjusted to match existing GCR conventions.



However, PRS must remain a distinct subsystem.



Do not place its implementation inside `client.animation.command`, `client.animation.sequence`, or other Frame Animation System packages.



\---



\# 16. Testing Requirements



The core must be testable without launching Minecraft.



Unit tests:



1\. Linear interpolation.

2\. Smooth interpolation.

3\. Bezier interpolation.

4\. Vec3 interpolation.

5\. Random variable determinism.

6\. SINGLE event replacement.

7\. QUEUE event accumulation.

8\. Event expiration.

9\. Decay evaluation.

10\. Shot interval time mapping.

11\. RefCurve evaluation.

12\. Transform grouping.

13\. Transform ordering.

14\. Quaternion conversion.

15\. Pivot transformations.

16\. Compiler validation.

17\. Compiled plan immutability.

18\. Ballistic recoil state consistency.



Integration tests:



\- PoseStack transform behavior.

\- Actual pivot behavior in GCR models.

\- Rendering order relative to Frame Animation System.

\- First-person render context data exchange.

\- Continuous firing at 600 RPM and 900 RPM.

\- Different rendering frame rates.

\- Multiple independent weapon instances.



The same event sequence evaluated at the same timestamps must produce equivalent results regardless of rendering frame rate.



\---



\# 17. Implementation Phases



\## Phase 0 — Existing Architecture Inspection



Before coding:



1\. Inspect the existing first-person rendering pipeline.

2\. Identify Initial Pose Setup.

3\. Identify the exact point where Frame Animation System begins.

4\. Identify the existing FirstPersonRenderContext API.

5\. Inspect its local storage mechanism.

6\. Inspect existing vector, quaternion, and matrix utilities.

7\. Inspect existing model and bone metadata.

8\. Inspect the actual LDLib2 dependency version and available GUI APIs.



Produce a short architecture integration report.



Explicitly confirm that PRS can be inserted without modifying the Frame Animation System's internal execution model.



\## Phase 1 — Core Recoil Runtime



Implement:



\- Vec3 and Quaternion math.

\- CurveDefinition.

\- CurveNode.

\- Interpolation.

\- CurveEvaluator.

\- SINGLE and QUEUE.

\- CurveInstance.

\- Basic TransformResolver.

\- Pivot transformation.

\- BallisticRecoilState.

\- Unit tests.



Deliverable: a working procedural recoil runtime independent of Minecraft rendering.



\## Phase 2 — Compiler and CurvePlan



Implement:



\- RecoilPlanDefinition.

\- Validation.

\- Reference resolution.

\- Pivot resolution.

\- Transform grouping.

\- Operation sorting.

\- CompiledRecoilPlan.

\- Runtime execution.



Deliverable: immutable compiled recoil plans.



\## Phase 3 — Rendering Integration



Implement:



\- `onShoot(...)`.

\- `applyTransform(PoseStack, FirstPersonRenderContext)`.

\- `getGunKickPitch()`.

\- `getGunKickYaw()`.

\- Rendering context data publication.

\- Integration at the exact position between Initial Pose Setup and Frame Animation.



Deliverable: independent PRS rendering and ballistic feedback.



\## Phase 4 — LDLib2 Editor



Implement:



\- Main editor screen.

\- Curve list.

\- Interactive curve graph.

\- Draggable nodes.

\- Node property editing.

\- Curve property editing.

\- Variable panel.

\- Pivot panel.

\- Compilation and validation display.

\- Configuration serialization.



Deliverable: editable recoil configurations.



\## Phase 5 — Advanced Recoil Behavior



Implement:



\- RefCurve.

\- DampedQueue.

\- ShotInterval mapping.

\- Gaussian random distribution.

\- Additional interpolation modes.

\- Optional Perlin Noise.



Deliverable: advanced procedural recoil behavior.



\## Phase 6 — Weapon Integration and Tuning



Implement:



\- Semi-auto behavior.

\- Burst behavior.

\- Automatic firing behavior.

\- Weapon-specific recoil variables.

\- Ballistic disturbance integration.

\- Visual tuning.



Deliverable: GCR uses PRS as its recoil implementation.



\---



\# 18. Explicit Non-Goals



Do NOT implement:



\- Integration into the Frame Animation System.

\- Recoil as an Animation Command.

\- Recoil as an Animation Sequence.

\- Recoil as a bone animation.

\- A general-purpose animation framework.

\- A replacement for the existing animation system.

\- A visual node-based programming editor.

\- Arbitrary Java lambda serialization.

\- Runtime Java source generation.

\- Network synchronization of the editor.

\- Complex procedural IK.

\- Full Perlin Noise editor in the first version.



\---



\# 19. Implementation Agent Instructions



Before implementation, inspect the existing GCR architecture.



Do not assume that the previous animation architecture is the correct place to implement recoil.



The most important integration point is the first-person rendering pipeline, not the animation command package.



\*\*Mandatory architecture acceptance criteria:\*\*



1\. PRS is a standalone subsystem.

2\. PRS is invoked after Initial Pose Setup.

3\. PRS is invoked before Frame Animation.

4\. PRS does not depend on Frame Animation System internals.

5\. PRS does not use animation commands or animation sequences.

6\. `onShoot(...)` creates or updates recoil runtime events.

7\. `applyTransform(PoseStack, FirstPersonRenderContext)` applies the evaluated recoil transform.

8\. `getGunKickPitch()` and `getGunKickYaw()` expose ballistic recoil feedback.

9\. Recoil context data is scoped correctly and does not leak between render invocations.

10\. CurvePlan is compiled and immutable.

11\. LDLib2 is used for the editor.

12\. Curve graph nodes are mouse-draggable.

13\. Editor and runtime share the same interpolation implementation.

14\. Core recoil mathematics can be tested without Minecraft rendering.

15\. Existing Frame Animation System behavior remains unchanged.



\*\*If an implementation decision would require merging PRS with the Frame Animation System, reject that decision and preserve the separation.\*\*



The architecture boundary is not negotiable.

