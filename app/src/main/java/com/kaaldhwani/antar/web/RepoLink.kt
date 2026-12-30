package com.kaaldhwani.antar.web

import java.io.IOException

/** A public project on GitHub, as its link names it. */
data class RepoLink(val owner: String, val repo: String, val branch: String? = null) {
    val name get() = "$owner/$repo"

    val zip get() = Address.parse(
        "https://codeload.github.com/$owner/$repo/zip/" + (branch?.let { "refs/heads/$it" } ?: "HEAD")
    )

    companion object {
        private val part = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
        private val branches = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,99}")

        /** Takes "owner/repo" or a github.com link, with a branch if it names one. */
        fun parse(text: String): RepoLink {
            val clean = text.trim().trimEnd('/', '.', ',').removeSuffix(".git")
            val path = if (clean.count { it == '/' } == 1 && "github.com" !in clean) {
                clean
            } else {
                val a = Address.parse(clean)
                if (a.uri.host.removePrefix("www.") != "github.com") throw IOException("That is not a GitHub link.")
                a.uri.path.trim('/')
            }
            val p = path.split('/')
            if (p.size < 2 || !part.matches(p[0]) || !part.matches(p[1])) {
                throw IOException("Give a GitHub project as owner/name or as its link.")
            }
            val branch = if (p.size > 3 && p[2] == "tree") p.drop(3).joinToString("/") else null
            if (branch != null &&
                (!branches.matches(branch) || ".." in branch)
            ) {
                throw IOException("That branch name won't do.")
            }
            return RepoLink(p[0], p[1].removeSuffix(".git"), branch)
        }

        private val blob = Regex("https://(?:www\\.)?github\\.com/([^/]+/[^/]+)/blob/(.+)")

        /** GitHub's page around a file is nearly all buttons; the file itself is what is wanted. */
        fun rawFile(a: Address): Address = blob.matchEntire(a.toString())?.let {
            Address.parse("https://raw.githubusercontent.com/${it.groupValues[1]}/${it.groupValues[2]}")
        }
            ?: a
    }
}
