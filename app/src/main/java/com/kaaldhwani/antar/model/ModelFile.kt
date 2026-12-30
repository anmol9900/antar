package com.kaaldhwani.antar.model

/** One file of a model. [sha256] for the large files; [gitSha1] (git's blob hash) for the small ones. */
data class ModelFile(
    val name: String,
    val size: Long,
    val sha256: String? = null,
    val gitSha1: String? = null,
    val remote: String = name
)
