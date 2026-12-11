package de.lesecuritae.korbuino.providers

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

class KaufdaRetailerProviderTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    @Test fun `loads only current offers for the requested publisher with images`() = runTest {
        server.enqueue(MockResponse().setBody("""
            <script id="__NEXT_DATA__" type="application/json">{
              "props":{"pageProps":{"pageInformation":{"offers":{"main":{"items":[
                {"type":"OFFER","id":"active","publisherName":"Müller","title":"Power Serum","brand":"CELLULAR",
                 "validFrom":"2026-09-06T22:00:00.000+0000","validUntil":"2026-09-12T20:00:00.000+0000",
                 "prices":{"mainPrice":15.99},"offerImages":{"url":{"normal":"https://content-media.bonial.biz/id/main.jpg?impolicy=SEO-offer-normal"}}},
                {"type":"OFFER","id":"expired","publisherName":"Müller","title":"Alt","validFrom":"2026-08-01T00:00:00Z",
                 "validUntil":"2026-08-02T00:00:00Z","prices":{"mainPrice":1.0}},
                {"type":"OFFER","id":"foreign","publisherName":"Rossmann","title":"Fremd","validFrom":"2026-09-01T00:00:00Z",
                 "validUntil":"2026-09-30T00:00:00Z","prices":{"mainPrice":2.0}}
              ]}}}}}}
            </script>
        """))
        val result = KaufdaRetailerProvider(
            "mueller", "Müller", "Müller", "Mueller", OkHttpClient(), server.url("").toString().trimEnd('/'),
            now = { Instant.parse("2026-09-12T10:00:00Z") },
        ).fetch(RetailerRequest("26122"))

        assertEquals(1, result.offers.size)
        assertEquals(1599, result.offers.single().priceCents)
        // Stored as Berlin days: 06.09. 22:00 UTC is Berlin midnight of 07.09.; the end 20:00 UTC is 22:00 on 12.09.
        assertEquals("2026-09-07", result.offers.single().validFrom)
        assertEquals("2026-09-12", result.offers.single().validUntil)
        assertTrue(result.offers.single().imageUrl.orEmpty().contains("SEO-offer"))
        assertEquals("CELLULAR Power Serum", result.products.single().name)
    }

    @Test fun `city fallback loads only the brochure selected for that place`() = runTest {
        server.enqueue(MockResponse().setBody("""
            [{"lat":"52.02","lon":"8.61","address":{"country_code":"de","postcode":"33719","city":"Bielefeld"}}]
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            <script id="__NEXT_DATA__">{"props":{"pageProps":{"pageInformation":{
              "location":{"countryCode":"DE","city":"Bielefeld"},"publisher":{"name":"Marktkauf"},
              "brochures":{"viewer":[{"id":"1234567890","publisher":{"name":"Marktkauf"}}],
                 "publisher":[{"id":"9876543210","publisher":{"name":"Marktkauf"}}]}
            }}}}</script>
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            {"contents":[{"offers":[{"content":{
              "id":"kaffee","type":"offer","products":[{"name":"Kaffee"}],
              "deals":[{"type":"SALES_PRICE","min":4.99}],
              "publicationProfiles":[{"validity":{"startDate":"2026-09-07T00:00:00Z","endDate":"2026-09-12T20:00:00Z"}}]
            }}]}]}
        """.trimIndent()))
        val base = server.url("/").toString().trimEnd('/')
        val provider = KaufdaRetailerProvider(
            "marktkauf", "Marktkauf", "Marktkauf", "Marktkauf", OkHttpClient(), base,
            now = { Instant.parse("2026-09-12T10:00:00Z") },
            regionalViewer = true, viewerBaseUrl = base, geocodeUrl = "$base/search", regionalRoute = "p-r60",
        )

        val result = provider.fetch(RetailerRequest("33719"))

        assertEquals(499, result.offers.single().priceCents)
        assertTrue(result.preserveMissingOffers)
        assertTrue(result.sourceWarnings.single().contains("Bielefeld"))
        assertEquals("33719", server.takeRequest().requestUrl?.queryParameter("postalcode"))
        assertEquals("/Bielefeld/Marktkauf/p-r60", server.takeRequest().path)
        assertEquals("/v1/brochures/1234567890/pages", server.takeRequest().requestUrl?.encodedPath)
    }
}
