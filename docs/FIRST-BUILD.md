# First build: what is verified and what your Mac confirms

This project was written in a workspace that could not download Maven dependencies.

## Verified there

- The pure core (engine, forecaster, scorer, squad grouping, commentary planner, grounding check, templates, Apex HTTP client, token bucket): **28 tests passed**. These are the real JUnit test files, run with a minimal stand-in for JUnit.
- **All main and test code compiled** with `-Xlint:all` and no warnings, against stand-ins for the Spring, Jackson, Micrometer, Spring AI, JDA and Postgres driver APIs. That catches every error inside this codebase, but not a difference between the real library and the stand-in.
- **The Flyway schema and every SQL statement** in the repositories ran on a real Postgres 16. Re-running them changed no row counts (idempotent), and the partial unique index rejected a second open session as designed.
- The PatchDay patch applies cleanly to `main` (88ef1fa). Both `service.yaml` files pass PatchDay's own registry validator, and `build.sh` was dry-run with a fake `docker`.
- All YAML and JSON parse, the Makefile parses, and the page's JavaScript passes `node --check`.

## Confirmed by your first `make test`

These are the library details the code assumes. If the first build fails, the error will point at one of them:

| Assumption | Where it's used |
|---|---|
| Boot 4 starter names `spring-boot-starter-webmvc`, `-jdbc`, `-flyway` | `build.gradle.kts` |
| Boot 4 auto-configures a Jackson 3 `tools.jackson.databind.json.JsonMapper` bean | `ApexParser`, `LiveBus`, `ImportRunner` |
| Spring AI 2.0.1: `ChatClient.prompt().system().user().call().chatResponse()`, `Generation.getOutput().getText()`, `getMetadata().getFinishReason()` | `ClaudeVoiceModel` |
| Spring AI: `spring.ai.model.chat=none` disables the chat model; `@Tool` + `MethodToolCallbackProvider` beans become MCP tools; `protocol: STREAMABLE` serves `/mcp` | `application.yml`, `mcp/*` |
| Testcontainers 2 artifact `testcontainers-postgresql` and the `jdbc:tc:` URL | `TrackerIntegrationTest` |
| Actuator at base path `/`, health group `additional-path`, `management.metrics.tags.*` | `application.yml` |
| JDA 6.5 `JDABuilder.createLight(token)`, `getTextChannelById` | `DiscordPublisher` |
| Gradle 9.9.0 and foojay resolver 1.0.0 | wrapper, `settings.gradle.kts` |

When something fails, paste the first error and fix it on a branch. Each fix is a bug-log entry.
