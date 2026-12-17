package dev.local.vault.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64

class CxfImportTest {
    private val fp = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 1 })
    private val hex = "01".repeat(32)

    @Test
    fun websiteAndAppLogins() {
        val json = """
        {"version":{"major":1,"minor":0},"exporterRpId":"google.com","accounts":[{"id":"a","username":"","email":"","items":[
          {"id":"1","title":"netflix.com","scope":{"urls":["https://netflix.com"],"androidApps":[]},
           "credentials":[{"type":"basic-auth","username":{"fieldType":"string","value":"me@x.com"},"password":{"fieldType":"concealed-string","value":"pw1"}},
                          {"type":"note","content":{"fieldType":"string","value":"hi"}}]},
          {"id":"2","title":"Genshin Impact","scope":{"urls":[],"androidApps":[{"bundleId":"com.miHoYo.GenshinImpact","certificate":{"fingerprint":"$fp","hashAlgorithm":"sha256"},"name":"Genshin"}]},
           "credentials":[{"type":"basic-auth","username":{"fieldType":"string","value":"g"},"password":{"fieldType":"concealed-string","value":"pw2"}}]},
          {"id":"3","title":"passkey only","credentials":[{"type":"passkey"}]}
        ]}]}
        """
        val out = CxfImport.parse(json, 5)
        assertEquals(2, out.size)
        assertEquals(listOf("https://netflix.com"), out[0].urls)
        assertEquals("me@x.com", out[0].username)
        assertEquals("pw1", out[0].password)
        assertEquals("hi", out[0].note)
        assertEquals(listOf(AppLink("com.miHoYo.GenshinImpact", setOf(hex))), out[1].apps)
        assertEquals(emptyList<String>(), out[1].urls)
        assertEquals(5L, out[1].created)
    }

    @Test
    fun androidUrlInScopeBecomesAppLink() {
        val json = """{"accounts":[{"items":[{"title":"x","scope":{"urls":["android://$fp@com.x.app/"]},
            "credentials":[{"type":"basic-auth","username":{"value":"u"},"password":{"value":"p"}}]}]}]}"""
        val l = CxfImport.parse(json, 0).single()
        assertEquals(emptyList<String>(), l.urls)
        assertEquals(listOf(AppLink("com.x.app", setOf(hex))), l.apps)
    }
}
