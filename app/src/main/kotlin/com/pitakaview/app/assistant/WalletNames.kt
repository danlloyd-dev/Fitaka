package com.pitakaview.app.assistant

import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.domain.WalletProvider
import java.util.Locale

/**
 * Which of the owner's wallets a name means ("GCash", "maya", "my BPI"). Until 2026-11-30 a wallet was matched when
 * either name contained the other, so "GCash" matched the wallet called Cash (caught by a test). Now: the same name;
 * else the wallet of the e-wallet or bank named; else a wallet whose name contains it; else the longest wallet name
 * inside it.
 */
object WalletNames {
    fun best(wanted: String, wallets: List<WalletEntity>): WalletEntity? {
        val w = wanted.trim()
        if (w.isEmpty()) return null
        wallets.firstOrNull { it.name.equals(w, ignoreCase = true) }?.let { return it }
        provider(w)?.let { p -> wallets.firstOrNull { it.provider == p }?.let { return it } }
        wallets.filter { it.name.contains(w, ignoreCase = true) }.minByOrNull { it.name.length }?.let { return it }
        return wallets.filter { w.contains(it.name, ignoreCase = true) }.maxByOrNull { it.name.length }
    }

    /** The e-wallet or bank a name stands for, when it is one Fitaka knows. */
    fun provider(name: String): WalletProvider? {
        val n = name.lowercase(Locale.ROOT).replace(" ", "")
        return when {
            "gcash" in n -> WalletProvider.GCASH
            "maya" in n -> WalletProvider.MAYA
            "maribank" in n || "seabank" in n -> WalletProvider.MARIBANK
            else -> null
        }
    }
}
