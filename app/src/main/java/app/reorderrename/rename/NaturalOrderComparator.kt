package app.reorderrename.rename

/**
 * Case-insensitive "natural" ordering: runs of digits compare by numeric value,
 * so "p2" < "p10". Ties are broken deterministically (case-insensitive, then exact).
 */
object NaturalOrderComparator : Comparator<String> {

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (isDigit(ca) && isDigit(cb)) {
                val startA = i
                while (i < a.length && isDigit(a[i])) i++
                val startB = j
                while (j < b.length && isDigit(b[j])) j++
                // Compare numeric values without overflow: strip leading zeros, then length, then digits.
                val numA = a.substring(startA, i).trimStart('0')
                val numB = b.substring(startB, j).trimStart('0')
                if (numA.length != numB.length) return numA.length.compareTo(numB.length)
                val byDigits = numA.compareTo(numB)
                if (byDigits != 0) return byDigits
            } else {
                val byChar = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (byChar != 0) return byChar
                i++
                j++
            }
        }
        // The string that ran out first (a prefix) sorts first.
        val byRemaining = (a.length - i).compareTo(b.length - j)
        if (byRemaining != 0) return byRemaining
        val ignoringCase = a.compareTo(b, ignoreCase = true)
        if (ignoringCase != 0) return ignoringCase
        return a.compareTo(b)
    }

    private fun isDigit(c: Char): Boolean = c in '0'..'9'
}
