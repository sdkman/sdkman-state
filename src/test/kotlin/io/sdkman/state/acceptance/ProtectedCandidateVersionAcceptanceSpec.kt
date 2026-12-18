package io.sdkman.state.acceptance

import arrow.core.none
import arrow.core.some
import io.kotest.core.annotation.Tags
import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.sdkman.state.domain.model.Platform
import io.sdkman.state.domain.model.Version
import io.sdkman.state.support.JwtTestSupport
import io.sdkman.state.support.registerCandidates
import io.sdkman.state.support.selectVersion
import io.sdkman.state.support.shouldBeNone
import io.sdkman.state.support.toJsonString
import io.sdkman.state.support.withCleanDatabase
import io.sdkman.state.support.withTestApplication

@Tags("acceptance")
class ProtectedCandidateVersionAcceptanceSpec :
    ShouldSpec({
        listOf("sdkcli", "sdkrs", "contrib").forEach { candidate ->
            should("refuse the community role a version post of $candidate with 403 Forbidden") {
                val version =
                    Version(
                        candidate = candidate,
                        version = "1.0.0",
                        platform = Platform.UNIVERSAL,
                        url = "https://example.com/$candidate-1.0.0.zip",
                        visible = true.some(),
                        distribution = none(),
                    )

                withCleanDatabase {
                    withTestApplication {
                        // given: a registered protected candidate
                        registerCandidates(candidate)

                        // when: the community role posts a valid version
                        val response =
                            client.post("/versions") {
                                contentType(ContentType.Application.Json)
                                setBody(version.toJsonString())
                                bearerAuth(JwtTestSupport.communityToken())
                            }

                        // then: the write is refused with the Forbidden body
                        response.status shouldBe HttpStatusCode.Forbidden
                        response.bodyAsText() shouldBe
                            """{"error":"Forbidden","message":"Not authorized for candidate: $candidate"}"""
                    }

                    // and: nothing was written
                    selectVersion(candidate, "1.0.0", none(), Platform.UNIVERSAL).shouldBeNone()
                }
            }
        }
    })
