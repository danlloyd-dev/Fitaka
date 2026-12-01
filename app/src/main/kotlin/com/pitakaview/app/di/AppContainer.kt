package com.pitakaview.app.di

import com.pitakaview.app.receipts.Receipts
import com.pitakaview.app.receipts.ReceiptFiles
import com.pitakaview.app.assistant.ScreenshotReader
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.pitakaview.app.assistant.Assistant
import com.pitakaview.app.assistant.Brain
import com.pitakaview.app.assistant.CloudKey
import com.pitakaview.app.assistant.CloudKeyStore
import com.pitakaview.app.assistant.CloudPost
import com.pitakaview.app.assistant.CloudflareBrain
import com.pitakaview.app.assistant.FinanceTools
import com.pitakaview.app.assistant.HttpsCloudPost
import com.pitakaview.app.assistant.KeystoreSecrets
import com.pitakaview.app.assistant.Secrets
import com.pitakaview.app.assistant.HuggingFaceModelSource
import com.pitakaview.app.assistant.LiteRtBrain
import com.pitakaview.app.assistant.ModelDownloads
import com.pitakaview.app.assistant.ModelFiles
import com.pitakaview.app.assistant.ModelSource
import com.pitakaview.app.assistant.WorkManagerModelDownloads
import com.pitakaview.app.data.backup.BackupManager
import com.pitakaview.app.data.db.FitakaDatabase
import com.pitakaview.app.data.db.createFitakaDatabase
import com.pitakaview.app.data.prefs.SettingsRepository
import com.pitakaview.app.data.repo.LedgerRepository
import com.pitakaview.app.domain.DayClock
import com.pitakaview.app.importing.AndroidPdfTextReader
import com.pitakaview.app.importing.PdfTextReader
import com.pitakaview.app.lock.AndroidUnlocker
import com.pitakaview.app.lock.AppLock
import com.pitakaview.app.lock.Unlocker
import com.pitakaview.app.reminders.AndroidReminderNotifier
import com.pitakaview.app.reminders.ReminderAlarm
import com.pitakaview.app.reminders.ReminderNotifier
import com.pitakaview.app.reminders.Reminders
import com.pitakaview.app.reminders.WorkManagerReminderAlarm
import com.pitakaview.app.update.AndroidPackageReader
import com.pitakaview.app.update.AndroidUpdateInstaller
import com.pitakaview.app.update.AndroidUpdateNotifier
import com.pitakaview.app.update.GitHubReleaseSource
import com.pitakaview.app.update.PackageReader
import com.pitakaview.app.update.ReleaseSource
import com.pitakaview.app.update.UpdateInstaller
import com.pitakaview.app.update.UpdateNotifier
import com.pitakaview.app.update.UpdateSchedule
import com.pitakaview.app.update.Updates
import com.pitakaview.app.update.WorkManagerUpdateSchedule
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/** Holds app-wide singletons. Each is created lazily on first use, so app start does no extra work. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: FitakaDatabase by lazy { createFitakaDatabase(appContext) }
    val ledger: LedgerRepository by lazy { LedgerRepository(database) }
    val settings: SettingsRepository by lazy { SettingsRepository.create(appContext) }
    val backup: BackupManager by lazy {
        BackupManager(database, appContext.getDatabasePath(FitakaDatabase.FILE_NAME), AndroidSQLiteDriver(), appContext.cacheDir)
    }

    /** The one source of "today" for every screen. */
    val dayClock = DayClock()

    /**
     * Reminders and the three things they lean on. Properties, so a test can put in a clock set to the
     * morning or a stand-in for the phone's notifications; [reminders] reads them each time it runs.
     */
    var reminderClock: () -> LocalDateTime = LocalDateTime::now
    var reminderNotifier: ReminderNotifier = AndroidReminderNotifier(appContext)
    var reminderAlarm: ReminderAlarm = WorkManagerReminderAlarm(appContext)
    val reminders: Reminders by lazy {
        Reminders(database = { database }, settings = settings, notifier = { reminderNotifier }, alarm = { reminderAlarm }, now = { reminderClock() })
    }

    /**
     * New versions from GitHub, and the five things they lean on. Properties, so a test can stand in for
     * GitHub, Android's installer and the phone's notifications; [updates] reads them each time it uses them.
     */
    var releaseSource: ReleaseSource = GitHubReleaseSource()
    var packageReader: PackageReader = AndroidPackageReader(appContext)
    var updateInstaller: UpdateInstaller = AndroidUpdateInstaller(appContext)
    var updateNotifier: UpdateNotifier = AndroidUpdateNotifier(appContext)
    var updateSchedule: UpdateSchedule = WorkManagerUpdateSchedule(appContext)
    var updateClock: () -> Instant = Instant::now
    val updates: Updates by lazy {
        Updates(
            settings,
            source = { releaseSource }, packages = { packageReader }, installer = { updateInstaller },
            notifier = { updateNotifier }, schedule = { updateSchedule },
            folder = File(appContext.cacheDir, "updates"), now = { updateClock() },
        )
    }

    /**
     * The assistant (optional, off until the owner turns it on) and what it leans on. Properties, so a test
     * can stand in for the model, the download and Hugging Face; [assistant] reads them each time.
     */
    val assistantFiles: ModelFiles by lazy { ModelFiles(File(appContext.filesDir, "assistant")) }
    var modelSource: ModelSource = HuggingFaceModelSource()
    var modelDownloads: ModelDownloads = WorkManagerModelDownloads(appContext)
    // Made on first use, not with the container: LiteRT-LM's classes are built for Java 25, and the JVM tests
    // (Java 21) must never load them. TestFitakaApp puts in a stand-in before anything asks.
    private var brain: Brain? = null
    var assistantBrain: Brain
        get() = brain ?: LiteRtBrain(assistantFiles, appContext.cacheDir).also { brain = it }
        set(value) {
            brain = value
        }
    var assistantToday: () -> LocalDate = { dayClock.today.value }

    /**
     * The online assistant: Cloudflare Workers AI on the owner's own free key. The key is kept in no-backup storage
     * with its token sealed by the phone's keystore ([cloudSecrets], which tests replace before first use).
     */
    var cloudSecrets: Secrets = KeystoreSecrets()
    val cloudKeys: CloudKeyStore by lazy { CloudKeyStore(File(appContext.noBackupFilesDir, "assistant-cloud-key.json"), cloudSecrets) }
    var cloudPost: CloudPost = HttpsCloudPost()
    private var cloud: Brain? = null
    var assistantCloudBrain: Brain
        get() = cloud ?: CloudflareBrain(key = { cloudKeys.load() }, http = cloudPost).also { cloud = it }
        set(value) {
            cloud = value
        }
    var checkCloudKey: suspend (CloudKey) -> Unit = { key -> CloudflareBrain(key = { key }, http = cloudPost).check() }

    val assistant: Assistant by lazy {
        Assistant(
            settings, assistantFiles, downloads = { modelDownloads },
            phoneBrain = { assistantBrain }, cloudBrain = { assistantCloudBrain },
            cloudKeys = cloudKeys, checkKey = { checkCloudKey(it) },
            tools = FinanceTools(database, today = { assistantToday() }), today = { assistantToday() },
            // The brain the owner chose (online or on the phone), looked up for each screenshot.
            screenshots = { ScreenshotReader({ assistant.brain }, database, today = { assistantToday() }) },
        )
    }

    /** Forms opened from the chat's offers say here when they were saved, for the chat to mark its card. */
    val offerResults = com.pitakaview.app.assistant.OfferResults()

    /** Past assistant chats: on this phone only (no-backup storage), until the owner deletes them. */
    val chatStore: com.pitakaview.app.ui.assistant.ChatStore by lazy {
        com.pitakaview.app.ui.assistant.ChatStore(File(appContext.noBackupFilesDir, "chats"))
    }

    /** Pictures kept with entries and loans (app storage, in no backup: the owner's choice). */
    val receipts: Receipts by lazy {
        Receipts(database, ReceiptFiles(File(appContext.filesDir, "receipts"), File(appContext.cacheDir, "receipts-new")))
    }

    /** Reads the words of a PDF statement (a property so tests can stand in for Android's reader). */
    var pdfTextReader: PdfTextReader = AndroidPdfTextReader(appContext)

    /** The app lock, and what asks the phone to check who is holding it (a property so tests can stand in for the phone). */
    var unlocker: Unlocker = AndroidUnlocker(appContext)
    val appLock: AppLock by lazy { AppLock(settings) }

    /**
     * Closes this process and opens the app fresh. Used after a restore, when everything in memory
     * still points at the replaced database. A property so tests can swap it out.
     */
    var restartApp: () -> Unit = {
        val launch = requireNotNull(appContext.packageManager.getLaunchIntentForPackage(appContext.packageName))
        appContext.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Runtime.getRuntime().exit(0)
    }
}

/** The container, for screens that build their own ViewModels. */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }
