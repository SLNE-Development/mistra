# ADR-0007: Two separate dependency graphs

- Status: Accepted
- Date: 2026-09-10

## Context

"Who may see whose classes" and "who runs first" are different questions. A plugin
may need another to load before it without needing its classes, and may need its
classes without caring about order. Paper models these as two graphs; conflating
them would force one to be wrong.

## Decision

Two graphs, built from the same `dependencies` block.

**Visibility graph** — feeds the classloader groups of
[ADR-0004](0004-classloader-architecture.md). Contains an edge for every
dependency with `join-classpath: true`. Queried by reachability
(`isTransitiveDependency`), folding in `provides` aliases. Built **once per
phase**, since `dependencies.bootstrap` and `dependencies.plugin` may differ.

**Load-order graph** — feeds the phase engine. Contains an edge for every
`load: before` / `load: after` declaration, every hard-required dependency, and
every `provides` alias (so anything requiring an alias runs after its real
provider). Sorted with Kahn's algorithm.

Like the visibility graph, it is built **once per phase**: the `bootstrap` hook is
ordered by `dependencies.bootstrap`, and the three plugin hooks (`onInit`,
`onStart`, `onStop`) are ordered by `dependencies.plugin`. A plugin may therefore
legitimately need to bootstrap before X but run after X, and both orderings are
honoured.

**Cycles.** On a cycle, enumerate the simple cycles (Johnson's algorithm), remove
**one** edge per enumerated cycle, and retry the sort once. The edge removed from
a cycle is chosen deterministically:

1. Prefer an edge contributed **only** by a `load:` hint over one implied by a
   hard-required dependency. A `load:` hint is a preference; a required dependency
   is a correctness constraint, and discarding it silently would be worse.
2. Among candidates of equal provenance, remove the edge whose `(from, to)` name
   pair sorts last.

Removing one edge per cycle — rather than every edge participating in any cycle —
keeps the discarded constraint set minimal, but means overlapping cycles can
survive the first pass. If the retry still cycles, that is **fatal**: the server
refuses to start, logging every cycle with each involved plugin's declared
dependencies. Every removed edge is logged as a warning naming both plugins, so a
silently-dropped ordering is still visible in the log.

**Unresolved dependencies.** A missing **required** dependency drops that plugin
and reports every missing name at once, not just the first; the rest of the server
loads normally. A missing **soft** dependency, or a `load-before` target that is
not present, is ignored silently — its edge is simply not added.

**Discovery order.** Jars in the plugins directory are processed in **sorted
filename order**, not filesystem enumeration order, which is not guaranteed
deterministic across platforms. Everything below that says "first" depends on
this.

**Duplicates and aliases.** A duplicate plugin name is an error; the later one is
dropped. An ambiguous `provides` alias claimed by two plugins resolves first-wins,
with a warning.

## Consequences

- `join-classpath: false` gives "load before me but stay invisible", and a
  `load`-less dependency gives "I need your classes, I don't care when you run".
  Neither is expressible with a single graph.
- Two graphs to keep consistent, and the visibility graph is built twice. Accepted:
  they answer genuinely different questions, and fusing them would silently make
  one of the two knobs a lie.
