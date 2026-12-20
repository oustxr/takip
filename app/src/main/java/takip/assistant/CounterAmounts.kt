// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.util.Locale

private val decimal = Regex("""[+-]?(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+)""")

// Stored integers from v1 and new plain decimal strings both use this parser.
// No exponent or grouping separators. Never silently turn "1,5" into "15".
internal fun parseCounterAmount(input: String): BigDecimal? {
    val value = input.trim().replace('−', '-')
    if (value.length !in 1..64 || !decimal.matches(value)) return null
    return value.replace(',', '.').toBigDecimalOrNull()?.takeIf { it.signum() != 0 && it.toPlainString().length <= 64 }
}

internal fun BigDecimal.counterText(
    signed: Boolean = false,
    locale: Locale = Locale.getDefault()
): String {
    val sign = if (signed && signum() > 0) "+" else ""
    val separator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    return sign + stripTrailingZeros().toPlainString().replace('.', separator)
}
