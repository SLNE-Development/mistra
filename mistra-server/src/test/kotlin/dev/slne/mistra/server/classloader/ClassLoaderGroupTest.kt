package dev.slne.mistra.server.classloader

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.group.ClassLoaderAccess
import dev.slne.mistra.server.classloader.group.LockingClassLoaderGroup
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup
import dev.slne.mistra.server.classloader.group.SimpleListClassLoaderGroup
import dev.slne.mistra.server.graph.TestMeta
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A loader that "contains" a fixed set of class names. */
private class FakeLoader(
    override val meta: PluginMeta,
    private val owned: Map<String, Class<*>>,
) : ConfiguredPluginClassLoader {
    override var group: PluginClassLoaderGroup? = null
    var lastCheckGroup: Boolean? = null

    override fun loadClass(name: String, resolve: Boolean, checkGroup: Boolean, checkLibraries: Boolean): Class<*> {
        lastCheckGroup = checkGroup
        if (checkGroup) {
            group?.getClassByName(name, resolve, this)?.let { return it }
        }
        return owned[name] ?: throw ClassNotFoundException(name)
    }
}

class ClassLoaderGroupTest {

    @Test
    fun `finds a class held by a peer`() {
        val alpha = FakeLoader(TestMeta("Alpha"), mapOf("x.A" to String::class.java))
        val beta = FakeLoader(TestMeta("Beta"), emptyMap())
        val group = SimpleListClassLoaderGroup(mutableListOf(alpha), ClassLoaderAccess.ALL)

        assertSame(String::class.java, group.getClassByName("x.A", false, beta))
    }

    @Test
    fun `returns null when no peer has the class`() {
        val alpha = FakeLoader(TestMeta("Alpha"), emptyMap())
        val beta = FakeLoader(TestMeta("Beta"), emptyMap())
        val group = SimpleListClassLoaderGroup(mutableListOf(alpha), ClassLoaderAccess.ALL)

        assertNull(group.getClassByName("x.Missing", false, beta))
    }

    @Test
    fun `delegation into a peer always passes checkGroup false`() {
        val alpha = FakeLoader(TestMeta("Alpha"), emptyMap())
        val beta = FakeLoader(TestMeta("Beta"), emptyMap())
        val group = SimpleListClassLoaderGroup(mutableListOf(alpha), ClassLoaderAccess.ALL)

        group.getClassByName("x.Missing", false, beta)

        assertEquals(false, alpha.lastCheckGroup, "one-hop cap: this is what makes cycles safe")
    }

    @Test
    fun `mutually grouped loaders do not recurse forever`() {
        val alpha = FakeLoader(TestMeta("Alpha"), emptyMap())
        val beta = FakeLoader(TestMeta("Beta"), emptyMap())
        val groupA = SimpleListClassLoaderGroup(mutableListOf(beta), ClassLoaderAccess.ALL)
        val groupB = SimpleListClassLoaderGroup(mutableListOf(alpha), ClassLoaderAccess.ALL)
        alpha.group = groupA
        beta.group = groupB

        // Would StackOverflowError if checkGroup were propagated as true.
        assertNull(alpha.loadClassOrNull("x.Missing"))
    }

    private fun ConfiguredPluginClassLoader.loadClassOrNull(name: String): Class<*>? =
        try { loadClass(name, false, true, true) } catch (_: ClassNotFoundException) { null }

    @Test
    fun `locking group actually serialises lookups for the same name`() {
        val concurrentEntries = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)
        val workerFailure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val requester = FakeLoader(TestMeta("Requester"), emptyMap())

        // No assertions in here: a throw on a pool thread would just kill that
        // thread silently. Record what happened instead, and assert on the main
        // thread once every worker has finished.
        val trackingDelegate = object : PluginClassLoaderGroup {
            override val access = ClassLoaderAccess.ALL
            override fun getClassByName(name: String, resolve: Boolean, requester: ConfiguredPluginClassLoader): Class<*>? {
                val entered = concurrentEntries.incrementAndGet()
                maxObservedConcurrency.updateAndGet { current -> maxOf(current, entered) }
                Thread.sleep(2)
                concurrentEntries.decrementAndGet()
                return null
            }
            override fun add(loader: ConfiguredPluginClassLoader) {}
            override fun remove(loader: ConfiguredPluginClassLoader) {}
        }

        val locking = LockingClassLoaderGroup(trackingDelegate)
        val threadCount = 8
        val iterationsPerThread = 20
        val pool = Executors.newFixedThreadPool(threadCount)
        val ready = CountDownLatch(threadCount)
        val go = CountDownLatch(1)
        val done = CountDownLatch(threadCount)

        repeat(threadCount) {
            pool.submit {
                try {
                    ready.countDown()
                    go.await()
                    repeat(iterationsPerThread) {
                        locking.getClassByName("x.Shared", false, requester)
                    }
                } catch (t: Throwable) {
                    workerFailure.compareAndSet(null, t)
                } finally {
                    done.countDown()
                }
            }
        }

        ready.await()
        go.countDown()
        val finishedInTime = done.await(30, TimeUnit.SECONDS)
        pool.shutdown()

        workerFailure.get()?.let { throw AssertionError("a worker thread threw unexpectedly", it) }
        assertTrue(finishedInTime, "worker threads did not finish in time")
        assertTrue(
            maxObservedConcurrency.get() <= 1,
            "expected at most 1 concurrent lookup for the same class name, observed ${maxObservedConcurrency.get()}",
        )
    }

    @Test
    fun `re-registering a loader does not accumulate groups`() {
        val storage = MistraClassLoaderStorage()
        val loader = FakeLoader(TestMeta("Gamma"), emptyMap())

        val baseline = storage.groupCount()
        storage.registerAccessBackedGroup(loader, ClassLoaderAccess.ALL)
        val afterFirst = storage.groupCount()
        assertEquals(baseline + 1, afterFirst, "first registration should add exactly one group")

        // Simulates Task 8's per-phase refreshGroup calling this again for the same loader.
        storage.registerAccessBackedGroup(loader, ClassLoaderAccess.ALL)
        val afterSecond = storage.groupCount()
        assertEquals(afterFirst, afterSecond, "re-registration must retire the old group, not leak it")
        assertFalse(afterSecond > afterFirst, "group count must not grow on re-registration")

        storage.unregister(loader)
        assertEquals(baseline, storage.groupCount(), "unregister should return the count to baseline")
    }
}
