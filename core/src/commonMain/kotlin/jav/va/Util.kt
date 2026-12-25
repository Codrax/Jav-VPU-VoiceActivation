package jav.va

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlin.random.Random

fun randomId(): String = Random.nextBytes(6).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

/** Fixed-decimal formatting that works in common code (no String.format). */
fun Number.fmt(decimals: Int = 2): String {
    val x = toDouble()
    val p = 10.0.pow(decimals)
    val n = round(abs(x) * p).toLong()
    val whole = n / p.toLong()
    val frac = (n % p.toLong()).toString().padStart(decimals, '0')
    val sign = if (x < 0 && n != 0L) "-" else ""
    return if (decimals > 0) "$sign$whole.$frac" else "$sign$whole"
}

/** Fixed-size history for the debug graphs. */
class FloatHistory(val size: Int, initial: Float = 0f) {
    private val data = FloatArray(size) { initial }
    private var pos = 0
    fun push(v: Float) { data[pos] = v; pos = (pos + 1) % size }
    /** Oldest first. */
    fun snapshot(): FloatArray = FloatArray(size) { data[(pos + it) % size] }
}
