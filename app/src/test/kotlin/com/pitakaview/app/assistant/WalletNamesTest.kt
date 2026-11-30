package com.pitakaview.app.assistant

import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.WalletProvider
import com.pitakaview.app.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** "GCash" means the GCash wallet, never the wallet called Cash (the bug a screenshot test caught, 2026-11-30). */
class WalletNamesTest {
    private fun wallet(id: Long, name: String, provider: WalletProvider = WalletProvider.NONE) =
        WalletEntity(id = id, name = name, type = WalletType.E_WALLET, provider = provider, createdAt = Instant.EPOCH)

    private val cash = wallet(1, "Cash")

    @Test
    fun gcashIsNeverTheCashWallet() {
        assertEquals(2L, WalletNames.best("GCash", listOf(cash, wallet(2, "GCash")))?.id)
        assertEquals("by the e-wallet it belongs to", 3L, WalletNames.best("gcash", listOf(cash, wallet(3, "Main e-wallet", WalletProvider.GCASH)))?.id)
        assertEquals("by a longer name that contains it", 4L, WalletNames.best("GCash", listOf(cash, wallet(4, "My GCash")))?.id)
        assertEquals("Cash only when nothing else fits", 1L, WalletNames.best("cash on hand", listOf(cash, wallet(5, "BPI")))?.id)
    }

    @Test
    fun banksAndUnknownNames() {
        assertEquals(6L, WalletNames.best("Maya", listOf(cash, wallet(6, "Savings", WalletProvider.MAYA)))?.id)
        assertEquals(7L, WalletNames.best("SeaBank", listOf(cash, wallet(7, "Bank", WalletProvider.MARIBANK)))?.id)
        assertNull(WalletNames.best("Landbank", listOf(cash)))
        assertNull(WalletNames.best("  ", listOf(cash)))
    }
}
