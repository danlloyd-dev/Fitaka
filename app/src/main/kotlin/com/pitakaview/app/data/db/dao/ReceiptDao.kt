package com.pitakaview.app.data.db.dao

import androidx.room3.Dao
import androidx.room3.Delete
import androidx.room3.Insert
import androidx.room3.Query
import com.pitakaview.app.data.db.entity.ReceiptEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReceiptDao {
    @Insert
    suspend fun insert(receipt: ReceiptEntity): Long

    @Delete
    suspend fun delete(receipt: ReceiptEntity)

    @Query("SELECT * FROM receipts WHERE transactionId = :transactionId ORDER BY id")
    suspend fun forTransaction(transactionId: Long): List<ReceiptEntity>

    @Query("SELECT * FROM receipts WHERE loanId = :loanId ORDER BY id")
    suspend fun forLoan(loanId: Long): List<ReceiptEntity>

    /** Every file name in use: a file in the pictures folder that is not here belongs to nothing any more. */
    @Query("SELECT fileName FROM receipts")
    suspend fun allFileNames(): List<String>

    @Query("SELECT COUNT(*) FROM receipts")
    fun observeCount(): Flow<Int>
}
