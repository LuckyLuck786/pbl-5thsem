package com.changescope.data

import com.changescope.domain.RepoRef

/** Validates what the user types when connecting a repository (FR-01). Only github.com repositories are accepted. */
object RepoUrl {
    private val NAME = Regex("""^[A-Za-z0-9_.-]{1,100}$""")
    private val URL = Regex("""^(?:https?://)?(?:www\.)?github\.com/([^/\s]+)/([^/\s#?]+)(?:[/#?].*)?$""", RegexOption.IGNORE_CASE)
    private val SHORT = Regex("""^([^/\s]+)/([^/\s]+)$""")

    sealed interface Result {
        data class Ok(val ref: RepoRef) : Result
        data class Error(val message: String) : Result
    }

    fun parse(input: String): Result {
        val text = input.trim()
        if (text.isEmpty()) return Result.Error("Enter a GitHub repository, for example LuckyLuck786/lms-ai-platform.")
        if (text.startsWith("git@")) return Result.Error("Use the https address or owner/name, not an SSH address.")
        if (text.contains("://") && !text.lowercase().contains("github.com")) return Result.Error("Only github.com repositories are supported.")
        val m = URL.find(text) ?: SHORT.find(text) ?: return Result.Error("Use owner/name or a github.com link, for example https://github.com/owner/name.")
        val owner = m.groupValues[1]
        val name = m.groupValues[2].removeSuffix(".git")
        if (!NAME.matches(owner) || !NAME.matches(name) || name == "." || name == "..") return Result.Error("The owner or repository name contains characters GitHub does not allow.")
        return Result.Ok(RepoRef(owner, name))
    }
}
