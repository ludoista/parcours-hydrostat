# Changelog

Todas as mudanças notáveis dos mods **Hydrostat** (`:hydrostat`) e **Parcours** (`:parcours`) para **Minecraft 26.3** são documentadas neste arquivo.

O formato segue [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/) e o projeto adota [Versionamento Semântico (SemVer)](https://semver.org/lang/pt-BR/) compartilhado no monorepo (`gradle.properties`).

> **Nota sobre histórico Git:** Os marcos `v0.0.0` até `v0.4.0` foram desenvolvidos e consolidados continuamente antes da criação formal de tags de release. A partir da `v0.4.2`, as releases passam a ser marcadas com tags Git anotadas (`v0.4.2`, `v0.5.0`, ...).

---

## [0.5.1-alpha.1] - 2026-12-22

Primeira build **Alpha pública (MultiLoader: Fabric + NeoForge)** para **Minecraft 26.3**.

### Adicionado
* **Suporte MultiLoader (Fabric + NeoForge `26.3.0.119`):**
  * Reestruturação do monorepo em 6 subprojetos (`:hydrostat-common`, `:hydrostat-fabric`, `:hydrostat-neoforge`, `:parcours-common`, `:parcours-fabric`, `:parcours-neoforge`) usando **Fabric Loom + NeoForge ModDevGradle**, com Vanilla Mixins unificados em `*-common` e 3 SPIs `ServiceLoader` (`HydrostatPlatform`, `ParcoursPlatform`, `ParcoursClientPlatform`).
  * Integração completa no NeoForge: registro de payloads C2S/S2C (`RegisterPayloadHandlersEvent` + `RegisterClientPayloadHandlersEvent`), `GameRule<Boolean>` via `DeferredRegister` + `GameRuleChangedEvent`, tela de configuração YACL via `IConfigScreenFactory` e detecção antecipada de mods compatíveis via `LoadingModList` + `VersionRange`.
  * Tags comuns `c:glass_blocks` e `c:glass_panes` em `ParcoursBlockTags` (sem dependência do Fabric API em `*-common`).
* **Localização e Metadados de Release:**
  * Adicionado `assets/parcours/lang/en_us.json` com nome e descrição da GameRule `parcours:open_with_impact`.
  * Adicionados links oficiais (`contact` / `displayURL` / `issueTrackerURL`) nos manifests Fabric/NeoForge e `suggests` (`modmenu`, `yet_another_config_lib_v3`) no `hydrostat-fabric`.

### Alterado / Removido
* **Telemetria `F8` (`MovementAnalyzer`) restrita a ambiente de desenvolvimento:** o keybind `F8`, o tick listener e o HUD de telemetria agora só são registrados em ambiente dev (`FabricLoader#isDevelopmentEnvironment` / `!FMLEnvironment.isProduction()`), removendo completamente o `F8` das builds públicas de produção.
* Dependência de `parcours` em `hydrostat` ajustada para `>=0.5.0` (Fabric) e `[0.5.0,)` (NeoForge).

---

## [0.5.0] - 2026-12-22

Ciclo completo de parkour avançado em 5 etapas + **Dive-Vault de Precisão**, compatibilidade nativa com **Flashback**, suíte de telemetria 3D (`F8`) e coreógrafos biomecânicos dedicados no `:hydrostat`.

### Adicionado

#### `:parcours` — Física & Gameplay (Server-Authoritative)
* **Etapa 1 — `Over-Flow` (`1.0..1.40`), Slide Híbrido e Slopes Contínuos:**
  * Teto elástico `Over-Flow` (`FlowMotor.MAX_OVERFLOW = 1.40f`) com decaimento suave de volta para `1.0f` fora de descidas ativas.
  * `SlopeProbe` (zero-allocation por footprint `AABB` completo) e `SlideAction` (`SlideState`, `ParkourMode.SLIDE`) acionado no `Shift` em corrida, com ground-snap anti-stair-bounce (`<= 0.75` blocos) e preservação de momento horizontal em drop-offs (`> 0.75`).
  * Preservação de velocidade e sprint durante Slide/Roll/Under em `PlayerParkourMixin` (`isStayingOnGroundSurface`) e `LocalPlayerSprintMixin` (`isMovingSlowly`, `shouldStopRunSprinting`).
* **Etapa 2 — Passagem Encolhida (`UNDER`) e `Parkour Roll`:**
  * `UnderApertureProbe` e `UnderAction` (`RollUnderState`, `ParkourMode.UNDERBAR`) para atravessar barras suspensas e janelas com peitoril (`0.90..1.75` blocos) em `Posture.COMPACT` com alinhamento automático e micro-centralização lateral anti-quina.
  * `RollAction` (`ParkourMode.ROLL`) armado com `Shift` no ar (`8 ticks` de janela), mitigação de dano de queda em `LivingEntity#calculateFallDamage` (`<= 7.0` blocos zerados, redução proporcional em `7..18` blocos, preservação de dano letal `> 22`) e conversão do impacto em impulso frontal (`Over-Flow` até `1.18f`).
* **Etapa 3 — Impacto Cinético Não-Destrutivo (`dev.ludoista.parcours.impact`):**
  * `ImpactBreachDetector` e `ImpactBreachAction`: arrombamento de portas/portões de madeira (incluindo portas duplas via `DoorBlock.HINGE`) e estilhaçamento de vidros/vidraças (`1x2`/`2x2`) em alta velocidade (`>= 6.8 b/s`, `flow >= 0.65f`), sem bloquear o movimento.
  * Restauração automática e segura via `ImpactRestorationSavedData` (`SavedDataStorage` / `SavedDataType` da `26.3`, adiando restauração quando entidades ocupam o espaço e restaurando chunks carregados em `SERVER_STOPPING`).
  * GameRule nativa `parcours:open_with_impact` (`ParcoursGameRules`, default `true`) sincronizada aos clientes via `ImpactRuleSyncPayload`.
* **Etapa 4 — Postes Verticais & Grades de Teto (`dev.ludoista.parcours.bar`):**
  * Tags data-driven `parcours:poles` (`data/parcours/tags/block/poles.json`) e `parcours:ceiling_grips` (`data/parcours/tags/block/ceiling_grips.json`).
  * `PoleProbe` e `PoleAction` (`BarPoleState`): **`POLE_SPIN`** centrífugo alimentando `Over-Flow` até `1.35f` com ejeção tangencial, **`POLE_HOLD`** (escalada), **Fireman Slide** (descida rápida sem dano de queda) e **Pole Jump**.
  * `CeilingGripProbe` e `CeilingGripAction`: travessia suspensa 360° em grades de teto (`ParkourMode.CEILING_GRIP`) com parada automática na borda e salto *Lache* frontal.
* **Etapa 5 — Horizontal Wall-Run Biomecânico:**
  * `WallRunProbe` e `WallRunAction` (`WallRunState`, `ParkourMode.WALL_RUN`): entrada oblíqua realista (`[12°, 44°]`), regra anti-infinito por normal de parede no mesmo voo, duração máxima `12 ticks` (`0.60s`), arco parabólico com gravidade progressiva e **Wall-Run Kick-Off** preservando `85%` do momento tangencial para combos (`Cat Leap`, `Pole Spin`, `Wall Kick`, `Roll`, `Slide`).
* **Dive-Vault de Precisão & Dívida Angular:**
  * `DiveVaultProbe` e `DiveVaultAction` (`DiveVaultState`, `ParkourMode.DIVE_VAULT`): mergulho balístico de precisão em vãos/janelas confinadas de 1 bloco (`PRECISION_DIVE`) ou passo agachado contido (`CONTAINED_CROUCH_STEP`) em entradas lentas/oblíquas.
  * Regra de dívida angular (`diveCommitted`): pousar com `Shift` desbloqueia **`Dive Roll`** em queda rasa (`FLAG_ROLL_FROM_DIVE`, `Over-Flow` até `1.28f`); pousar sem `Shift` aplica **Pitch-Debt Stumble**.
* **Rede, Câmera e Ferramentas:**
  * Novo payload S2C `ParkourManeuverSyncPayload` reutilizável para todas as manobras modulares (`SLIDE`, `ROLL`, `UNDERBAR`, `POLE_SPIN`, `POLE_HOLD`, `CEILING_GRIP`, `WALL_RUN`, `DIVE_VAULT`).
  * Novos perfis de câmera 1ª pessoa em `ParkourCameraController` (Slide, Under, Roll com opção `fullFirstPersonRoll`, Impact Breach punch, Pole Spin roll centrífugo, Wall-Run `~10°` + 3 batidas rítmicas, Dive-Vault e Stumble).
  * Suíte de telemetria e diagnóstico 3D in-game **`MovementAnalyzer`** (`F8`, `TelemetryPoseEvaluator`, `TelemetryProbeSuite`, `TelemetrySummary`).
  * Novas suítes de testes unitários: `SlideAndOverflowPhysicsTest`, `RollAndUnderPhysicsTest`, `ImpactBreachLogicTest`, `PoleAndCeilingPhysicsTest`, `WallRunPhysicsTest` e `DiveVaultPhysicsTest`.

#### `:hydrostat` — Engine de Animação Procedural (Client-Side)
* **Coreógrafos Modulares de Parkour (`dev.ludoista.hydrostat.client.physics.parkour`, zero-allocation):**
  * `SlidePoseChoreographer` (pose *Figure-4* compensando agachamento vanilla), `RollUnderChoreographer` (órbita rígida em torno do `COM` no Roll + *Feet-First & Overhead Bar Pull* no Under), `BarPoleChoreographer` (braço centrífugo no `POLE_SPIN`, abraço bilateral/Fireman Slide e mãos alternadas no `CEILING_GRIP`), `WallRunChoreographer` (inclinação lateral + 3 passadas contra a parede) e `DiveVaultChoreographer` (mergulho horizontal + transição contínua $C^2$ para o `Dive Roll` em `rollPhase = 0.20f`).
  * Testes unitários para todos os 5 coreógrafos (`SlidePoseChoreographerTest`, `RollUnderChoreographerTest`, `BarPoleChoreographerTest`, `WallRunChoreographerTest`, `DiveVaultChoreographerTest`).
* **Extensão da API Pública (`HydrostatApi` / `HydrostatProvider`):**
  * Adicionado `submitParkourManeuver(...)` zero-allocation e suporte a `stepDeltaY` com sinal (`[-0.80, +1.60]`) e `Over-Flow` (`0..1.40`).
* **Shortest-Angle Wrapping no `PoseInertializer`:**
  * `PoseInertializer.wrapRadians` em `[-PI, +PI]` nos canais rotacionais, eliminando giro reverso de `-360°` ao encerrar o Roll.
* **Compatibilidade Opcional com `Flashback` (`0.50.0-for-MC26.3`):**
  * `FlashbackHydrostatCompat` (`:hydrostat`): substitui o relógio por delta de ticks do replay (`ReplayServer` / `ExportJob`), congela em pausa e reseta estados em rewinds/saltos.
  * `FlashbackParcoursCompat` (`:parcours`): grava pacotes `ParkourStateSyncPayload` e `ParkourManeuverSyncPayload` do jogador local durante gravações e isola câmera/FOV/inputs no modo espectador de replay.

### Alterado / Corrigido
* Resolvido item **`[CARBON]` S2-02** (`HydrostatEntityStateResetTest`) garantindo reset completo e determinístico do estado por entidade.
* Correção de velocidade real no `ServerPlayer` em `FlowMotor#tickPlayer` (rastreamento próprio `prevTickX`/`prevTickZ`, contornando `setOldPosAndRot()` antecipado no `ServerLevel` da `26.3`).
* Proteção contra sobrescrita de estado sincronizado em jogadores remotos (multiplayer e replays Flashback) em `PlayerParkourMixin` e `LivingEntityMovementMixin`.
* Refinamentos em `ProceduralFootStepper`, `ClimbPoseHelper`, `LedgeProbe`, `ObstacleProbe`, `CatAction` e `ParkourReactiveSolver` (incluindo `liveCeilingClearance` sob tetos baixos).

---

## [0.4.2] - 2026-12-13

Release de consolidação arquitetural e auditoria técnica completa (`[HYDROGEN]` + `[NEON]`) sobre a arquitetura unificada `:hydrostat` + `:parcours`.

### Adicionado
* **Motor de Flow & Taxonomia de Vaults (`:parcours`):**
  * `FlowMotor` escalando `Player#getSpeed()` e `getFlyingSpeed()` sem cancelar `LivingEntity#travel`, com proteção de sprint e relaxamento cirúrgico de validação de movimento no servidor (`ServerMoveValidationMixin`).
  * 4 tipos reais de Vault sem teclas extras (`VaultAction` + `ObstacleProbe` + `VoxelColumnProbe`): `STEP`, `SPEED`, `LAZY` e `KONG` (com mecânica de esforço `Space` curto vs. segurado para Long Kong).
  * **`CAT` / `CAT LEAP` / `Ledge Traverse` / `CAT-TO-CAT`** (`CatAction` + `LedgeProbe`): agarre de bordas com absorção de impacto, travessia lateral (`A`/`D`) com curvas automáticas em quinas externas e internas (Bézier quadrática), trava de tronco de frente para a parede (`tickHeadTurn`), pose de *spotting* anatômica e impulso `CAT-TO-CAT`.
  * **`WALL KICK` / Tic-Tac** (`WallProbe` + `WallKickAction`): até 2 chutes por salto sem repetir a mesma face normal.
  * Câmera 1ª pessoa dedicada (`ParkourCameraController`, `CameraRollMixin`, `AbstractClientPlayerFovMixin`) e sincronização C2S/S2C (`VaultTriggerPayload`, `ParkourActionPayload`, `ParkourStateSyncPayload`).
* **Inertialization, Reações & Compatibilidade Universal (`:hydrostat`):**
  * `PoseInertializer` (36 canais, polinômio quíntico $C^2$ zero-allocation), `ParkourReactiveSolver`, `ClimbPoseHelper`, `CriticallyDampedSpring` e `HydrostatMath`.
  * `ElytraWingsuitChoreographer`, `HeldToolChoreographer` e `HurtReactionSolver` (reação direcional procedural de dano com atenuação anti-jitter para DoT).
  * Compatibilidade universal sem dependência obrigatória com **Better Combat (`3.2.2+26.3`) + PlayerAnimationLib (`1.2.10+mc.26.3`)** (máscara por osso + concessão *Two-Handed Grip* via `MethodHandle`s) e **Not Enough Animations (`1.12.7`)**.

### Alterado / Corrigido
* **Auditoria `[HYDROGEN]` (`9d8bbb4`):** 37/38 itens de confiabilidade, side-safety, zero-allocation e compatibilidade resolvidos em ambos os módulos.
* **Auditoria `[NEON]` (`2223f80`):** todos os 41 itens de arquitetura, extração de utilitários (`HydrostatMath`, `CriticallyDampedSpring`, `ParkourMath2D`, `VoxelColumnProbe`, `ParkourClientInputController`), otimização de `BetterCombatPalCompat`, `ElytraWingsuitChoreographer` e `HeldToolChoreographer` resolvidos.

---

## [0.3.5] - Histórico Consolidado (pré-tag)

* **Relógio em Nanossegundos & Fim de Flicker (`:hydrostat`):** substituição de `DeltaTracker#getGameTimeDeltaTicks()` (quantizado em 1 ms a >200 FPS) por `System.nanoTime()` + `Minecraft#isPaused()`, com velocidade derivada de `(pos - xo) * 20.0`.
* **Locomotion Blend-Space Expressivo (`GroundedGaitChoreographer`):** transição contínua *Idle / Walk / Sprint / Sneak / Strafe*, curvas assimétricas (`58%` apoio / `42%` avanço), passo lateral em strafe, previsão antecipada de degraus/escadas, figura em 8 da pelve e defasagem progressiva (pernas → quadril → peito → braços → cabeça estabilizada).
* **Salto Balístico em 3 Fases & *Sneak-Edge Toe-Hook*:** decolagem, meio do ar inercial e chegada parabólica, além de ancoragem dos pés em beiradas ao agachar e transições ambientais 100% contínuas.

---

## [0.3.0] - Histórico Consolidado (pré-tag)

* **Foot-Locking em World-Space (`ProceduralFootStepper`):** travamento determinístico dos pés na coordenada exata do bloco (zero deslizamento em caminhada, corrida, strafe, agachamento, escadas e giro no lugar) com cancelamento aditivo do pêndulo vanilla.
* **Sondagem Ambiental 3D (`EnvironmentContextProbe`):** apoio tangente de mãos livres em paredes sem clipping, curvatura sob tetos baixos, equilíbrio em precipícios (4 direções) e *wading* em água rasa e blocos lentos (`soul sand`, `cobweb`, `powder snow`, `honey block`), configurável via `HydrostatConfig` + YACL.

---

## [0.2.0] - Histórico Consolidado (pré-tag)

* **Adaptação Plantar / IK de Pés (Segmento Único):** sondagem vertical zero-allocation (`FootGroundProbe` com `VoxelShape#max` e cache espacial quantizado) para degraus e beiradas.
* **Sincronização de Elytra e Capa:** suporte a `WingsLayer` (`WingsLayerMixin`) e herança nativa via `PlayerCapeModel`.

---

## [0.1.0] - Histórico Consolidado (pré-tag)

* **`MuscleJoint` & Estado por Entidade (`:hydrostat`):** molas angulares amortecidas por entidade em `Int2ObjectOpenHashMap` (indexado por `AvatarRenderState.id`, com evicção de inativos e limpeza no disconnect).
* **Inércia Procedural & Compensação de Pivô:** resposta de tronco, cabeça e braços a curvas (`yaw`), aceleração/frenagem e aterrissagem com compensação explícita de pivô (hierarquia plana do `PlayerModel`).
* **Guarda de Frame Único & Config UI:** simulação estritamente 1x por frame real de mundo (imune a `LivingEntityRenderer#submit` duplo, shaders e preview de inventário) e tela de configuração via **Mod Menu + YACL**.

---

## [0.0.0] - Histórico Consolidado (pré-tag)

* **Fundação do Monorepo (`:hydrostat` + `:parcours`):** Gradle multi-projeto em Minecraft `26.3` (desofuscado), Java `25`, Fabric Loom `1.19` com `splitEnvironmentSourceSets` e Configuration Cache.
* **Fronteira Side-Safe:** API pública pura (`HydrostatApi`, `HydrostatProvider` com fallback `NO_OP` no servidor dedicado) e validação pós-pose em `PlayerModel#setupAnim(AvatarRenderState)` (`@At("TAIL")`, `priority = 2000`).
* **Documentação Base:** criação de `AGENTS.md`, `docs/VISION.md`, `README.md` e `LICENSE`.
