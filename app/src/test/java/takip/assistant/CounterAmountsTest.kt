// SPDX-License-Identifier: AGPL-3.0-or-later
package takip.assistant

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class CounterAmountsTest {
    @Test fun decimalAndSignedInputsRoundTripExactly() {
        val entries = listOf("1,1", "-0.2", "+.1", "−1,25").map {
            val amount = requireNotNull(parseCounterAmount(it))
            assertEquals(amount, parseCounterAmount(amount.toPlainString()))
            CounterEntry(amount = amount)
        }
        val item = CounterItem(title = "Test", entries = entries)
        assertEquals("-0.25", item.total.counterText(locale = Locale.US))
        assertEquals("-0,25", item.total.counterText(true, Locale("tr", "TR")))
        assertEquals("+1.1", entries.first().amount.counterText(true, Locale.US))
        assertEquals("1", item.copy(entries = entries.dropLast(1)).total.counterText(locale = Locale.US))
    }

    @Test fun acceptsLegacyLongAndRejectsAmbiguousOrEmptyInput() {
        assertEquals(Long.MAX_VALUE.toString(), parseCounterAmount(Long.MAX_VALUE.toString())?.toPlainString())
        listOf("", "0", "-0.00", "-", "1,2.3", "1.2.3", "--2", "1e9", "NaN", "2.", "3".repeat(65))
            .forEach { assertNull(it, parseCounterAmount(it)) }
    }
}
