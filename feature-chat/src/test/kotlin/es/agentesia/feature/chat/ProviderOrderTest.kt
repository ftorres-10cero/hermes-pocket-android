package es.agentesia.feature.chat

import es.agentesia.core.network.CreditInfo
import es.agentesia.core.network.ModelInfo
import es.agentesia.core.network.ProviderInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderOrderTest {
    private fun provider(id: String, status: String? = null, free: Boolean = false) =
        ProviderInfo(id, id, free, status?.let { CreditInfo(it) })

    @Test
    fun `providers with credit first, then exhausted, free and the rest`() {
        val providers = listOf(
            provider("sin", CreditInfo.EMPTY), provider("gratis", free = true), provider("desconocido", CreditInfo.UNKNOWN),
            provider("bajo", CreditInfo.LOW), provider("ok", CreditInfo.OK), provider("sin-dato"),
        )
        val order = providers.sortedBy { providerRank(it, listOf(ModelInfo("m", provider = it.id))) }.map { it.id }
        assertEquals(listOf("bajo", "ok", "sin", "gratis", "desconocido", "sin-dato"), order)
    }
}
