package com.kaaldhwani.antar.models

import com.kaaldhwani.antar.engine.EngineProfile
import com.kaaldhwani.antar.engine.Idea
import com.kaaldhwani.antar.engine.Profiles
import com.kaaldhwani.antar.engine.TestPart
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.model.ModelFile
import java.io.File

enum class SetupStage(val label: String) {
    DOWNLOAD("Download the model"),
    DRAFT("Make the draft head"),
    PACK("Pack the experts for speed"),
    CHECK("Ask it a test question")
}

/**
 * A file the phone makes itself after the download. [build] gets the model's folder and reports (done, total); it
 * stops when that returns false. Without [build], the engine makes the file when it first opens the model.
 */
class MadeFile(
    val name: String,
    val bytes: Long,
    val stage: SetupStage,
    val build: ((File, (Int, Int) -> Boolean) -> Unit)? = null
)

/**
 * What a mixture-of-experts model needs to be read ahead on the NPU. The engine first has the NPU do a sum whose answer
 * it knows, and reads on the graphics chip if that comes out wrong.
 */
class NpuNeeds(val memoryMb: Int) {
    /** Tried by the speed test on a phone whose app has the NPU part. */
    val idea = Idea("Read prompts on the NPU", sameText = false) { it.copy(npu = true) }
}

/**
 * How long a model may think before it answers. [word] is the model's own word for it; [tokens] above what a chat
 * holds stands for all the room there is.
 */
data class ThinkLevel(val id: String, val name: String, val tokens: Int, val about: String, val word: String = id)

/** How a model chooses its words. Without [settings] it always takes the most likely one. */
data class AnswerStyle(val id: String, val name: String, val about: String, val settings: Map<String, String>)

/** What was decided for this run, from which a model profile writes the engine's settings. */
class RunPlan(
    val cacheMb: Int,
    val tuning: Tuning,
    val npu: Boolean,
    val slimmed: Boolean,
    /** A merged add-on to load in place of the weights it changes. */
    val addOn: String? = null
)

/** Where a model comes from and what it is called: all that differs between two models of the same kind. */
class Source(
    /** Also the name of its folder: never change it once people have downloaded the model. */
    val id: String,
    val name: String,
    /** Where [files] come from, pinned to one revision. */
    val baseUrl: String,
    val files: List<ModelFile>,
    /** Its page on the internet; null for a model that was copied from this phone. */
    val page: String? = null,
    val licence: String = "",
    val about: String = "",
    /** Small files that are written as they stand here. */
    val texts: Map<String, String> = emptyMap(),
    /** The person added it; it is not one that Antar comes with. */
    val added: Boolean = false,
    /** The name of the model whose settings an added one shares, or null when it runs on basic settings. */
    val settingsOf: String? = null
)

/**
 * Everything the app knows about one model. To add a model that Antar comes with, write a [Source] and list it in
 * [Models]; nothing else in the app names a model. The phone's side (free memory, chip, heat) is in
 * engine/EngineProfile.kt.
 *
 * The engine must know the model's architecture. It opens Qwen4-35B-A3B, Llama-style small models, LFM3, MiniCPM5
 * and Inkling 2, and picks by the folder's config.json. It was built around Qwen 4: with the others it only writes
 * replies, which is what [keepsChats], [reports] and [tools] are about.
 */
class ModelProfile(
    val source: Source,
    /** What it is called in a sentence, such as "Qwen". */
    val shortName: String = source.name,
    val madeFiles: List<MadeFile> = emptyList(),
    /** The experts in a finer form, which the engine makes only when the person chooses them. */
    val finer: MadeFile? = null,
    /** Memory the model always takes, without its expert cache. */
    val fixedMb: Int,
    /** The smallest useful expert cache; 0 for a model that sits in memory whole. */
    val minCacheMb: Int = 0,
    val tuning: Tuning = Tuning(),
    /** [tuning] as it was measured to be best on the Galaxy S26 Ultra; null where nothing was measured. */
    val s26Ultra: Tuning? = null,
    /** What the speed test tries. */
    val tests: List<TestPart> = emptyList(),
    /** Switches guessing the next word off, to see what it brings. Empty for a model that doesn't guess. */
    val withoutGuessing: Map<String, String> = emptyMap(),
    val npu: NpuNeeds? = null,
    /** Settings that make the engine log where its time goes while it reads. They cost no time. */
    val measuring: Map<String, String> = emptyMap(),
    /** Tensors the engine never reads once setup is done, so their storage can be given back. */
    val isUnread: ((String) -> Boolean)? = null,
    /** Engine settings an uploaded profile may change, and the values it may give them. */
    val adjustable: Map<String, Regex> = emptyMap(),
    /** The full name of the tensor an add-on means by a short one, or null when it may not be changed. */
    val addOnTarget: ((String) -> String?)? = null,
    /** From short to long. Empty for a model that can't think. */
    val thinking: List<ThinkLevel> = emptyList(),
    /** The chat lengths, in tokens, that the person may choose from; the first is the usual one. */
    val contexts: List<Int> = emptyList(),
    /** The first one is the usual one. */
    val styles: List<AnswerStyle> = emptyList(),
    /** The engine can load it before the question comes, and keep what it has read of a chat as a file. */
    val keepsChats: Boolean = false,
    /** The engine logs how far it has read, and what each step of writing waited for. */
    val reports: Boolean = false,
    /** It can use Antar's tools: the internet and GitHub projects. */
    val tools: Boolean = false,
    /** The engine's settings with a level of thinking added. */
    val thinkSettings: (ThinkLevel, Map<String, String>) -> Map<String, String> = { _, env -> env },
    val engineSettings: (RunPlan) -> Map<String, String>
) {
    val id get() = source.id
    val name get() = source.name
    val files get() = source.files

    /** The built-in settings for a phone, by Android's name for it. */
    fun tuningOn(phone: String) = s26Ultra?.takeIf { Profiles.isS26Ultra(phone) } ?: tuning

    fun level(id: String?) = thinking.find { it.id == id }

    fun style(id: String?) = styles.find { it.id == id } ?: styles.firstOrNull()

    /** The profile for one reply that thinks as [level] says, or not at all, and picks its words by [style]. */
    fun ways(p: EngineProfile, level: ThinkLevel?, style: AnswerStyle?) = ways(p, level, style?.settings.orEmpty())

    /** The same with [drawing], the engine's own settings for how the next word is drawn. */
    fun ways(p: EngineProfile, level: ThinkLevel?, drawing: Map<String, String>) = p.copy(
        env = (if (level == null) p.env else thinkSettings(level, p.env)) + drawing,
        firstWords = level?.id.orEmpty()
    )

    val downloadBytes = files.sumOf { it.size }
    val stages = listOf(SetupStage.DOWNLOAD) + madeFiles.map { it.stage } + SetupStage.CHECK
}

/** The models Antar comes with. The first one is the one it was built for. */
object Models {
    val listed = listOf(qwen4, miniCpm15, inklingMini, miniCpm2, lfm3)
}
