# Hydrostat & Parcours (Monorepo MultiLoader Minecraft 26.3)

Monorepo **MultiLoader (Fabric + NeoForge)** para **Minecraft 26.3** (Java 25), usando **Fabric Loom + NeoForge ModDevGradle**, reunindo dois projetos complementares com fronteira arquitetural estrita:

* **`Hydrostat` (`dev.ludoista.hydrostat`):** Engine e renderizador client-side de animação procedural pós-pose inspirado em hidrostática muscular. Atua por deltas sobre `ModelPart` após o Vanilla e Resource Packs (EMF/CEM), sem tocar em hitboxes ou exigir instalação no servidor quando usado isoladamente.
* **`Parcours` (`dev.ludoista.parcours`):** Mod de parkour físico *server-authoritative* (Cliente + Servidor Dedicado) construído intrinsecamente sobre a API pública do `Hydrostat`.

---

## Requisitos

* **JDK 25**
* **Minecraft 26.3**
* **Fabric:** **Fabric Loader >= 0.20.1** + **Fabric API**
* **NeoForge:** **NeoForge >= 26.3**

## Arquitetura (6 Módulos MultiLoader)

O código comum e os Vanilla Mixins vivem em `*-common`, enquanto a integração específica de cada loader é isolada via `ServiceLoader`:

* **`hydrostat-common`** — API pura, engine procedural, Mixins Vanilla, SPI `HydrostatPlatform` e testes unitários (15 suites JUnit 5).
* **`hydrostat-fabric`** / **`hydrostat-neoforge`** — entrypoints e integrações específicas do `Hydrostat` (Mod Menu / YACL / `IConfigScreenFactory`).
* **`parcours-common`** — física *server-authoritative*, rede, tags comuns (`c:`), Mixins Vanilla, SPIs `ParcoursPlatform` / `ParcoursClientPlatform` e testes unitários (9 suites JUnit 5).
* **`parcours-fabric`** / **`parcours-neoforge`** — entrypoints, registro de payloads/GameRules/KeyMappings e integrações específicas do `Parcours`.

## Como Compilar e Executar

```bash
# Compilar todo o monorepo e gerar os 4 JARs
./gradlew clean build

# Executar no Fabric
./gradlew :hydrostat-fabric:runClient
./gradlew :parcours-fabric:runClient
./gradlew :parcours-fabric:runServer

# Executar no NeoForge
./gradlew :hydrostat-neoforge:runClient
./gradlew :parcours-neoforge:runClient
./gradlew :parcours-neoforge:runServer
```

Os artefatos compilados são gerados em:
* `hydrostat-fabric/build/libs/hydrostat-fabric-0.5.1-alpha.1.jar`
* `hydrostat-neoforge/build/libs/hydrostat-neoforge-0.5.1-alpha.1.jar`
* `parcours-fabric/build/libs/parcours-fabric-0.5.1-alpha.1.jar`
* `parcours-neoforge/build/libs/parcours-neoforge-0.5.1-alpha.1.jar`

---

## Documentação e Licença

* **[CHANGELOG.md](./CHANGELOG.md)** — Histórico detalhado de versões e lançamentos (`v0.0.0`–`v0.5.0`).
* **[AGENTS.md](./AGENTS.md)** — Fonte única de verdade técnica, assinaturas reais do bytecode da `26.3` e invariantes inegociáveis.
* **[docs/VISION.md](./docs/VISION.md)** — Pipeline arquitetural pós-pose, modelo `MuscleJoint`, ponte `Parcours -> Hydrostat` e roadmap `v0.0.0`–`v0.6.0+`.
* **[LICENSE](./LICENSE)** — *GNU Lesser General Public License v3.0 (`LGPL-3.0-only`)*.
