package ps.mgtik.hotspot.domain.generation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.Options
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.PasswordMode

class GenerationFavoritesTest {
    private val full = Options(
        count = 123, userType = HotspotGeneration.UserType.NUMERIC, prefix = "wf", startSerial = 77, digits = 5, randomNumbers = true,
        randomLength = 8, passwordMode = PasswordMode.FIXED, passwordType = PasswordType.MIXED_CASE_ALNUM, passwordLength = 9,
        fixedPassword = "Ab12", profile = "1GB", server = "hs1", comment = "دفعة أ", limitUptime = "1d", limitBytesTotal = "500M"
    )

    @Test fun roundTrip_preservesEveryOption() {
        val list = listOf(GenerationFavorite("a", "نمط 1", full, 5L), GenerationFavorite("b", "B", Options(), 6L))
        assertEquals(list, GenerationFavoriteCodec.decode(GenerationFavoriteCodec.encode(list)))
    }

    @Test fun decode_isTolerant() {
        assertEquals(emptyList<GenerationFavorite>(), GenerationFavoriteCodec.decode(null))
        assertEquals(emptyList<GenerationFavorite>(), GenerationFavoriteCodec.decode("not json"))
        val d = GenerationFavoriteCodec.decode("""[{"id":"x","name":"N","userType":"BOGUS","count":9},{"name":"no id"},5]""")
        assertEquals(1, d.size)
        assertEquals(9, d[0].options.count)
        assertEquals(Options().userType, d[0].options.userType)
    }

    @Test fun upsert_addsThenUpdatesBySameNameCaseInsensitive_orById() {
        var l = GenerationFavorites.upsert(emptyList(), "  Test ", full, 1L, newId = { "id1" })
        assertEquals("Test", l.single().name)
        l = GenerationFavorites.upsert(l, "test", full.copy(count = 5), 2L, newId = { "id2" })
        assertEquals(1, l.size); assertEquals(5, l[0].options.count); assertEquals("id1", l[0].id)
        l = GenerationFavorites.upsert(l, "Other", full, 3L, newId = { "id3" })
        assertEquals(2, l.size)
        l = GenerationFavorites.upsert(l, "Test", full.copy(count = 9), 4L, id = "id3")   // بالمعرّف يحدّث ذلك العنصر
        assertEquals(9, l.first { it.id == "id3" }.options.count)
    }

    @Test fun blankName_isIgnored() {
        assertTrue(GenerationFavorites.upsert(emptyList(), "   ", full, 1L).isEmpty())
    }
}
