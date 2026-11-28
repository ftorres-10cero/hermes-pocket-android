package es.agentesia.feature.chat

import es.agentesia.core.network.CreditInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Locale

class CreditLabelTest {
    private val previous = Locale.getDefault()

    @Before fun setUp() = Locale.setDefault(Locale.forLanguageTag("es-ES"))
    @After fun tearDown() = Locale.setDefault(previous)

    private val texts = CreditTexts("Gratis", "Sin saldo", "Saldo bajo", { "Saldo: $it" }, "Con saldo", "Saldo desconocido")

    private fun creditLabel(free: Boolean, credit: CreditInfo?) = creditLabel(free, credit, texts)

    @Test
    fun `labels credit states`() {
        assertEquals("Gratis", creditLabel(free = true, credit = null))
        assertNull(creditLabel(free = false, credit = null))
        assertEquals("Saldo: 4,21 USD", creditLabel(false, CreditInfo(CreditInfo.OK, "4.21", "USD")))
        assertEquals("Saldo bajo: 0,35 USD", creditLabel(false, CreditInfo(CreditInfo.LOW, "0.35", "USD")))
        assertEquals("Sin saldo", creditLabel(false, CreditInfo(CreditInfo.EMPTY, "0.00", "CNY")))
        assertEquals("Saldo desconocido", creditLabel(false, CreditInfo(CreditInfo.UNKNOWN)))
        assertEquals("Con saldo", creditLabel(false, CreditInfo(CreditInfo.OK)))
    }
}
