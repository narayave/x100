package com.vedanth.film24a

/** A 3D LUT from a .cube file. [data] is RGB triplets, red index fastest (same order glTexImage3D wants). */
class CubeLut(val name: String, val size: Int, val data: FloatArray) {
    companion object {
        private val WS = Regex("\\s+")

        fun parse(name: String, lines: Sequence<String>): CubeLut {
            var size = 0
            var data = FloatArray(0)
            var i = 0
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line[0] == '#') continue
                val c = line[0]
                when {
                    c.isDigit() || c == '-' || c == '.' -> {
                        require(size > 0) { "$name: data before LUT_3D_SIZE" }
                        val p = line.split(WS)
                        require(p.size >= 3 && i + 3 <= data.size) { "$name: bad or extra data line '$line'" }
                        data[i++] = p[0].toFloat(); data[i++] = p[1].toFloat(); data[i++] = p[2].toFloat()
                    }
                    line.startsWith("LUT_3D_SIZE") -> {
                        size = line.split(WS)[1].toInt()
                        require(size in 2..256) { "$name: bad LUT_3D_SIZE $size" }
                        data = FloatArray(size * size * size * 3)
                    }
                    line.startsWith("LUT_1D_SIZE") -> throw IllegalArgumentException("$name: 1D LUTs not supported")
                    // Shader assumes a 0..1 input domain; refuse anything else instead of silently mis-grading.
                    line.startsWith("DOMAIN_MIN") -> require(nums(line).all { it == 0f }) { "$name: DOMAIN_MIN must be 0" }
                    line.startsWith("DOMAIN_MAX") -> require(nums(line).all { it == 1f }) { "$name: DOMAIN_MAX must be 1" }
                    // TITLE and other keywords: ignored.
                }
            }
            require(size > 0 && i == data.size) { "$name: expected ${data.size} values, got $i" }
            return CubeLut(name, size, data)
        }

        private fun nums(line: String) = line.split(WS).drop(1).map { it.toFloat() }
    }
}
