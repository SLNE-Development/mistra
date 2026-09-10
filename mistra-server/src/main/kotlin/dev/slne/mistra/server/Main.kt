package dev.slne.mistra.server

import dev.slne.mistra.server.config.ConfigResolver
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val logger = LoggerFactory.getLogger("mistra")
    val config = try {
        ConfigResolver.resolve(Path.of("server.yml"), cliArgs = args)
    } catch (e: IllegalArgumentException) {
        logger.error("Invalid configuration: {}", e.message)
        exitProcess(1)
    } catch (e: Exception) {
        // A syntactically invalid server.yml surfaces as a Configurate exception,
        // not an IllegalArgumentException — still an operator-facing config
        // problem, not an unhandled crash. Include the type when the message is
        // null so the operator has something to search on.
        logger.error("Invalid configuration: {}", e.message ?: e.javaClass.name)
        exitProcess(1)
    }

    val server = MistraServer(config)

    Runtime.getRuntime().addShutdownHook(Thread({ runBlocking { server.shutdown() } }, "mistra-shutdown"))

    runBlocking {
        try {
            server.boot()
        } catch (e: Throwable) {
            logger.error("Fatal error during boot", e)
            server.shutdown()
            exitProcess(1)
        }
    }
}
