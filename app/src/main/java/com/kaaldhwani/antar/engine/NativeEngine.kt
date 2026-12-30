package com.kaaldhwani.antar.engine

/** Called on the engine thread with the whole reply so far, as UTF-8. */
interface TextSink {
    fun onText(utf8: ByteArray)
}

interface BuildProgress {
    /** Returns false to cancel. */
    fun onProgress(done: Int, total: Int): Boolean
}

/** What the app needs from the engine, so tests can stand in for it. */
interface EngineApi {
    /** Uses the engine in this library from now on. Unload the one before first. False: this phone can't open it. */
    fun choose(file: String): Boolean

    fun setEnv(name: String, value: String?)

    fun generate(modelDir: String, messagesJson: ByteArray, sink: TextSink): Int

    fun stop()

    /** A reply that is still thinking goes on to its answer. */
    fun answerNow()

    fun unload()

    /** While on, the engine stands still between two words and keeps everything as it is. */
    fun standStill(on: Boolean)

    /** Whether it stands still now. */
    fun standing(): Boolean

    /** Writes what the engine remembers of the chat. 0: written. 1: nothing to write. 2: [check] failed. 3: no file. */
    fun save(path: String, check: Boolean): Int

    /** Loads the model, and the chat in the file [state], before the question comes. 0 when it is loaded. */
    fun prepare(modelDir: String, state: String): Int
}

object NativeEngine : EngineApi {
    init {
        System.loadLibrary("antar")
        choose(Engine.E3.file)
    }

    external override fun choose(file: String): Boolean

    /** True on the emulator, where a canned reply replaces the model. */
    external fun isStandIn(): Boolean

    external override fun setEnv(name: String, value: String?)

    /** Sends the engine's stderr to a pipe; returns the reading end's file descriptor. */
    external fun captureStderr(): Int

    /** 0: done. -2: the graphics driver refused. 1: another error, whose name was the last text sent. */
    external override fun generate(modelDir: String, messagesJson: ByteArray, sink: TextSink): Int

    external override fun stop()

    external override fun answerNow()

    external override fun unload()

    external override fun standStill(on: Boolean)

    external override fun standing(): Boolean

    external override fun save(path: String, check: Boolean): Int

    external override fun prepare(modelDir: String, state: String): Int

    external fun buildDraftHead(
        gateUpPath: String,
        gateUpOffset: Long,
        downPath: String,
        downOffset: Long,
        source: String,
        out: String,
        progress: BuildProgress
    ): Int

    /** Gives ranges of a file back to storage. The file keeps its length. Returns 0 or -errno. */
    external fun punch(path: String, offsets: LongArray, lengths: LongArray): Int

    /** Storage speed for random reads of [block] bytes, in MB a second, or -errno. */
    external fun readSpeed(path: String, threads: Int, block: Int, total: Long): Long

    /**
     * Writes one of the model's matrices with the add-on worked in. [where]: the offsets of the matrix, the add-on's
     * A and B, and the output. [shape]: rows, columns, rank, and 1 for f32. Adds to [stats]. Returns 0 or -errno.
     */
    external fun mergeAddOn(
        base: String,
        addOn: String,
        out: String,
        where: LongArray,
        shape: IntArray,
        scale: Float,
        stats: DoubleArray
    ): Int

    /** Four lines: the graphics chip, its Vulkan version, its driver's version, and the driver's own words. */
    external fun graphics(): String?
}
