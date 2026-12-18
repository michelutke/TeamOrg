package ch.teamorg.billing

import ch.teamorg.infra.StripeService
import ch.teamorg.test.IntegrationTestBase
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import ch.teamorg.db.tables.ClubsTable
import kotlinx.serialization.json.*
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.UUID
import org.koin.dsl.module
import kotlin.test.*

class SelfServeFlowTest : IntegrationTestBase() {

    private val fake = FakeStripeService()
    private val stripeOverride = module { single<StripeService> { fake } }

    /** Registers user via POST /auth/register, returns JWT. */
    private suspend fun io.ktor.client.HttpClient.register(email: String): String {
        val res = post("/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123","displayName":"$email"}""")
        }
        assertEquals(HttpStatusCode.OK, res.status)
        return Json.parseToJsonElement(res.bodyAsText()).jsonObject["token"]!!.jsonPrimitive.content
    }

    @Test
    fun `create team self-serve then confirm billing activates club`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("owner@x.ch")

        val createRes = client.post("/clubs/self-serve") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"kind":"team","name":"Volley Crew","billingEmail":"owner@x.ch"}""")
        }
        assertEquals(HttpStatusCode.Created, createRes.status)
        val body = Json.parseToJsonElement(createRes.bodyAsText()).jsonObject
        val clubId = body["clubId"]!!.jsonPrimitive.content
        assertNotNull(body["teamId"], "team kind must auto-create its single team")
        assertEquals("seti_secret_fake", body["setupIntentClientSecret"]!!.jsonPrimitive.content)
        assertNotNull(body["publishableKey"])

        val confirmRes = client.post("/clubs/$clubId/billing/confirm") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"setupIntentId":"seti_fake_1"}""")
        }
        assertEquals(HttpStatusCode.OK, confirmRes.status)
        assertEquals(1, fake.createdSubscriptions.size)
        assertEquals(1, fake.createdSubscriptions[0].second) // quantity = 1 member (the owner)
    }

    @Test
    fun `confirming billing twice does not create a duplicate subscription`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("owner2@x.ch")

        val createRes = client.post("/clubs/self-serve") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"kind":"team","name":"Volley Crew 2","billingEmail":"owner2@x.ch"}""")
        }
        assertEquals(HttpStatusCode.Created, createRes.status)
        val clubId = Json.parseToJsonElement(createRes.bodyAsText()).jsonObject["clubId"]!!.jsonPrimitive.content

        val firstConfirmRes = client.post("/clubs/$clubId/billing/confirm") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"setupIntentId":"seti_fake_1"}""")
        }
        assertEquals(HttpStatusCode.OK, firstConfirmRes.status)

        val secondConfirmRes = client.post("/clubs/$clubId/billing/confirm") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"setupIntentId":"seti_fake_1"}""")
        }
        assertEquals(HttpStatusCode.OK, secondConfirmRes.status)

        assertEquals(1, fake.createdSubscriptions.size)
    }

    @Test
    fun `confirm rejected for non-owner`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val ownerToken = client.register("own2@x.ch")
        val strangerToken = client.register("stranger@x.ch")
        val createRes = client.post("/clubs/self-serve") {
            bearerAuth(ownerToken)
            contentType(ContentType.Application.Json)
            setBody("""{"kind":"club","name":"VC Bern","billingEmail":"own2@x.ch"}""")
        }
        val clubId = Json.parseToJsonElement(createRes.bodyAsText()).jsonObject["clubId"]!!.jsonPrimitive.content
        val res = client.post("/clubs/$clubId/billing/confirm") {
            bearerAuth(strangerToken)
            contentType(ContentType.Application.Json)
            setBody("""{"setupIntentId":"seti_fake_1"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, res.status)
    }

    @Test
    fun `confirm with unsucceeded setup intent returns 402`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("own3@x.ch")
        val createRes = client.post("/clubs/self-serve") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"kind":"club","name":"VC Thun","billingEmail":"own3@x.ch"}""")
        }
        val clubId = Json.parseToJsonElement(createRes.bodyAsText()).jsonObject["clubId"]!!.jsonPrimitive.content
        fake.nextSetupIntentStatus = ch.teamorg.infra.SetupIntentStatus("requires_payment_method", null, fake.lastCustomerId)
        val res = client.post("/clubs/$clubId/billing/confirm") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"setupIntentId":"seti_fake_1"}""")
        }
        assertEquals(HttpStatusCode.PaymentRequired, res.status)
    }

    private suspend fun io.ktor.client.HttpClient.createClub(token: String, name: String): String {
        val createRes = post("/clubs/self-serve") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"kind":"club","name":"$name","billingEmail":"billing@x.ch"}""")
        }
        val clubId = Json.parseToJsonElement(createRes.bodyAsText()).jsonObject["clubId"]!!.jsonPrimitive.content
        return clubId
    }

    private suspend fun io.ktor.client.HttpClient.confirm(token: String, clubId: String): HttpResponse =
        post("/clubs/$clubId/billing/confirm") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"setupIntentId":"seti_any"}""")
        }

    @Test
    fun `confirm with setup intent of foreign customer returns 403 and does not subscribe`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("own4@x.ch")
        val clubId = client.createClub(token, "VC Biel")
        fake.nextSetupIntentStatus = ch.teamorg.infra.SetupIntentStatus("succeeded", "pm_fake", "cus_someone_else")

        val res = client.confirm(token, clubId)

        assertEquals(HttpStatusCode.Forbidden, res.status)
        assertEquals(0, fake.createdSubscriptions.size)
        val billingRes = client.get("/clubs/$clubId/billing") { bearerAuth(token) }
        assertNull(Json.parseToJsonElement(billingRes.bodyAsText()).jsonObject["cardLast4"]?.takeUnless { it is JsonNull })
    }

    @Test
    fun `confirm with unknown setup intent returns 400`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("own5@x.ch")
        val clubId = client.createClub(token, "VC Zug")
        fake.setupIntentNotFound = true

        val res = client.confirm(token, clubId)

        assertEquals(HttpStatusCode.BadRequest, res.status)
        assertEquals(0, fake.createdSubscriptions.size)
    }

    private suspend fun io.ktor.client.HttpClient.createTeam(token: String, clubId: String): HttpResponse =
        post("/clubs/$clubId/teams") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Team A"}""")
        }

    @Test
    fun `pending self-serve club blocks writes until billing is confirmed`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("own6@x.ch")
        val clubId = client.createClub(token, "VC Olten")

        assertEquals(HttpStatusCode.PaymentRequired, client.createTeam(token, clubId).status)
        // reads and billing endpoints stay available while pending
        assertEquals(HttpStatusCode.OK, client.get("/clubs/$clubId") { bearerAuth(token) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/clubs/$clubId/billing") { bearerAuth(token) }.status)

        assertEquals(HttpStatusCode.OK, client.confirm(token, clubId).status)

        assertEquals(HttpStatusCode.Created, client.createTeam(token, clubId).status)
    }

    @Test
    fun `get club returns pending status for unconfirmed self-serve club`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("own7@x.ch")
        val clubId = client.createClub(token, "VC Zug")

        val body = Json.parseToJsonElement(client.get("/clubs/$clubId") { bearerAuth(token) }.bodyAsText()).jsonObject
        assertEquals("pending", body["status"]!!.jsonPrimitive.content)

        assertEquals(HttpStatusCode.OK, client.confirm(token, clubId).status)

        val after = Json.parseToJsonElement(client.get("/clubs/$clubId") { bearerAuth(token) }.bodyAsText()).jsonObject
        assertEquals("active", after["status"]!!.jsonPrimitive.content)
    }

    @Test
    fun `re-confirm heals club left pending after subscription was persisted`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("own8@x.ch")
        val clubId = client.createClub(token, "VC Baar")
        assertEquals(HttpStatusCode.OK, client.confirm(token, clubId).status)
        // Simulate a crash between billingRepository.activate and clubRepository.setStatus.
        transaction {
            ClubsTable.update({ ClubsTable.id eq UUID.fromString(clubId) }) { it[status] = "pending" }
        }
        assertEquals(HttpStatusCode.PaymentRequired, client.createTeam(token, clubId).status)

        assertEquals(HttpStatusCode.OK, client.confirm(token, clubId).status)

        val body = Json.parseToJsonElement(client.get("/clubs/$clubId") { bearerAuth(token) }.bodyAsText()).jsonObject
        assertEquals("active", body["status"]!!.jsonPrimitive.content)
        assertEquals(HttpStatusCode.Created, client.createTeam(token, clubId).status)
    }

    @Test
    fun `pending club blocks swissvolley import and key upload but not key removal`() = withTeamorgTestApplication(stripeOverride) {
        val client = createJsonClient()
        val token = client.register("own9@x.ch")
        val clubId = client.createClub(token, "VC Sursee")

        val importRes = client.post("/clubs/$clubId/teams/import") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"svTeamIds":[1]}""")
        }
        assertEquals(HttpStatusCode.PaymentRequired, importRes.status)

        val putRes = client.put("/clubs/$clubId/integrations/swissvolley") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"apiKey":"k"}""")
        }
        assertEquals(HttpStatusCode.PaymentRequired, putRes.status)

        val deleteRes = client.delete("/clubs/$clubId/integrations/swissvolley") { bearerAuth(token) }
        assertEquals(HttpStatusCode.NoContent, deleteRes.status)
    }
}
