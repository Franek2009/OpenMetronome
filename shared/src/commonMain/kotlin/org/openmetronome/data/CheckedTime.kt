package org.openmetronome.data

/** Preserve the checked Long arithmetic used by Android for timestamps and totals. */
internal fun addExact(a: Long, b: Long): Long {
    val result = a + b
    if (((a xor result) and (b xor result)) < 0) throw ArithmeticException("long overflow")
    return result
}

internal fun subtractExact(a: Long, b: Long): Long {
    val result = a - b
    if (((a xor b) and (a xor result)) < 0) throw ArithmeticException("long overflow")
    return result
}
