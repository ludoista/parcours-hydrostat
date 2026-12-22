# Hydrostat & Parcours (Monorepo Minecraft 26.3)

Monorepo Fabric para **Minecraft 26.3** (Java 25) reunindo dois projetos complementares com fronteira arquitetural estrita:

* **`Hydrostat` (`dev.ludoista.hydrostat`):** Engine e renderizador client-side de animação procedural pós-pose inspirado em hidrostática muscular. Atua por deltas sobre `ModelPart` após o Vanilla e Resource Packs (EMF/CEM), sem tocar em hitboxes ou exigir instalação no servidor quando usado isoladamente.
* **`Parcours` (`dev.ludoista.parcours`):** Mod de parkour físico *server-authoritative* (Cliente + Servidor Dedicado) construído intrinsecamente sobre a API pública do `Hydrostat`.

---

## Requisitos

* **JDK 25**
* **Minecraft 26.3** / **Fabric Loader >= 0.20.1** / **Fabric API**

## Como Compilar e Executar

```bash
# Compilar todo o monorepo e gerar os JARs em */build/libs/
./gradlew clean build

# Rodar apenas o Hydrostat no cliente (teste standalone client-side)
./gradlew :hydrostat:runClient

# Rodar Parcours + Hydrostat juntos no cliente
./gradlew :parcours:runClient

# Rodar Parcours + Hydrostat no servidor dedicado (validação de side-safety)
./gradlew :parcours:runServer
```

Os artefatos compilados são gerados em:
* `hydrostat/build/libs/hydrostat-0.5.0.jar`
* `parcours/build/libs/parcours-0.5.0.jar`

---

## Documentação e Licença

* **[CHANGELOG.md](./CHANGELOG.md)** — Histórico detalhado de versões e lançamentos (`v0.0.0`–`v0.5.0`).
* **[AGENTS.md](./AGENTS.md)** — Fonte única de verdade técnica, assinaturas reais do bytecode da `26.3` e invariantes inegociáveis.
* **[docs/VISION.md](./docs/VISION.md)** — Pipeline arquitetural pós-pose, modelo `MuscleJoint`, ponte `Parcours -> Hydrostat` e roadmap `v0.0.0`–`v0.6.0+`.
* **[LICENSE](./LICENSE)** — *All Rights Reserved — Non-Commercial Dependency & Modpack Exception*.
