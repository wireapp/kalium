/*
 * Wire
 * Copyright (C) 2024 Wire Swiss GmbH
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see http://www.gnu.org/licenses/.
 */

import org.gradle.api.DefaultTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option
import org.gradle.kotlin.dsl.support.get
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

/**
 * This task will run only the tests for affected modules and dependants when affected-module
 * information is available in [AFFECTED_MODULES_FILE].
 *
 * You can define your own task by manually.
 * Or you can add it to the [TestTaskConfiguration] enum, and it will be added automatically
 *
 */
open class OnlyAffectedTestTask : DefaultTask() {

    @Input
    lateinit var configuration: TestTaskConfiguration

    @Input
    var ignoredModules: List<String> = emptyList()

    @Input
    @set:Option(option = "list-only", description = "Write selected task paths without starting a nested build.")
    var listOnly: Boolean = false

    @Input
    @set:Option(option = "all-modules", description = "Select all eligible modules, even when no changes are detected.")
    var allModules: Boolean = false

    @Input
    @set:Option(option = "ios-shard", description = "Select one iOS CI group: logic, data, receiving, or extensions.")
    var iosShard: String = ""

    init {
        group = "verification"
        description = "Runs tests for affected modules when available, otherwise runs all tests."
        setDependsOn(mutableListOf("dag-command"))
    }

    @TaskAction
    fun runOnlyAffectedConnectedTest() {
        require(iosShard in setOf("", "logic", "data", "receiving", "extensions")) { "Unknown iOS shard: $iosShard" }
        require(iosShard.isEmpty() || configuration == TestTaskConfiguration.IOS_TEST_TASK) {
            "--ios-shard is only supported by iOSOnlyAffectedTest"
        }
        val affectedModules = readAffectedModules()
        val missingAffectedModulesData = affectedModules == null
        val runAllTests = allModules || hasToRunAllTests() || missingAffectedModulesData

        if (!runAllTests && affectedModules.orEmpty().isEmpty()) {
            writeSelectedTasks(emptyList())
            println("\uD83E\uDD8B It is not necessary to run any test, ending here to free up some resources.")
            return
        }

        executeTask(
            affectedModules = affectedModules.orEmpty(),
            runAllTests = runAllTests,
            missingAffectedModulesData = missingAffectedModulesData
        )
    }

    private fun executeTask(affectedModules: Set<String>, runAllTests: Boolean, missingAffectedModulesData: Boolean) {
        val tasksName = mutableListOf<String>()
        project.subprojects
            .filter { (runAllTests || affectedModules.contains(it.path)) && !ignoredModules.contains(it.path) }
            .filter { belongsToIosShard(it.path) }
            .filter { childProject ->
                if (configuration != TestTaskConfiguration.IOS_TEST_TASK) return@filter true
                val kotlin = childProject.extensions.findByType(KotlinMultiplatformExtension::class.java) ?: return@filter true
                val target = kotlin.targets.findByName("iosSimulatorArm64") as? KotlinNativeTarget ?: return@filter false
                // KMP registers test tasks even when their compilation has no sources.
                target.compilations.getByName("test").allKotlinSourceSets.any { it.kotlin.files.isNotEmpty() }
            }
            .forEach { childProject ->
                val targetTaskName = childProject.tasks.names.firstOrNull { it.equals(configuration.testTarget, true) }
                targetTaskName?.let { taskName ->
                    println("Adding task: ${childProject.path}:$taskName")
                    tasksName.add("${childProject.path}:$taskName")
                }
            }

        if (missingAffectedModulesData) {
            println("\uD83D\uDD27 Running all tests because affected-modules data is unavailable.")
        }
        writeSelectedTasks(tasksName)
        if (tasksName.isEmpty()) {
            println("\uD83E\uDD8B No matching test tasks found for the selected modules.")
            return
        }

        if (!listOnly) runTargetTasks(tasksName)
    }

    private fun belongsToIosShard(modulePath: String): Boolean = when (iosShard) {
        "" -> true
        "logic" -> modulePath == ":logic"
        "data" -> modulePath in IOS_DATA_MODULES
        "receiving" -> modulePath == IOS_RECEIVING_MODULE
        // New modules belong here automatically, so adding a module cannot silently remove test coverage.
        "extensions" -> modulePath != ":logic" && modulePath !in IOS_DATA_MODULES && modulePath != IOS_RECEIVING_MODULE
        else -> error("Unknown iOS shard: $iosShard")
    }

