package io.sdkman.state.domain.model

import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.shouldBe

class ProtectedCandidatesUnitSpec :
    ShouldSpec({

        context("the protected candidate set") {

            should("hold exactly java, sdkcli, sdkrs and contrib") {
                // given: the fixed protected set

                // when: reading its names
                val names = ProtectedCandidates.names

                // then: it holds the four protected candidates and no others
                names shouldBe setOf("java", "sdkcli", "sdkrs", "contrib")
            }

            should("report each protected candidate as contained") {
                // given: the four protected candidates
                val candidates = listOf("java", "sdkcli", "sdkrs", "contrib")

                // when: checking membership
                val results = candidates.map { it in ProtectedCandidates }

                // then: every one is protected
                results shouldBe listOf(true, true, true, true)
            }

            should("not protect ordinary candidates") {
                // given: ordinary candidates
                val candidates = listOf("tomcat", "gradle")

                // when: checking membership
                val results = candidates.map { it in ProtectedCandidates }

                // then: none is protected
                results shouldBe listOf(false, false)
            }
        }
    })
