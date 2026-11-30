package com.pitakaview.app.data.backup

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.FitakaDatabase_Impl
import com.pitakaview.app.data.db.entity.CategoryEntity
import com.pitakaview.app.data.db.entity.TransactionEntity
import com.pitakaview.app.data.db.entity.WalletEntity
import com.pitakaview.app.data.prefs.SettingsRepository
import com.pitakaview.app.domain.CategoryKind
import com.pitakaview.app.domain.TxPurpose
import com.pitakaview.app.domain.WalletType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.w3c.dom.Element
import java.io.File
import java.time.Instant
import java.time.LocalDate
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Android's own Google backup (the owner's choice, 2026-11-30) takes exactly the entries database and the settings
 * file, at the places the app really keeps them, only when it can encrypt them with the screen lock, and never the
 * assistant's model. Whether the phone runs it is up to the phone; that is checked there (adb bmgr), not here.
 */
@RunWith(RobolectricTestRunner::class)
class BackupRulesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** What the app really writes, as backup rules name it: domain to path. */
    private fun realFiles(): Set<Pair<String, String>> {
        val database = context.getDatabasePath(FitakaDatabase.FILE_NAME).name
        val settings = context.preferencesDataStoreFile(SettingsRepository.SETTINGS_FILE).relativeTo(context.filesDir).path
        return setOf("database" to database, "database" to "$database-wal", "file" to settings)
    }

    private fun rules(name: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/xml/$name.xml")).documentElement

    private fun Element.includes(): List<Element> {
        val nodes = getElementsByTagName("include")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun List<Element>.files() = map { it.getAttribute("domain") to it.getAttribute("path") }.toSet()

    @Test
    fun backupIsOnForTheApp() {
        assertTrue(context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }

    @Test
    fun androidTwelveAndLaterTakeTheEntriesAndSettingsOnlyAndOnlyEncrypted() {
        assertEquals(setOf("database" to "pitakaview.db", "database" to "pitakaview.db-wal", "file" to "datastore/settings.preferences_pb"), realFiles())
        val root = rules("data_extraction_rules")
        val cloud = root.getElementsByTagName("cloud-backup").item(0) as Element
        assertEquals("only where Android can encrypt it with the screen lock", "true", cloud.getAttribute("disableIfNoEncryptionCapabilities"))
        assertEquals(realFiles(), cloud.includes().files())
        val transfer = root.getElementsByTagName("device-transfer").item(0) as Element
        assertEquals(realFiles(), transfer.includes().files())
        assertTrue("nothing is excluded by name: what is not listed stays on the phone", root.getElementsByTagName("exclude").length == 0)
    }

    @Test
    fun androidElevenAndOlderTakeTheSameFilesWithEncryptionRequired() {
        val includes = rules("backup_rules").includes()
        assertEquals(realFiles(), includes.files())
        assertTrue(includes.all { it.getAttribute("requireFlags") == "clientSideEncryption" })
    }

    /** Android's backup takes at most 25 MB an app (developer.android.com/identity/data/autobackup). Ten thousand entries are far below. */
    @Test
    fun tenThousandEntriesFitTheBackupLimitManyTimesOver() = runBlocking {
        val file = File(tmp.root, "pitakaview.db")
        val db = Room.databaseBuilder<FitakaDatabase>(name = file.path, factory = { FitakaDatabase_Impl() })
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        val now = Instant.parse("2026-11-30T00:00:00Z")
        val cash = db.walletDao().insert(WalletEntity(name = "Cash", type = WalletType.CASH, createdAt = now))
        val food = db.categoryDao().insert(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE, iconKey = "food"))
        repeat(10_000) { i ->
            db.transactionDao().insert(
                TransactionEntity(
                    purpose = TxPurpose.EXPENSE, amountCentavos = 10_000L + i, occurredOn = LocalDate.of(2026, 1, 1).plusDays(i % 330L),
                    fromWalletId = cash, categoryId = food, note = "Lunch at the carinderia near the office #$i", createdAt = now,
                ),
            )
        }
        db.close()
        val bytes = listOf(file, File(file.path + "-wal")).filter { it.exists() }.sumOf { it.length() }
        println("10,000 entries: $bytes bytes")
        assertTrue("$bytes bytes", bytes < 25L * 1024 * 1024 / 5)
    }
}
