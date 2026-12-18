package ch.teamorg.routes

import ch.teamorg.domain.models.Club
import ch.teamorg.nds.NdsTestFixtures
import ch.teamorg.test.IntegrationTestBase
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.Test
import kotlin.test.assertEquals

class NdsUploadLimitTest : IntegrationTestBase() {

    private val oversizedBytes = ByteArray(6 * 1024 * 1024) { 'a'.code.toByte() }

    private suspend fun ApplicationTestBuilder.registerManager(email: String): Pair<String, String> {
        val client = createJsonClient()
        val auth = client.post("/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest(email, "password123", "User $email"))
        }.body<AuthResponse>()
        promoteToSuperAdmin(auth.userId)
        val clubId = client.post("/clubs") {
            header(HttpHeaders.Authorization, "Bearer ${auth.token}")
            contentType(ContentType.Application.Json)
            setBody(CreateClubRequest("Upload Limit Club"))
        }.body<Club>().id
        return auth.token to clubId
    }

    private suspend fun ApplicationTestBuilder.upload(
        path: String,
        token: String,
        partName: String,
        filename: String,
        bytes: ByteArray
    ): HttpResponse =
        createJsonClient().post(path) {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody(MultiPartFormDataContent(formData {
                append(partName, bytes, Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                })
            }))
        }

    /** Sends the file part without a Content-Length (part and request size unknown), like a streaming client. */
    private suspend fun ApplicationTestBuilder.uploadWithoutLength(
        path: String,
        token: String,
        partName: String,
        filename: String,
        bytes: ByteArray
    ): HttpResponse =
        createJsonClient().post(path) {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody(MultiPartFormDataContent(formData {
                append(partName, ChannelProvider { ByteReadChannel(bytes) }, Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                })
            }))
        }

    @Test
    fun `parse oversize upload returns 413`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-parse@x.ch")
        val res = upload("/clubs/$clubId/nds/parse", token, "teilnehmende", "teilnehmende.csv", oversizedBytes)
        assertEquals(HttpStatusCode.PayloadTooLarge, res.status)
    }

    @Test
    fun `parse-roster oversize upload returns 413`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-roster@x.ch")
        val res = upload("/clubs/$clubId/nds/parse-roster", token, "file", "teilnehmende.csv", oversizedBytes)
        assertEquals(HttpStatusCode.PayloadTooLarge, res.status)
    }

    @Test
    fun `parse upload beyond the multipart cap returns 413`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-cap-parse@x.ch")
        val res = upload("/clubs/$clubId/nds/parse", token, "teilnehmende", "teilnehmende.csv", ByteArray(17 * 1024 * 1024))
        assertEquals(HttpStatusCode.PayloadTooLarge, res.status)
    }

    @Test
    fun `parse-roster upload beyond the multipart cap returns 413`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-cap-roster@x.ch")
        val res = upload("/clubs/$clubId/nds/parse-roster", token, "file", "teilnehmende.csv", ByteArray(17 * 1024 * 1024))
        assertEquals(HttpStatusCode.PayloadTooLarge, res.status)
    }

    @Test
    fun `parse small valid csv returns 200`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-ok-parse@x.ch")
        val res = upload("/clubs/$clubId/nds/parse", token, "teilnehmende", "teilnehmende.csv", NdsTestFixtures.teilnehmendeCsvBytes())
        assertEquals(HttpStatusCode.OK, res.status)
    }

    @Test
    fun `parse-roster small valid csv returns 200`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-ok-roster@x.ch")
        val res = upload("/clubs/$clubId/nds/parse-roster", token, "file", "teilnehmende.csv", NdsTestFixtures.teilnehmendeCsvBytes())
        assertEquals(HttpStatusCode.OK, res.status)
    }

    @Test
    fun `parse oversize part without content length returns 413`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-nolen-parse@x.ch")
        val res = uploadWithoutLength("/clubs/$clubId/nds/parse", token, "teilnehmende", "teilnehmende.csv", oversizedBytes)
        assertEquals(HttpStatusCode.PayloadTooLarge, res.status)
    }

    @Test
    fun `parse-roster oversize part without content length returns 413`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-nolen-roster@x.ch")
        val res = uploadWithoutLength("/clubs/$clubId/nds/parse-roster", token, "file", "teilnehmende.csv", oversizedBytes)
        assertEquals(HttpStatusCode.PayloadTooLarge, res.status)
    }

    @Test
    fun `parse huge part without content length returns 413`() = withTeamorgTestApplication {
        val (token, clubId) = registerManager("limit-nolen-huge@x.ch")
        val res = uploadWithoutLength("/clubs/$clubId/nds/parse", token, "teilnehmende", "teilnehmende.csv", ByteArray(17 * 1024 * 1024))
        assertEquals(HttpStatusCode.PayloadTooLarge, res.status)
    }
}
