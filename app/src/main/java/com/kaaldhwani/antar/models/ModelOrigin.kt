package com.kaaldhwani.antar.models

import com.kaaldhwani.antar.model.ModelFile
import com.kaaldhwani.antar.model.TensorFile
import java.io.InputStream

/** A model's folder: its files with their sizes, and a look into them. */
interface ModelFolder {
    val files: Map<String, Long>

    /** A small file, whole. */
    fun text(name: String): String

    /** The same as it comes in, for a file of which the beginning is enough. */
    fun stream(name: String): InputStream = text(name).byteInputStream()

    /** What a .safetensors file says at its beginning. */
    fun header(name: String): TensorFile
}

/** Where a model to add comes from: Hugging Face, or this phone's own storage. */
interface ModelOrigin : ModelFolder {
    val name: String

    /** Tells two models of the same name apart. */
    val place: String
    val page: String?
    val licence: String
    val baseUrl: String

    /** The file [path] of this folder, to be kept as [name]. */
    fun file(name: String, path: String): ModelFile
}

/** A model that can be added: it was looked into, and the engine can run it. */
class Candidate(val source: Source, val fit: Fit) {
    companion object {
        fun of(origin: ModelOrigin, check: FitCheck, onStep: (String) -> Unit): Candidate {
            val c = check.check(origin, onStep)
            // Small files first: a wrong address or a full phone shows in seconds, not after hours.
            val files = c.files.map { (name, path) -> origin.file(name, path) }.sortedBy { it.size }
            val source = Source(
                AddedModels.idFor(origin.name, origin.place),
                origin.name,
                origin.baseUrl,
                files,
                origin.page,
                origin.licence,
                about(c.fit),
                c.texts,
                added = true,
                settingsOf = c.fit.settingsOf
            )
            return Candidate(source, c.fit)
        }

        private fun about(f: Fit) = listOfNotNull(
            f.settingsOf?.let { "Added by you. Runs with the settings of $it, which it is built like." }
                ?: "Added by you. Antar has no profile for it, so it runs on basic settings.",
            "Kept at 4 bits to fit into memory, so it is less exact.".takeIf { f.bits == 4 }
        ).joinToString(" ")
    }
}
