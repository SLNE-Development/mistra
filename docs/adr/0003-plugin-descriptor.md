# ADR-0003: mistra-plugin.yml descriptor

- Status: Accepted
- Date: 2026-09-10

## Context

The descriptor should match `paper-plugin.yml` "in the things it needs", so that
authors coming from Paper recognise it. Paper's file is deserialized
field-name-verbatim by Configurate, so its real on-disk keys are camelCase
(`hasOpenClassloader`, `joinClasspath`) even though its documentation shows
dashes. Paper's field set also carries Minecraft-specific fields with no meaning
in Minestom.

## Decision

`mistra-plugin.yml`, parsed with Configurate, **kebab-case throughout**.

```yaml
name: MyPlugin                      # required, ^[A-Za-z0-9_.-]+$, reserved: mistra, minestom
version: 1.0.0                      # required
main: com.acme.MyPlugin             # required, namespace-checked
bootstrapper: com.acme.MyBootstrap  # optional
loader: com.acme.MyLoader           # optional, see ADR-0005
provides: [OtherName]               # optional aliases
has-open-classloader: false         # isolation escape hatch, see ADR-0004
description: ...
authors: [...]
contributors: [...]
website: ...
prefix: ...                         # logger prefix
dependencies:
  bootstrap:
    Foo: { load: before, required: true, join-classpath: true }
  plugin:
    Bar: { load: after, required: false, join-classpath: true }
```

Sub-field defaults, following Paper: `required: true`, `join-classpath: true`,
`load` absent means no load-order edge.

Dropped from Paper as Minecraft-specific: `load: STARTUP|POSTWORLD` (tied to
world-loading phases), `default-perm`, `permissions`. Dropped as meaningless
here: `api-version` — Minestom has no API-version concept, and gating on a
`mistra-api` version was judged not worth the field. Version mismatches surface
as `NoSuchMethodError` at first use.

Paper's second dependency section is named `server`; mistra names it **`plugin`**.
"Server" describes the wrong thing — these are the dependencies that must resolve
for the plugin phase, not dependencies on the server. The two sections are
therefore `bootstrap` and `plugin`, matching the two lifecycle phases they gate
([ADR-0006](0006-plugin-lifecycle-hooks.md)).

## Consequences

- Diverges from Paper's literal on-disk keys, so a `paper-plugin.yml` cannot be
  renamed and used as-is. It matches Paper's documented spelling and ordinary
  YAML convention, which is what authors actually expect.
- `join-classpath` and `load` are independent knobs on purpose: one feeds the
  visibility graph, the other the load-order graph. See [ADR-0007](0007-dependency-resolution.md).
