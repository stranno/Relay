package relay.core

/** Compare decimal runs without parsing numbers or allocating substrings. */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        var padding = 0
        while(i < a.length && j < b.length) {
            if(a[i] in '0'..'9' && b[j] in '0'..'9') {
                val startA = i
                val startB = j
                while(i < a.length && a[i] == '0') i++
                while(j < b.length && b[j] == '0') j++
                if(padding == 0) padding = (i-startA)-(j-startB)
                val first = i
                val second = j
                while(i < a.length && a[i] in '0'..'9') i++
                while(j < b.length && b[j] in '0'..'9') j++
                val diff = (i-first)-(j-second)
                if(diff != 0) return diff
                for(k in 0 until i-first) {
                    val d = a[first+k]-b[second+k]
                    if(d != 0) return d
                }
            } else {
                val diff = a[i++].uppercaseChar() - b[j++].uppercaseChar()
                if(diff != 0) return diff
            }
        }
        return if(i == a.length && j == b.length) padding else (a.length-i)-(b.length-j)
    }
}
