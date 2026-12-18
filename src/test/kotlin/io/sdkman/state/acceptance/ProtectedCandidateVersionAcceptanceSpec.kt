package io.sdkman.state.acceptance

import arrow.core.none
import arrow.core.some
import io.kotest.core.annotation.Tags
import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.ktor.client.request.*
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.ApplicationTestBuilder
import io.sdkman.state.domain.model.Distribution
import io.sdkman.state.domain.model.Platform
import io.sdkman.state.domain.model.UniqueVersion
import io.sdkman.state.domain.model.Version
import io.sdkman.state.support.JwtTestSupport
import io.sdkman.state.support.insertVersions
import io.sdkman.state.support.javaVersion
import io.sdkman.state.support.registerCandidates
import io.sdkman.state.support.selectAuditRecordsByEmail
import io.sdkman.state.support.selectVersion
import io.sdkman.state.support.shouldBeNone
import io.sdkman.state.support.shouldBeSome
import io.sdkman.state.support.toJsonString
import io.sdkman.state.support.withCleanDatabase
import io.sdkman.state.support.withTestApplication

@Tags("acceptance")
class ProtectedCandidateVersionAcceptanceSpec :
    ShouldSpec({
        val protectedCliCandidates = listOf("sdkcli", "sdkrs", "contrib")

        fun universalVersion(candidate: String): Version =
            Version(
                candidate = candidate,
                version = "1.0.0",
                platform = Platform.UNIVERSAL,
                url = "https://example.com/$candidate-1.0.0.zip",
                visible = true.some(),
                distribution = none(),
            )

        suspend fun ApplicationTestBuilder.postAsCommunity(body: String): HttpResponse =
            client.post("/versions") {
                contentType(ContentType.Application.Json)
                setBody(body)
                bearerAuth(JwtTestSupport.communityToken())
            }

        suspend fun ApplicationTestBuilder.deleteAsCommunity(uniqueVersion: UniqueVersion): HttpResponse =
            client.delete("/versions") {
                contentType(ContentType.Application.Json)
                setBody(uniqueVersion.toJsonString())
                bearerAuth(JwtTestSupport.communityToken())
            }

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

        protectedCliCandidates.forEach { candidate ->
            should("refuse the community role a version delete of $candidate with 403 and keep the row") {
                val version = universalVersion(candidate)

                withCleanDatabase {
                    // given: a stored version of a protected candidate
                    insertVersions(version)

                    withTestApplication {
                        // when: the community role deletes it
                        val response = deleteAsCommunity(UniqueVersion(candidate, "1.0.0", none(), Platform.UNIVERSAL))

                        // then: the delete is refused with the Forbidden body
                        response.status shouldBe HttpStatusCode.Forbidden
                        response.bodyAsText() shouldBe
                            """{"error":"Forbidden","message":"Not authorized for candidate: $candidate"}"""
                    }

                    // and: the row is still stored
                    selectVersion(candidate, "1.0.0", none(), Platform.UNIVERSAL).shouldBeSome()
                }
            }
        }

        should("answer 400 rather than 403 to a community post of sdkcli with an invalid version") {
            withCleanDatabase {
                withTestApplication {
                    // given: sdkcli is registered
                    registerCandidates("sdkcli")

                    // when: the community role posts an invalid version
                    val response = postAsCommunity(universalVersion("sdkcli").copy(version = "not a version").toJsonString())

                    // then: validation fails before the role is considered
                    response.status shouldBe HttpStatusCode.BadRequest
                }
            }
        }

        should("answer 400 rather than 403 to a community post of java through the generic route") {
            withCleanDatabase {
                withTestApplication {
                    // given: java is registered
                    registerCandidates("java")

                    // when: the community role posts a java build to POST /versions
                    val response = postAsCommunity(javaVersion(Distribution.TEMURIN, "25.0.5.0+3").toJsonString())

                    // then: the route points at POST /versions/java
                    response.status shouldBe HttpStatusCode.BadRequest
                }
            }
        }

        should("answer 400 rather than 403 to a community delete of java through the generic route") {
            val build = javaVersion(Distribution.TEMURIN, "25.0.4.1+1")

            withCleanDatabase {
                // given: a stored java build
                insertVersions(build)

                withTestApplication {
                    // when: the community role deletes it through DELETE /versions
                    val response =
                        deleteAsCommunity(UniqueVersion(build.candidate, build.version, build.distribution, build.platform))

                    // then: the route points at DELETE /versions/java
                    response.status shouldBe HttpStatusCode.BadRequest
                }
            }
        }

        should("leave no audit record for the community role after refused posts and deletes") {
            withCleanDatabase {
                protectedCliCandidates.forEach { insertVersions(universalVersion(it)) }

                withTestApplication {
                    registerCandidates(*protectedCliCandidates.toTypedArray())

                    // when: the community role posts and deletes every protected candidate
                    protectedCliCandidates.forEach { candidate ->
                        postAsCommunity(universalVersion(candidate).copy(version = "2.0.0").toJsonString())
                        deleteAsCommunity(UniqueVersion(candidate, "1.0.0", none(), Platform.UNIVERSAL))
                    }
                }

                // then: no refusal was audited
                selectAuditRecordsByEmail(JwtTestSupport.COMMUNITY_EMAIL).shouldBeEmpty()
            }
        }
    })
