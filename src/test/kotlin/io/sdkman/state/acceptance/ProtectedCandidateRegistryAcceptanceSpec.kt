package io.sdkman.state.acceptance

import arrow.core.none
import arrow.core.some
import io.kotest.core.annotation.Tags
import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.ApplicationTestBuilder
import io.sdkman.state.domain.model.CandidateRegistration
import io.sdkman.state.domain.model.Platform
import io.sdkman.state.domain.model.Version
import io.sdkman.state.support.JwtTestSupport
import io.sdkman.state.support.insertCandidates
import io.sdkman.state.support.insertVersions
import io.sdkman.state.support.withCleanDatabase
import io.sdkman.state.support.withTestApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Tags("acceptance")
class ProtectedCandidateRegistryAcceptanceSpec :
    ShouldSpec({
        val protectedCandidates = listOf("java", "sdkcli", "sdkrs", "contrib")

        fun registrationBody(
            candidate: String,
            description: String = "The $candidate candidate.",
            websiteUrl: String = "https://$candidate.example.com/",
        ): String = """{"candidate":"$candidate","name":"$candidate","description":"$description","website_url":"$websiteUrl"}"""

        fun registrationOf(candidate: String): CandidateRegistration =
            CandidateRegistration(
                candidate = candidate,
                name = candidate,
                description = "The $candidate candidate.",
                websiteUrl = "https://$candidate.example.com/",
            )

        fun String.listedCandidates(): Map<String, String> =
            Json.decodeFromString<JsonArray>(this).associate {
                val entry = it.jsonObject
                entry.getValue("candidate").jsonPrimitive.content to entry.getValue("description").jsonPrimitive.content
            }

        suspend fun ApplicationTestBuilder.listed(): Map<String, String> = client.get("/candidates").bodyAsText().listedCandidates()

        suspend fun ApplicationTestBuilder.registerAs(
            token: String,
            body: String,
        ): HttpResponse =
            client.post("/admin/candidates") {
                contentType(ContentType.Application.Json)
                setBody(body)
                bearerAuth(token)
            }

        suspend fun ApplicationTestBuilder.deleteAs(
            token: String,
            candidate: String,
        ): HttpResponse = client.delete("/admin/candidates/$candidate") { bearerAuth(token) }

        fun sdkcliVersion(): Version =
            Version(
                candidate = "sdkcli",
                version = "5.24.1",
                platform = Platform.UNIVERSAL,
                url = "https://example.com/sdkcli-5.24.1.zip",
                visible = true.some(),
                distribution = none(),
            )

        protectedCandidates.forEach { candidate ->
            should("refuse the community role registering unregistered $candidate with 403 Forbidden") {
                withCleanDatabase {
                    withTestApplication {
                        // when: the community role registers a protected name that is not in the registry
                        val response = registerAs(JwtTestSupport.communityToken(), registrationBody(candidate))

                        // then: the registration is refused and the name stays unlisted
                        response.status shouldBe HttpStatusCode.Forbidden
                        response.bodyAsText() shouldBe
                            """{"error":"Forbidden","message":"Not authorized for candidate: $candidate"}"""
                        listed().keys shouldNotContain candidate
                    }
                }
            }
        }

        should("refuse the community role rewriting java's registry entry with 403 Forbidden") {
            withCleanDatabase {
                // given: java is registered
                insertCandidates(registrationOf("java"))

                withTestApplication {
                    // when: the community role reposts java with a new description
                    val response =
                        registerAs(JwtTestSupport.communityToken(), registrationBody("java", description = "Rewritten by the community."))

                    // then: the entry keeps its description
                    response.status shouldBe HttpStatusCode.Forbidden
                    listed()["java"] shouldBe "The java candidate."
                }
            }
        }

        should("answer 400 to the community role posting sdkcli with an http website_url") {
            withCleanDatabase {
                withTestApplication {
                    // when: the community role posts a body that fails validation for a protected name
                    val response =
                        registerAs(JwtTestSupport.communityToken(), registrationBody("sdkcli", websiteUrl = "http://sdkman.io/"))

                    // then: validation precedes the protected check
                    response.status shouldBe HttpStatusCode.BadRequest
                }
            }
        }

        should("let the admin register sdkcli with 201 Created") {
            withCleanDatabase {
                withTestApplication {
                    // when: the admin registers a protected name
                    val response = registerAs(JwtTestSupport.adminToken(), registrationBody("sdkcli"))

                    // then: the admin is unaffected and the name is listed
                    response.status shouldBe HttpStatusCode.Created
                    listed().keys shouldContain "sdkcli"
                }
            }
        }

        protectedCandidates.forEach { candidate ->
            should("refuse the community role deleting registered $candidate with 403 Forbidden") {
                withCleanDatabase {
                    // given: the protected candidate is registered with no versions
                    insertCandidates(registrationOf(candidate))

                    withTestApplication {
                        // when: the community role deletes it
                        val response = deleteAs(JwtTestSupport.communityToken(), candidate)

                        // then: the deletion is refused and the entry stays listed
                        response.status shouldBe HttpStatusCode.Forbidden
                        response.bodyAsText() shouldBe
                            """{"error":"Forbidden","message":"Not authorized for candidate: $candidate"}"""
                        listed().keys shouldContain candidate
                    }
                }
            }
        }

        should("refuse the community role deleting sdkcli with versions with 403 Forbidden, not 409") {
            withCleanDatabase {
                // given: sdkcli is registered and has a version
                insertCandidates(registrationOf("sdkcli"))
                insertVersions(sdkcliVersion())

                withTestApplication {
                    // when: the community role deletes it
                    val response = deleteAs(JwtTestSupport.communityToken(), "sdkcli")

                    // then: the role refusal precedes the versions conflict
                    response.status shouldBe HttpStatusCode.Forbidden
                    listed().keys shouldContain "sdkcli"
                }
            }
        }

        should("refuse the community role deleting unregistered contrib with 403 Forbidden, not 404") {
            withCleanDatabase {
                withTestApplication {
                    // when: the community role deletes a protected name that is not registered
                    val response = deleteAs(JwtTestSupport.communityToken(), "contrib")

                    // then: the role refusal precedes the not found
                    response.status shouldBe HttpStatusCode.Forbidden
                }
            }
        }

        should("let the admin delete registered sdkrs without versions with 200 OK") {
            withCleanDatabase {
                // given: sdkrs is registered with no versions
                insertCandidates(registrationOf("sdkrs"))

                withTestApplication {
                    // when: the admin deletes it
                    val response = deleteAs(JwtTestSupport.adminToken(), "sdkrs")

                    // then: the admin is unaffected and the entry leaves the listing
                    response.status shouldBe HttpStatusCode.OK
                    listed().keys shouldNotContain "sdkrs"
                }
            }
        }
    })
