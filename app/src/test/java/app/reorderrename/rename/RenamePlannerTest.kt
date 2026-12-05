package app.reorderrename.rename

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenamePlannerTest {

    @Test
    fun padWidth_usesJustEnoughDigits() {
        assertEquals(1, RenamePlanner.padWidth(1))
        assertEquals(1, RenamePlanner.padWidth(9))
        assertEquals(2, RenamePlanner.padWidth(10))
        assertEquals(2, RenamePlanner.padWidth(45))
        assertEquals(2, RenamePlanner.padWidth(99))
        assertEquals(3, RenamePlanner.padWidth(100))
        assertEquals(3, RenamePlanner.padWidth(120))
        assertEquals(3, RenamePlanner.padWidth(999))
        assertEquals(4, RenamePlanner.padWidth(1000))
    }

    @Test
    fun extensionOf_keepsCaseAndHandlesEdgeCases() {
        assertEquals(".webp", RenamePlanner.extensionOf("a.webp"))
        assertEquals(".WEBP", RenamePlanner.extensionOf("a.WEBP"))
        assertEquals(".png", RenamePlanner.extensionOf("my.photo.png"))
        assertEquals("", RenamePlanner.extensionOf("noext"))
        assertEquals("", RenamePlanner.extensionOf(".hidden"))
        assertEquals("", RenamePlanner.extensionOf("trailing."))
    }

    @Test
    fun plan_mixedExtensions() {
        val plan = RenamePlanner.plan(listOf("b.jpg", "a.WEBP", "c.Png", "noext", ".hidden", "x.jpeg"))
        assertEquals(
            listOf(
                RenameEntry("b.jpg", "1.jpg"),
                RenameEntry("a.WEBP", "2.WEBP"),
                RenameEntry("c.Png", "3.Png"),
                RenameEntry("noext", "4"),
                RenameEntry(".hidden", "5"),
                RenameEntry("x.jpeg", "6.jpeg"),
            ),
            plan,
        )
    }

    @Test
    fun plan_padsToCount() {
        val names = (1..45).map { "img$it.webp" }
        val plan = RenamePlanner.plan(names)
        assertEquals(45, plan.size)
        assertEquals(RenameEntry("img1.webp", "01.webp"), plan.first())
        assertEquals(RenameEntry("img45.webp", "45.webp"), plan.last())

        val big = RenamePlanner.plan((1..120).map { "p$it.png" })
        assertEquals("001.png", big.first().newName)
        assertEquals("120.png", big.last().newName)
    }

    @Test
    fun plan_empty() {
        assertTrue(RenamePlanner.plan(emptyList()).isEmpty())
    }

    @Test
    fun conflicts_whenUnselectedFileHasTargetName() {
        val plan = RenamePlanner.plan(listOf("a.jpg", "b.jpg"))
        val all = setOf("a.jpg", "b.jpg", "2.jpg", "other.png")
        assertEquals(listOf("2.jpg"), RenamePlanner.conflicts(plan, all))
    }

    @Test
    fun noConflict_whenCollidingNameIsAmongSelectedOldNames() {
        // "2.jpg" exists but is itself being renamed (to "1.jpg"), so it's not a conflict.
        val plan = RenamePlanner.plan(listOf("2.jpg", "1.jpg"))
        val all = setOf("1.jpg", "2.jpg", "notes.txt")
        assertEquals(emptyList<String>(), RenamePlanner.conflicts(plan, all))
    }

    @Test
    fun conflicts_ignoreCase() {
        val plan = RenamePlanner.plan(listOf("a.jpg"))
        assertEquals(listOf("1.jpg"), RenamePlanner.conflicts(plan, setOf("a.jpg", "1.JPG")))
    }
}
