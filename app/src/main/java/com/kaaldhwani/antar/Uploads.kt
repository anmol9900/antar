package com.kaaldhwani.antar

import android.content.Context
import android.net.Uri
import com.kaaldhwani.antar.engine.PhoneProfile
import com.kaaldhwani.antar.engine.PhoneProfile.Companion.BUILT_IN
import com.kaaldhwani.antar.engine.Tuning
import com.kaaldhwani.antar.model.AddOnInfo
import com.kaaldhwani.antar.model.AddOnSlot
import com.kaaldhwani.antar.model.StoppedException
import com.kaaldhwani.antar.models.ModelProfile
import com.kaaldhwani.antar.models.ModelSettings
import com.kaaldhwani.antar.models.ProfileFile
import java.io.File
import java.io.IOException

/** The profiles to choose from, by name, and the one in use. */
data class ProfileChoice(val names: List<String> = listOf(BUILT_IN), val selected: String = BUILT_IN)

data class UploadState(
    val model: ProfileChoice = ProfileChoice(),
    val phone: ProfileChoice = ProfileChoice(),
    /** The model has a slot for an upgrade. */
    val upgradable: Boolean = true,
    val addOn: AddOnInfo? = null,
    val addOnBytes: Long = 0,
    /** What is going on now, or how the last change went. */
    val message: String? = null,
    val fraction: Float? = null
)

/** Named profiles of one kind, each a small file. */
class ProfileShelf<T>(private val dir: File, private val nameOf: (T) -> String, private val parse: (String) -> T) {
    /** A stored file that a newer app no longer accepts counts as absent. */
    fun all(): List<T> = dir.listFiles { f ->
        f.extension == "json"
    }.orEmpty().sortedBy { it.lastModified() }.mapNotNull {
        try {
            parse(it.readText())
        } catch (_: IOException) {
            null
        }
    }

    fun find(name: String?): T? = all().find { nameOf(it) == name }

    /** Checks and keeps a profile. One of the same name is replaced. */
    fun save(text: String): T {
        val p = parse(text)
        if (nameOf(p) == BUILT_IN) throw IOException("A profile can't be called \"$BUILT_IN\".")
        dir.mkdirs()
        val file = file(nameOf(p))
        val tmp = File(dir, "${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) throw IOException("The profile could not be saved.")
        return p
    }

    fun delete(name: String) {
        file(name).delete()
    }

    fun choice(selected: T?) = ProfileChoice(
        listOf(BUILT_IN) + all().map(nameOf),
        selected?.let(nameOf) ?: BUILT_IN
    )

    private fun file(name: String) =
        File(dir, name.map { if (it.isLetterOrDigit()) it else '-' }.joinToString("") + "-" + name.hashCode() + ".json")
}

/** The files the person uploaded: profiles for each model and for the phone, and each model's add-on. */
class Uploads(private val context: Context, private val phoneModel: String) {
    private val profiles = File(context.filesDir, "profiles")

    val phones = ProfileShelf(File(profiles, "phone"), { it.name }) { ProfileFile.phone(it, phoneModel) }

    fun models(m: ModelProfile) =
        ProfileShelf(File(profiles, "model-${m.id}"), ModelSettings::name) { ProfileFile.model(it, m, phoneModel) }

    fun slot(m: ModelProfile) = AddOnSlot(File(context.filesDir, "add-ons/${m.id}"))

    /** What the speed test found, as a profile of its own beside the uploaded ones. */
    fun saveSpeedTest(m: ModelProfile, from: ModelSettings?, tuning: Tuning): ModelSettings {
        val start = from ?: ModelSettings("", tuning, m.fixedMb, m.minCacheMb)
        return models(m).save(ProfileFile.write(start.copy(name = SPEED_TEST, tuning = tuning), m))
    }

    fun readProfile(uri: Uri): String {
        val bytes = openPicked(context, uri).use { it.readUpTo(ProfileFile.MAX_BYTES) }
        if (bytes.size > ProfileFile.MAX_BYTES) throw IOException("This file is too big to be a profile.")
        return bytes.decodeToString()
    }

    fun name(uri: Uri) = (pickedName(context, uri) ?: "Upgrade").removeSuffix(".safetensors").take(NAME_CHARS)

    /** Copies the picked file in: the engine and the merge need a real file, and the picker's one may go away. */
    fun copy(uri: Uri, to: File, keepGoing: () -> Boolean) = openPicked(context, uri).use { from ->
        to.outputStream().use { out ->
            val buf = ByteArray(1 shl 20)
            var total = 0L
            while (true) {
                val n = from.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_ADD_ON_BYTES) throw IOException("This file is too big to be an upgrade.")
                if (!keepGoing()) throw StoppedException()
                out.write(buf, 0, n)
            }
        }
    }

    companion object {
        const val SPEED_TEST = "Speed test result"
        private const val NAME_CHARS = 60
        private const val MAX_ADD_ON_BYTES = 2_000_000_000L
    }
}
