# Security Policy

## Supported versions

mistra is pre-1.0. Security fixes land on the latest release; there are no maintained older
branches yet. When 1.0 ships this section will say which versions get patches.

## Reporting a vulnerability

**Please don't open a public issue for a security problem.**

Report it privately through GitHub's
[private vulnerability reporting](https://github.com/SLNE-Development/mistra/security/advisories/new)
— that opens a draft advisory only the maintainers can see, and lets us coordinate a fix and
disclosure with you.

Helpful things to include:

- What the problem is and what an attacker could do with it.
- The smallest steps that reproduce it — a minimal plugin jar is ideal.
- The mistra and Java versions you tested against.
- Whether you've told anyone else, and any disclosure timeline you have in mind.

Please test against your own server. Don't probe servers you don't run.

## What happens next

We'll acknowledge your report as quickly as we can, and keep you updated as we work through
it. Once there's a fix, we'll publish an advisory and — unless you'd rather stay anonymous —
credit you in it.

## Scope

The parts of mistra where a bug is most likely to be a security problem:

- **Classloader isolation** — one plugin reaching into another's classes when it hasn't
  declared a dependency ([ADR-0004](docs/adr/0004-classloader-architecture.md)).
- **Library loading** — plugin-declared Maven dependencies being resolved from somewhere
  unexpected, or over an insecure transport ([ADR-0005](docs/adr/0005-library-loading.md)).
- **The descriptor parser** — a malicious `mistra-plugin.yml` or jar causing code execution
  before the plugin is meant to run ([ADR-0003](docs/adr/0003-plugin-descriptor.md)).
- **Configuration handling** — the auth secret and proxy modes in `server.yml`
  ([ADR-0012](docs/adr/0012-server-configuration.md)).

Worth knowing up front: **mistra runs plugin code with full trust**, on purpose. A plugin can
do anything the server process can. mistra isolates plugins from *each other* to keep their
dependencies from colliding — it is not a sandbox, and it isn't trying to be. "A plugin I
installed did something malicious" isn't a mistra vulnerability. Only install plugins you
trust.

Issues in Minestom itself belong with
[the Minestom project](https://github.com/Minestom/Minestom/security).
