package io.sdkman.state.acceptance

import arrow.core.none
import arrow.core.some
import io.kotest.core.annotation.Tags
import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.request.*
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.ApplicationTestBuilder
import io.sdkman.state.domain.model.Distribution
import io.sdkman.state.domain.model.Platform
import io.sdkman.state.domain.model.TagAssignment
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
import io.sdkman.state.support.tagsOf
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

        suspend fun ApplicationTestBuilder.postAs(
            token: String,
            body: String,
        ): HttpStatusCode =
            client
                .post("/versions") {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                    bearerAuth(token)
                }.status

        suspend fun ApplicationTestBuilder.assignTagAs(
            token: String,
            version: Version,
            tag: String,
        ): HttpStatusCode =
            client
                .post("/versions/tags") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        TagAssignment(version.candidate, version.version, version.distribution, version.platform, tag).toJsonString(),
                    )
                    bearerAuth(token)
                }.status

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

        should("answer 400 rather than 403 to a community post of unregistered contrib") {
            withCleanDatabase {
                withTestApplication {
                    // given: contrib is not registered
                    registerCandidates("tomcat")

                    // when: the community role posts a valid version of contrib
                    val response = postAsCommunity(universalVersion("contrib").toJsonString())

                    // then: the unknown candidate fails validation before the role is considered
                    response.status shouldBe HttpStatusCode.BadRequest
                }
            }
        }

        should("answer 400 rather than 403 to a community delete of sdkcli with an empty version") {
            withCleanDatabase {
                withTestApplication {
                    // when: the community role deletes sdkcli with an empty version
                    val response = deleteAsCommunity(UniqueVersion("sdkcli", "", none(), Platform.UNIVERSAL))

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

        should("let a vendor scoped to sdkcli post sdkcli 5.24.1 tagged latest with 204") {
            val version = universalVersion("sdkcli").copy(version = "5.24.1", tags = listOf("latest").some())

            withCleanDatabase {
                withTestApplication {
                    // given: sdkcli is registered
                    registerCandidates("sdkcli")

                    // when: a vendor whose scope is sdkcli posts the version
                    val status = postAs(JwtTestSupport.vendorToken(candidates = listOf("sdkcli")), version.toJsonString())

                    // then: the release is accepted and tagged
                    status shouldBe HttpStatusCode.NoContent
                }

                tagsOf(version) shouldContainExactly listOf("latest")
            }
        }

        should("let the admin post sdkrs 0.8.1 and tag it stable with 204") {
            val version = universalVersion("sdkrs").copy(version = "0.8.1", platform = Platform.LINUX_X64)

            withCleanDatabase {
                withTestApplication {
                    // given: sdkrs is registered
                    registerCandidates("sdkrs")

                    // when: the admin posts the version and tags it stable
                    val postStatus = postAs(JwtTestSupport.adminToken(), version.toJsonString())
                    val tagStatus = assignTagAs(JwtTestSupport.adminToken(), version, "stable")

                    // then: both writes are accepted
                    postStatus shouldBe HttpStatusCode.NoContent
                    tagStatus shouldBe HttpStatusCode.NoContent
                }

                tagsOf(version) shouldContainExactly listOf("stable")
            }
        }

        should("let the community role post tomcat 11.0.0 and tag it latest with 204") {
            val version = universalVersion("tomcat").copy(version = "11.0.0")

            withCleanDatabase {
                withTestApplication {
                    // given: tomcat is registered
                    registerCandidates("tomcat")

                    // when: the community role posts the version and tags it latest
                    val postStatus = postAs(JwtTestSupport.communityToken(), version.toJsonString())
                    val tagStatus = assignTagAs(JwtTestSupport.communityToken(), version, "latest")

                    // then: both writes are accepted
                    postStatus shouldBe HttpStatusCode.NoContent
                    tagStatus shouldBe HttpStatusCode.NoContent
                }

                tagsOf(version) shouldContainExactly listOf("latest")
            }
        }
    })
