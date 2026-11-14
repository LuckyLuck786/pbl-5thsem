package com.changescope.data

import com.changescope.domain.Project

data class RegistrationErrors(val name: String? = null, val path: String? = null) {
    val ok get() = name == null && path == null
}

/** FR-01: accept only approved repositories. Error messages are user-facing; no stack traces. */
object Registration {
    const val MAX_NAME = 40
    private val NAME = Regex("""^[A-Za-z0-9][A-Za-z0-9 _.-]*$""")

    fun validate(name: String, path: String, existing: List<Project>): RegistrationErrors {
        val n = name.trim()
        val p = path.trim().trimEnd('/')
        val nameError = when {
            n.isEmpty() -> "Enter a project name."
            n.length > MAX_NAME -> "Keep the name under $MAX_NAME characters."
            !NAME.matches(n) -> "Use letters, numbers, spaces, dots, dashes or underscores."
            existing.any { it.name.equals(n, ignoreCase = true) } -> "A project with this name already exists."
            else -> null
        }
        val pathError = when {
            p.isEmpty() -> "Enter the repository path."
            !p.startsWith("/") -> "Use an absolute path, for example /repos/demo-shop."
            p.split('/').any { it == ".." } -> "Paths with '..' are not allowed."
            p.any { it in ";|&$`<>" } -> "The path contains characters that are not allowed."
            Fixtures.byPath(p) == null -> "This path is not on the approved repository list."
            existing.any { it.path == p } -> "This repository is already registered."
            else -> null
        }
        return RegistrationErrors(nameError, pathError)
    }
}
