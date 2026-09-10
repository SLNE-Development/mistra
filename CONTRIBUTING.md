# Contributing to mistra

Thanks for wanting to help. This document covers how to build the project, what the code
should look like, and how to get a change merged.

By contributing you agree that your work is licensed under the
[Apache License 2.0](LICENSE), the same as the rest of the project.

## Getting set up

You need **JDK 25 or newer**. Nothing else — Gradle comes with the wrapper.

```bash
git clone https://github.com/SLNE-Development/mistra.git
cd mistra
./gradlew build
```

On Windows use `gradlew.bat` instead of `./gradlew`.

Useful tasks:

| Command | What it does |
|---|---|
| `./gradlew build` | Compile everything and run the tests |
| `./gradlew test` | Just the tests |
| `./gradlew shadowJar` | Build the runnable `mistra.jar` |
| `./gradlew :mistra-server:test --tests '*ClassLoader*'` | Run one group of tests |

The project is two modules. `mistra-api` is the public surface that plugins compile against —
changing it changes what every plugin author sees, so treat it carefully. `mistra-server` is
the loader, the classloaders, the dependency graphs and the boot sequence.

`test-plugins/` holds small fixture plugins that get built into real jars and loaded by the
tests. If you're changing loading or isolation behaviour, that's where to add a case.

## Read the ADR first

Every significant design decision lives in [`docs/adr/`](docs/adr/), one file per decision,
indexed by [`docs/adr/README.md`](docs/adr/README.md). Before changing behaviour, find the ADR
that covers it. They explain not just what was decided but what was rejected and why — which
usually answers "why isn't this just done the obvious way?"

If your change contradicts an accepted ADR, that's not automatically wrong, but it needs to be
deliberate: say so in the pull request, and add a new ADR that supersedes the old one. Don't
quietly change documented behaviour.

## Tests

Changes to behaviour need tests. The existing suite is a good guide to the style — it prefers
real jars, real classloaders and real boot sequences over mocks, because the things most worth
testing here are exactly the ones mocks paper over.

If you're fixing a bug, write the failing test first. It's the only way to know the fix
actually addresses the reported problem.

## Code style

Kotlin official style, which the Gradle build already configures. Beyond that:

- Match the surrounding code. Consistency beats personal preference.
- Comments explain *why*, not *what*. If a line needs a comment to say what it does, the line
  is usually the problem.
- Public API in `mistra-api` gets KDoc. Internal implementation usually doesn't need it.
- Prefer clarity to cleverness. This is infrastructure other people debug at 2am.

## Commits and branches

Work on a branch off `main`. [Conventional Commits](https://www.conventionalcommits.org)
throughout:

```
feat: per-plugin maven library loader
fix(graph): correct the cycle tie-break
docs: explain the classloader group locking
test: cover the tick dispatcher end-to-end
```

Keep commits focused. A commit that fixes one thing is easy to review, easy to revert, and
easy to understand in a year.

## Pull requests

Open one when the change is ready for eyes on it. In the description, say what changed and
why, link any relevant ADR or issue, and mention anything you're unsure about — reviewers are
much more useful when they know where to look.

CI runs the build and the tests. Please make sure they pass locally first.

Small, focused pull requests get reviewed faster than large ones. If you're planning something
big, open an issue to discuss the approach before writing the code — it's a lot less
frustrating than finding out at review time that the design should have been different.

## Reporting bugs

Open an issue with what you expected, what actually happened, and the smallest setup that
reproduces it. Version numbers and the relevant log output help enormously. If it involves a
plugin, a minimal plugin that triggers the problem is the single most useful thing you can
attach.

For security problems, don't open an issue — see [`SECURITY.md`](SECURITY.md).

## Questions

If something in the codebase doesn't make sense, that's worth an issue too. Confusing code and
missing documentation are real bugs.
