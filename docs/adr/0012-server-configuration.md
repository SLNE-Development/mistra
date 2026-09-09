# ADR-0012: server.yml, overridable by env, system properties and CLI

- Status: Accepted
- Date: 2026-09-10

## Context

Minestom has no `server.properties`. Every tunable is a `-Dminestom.*` system
property read once into a `static final` field of `ServerFlag`. But mistra still
needs a host, a port, an auth mode and a plugins directory before it can call
`MinecraftServer.init(auth)`.

Per-plugin configuration is explicitly out of scope
([ADR-0013](0013-v1-api-surface.md)); this ADR covers only the server's own.

## Decision

A `server.yml`, generated with comments on first run, as the base. Every value is
overridable, in this precedence order (lowest to highest):

```
built-in defaults  <  server.yml  <  environment variables  <  system properties  <  CLI arguments
```

Most explicit wins. Files are the durable baseline, the environment layers over it
for containers, and CLI arguments are the one-off override.

```yaml
# server.yml
host: 0.0.0.0
port: 25565
auth:
  mode: offline        # offline | online | velocity | bungee
  secret: ""           # velocity forwarding secret
plugins-directory: plugins
```

`auth.mode` maps onto Minestom's sealed `Auth` type — `Auth.Offline`,
`Auth.Online`, `Auth.Velocity(secret)`, `Auth.Bungee` — passed to
`MinecraftServer.init(auth)`. (`MojangAuth.init()` no longer exists in current
Minestom.)

Configuration is fully resolved before the `bootstrap` phase, and exposed to
bootstrappers read-only through `BootstrapContext`. Plugins may set system
properties during `bootstrap` — `ServerFlag`'s fields are `static final` and read
at class-init, so that is the only window where it works — but they cannot change
auth.

## Consequences

- One config file exists, and it belongs to mistra. Plugins get no config
  machinery from it.
- The velocity secret can be supplied by file or environment rather than only on
  the command line, where `ps` would expose it.
- Four override layers is more machinery than any single one, and is the cost of
  serving both hand-run and containerised deployments from one build.
