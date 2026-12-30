package com.kaaldhwani.antar.engine

/**
 * An engine as it was built. AboutTest holds this against the phone's file, so another file needs another entry,
 * and with it another build name.
 */
data class EngineBuild(
    /** Counts up with each engine that Antar gets, such as "2.0". */
    val version: String,
    /** The day it was built, such as 20261229. */
    val day: Int,
    /** The version of TensorFold's engine for Android that it grew from, and that version's commit. */
    val base: String,
    val commit: String,
    /** Programs for the graphics chip in the file. */
    val kernels: Int,
    /** The first letters of the file's SHA-256. */
    val fingerprint: String
) {
    val name get() = "Antar Engine $version"

    /** The main details in one word, as Android's kernels are named. */
    val code get() = "AE$version-tf$base-vk$kernels-$day-g$commit"
}

/** The two engines in the app. They read the same model files. The library's name is all that tells them apart. */
enum class Engine(val file: String, val build: EngineBuild) {
    /** Can answer from a thought that goes on afterwards, read a chat ahead, and hold packed experts of 3 bits. */
    E3("libantar_engine_3.so", EngineBuild("3.0", 20261230, "0.8", "8f06984", 138, "2c72b6b3")),

    /** Byte for byte the one in Antar 0.10, which passed the full test on this phone. */
    E2("libantar_engine.so", EngineBuild("2.0", 20261229, "0.8", "8f06984", 138, "47176703"));

    /** Where there is little room. */
    val short get() = "Engine ${build.version}"
}

/** What the engine's switches do while it writes, in the engine's own numbers. None of them makes an answer worse. */
enum class Switch(val bit: Int, val label: String) {
    SPIN(0x1, "Watching the graphics chip closely"),
    BIG_CORES(0x2, "Staying on the fastest cores"),
    FOUR_AHEAD(0x4, "Fetching four experts ahead"),
    LEARNS(0x8, "Learning which experts come next"),
    PARTS(0x10, "Reading each expert in four parts"),
    LIGHT_GUESS(0x20, "Guessing the next word lightly"),
    ONE_GO(0x40, "Giving each layer's work in one go");

    companion object {
        fun of(mask: Int) = entries.filter { mask and it.bit != 0 }
    }
}
