# Architecture Decision Records

Decisions taken while designing **mistra**, a Kotlin plugin loader that acts as
the entrypoint to a Minestom server, with Paper-style isolated-but-combinable
classloaders.

Design inputs were `PaperMC/Paper`'s `io.papermc.paper.plugin` subsystem (the
reference for classloader mechanics), `SLNE-Development/surf-minestom-lobby` (the
reference for the coroutine dispatcher bridge, the event registrar convention and
the server bootstrap skeleton), and current Minestom source.

| ADR | Decision |
|---|---|
| [0001](0001-shipping-shape-fat-jar-launcher.md) | mistra ships as a fat-jar server launcher |
| [0002](0002-two-module-layout.md) | Two modules — `mistra-api` and `mistra-server` |
| [0003](0003-plugin-descriptor.md) | `mistra-plugin.yml` descriptor, kebab-case |
| [0004](0004-classloader-architecture.md) | Isolated-but-combinable classloaders |
| [0005](0005-library-loading.md) | Libraries declared by a loader class |
| [0006](0006-plugin-lifecycle-hooks.md) | Four lifecycle hooks |
| [0007](0007-dependency-resolution.md) | Two separate dependency graphs |
| [0008](0008-failure-semantics.md) | Failure semantics at boot and at shutdown |
| [0009](0009-per-plugin-coroutine-scope.md) | The coroutine scope belongs to the plugin |
| [0010](0010-per-plugin-event-node.md) | One event node per plugin |
| [0011](0011-no-runtime-unload.md) | No runtime plugin unload or reload |
| [0012](0012-server-configuration.md) | `server.yml`, overridable by env/sysprops/CLI |
| [0013](0013-v1-api-surface.md) | What `mistra-api` does and does not provide in v1 |
| [0014](0014-toolchain-and-versions.md) | Toolchain and dependency versions |
| [0015](0015-publishing-and-release.md) | Publishing and release pipeline |
| [0016](0016-build-time-descriptor-generation.md) | Build-time descriptor generation |

## The shape, in one page

```
java -jar mistra.jar
  |
  resolve config       defaults < server.yml < env < sysprops < CLI      [0012]
  |
  scan ./plugins       jar -> mistra-plugin.yml -> PluginMeta            [0003]
  |                    run `loader:` on a throwaway loader               [0005]
  |                    build plugin loader + sibling library loader      [0004]
  |
  resolve graphs       visibility (join-classpath) | load order (load:)  [0007]
  |
  bootstrap            MistraBootstrap.bootstrap(ctx)   -- all plugins   [0006]
  === MinecraftServer.init(auth) ===
  |                    MistraPlugin instances constructed
  onInit                                                -- all plugins
  === server.start(host, port) ===
  onStart                                               -- all plugins
  |
  ... running ...      plugin.launch {}  on the tick                     [0009]
  |                    plugin.events.listen<T> {}                        [0010]
  |
  onStop               server still alive, scheduler up  -- reverse order
  |                    cancel scope -> detach node -> close loader       [0011]
  === MinecraftServer.stopCleanly() ===
```