    private fun writeSelectedTasks(tasksName: List<String>) {
        val outputFile = project.layout.buildDirectory.file("affected-tests/$name.txt").get().asFile
        outputFile.parentFile.mkdirs()
        outputFile.writeText(tasksName.joinToString(separator = "\n", postfix = if (tasksName.isEmpty()) "" else "\n"))
        println("Selected test tasks: $outputFile")
    }

    private fun readAffectedModules(): Set<String>? {
        val affectedModulesFile = project.layout.buildDirectory.file(AFFECTED_MODULES_FILE).get().asFile
        if (!affectedModulesFile.exists()) {
            println("\uD83D\uDD27 Missing '$AFFECTED_MODULES_FILE', falling back to all modules.")
            return null
        }

        return affectedModulesFile.readText()
            .trim()
            .removeSurrounding("[", "]")
            .split(",")
            .map { it.trim().removeSurrounding("\"") }
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun runTargetTasks(targetTasks: List<String>) {
        println("\uD83D\uDD27 Running ${targetTasks.size} test tasks in a single Gradle invocation.")
        val execOperations = services.get<ExecOperations>()
        execOperations.exec {
            val gradleArgs = buildList {
                add("-Dorg.gradle.logging.level=lifecycle")
                add("--console=plain")
                if (configuration == TestTaskConfiguration.ANDROID_INSTRUMENTED_TEST_TASK) {
                    // The child build must keep the caller's CI memory and compiler limits.
                    add("--max-workers=${minOf(2, project.gradle.startParameter.maxWorkerCount)}")
                    project.gradle.startParameter.systemPropertiesArgs["org.gradle.jvmargs"]?.let {
                        add("-Dorg.gradle.jvmargs=$it")
                    }
                    project.providers.gradleProperty("kotlin.compiler.execution.strategy").orNull?.let {
                        add("-Pkotlin.compiler.execution.strategy=$it")
                    }
                }
                addAll(targetTasks)
            }
            args(gradleArgs)
            executable(if (System.getProperty("os.name").lowercase().contains("windows")) "gradlew.bat" else "./gradlew")
        }
    }

    /**
     * Check if we have to run all tests by looking at root-level build files [globalBuildSettingsFiles].
     */
    private fun hasToRunAllTests(): Boolean {
        val globalBuildSettingsFiles = listOf(
            "gradle/libs.versions.toml",
            "build.gradle.kts",
            "gradle.properties",
            "settings.gradle.kts",
        ) + if (configuration == TestTaskConfiguration.IOS_TEST_TASK) {
            listOf(".github/workflows/gradle-ios-tests.yml", "scripts/boot-ios-simulator.py", "scripts/ios", "nse/scripts")
        } else {
            emptyList()
        }

        val process = ProcessBuilder(
            listOf("git", "-C", project.rootDir.absolutePath, "diff", "--quiet", "origin/develop", "--") + globalBuildSettingsFiles
        ).redirectErrorStream(true).start()
        process.inputStream.bufferedReader().use { it.readText() }
        val anySettingsFileChanged = process.waitFor() != 0
        if (anySettingsFileChanged) {
            println("\uD83D\uDD27 Running all tests because there are changes at the root level")
        }
        return anySettingsFileChanged
    }

    /**
     * Helper enum, that allow to define configurations, that will be automatically added (if you want)
     *
     * @param taskName how the task will be named when registered
     * @param testTarget the target test task that would be wrapped in this "smart" execution
     */
    enum class TestTaskConfiguration(val taskName: String, val testTarget: String, val ignoredModules: List<String> = emptyList()) {
        ANDROID_INSTRUMENTED_TEST_TASK("connectedAndroidOnlyAffectedTest", "connectedAndroidDeviceTest", IGNORED_MODULES),
        ANDROID_UNIT_TEST_TASK("androidUnitOnlyAffectedTest", "testAndroidHostTest", IGNORED_MODULES),
        IOS_TEST_TASK("iOSOnlyAffectedTest", "iosSimulatorArm64Test", IGNORED_MODULES);
    }

    private companion object {
        const val IOS_RECEIVING_MODULE = ":domain:messaging:receiving"
        val IOS_DATA_MODULES = setOf(":data:persistence", ":data:network", ":core:cryptography")
        val IGNORED_MODULES = listOf(":data:protobuf", ":tools:protobuf-codegen")
        const val AFFECTED_MODULES_FILE = "dag-command/affected-modules.json"
    }
}
