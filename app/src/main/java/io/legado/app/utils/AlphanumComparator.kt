package io.legado.app.utils


/**
 * 按连续数字段和非数字段比较字符串的自然排序比较器。
 *
 * 仅将 ASCII 数字 0–9 视为数字；数字段先比较长度，再逐字符比较，不解析数值。
 * 因此前导零参与排序（例如 02 排在 2 后）；非数字段区分大小写。
 */
object AlphanumComparator : Comparator<String> {


    override fun compare(s1: String, s2: String): Int {
        var thisMarker = 0
        var thatMarker = 0
        val s1Length = s1.length
        val s2Length = s2.length

        while (thisMarker < s1Length && thatMarker < s2Length) {
            val thisChunk = getChunk(s1, s1Length, thisMarker)
            thisMarker += thisChunk.length

            val thatChunk = getChunk(s2, s2Length, thatMarker)
            thatMarker += thatChunk.length

            // 两段都由 ASCII 数字组成时，先比较位数，再比较同位数字。
            var result: Int
            if (isDigit(thisChunk[0]) && isDigit(thatChunk[0])) {
                // 不解析整数，避免长数字段溢出；前导零也计入长度。
                val thisChunkLength = thisChunk.length
                result = thisChunkLength - thatChunk.length
                // 位数相同时，由第一个不同的数字字符决定顺序。
                if (result == 0) {
                    for (i in 0 until thisChunkLength) {
                        result = thisChunk[i] - thatChunk[i]
                        if (result != 0) {
                            return result
                        }
                    }
                }
            } else {
                result = thisChunk.compareTo(thatChunk)
            }

            if (result != 0) {
                return result
            }
        }

        return s1Length - s2Length
    }

    private fun getChunk(string: String, length: Int, marker: Int): String {
        var current = marker
        val chunk = StringBuilder()
        var c = string[current]
        chunk.append(c)
        current++
        if (isDigit(c)) {
            while (current < length) {
                c = string[current]
                if (!isDigit(c)) {
                    break
                }
                chunk.append(c)
                current++
            }
        } else {
            while (current < length) {
                c = string[current]
                if (isDigit(c)) {
                    break
                }
                chunk.append(c)
                current++
            }
        }
        return chunk.toString()
    }

    private fun isDigit(ch: Char): Boolean {
        return ch in '0'..'9'
    }
}
