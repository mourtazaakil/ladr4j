# Contributing to ladr4j

Thank you for your interest in `ladr4j`. Contributions are licensed under the Apache License 2.0, like the project.

## Build and test

You need a JDK 21 or later (CI runs on 21 and 25). The Gradle wrapper provides everything else.

```shell
./gradlew build          # compile, format check, static analysis, Javadoc, tests, coverage
./gradlew spotlessApply  # format the sources; run it before committing Java changes
```

Tests that need a model or a dataset download it once into `~/.cache/ladr4j`.

## Conventions

Code, naming, documentation and tests follow [`docs/conventions.md`](docs/conventions.md); the architecture is
described in [`docs/architecture.md`](docs/architecture.md). The build enforces formatting (Spotless), compiler
warnings, Error Prone, NullAway and Javadoc, so a green `./gradlew build` is the first review.

## Commits and pull requests

* Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/): `feat(core): ...`,
  `fix(bench): ...`, `build: ...`, `ci: ...`, `docs: ...`, `test: ...`. The body explains why.
* Keep commits small and focused; each one leaves the build green.
* A pull request fills in the checklist of the template: tests, documentation, conventions.

## Releases

Releases are published to Maven Central (group `io.github.mourtazaakil`, artifacts `ladr4j-*`, with the `ladr4j-bom`
platform) by the `Release` workflow:

1. Set `version` in `gradle.properties` to the release version on `main`.
2. Create a GitHub release whose tag is `v<version>` (for example `v0.1.0`).
3. Publishing the release triggers the workflow, which signs and uploads every module with the version taken from the
   tag. The deployment then appears in the Central Portal, where a maintainer checks and releases it.

Signing is only required for that workflow: local builds and pull-request builds need no key.
Maintainers can check the publications locally with `./gradlew publishToMavenLocal`.

### Repository secrets

The `Release` workflow reads these repository secrets:

| Secret | Content |
|---|---|
| `MAVEN_CENTRAL_USERNAME` | Username of a Central Portal user token |
| `MAVEN_CENTRAL_PASSWORD` | Password of that user token |
| `SIGNING_IN_MEMORY_KEY` | ASCII-armored PGP private key, as exported by `gpg --export-secret-keys --armor` |
| `SIGNING_IN_MEMORY_KEY_PASSWORD` | Passphrase of that key |

The namespace `io.github.mourtazaakil` must be verified in the Central Portal, and the public key published to a key server.

## Security

Report vulnerabilities privately, as described in [`SECURITY.md`](SECURITY.md).
