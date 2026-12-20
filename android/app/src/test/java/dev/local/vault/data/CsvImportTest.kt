package dev.local.vault.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CsvImportTest {
    @Test
    fun quotedFields() {
        val csv = "name,url,username,password,note\r\n" +
            "netflix.com,https://netflix.com/login,me@x.com,\"a,b\"\"c\",\"line1\nline2\"\r\n" +
            "github.com,https://github.com,dev,pw,\n"
        val out = CsvImport.parse(csv, now = 7)
        assertEquals(2, out.size)
        assertEquals("a,b\"c", out[0].password)
        assertEquals("line1\nline2", out[0].note)
        assertEquals(listOf("https://netflix.com/login"), out[0].urls)
        assertEquals("netflix.com", out[0].title)
        assertEquals(7L, out[1].created)
    }

    @Test
    fun reorderedColumnsAndBlankRows() {
        val csv = "username,password,url,name\nme,pw,https://a.com,A\n\n,,,\n"
        val out = CsvImport.parse(csv, 0)
        assertEquals(1, out.size)
        assertEquals("A", out[0].title)
        assertEquals("me", out[0].username)
    }

    @Test
    fun androidAppRowBecomesAppLink() {
        val hash = java.util.Base64.getUrlEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val csv = "name,url,username,password\n,android://$hash@com.miHoYo.GenshinImpact/,me,pw\n"
        val l = CsvImport.parse(csv, 0).single()
        assertEquals(emptyList<String>(), l.urls)
        assertEquals("com.miHoYo.GenshinImpact", l.title)
        assertEquals(listOf(AppLink("com.miHoYo.GenshinImpact", setOf((0 until 32).joinToString("") { "%02X".format(it) }))), l.apps)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFileWithoutPasswordColumn() {
        CsvImport.parse("a,b\n1,2\n", 0)
    }
}
