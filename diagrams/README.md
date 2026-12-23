# Diagrams

| File | Diagram | Task |
|---|---|---|
| `src/01-system-context.puml` → `export/01-system-context.png`, `.svg` | System context (C4 level 1) | DIP-16 |
| `src/02-use-cases-owner.puml` → `export/02-use-cases-owner.png`, `.svg` | Use Case diagram: owner | DIP-17 |
| `src/02-use-cases-system.puml` → `export/02-use-cases-system.png`, `.svg` | Use Case diagram: trusted person, recipient and system | DIP-17 |
| `src/03-components.puml` → `export/03-components.png`, `.svg` | Component diagram (C4 levels 2–3) | DIP-18, DIP-36 |
| `src/04-activation-state-machine.puml` → `export/04-activation-state-machine.png`, `.svg` | Activation state machine (UML) | DIP-18 |
| `src/05-threat-model-dfd.puml` → `export/05-threat-model-dfd.png`, `.svg` | Data flow diagram with trust boundaries (threat model) | DIP-28 |
| `src/06-deployment.puml` → `export/06-deployment.png`, `.svg` | Deployment of the development stand (C4 deployment) | DIP-53 |
| `src/07-sequence-capsule-creation.puml` → `export/07-sequence-capsule-creation.png`, `.svg` | Sequence: capsule creation and distribution of key shares | DIP-53 |
| `src/08-sequence-confirmation.puml` → `export/08-sequence-confirmation.png`, `.svg` | Sequence: unanswered check-ins and confirmation | DIP-53 |
| `src/09-sequence-cancellation.puml` → `export/09-sequence-cancellation.png`, `.svg` | Sequence: cancellation in the waiting period | DIP-53 |
| `src/10-sequence-release.puml` → `export/10-sequence-release.png`, `.svg` | Sequence: release and opening by the recipient | DIP-53 |
| `src/11-er-accounts-capsules.puml` → `export/11-er-accounts-capsules.png`, `.svg` | ER diagram, part 1: accounts, persons, capsules, shares | DIP-53 |
| `src/12-er-activation.puml` → `export/12-er-activation.png`, `.svg` | ER diagram, part 2: channels, activation, release | DIP-53 |
| `src/13-domain-model.puml` → `export/13-domain-model.png`, `.svg` | Domain model (UML class diagram) | DIP-53 |

Editable sources are written in [PlantUML](https://plantuml.com) with the bundled C4-PlantUML library. Exports have the same file name as the source.

## How to render

- **VS Code:** install the "PlantUML" extension, open a `.puml` file and export it to PNG / SVG.
- **Command line** (Java and Graphviz required):
  ```bash
  java -jar plantuml.jar -tpng -o ../export diagrams/src/01-system-context.puml
  java -jar plantuml.jar -tsvg -o ../export diagrams/src/01-system-context.puml
  ```
- **Online:** paste the source into https://www.plantuml.com/plantuml
