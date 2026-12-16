/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logger

import co.touchlab.kermit.Severity
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileLoggerTest {
    @Test
    fun shutdownPreservesLastEntryAndToleratesLoggingFromOtherHooks() {
        val directory = Files.createTempDirectory("file-logger-").toFile()
        try {
            val log = File(directory, "output.log")
            val console = File(directory, "console.log")
            val classpath = generateSequence(javaClass.classLoader) { it.parent }
                .filterIsInstance<URLClassLoader>().flatMap { it.urLs.asSequence() }
                .map { File(it.toURI()).path }.toList() + System.getProperty("java.class.path").split(File.pathSeparator)
            val process = ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path,
                "-cp", classpath.distinct().joinToString(File.pathSeparator),
                FileLoggerShutdownProbe::class.java.name, log.path
            ).redirectErrorStream(true).redirectOutput(console).start()
            try {
                assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Logger prevented JVM exit")
                val output = console.readText()
                assertEquals(0, process.exitValue(), output)
                assertTrue(log.readText().contains("last entry"))
                assertFalse(output.contains("Stream closed"), output)
            } finally {
                if (process.isAlive) process.destroyForcibly().waitFor()
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}

object FileLoggerShutdownProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        val file = File(args.single())
        val logger = FileLogger(file)
        // JVM hooks run concurrently. Wait until the buffered entry reaches disk before logging again.
        Runtime.getRuntime().addShutdownHook(Thread {
            while (file.length() == 0L) Thread.sleep(10)
            logger.log(Severity.Warn, "late entry", "test", null)
        })
        logger.log(Severity.Warn, "last entry", "test", null)
    }
}
