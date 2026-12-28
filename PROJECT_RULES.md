# MediVault Project Rules

- Read docs/DECISIONS.md before starting any task.
- One small task per prompt. Show a plan first. Do not edit unrelated files.
- Java 21, Spring Boot 3, Maven, package-by-feature.
- DTOs for API, never expose entities. Bean Validation on all inputs.
- Flyway for every schema change. Never edit an applied migration.
- Never hard-code secrets. Read them from environment variables.
- Never log patient data (PHI/PII).
- Never run destructive commands (drop, rm -rf, force push) without asking me.
- Add tests with every feature. Explain each new class in 2-3 simple lines.
- No extra libraries or abstractions I did not ask for.
