package io.sdkman.state.acceptance

import arrow.core.none
import arrow.core.some
import io.kotest.core.annotation.Tags
import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.sdkman.state.domain.model.Distribution
import io.sdkman.state.domain.model.Platform
import io.sdkman.state.domain.model.TagAssignment
import io.sdkman.state.domain.model.UniqueTag
import io.sdkman.state.domain.model.Version
import io.sdkman.state.support.JwtTestSupport
import io.sdkman.state.support.insertTaggedVersion
import io.sdkman.state.support.insertVersions
import io.sdkman.state.support.selectAuditRecordsByEmail
import io.sdkman.state.support.tagsOf
import io.sdkman.state.support.toJsonString
import io.sdkman.state.support.withCleanDatabase
import io.sdkman.state.support.withTestApplication

@Tags("acceptance")
class ProtectedCandidateTagAcceptanceSpec :
    ShouldSpec({
        val protectedCandidates = listOf("java", "sdkcli", "sdkrs", "contrib")

        fun versionOf(candidate: String): Version =
            Version(
                candidate = candidate,
                version = "0.8.1",
                platform = Platform.LINUX_X64,
                url = "https://example.com/$candidate-0.8.1.tar.gz",
                visible = true.some(),
                distribution = if (candidate == "java") Distribution.TEMURIN.some() else none(),
            )

        suspend fun ApplicationTestBuilder.assignStableAsCommunity(version: Version): HttpStatusCode =
            client
                .post("/versions/tags") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        TagAssignment(
                            candidate = version.candidate,
                            version = version.version,
                            distribution = version.distribution,
                            platform = version.platform,
                            tag = "stable",
                        ).toJsonString(),
                    )
                    bearerAuth(JwtTestSupport.communityToken())
                }.status

        suspend fun ApplicationTestBuilder.removeTagAsCommunity(
            version: Version,
            tag: String,
        ): HttpStatusCode =
            client
                .delete("/versions/tags") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        UniqueTag(
                            candidate = version.candidate,
                            tag = tag,
                            distribution = version.distribution,
                            platform = version.platform,
                        ).toJsonString(),
                    )
                    bearerAuth(JwtTestSupport.communityToken())
                }.status

        protectedCandidates.forEach { candidate ->
            val version = versionOf(candidate)

            should("refuse with 403 the community role's assignment of stable to a $candidate row and leave it untagged") {
                withCleanDatabase {
                    // given: an untagged 0.8.1 row of the protected candidate
                    insertVersions(version)

                    // when: the community role assigns stable through POST /versions/tags
                    withTestApplication {
                        assignStableAsCommunity(version) shouldBe HttpStatusCode.Forbidden
                    }

                    // then: the row gains no tag and nothing is audited
                    tagsOf(version).shouldBeEmpty()
                    selectAuditRecordsByEmail(JwtTestSupport.COMMUNITY_EMAIL).shouldBeEmpty()
                }
            }

            should("refuse with 403 the community role's removal of stable from a $candidate row and keep the tag") {
                withCleanDatabase {
                    // given: a 0.8.1 row of the protected candidate tagged stable
                    insertTaggedVersion(version, "stable")

                    // when: the community role removes stable through DELETE /versions/tags
                    withTestApplication {
                        removeTagAsCommunity(version, "stable") shouldBe HttpStatusCode.Forbidden
                    }

                    // then: the row still holds stable and nothing is audited
                    tagsOf(version) shouldContainExactly listOf("stable")
                    selectAuditRecordsByEmail(JwtTestSupport.COMMUNITY_EMAIL).shouldBeEmpty()
                }
            }
        }

        should("answer 400 rather than 403 to a community stable assignment of sdkrs with an empty version") {
            withCleanDatabase {
                // given: a body with an empty version for the protected sdkrs candidate
                val emptyVersion = versionOf("sdkrs").copy(version = "")

                // when: the community role assigns stable through POST /versions/tags
                withTestApplication {
                    // then: validation refuses the body before the protected check
                    assignStableAsCommunity(emptyVersion) shouldBe HttpStatusCode.BadRequest
                }
            }
        }

        should("answer 400 rather than 403 to a community tag removal of sdkrs with an empty tag") {
            withCleanDatabase {
                // given: a body with an empty tag for the protected sdkrs candidate
                val version = versionOf("sdkrs")

                // when: the community role removes the empty tag through DELETE /versions/tags
                withTestApplication {
                    // then: validation refuses the body before the protected check
                    removeTagAsCommunity(version, "") shouldBe HttpStatusCode.BadRequest
                }
            }
        }
    })
