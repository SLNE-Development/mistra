# ADR-0008: Failure semantics

- Status: Accepted
- Date: 2026-09-10

## Context

A plugin hook can throw. The two directions are not symmetric: at boot there is
still a choice about whether to continue, whereas at shutdown there is not — the
process is going away either way, and other plugins still need to flush state.

## Decision

### Start-side hooks: `bootstrap`, `onInit`, `onStart`

Log the failure with its stack trace, disable the plugin, and **transitively
disable every plugin that declared a hard dependency on it** — they cannot
function without it. Booting continues.

```
[ERROR] MyPlugin failed onInit
        java.lang.IllegalStateException: ...
[WARN]  Disabling MyPlugin
[WARN]  Disabling DependsOnMy (requires MyPlugin)
[INFO]  Enabled 7/9 plugins
[INFO]  Server started on 0.0.0.0:25565
```

Transitive disabling is what makes this honest: without it, dependents keep
running against a plugin that never initialised and fail later with a confusing
`NullPointerException` instead of a message naming the real cause.

**The cascade takes effect immediately.** Because each hook runs plugins in
dependency order ([ADR-0006](0006-plugin-lifecycle-hooks.md)), a dependent's turn
has not come yet when its dependency fails within that hook. A disabled dependent
therefore never enters the current hook, or any later one.

### What a disabled plugin holds

What needs releasing depends only on how far the phase engine got — there is no
special case to remember:

| Disabled during | Plugin instance | Release |
|---|---|---|
| `bootstrap` | does not exist yet (construction happens after `init()`) | close classloader |
| `onInit` | constructed, never entered a start hook | cancel scope → detach event node → close classloader |
| `onStart`, or later at runtime | constructed, entered at least one start hook | `onStop` best-effort, then cancel scope → detach event node → close classloader |

**`onStop` runs only for a plugin that entered at least one start-side hook.** A
plugin disabled before it ever started has nothing to stop, and calling `onStop`
on it would mean authors could not assume `onStop` implies a prior `onInit`.
Resources are always released either way.

### Stop hook: `onStop`

Always log and continue. Every remaining plugin still gets its `onStop`. Failures
are accumulated via `addSuppressed` and reported once at the end. Shutdown is
never abortable — a plugin failing to stop must not prevent others from persisting
state.

```
[ERROR] MyPlugin failed onStop
[INFO]  Stopping OtherPlugin...
[INFO]  Stopping ThirdPlugin...
[WARN]  Shutdown completed with 1 error
```

## Consequences

- A partially-enabled server can start. For a deployment where that is worse than
  no server, the operator's remedy is monitoring the `Enabled N/M plugins` line;
  no fail-fast switch is provided in v1.
- Disabling dependents needs the hard-dependency edges at runtime, not just at
  boot, so the resolved graph is retained after startup.
- `onStop` may run for a plugin whose dependency already failed, so stop hooks
  must be written defensively — mistra cannot guarantee a plugin's collaborators
  are intact.
