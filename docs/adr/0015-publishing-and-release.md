# ADR-0015: Publishing and release pipeline

- Status: Accepted
- Date: 2026-09-10

## Context

mistra needs to publish `mistra-api` (what plugins compile against) and
`mistra-plugin-gradle` (the descriptor generator) to the SLNE reposilite, and to
ship `mistra.jar` where server operators can find it. `SLNE-Development/surf-api`
solves the same problem by calling a shared reusable workflow,
`SLNE-Development/surf-workflows/.github/workflows/build-publish-release-gradle.yml`.

## Decision

**Repo-local workflows**, on GitHub-hosted runners, rather than calling the shared
reusable workflow.

The shared workflow does `shadowJar` -> `checkKotlinAbi` -> `publish` -> release,
and would have worked. It is not used because it **never runs the tests**: nothing
between checkout and `publish` executes a test task. Owning the workflow locally
lets `./gradlew build` — which transitively includes `test` and `checkKotlinAbi` —
gate publication.

Conventions kept identical to surf, so the two repos stay legible to the same
people:

| Item | Value |
|---|---|
| Repository | `https://reposilite.slne.dev/releases/`, name `slne-repository-releases` |
| Credentials | env `SLNE_RELEASES_REPO_USERNAME` / `SLNE_RELEASES_REPO_PASSWORD` |
| Version source | `gradle.properties` `version` + `snapshot` |
| Release trigger | push to `version/*` |
| Runner | `ubuntu-latest`, GraalVM 25 |

Published: `mistra-api` (with sources jar) and `mistra-plugin-gradle` (main
artifact plus its `dev.slne.mistra.plugin-yml.gradle.plugin` marker).
`mistra-server` is **not** published as a library — nothing compiles against it,
since plugins target `mistra-api` only. Its fat jar is attached to the GitHub
release instead, keeping the name `mistra.jar` per ADR-0001.

`snapshot=false`. Reposilite `/releases` rejects `-SNAPSHOT` coordinates, and no
snapshots repository has been set up.

## Consequences

- Every push to `version/*` is a real release. `version` must be bumped first or
  reposilite rejects the duplicate coordinate.
- The workflow duplicates logic that the org's shared workflow already has, and
  will drift from it. Accepted in exchange for testing before publishing.
- `group`/`version` are propagated to subprojects explicitly in the root build.
  Gradle does not inherit `version`, and derives `group` from the root project's
  name — before this ADR, `mistra-api` resolved to `mistra:mistra-api:unspecified`.
- Both workflows run on GitHub-hosted runners, diverging from surf, which uses
  the organisation's self-hosted pool. Hosted runners are ephemeral, which
  matters most for `test.yml`: a `pull_request` build executes the fork's own
  build scripts as arbitrary code, and on a self-hosted runner that state would
  persist into the later `version/*` publish that holds the repository
  credential. Ephemeral runners sever that path. The cost is that builds no
  longer reuse a warm Gradle cache between runs.
- `./gradlew publish` is not idempotent, so a run that publishes successfully and
  then fails while creating the GitHub release cannot be recovered by re-running
  the workflow — the re-run is rejected at the duplicate coordinate. Recover by
  creating that release by hand with `gh release create`. Publishing first is
  still the right order: the reverse would advertise a release whose artifacts
  had failed to upload.
