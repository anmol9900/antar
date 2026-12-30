package com.kaaldhwani.antar

import com.kaaldhwani.antar.engine.Engine
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One part of the About page: a heading, and names with their values. */
data class AboutPart(val title: String, val facts: List<Pair<String, String>>)

/** The About page, and the line that leads to it. */
data class AboutState(val line: String = "", val parts: List<AboutPart> = emptyList())

/** The app's own versions. */
data class AppFacts(
    val version: String,
    val number: Long,
    /** The day this version was made, and when it came onto this phone. */
    val made: String,
    val installed: String,
    val id: String
)

/** What the phone runs Antar on. */
data class SystemFacts(
    val phone: String,
    val chip: String,
    val android: String,
    val build: String,
    val securityUpdate: String,
    /** The Linux kernel under Android: its release, and how and when it was built. */
    val kernel: String,
    val kernelBuilt: String,
    /** The graphics chip, its Vulkan version, its driver's version, then lines in the driver's own words; or none. */
    val graphics: List<String> = emptyList()
)

/** Which app, engines, kernel and profiles these are. */
object About {
    private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun of(
        app: AppFacts,
        /** The engine that chats use. */
        inUse: Engine,
        system: SystemFacts,
        /** The model and the profiles it runs with. */
        running: List<Pair<String, String>>
    ) = AboutState(
        "Version ${app.version}. ${inUse.build.name}. Kernel ${system.kernel.substringBefore('-')}.",
        parts(app, inUse, system, running)
    )

    private fun parts(app: AppFacts, inUse: Engine, system: SystemFacts, running: List<Pair<String, String>>) = listOf(
        AboutPart(
            "Antar ${app.version}",
            listOf(
                "Build" to "${app.number}",
                "Made" to app.made,
                "Installed" to app.installed,
                "Name for Android" to app.id
            )
        )
    ) + Engine.entries.map { engine(it, it == inUse) } + listOf(phone(system), AboutPart("Running now", running))

    private fun engine(e: Engine, inUse: Boolean) = e.build.run {
        AboutPart(
            name,
            listOf(
                "Runs" to if (inUse) "Your chats" else "When you choose it, and in the full test",
                "Build" to code,
                "Built" to LocalDate.parse("$day", DateTimeFormatter.BASIC_ISO_DATE).format(DAY),
                "Based on" to "TensorFold $base for Android, commit $commit",
                "GPU kernels" to "$kernels, for Vulkan",
                "File" to "${e.file}, $fingerprint"
            )
        )
    }

    /** Qualcomm's driver gives its build, its date and its compiler's version on lines of their own. */
    private fun SystemFacts.driver() = graphics.drop(3).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(". ")

    private fun phone(s: SystemFacts) = AboutPart(
        "This phone",
        listOf(
            "Phone" to "${s.phone}, ${s.chip}",
            "Android" to s.android,
            "Android build" to s.build,
            "Security update" to s.securityUpdate,
            "Kernel" to s.kernel,
            "Kernel built" to s.kernelBuilt
        ) + listOf("Graphics chip", "Vulkan", "Graphics driver", "Driver says").zip(s.graphics.take(3) + s.driver())
            .filter { it.second.isNotBlank() }
    )
}
