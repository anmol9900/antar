package com.kaaldhwani.antar.model

import android.system.Os
import com.kaaldhwani.antar.engine.NativeEngine
import com.kaaldhwani.antar.models.MadeFile
import com.kaaldhwani.antar.models.ModelProfile
import com.kaaldhwani.antar.models.SetupStage
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * One model's folder, inside the app's private storage: fast direct reads need that, and shared storage is slower.
 */
class ModelStore(
    val profile: ModelProfile,
    root: File,
    openPicked: (String) -> InputStream = { throw IOException(it) }
) {
    val dir = File(root, profile.id)
    val downloader = Downloader(profile.source.baseUrl, dir, openPicked = openPicked)

    private val slimMark = File(dir, ".slim")
    private val slimDoneMark = File(dir, ".slim-done")
    private val checkedMark = File(dir, ".checked")

    val downloaded get() = profile.files.all(downloader::isDone) &&
        profile.source.texts.keys.all { File(dir, it).length() > 0 }

    fun writeTexts() {
        dir.mkdirs()
        profile.source.texts.forEach { (name, text) -> File(dir, name).writeText(text) }
    }

    /** Gives back all the storage the model takes. */
    fun delete() {
        if (!dir.deleteRecursively()) throw IOException("Some of the model's files could not be deleted.")
    }

    /** The files the phone still has to make, in order. */
    val toMake get() = profile.madeFiles.filter { File(dir, it.name).length() == 0L }

    /** The finer experts, if their file is there whole. */
    val finerMade get() = profile.finer?.let { File(dir, it.name).length() == it.bytes } == true

    /** Storage that the finer experts take, also when making them was broken off. */
    val finerBytes get() = profile.finer?.let(::bytesMade) ?: 0L

    /** They can be made again from the originals. */
    fun deleteFiner() {
        val f = profile.finer ?: return
        listOf(File(dir, f.name), File(dir, "${f.name}.tmp")).forEach { it.delete() }
    }

    /** The biggest file the phone made: slimming never empties it, so it is a fair test of the storage. */
    val speedTestFile get() = profile.madeFiles.map { it.name }.ifEmpty { profile.files.map { it.name } }
        .map { File(dir, it) }.filter { it.length() > 0 }.maxByOrNull { it.length() }

    /** Written before the first byte is emptied, so an interrupted run also counts as slimmed. */
    val slimmed get() = slimMark.exists()

    /** The model answered the self-check question correctly on this phone. */
    var checked: Boolean
        get() = checkedMark.exists()
        set(value) {
            if (value) checkedMark.createNewFile() else checkedMark.delete()
        }

    val ready get() = downloaded && toMake.isEmpty() && checked

    val nextStage get() = if (!downloaded) SetupStage.DOWNLOAD else toMake.firstOrNull()?.stage ?: SetupStage.CHECK

    /** Storage in use, not file length: emptied parts take no room. */
    fun usedBytes() = dir.listFiles().orEmpty().sumOf(::allocated)

    /** How far a file has come that the engine is making. It writes to a .tmp file first. */
    fun bytesMade(file: MadeFile) = maxOf(allocated(File(dir, file.name)), allocated(File(dir, "${file.name}.tmp")))

    fun bytesStillNeeded(): Long {
        val left = profile.downloadBytes - downloader.bytesPresent(profile.files) + toMake.sumOf { it.bytes }
        return if (left == 0L) 0 else left + SPARE_BYTES
    }

    /** Bytes [slim] would free. */
    fun slimmableBytes(): Long =
        if (slimDoneMark.exists()) 0 else plan().sumOf { (_, holes) -> holes.sumOf { it.length } }

    fun slim(onProgress: (Int, Int) -> Unit) {
        check(ready) { "The model must have passed its self-check first" }
        val plan = plan()
        slimMark.createNewFile()
        plan.forEachIndexed { i, (file, holes) ->
            onProgress(i, plan.size)
            val rc = NativeEngine.punch(
                file.path,
                holes.map { it.offset }.toLongArray(),
                holes.map { it.length }.toLongArray()
            )
            if (rc != 0) throw IOException("Freeing space in ${file.name} failed (${-rc})")
        }
        slimDoneMark.createNewFile()
    }

    private fun plan(): List<Pair<File, List<Hole>>> {
        val isUnread = profile.isUnread ?: return emptyList()
        return profile.files.filter { it.name.endsWith(".safetensors") }.map { File(dir, it.name) }
            .map { it to SlimPlan.holes(it.length(), Safetensors.spans(it), isUnread) }
            .filter { it.second.isNotEmpty() }
    }

    private fun allocated(f: File) = try {
        Os.stat(f.path).st_blocks * BLOCK
    } catch (_: Exception) {
        0L
    }

    companion object {
        const val SPARE_BYTES = 2_000_000_000L
        private const val BLOCK = 512L
    }
}
