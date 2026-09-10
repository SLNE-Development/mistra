<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/branding/logo-dark.svg">
    <img src="docs/branding/logo-light.svg" alt="mistra" height="72">
  </picture>
</p>

<p align="center">
  <strong>Minestom is a library, not a server. mistra is the server — drop in a jar, and your plugins just run.</strong>
</p>

<p align="center">
  <img alt="Kotlin 2.4.10" src="https://img.shields.io/badge/Kotlin-2.4.10-1c1c22">
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-1c1c22">
  <img alt="Minestom 26.2" src="https://img.shields.io/badge/Minestom-26.2-1c1c22">
  <img alt="License Apache 2.0" src="https://img.shields.io/badge/License-Apache%202.0-1c1c22">
</p>

---

## What mistra is

[Minestom](https://minestom.net) is a from-scratch Minecraft server library. It gives you
world handling, entities, packets and events — but it doesn't give you a server. Somebody
still has to write a `main()`, start it up, and decide what runs when.

mistra is that missing piece. It's a single runnable jar that boots Minestom, looks in a
`plugins/` folder, and loads whatever it finds:

```
mistra.jar          the server — bundles Minestom, run it with java -jar
plugins/
  my-plugin.jar     your code
  another.jar       someone else's code
server.yml          host, port, online-mode
```

If you've run a Bukkit, Spigot or Paper server before, this will feel familiar on purpose.
If you've written a Paper plugin before, so will the plugin API.

## Quick start

You need **Java 25 or newer** — that's Minestom's requirement, not ours.

```bash
java -jar mistra.jar
```

The first run writes a `server.yml` next to the jar and creates an empty `plugins/`
directory. Drop plugin jars in, restart, done. Any setting can be overridden without
editing the file:

```bash
MISTRA_PORT=25566 java -jar mistra.jar     # environment
java -Dmistra.port=25566 -jar mistra.jar   # system property
java -jar mistra.jar --port 25566          # command line
```

Precedence runs lowest to highest: `server.yml` < environment < system properties < CLI. The
most explicit source wins, so a `--port` flag overrides everything above it.

## Writing a plugin

A plugin is a jar with a class and a descriptor. The class:

```kotlin
class HelloPlugin : MistraPlugin() {

    override suspend fun onInit() {
        logger.info("hello from onInit")

        events.listen<PlayerSpawnEvent> { event ->
            event.player.sendMessage("welcome!")
        }
    }

    override suspend fun onStart() {
        launch {
            delay(5.seconds)
            logger.info("five seconds after the server opened")
        }
    }
}
```

And `mistra-plugin.yml`, next to it in `src/main/resources`:

```yaml
name: HelloPlugin
version: 1.0.0
main: com.example.HelloPlugin
```

That's the whole minimum. A few things are worth knowing:

- **Every hook is a suspend function.** The plugin *is* a `CoroutineScope`, so `launch { }`
  works directly on it, and the coroutines run on the server tick. No scheduler API to learn.
- **`onStop` runs while the server is still alive**, so you can save data, message players,
  or flush to disk before anything shuts down.
- **You get a data directory** at `plugins/<name>/`, created for you before `onInit`.
- **Events are scoped to your plugin.** `events.listen<T> { }` registers on your own event
  node, which is detached automatically when your plugin goes away.

Plugins compile against the `mistra-api` artifact and never against the server itself.

## How plugins stay out of each other's way

Every plugin gets its own classloader, so two plugins can bundle different versions of the
same library without colliding — the model is the same one Paper uses.

When plugins *want* to see each other, they say so:

```yaml
dependencies:
  plugin:
    EconomyPlugin: { load: before, required: true, join-classpath: true }
```

`join-classpath` makes the other plugin's classes visible to yours, so you can call its API
directly. `load` controls ordering. They're separate knobs deliberately — seeing a plugin's
classes and needing it loaded first are different questions.

Kotlin, coroutines and Minestom itself are shared from the server, not duplicated per plugin,
which means a plugin can't bring its own Kotlin version. Anything else you need, you declare
and mistra downloads it from Maven at boot.

## What mistra deliberately doesn't do

Small on purpose. There is no config framework, no service registry, no command wrapper and
no permissions system — Minestom's own APIs are right there, and wrapping them would only add
a second way to do the same thing.

Plugins also can't be unloaded or reloaded at runtime. Reloading is the source of most of the
memory leaks and half-broken states that plugin platforms are known for; mistra restarts
instead. See [ADR-0011](docs/adr/0011-no-runtime-unload.md) and
[ADR-0013](docs/adr/0013-v1-api-surface.md) for the full reasoning.

## Building from source

```bash
git clone https://github.com/SLNE-Development/mistra.git
cd mistra
./gradlew build          # compile and test
./gradlew shadowJar      # produce the runnable mistra.jar
```

Two modules: `mistra-api` is what plugins compile against, `mistra-server` is the loader and
the entrypoint.

## Architecture

Every significant decision is written down as an ADR in [`docs/adr/`](docs/adr/), with
[`docs/adr/README.md`](docs/adr/README.md) as the index and a one-page diagram of the whole
boot sequence. If you want to understand why something works the way it does, start there.

## Contributing

Contributions are welcome — see [`CONTRIBUTING.md`](CONTRIBUTING.md) for how to build, test
and submit changes, and [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) for the ground rules.
Found a security issue? Please follow [`SECURITY.md`](SECURITY.md) instead of opening an issue.

## License

Apache License 2.0 — see [`LICENSE`](LICENSE). You can use mistra commercially, modify it and
redistribute it. Plugins you write are entirely your own: the licence covers mistra, not the
things it loads.
