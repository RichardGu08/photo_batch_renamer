package app.reorderrename.rename

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NaturalOrderComparatorTest {

    private fun sorted(vararg names: String) = names.toList().sortedWith(NaturalOrderComparator)

    @Test
    fun numbersCompareByValue() {
        assertTrue(NaturalOrderComparator.compare("p2", "p10") < 0)
        assertTrue(NaturalOrderComparator.compare("p10", "p2") > 0)
        assertEquals(
            listOf("p1.jpg", "p2.jpg", "p10.jpg", "p11.jpg", "p100.jpg"),
            sorted("p100.jpg", "p10.jpg", "p2.jpg", "p11.jpg", "p1.jpg"),
        )
    }

    @Test
    fun caseInsensitive() {
        assertEquals(listOf("a.png", "B.png", "c.png"), sorted("c.png", "B.png", "a.png"))
        assertTrue(NaturalOrderComparator.compare("IMG2", "img10") < 0)
    }

    @Test
    fun leadingZerosAndMultipleNumberRuns() {
        assertEquals(
            listOf("ch1_p2", "ch1_p10", "ch2_p1", "ch10_p1"),
            sorted("ch10_p1", "ch2_p1", "ch1_p10", "ch1_p2"),
        )
        assertTrue(NaturalOrderComparator.compare("007", "8") < 0)
        assertTrue(NaturalOrderComparator.compare("01", "1") != 0)
    }

    @Test
    fun prefixSortsFirstAndEqualIsZero() {
        assertTrue(NaturalOrderComparator.compare("page", "page1") < 0)
        assertEquals(0, NaturalOrderComparator.compare("same.jpg", "same.jpg"))
    }

    @Test
    fun hugeNumbersDoNotOverflow() {
        assertTrue(NaturalOrderComparator.compare("x99999999999999999999", "x100000000000000000000") < 0)
    }

    @Test
    fun consistentTieBreak() {
        val a = NaturalOrderComparator.compare("a.jpg", "A.jpg")
        val b = NaturalOrderComparator.compare("A.jpg", "a.jpg")
        assertTrue(a != 0 && a == -b)
    }
}
