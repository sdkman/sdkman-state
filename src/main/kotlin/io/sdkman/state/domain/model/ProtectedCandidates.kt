package io.sdkman.state.domain.model

object ProtectedCandidates {
    val names: Set<String> = setOf(JAVA_CANDIDATE, "sdkcli", "sdkrs", "contrib")

    operator fun contains(candidate: String): Boolean = candidate in names
}
